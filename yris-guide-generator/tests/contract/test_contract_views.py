"""계약 뷰·enum 표면 검증 — 컬럼·타입·필터가 문면과 일치하는지(병렬 소비자 계약 고정).

이 슬라이스는 어드민(29·30)이 소비할 계약 표면의 소유자라 컬럼·시그니처 정확성이 최우선이다.
뷰 행 dataclass 필드 집합·enum 값 집합이 계약 문면과 어긋나면 소비자 DTO가 깨진다.
"""

from __future__ import annotations

from dataclasses import fields
from datetime import UTC, datetime

from contracts import enums
from contracts.store import (
    AnimeMetaRow,
    CanonReviewRow,
    EnrichmentQueueRow,
    GlossaryEntryRow,
    PromotionQueueRow,
    ReviewQueueRow,
    SongLinkRow,
)
from contracts.views import AnimeJobProgressRow, JobStatusRow

from tests.support.publish_fixtures import (
    enrichment_row,
    glossary_row,
    make_contract_store,
    mapping_issue_row,
    view_row,
)

_AT = datetime(2026, 7, 22, 21, 0, 0, tzinfo=UTC)


def _field_names(dc: type) -> set[str]:
    return {f.name for f in fields(dc)}


def test_view_row_column_sets_match_spec_section3() -> None:
    # 각 뷰 컬럼 집합 계약 고정(29·30 소비 DTO 기준).
    assert _field_names(JobStatusRow) == {
        "job_id", "anime_id", "job_type", "current_stage", "stage_states",
        "status", "failure_reason", "started_at", "finished_at",
        # 발주자 — 어드민 쓰기 계약은 전부 행위자를 남기는데 잡 실행만 그 축이 없었다.
        "requested_by",
        # 취소 요청 접수 스탬프 — 상태와 다른 축이다(요청은 접수됐고 잡은 아직 도는 구간이 실재한다).
        "cancel_requested_at", "cancel_requested_by",
        # 무판정 스칼라(0123) — 화면 재료: 증분 프리필·요청 대 실제 구간·요청 구간 합성·발주 시각
        # 정렬·트레이스 링크·이번 실행 어댑터 표시. 종전에는 실검수 덤프가 raw JOIN으로 우회했다.
        "requested_start", "requested_end", "requested_is_empty",
        "effective_start", "effective_end", "effective_is_empty",
        "source_toggles", "trace_id", "queued_at",
    }
    # 작품 단위 실행 진행 요약(0125) — 어드민 렌더 표면(응답 DTO 성격 · 행 = 작품).
    assert _field_names(AnimeJobProgressRow) == {
        "anime_id", "job_count", "active_job_count",
        "requested_start_min", "requested_end_max",
        "progressed_through", "next_incremental_start",
        "latest_job_id", "latest_job_type", "latest_status", "latest_queued_at",
    }
    assert _field_names(ReviewQueueRow) == {
        "anime_id", "boundary_n", "lang", "block_type", "status",
        "signal_forward_bleed", "signal_harness", "signal_enriched_auto",
        "signal_name_auto", "signal_masking_fallback", "signal_isolation",
        "payload_preview",
        # 신호 6종이 「봐야 하는가」만 답하던 자리에 실측·감사·품질 축이 합류했다: 마스킹 관측
        # 스탬프 2종 · 검역 감사 4종 · 하네스 뷰층 판정 3종(참고 축 — 상태를 강등하지 않는다).
        "mask_token_count", "masked_surfaces",
        "released_by", "released_at", "quarantine_confirmed_by", "quarantine_confirmed_at",
        "quality_decision", "quality_stop_reason", "quality_findings",
        # 신호 사유 3종(0102) — 켜진 신호의 「왜」(사유 표 유형별 코드·상세).
        "harness_reason_code", "harness_reason_detail",
        "forward_bleed_reason_code", "forward_bleed_reason_detail",
        "forward_bleed_evidence_facts",
        "source_quality_decision", "source_quality_stop_reason", "source_quality_findings",
        "isolation_reason_code", "isolation_reason_detail",
        # 환각 자문 사유(0161) — 비차단이라 짝 신호 열 없음(차단 신호와 같은 무게로 읽지 않는다).
        "advisory_score_reason_code", "advisory_score_reason_detail",
        # 산출 런의 관측 좌표 · 게시본 본문 길이 · 지금 유효한 판 번호. 앞의 둘은 저장은 돼 있는데
        # (또는 언제든 산출되는데) 읽을 표면이 없던 자리고, 판 번호는 되돌리기 화면으로 넘어가는 입구다.
        "generated_trace_id", "payload_len", "version",
        # 지금 나가는 판이 사람 직접 교정본인가(0134·0135) — 위험 신호가 아니라 **정체**다.
        # 검수자가 읽는 문장이 파이프라인 산출인지 사람이 고친 값인지 구별할 유일한 축.
        "admin_edited",
        # 다음 증분 잡에서 다시 만들어질 뷰인가·기록 시각(0203) — 위험 신호가 아니라 곧 새 판이 온다는 표시.
        "rebuild_pending", "rebuild_pending_at",
    }
    assert _field_names(GlossaryEntryRow) == {
        "entity_id", "anime_id", "surface_en", "display_ko", "is_person",
        "provenance", "match_stage", "exposure_count",
        # 사람이 봐야 하는 행인가(0114) — 표면이 등재 전체를 싣게 되면서 종전 큐의 술어가 열이 됐다.
        "needs_review",
        # 첫 등장 통산 회차 — 빈도만으로는 「언제부터 나오는 표면인가」를 답할 수 없다.
        "first_appearance_ordinal",
        # 등재끼리의 모순(0105) — 이 표기가 품은 비정본 표기의 수렴본(None = 모순 없음).
        "canon_conflict",
        # 철회 상태(0121) — 「이 표면은 등재하지 말라」는 판정. 교정이 「이 표기를 저 표기로」만
        # 말할 수 있어, 등재 자체가 잘못된 행 앞에서는 표기 축이 원리적으로 무력하다.
        "is_withdrawn", "withdrawn_at", "withdrawn_by", "withdraw_reason",
    }
    assert _field_names(CanonReviewRow) == {
        "anime_id", "boundary_n", "lang", "block_type", "status",
        "canon_reason_code", "canon_misses", "canon_ambiguous", "canon_style_endings",
        "canon_conflicts", "canon_lines", "observed_at",
    }
    assert _field_names(EnrichmentQueueRow) == {
        "candidate_id", "anime_id", "episode_n", "block_type", "confidence_score",
        "condition_line_cite", "condition_confidence", "condition_no_forward_bleed",
        "condition_harness", "condition_no_new_entity",
        # 승격·반려를 판단할 내용(0113) — 체크 5종만으로는 「올려도 되는가」가 답해지지 않는다.
        # 인용 원문 발췌는 여기 없다(원문 비저장 — 남는 앵커는 줄 번호뿐이다).
        "candidate_content", "candidate_payload", "citation_lines", "entity_refs",
        "threshold_t", "harness_stop_reason", "harness_findings", "target_label",
    }
    assert _field_names(PromotionQueueRow) == {
        "anime_id", "boundary_n", "lang", "block_type", "payload",
        "input_hash", "approved_at", "is_succession",
    }
    assert _field_names(AnimeMetaRow) == {
        "anime_id", "title_native", "title_romaji", "title_english", "title_ko",
        "title_ko_provenance", "title_ko_missing", "roster_resolution", "episode_ordinal",
        "episode_title_en", "episode_title_en_provenance",
        "episode_title_ko", "episode_title_ko_provenance",
    }
    assert _field_names(SongLinkRow) == {
        "link_id", "anime_id", "song_key", "song_title", "artist", "platform", "url",
        "match_score", "status", "last_verified_at", "verify_due_at", "verify_state",
        "platform_degraded",
    }


