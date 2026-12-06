"""publish 테스트 픽스처 — 계약 표면·게시 상태 머신의 결정적 기판(픽스처 규율).

상류 산출(materialized_view 상태·위험 신호·payload·delta provenance·glossary·enrichment·mapping
issue)은 **픽스처 주입**(실행 결합 금지). 원본 테이블은 여기 dataclass가 in-memory
표현이며, 정본 DDL은 타 슬라이스 소유(통합 시 치환):
  - materialized_view = · glossary_entry =
  - enrichment_candidate = · subtitle_mapping_issue = (오케스트레이터 확정: 생산자 소유)

금지: 실자막·원문 픽스처("링크만") · 4튜플·400KB 검증 재구현(산출 신뢰).
"""

from __future__ import annotations

import uuid
from datetime import UTC, datetime
from typing import TYPE_CHECKING, Any

from contracts.store import MaterializedViewRow, ViewKey
from contracts.store_memory import (
    EnrichmentRow,
    GlossaryRow,
    InMemoryContractStore,
    MappingIssueRow,
)
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import MutableClock, seq_id_gen  # noqa: F401 - 재수출(테스트 공용)

if TYPE_CHECKING:
    from collections.abc import Callable

    from orchestration.nodes import NodeContext
    from orchestration.store import ReviewCommand

_EPOCH = datetime(2026, 7, 22, 12, 0, 0, tzinfo=UTC)


# ── 스토어 조립 ──────────────────────────────────────────────────────
def make_contract_store(
    *,
    id_gen: Callable[[], uuid.UUID] | None = None,
    meta_source: Any | None = None,
    link_source: Any | None = None,
    source_mapping_source: Any | None = None,
    manual_term_source: Any | None = None,
    subtitle_status_source: Any | None = None,
    song_catalog_source: Any | None = None,
    summary_isolation_source: Any | None = None,
    quality_source: Any | None = None,
    reason_source: Any | None = None,
) -> tuple[InMemoryContractStore, InMemoryJobStore]:
    """계약 스토어 + 공유 명령 스토어(InMemoryJobStore) 조립. id_gen 미지정=결정적 seq.

    `meta_source`·`link_source`·`source_mapping_source`·`manual_term_source`·`song_catalog_source`·
    `summary_isolation_source`는 **생산자 스토어를 그대로 꽂는다**(collect `InMemoryCollectStore` ·
    process `InMemorySongLinkStore`·`ProcessTables`) — `v_anime_meta`·`v_song_link`·
    `v_source_mapping`·`v_song_review_queue`·`v_summary_isolation`·쓰기 ④⑤⑥은 그 위의 표면이라
    픽스처 쌍둥이를 두면 계약 표면과 파이프라인의 판정이 갈린다. 미주입 = 그 표면 미배선.
    """
    job_store = InMemoryJobStore()
    store = InMemoryContractStore(
        job_store=job_store,
        id_gen=id_gen or seq_id_gen(1),
        meta_source=meta_source,
        link_source=link_source,
        source_mapping_source=source_mapping_source,
        manual_term_source=manual_term_source,
        subtitle_status_source=subtitle_status_source,
        song_catalog_source=song_catalog_source,
        summary_isolation_source=summary_isolation_source,
        quality_source=quality_source,
        reason_source=reason_source,
    )
    return store, job_store


