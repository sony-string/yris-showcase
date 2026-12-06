"""케이스 23·31 — 모델 실측 오버라이드.

`--model-override` 실측 실행은 후보 프로파일로 전 케이스 실행·보고 산출(PRD derive 재현율
포함)하되 기준선/게이트 무변화(23). `--model-override` + `--update-baseline`은 거부 — 실측 결과의
기준선 오염 차단(31).
"""

from __future__ import annotations

import inspect

import pytest
from evalset.errors import OptionsRejected
from evalset.model_override import run_model_override
from evalset.options import EvalOptions, validate_options
from evalset.schema import CaseLayer
from evalset.scoring import ScoringRegistry

from tests.support.eval_builders import FakeRuleChecker, RecordingTarget, config_snapshot, make_case


def test_run_model_override_reports_without_touching_gate_or_baseline() -> None:
    """후보 프로파일로 전 케이스 실행·derive 재현율 산출·기준선/게이트 무변화(케이스 23)."""
    cases = [
        make_case("fdh-91-ev-1", target="derive"),
        make_case("fdh-90-ev-1"),
    ]
    registry = ScoringRegistry()
    for case in cases:  # 채점기 바인딩은 케이스 키(id)로(A안 — criteria 스칼라는 라우팅 키 아님).
        registry.bind_rule(case.id, FakeRuleChecker(passes=True))
    registry.bind_target("derive", RecordingTarget())

    report = run_model_override(
        cases, registry, candidate_config=config_snapshot(), judge_retries=1
    )

    assert report.profile == "test"
    assert not report.gate_touched  # 게이트·기준선 무관여(불변식).
    assert report.derive_recall == 1.0  # derive(target) 케이스 재현율(PRD).
    # 실측 함수 시그니처에 기준선 인자가 없음을 구조적으로 확인(오염 차단).
    assert "baseline" not in inspect.signature(run_model_override).parameters


def test_run_model_override_returns_none_recall_without_derive_cases() -> None:
    """derive(target) 케이스가 없으면 재현율은 None(과소추출 탐지 대상 부재)."""
    cases = [make_case("fdh-90-ev-2", layer=(CaseLayer.RULE,))]
    registry = ScoringRegistry()
    registry.bind_rule(cases[0].id, FakeRuleChecker(passes=True))
    report = run_model_override(cases, registry, candidate_config=config_snapshot(), judge_retries=1)
    assert report.derive_recall is None


def test_validate_options_rejects_model_override_with_update_baseline() -> None:
    """`--model-override` + `--update-baseline`은 거부(실측 결과의 기준선 오염 차단 — 케이스 31)."""
    options = EvalOptions(judge_retries=2, model_override="candidate-a", update_baseline=True)
    with pytest.raises(OptionsRejected, match="기준선 오염"):
        validate_options(options)
