"""케이스 27 — 부분 실행 게이트 무효.

`--slice` + `--update-baseline` 조합은 거부한다 — 기준선 갱신·게이트 판정은 전체 실행만 유효.
부분 실행 자체는 게이트 판정 불가(권위 없음).
"""

from __future__ import annotations

import pytest
from evalset.errors import OptionsRejected
from evalset.gate import evaluate_gate
from evalset.options import EvalOptions, validate_options
from evalset.schema import CaseLayer
from evalset.scoring import CaseOutcome
from evalset.waiver import Waivers


def test_validate_options_rejects_slice_with_update_baseline() -> None:
    """`--slice` + `--update-baseline`은 거부(부분 실행은 기준선 갱신 불가 — 케이스 27)."""
    with pytest.raises(OptionsRejected, match="부분 실행"):
        validate_options(EvalOptions(judge_retries=2, slice="fdh-90", update_baseline=True))


def test_partial_slice_run_alone_is_valid() -> None:
    """`--slice` 단독(갱신 없음)은 유효(부분 실행 편의) — 조합만 거부."""
    validate_options(EvalOptions(judge_retries=2, slice="fdh-90"))  # 예외 없음.


def test_evaluate_gate_is_not_authoritative_for_partial_run() -> None:
    """부분 실행이면 게이트 판정 권위가 없다(전체 실행만 유효 — 케이스 27)."""
    outcome = CaseOutcome(
        case_id="fdh-90-ev-1",
        passed=True,
        score=None,
        errored=False,
        executed_layers=(CaseLayer.RULE,),
        checklist_deferred=False,
    )
    result = evaluate_gate(
        outcomes={"fdh-90-ev-1": outcome},
        cases={},
        waivers=Waivers(),
        base_baseline=None,
        pr_baseline=None,
        base_present=True,
        pr_adds_baseline=False,
        partial=True,
    )
    assert not result.authoritative
    assert result.mode == "partial"