# ── materialized_view 행 빌더(소유 — 픽스처) ────────────────────
def view_row(
    *,
    anime_id: int = 42,
    boundary_n: int = 1,
    lang: str = "ko",
    block_type: str = "episode-summary",
    status: str = "draft",
    input_hash: str = "hash-v1",
    payload: dict[str, Any] | None = None,
    signal_forward_bleed: bool = False,
    signal_harness: bool = False,
    signal_enriched_auto: bool = False,
    signal_name_auto: bool = False,
    signal_masking_fallback: bool = False,
    signal_isolation: bool = False,
    gate1_passed: bool = True,
    gate2_passed: bool = True,
    isolation_marker: str | None = None,
    approved_at: datetime | None = None,
    published_at: datetime | None = None,
    is_succession: bool = False,
    prose_input_hash: str = "",
    harness_stop_reason: str = "",
    mask_token_count: int = 0,
    masked_surfaces: tuple[str, ...] = (),
    generated_trace_id: str | None = None,
    created_at: datetime | None = None,
    version_published_at: datetime | None = None,
) -> MaterializedViewRow:
    return MaterializedViewRow(
        key=ViewKey(anime_id, boundary_n, lang, block_type),
        status=status,
        input_hash=input_hash,
        payload=payload if payload is not None else {"title": f"N{boundary_n} 요약", "body": "..."},
        signal_forward_bleed=signal_forward_bleed,
        signal_harness=signal_harness,
        signal_enriched_auto=signal_enriched_auto,
        signal_name_auto=signal_name_auto,
        signal_masking_fallback=signal_masking_fallback,
        signal_isolation=signal_isolation,
        gate1_passed=gate1_passed,
        gate2_passed=gate2_passed,
        isolation_marker=isolation_marker,
        approved_at=approved_at,
        published_at=published_at,
        is_succession=is_succession,
        prose_input_hash=prose_input_hash,
        harness_stop_reason=harness_stop_reason,
        mask_token_count=mask_token_count,
        masked_surfaces=masked_surfaces,
        generated_trace_id=generated_trace_id,
        created_at=created_at,
        version_published_at=version_published_at,
    )


def key_dict(row: MaterializedViewRow) -> dict[str, Any]:
    """MaterializedViewRow → view_keys JSONB 원소(4튜플)."""
    return row.key.as_dict()


def source_sibling(row: MaterializedViewRow, *, status: str = "approved") -> MaterializedViewRow:
    """번역 행의 원어(EN) 형제 행 — KO 승인 시나리오의 공통 선행.

    promote_views 승인은 동반 가드(0156)로 원어 형제의 승인 계열을 요구한다 — 번역 뷰만 세운
    픽스처는 승인에서 전량 거부된다. EN-first 파이프라인에서 번역 행은 원어 확정본 없이는 생기지
    않으므로, 형제를 함께 세우는 쪽이 실제 상태다.
    """
    return view_row(
        anime_id=row.key.anime_id,
        boundary_n=row.key.boundary_n,
        lang="en",
        block_type=row.key.block_type,
        status=status,
        input_hash=f"{row.input_hash}-src",
    )


# ── 백킹 행 빌더(타 슬라이스 소유 — 픽스처) ────────────────────────────
def glossary_row(
    *,
    entity_id: str = "jjk:gojo",
    anime_id: int = 42,
    lang: str = "ko",
    surface_en: str = "Gojo Satoru",
    display_ko: str | None = "고죠 사토루",
    is_person: bool = True,
    provenance: str = "llm-generated",
    match_stage: str = "llm-judge",
    exposure_count: int = 10,
    first_appearance_ordinal: int | None = None,
) -> GlossaryRow:
    return GlossaryRow(
        entity_id=entity_id,
        anime_id=anime_id,
        lang=lang,
        surface_en=surface_en,
        display_ko=display_ko,
        is_person=is_person,
        provenance=provenance,
        match_stage=match_stage,
        exposure_count=exposure_count,
        first_appearance_ordinal=first_appearance_ordinal,
    )


def enrichment_row(
    *,
    candidate_id: uuid.UUID | None = None,
    anime_id: int = 42,
    episode_n: int = 5,
    block_type: str = "episode-summary",
    confidence_score: float | None = 0.62,
    condition_line_cite: bool = True,
    condition_confidence: bool = False,  # 미통과(T 미달) → pending_human 큐(기본)
    condition_no_forward_bleed: bool = True,
    condition_harness: bool = True,
    condition_no_new_entity: bool = True,
    status: str = "pending_human",
    delta_payload: dict[str, Any] | None = None,
    line_anchors: list[int] | None = None,
    t_snapshot: float | None = 0.8,
    harness_stop_reason: str | None = "pass",
    harness_findings: list[dict[str, Any]] | None = None,
) -> EnrichmentRow:
    # 기본 후보는 **내용이 있는** 행이다 — 빈 payload를 기본값으로 두면 내용 열을 보는 단정이
    # 전부 빈 값 대조가 되어 「실어 나르지 않는다」와 「실을 것이 없다」가 구별되지 않는다.
    return EnrichmentRow(
        candidate_id=candidate_id or uuid.UUID(int=9001),
        anime_id=anime_id,
        episode_n=episode_n,
        block_type=block_type,
        confidence_score=confidence_score,
        condition_line_cite=condition_line_cite,
        condition_confidence=condition_confidence,
        condition_no_forward_bleed=condition_no_forward_bleed,
        condition_harness=condition_harness,
        condition_no_new_entity=condition_no_new_entity,
        status=status,
        delta_payload=delta_payload
        if delta_payload is not None
        else {
            "block_type": block_type,
            "content": "고죠가 영역 전개를 처음으로 사용한다",
            "entity_refs": ["42:character:gojo-satoru"],
        },
        line_anchors=line_anchors if line_anchors is not None else [12, 48],
        t_snapshot=t_snapshot,
        harness_stop_reason=harness_stop_reason,
        harness_findings=harness_findings if harness_findings is not None else [],
    )


