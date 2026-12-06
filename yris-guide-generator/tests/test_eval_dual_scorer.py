"""케이스 3 — 이중 채점기 금지: 러너 모듈 정적 의존 검사.

러너에 채점 로직 자체 구현 0 — 파이프라인 검사기·judge import만. 두 축으로 강제한다:
  ① 구조 가드 — `ScoringRegistry.bind_*`는 러너 패키지(`evalset.`) 내부 채점기를 거부한다(러너가
     채점기를 자기 안에 두는 경로를 구조적으로 막음). 파이프라인/테스트 페이크는 통과.
  ② 정적 검사 — `evalset/` 런타임 모듈은 판정(`CaseScore`)을 **구성하지 않는다**(AST). 판정은
     외부 채점기에서 받는다(러너는 지휘만).
"""

from __future__ import annotations

import ast
from pathlib import Path

import pytest
from evalset.errors import DualScorerError
from evalset.scoring import CaseScore, ScoringRegistry

import evalset
from tests.support.eval_builders import FakeJudge, FakeRuleChecker, RecordingTarget

_PKG_DIR = Path(evalset.__file__).parent
# 판정을 정당하게 생산·정의하는 모듈(계약 정의처). 이외 러너 모듈은 CaseScore를 구성하면 안 된다.
_SCORE_DEFINING_MODULES = {"scoring.py"}


class _InternalChecker:
    """러너 패키지 내부에서 정의된 척하는 채점기(module을 evalset.*로 위장)."""

    def check(self, case: object, target_output: object) -> CaseScore:
        return CaseScore(passed=True)


_InternalChecker.__module__ = "evalset.sneaky_scorer"


def test_bind_rule_rejects_runner_internal_scorer() -> None:
    """러너 패키지 내부 채점기 바인딩은 거부된다(이중 채점기 금지 구조 강제)."""
    registry = ScoringRegistry()
    with pytest.raises(DualScorerError, match="이중 채점기 금지"):
        registry.bind_rule("x", _InternalChecker())


def test_bind_judge_and_target_reject_runner_internal_scorer() -> None:
    """judge·target 바인딩도 러너 내부 원천을 거부한다(세 경로 전부 방어)."""
    registry = ScoringRegistry()
    internal = _InternalChecker()
    with pytest.raises(DualScorerError):
        registry.bind_judge("j", internal)  # type: ignore[arg-type]
    with pytest.raises(DualScorerError):
        registry.bind_target("t", internal)  # type: ignore[arg-type]


def test_bind_accepts_pipeline_and_fake_namespace_scorers() -> None:
    """파이프라인/테스트 페이크(러너 밖) 채점기는 바인딩된다(import 재사용 경로)."""
    registry = ScoringRegistry()
    registry.bind_rule("rule_checker", FakeRuleChecker())
    registry.bind_judge("judge_checker", FakeJudge())
    registry.bind_target("derive", RecordingTarget())
    assert set(registry.rules) == {"rule_checker"}
    assert set(registry.judges) == {"judge_checker"}
    assert set(registry.targets) == {"derive"}


def test_runner_modules_construct_no_case_score() -> None:
    """러너 런타임 모듈(scoring.py 계약 정의 제외)은 CaseScore를 구성하지 않는다(채점 로직 0)."""
    offenders: dict[str, list[int]] = {}
    for path in sorted(_PKG_DIR.glob("*.py")):
        if path.name in _SCORE_DEFINING_MODULES:
            continue
        tree = ast.parse(path.read_text(encoding="utf-8"))
        hits = [
            node.lineno
            for node in ast.walk(tree)
            if isinstance(node, ast.Call)
            and isinstance(node.func, ast.Name)
            and node.func.id == "CaseScore"
        ]
        if hits:
            offenders[path.name] = hits
    assert offenders == {}, f"러너가 판정을 직접 구성(이중 채점기 금지 위반): {offenders}"
