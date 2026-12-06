"""골든셋 메타-Eval —(train/holdout 오염 차단)·(정밀도/재현율·불량 놓침 검출).

대상: `harness.golden`. 저장 포맷·러너 강제는 — 이 슬라이스는 내용·대조·산출 로직.
"""

from __future__ import annotations

from harness.golden import (
    GoldenCase,
    GoldenSplit,
    holdout_cases,
    inspect_split,
    score_meta_eval,
)
from harness.verdict import Decision, Finding, ScoringVerdict


def _case(case_id: str, split: GoldenSplit, *, label_fail: bool, must_catch: bool = False) -> GoldenCase:
    return GoldenCase(
        case_id=case_id,
        layer="view",
        block="season-summary",
        split=split,
        label_fail=label_fail,
        must_catch=must_catch,
    )


def _verdict(decision: Decision) -> ScoringVerdict:
    findings = (Finding("summary_faithfulness", "s", "r"),) if decision is Decision.FAIL else ()
    return ScoringVerdict(decision=decision, confidence=0.7, findings=findings)


# ──: train 사례의 평가 재사용 시도 → 차단(오염 방지) ──────────────
def test_inspect_split_detects_train_case_reused_in_holdout() -> None:
    cases = [
        _case("c1", GoldenSplit.TRAIN, label_fail=True),
        _case("c1", GoldenSplit.HOLDOUT, label_fail=True),  # 같은 id 양쪽 = 오염
        _case("c2", GoldenSplit.HOLDOUT, label_fail=False),
    ]
    report = inspect_split(cases)
    assert report.contaminated is True
    assert "c1" in report.contamination


def test_inspect_split_clean_when_no_overlap() -> None:
    cases = [
        _case("c1", GoldenSplit.TRAIN, label_fail=True),
        _case("c2", GoldenSplit.HOLDOUT, label_fail=False),
    ]
    assert inspect_split(cases).contaminated is False


def test_holdout_cases_excludes_train_examples() -> None:
    cases = [
        _case("c1", GoldenSplit.TRAIN, label_fail=True),
        _case("c2", GoldenSplit.HOLDOUT, label_fail=False),
    ]
    assert [c.case_id for c in holdout_cases(cases)] == ["c2"]


# ──: 홀드아웃 재채점 → 일치율 + 정밀도/재현율, 불량 놓침(재현율 하락) 검출 ──
def test_meta_eval_detects_recall_drop_when_must_catch_missed() -> None:
    must_catch = _case("mc", GoldenSplit.HOLDOUT, label_fail=True, must_catch=True)
    caught = _case("f", GoldenSplit.HOLDOUT, label_fail=True)
    clean = _case("n", GoldenSplit.HOLDOUT, label_fail=False)
    pairs = [
        (must_catch, _verdict(Decision.PASS)),  # FN — 불량 놓침
        (caught, _verdict(Decision.FAIL)),  # TP
        (clean, _verdict(Decision.PASS)),  # TN
    ]
    scores = score_meta_eval(pairs)
    assert scores.recall < 1.0  # 불량 놓침 검출(재현율 하락).
    assert scores.precision == 1.0  # 과잉 지적 0.
    assert 0.0 <= scores.agreement <= 1.0


def test_meta_eval_precision_drops_on_over_flagging() -> None:
    clean1 = _case("n1", GoldenSplit.HOLDOUT, label_fail=False)
    fail1 = _case("f1", GoldenSplit.HOLDOUT, label_fail=True)
    pairs = [
        (clean1, _verdict(Decision.FAIL)),  # FP — 과잉 지적
        (fail1, _verdict(Decision.FAIL)),  # TP
    ]
    scores = score_meta_eval(pairs)
    assert scores.precision == 0.5  # TP 1 / (TP 1 + FP 1)
    assert scores.recall == 1.0


def test_recall_parameter_preserved_requires_must_catch_in_holdout() -> None:
    all_train = [_case("mc", GoldenSplit.TRAIN, label_fail=True, must_catch=True)]
    assert inspect_split(all_train).recall_parameter_preserved is False  # 전량 train 금지.
    with_holdout = [_case("mc", GoldenSplit.HOLDOUT, label_fail=True, must_catch=True)]
    assert inspect_split(with_holdout).recall_parameter_preserved is True
