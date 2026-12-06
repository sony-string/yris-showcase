"""process 슬라이스 결정적 테스트 기판 — 고정 픽스처(실 LLM·실 임베딩·라이브 API 0).

상류 산출(delta·entity·derive)은 픽스처 주입, LLM·임베딩·로스터는 고정 응답 fake(실패 경로 포함).
InMemory 저장소가 소유 4테이블 쓰기·멱등·상류 읽기를 결정적으로 재현한다.
"""

from __future__ import annotations

from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING

from pipeline.cast import CastMember
from pipeline.process.glossary import apply_manual_correction
from pipeline.process.models import (
    CANON,
    DeltaRecord,
    DeriveFact,
    EmbeddingChunk,
    EntityName,
    GlossaryEntry,
    NamePolicyRow,
    NameRevealChange,
    ReadingSummary,
    SummaryIsolation,
)
from pipeline.process.ports import (
    AnimeTitles,
    CharacterName,
    MetaCorrection,
    RosterEntry,
    RosterResolution,
    RosterResult,
)
from pipeline.process.song_config import SongLinkConfig
from pipeline.process.song_link import ScoreWeights, SongRef

if TYPE_CHECKING:
    from collections.abc import Callable, Sequence
    from typing import Any


# ── 상류 읽기 모델 빌더 ─────────────────────────────────────────────
def make_delta(
    delta_id: str,
    *,
    anime_id: int = 42,
    block: str = "episode-summary",
    text: str = "A thing happened.",
    n: int = 1,
    lane: str = CANON,
    filler_arc_id: str | None = None,
    provenance: str = "extracted",
    entity_ids: tuple[str, ...] = (),
    active: bool = True,
    season: int = 1,
    leaves: tuple[str, ...] | None = None,
) -> DeltaRecord:
    """`leaves` = 글로서리 스윕이 보는 payload 문자열 리프(미지정이면 `text` 1리프와 같다)."""
    return DeltaRecord(
        delta_id=delta_id,
        anime_id=anime_id,
        block=block,
        text=text if leaves is None else " ".join(leaves),
        max_episode_touched=n,
        lane=lane,
        filler_arc_id=filler_arc_id,
        provenance=provenance,
        entity_ids=entity_ids,
        active=active,
        season=season,
        text_leaves=() if leaves is None else leaves,
    )


def make_entity(
    entity_id: str,
    surface_en: str,
    *,
    anime_id: int = 42,
    reveal_episode: int | None = 1,
    is_person: bool = True,
    alias_of: str | None = None,
) -> EntityName:
    return EntityName(
        entity_id=entity_id,
        anime_id=anime_id,
        surface_en=surface_en,
        reveal_episode=reveal_episode,
        is_person=is_person,
        alias_of=alias_of,
    )


def make_derive_fact(
    surface: str,
    episode: int,
    *,
    anime_id: int = 42,
    entity_id: str | None = None,
    track: str = "cc",
) -> DeriveFact:
    return DeriveFact(
        anime_id=anime_id,
        episode=episode,
        surface=surface,
        is_name_exposure=True,
        track_provenance=track,
        entity_id=entity_id,
    )


# ── fake 임베딩 클라이언트 ──────────────────────────────────────────
@dataclass
class FakeEmbeddingClient:
    """고정 임베딩 — 텍스트 길이 기반 결정적 벡터. `fail_texts`로 커버리지 결손 재현."""

    fail_texts: frozenset[str] = frozenset()
    calls: list[tuple[str, int]] = field(default_factory=list)  # (model, dimension)

    def embed(self, texts: Sequence[str], *, model: str, dimension: int) -> list[tuple[float, ...]]:
        self.calls.append((model, dimension))
        out: list[tuple[float, ...]] = []
        for text in texts:
            if text in self.fail_texts:
                continue  # 벡터 미산출 → 길이 불일치 → 대상 uncovered(무경고 폴백 금지 검증).
            seed = float(len(text) % 7 + 1)
            out.append(tuple(seed for _ in range(dimension)))
        return out


