"""하네스 신호 산출분 —(needs-human 카드·후보·뷰 각 단위 → 기존 큐 수렴, 별도 시스템 0).

대상: `harness.signal`. `signal_harness`·`condition_harness` 컬럼은 소유 — 여기선 산출분만.
"""

from __future__ import annotations

from harness.quality_review import build_record
from harness.signal import (
    compose_signal_harness,
    condition_harness,
    delta_marker_signals_harness,
)
from harness.stop_reason import StopReason
from harness.verdict import Decision, ScoringVerdict
from harness.vocab import Layer
from pipeline.scoring_bridge import view_cards


def _delta_record(*, decision: Decision, stop_reason: StopReason):
    return build_record(
        anime_id=1,
        layer=Layer.DELTA,
        block="episode-summary",
        target_kind="card",
        target_key="k1",
        target_content_id="k1-content",
        episode_ordinal=3,
        decision=decision,
        confidence=0.5,
        stop_reason=stop_reason.value,
        rubric_hash="rh",
    )


# ── 뷰 단위: 뷰층 산출 → signal_harness ────────────────────────────────
def test_compose_signal_harness_true_when_view_needs_human() -> None:
    assert compose_signal_harness(view_needs_human=True, folded_delta_records=[]) is True


def test_compose_signal_harness_false_when_clean_view_and_no_delta_markers() -> None:
    clean = _delta_record(decision=Decision.PASS, stop_reason=StopReason.PASS)
    assert compose_signal_harness(view_needs_human=False, folded_delta_records=[clean]) is False


# ── 카드 단위: fold 시점 delta 마커 집계 → signal_harness ────────────────
def test_delta_marker_signals_harness_for_k_reached_and_fail() -> None:
    k_reached = _delta_record(decision=Decision.FAIL, stop_reason=StopReason.K_REACHED)
    no_progress = _delta_record(decision=Decision.FAIL, stop_reason=StopReason.NO_PROGRESS)
    clean = _delta_record(decision=Decision.PASS, stop_reason=StopReason.PASS)
    assert delta_marker_signals_harness(k_reached) is True
    assert delta_marker_signals_harness(no_progress) is True  # fail 판정 delta
    assert delta_marker_signals_harness(clean) is False


def test_compose_signal_harness_aggregates_folded_delta_markers() -> None:
    k_reached = _delta_record(decision=Decision.FAIL, stop_reason=StopReason.K_REACHED)
    assert compose_signal_harness(view_needs_human=False, folded_delta_records=[k_reached]) is True


# ── 후보 단위: enrich ④ condition_harness ──────────────────────────────
def test_condition_harness_true_only_when_delta_layer_passes() -> None:
    passed = ScoringVerdict(decision=Decision.PASS, confidence=0.9)
    failed = ScoringVerdict(decision=Decision.FAIL, confidence=0.4)
    unsafe = ScoringVerdict(decision=Decision.FAIL, confidence=0.0, unsafe=True)
    parse_failed = ScoringVerdict(decision=Decision.FAIL, confidence=0.0, parse_failed=True)
    assert condition_harness(passed) is True
    assert condition_harness(failed) is False
    assert condition_harness(unsafe) is False
    assert condition_harness(parse_failed) is False


def test_the_judge_sees_card_boundaries_not_one_run_on_sentence() -> None:
    """제목과 설명을 공백으로 이어 붙이면 심판이 「소제목이 본문에 병합됐다」를 지적한다.

    실제 뷰에서는 두 필드가 별개다 — 없는 문제를 지적한 것이고, 수리가 고칠 것이 없으니 정체로
    끝난다. 심판이 본 것과 게시본이 같아야 판정이 성립한다.
    """
    view = {
        "summaryBase": [
            {"title": "나무통 속의 루피", "description": "루피가 표류한다."},
            {"title": "코비와의 만남", "description": "코비를 만난다."},
        ]
    }

    content = view_cards(view)[0]["content"]

    assert "나무통 속의 루피 루피가 표류한다" not in content  # 한 문장처럼 붙지 않는다
    assert content.count("\n") == 1  # 카드 둘이 줄로 갈린다
    assert "—" in content  # 항목 안의 필드도 갈린다
