"""뷰층 심판 —(충실성 골든셋 대조)·(뷰층 정지 어휘 3종·안전 2종 발급 불가).

대상: `harness.view`·`harness.golden`·`harness.quality_review`·페이크 뷰 지휘자.
"""

from __future__ import annotations

import pytest
from harness.golden import GoldenCase, GoldenSplit, judge_agrees
from harness.quality_review import build_record
from harness.signal import compose_signal_harness
from harness.stop_reason import ViewStopReason
from harness.verdict import Decision
from harness.view import score_view
from harness.vocab import Layer, ViewCriterion

from tests.support.harness_builders import (
    PASS_JUDGE,
    batch,
    card,
    jf,
    judge_json,
    make_scorer,
    run_reference_view_loop,
    sequenced_regenerate,
)

_UNSOURCED = judge_json(
    confidence=0.9,
    findings=[jf(ViewCriterion.SUMMARY_FAITHFULNESS.value, "sec1", reason="요약에 소스 없는 내용")],
)


# ──: 소스에 없는 내용을 담은 요약 뷰 → 뷰층 fail + 충실성 finding(골든 대조) ──
def test_view_judge_flags_unsourced_summary_and_agrees_with_golden_fail_label() -> None:
    case = GoldenCase(
        case_id="fdh-95-ev-10",
        layer=Layer.VIEW.value,
        block="season-summary",
        split=GoldenSplit.HOLDOUT,
        label_fail=True,
        label_criteria=(ViewCriterion.SUMMARY_FAITHFULNESS.value,),
    )
    scorer = make_scorer([_UNSOURCED])
    verdict = score_view(scorer, target=batch(card("sec1", "요약: 소스 밖 사건 X")), context={})
    assert verdict.decision is Decision.FAIL
    assert any(f.criterion == ViewCriterion.SUMMARY_FAITHFULNESS.value for f in verdict.findings)
    assert judge_agrees(case, verdict) is True  # 심판 판정이 골든 라벨(불량)과 일치.


def test_view_judge_faithful_summary_agrees_with_golden_pass_label() -> None:
    case = GoldenCase(
        case_id="fdh-95-ev-10-neg",
        layer=Layer.VIEW.value,
        block="season-summary",
        split=GoldenSplit.HOLDOUT,
        label_fail=False,
    )
    scorer = make_scorer([PASS_JUDGE])
    verdict = score_view(scorer, target=batch(card("sec1", "요약: 소스 내 사건")), context={})
    assert verdict.decision is Decision.PASS
    assert judge_agrees(case, verdict) is True


# ──: 뷰층 종료 3경로 + 안전 2종 발급 불가 ──────────────────────────
def test_view_loop_pass_at_round0() -> None:
    scorer = make_scorer([PASS_JUDGE])
    outcome = run_reference_view_loop(
        round0=batch(card("v", "good")), retry=sequenced_regenerate(), scorer=scorer, context={}
    )
    assert outcome.stop_reason is ViewStopReason.PASS


def test_view_loop_no_progress_when_findings_do_not_shrink() -> None:
    same = [jf(ViewCriterion.SUMMARY_FAITHFULNESS.value, "sec1")]
    scorer = make_scorer([judge_json(findings=same), judge_json(findings=same)])
    outcome = run_reference_view_loop(
        round0=batch(card("v", "c0")),
        retry=sequenced_regenerate(batch(card("v", "c1"))),
        scorer=scorer,
        context={},
        k_view=1,
    )
    assert outcome.stop_reason is ViewStopReason.NO_PROGRESS


def test_view_loop_k_view_exhaustion_yields_k_reached_and_needs_human_signal() -> None:
    responses = [
        judge_json(
            findings=[
                jf("summary_faithfulness", "a"),
                jf("translation_quality", "b"),
                jf("recap_faithfulness", "c"),
            ]
        ),
        judge_json(findings=[jf("summary_faithfulness", "a"), jf("translation_quality", "b")]),
        judge_json(findings=[jf("summary_faithfulness", "a")]),
    ]
    scorer = make_scorer(responses)
    outcome = run_reference_view_loop(
        round0=batch(card("v", "c0")),
        retry=sequenced_regenerate(batch(card("v", "c1")), batch(card("v", "c2"))),
        scorer=scorer,
        context={},
        k_view=2,
    )
    assert outcome.stop_reason is ViewStopReason.K_REACHED
    # 상한 도달 = needs-human 신호(→ signal_harness, 스탬프).
    signal = compose_signal_harness(
        view_needs_human=outcome.decision is Decision.FAIL, folded_delta_records=[]
    )
    assert signal is True


@pytest.mark.parametrize(
    "stop_reason",
    ["round0_unsafe", "rejected_unsafe"],
    ids=["round0_unsafe", "rejected_unsafe"],
)
def test_build_record_rejects_safety_stop_reason_at_view_layer(stop_reason: str) -> None:
    with pytest.raises(ValueError, match="발급 불가"):
        build_record(
            anime_id=1,
            layer=Layer.VIEW,
            block="season-summary",
            target_kind="view",
            target_key="v1",
            target_content_id="v1-hash",
            episode_ordinal=3,
            decision=Decision.FAIL,
            confidence=0.0,
            stop_reason=stop_reason,
            rubric_hash="rh",
        )


@pytest.mark.parametrize(
    "stop_reason",
    ["pass", "k_reached", "no_progress"],
    ids=["pass", "k_reached", "no_progress"],
)
def test_build_record_accepts_three_view_stop_reasons(stop_reason: str) -> None:
    record = build_record(
        anime_id=1,
        layer=Layer.VIEW,
        block="season-summary",
        target_kind="view",
        target_key="v1",
        target_content_id="v1-hash",
        episode_ordinal=3,
        decision=Decision.FAIL if stop_reason != "pass" else Decision.PASS,
        confidence=0.5,
        stop_reason=stop_reason,
        rubric_hash="rh",
    )
    assert record.stop_reason == stop_reason