# ── fake 글로서리 LLM(심판·음차·용어 번역) ─────────────────────────
@dataclass
class FakeGlossaryLlm:
    """고정 글로서리 LLM — surface_en 키 매핑. 미등록 심판=None, 미등록 음차=None(음차 실패)."""

    judgments: dict[str, str | None] = field(default_factory=dict)
    transliterations: dict[str, str | None] = field(default_factory=dict)
    term_translations: dict[str, object] = field(default_factory=dict)  # TermTranslation
    judge_calls: list[tuple[str, tuple[str, ...]]] = field(default_factory=list)
    transliterate_calls: list[str] = field(default_factory=list)
    # 용어 번역이 받은 재료 — 「역할은 줬는데 재료가 없다」를 테스트가 직접 단정한다.
    term_contexts: list[tuple[str, object]] = field(default_factory=list)

    def judge_person(self, surface_en, shortlist_ko):
        self.judge_calls.append((surface_en, tuple(shortlist_ko)))
        return self.judgments.get(surface_en)

    def transliterate(self, surface_en):
        self.transliterate_calls.append(surface_en)
        return self.transliterations.get(surface_en)

    def translate_term(self, surface_en, context=None):
        from pipeline.process.glossary import TermTranslation

        self.term_contexts.append((surface_en, context))
        return self.term_translations.get(surface_en, TermTranslation(None))


# ── fake 요약 LLM ──────────────────────────────────────────────────
@dataclass
class FakeSummaryLlm:
    """고정 요약 LLM — 기본은 입력 에코(결정적). 누출 테스트는 콜러블 주입으로 마스킹 이름 삽입."""

    roll_fn: Callable[[str, str], str] | None = None
    reintegrate_fn: Callable[[Sequence[str]], str] | None = None
    compact_fn: Callable[[Sequence[str]], str] | None = None
    # 압축 카드 — 기본은 그룹당 카드 1장 에코(그룹 수 = 카드 수 · 그룹 번호 계약 만족).
    compact_cards_fn: Callable[[Sequence[Sequence[str]]], Sequence[dict[str, Any]]] | None = None
    # 압축 콜에 실린 블록 슬러그 기록 — 블록 성격 주입이 실제로 콜까지 갔는지의 단정 재료.
    compact_cards_blocks: list[str] = field(default_factory=list)
    compact_cards_violations: list[str] = field(default_factory=list)
    # 콜마다 실린 출력 언어 위반 문구(첫 콜 = "") — 언어 재호출이 위반 카드를 짚어 도는지의 단정 재료.
    compact_cards_language_violations: list[str] = field(default_factory=list)
    compact_cards_shape_violations: list[str] = field(default_factory=list)
    # 압축 콜에 실린 요구 길이 기록 — 「프롬프트는 목표를, 게이트는 상한을 본다」의 단정 재료.
    compact_cards_max_chars: list[int] = field(default_factory=list)
    # 롤링 콜 기록 — 「뒤 회차가 앞 경계를 다시 쓰지 않는다」의 단정 재료(콜이 곧 재생성이다).
    roll_calls: list[tuple[str, str]] = field(default_factory=list)
    # 콜마다 실린 직전 위반 사유(첫 콜 = "") — 재호출이 사유를 받아 도는지의 단정 재료.
    roll_violations: list[str] = field(default_factory=list)
    reintegrate_violations: list[str] = field(default_factory=list)

    def roll(self, previous: str, episode_delta: str, *, violation: str = "") -> str:
        self.roll_calls.append((previous, episode_delta))
        # 재호출에 실린 위반 사유 — 「재호출이 눈을 뜨고 도는가」의 단정 재료(첫 콜은 빈 문자열).
        self.roll_violations.append(violation)
        if self.roll_fn is not None:
            return self.roll_fn(previous, episode_delta)
        return f"{previous} {episode_delta}".strip()

    def reintegrate(self, delta_texts: Sequence[str], *, violation: str = "") -> str:
        self.reintegrate_violations.append(violation)
        if self.reintegrate_fn is not None:
            return self.reintegrate_fn(delta_texts)
        return " ".join(delta_texts)

    def compact(self, delta_texts: Sequence[str]) -> str:
        if self.compact_fn is not None:
            return self.compact_fn(delta_texts)
        return " ".join(delta_texts)

    def compact_cards(
        self,
        groups: Sequence[Sequence[str]],
        *,
        block: str = "",
        max_chars: int = 0,
        violation: str = "",
        language_violation: str = "",
        shape_violation: str = "",
    ) -> Sequence[dict[str, Any]]:
        self.compact_cards_blocks.append(block)
        self.compact_cards_violations.append(violation)
        self.compact_cards_language_violations.append(language_violation)
        self.compact_cards_shape_violations.append(shape_violation)
        self.compact_cards_max_chars.append(max_chars)
        if self.compact_cards_fn is not None:
            return self.compact_cards_fn(groups)
        return [
            {"group": index, "title": f"card {index}", "description": " ".join(group)}
            for index, group in enumerate(groups, start=1)
        ]


