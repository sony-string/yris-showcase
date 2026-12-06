"""Defect B·C — 실 진입(`run_eval`) 경유 통합: base 기준선 seam·changed_paths/pr_body 배선.

케이스 10(몰래 낮춘 기준선)을 실 진입 경유로 재현한다 — **베이스(머지 대상) 기준선이 주입되면
적발, 자기 비교(base=pr)면 미검출**(Defect B가 막는 퇴화). 체크리스트도 진입에서 배선돼야
게이트 표면에서 유효(Defect C — 미배선 시 상시 무효였다).
"""

from __future__ import annotations

from evalset.baseline import Baseline, CaseBaseline
from evalset.options import EvalOptions
from evalset.runner import RunContext, run_eval
from evalset.schema import CaseLayer
from evalset.scoring import ScoringRegistry
from evalset.waiver import Waivers

from tests.support.eval_builders import FakeRuleChecker, config_snapshot, make_case


def _context(*, base_baseline, pr_baseline, checker_passes, cases=None, **overrides) -> RunContext:
    case = cases or [make_case("fdh-90-ev-1")]
    registry = ScoringRegistry()
    for c in case:  # 채점기 바인딩은 케이스 키(id)로 — criteria 스칼라는 라우팅 키 아님(A안).
        registry.bind_rule(c.id, FakeRuleChecker(passes=checker_passes))
    return RunContext(
        cases=case,
        registry=registry,
        config=config_snapshot(),
        waivers=Waivers(),
        base_baseline=base_baseline,
        pr_baseline=pr_baseline,
        base_present=True,
        **overrides,
    )


def _bl(passed: bool) -> Baseline:
    return Baseline(cases={"fdh-90-ev-1": CaseBaseline(passed=passed, score=None, updated="d")})


def test_entry_catches_lowered_baseline_when_merge_target_base_injected() -> None:
    """머지 대상 브랜치 기준선(합격)이 주입되면 PR이 낮춘 기준선 하락을 실 진입이 적발(케이스 10)."""
    context = _context(base_baseline=_bl(True), pr_baseline=_bl(False), checker_passes=False)
    report = run_eval(EvalOptions(judge_retries=1), context)
    assert not report.exit_ok
    assert "fdh-90-ev-1" in report.gate.regressions  # 베이스 대비 회귀 적발.


def test_entry_misses_lowered_baseline_under_self_comparison() -> None:
    """base=pr 자기 비교(주입 부재)면 낮춘 기준선이 회귀 미검출 — seam 필요성 입증(Defect B)."""
    lowered = _bl(False)
    context = _context(base_baseline=lowered, pr_baseline=lowered, checker_passes=False)
    report = run_eval(EvalOptions(judge_retries=1), context)
    assert report.gate.regressions == ()  # 자기 비교라 하락이 잡히지 않는다(그래서 seam이 필요).


def test_entry_wires_checklist_from_changed_paths_and_pr_body() -> None:
    """진입이 changed_paths·pr_body를 배선해 체크리스트가 게이트 표면에서 유효(Defect C)."""
    case = make_case(
        "fdh-91-ev-1",
        layer=(CaseLayer.RULE, CaseLayer.HUMAN),
        safety_critical=True,
        human_check="검역 정탐 확인",
    )
    base = Baseline(cases={"fdh-91-ev-1": CaseBaseline(passed=True, score=None, updated="d")})
    context = _context(
        base_baseline=base,
        pr_baseline=base,
        checker_passes=True,
        cases=[case],
        changed_paths=["config/models.toml"],  # 전역 변경 → 전 슬라이스 상층 안전 산출.
        pr_body="모델 교체 — 검역 확인 예정",  # 안전 항목 미체크.
    )
    report = run_eval(EvalOptions(judge_retries=1), context)
    assert report.checklist_verdict is not None  # 체크리스트가 진입에서 산출·검사됨.
    assert not report.exit_ok  # 안전 미체크 → 머지 조건 미충족(표면 무장 해제 아님).


def test_entry_passes_when_checklist_safety_checked() -> None:
    """안전 항목 체크 시 진입 통과(음성 대조 — 체크리스트가 통과도 정상 처리)."""
    case = make_case(
        "fdh-91-ev-2",
        layer=(CaseLayer.RULE, CaseLayer.HUMAN),
        safety_critical=True,
        human_check="검역 확인",
    )
    base = Baseline(cases={"fdh-91-ev-2": CaseBaseline(passed=True, score=None, updated="d")})
    context = _context(
        base_baseline=base,
        pr_baseline=base,
        checker_passes=True,
        cases=[case],
        changed_paths=["llm/subtitle/score.txt"],  # fdh-91만.
        pr_body="- [x] fdh-91-ev-2 검역 정탐 확인",
    )
    report = run_eval(EvalOptions(judge_retries=1), context)
    assert report.exit_ok
