"""케이스 7·8·10·30 — 이중 판정 게이트.

하락=fail(7)·정합 스테일 검사(8)·몰래 낮춘 기준선 적발(10)·초기화 모드 판별(30). 이중 판정:
① 회귀(vs 베이스 브랜치 기준선) ② 정합(vs PR 커밋본 기준선).
"""

from __future__ import annotations

from evalset.baseline import Baseline, CaseBaseline
from evalset.gate import evaluate_gate, reconcile_reruns
from evalset.schema import CaseLayer, EvalCase
from evalset.scoring import CaseOutcome
from evalset.waiver import Waivers

from tests.support.eval_builders import make_case


def _outcome(case_id: str, *, passed: bool, errored: bool = False) -> CaseOutcome:
    return CaseOutcome(
        case_id=case_id,
        passed=passed,
        score=None,
        errored=errored,
        executed_layers=(CaseLayer.RULE,),
        checklist_deferred=False,
    )


def _baseline(**states: bool) -> Baseline:
    cases = {
        cid: CaseBaseline(passed=passed, score=None, updated="2026-07-20")
        for cid, passed in states.items()
    }
    return Baseline(cases=cases)


def _cases(*case_ids: str) -> dict[str, EvalCase]:
    return {cid: make_case(cid) for cid in case_ids}


def test_evaluate_gate_fails_on_pass_to_fail_regression() -> None:
    """합격→불합격 전이 1건이면 게이트 fail·하락 케이스 보고(케이스 7)."""
    outcomes = {"fdh-90-ev-1": _outcome("fdh-90-ev-1", passed=False)}
    base = _baseline(**{"fdh-90-ev-1": True})
    result = evaluate_gate(
        outcomes=outcomes,
        cases=_cases("fdh-90-ev-1"),
        waivers=Waivers(),
        base_baseline=base,
        pr_baseline=base,  # 정직: 기준선 미변경.
        base_present=True,
        pr_adds_baseline=False,
    )
    assert not result.passed
    assert "fdh-90-ev-1" in result.regressions


def test_evaluate_gate_fails_consistency_when_new_case_not_in_pr_baseline() -> None:
    """신규 케이스 추가·기준선 미갱신은 정합 판정 fail(스테일 — 케이스 8)."""
    outcomes = {"fdh-90-ev-2": _outcome("fdh-90-ev-2", passed=True)}
    base = Baseline()  # 신규라 베이스에 없음.
    result = evaluate_gate(
        outcomes=outcomes,
        cases=_cases("fdh-90-ev-2"),
        waivers=Waivers(),
        base_baseline=base,
        pr_baseline=Baseline(),  # PR도 미갱신 = 갱신 누락.
        base_present=True,
        pr_adds_baseline=False,
    )
    assert not result.passed
    assert any("fdh-90-ev-2" in fail for fail in result.consistency_failures)


def test_evaluate_gate_catches_silently_lowered_baseline_via_base_branch() -> None:
    """PR에서 기준선을 낮춰 커밋해도 베이스 브랜치 대비 회귀가 하락을 잡는다(케이스 10)."""
    outcomes = {"fdh-90-ev-3": _outcome("fdh-90-ev-3", passed=False)}
    result = evaluate_gate(
        outcomes=outcomes,
        cases=_cases("fdh-90-ev-3"),
        waivers=Waivers(),
        base_baseline=_baseline(**{"fdh-90-ev-3": True}),  # 베이스 = 합격(권위).
        pr_baseline=_baseline(**{"fdh-90-ev-3": False}),  # PR에서 몰래 낮춤(정합은 통과).
        base_present=True,
        pr_adds_baseline=False,
    )
    assert not result.passed
    assert "fdh-90-ev-3" in result.regressions  # 조용한 우회 0.
    assert not result.consistency_failures  # 정합은 통과 — 회귀 판정만 잡아낸다.


def test_evaluate_gate_initialization_mode_skips_regression_when_pr_adds_baseline() -> None:
    """베이스 기준선 부재 + PR 신규 추가 = 초기화 모드(회귀 스킵·정합만 — 케이스 30 전자)."""
    outcomes = {"fdh-90-ev-4": _outcome("fdh-90-ev-4", passed=True)}
    pr = _baseline(**{"fdh-90-ev-4": True})
    result = evaluate_gate(
        outcomes=outcomes,
        cases=_cases("fdh-90-ev-4"),
        waivers=Waivers(),
        base_baseline=None,
        pr_baseline=pr,
        base_present=False,
        pr_adds_baseline=True,
    )
    assert result.mode == "init"
    assert result.passed
    assert not result.regressions


def test_evaluate_gate_missing_baseline_without_pr_add_is_fail() -> None:
    """베이스 부재 + PR 미추가 = fail(초기화 모드 아님 — 케이스 30 후자)."""
    outcomes = {"fdh-90-ev-5": _outcome("fdh-90-ev-5", passed=True)}
    result = evaluate_gate(
        outcomes=outcomes,
        cases=_cases("fdh-90-ev-5"),
        waivers=Waivers(),
        base_baseline=None,
        pr_baseline=None,
        base_present=False,
        pr_adds_baseline=False,
    )
    assert result.mode == "invalid"
    assert not result.passed


def test_reconcile_reruns_confirms_only_reproduced_aggregate_drops() -> None:
    """집계 하락은 동일 커밋 재실행에서 재현된 것만 확정한다(1건 플립 분산 배제)."""
    first = frozenset({"holdout.recall", "confidence.agreement"})
    second = frozenset({"holdout.recall"})  # confidence는 재현 안 됨(흔들림).
    confirmed = reconcile_reruns(first, second)
    assert confirmed == frozenset({"holdout.recall"})  # 재현된 하락만 확정.


def _meta_baseline(updated: str) -> Baseline:
    return Baseline(cases={}, meta={"quarantine": {"precision": 0.9, "recall": 0.95, "updated": updated}})


# 재채점 지표 = 베이스와 동일(회귀 없음) — 스테일 축만 격리 검사.
_UNCHANGED_AXIS = {"quarantine": {"precision": 0.9, "recall": 0.95}}


def test_evaluate_gate_flags_stale_meta_axis_not_updated_in_pr() -> None:
    """실행된 메타 축의 집계 절이 PR에서 미갱신(base==pr)이면 정합 스테일 fail(갱신 여부 검사)."""
    base = _meta_baseline("2026-07-18")
    result = evaluate_gate(
        outcomes={},
        cases={},
        waivers=Waivers(),
        base_baseline=base,
        pr_baseline=base,  # 동일 절 = 이번 PR에서 미갱신(스테일).
        base_present=True,
        pr_adds_baseline=False,
        axis_results=_UNCHANGED_AXIS,  # 실행 축 = quarantine(회귀 없음 — 스테일만 검사).
    )
    assert not result.passed
    assert any("meta/quarantine" in fail for fail in result.consistency_failures)


def test_evaluate_gate_passes_when_executed_meta_axis_updated_in_pr() -> None:
    """실행된 메타 축이 이번 PR에서 갱신됐으면 스테일 아님(음성 대조)."""
    result = evaluate_gate(
        outcomes={},
        cases={},
        waivers=Waivers(),
        base_baseline=_meta_baseline("2026-07-18"),
        pr_baseline=_meta_baseline("2026-07-22"),  # updated 스탬프 갱신 = 절 변경.
        base_present=True,
        pr_adds_baseline=False,
        axis_results=_UNCHANGED_AXIS,
    )
    assert result.passed