# ── fake 로스터 소스 ───────────────────────────────────────────────
@dataclass
class FakeRosterSource:
    """고정 로스터 — anime_id별 결과 매핑. 미등록은 미해결(resolved=False).

    `by_entrypoint`가 있으면 **진입점 문자열로 먼저 찾는다** — 진입점 후보 체인(KO→romaji→english)의
    후보별 성패를 가르는 유일한 축이라, anime_id만 보는 매핑으로는 체인 순서를 검증할 수 없다.
    """

    rosters: dict[int, RosterResult] = field(default_factory=dict)
    by_entrypoint: dict[str, RosterResult] = field(default_factory=dict)
    calls: list[str] = field(default_factory=list)  # 실제 조회된 진입점 순서(불필요 호출 검증)

    def fetch_roster(self, anime_id: int, entrypoint: str) -> RosterResult:
        self.calls.append(entrypoint)
        if self.by_entrypoint:
            return self.by_entrypoint.get(
                entrypoint, RosterResult(entries=(), resolved=False, detail="문서 부재")
            )
        return self.rosters.get(anime_id, RosterResult(entries=(), resolved=False, detail="로스터 부재"))


def roster(*entries: RosterEntry, source_title: str = "작품 (애니메이션)") -> RosterResult:
    return RosterResult(entries=tuple(entries), resolved=True, source_title=source_title)


