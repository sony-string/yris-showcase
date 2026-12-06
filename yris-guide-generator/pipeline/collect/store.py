"""collect 소유 테이블 저장소 — 포트 + in-memory 어댑터.

collect 소유(정본 마이그레이션 이 슬라이스 몫): `episode_axis`·`filler_list`·`wiki_profile`·
`source_chunk`·`asset`·**`anime_meta`/`anime_meta_episode`**(작품·회차 메타).
결정론 로직은 저장소 무관 — 이 포트에만 의존한다. in-memory 어댑터는 멱등·덮어쓰기·상태 전이를
파이썬에서 충실히 재현하는 결정적 테스트 기판이다(실 PG 어댑터는 통합 시 치환).

⚠️ `source_chunk`는 **비버전 최신본**(spec 택일 — append-only는 delta에만). 원본 리비전 변경
회차만 덮어쓰기 + 재추출 표시, 무변경은 멱등 스킵(content-addressed by `(anime_id, episode_ordinal,
source_revision)` — 멱등·내용 주소 식별자).
"""

from __future__ import annotations

from dataclasses import dataclass, replace
from datetime import UTC, datetime
from enum import Enum

from adapters.base import Provenance

from pipeline.collect.assets import (
    CharacterCast,
    CharacterName,
    EpisodeTitle,
    ImageAsset,
    PortraitRevealOverride,
)
from pipeline.collect.filler import FillerList
from pipeline.collect.meta import (
    ANIME_CORRECTION_FIELDS,
    EPISODE_CORRECTION_FIELDS,
    AnimeMeta,
    AnimeMetaEpisode,
    MetaCorrection,
    MetaCorrectionRejected,
    apply_anime_correction,
    apply_episode_correction,
    clear_anime_correction,
    clear_episode_correction,
    merge_anime_meta,
    merge_episode_meta,
)
from pipeline.collect.music import (
    AnimeSong,
    SongIssue,
    merge_song,
)
from pipeline.collect.plot_basis import PlotBasisDecision
from pipeline.collect.profile import WikiProfile, normalize_music_sections
from pipeline.collect.types import AxisEntry, ExcludedPage


class CollectionStatus(str, Enum):
    """회차별 수집 상태(상태 전이). 격리는 상태가 아니다(수집 상태와 별개 축)."""

    PENDING = "pending"
    COLLECTING = "collecting"
    SUCCESS = "success"
    FAILED = "failed"
    EMPTY_PLOT = "empty_plot"


class ChunkWriteOutcome(str, Enum):
    """source_chunk 쓰기 결과(멱등 판정)."""

    WRITTEN = "written"  # 신규
    SKIPPED = "skipped"  # 동일 리비전 재실행 → 멱등 스킵(중복 산출 0 — 케이스 26)
    OVERWRITTEN = "overwritten"  # 리비전 변경 → 덮어쓰기 + 재추출 표시(케이스 27)


@dataclass(frozen=True)
class SourceChunk:
    """살균된 줄거리 청크 — **원문 비저장**(살균 산출·줄번호 앵커·드롭 마커만·ⓐ).

    멱등 키의 축 = `(anime_id, episode_ordinal, source_revision)`. `needs_reextract`는 리비전 변경으로
    덮어쓴 회차(하류 재추출 대상 표시).
    """

    anime_id: int
    episode_ordinal: int
    source_revision: str
    sanitized_text: str
    anchors: tuple[int, ...]
    dropped_markers: tuple[tuple[int, str, str], ...]  # (line, reason, ref) — 진단(원문 아님)
    provenance: Provenance
    needs_reextract: bool = False


@dataclass(frozen=True)
class EpisodeCollectionState:
    """회차별 수집 상태 행 — `episode_axis` 소유 테이블의 수집 상태 컬럼."""

    anime_id: int
    episode_ordinal: int
    status: CollectionStatus
    source_revision: str | None = None


CHANNEL_AUTO = "auto"  # 결정적 매칭 산출(0003 `provenance` 어휘)
CHANNEL_MANUAL = "manual"  # 어드민 확정 소화분 — 재수집이 덮지 않는다


