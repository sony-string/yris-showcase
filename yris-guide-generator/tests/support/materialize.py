"""물질화 테스트 빌더 — 상류 산출(delta·엔티티·asset·글로서리·이름정책·필러) 픽스처 주입.

실 LLM·실 임베딩 0. 상류 산출은 전부 픽스처로 주입한다. 실자막·원문은 커밋하지 않는다(원문 비저장).
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING, Any

from pipeline.cast import CastMember
from pipeline.materialize.models import (
    CANON,
    DELTA_KIND_NEW,
    FILLER,
    GLOSSARY_EXACT_MATCH,
    LANG_KO,
    PROV_EXTRACTED,
    AssetRow,
    DeltaRecord,
    EntityNameRow,
    FillerArc,
    GlossaryRow,
    MaterializedView,
    NamePolicyRow,
    NameRevealPendingRow,
    SongLinkRow,
    SummaryRow,
    ViewKey,
    join_regen_instructions,
)
from pipeline.materialize.project import ProjectionContext
from pipeline.process.models import NameSource, ReadingSummary

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

    from pipeline.materialize.harness_loop import HarnessResult, ViewJudgment
    from pipeline.materialize.semantic import SemanticReview


def delta(
    delta_id: str,
    *,
    block: str,
    n: int,
    fold_key: str | None = None,
    anime_id: int = 42,
    text: str = "",
    payload: Mapping[str, Any] | None = None,
    lane: str = CANON,
    filler_arc_id: str | None = None,
    kind: str = DELTA_KIND_NEW,
    provenance: str = PROV_EXTRACTED,
    entity_ids: Sequence[str] = (),
    active: bool = True,
    version: int = 1,
    season: int = 1,
    score_quarantined: bool = False,
    forward_bleed: bool = False,
    hallucination: bool = False,
    hallucination_claims: Sequence[str] = (),
    harness_needs_human: bool = False,
    harness_k_reached: bool = False,
    embedding: Sequence[float] | None = None,
) -> DeltaRecord:
    return DeltaRecord(
        delta_id=delta_id,
        anime_id=anime_id,
        block=block,
        max_episode_touched=n,
        fold_key=fold_key if fold_key is not None else delta_id,
        text=text,
        payload=dict(payload or {}),
        lane=lane,
        filler_arc_id=filler_arc_id,
        kind=kind,
        provenance=provenance,
        entity_ids=tuple(entity_ids),
        active=active,
        version=version,
        season=season,
        score_quarantined=score_quarantined,
        forward_bleed=forward_bleed,
        hallucination=hallucination,
        hallucination_claims=tuple(hallucination_claims),
        harness_needs_human=harness_needs_human,
        harness_k_reached=harness_k_reached,
        embedding=tuple(embedding) if embedding is not None else None,
    )


def filler_delta(delta_id: str, *, block: str, n: int, arc_id: str, **kw: Any) -> DeltaRecord:
    return delta(delta_id, block=block, n=n, lane=FILLER, filler_arc_id=arc_id, **kw)


def arc(arc_id: str, *, start: int, end: int, anime_id: int = 42, group_id: str | None = None) -> FillerArc:
    return FillerArc(arc_id=arc_id, anime_id=anime_id, start=start, end=end, group_id=group_id)


def entity_name(
    entity_id: str,
    surface: str,
    *,
    reveal: int | None,
    lang: str = LANG_KO,
    anime_id: int = 42,
    alias_of: str | None = None,
    is_person: bool = True,
) -> EntityNameRow:
    return EntityNameRow(
        entity_id=entity_id,
        anime_id=anime_id,
        lang=lang,
        surface=surface,
        reveal_episode=reveal,
        alias_of=alias_of,
        is_person=is_person,
    )


def asset(
    entity_id: str,
    s3_key: str,
    *,
    reveal: int | None,
    anime_id: int = 42,
    identity_reveal_suspect: bool = False,
    enabled: bool = True,
) -> AssetRow:
    """이미지 자산 행 — 값은 **S3 객체 키**다(완성 URL 아님. URL 변환은 서빙 계층 몫)."""
    return AssetRow(
        entity_id=entity_id,
        anime_id=anime_id,
        s3_key=s3_key,
        reveal_episode=reveal,
        identity_reveal_suspect=identity_reveal_suspect,
        enabled=enabled,
    )


def glossary(
    entity_id: str,
    surface_en: str,
    *,
    display_ko: str | None,
    lang: str = LANG_KO,
    anime_id: int = 42,
    provenance: str = GLOSSARY_EXACT_MATCH,
    is_person: bool = True,
    is_superseded: bool = False,
    match_stage: str = "",
    first_episode: int | None = None,
) -> GlossaryRow:
    return GlossaryRow(
        entity_id=entity_id,
        anime_id=anime_id,
        lang=lang,
        surface_en=surface_en,
        display_ko=display_ko,
        provenance=provenance,
        match_stage=match_stage,
        is_person=is_person,
        is_superseded=is_superseded,
        first_episode=first_episode,
    )


def name_policy(
    name_key: str,
    surface: str,
    *,
    reveal_start: int | None,
    anime_id: int = 42,
    auto_activated: bool = False,
    surfaces: Sequence[str] = (),
    source: NameSource = NameSource.REGISTRY,
) -> NamePolicyRow:
    # source는 단일 정의(process 소유) 필수 필드 — 물질화 소비는 값을 읽지 않으나 계약 통일상 채운다.
    return NamePolicyRow(
        anime_id=anime_id,
        name_key=name_key,
        surface=surface,
        reveal_start=reveal_start,
        source=source,
        auto_activated=auto_activated,
        surfaces=tuple(surfaces),
    )


def song_link(
    song_key: str,
    title: str,
    *,
    artist: str | None = None,
    episode: int = 1,
    youtube_url: str | None = None,
    spotify_url: str | None = None,
    anime_id: int = 42,
    delta_id: str = "",
) -> SongLinkRow:
    """삽입곡 링크 상태 픽스처 — URL None = 승인 링크 부재(fallback 검색 URL 경로)."""
    return SongLinkRow(
        song_key=song_key,
        anime_id=anime_id,
        title=title,
        artist=artist,
        episode=episode,
        youtube_url=youtube_url,
        spotify_url=spotify_url,
        delta_id=delta_id,
    )


def summary(
    summary_key: str,
    *,
    kind: str,
    unit_id: str,
    boundary_n: int,
    text: str,
    anime_id: int = 42,
    version: str = "v1",
    source_delta_ids: Sequence[str] = (),
) -> SummaryRow:
    return SummaryRow(
        summary_key=summary_key,
        anime_id=anime_id,
        kind=kind,
        unit_id=unit_id,
        boundary_n=boundary_n,
        text=text,
        version=version,
        source_delta_ids=tuple(source_delta_ids),
    )


class FixtureLlm:
    """고정 픽스처 번역 LLM(실 LLM 0) — localize 결정적 재현.

    `table`(입력 문자열 → 산출) 우선, 없으면 `default`(문자열 접두). `fail_on`에 든 입력은 실패
    (예외) — 번역 실패 경로 재현. `calls`에 호출 입력을 남긴다(캐시 검증).

    **구조화 채널만 갖는다**(`complete_structured` — `{reasoning, text}`). 산문 채널 메서드를 두면
    localize가 그쪽으로 돌아가도 스위트가 초록으로 지나가고, 그 회귀가 곧 게시 본문 오염이다.
    `reasoning`도 채워 돌려준다 — 비워 두면 소비처가 그 필드를 읽어도 티가 안 난다.

    `leak`을 주면 그 문자열을 `reasoning`에 싣는다(모델의 숙고·편집 라벨 재현). 게시 본문에 그것이
    섞이지 않는다는 단정의 재료다.
    """

    def __init__(
        self,
        *,
        table: dict[str, str] | None = None,
        default: str | None = None,
        fail_on: set[str] | None = None,
        raise_on_fail: bool = True,
        leak: str = "이 낱말은 A·B 후보가 있었고 A로 정했다.",
    ) -> None:
        self.table = table or {}
        self.default = default
        self.fail_on = fail_on or set()
        self.raise_on_fail = raise_on_fail
        self.leak = leak
        self.calls: list[str] = []

    def complete_structured(
        self, *, model: str, system: str, user: str, schema, purpose: str = ""
    ) -> str:
        self.calls.append(user)
        # localize_user_prompt은 "[text] <원문>" 형태 — 원문만 추출해 표를 찾는다.
        source = user.split("[text] ", 1)[-1] if "[text] " in user else user
        if source in self.fail_on:
            if self.raise_on_fail:
                msg = f"fixture 번역 실패: {source}"
                raise RuntimeError(msg)
            return self._envelope("")
        if source in self.table:
            return self._envelope(self.table[source])
        if self.default is not None:
            return self._envelope(f"{self.default}{source}")
        return self._envelope(source)  # 항등(이미 대상 언어 문자열 통과)

    def _envelope(self, text: str) -> str:
        return json.dumps({"reasoning": self.leak, "text": text}, ensure_ascii=False)


class FixtureSemanticLlm:
    """의미 누수 자문 픽스처 — **구조화 채널**(`complete_structured`) 재현. 실 LLM 0.

    `raw`를 주면 그 문자열을 그대로 돌려준다(산문 응답·깨진 JSON 등 계약 위반 재현용). 주지 않으면
    판정 3종(누수·심각도·근거)으로 계약에 맞는 JSON을 만든다. `calls`에 user 메시지를,
    `schemas`에 강제된 스키마를 남긴다 — 언어 지시(`[lang]`)가 실제로 실렸는지, 그리고 강제가
    실제로 걸렸는지를 보는 두 축이다.
    """

    def __init__(
        self,
        *,
        leak: bool = False,
        severity: str = "none",
        evidence: Sequence[Mapping[str, Any]] = (),
        raw: str | None = None,
        fail: bool = False,
    ) -> None:
        self.leak = leak
        self.severity = severity
        self.evidence = [dict(e) for e in evidence]
        self.raw = raw
        self.fail = fail
        self.calls: list[str] = []
        self.schemas: list[Any] = []

    def complete_structured(self, *, model: str, system: str, user: str, schema, purpose="") -> str:
        self.calls.append(user)
        self.schemas.append(schema)
        if self.fail:
            msg = "fixture semantic 호출 실패"
            raise RuntimeError(msg)
        if self.raw is not None:
            return self.raw
        return json.dumps(
            {"leak_suspected": self.leak, "severity": self.severity, "evidence": self.evidence},
            ensure_ascii=False,
        )




# ── 압축 카드 생산 단계(조립 앞) ──────────────────────────────────────
FIXTURE_MODEL_ID: tuple[tuple[str, str], ...] = (
    ("generation", "gemini-3.5-flash"),
    ("scoring", "gemini-3.1-pro"),
)


def produce_cards(repo, *, key: ViewKey, config, llm=None, model_identity=FIXTURE_MODEL_ID,
                  render_prompts=None):
    """그 좌표의 압축 카드를 **원어 조립과 같은 산식**으로 만든다(EN-first — 생산은 조립 안 단계).

    생산 산출만 보고 싶은 테스트의 우회 입구다. 반환은 옛 생산 노드의 RunResult와 같은 모양
    (isolated·detail)이라 기존 단정이 그대로 산다 — 프로덕션 경로는 `assemble_view(...,
    summary_llm=...)`이 같은 함수(`_ensure_compaction_card`)를 지나는 것뿐이다.
    """
    from orchestration.nodes import RunResult
    from pipeline.materialize.localize import Localizer
    from pipeline.materialize.models import LANG_EN
    from pipeline.materialize.node import (
        RenderPrompts,
        _ensure_compaction_card,
        build_prefix,
        card_present,
    )

    prompts = render_prompts or RenderPrompts(
        localize=Localizer(FixtureLlm(), model="gemini-3.5-flash").prompt_version
    )
    en_key = ViewKey(
        anime_id=key.anime_id, boundary_n=key.boundary_n, lang=LANG_EN, block_type=key.block_type
    )
    prefix = build_prefix(
        en_key, repo=repo, config=config, model_identity=model_identity, render_prompts=prompts
    )
    needed = prefix.compaction_ref is not None and not card_present(prefix.compaction_ref)
    refreshed, _rows, discard, leaks = _ensure_compaction_card(
        en_key,
        prefix,
        summaries=repo.summaries(key.anime_id),
        repo=repo,
        config=config,
        policy_rows=repo.name_policy(key.anime_id),
        summary_llm=llm,
    )
    produced = needed and not discard and card_present(refreshed.compaction_ref)
    return RunResult(
        output_hash=(refreshed.compaction_ref or ("", "", ""))[2],
        isolated=bool(discard),
        detail={
            "needed": prefix.compaction_ref is not None,
            "produced": produced,
            "discarded": bool(discard),
            "reason": discard,
            # 카드가 품은 마스킹 대상 이름 수 — 폐기가 아니라 관측(게시 게이트가 가린다).
            "leaks": leaks,
        },
    )

def _summary_row(stored: ReadingSummary) -> SummaryRow:
    """process 요약 레코드 → 물질화 읽기 표면(프로덕션 브리지와 같은 변환)."""
    return SummaryRow(
        summary_key=stored.summary_key,
        anime_id=stored.anime_id,
        kind=stored.kind.value,
        unit_id=stored.unit_id,
        boundary_n=stored.boundary_n,
        text=stored.text,
        version=stored.version,
        source_delta_ids=tuple(stored.source_delta_ids),
    )

@dataclass
class InMemoryMaterializeRepo:
    """상류 읽기(픽스처) + `materialized_view` 인메모리 쓰기 — 실 DB 0·DynamoDB 직접 쓰기 0."""

    deltas: list[DeltaRecord] = field(default_factory=list)
    names: list[EntityNameRow] = field(default_factory=list)
    asset_rows: list[AssetRow] = field(default_factory=list)
    # 출연 목록(표출 게이트 대조 정본) — 기본 빈 목록 = 게이트 비활성(종전 동작 그대로).
    cast_rows: list[CastMember] = field(default_factory=list)
    glossary_rows: list[GlossaryRow] = field(default_factory=list)
    # 어드민이 무른 등재의 (원어 표면, KO 표기)(작품별) — 캐시 스테일 판정 픽스처.
    withdrawn_pairs: dict[int, set[tuple[str, str]]] = field(default_factory=dict)
    policy_rows: list[NamePolicyRow] = field(default_factory=list)
    summary_rows: list[SummaryRow] = field(default_factory=list)
    arcs: list[FillerArc] = field(default_factory=list)
    song_rows: list[SongLinkRow] = field(default_factory=list)
    context: ProjectionContext = field(default_factory=lambda: ProjectionContext(anime_title="테스트작"))
    views: dict[tuple[int, int, str, str], MaterializedView] = field(default_factory=dict)
    # 재생성 예약(어드민 명령 소화) — 프로덕션 슬롯과 같은 수명(다음 쓰기까지).
    regen_reserved: set[tuple[int, int, str, str]] = field(default_factory=set)
    regen_instructions: dict[tuple[int, int, str, str], str] = field(default_factory=dict)
    # 출연 게이트 관측(작품 축 1행 — 전이·드롭 목록 영속의 인메모리 대응).
    cast_gate_outcomes: dict[int, Any] = field(default_factory=dict)
    # 카드 출처 곁표 — 뷰 키 → 행 목록(판 묶음 없음 — 이 픽스처에는 판 축이 없다).
    card_source_rows: dict[tuple[int, int, str, str], list[dict[str, Any]]] = field(default_factory=dict)
    # 블록요약 — process 소유 테이블의 block-summary 행. 물질화만 쓰고 재사용 판정에 읽는다.
    block_summaries: dict[str, ReadingSummary] = field(default_factory=dict)
    # 사용 기록(능력표) — (작품, 블록) → fold 키 → 회차. 기본 빈 = 기록 없음(종전 동작).
    usage_rows: dict[tuple[int, str], dict[str, tuple[int, ...]]] = field(default_factory=dict)
    # 회차 등장 근거(능력표) — 작품 → 회차 → ((수집 캐릭터 참조, 근거), …). 기본 빈 = 근거 없음.
    presence_rows: dict[int, dict[int, tuple[tuple[str, str], ...]]] = field(default_factory=dict)
    # 원어 이름 첫 호출(단독 별칭 초상 하한) — 작품 → 출연 인물 참조 → 회차. 기본 빈 = 호출 근거 없음.
    native_call_rows: dict[int, dict[str, int]] = field(default_factory=dict)
    # 공개 회차 기록 행(어드민 저장이 쓴다) — 기본 빈 = 기록 없음(종전 동작).
    reveal_rows: list[NameRevealPendingRow] = field(default_factory=list)

    def active_deltas(self, anime_id: int, block: str) -> list[DeltaRecord]:
        return [d for d in self.deltas if d.anime_id == anime_id and d.block == block and d.active]

    def usage_marks(self, anime_id: int, block: str) -> dict[str, tuple[int, ...]]:
        return dict(self.usage_rows.get((anime_id, block), {}))

    def episode_presence(self, anime_id: int) -> dict[int, tuple[tuple[str, str], ...]]:
        return dict(self.presence_rows.get(anime_id, {}))

    def cast_native_calls(self, anime_id: int) -> dict[str, int]:
        return dict(self.native_call_rows.get(anime_id, {}))

    def entity_names(self, anime_id: int, lang: str) -> list[EntityNameRow]:
        return [n for n in self.names if n.anime_id == anime_id and n.lang == lang]

    def assets(self, anime_id: int) -> list[AssetRow]:
        return [a for a in self.asset_rows if a.anime_id == anime_id]

    def character_cast(self, anime_id: int) -> list[CastMember]:
        return [c for c in self.cast_rows if c.entity_ref.startswith(f"{anime_id}:")]

    def cast_gate_outcome(self, anime_id: int):
        return self.cast_gate_outcomes.get(anime_id)

    def put_cast_gate_outcome(self, outcome) -> None:
        self.cast_gate_outcomes[outcome.anime_id] = outcome

    def glossary(self, anime_id: int, lang: str) -> list[GlossaryRow]:
        return [g for g in self.glossary_rows if g.anime_id == anime_id and g.lang == lang]

    def withdrawn_notations(self, anime_id: int) -> frozenset[tuple[str, str]]:
        return frozenset(self.withdrawn_pairs.get(anime_id, ()))

    def name_policy(self, anime_id: int) -> list[NamePolicyRow]:
        return [p for p in self.policy_rows if p.anime_id == anime_id]

    def summaries(self, anime_id: int) -> list[SummaryRow]:
        """작품 요약 행 전량 — **블록요약 포함**이다(프로덕션 브리지와 같은 표면).

        둘을 갈라 두면 조립이 「카드가 없다」고 보는데 생산은 「있다」고 보는 조합이 픽스처에서만
        성립해, 실물에서 나던 결함이 테스트에서 재현되지 않는다.
        """
        rows = [s for s in self.summary_rows if s.anime_id == anime_id]
        rows += [
            _summary_row(stored)
            for stored in self.block_summaries.values()
            if stored.anime_id == anime_id
        ]
        return rows

    def write_block_summary(self, summary: ReadingSummary) -> None:
        self.block_summaries[summary.summary_key] = summary

    def filler_arcs(self, anime_id: int) -> list[FillerArc]:
        return [a for a in self.arcs if a.anime_id == anime_id]

    def song_links(self, anime_id: int) -> list[SongLinkRow]:
        return [s for s in self.song_rows if s.anime_id == anime_id]

    def projection_context(self, key: ViewKey) -> ProjectionContext:
        # 뷰 언어는 키에서 온다(프로덕션 브리지와 같은 축) — 레인별로 다른 값이라 픽스처가 고정하면
        # 언어 의존 프로젝션(삽입곡 설명)이 테스트에서만 무력화된다.
        return replace(self.context, lang=key.lang)

    def put_card_sources(self, key: ViewKey, rows) -> None:
        # 이 픽스처는 판 축이 없다 — 묶을 판 번호 없이 뷰 키별로 싣는다(판 묶음은 뷰 슬롯 테스트가 본다).
        self.card_source_rows[(key.anime_id, key.boundary_n, key.lang, key.block_type)] = [
            dict(row) for row in rows
        ]

    def copy_card_sources(self, source: ViewKey, target: ViewKey) -> None:
        rows = self.card_source_rows.get(
            (source.anime_id, source.boundary_n, source.lang, source.block_type)
        )
        if rows:
            self.card_source_rows[(target.anime_id, target.boundary_n, target.lang, target.block_type)] = [
                dict(row) for row in rows
            ]

    def write_view(self, view: MaterializedView) -> None:
        marker = (view.key.anime_id, view.key.boundary_n, view.key.lang, view.key.block_type)
        self.regen_reserved.discard(marker)  # 예약 수명 = 재생성 1회.
        self.regen_instructions.pop(marker, None)
        self.views[marker] = view

    def get_view(self, key: ViewKey) -> MaterializedView | None:
        return self.views.get((key.anime_id, key.boundary_n, key.lang, key.block_type))

    def stored_input_hash(self, key: ViewKey) -> str | None:
        if (key.anime_id, key.boundary_n, key.lang, key.block_type) in self.regen_reserved:
            return None  # 재생성 예약 — 프로덕션 슬롯과 같은 의미론(판별 ②·2단 검증 둘 다 재생성).
        v = self.get_view(key)
        return v.input_hash if v is not None else None

    def request_view_regen(self, request) -> bool:
        marker = (
            request.key.anime_id,
            request.key.boundary_n,
            request.key.lang,
            request.key.block_type,
        )
        if marker not in self.views:
            return False
        self.regen_reserved.add(marker)
        merged = join_regen_instructions(self.regen_instructions.get(marker), request.instruction)
        if merged:
            self.regen_instructions[marker] = merged
        return True

    def regen_instruction(self, key: ViewKey) -> str | None:
        return self.regen_instructions.get((key.anime_id, key.boundary_n, key.lang, key.block_type))

    def view_markers(self) -> list[tuple[int, int, str, str]]:
        return list(self.views)

    def name_reveal_pending(self, anime_id: int) -> list[NameRevealPendingRow]:
        return [row for row in self.reveal_rows if row.key.anime_id == anime_id]

    def resolve_name_reveal_pending(self, key: ViewKey, rows: Sequence[NameRevealPendingRow]) -> None:
        read = {(row.name_key, row.recorded_at) for row in rows}
        self.reveal_rows = [
            row for row in self.reveal_rows if row.key != key or (row.name_key, row.recorded_at) not in read
        ]

    def view_pass1_digests(self, anime_id: int) -> dict[tuple[int, int, str, str], str]:
        """판별 ② 1패스 비교 기준 — 빈 값 행은 담지 않는다(프로덕션 슬롯과 같은 계약)."""
        return {
            marker: view.prefix_pass1_digest
            for marker, view in self.views.items()
            if marker[0] == anime_id and view.prefix_pass1_digest
        }


class FixtureSummaryLlm:
    """고정 픽스처 요약 LLM(실 LLM 0) — 압축 카드 산출·콜 계측.

    `calls`에 압축 입력(그룹별 항목 프로즈)을 남긴다 — 「압축 근거 = 뷰에 실린 항목」 단정과 콜
    증가량 단정의 재료다. 물질화는 `compact_cards`만 부른다 — 롤링·재통합·recap 압축을 부르면
    즉시 터진다(구동 경로가 갈라진 것을 조용히 넘기지 않는다).

    `fn`은 (그룹 목록) → 카드 목록. 미주입이면 그룹마다 `text`를 제목으로 카드 1장을 낸다(개수·그룹
    번호 계약 만족). 개수·순서를 어기는 산출은 `fn`으로 주입해 폴백 경로를 본다.
    """

    def __init__(self, *, text: str = "compacted card", fn=None) -> None:
        self.text = text
        self.fn = fn
        self.calls: list[tuple[tuple[str, ...], ...]] = []
        # 압축 콜에 실린 블록 슬러그 — 블록 성격이 콜까지 전달되는지의 단정 재료.
        self.blocks: list[str] = []
        self.length_rules: list[tuple[int, str]] = []

    def roll(self, previous: str, episode_delta: str, *, violation: str = "") -> str:
        raise NotImplementedError(self.__class__.__name__)

    def reintegrate(self, delta_texts: Sequence[str], *, violation: str = "") -> str:
        raise NotImplementedError(self.__class__.__name__)

    def compact(self, delta_texts: Sequence[str]) -> str:
        raise NotImplementedError(self.__class__.__name__)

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
        self.calls.append(tuple(tuple(group) for group in groups))
        self.blocks.append(block)
        self.length_rules.append((max_chars, violation))
        if self.fn is not None:
            return self.fn(groups)
        return [
            {"group": index, "title": f"{self.text} {index}", "description": " / ".join(group)}
            for index, group in enumerate(groups, start=1)
        ]


class FixtureViewJudge:
    """고정 판정 뷰층 심판(실 LLM 0) — 라운드별 판정 스크립트. 통합 시 치환 —."""

    def __init__(self, judgments: Sequence[ViewJudgment]) -> None:
        self._judgments = list(judgments)
        self._i = 0

    def judge_view(self, view: dict, *, context: dict) -> ViewJudgment:
        j = self._judgments[min(self._i, len(self._judgments) - 1)]
        self._i += 1
        return j


@dataclass
class RecordingQualitySink:
    """quality_review 기록 수집(루프 종료 시 호출) — 통합 시 치환 —.

    `content_id` = 뷰 대상의 content-addressed 축 = 프로즈 영향 해시(멱등 키).
    """

    records: list[tuple[ViewKey, HarnessResult, str]] = field(default_factory=list)

    def record_view_review(self, key: ViewKey, result: HarnessResult, *, content_id: str) -> None:
        self.records.append((key, result, content_id))


@dataclass
class RecordingSemanticSink:
    """의미 누수 자문 기록 수집(비차단)."""

    reviews: list[SemanticReview] = field(default_factory=list)

    def record(self, reviews: Sequence[SemanticReview]) -> None:
        self.reviews.extend(reviews)