# ── InMemory 저장소 ────────────────────────────────────────────────
@dataclass
class InMemoryProcessRepository:
    """상류 읽기(주입) + 소유 4테이블 쓰기(멱등)의 결정적 재현."""

    deltas: dict[int, list[DeltaRecord]] = field(default_factory=dict)
    entities: dict[int, list[EntityName]] = field(default_factory=dict)
    facts: dict[int, list[DeriveFact]] = field(default_factory=dict)
    characters: dict[int, list[CharacterName]] = field(default_factory=dict)
    # 출연 목록(글로서리 인물 등재 게이트) — 기본 빈 목록 = 게이트 비활성(종전 동작 그대로).
    cast: dict[int, list[CastMember]] = field(default_factory=dict)
    prose: dict[int, list[tuple[int, str]]] = field(default_factory=dict)
    titles: dict[int, AnimeTitles] = field(default_factory=dict)
    resolutions: dict[int, RosterResolution] = field(default_factory=dict)
    corrections: dict[int, list[MetaCorrection]] = field(default_factory=dict)
    term_ko_wiki: dict[int, dict[str, str]] = field(default_factory=dict)
    term_manual: dict[int, dict[str, str]] = field(default_factory=dict)
    embeddings: dict[str, EmbeddingChunk] = field(default_factory=dict)
    glossary: list[GlossaryEntry] = field(default_factory=list)
    policies: list[NamePolicyRow] = field(default_factory=list)
    reveal_changes: list[NameRevealChange] = field(default_factory=list)
    summaries: dict[str, ReadingSummary] = field(default_factory=dict)
    isolations: dict[tuple, SummaryIsolation] = field(default_factory=dict)
    summary_hashes: dict[int, str] = field(default_factory=dict)
    glossary_hashes: dict[int, str] = field(default_factory=dict)

    # ── 상류 읽기 ──────────────────────────────────────────────
    def anime_titles(self, anime_id: int) -> AnimeTitles | None:
        return self.titles.get(anime_id)

    # ── anime_meta 크로스 슬라이스 쓰기(유도 기록·교정 마커) ────────
    def write_roster_resolution(self, anime_id: int, resolution: RosterResolution) -> None:
        self.resolutions[anime_id] = resolution

    def roster_resolution(self, anime_id: int) -> RosterResolution | None:
        return self.resolutions.get(anime_id)

    def set_glossary_input_hash(self, anime_id: int, value: str) -> None:
        self.glossary_hashes[anime_id] = value

    def glossary_input_hash(self, anime_id: int) -> str | None:
        return self.glossary_hashes.get(anime_id)

    def pending_meta_corrections(self, anime_id: int) -> list[MetaCorrection]:
        return list(self.corrections.get(anime_id, []))

    def clear_meta_correction(
        self, anime_id: int, episode_ordinal: int | None, corrected_at
    ) -> bool:
        """compare-and-clear — 읽은 교정 시각과 일치하는 마커만 지운다."""
        remaining = []
        cleared = False
        for c in self.corrections.get(anime_id, []):
            if c.episode_ordinal == episode_ordinal and c.corrected_at == corrected_at:
                cleared = True
                continue
            remaining.append(c)
        self.corrections[anime_id] = remaining
        return cleared

    def active_deltas(self, anime_id: int) -> list[DeltaRecord]:
        return [d for d in self.deltas.get(anime_id, []) if d.active]

    def entity_names(self, anime_id: int) -> list[EntityName]:
        return list(self.entities.get(anime_id, []))

    def name_exposure_facts(self, anime_id: int) -> list[DeriveFact]:
        return [f for f in self.facts.get(anime_id, []) if f.is_name_exposure]

    def character_names(self, anime_id: int) -> list[CharacterName]:
        return list(self.characters.get(anime_id, []))

    def character_cast(self, anime_id: int) -> list[CastMember]:
        return list(self.cast.get(anime_id, []))

    def source_prose(self, anime_id: int) -> list[tuple[int, str]]:
        return list(self.prose.get(anime_id, []))

    def term_ko_sources(self, anime_id: int) -> tuple[dict[str, str], dict[str, str]]:
        return (dict(self.term_ko_wiki.get(anime_id, {})), dict(self.term_manual.get(anime_id, {})))

    def manual_term_rows(self, anime_id: int):
        from pipeline.process.models import ManualTermRecord

        return [
            ManualTermRecord(
                anime_id=anime_id, surface_en=surface, surface_key=surface, display_ko=ko
            )
            for surface, ko in self.term_manual.get(anime_id, {}).items()
        ]

    # ── 소유 쓰기(멱등) ────────────────────────────────────────
    def existing_embedding_keys(self, anime_id: int) -> set[str]:
        return {k for k, c in self.embeddings.items() if c.anime_id == anime_id}

    def embeddings_of(self, anime_id: int) -> list[EmbeddingChunk]:
        return [c for c in self.embeddings.values() if c.anime_id == anime_id]

    def write_embedding(self, chunk: EmbeddingChunk) -> None:
        self.embeddings[chunk.chunk_key] = chunk  # content-addressed 멱등(이중 산출 흡수).

    def prune_embeddings(self, anime_id: int, valid_source_ids, *, model: str = "") -> None:
        valid = set(valid_source_ids)
        self.embeddings = {
            k: c
            for k, c in self.embeddings.items()
            if not (c.anime_id == anime_id and c.source_id not in valid)
        }

    def write_glossary_entry(self, entry: GlossaryEntry) -> None:
        # 철회 스탬프는 산출 경로가 만지지 않는다(실 어댑터의 upsert SET 목록에 그 3열이 없는 것과
        # 같은 규율) — 픽스처가 지우면 「재산출이 철회를 푼다」는 회귀를 이 기판이 못 잡는다.
        previous = next(
            (
                e
                for e in self.glossary
                if e.anime_id == entry.anime_id and e.entity_id == entry.entity_id
            ),
            None,
        )
        if previous is not None and previous.is_withdrawn:
            entry = replace(
                entry,
                withdrawn_at=previous.withdrawn_at,
                withdrawn_by=previous.withdrawn_by,
                withdraw_reason=previous.withdraw_reason,
            )
        self.glossary = [
            e for e in self.glossary if not (e.anime_id == entry.anime_id and e.entity_id == entry.entity_id)
        ]
        self.glossary.append(entry)

    def write_name_policy(
        self, row: NamePolicyRow, expected: tuple[int | None, str | None] | None = None
    ) -> bool:
        # upsert — 로스터 일시 실패에도 마스킹 행 보존(fail-safe). 기대값이 있으면 지금 값이 같을 때만 쓴다.
        current = next(
            (p for p in self.policies if p.anime_id == row.anime_id and p.name_key == row.name_key), None
        )
        stale = current is not None and (current.reveal_start, current.reveal_basis) != expected
        if expected is not None and stale:
            return False
        self.policies = [
            p for p in self.policies if not (p.anime_id == row.anime_id and p.name_key == row.name_key)
        ]
        self.policies.append(row)
        return True

    def record_name_reveal_change(self, change: NameRevealChange) -> None:
        self.reveal_changes.append(change)

    def delete_name_policy(self, anime_id: int, name_key: str) -> bool:
        before = len(self.policies)
        self.policies = [
            p for p in self.policies if not (p.anime_id == anime_id and p.name_key == name_key)
        ]
        return len(self.policies) != before

    def write_reading_summary(self, summary: ReadingSummary) -> None:
        self.summaries[summary.summary_key] = summary

    def replace_reading_summaries(self, anime_id: int, summaries, managed_kinds) -> None:
        # 권위적 교체 — 작품의 managed_kinds 요약 삭제 후 신규 집합으로(폐기·스테일 행 제거).
        self.summaries = {
            k: s
            for k, s in self.summaries.items()
            if not (s.anime_id == anime_id and s.kind.value in managed_kinds)
        }
        for summary in summaries:
            self.summaries[summary.summary_key] = summary

    def set_summary_input_hash(self, anime_id: int, value: str) -> None:
        self.summary_hashes[anime_id] = value

    def summary_input_hash(self, anime_id: int) -> str | None:
        return self.summary_hashes.get(anime_id)

    def replace_summary_isolations(self, anime_id: int, isolations) -> None:
        # 권위적 교체 — 사라진 경계의 스테일 격리 제거(verdict 격리율 정합).
        self.isolations = {k: v for k, v in self.isolations.items() if v.anime_id != anime_id}
        for iso in isolations:
            self.isolations[(iso.anime_id, iso.kind, iso.unit_id, iso.boundary_n)] = iso

    def summary_isolations(self, anime_id: int) -> list[SummaryIsolation]:
        return [iso for iso in self.isolations.values() if iso.anime_id == anime_id]

    # ── 소유 읽기 ──────────────────────────────────────────────
    def embedding_chunk_count(self, anime_id: int) -> int:
        return sum(1 for c in self.embeddings.values() if c.anime_id == anime_id)

    def embedded_source_ids(self, anime_id: int) -> set[str]:
        return {c.source_id for c in self.embeddings.values() if c.anime_id == anime_id}

    def glossary_entries(self, anime_id: int) -> list[GlossaryEntry]:
        return [e for e in self.glossary if e.anime_id == anime_id]

    def name_policy_rows(self, anime_id: int) -> list[NamePolicyRow]:
        return [p for p in self.policies if p.anime_id == anime_id]

    def reading_summaries(self, anime_id: int) -> list[ReadingSummary]:
        return [s for s in self.summaries.values() if s.anime_id == anime_id]

    # ── glossary 교정 소화 ────────────────────────────────────
    def update_glossary_display_ko(
        self, anime_id: int, entity_id: str, lang: str, display_ko: str | None
    ) -> bool:
        for i, e in enumerate(self.glossary):
            if e.anime_id == anime_id and e.entity_id == entity_id:
                # 전이 규칙 정본 = process(manual 전이 + 폐용 표기 적재 0034) — 픽스처가 규칙을
                # 자체 구현하면 gate② 교체 채널이 실 저장소와 갈려 회귀를 못 잡는다.
                self.glossary[i] = apply_manual_correction(e, display_ko)
                return True
        return False


