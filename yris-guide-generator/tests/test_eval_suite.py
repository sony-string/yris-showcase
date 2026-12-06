"""`pytest -m eval` 단일 진입 — 누적 Eval셋 회귀 게이트 실행.

이 모듈이 러너의 CLI 진입이다: 케이스 로드 → 파이프라인 채점기 주입(binding — 미머지 = 빈
레지스트리) → 이중 판정 게이트. 러너 자체 로직은 `evalset/` 라이브러리가 담고 케이스 1~32
결정적 테스트(`tests/test_eval_*.py`)로 검증된다 — 이 스위트는 실 Eval셋 대상 통합 진입이다.

진입 주입 seam(env — CI가 채운다):
  - `YRIS_EVAL_BASE_BASELINE` : 회귀 판정 ①의 머지 대상 브랜치 기준선(미주입 = 자기 비교 퇴화
    금지 → CI fail·로컬 경고, Defect B).
  - `YRIS_EVAL_CHANGED_PATHS` : 변경 경로(줄바꿈/쉼표 구분 — 체크리스트 소관 판별·경로 필터).
  - `YRIS_EVAL_PR_BODY` / `YRIS_EVAL_PR_BODY_FILE` : PR 본문(상층 체크리스트 검사· 트립와이어).

형제 슬라이스 케이스는 이미 `evalset/cases/`에 등재됐고 러너가 스칼라 criteria를 정본으로 로드한다
(A안 — 층별 매핑 강제 제거). 채점기 seam(`pipeline.assembly.EVAL_SCORERS`)이 실물화돼 **기계 소비
가능한 케이스**는 파이프라인 결정적 검사기로 실제 채점되고, 나머지 자동 채점 층 케이스는 **미바인딩
fail-safe error**로 봉쇄된다(조용한 통과 0 — 게이트는 전 케이스 배선 전까지 통과하지 않는다).
미바인딩 사유는 `pipeline.eval_binding.UNBOUND_REASONS`. 메타 재채점 축은 채점기 seam이 채워지면
산출. 골든셋 오염 검사는 파일만으로 상시 수행(무DB — 빈 디렉토리는 무해).
"""

from __future__ import annotations

import os
from pathlib import Path

import pytest
from evalset.baseline import load_baseline
from evalset.binding import production_registry
from evalset.ci import BASE_BASELINE_ENV, resolve_base_baseline
from evalset.config import load_eval_judge_retries
from evalset.loader import load_cases
from evalset.meta_eval import check_contamination
from evalset.options import EvalOptions
from evalset.runner import RunContext, run_eval
from evalset.waiver import load_waivers
from orchestration.config import load_active_profile

import evalset

pytestmark = pytest.mark.eval

_EVALSET_ROOT = Path(evalset.__file__).parent
_CASES_ROOT = _EVALSET_ROOT / "cases"
_BASELINE_PATH = _EVALSET_ROOT / "baseline.yaml"
_WAIVERS_PATH = _EVALSET_ROOT / "waivers.yaml"
_TRAIN_DIR = _EVALSET_ROOT / "goldenset" / "train"
_HOLDOUT_DIR = _EVALSET_ROOT / "goldenset" / "holdout"
# Eval 러너 config — 스캐폴드 예시 프로파일(모델·T·K 주입 채널, 코드 기본값 금지).
_CONFIG_PATH = _EVALSET_ROOT.parent / "config" / "pipeline.example.toml"


def _changed_paths() -> list[str] | None:
    raw = os.environ.get("YRIS_EVAL_CHANGED_PATHS")
    if raw is None:
        return None  # 미주입 = 체크리스트 미산출(로컬 편의).
    return [p.strip() for chunk in raw.splitlines() for p in chunk.split(",") if p.strip()]


def _pr_body() -> str | None:
    body_file = os.environ.get("YRIS_EVAL_PR_BODY_FILE")
    if body_file and Path(body_file).is_file():
        return Path(body_file).read_text(encoding="utf-8")
    return os.environ.get("YRIS_EVAL_PR_BODY")


def _load_context(options: EvalOptions) -> RunContext:
    loaded = load_cases(_CASES_ROOT)
    check_contamination(_TRAIN_DIR, _HOLDOUT_DIR)  # 무DB 오염 검사(빈 디렉토리 무해 — Defect C).
    pr_baseline = load_baseline(_BASELINE_PATH)
    waivers = load_waivers(_WAIVERS_PATH, cases=loaded.by_id())
    config = load_active_profile(_CONFIG_PATH, "default")
    candidate = (
        load_active_profile(_CONFIG_PATH, options.model_override)
        if options.model_override is not None
        else None
    )

    # 회귀 판정 ① base 기준선 = 머지 대상 브랜치 주입(seam) — 미주입 = 자기 비교 퇴화 금지(Defect B).
    base_path = os.environ.get(BASE_BASELINE_ENV)
    injected_base = load_baseline(base_path) if base_path else None
    base = resolve_base_baseline(
        pr_baseline=pr_baseline,
        injected_base=injected_base,
        injected_base_present=bool(base_path) and Path(base_path).is_file(),
        is_ci=options.is_ci,
    )

    changed_paths = _changed_paths()
    return RunContext(
        cases=loaded.cases,
        registry=production_registry(),
        config=config,
        waivers=waivers,
        base_baseline=base.base_baseline,
        pr_baseline=pr_baseline,
        base_present=base.base_present,
        changed_paths=changed_paths,
        pr_body=_pr_body() if changed_paths is not None else None,
        candidate_config=candidate,
        baseline_path=str(_BASELINE_PATH),  # --update-baseline 쓰기 경로.
        # 메타 축 재채점(axis_results)은 채점기 seam이 채워지면 산출 — 미머지 = 빈 dict(미실행).
        load_warnings=loaded.warnings + base.notes,
    )