def test_contract_enums_match_spec_section3() -> None:
    # 문면 그대로 — 이 슬라이스가 정본 소유(약어 금지·풀네임).
    assert enums.BLOCK_TYPES == (
        "episode-summary", "character-graph", "season-summary", "clue-board", "timeline",
        "music-releases", "world-memo", "battle-record", "deduction-board", "ability-table",
    )
    # 11종 — 링크 2종은 확정분, `source_mapping_correct`는 확정분(뒤에 붙인다 —
    # 문면 순서 + 확정 순서. 자막 `mapping_correct`와 별개 유형이다).
    # `soft_hide_release`만 뒤가 아니라 `soft_hide` 옆에 둔다 — 같은 판단의 반대 방향이라
    # 목록에서 떨어뜨리면 둘 중 하나만 보고 어휘를 읽게 된다.
    assert enums.COMMAND_TYPES == (
        "block_regen", "delta_correct", "soft_hide", "soft_hide_release", "retranslate",
        "glossary_correct", "enrich_promote", "enrich_reject", "mapping_correct",
        "song_link_confirm", "song_link_reject", "source_mapping_correct",
        "subtitle_absence_confirm",
        # 등장인물 결정 6종(FDH-355) — 결정과 그 해제가 계열마다 나란히 선다.
        "entity_merge", "entity_unmerge", "cast_designate", "cast_designate_clear",
        "portrait_reveal", "portrait_reveal_clear", "entity_split", "entity_split_clear",
    )
    assert enums.LINK_STATUSES == (
        "candidate", "approved", "rejected", "manual", "manual_pending", "removed",
    )
    assert enums.LINK_VERIFY_STATES == ("ok", "due", "failed")
    assert enums.META_CORRECTION_FIELDS == ("title_ko", "episode_title_ko", "episode_title_en")
    assert enums.RISK_SIGNALS == (
        "signal_forward_bleed", "signal_harness", "signal_enriched_auto",
        "signal_name_auto", "signal_masking_fallback", "signal_isolation",
    )
    assert enums.VIEW_STATUSES == ("draft", "validated", "approved", "published", "hidden")
    assert enums.JOB_TYPES_READ == ("onboarding", "incremental", "fact_apply", "invalid")