# ── 삽입곡 링크 픽스처(FR-19 — 실 API 0) ────────────────────────────
@dataclass
class FakeSongCatalog:
    """작품별 삽입곡 목록 고정 픽스처(삽입곡 delta 유래 곡명·아티스트의 대역)."""

    catalog: dict[int, tuple[SongRef, ...]] = field(default_factory=dict)

    def songs(self, anime_id: int) -> tuple[SongRef, ...]:
        return self.catalog.get(anime_id, ())


@dataclass
class FakeYoutubeSource:
    """YouTube 어댑터 대역 — 질의별 고정 후보 + `videos.list` 보강 응답.

    `quota_after`(N번째 search부터 소진)로 쿼터 이월 경로를, `details`에서 id를 빼는 것으로
    삭제·비공개(응답 부재)를 재현한다.
    """

    responses: dict[str, list] = field(default_factory=dict)
    details: dict[str, object] = field(default_factory=dict)
    quota_after: int | None = None
    # 보강·생존 확인 콜의 소스 장애 재현: `videos_error`를 `videos_fail_after_batches`번째 배치
    # **이후**부터 던진다(None = 첫 배치부터). 부분 성공 보존 검증에 쓴다.
    videos_error: BaseException | None = None
    videos_fail_after_batches: int | None = None
    search_calls: list[str] = field(default_factory=list)
    video_batches: list[tuple[str, ...]] = field(default_factory=list)

    def search(self, query: str, *, limit: int) -> list:
        from adapters.youtube import YoutubeQuotaExceeded

        if self.quota_after is not None and len(self.search_calls) >= self.quota_after:
            raise YoutubeQuotaExceeded(len(self.search_calls), self.quota_after)
        self.search_calls.append(query)
        return list(self.responses.get(query, []))[:limit]

    def videos(self, video_ids) -> dict:
        ids = tuple(video_ids)
        self.video_batches.append(ids)
        if self.videos_error is not None and (
            self.videos_fail_after_batches is None
            or len(self.video_batches) > self.videos_fail_after_batches
        ):
            raise self.videos_error
        return {vid: self.details[vid] for vid in ids if vid in self.details}


