"""하네스 신호 산출분 — signal_harness 성분·condition_harness(task 4).

**needs-human = 별도 시스템 금지** — 게시 상태 머신의 신호로 수렴한다. 이 슬라이스는 **신호
산출분**만 제공하고, 스탬프·게시 큐 노출은 범위 밖:
  - **뷰 단위** = 뷰층 하네스 산출(needs-human/fail) → `signal_harness` 스탬프·노출.
  - **카드 단위** = fold 시점 delta 하네스 마커 집계(needs-human·`k_reached` delta 포함).
  - **후보 단위** = enrich ④ `condition_harness`(보강 노드가 채움 → `v_enrichment_queue` 노출).

`signal_harness`·`condition_harness` **컬럼 자체는 소유**(계약 뷰) — 여기서는 그 값을 산출하는
결정적 성분 함수만 제공한다(별도 큐 시스템 0, 기존 큐로 수렴).
"""

from __future__ import annotations

from collections.abc import Sequence

from harness.quality_review import QualityReviewRecord
from harness.stop_reason import StopReason
from harness.verdict import Decision, ScoringVerdict


def delta_marker_signals_harness(record: QualityReviewRecord) -> bool:
    """fold 시점 집계 대상 delta 하네스 마커인가(카드 단위 → signal_harness 성분).

    needs-human(fail 판정) 또는 `k_reached` delta가 뷰의 게시 큐 신호로 도달한다(확정).
    pass 판정 delta는 신호가 아니다(clean).
    """
    return (
        record.decision == Decision.FAIL.value
        or record.stop_reason == StopReason.K_REACHED.value
    )


def compose_signal_harness(
    *, view_needs_human: bool, folded_delta_records: Sequence[QualityReviewRecord]
) -> bool:
    """뷰 행의 `signal_harness` 산출분 = 뷰층 산출 ∨ fold 시점 delta 마커 집계.

    산출분만 — 실제 뷰 행 스탬프는, 노출은. 별도 큐 시스템 없이 기존 게시 큐로 수렴.
    """
    return view_needs_human or any(delta_marker_signals_harness(r) for r in folded_delta_records)


def condition_harness(verdict: ScoringVerdict) -> bool:
    """enrich ④ 수용 조건 = delta층 하네스 통과 여부(보강 노드가 `condition_harness`로 채움).

    수리 루프 종료 판정이 pass면 True — `_harness_loop`가 이 값을 후보에 실어 `v_enrichment_queue`
    `condition_harness` 컬럼(소유)에 도달시킨다. unsafe/fail은 미통과(사람 큐, 비차단).
    """
    return verdict.passed and not verdict.unsafe and not verdict.parse_failed