def mapping_issue_row(
    *,
    anime_id: int = 42,
    source: str = "subs",
    entry: str = "anilist-12345",
    file: str = "[Group] Show - 05.ass",
    entry_url: str = "https://subs.example/entry/12345",
    file_url: str = "https://subs.example/entry/12345/files/05.ass",
    parser_candidates: list[Any] | None = None,
    is_resolved: bool = False,
) -> MappingIssueRow:
    """subtitle_mapping_issue 행(정본 — 로컬 픽스처, 통합 시 치환). 링크·파일명만(원문 비저장 무저촉)."""
    return MappingIssueRow(
        anime_id=anime_id,
        source=source,
        entry=entry,
        file=file,
        entry_url=entry_url,
        file_url=file_url,
        parser_candidates=parser_candidates if parser_candidates is not None else [5],
        is_resolved=is_resolved,
    )


# ── NodeContext(명령 소화 테스트용 — digest_commands 입력) ──────
def node_context(anime_id: int = 42) -> NodeContext:
    """명령 소화 디스패치(digest_commands)에 넘길 최소 NodeContext(job.anime_id만 소비)."""
    from observability.trace import CollectingAlertSink, RunObserver
    from orchestration.job import EpisodeRange, JobSpec, JobType
    from orchestration.nodes import NodeContext

    from tests.support.builders import config_snapshot

    spec = JobSpec(
        job_id=uuid.UUID(int=7000),
        job_type=JobType.INCREMENTAL,
        anime_id=anime_id,
        episode_range=EpisodeRange.empty(),
    )
    return NodeContext(
        job=spec,
        config=config_snapshot(),
        observer=RunObserver(trace_id="run-digest", sink=CollectingAlertSink()),
    )


# ── 픽스처 소화기(타 슬라이스 소유 로직 — 통합 시 치환) ─────────────────
def mapping_correct_digester(store: InMemoryContractStore) -> Callable[..., bool]:
    """mapping_correct 소화기(정본 — 로컬 픽스처).

    소화 = subtitle_mapping_issue.is_resolved=true(= episode_axis subs 행 provenance=manual 기록의
    로컬 대역). 무LLM·멱등. 통합 시 실 소화기로 치환.
    """

    def _digest(command: ReviewCommand, _ctx: NodeContext) -> bool:
        tk = command.target_key
        key = (int(tk["anime_id"]), str(tk["source"]), str(tk["entry"]), str(tk["file"]))
        row = store.get_mapping_issue(key)
        if row is None:
            return False  # 대상 부재 = 비차단 잔존.
        row.is_resolved = True  # episode_axis provenance=manual의 로컬 대역(is_resolved=true).
        return True

    return _digest


def enrich_reject_digester(store: InMemoryContractStore, labels: list[uuid.UUID]) -> Callable[..., bool]:
    """enrich_reject 소화기(정본 — 로컬 픽스처).

    소화 = enrichment_candidate `rejected` 전이 + 신뢰도 축 라벨 수확(labels에 candidate_id 기록).
    통합 시 실 소화기로 치환.
    """

    def _digest(command: ReviewCommand, _ctx: NodeContext) -> bool:
        cand_id = uuid.UUID(str(command.target_key["candidate_id"]))
        row = store.get_enrichment(cand_id)
        if row is None:
            return False
        row.status = "rejected"  # inert/pending_human → rejected(사람 기각, F5).
        labels.append(cand_id)  # 신뢰도 축 부정 라벨 수확(T 단계적 개방 입력).
        return True

    return _digest