@dataclass
class FakeSpotifySource:
    """Spotify 어댑터 대역 — 질의별 고정 후보 + 트랙 생존 맵. `deny_after`로 접근 차단 재현."""

    responses: dict[str, list] = field(default_factory=dict)
    alive: dict[str, bool] = field(default_factory=dict)
    deny_after: int | None = None
    search_calls: list[str] = field(default_factory=list)
    track_calls: list[str] = field(default_factory=list)

    def search(self, query: str, *, limit: int) -> list:
        from adapters.spotify import SpotifyAccessDenied

        if self.deny_after is not None and len(self.search_calls) >= self.deny_after:
            raise SpotifyAccessDenied(403, "spotify_search")
        self.search_calls.append(query)
        return list(self.responses.get(query, []))[:limit]

    def track_alive(self, track_id: str) -> bool:
        from adapters.spotify import SpotifyAccessDenied

        if self.deny_after is not None and len(self.track_calls) >= self.deny_after:
            raise SpotifyAccessDenied(401, "spotify_track")
        self.track_calls.append(track_id)
        return self.alive.get(track_id, True)


def song_link_config(**overrides) -> SongLinkConfig:
    """링크 운영 파라미터 픽스처 — **값은 테스트 고정치**(프로덕션은 잡 설정 주입, 코드 기본값 0).

    가중치는 순위 방향만 갖춘 임의값이라 점수 절대값에 단정을 걸지 않는다(순서·결정성만 본다).
    """
    weights = ScoreWeights(
        exact_match=3.0,
        title_contains=1.0,
        artist_match=1.5,
        negative_token=2.0,
        isrc_match=2.0,
        album_title_match=1.0,
        music_category=1.0,
        licensed_content=1.0,
        topic_channel=1.0,
    )
    base = {
        "youtube_search_call_budget": 100,
        "search_result_limit": 5,
        "candidate_limit": 2,
        "youtube_reverify_days": 21,
        "spotify_reverify_days": 30,
        "search_failure_limit": 3,
        "search_backoff_days": 7,
        "weights": weights,
    }
    base.update(overrides)
    return SongLinkConfig(**base)