@pytest.fixture(scope="module")
def eval_report(request: pytest.FixtureRequest):
    model_override = request.config.getoption("--model-override")
    # judge 재호출 K = 활성 프로파일(모델·T와 동일 채널, 코드 기본값 없음·결손 시 JobRejected).
    retries = load_eval_judge_retries(_CONFIG_PATH, model_override or "default")
    options = EvalOptions(
        judge_retries=retries,
        update_baseline=bool(request.config.getoption("--update-baseline")),
        model_override=model_override,
        slice=request.config.getoption("eval_slice"),
        is_ci=bool(os.environ.get("CI")),
    )
    return run_eval(options, _load_context(options))


def test_eval_suite_loads_all_registered_cases(eval_report) -> None:
    """누적 Eval셋 전 케이스가 CaseLoadError 없이 로드된다(스칼라 criteria 정본 — 등재 정합, A안).

    형제 6슬라이스(fdh-89·90·91·92·93·95) 케이스가 등재돼 있고 러너가 스칼라 criteria를 정본으로
    로드한다. 로드가 실패(CaseLoadError)하면 fixture가 에러나므로, 이 스위트가 도는 것 자체가 로드
    성공의 증거다 — 여기서는 슬라이스 커버리지·건수까지 확인한다.
    """
    slice_keys = {o.case_id.rsplit("-ev-", 1)[0] for o in eval_report.outcomes}
    for expected in ("fdh-89", "fdh-90", "fdh-91", "fdh-92", "fdh-93", "fdh-95"):
        assert expected in slice_keys, f"{expected} 슬라이스 케이스 미등재/미로드"
    assert len(eval_report.outcomes) >= 98  # 현재 등재분(6슬라이스 합).


def test_eval_suite_scores_cases_bound_to_pipeline_checkers(eval_report) -> None:
    """seam 실물화분 — 바인딩된 케이스는 **실제로 채점**된다(무판정 error 아님·파이프라인 검사기 통과).

    러너는 채점하지 않는다(이중 채점기 금지) — 판정은 `pipeline.eval_binding`의 검사기가 실
    파이프라인 함수(축 정규화·살균·필러 목록·어댑터 발견)를 호출해 케이스 `expected`와 대조한 결과다.
    """
    from pipeline.eval_binding import RULE_CHECKERS

    bound = sorted(RULE_CHECKERS)
    assert bound  # 바인딩 0이면 이 축이 무의미해진다(대조군).
    outcomes = {o.case_id: o for o in eval_report.outcomes}
    for case_id in bound:
        outcome = outcomes[case_id]
        assert not outcome.errored, f"{case_id} 무판정(채점기 호출 실패): {outcome.detail}"
        assert outcome.passed, f"{case_id} 불합격: {outcome.detail}"


def test_eval_suite_failsafes_when_pipeline_scorers_unbound(eval_report) -> None:
    """미바인딩 잔여분 — 자동 채점 층 케이스가 fail-safe error로 봉쇄돼 게이트가 통과하지 않는다.

    조용한 통과 0(무장 해제 방지 — 존재 이유): 채점기가 없는 케이스는 pass로 강등되지 않고
    무판정 error로 남는다(fail-open 금지). human 전용 케이스는 자동 채점 대상이 아니라 체크리스트로
    이연된다(error 아님). 전 케이스가 배선되기 전까지 이 게이트는 red다.
    """
    from pipeline.eval_binding import RULE_CHECKERS

    assert not eval_report.exit_ok  # 미바인딩 잔여 = 게이트 통과 불가(조용한 통과 0).
    outcomes = {o.case_id: o for o in eval_report.outcomes}
    autoscored = [case for case in load_cases(_CASES_ROOT).cases if case.auto_layers]
    unbound = [case for case in autoscored if case.id not in RULE_CHECKERS]
    assert unbound  # 미바인딩 잔여 존재(대조군).
    not_errored = [case.id for case in unbound if not outcomes[case.id].errored]
    assert not not_errored, f"미바인딩인데 error 아님(조용한 통과 봉쇄 실패): {not_errored}"
    assert eval_report.gate is not None and eval_report.gate.errored  # 게이트가 무판정을 fail로 집계.
