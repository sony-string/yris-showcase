"""케이스 22·25 — CI 결합.

정기 실행 비차단(22 — 게이트 판정 없음·경보 보고)·누적 전용 가시화(25 — 케이스 수정·삭제 diff
표시). 잡 구성 요건도 함께 검증한다(실 워크플로 파일은 범위 밖).
"""

from __future__ import annotations

from evalset.baseline import Baseline, CaseBaseline
from evalset.ci import (
    case_diff_display,
    ci_job_requirements,
    resolve_base_baseline,
    scheduled_run,
)
from evalset.schema import CaseLayer
from evalset.scoring import CaseOutcome


def _outcome(case_id: str, *, passed: bool) -> CaseOutcome:
    return CaseOutcome(
        case_id=case_id,
        passed=passed,
        score=None,
        errored=False,
        executed_layers=(CaseLayer.RULE,),
        checklist_deferred=False,
    )


def test_scheduled_run_reports_drops_without_gate_verdict() -> None:
    """정기 스케줄 실행은 게이트 판정 없이 하락 경보만 산출한다(비차단 — 케이스 22)."""
    baseline = Baseline(cases={"fdh-90-ev-1": CaseBaseline(passed=True, score=None, updated="2026-07-20")})
    outcomes = {"fdh-90-ev-1": _outcome("fdh-90-ev-1", passed=False)}  # 하락 존재.
    report = scheduled_run(outcomes, baseline=baseline)
    assert not report.gate_evaluated  # 머지 게이트 아님(불변식).
    assert report.drops == ("fdh-90-ev-1",)
    assert report.alerts  # 경보 보고 산출.


def test_case_diff_display_lists_modified_and_deleted_cases_non_blocking() -> None:
    """기존 케이스 파일 수정·삭제 diff를 목록으로 표시한다(누적 전용 규약 가시화 — 케이스 25)."""
    display = case_diff_display(
        added=["evalset/cases/fdh-90/ev-9.yaml"],
        modified=["evalset/cases/fdh-90/ev-1.yaml"],
        deleted=["evalset/cases/fdh-91/ev-2.yaml", "llm/subtitle/prompt.txt"],
    )
    assert display.modified == ("evalset/cases/fdh-90/ev-1.yaml",)
    assert display.deleted == ("evalset/cases/fdh-91/ev-2.yaml",)  # 케이스 파일만(프롬프트 제외).
    assert display.has_nonadditive_changes  # 리뷰 시야 신호(비차단).


def _bl(passed: bool) -> Baseline:
    return Baseline(cases={"fdh-90-ev-1": CaseBaseline(passed=passed, score=None, updated="2026-07-20")})


def test_resolve_base_baseline_uses_injected_merge_target_baseline() -> None:
    """머지 대상 브랜치 기준선이 주입되면 회귀 판정 권위 O — 자기 비교 아님(Defect B)."""
    injected = _bl(True)
    res = resolve_base_baseline(
        pr_baseline=_bl(False), injected_base=injected, injected_base_present=True, is_ci=True
    )
    assert res.base_baseline is injected
    assert res.base_present and res.regression_judgeable


def test_resolve_base_baseline_ci_without_seam_is_explicit_fail() -> None:
    """CI인데 base 미주입 = 회귀 축 판정 불능·명시 fail(자기 비교 퇴화 금지 — Defect B)."""
    res = resolve_base_baseline(
        pr_baseline=_bl(False), injected_base=None, injected_base_present=False, is_ci=True
    )
    assert not res.base_present  # → 게이트 invalid = fail.
    assert not res.regression_judgeable
    assert res.notes and "미주입" in res.notes[0]


def test_resolve_base_baseline_local_falls_back_to_working_tree_with_warning() -> None:
    """로컬 미주입 = 작업 트리 자기 비교(개발 편의) — 회귀 축 비권위 경고(권위는 CI)."""
    pr = _bl(True)
    res = resolve_base_baseline(
        pr_baseline=pr, injected_base=None, injected_base_present=False, is_ci=False
    )
    assert res.base_baseline is pr  # 작업 트리 자기 비교.
    assert res.base_present
    assert not res.regression_judgeable  # 비권위.
    assert res.notes and "자기 비교" in res.notes[0]


def test_ci_job_requirements_orders_eval_after_deterministic_tests() -> None:
    """Eval 잡은 결정적 테스트 통과 후·필수 체크·이중 판정 블로킹 스텝을 요건으로 갖는다."""
    reqs = ci_job_requirements()
    assert reqs.run_after == "deterministic-tests"  # ai/ 순서.
    assert reqs.required_check  # 머지 게이트.
    assert reqs.schedule_trigger  # 정기 주기 메커니즘(값 🔴).
    steps = {step.name: step for step in reqs.steps}
    assert steps["dual-verdict"].blocking
    assert steps["checklist-verify"].blocking
    assert not steps["case-diff-display"].blocking  # 누적 전용 가시화 = 비차단.