@dataclass(frozen=True)
class SourceMapping:
    """타 소스(TMDB 등) → Fandom 통산 매핑 1행 — `episode_source_mapping` 소유 테이블(계약 ⓔ).

    `episode_ordinal=None` = **매핑 불가**(수동 교정 큐 — fail-loud, 격리-진행). Fandom 축 권위 유지라
    축을 오염시키지 않고 여기에 격리한다(케이스 28).

    축이 둘이라 컬럼도 둘이다(0003 + 0038): `correction_channel`(auto|manual — 교정 채널)과
    `provenance`(소스·리비전). 한 컬럼에 겹쳐 두면 PG 왕복에서 리비전이 소실되거나 CHECK에 걸린다.
    """

    anime_id: int
    source: str  # 'tmdb' 등(Fandom 아님 — 매핑 경유)
    source_key: str  # 소스측 식별(시즌·번호/제목·방영일 매칭 키)
    episode_ordinal: int | None  # 결합된 Fandom 통산(None = 매핑 불가·교정 큐)
    provenance: Provenance
    marker: str | None = None  # fail-loud 마커(조용한 드롭 금지)
    correction_channel: str = CHANNEL_AUTO  # auto|manual(0003 `provenance` 컬럼 어휘)
    # 실패 당시 소스가 보여 준 회차 표기 — 어드민이 큐 화면만으로 무엇을 확정하는지 알게 하는 재료다.
    # 회차 제목의 정본이 아니다(정본은 작품 메타): 해소되면 큐에서 빠져 소비되지 않는 스냅샷이다.
    source_title_en: str | None = None
    source_title_ko: str | None = None
    source_air_date: str | None = None  # 소스 표기 그대로(형식 캐스트 금지 — 부분 날짜에서 적재가 죽는다)
    # **사람이 직접 매단 자막 파일 주소**(계약 `map_subtitle_file`). 소스가 나열한 매핑에는 없다 —
    # 어댑터가 목록에서 그때그때 받기 때문이다. 값이 있으면 목록 조회를 건너뛰고 이 주소로 가져온다.
    file_url: str | None = None