def test_review_queue_clean_flag_requires_all_six_signals_false() -> None:
    store, _ = make_contract_store()
    clean = view_row(boundary_n=1, status="validated")
    flagged = view_row(boundary_n=2, status="draft", signal_enriched_auto=True)
    store.put_view(clean)
    store.put_view(flagged)

    rows = {(r.boundary_n): r for r in store.review_queue(clean.key.anime_id)}

    assert rows[1].is_clean() is True
    assert rows[2].is_clean() is False
    # 위험 신호 필터 뷰(signals_only) — 신호 붙은 뷰만.
    signal_rows = store.review_queue(clean.key.anime_id, signals_only=True)
    assert [r.boundary_n for r in signal_rows] == [2]


def test_glossary_surface_carries_every_entry_sorted_by_exposure_desc() -> None:
    """등재 전체가 실린다 — 정확 대조로 붙은 표기(로스터 확정 인물)가 화면에서 사라지면 안 된다."""
    store, _ = make_contract_store()
    store.put_glossary(glossary_row(entity_id="a", provenance="llm-generated", exposure_count=3))
    store.put_glossary(glossary_row(entity_id="b", provenance="llm-generated", exposure_count=9))
    store.put_glossary(glossary_row(entity_id="c", provenance="exact-match", exposure_count=99))

    rows = store.glossary_entries(42)

    assert [r.entity_id for r in rows] == ["c", "b", "a"]  # 유래 불문 전량, exposure DESC.


def test_glossary_review_flag_marks_only_the_rows_a_human_must_look_at() -> None:
    """모수를 열로 옮긴 자리 — 종전 큐의 목록은 이 표시 하나로 그대로 얻는다."""
    store, _ = make_contract_store()
    store.put_glossary(glossary_row(entity_id="a", provenance="llm-generated", exposure_count=3))
    store.put_glossary(glossary_row(entity_id="c", provenance="exact-match", exposure_count=99))
    store.put_glossary(glossary_row(entity_id="m", provenance="manual", exposure_count=5))

    flags = {r.entity_id: r.needs_review for r in store.glossary_entries(42)}

    assert flags == {"a": True, "c": False, "m": False}


def test_enrichment_queue_shows_only_pending_human_candidates() -> None:
    import uuid

    store, _ = make_contract_store()
    store.put_enrichment(enrichment_row(candidate_id=uuid.UUID(int=1), status="pending_human"))
    store.put_enrichment(enrichment_row(candidate_id=uuid.UUID(int=2), status="auto_promoted"))
    store.put_enrichment(enrichment_row(candidate_id=uuid.UUID(int=3), status="rejected"))

    rows = store.enrichment_queue(42)

    assert [r.candidate_id for r in rows] == [uuid.UUID(int=1)]  # 미통과·비차단만.


def test_subtitle_mapping_lists_only_unresolved_issues_as_review_targets() -> None:
    store, _ = make_contract_store()
    store.put_mapping_issue(mapping_issue_row(file="a.ass", is_resolved=False))
    store.put_mapping_issue(mapping_issue_row(file="b.ass", is_resolved=True))

    rows = store.subtitle_mapping(42)

    # 해소분은 검수 대상 갈래에 남지 않는다 — 붙은 매핑은 생산자 스토어를 읽는 갈래가 싣는다.
    assert [(r.file, r.mapping_state) for r in rows] == [("a.ass", "review_required")]


def test_promotion_queue_shows_only_approved_nonisolated() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row(boundary_n=1, status="approved", approved_at=_AT))
    store.put_view(view_row(boundary_n=2, status="validated"))  # 미승인 — 제외.
    store.put_view(view_row(boundary_n=3, status="approved", approved_at=_AT, isolation_marker="quarantine"))

    rows = store.promotion_queue(42)

    assert [r.boundary_n for r in rows] == [1]  # approved + 격리 마커 없음만.
