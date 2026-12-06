"""워밍업 모드 라우팅 —(T 비활성 → 결정적 검사 실패분만 needs-human 라우팅).

대상: `harness.t_ops.route_needs_human`·`mode_for`. LLM 심판 판정·신뢰도는 기록만(라우팅 비활성).
"""

from __future__ import annotations

from harness.t_ops import HarnessMode, mode_for, route_needs_human
from harness.verdict import Decision, Finding, ScoringVerdict
from harness.vocab import DeltaCriterion, Layer

_WARMUP_T = 1.0  # T 잠금(≥1.0) = 워밍업.
_ACTIVE_T = 0.85


def _verdict(*, decision=Decision.FAIL, confidence=0.9, findings=(), unsafe=False, parse_failed=False):
    return ScoringVerdict(
        decision=decision,
        confidence=confidence,
        findings=tuple(findings),
        unsafe=unsafe,
        parse_failed=parse_failed,
    )


def _finding(criterion: str) -> Finding:
    return Finding(criterion=criterion, target="k1", reason="fixture")


def test_mode_for_warmup_when_t_locked() -> None:
    assert mode_for(_WARMUP_T) is HarnessMode.WARMUP
    assert mode_for(_ACTIVE_T) is HarnessMode.ACTIVE


# ── 워밍업: 결정적 검사 실패분만 라우팅(LLM 심판 fail은 기록만) ──────────
def test_warmup_does_not_route_llm_judge_only_failure() -> None:
    verdict = _verdict(decision=Decision.FAIL, findings=[_finding(DeltaCriterion.TOPICALITY.value)])
    assert route_needs_human(Layer.DELTA, verdict, t=_WARMUP_T) is False


def test_warmup_routes_deterministic_check_failure() -> None:
    verdict = _verdict(decision=Decision.FAIL, findings=[_finding(DeltaCriterion.EMPTY_VALUE.value)])
    assert route_needs_human(Layer.DELTA, verdict, t=_WARMUP_T) is True


def test_warmup_does_not_route_low_confidence_pass() -> None:
    verdict = _verdict(decision=Decision.PASS, confidence=0.2, findings=[])
    assert route_needs_human(Layer.DELTA, verdict, t=_WARMUP_T) is False


def test_warmup_still_routes_unsafe_and_parse_failure() -> None:
    assert route_needs_human(Layer.DELTA, _verdict(unsafe=True), t=_WARMUP_T) is True
    assert route_needs_human(Layer.DELTA, _verdict(parse_failed=True), t=_WARMUP_T) is True


# ── 활성: 심판 fail 또는 신뢰도<T 라우팅(대조 — 방향) ──────────────
def test_active_routes_judge_failure_and_low_confidence() -> None:
    judge_fail = _verdict(decision=Decision.FAIL, findings=[_finding(DeltaCriterion.TOPICALITY.value)])
    low_conf_pass = _verdict(decision=Decision.PASS, confidence=0.2, findings=[])
    good_pass = _verdict(decision=Decision.PASS, confidence=0.95, findings=[])
    assert route_needs_human(Layer.DELTA, judge_fail, t=_ACTIVE_T) is True
    assert route_needs_human(Layer.DELTA, low_conf_pass, t=_ACTIVE_T) is True
    assert route_needs_human(Layer.DELTA, good_pass, t=_ACTIVE_T) is False