class InMemoryCollectStore:
    """collect 소유 테이블의 결정적 in-memory 어댑터(테스트 기판)."""

    def __init__(self) -> None:
        self._axis: dict[tuple[int, int], AxisEntry] = {}
        self._exclusions: dict[tuple[int, str], ExcludedPage] = {}  # (작품, 페이지 제목)
        self._filler: dict[int, FillerList] = {}
        self._profile: dict[int, WikiProfile] = {}
        self._chunks: dict[tuple[int, int], SourceChunk] = {}
        self._states: dict[tuple[int, int], EpisodeCollectionState] = {}
        self._images: dict[tuple[int, str], ImageAsset] = {}
        self._portrait_overrides: dict[tuple[int, str], PortraitRevealOverride] = {}
        self._character_names: dict[tuple[int, str], CharacterName] = {}
        self._character_cast: dict[tuple[int, str], CharacterCast] = {}
        self._titles: dict[tuple[int, int], EpisodeTitle] = {}
        self._source_mappings: dict[tuple[int, str, str], SourceMapping] = {}
        self._anime_meta: dict[int, AnimeMeta] = {}
        self._anime_meta_episodes: dict[tuple[int, int], AnimeMetaEpisode] = {}
        self._songs: dict[tuple[int, str], AnimeSong] = {}  # (작품, 곡명)
        self._song_issues: dict[int, tuple[SongIssue, ...]] = {}  # 작품 → 미해석 줄(권위적 교체)
        self._plot_basis: dict[tuple[int, int], PlotBasisDecision] = {}  # (작품, 회차) → 판정(고정)

    # ── episode_axis ────────────────────────────────────────────────
    def put_axis(self, anime_id: int, entries: tuple[AxisEntry, ...]) -> None:
        for entry in entries:
            self._axis[(anime_id, entry.ordinal)] = entry

    def get_axis(self, anime_id: int) -> list[AxisEntry]:
        return [e for (a, _), e in sorted(self._axis.items()) if a == anime_id]

    # ── episode_axis_exclusion(축 제외 목록 — 왜 빠졌는지의 유일 기록, 0003) ──
    def put_axis_exclusions(self, anime_id: int, excluded: tuple[ExcludedPage, ...]) -> None:
        """축 제외 목록 **집합 교체**(작품 단위). 파이프라인이 스킵한 회차를 못 보는 상태를 막는다.

        덧붙이지 않는 이유는 PG 어댑터와 같다 — 원인이 교정돼 더는 제외되지 않는 페이지가 남으면
        목록이 「지금 제외된 것」이 아니라 「한 번이라도 제외됐던 것」이 된다. 두 구현의 의미가
        갈리면 로컬에서 보이는 것과 운영이 달라진다.
        """
        self._exclusions = {
            key: value for key, value in self._exclusions.items() if key[0] != anime_id
        }
        for page in excluded:
            self._exclusions[(anime_id, page.title)] = page

    def get_axis_exclusions(self, anime_id: int) -> list[ExcludedPage]:
        return [p for (a, _), p in sorted(self._exclusions.items()) if a == anime_id]

    def purge_episode(self, anime_id: int, ordinal: int) -> None:
        """그 통산 좌표의 수집 산출을 전부 지운다 — **축 제외 소급 정리 전용**.

        제외 규칙만 고치면 신규 수집분만 깨끗해지고, 이미 축에 앉은 통산 0번 행과 그 파생(제목 자산·
        회차 메타·매핑)은 영원히 남아 시즌 파생을 계속 밀어낸다. 재수집이 그 행들을 덮지 못하는 이유는
        전부 좌표 키 upsert라서다 — 없어진 좌표는 갱신 대상 자체가 아니다.
        """
        self._axis.pop((anime_id, ordinal), None)
        self._titles.pop((anime_id, ordinal), None)
        self._anime_meta_episodes.pop((anime_id, ordinal), None)
        self._chunks.pop((anime_id, ordinal), None)
        self._states.pop((anime_id, ordinal), None)
        self._plot_basis.pop((anime_id, ordinal), None)
        for key, mapping in list(self._source_mappings.items()):
            if key[0] == anime_id and mapping.episode_ordinal == ordinal:
                del self._source_mappings[key]

    # ── filler_list ─────────────────────────────────────────────────
    def put_filler_list(self, anime_id: int, filler_list: FillerList) -> None:
        self._filler[anime_id] = filler_list

    def get_filler_list(self, anime_id: int) -> FillerList | None:
        return self._filler.get(anime_id)

    # ── wiki_profile ────────────────────────────────────────────────
    def put_profile(self, profile: WikiProfile) -> None:
        # 절 맵은 **정규 형태로 굳혀** 보관한다 — PG는 JSONB라 순서·중복이 자연히 접히는데,
        # 여기서 원형을 들면 같은 설정이 어댑터마다 다른 값으로 비교된다(프로파일은 비교 대상).
        self._profile[profile.anime_id] = replace(
            profile, music_sections=normalize_music_sections(profile.music_sections)
        )

    def get_profile(self, anime_id: int) -> WikiProfile | None:
        return self._profile.get(anime_id)

    # ── source_chunk (비버전 최신본 · 멱등) ─────────────────────────
    def write_source_chunk(self, chunk: SourceChunk) -> ChunkWriteOutcome:
        """멱등 쓰기 — 동일 리비전 스킵 / 리비전 변경 덮어쓰기+재추출 표시 / 신규 쓰기.

        content-addressed by `(anime_id, episode_ordinal, source_revision)`(멱등·내용 주소 식별자). 원본
        리비전 무변경
        회차 재실행은 스킵(중복 산출 0). 변경 회차만 덮어쓰기 + `needs_reextract=True`.
        """
        key = (chunk.anime_id, chunk.episode_ordinal)
        existing = self._chunks.get(key)
        if existing is not None and existing.source_revision == chunk.source_revision:
            return ChunkWriteOutcome.SKIPPED  # 동일 리비전 → 멱등 스킵
        if existing is not None:  # 리비전 변경 → 덮어쓰기 + 재추출 표시
            self._chunks[key] = replace(chunk, needs_reextract=True)
            return ChunkWriteOutcome.OVERWRITTEN
        self._chunks[key] = chunk
        return ChunkWriteOutcome.WRITTEN

    def get_source_chunk(self, anime_id: int, ordinal: int) -> SourceChunk | None:
        return self._chunks.get((anime_id, ordinal))

    def has_source_chunk(self, anime_id: int, ordinal: int, source_revision: str) -> bool:
        """content-addressed 존재 검사(2단 검증 ② — 노드 exists)."""
        existing = self._chunks.get((anime_id, ordinal))
        return existing is not None and existing.source_revision == source_revision

    # ── 수집 상태 ────────────────────────────────────────────────────
    def set_state(self, state: EpisodeCollectionState) -> None:
        self._states[(state.anime_id, state.episode_ordinal)] = state

    def get_states(self, anime_id: int) -> list[EpisodeCollectionState]:
        return [s for (a, _), s in sorted(self._states.items()) if a == anime_id]

    # ── episode_plot_basis(회차 줄거리 원천 판정 — 행이 곧 고정, 0189) ──
    def record_plot_basis(self, decision: PlotBasisDecision) -> PlotBasisDecision:
        """판정을 **없을 때만** 남기고 저장된 판정을 돌려준다(이미 있으면 그것 — 재수집이 못 뒤집는다).

        반환이 넘긴 값이 아닐 수 있다는 것이 계약이다: 같은 회차를 두 잡이 동시에 판정해도 먼저 앉은
        행이 이기고, 호출자는 늘 저장된 쪽을 보고 진행한다(PG는 ON CONFLICT DO NOTHING + 재조회).
        """
        key = (decision.anime_id, decision.episode_ordinal)
        existing = self._plot_basis.get(key)
        if existing is not None:
            return existing
        stored = (
            decision
            if decision.decided_at is not None
            else replace(decision, decided_at=datetime.now(UTC))
        )
        self._plot_basis[key] = stored
        return stored

    def get_plot_basis(self, anime_id: int, ordinal: int) -> PlotBasisDecision | None:
        return self._plot_basis.get((anime_id, ordinal))

    def plot_basis_decisions(self, anime_id: int) -> list[PlotBasisDecision]:
        return [d for (aid, _), d in sorted(self._plot_basis.items()) if aid == anime_id]

    def plot_basis(self, anime_id: int) -> dict[int, str]:
        """회차 → 줄거리 원천(판정이 있는 회차만 — 없는 회차는 위키 원천이다)."""
        return {d.episode_ordinal: d.basis for d in self.plot_basis_decisions(anime_id)}

    # ── asset (이미지·제목) ─────────────────────────────────────────
    def put_image_asset(self, anime_id: int, asset: ImageAsset) -> None:
        self._images[(anime_id, asset.entity_ref)] = asset

    def get_image_assets(self, anime_id: int) -> list[ImageAsset]:
        return [a for (aid, _), a in sorted(self._images.items()) if aid == anime_id]

    # ── 사람이 정한 초상 공개 회차(FDH-355 — 수집이 덮지 않는 자리) ─────────────
    def portrait_overrides(self, anime_id: int) -> dict[str, PortraitRevealOverride]:
        return {cid: o for (aid, cid), o in sorted(self._portrait_overrides.items()) if aid == anime_id}

    def put_portrait_override(self, anime_id: int, override: PortraitRevealOverride) -> None:
        self._portrait_overrides[(anime_id, override.cast_id)] = override

    def delete_portrait_override(self, anime_id: int, cast_id: str) -> bool:
        return self._portrait_overrides.pop((anime_id, cast_id), None) is not None

    def put_character_name(self, anime_id: int, name: CharacterName) -> None:
        self._character_names[(anime_id, name.entity_ref)] = name

    def get_character_names(self, anime_id: int) -> list[CharacterName]:
        return [n for (aid, _), n in sorted(self._character_names.items()) if aid == anime_id]

    def put_character_cast(self, anime_id: int, cast: CharacterCast) -> None:
        self._character_cast[(anime_id, cast.entity_ref)] = cast

    def get_character_cast(self, anime_id: int) -> list[CharacterCast]:
        return [c for (aid, _), c in sorted(self._character_cast.items()) if aid == anime_id]

    def prune_character_cast(self, anime_id: int, keep_refs) -> list[CharacterCast]:
        """이번 수집에 없는 출연 행 회수 — 반환은 지운 행(트리거·관측 재료).

        키가 이름 슬러그 파생이라 소스의 이름 교정이 새 행을 만든다 — 옛 행을 지우지 않으면
        같은 별칭을 두 행이 주장해 대조 사전에서 애매로 죽고(그 인물의 매칭 소실), 유령 본명이
        사전에 남는다. 인물 집합 정본을 자처하는 표는 단조 누적일 수 없다.
        """
        keep = set(keep_refs)
        removed = [
            c
            for (aid, ref), c in sorted(self._character_cast.items())
            if aid == anime_id and ref not in keep
        ]
        for cast in removed:
            del self._character_cast[(anime_id, cast.entity_ref)]
        return removed

    def put_episode_title(self, anime_id: int, title: EpisodeTitle) -> None:
        self._titles[(anime_id, title.ordinal)] = title

    def get_episode_titles(self, anime_id: int) -> list[EpisodeTitle]:
        return [t for (aid, _), t in sorted(self._titles.items()) if aid == anime_id]

    # ── episode_source_mapping (타 소스 → Fandom 통산 · 매핑 불가 교정 큐) ──
    def put_source_mapping(self, mapping: SourceMapping) -> None:
        """매핑 upsert — **수기 우선**(manual 행은 auto 재수집이 덮지 않는다).

        이 보호가 없으면 어드민 확정이 다음 잡의 결정적 매칭 재산출에서 `episode_ordinal=None`으로
        되돌아간다(교정이 매 런 큐로 복귀 = 채널 무용). 같은 규율이 메타 수기 교정에도 있다.
        """
        key = (mapping.anime_id, mapping.source, mapping.source_key)
        existing = self._source_mappings.get(key)
        if (
            existing is not None
            and existing.correction_channel == CHANNEL_MANUAL
            and mapping.correction_channel != CHANNEL_MANUAL
        ):
            return
        self._source_mappings[key] = mapping

    def get_source_mappings(self, anime_id: int) -> list[SourceMapping]:
        return [m for (aid, _, _), m in sorted(self._source_mappings.items()) if aid == anime_id]

    def unmapped_source_queue(self, anime_id: int) -> list[SourceMapping]:
        """매핑 불가 항목(episode_ordinal=None) — 수동 교정 큐(fail-loud, 케이스 28)."""
        return [m for m in self.get_source_mappings(anime_id) if m.episode_ordinal is None]

    def confirm_source_mapping(
        self, anime_id: int, source: str, source_key: str, episode_ordinal: int
    ) -> bool:
        """어드민 확정 소화 — 그 행의 통산을 확정하고 `provenance=manual`로 표시한다.

        반환 = 확정이 성립했는가. 두 가드를 다 넘어야 한다:
          - **큐 행 실재**: 없는 행을 새로 만들지 않는다(오타 키가 영구 매핑으로 남는다).
          - **축 내 실재 회차**: 축 밖 통산으로 확정하면 그 행은 큐에서 빠지는데 결합할 회차가 없어
            제목이 영영 안 붙는다(조용한 구멍). 쓰기 계약 ④의 회차 실재 검증과 같은 규율이다.
        확정된 행은 재수집이 덮지 않는다.
        """
        key = (anime_id, source, source_key)
        existing = self._source_mappings.get(key)
        if existing is None or (anime_id, episode_ordinal) not in self._axis:
            return False
        self._source_mappings[key] = replace(
            existing,
            episode_ordinal=episode_ordinal,
            correction_channel=CHANNEL_MANUAL,
            marker=None,  # 해소분 — fail-loud 사유 소멸(큐에서 자연 제외)
        )
        return True

    # ── anime_meta / anime_meta_episode (작품·회차 메타) ──
    def upsert_anime_meta(self, meta: AnimeMeta) -> AnimeMeta:
        """작품 축 재수집 upsert — **수기 우선 병합**(provenance=manual은 안 덮음)."""
        merged = merge_anime_meta(self._anime_meta.get(meta.anime_id), meta)
        self._anime_meta[meta.anime_id] = merged
        return merged

    def get_anime_meta(self, anime_id: int) -> AnimeMeta | None:
        return self._anime_meta.get(anime_id)

    def upsert_anime_meta_episode(
        self, row: AnimeMetaEpisode, *, authoritative: bool = False
    ) -> AnimeMetaEpisode:
        """회차 축 재수집 upsert — en/ko **각 축 독립**으로 수기 우선 병합.

        `authoritative` = 이번 수집이 그 회차 제목을 확정 판정했다(결측이 기존 수집값을 지운다 —
        오결합 제목의 정정 경로). 병합 규칙 정본은 `meta.merge_episode_meta`다.
        """
        key = (row.anime_id, row.episode_ordinal)
        merged = merge_episode_meta(
            self._anime_meta_episodes.get(key), row, authoritative=authoritative
        )
        self._anime_meta_episodes[key] = merged
        return merged

    def get_anime_meta_episode(self, anime_id: int, ordinal: int) -> AnimeMetaEpisode | None:
        return self._anime_meta_episodes.get((anime_id, ordinal))

    def get_anime_meta_episodes(self, anime_id: int) -> list[AnimeMetaEpisode]:
        return [r for (aid, _), r in sorted(self._anime_meta_episodes.items()) if aid == anime_id]

    def correct_anime_meta(
        self,
        anime_id: int,
        field: str,
        value: str,
        episode_ordinal: int | None = None,
        *,
        at: datetime,
    ) -> bool:
        """수기 교정 저장 — **즉시 반영 + provenance=manual + 교정 시각**(계약 ④의 저장 의미론).

        어드민 표면(SQL 함수 `correct_anime_meta`)은 소유고, 여기서는 그 함수가 이르는
        저장·전이만 재현한다. 파급(로스터 재유도·해당분 재물질화)은 다음 증분 잡이 마커를 감지해
        수행한다(저장과 파급의 분리).

        `at`은 교정 시각이다(프로덕션 = 계약 함수의 `now`) — 소화 완료 클리어의 판별값이라
        기본값을 두지 않는다.

        검증(계약 ④): 값 비공백 · field enum · `episode_*`는 **축 내 실재 회차** 필수 —
        위반은 `MetaCorrectionRejected`(명시 거부).
        """
        if field in ANIME_CORRECTION_FIELDS:
            current = self._anime_meta.get(anime_id) or AnimeMeta(anime_id=anime_id)
            self._anime_meta[anime_id] = apply_anime_correction(current, field, value, at=at)
            return True
        if field not in EPISODE_CORRECTION_FIELDS:
            raise MetaCorrectionRejected(f"교정 대상 필드 어휘 밖: {field!r}")
        if episode_ordinal is None:
            raise MetaCorrectionRejected(f"{field} 교정은 episode_ordinal 필수(계약 ④ 검증)")
        if (anime_id, episode_ordinal) not in self._axis:
            raise MetaCorrectionRejected(f"축에 없는 회차 교정 요청: {episode_ordinal}")
        key = (anime_id, episode_ordinal)
        current_row = self._anime_meta_episodes.get(key) or AnimeMetaEpisode(
            anime_id=anime_id, episode_ordinal=episode_ordinal
        )
        self._anime_meta_episodes[key] = apply_episode_correction(
            current_row, field, value, at=at
        )
        return True

    def pending_meta_corrections(self, anime_id: int) -> list[MetaCorrection]:
        """미소화 교정 마커 목록(0029 부분 인덱스 대응) — 증분 잡 감지 표면.

        각 항목의 `corrected_at`이 소화 완료 클리어의 판별값이다(compare-and-clear).
        """
        pending: list[MetaCorrection] = []
        meta = self._anime_meta.get(anime_id)
        if meta is not None and meta.correction_field is not None:
            pending.append(
                MetaCorrection(
                    anime_id=anime_id, field=meta.correction_field, corrected_at=meta.corrected_at
                )
            )
        for (aid, ordinal), row in sorted(self._anime_meta_episodes.items()):
            if aid == anime_id and row.correction_field is not None:
                pending.append(
                    MetaCorrection(
                        anime_id=anime_id,
                        field=row.correction_field,
                        corrected_at=row.corrected_at,
                        episode_ordinal=ordinal,
                    )
                )
        return pending

    def clear_meta_correction(
        self, anime_id: int, episode_ordinal: int | None, corrected_at: datetime
    ) -> bool:
        """마커 **조건부 클리어**(compare-and-clear). 반환 = 실제로 지웠는가.

        소화를 마친 잡이 **자기가 읽은 교정 시각**을 넘긴다. 그 사이 새 교정이 도착했으면 시각이
        달라 지우지 않고 False를 돌려준다 — 마커가 남아 다음 잡이 재처리한다(조용한 유실 0).
        무조건 클리어 경로를 두지 않으려고 `corrected_at`에 기본값을 두지 않는다.
        """
        if episode_ordinal is None:
            meta = self._anime_meta.get(anime_id)
            if meta is None:
                return False
            updated, cleared = clear_anime_correction(meta, corrected_at=corrected_at)
            self._anime_meta[anime_id] = updated
            return cleared
        row = self._anime_meta_episodes.get((anime_id, episode_ordinal))
        if row is None:
            return False
        updated_row, cleared = clear_episode_correction(row, corrected_at=corrected_at)
        self._anime_meta_episodes[(anime_id, episode_ordinal)] = updated_row
        return cleared

    # ── anime_song (작품 음악 자산 — 곡 목록 원천 2채널) ────────
    def upsert_song(self, song: AnimeSong, *, authoritative: bool = False) -> AnimeSong:
        """곡 자산 upsert — **수기 우선 병합**(재수집이 manual 행을 덮지 않는다, `music.merge_song`).

        키가 (작품, 곡명)이라 재수집이 같은 곡을 두 번 싣지 않는다(멱등 — 증분 잡마다 곡 수가
        늘어나는 형태 차단).
        """
        key = (song.anime_id, song.title)
        merged = merge_song(self._songs.get(key), song, authoritative=authoritative)
        self._songs[key] = merged
        return merged

    def get_songs(self, anime_id: int) -> list[AnimeSong]:
        """작품 곡 자산 전량 — **결정적 순서**(첫 등장 회차 → 곡명). delta append 순서의 축이다."""
        songs = [s for (aid, _), s in self._songs.items() if aid == anime_id]
        return sorted(songs, key=lambda s: (s.span.start, s.title))

    # ── anime_song_issue (카탈로그 미해석 줄 — 0090) ────────────
    def replace_song_issues(self, anime_id: int, issues: tuple[SongIssue, ...]) -> None:
        """작품의 미해석 줄 집합을 **권위적으로 교체**한다(요약 격리와 같은 규율).

        누적하면 위키가 표기를 고쳐 파싱이 성공한 뒤에도 그 줄이 검수 화면에 영원히 남는다 — 행
        수명은 마지막 카탈로그 수집이다.
        """
        self._song_issues[anime_id] = tuple(issues)

    def song_issues(self, anime_id: int) -> list[SongIssue]:
        """작품의 미해석 줄 — 결정적 순서(곡명 → 종류)."""
        rows = self._song_issues.get(anime_id, ())
        return sorted(rows, key=lambda i: (i.title, i.kind))

    def set_roster_resolution(self, anime_id: int, resolution: dict | None) -> bool:
        """로스터 진입점 해소 기록 — **쓰기 주체는 process**인 크로스 슬라이스 접점.

        DDL 소유는 이 슬라이스지만 값의 생산자는 유도 체인이다. 작품 행이 아직 없으면
        (메타 미수집) 빈 행을 만들어 기록만 남긴다 — 기록 소실이 진단을 지운다.
        """
        current = self._anime_meta.get(anime_id) or AnimeMeta(anime_id=anime_id)
        self._anime_meta[anime_id] = replace(current, roster_resolution=resolution)
        return True
