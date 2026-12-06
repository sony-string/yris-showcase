"""기권 계약 —(범위 밖 criterion 드롭)·(소스-부재 필터)·(근거 부재 finding 드롭).

대상: `harness.checkers` 기권 필터 + `harness.scoring` 통합(LLM 산출 finding에 필터 적용).
"""

from __future__ import annotations

from harness.checkers import (
    apply_abstention,
    drop_evidence_absent,
    drop_out_of_scope,
    drop_source_absent,
)
from harness.verdict import Finding
from harness.vocab import DeltaCriterion, Layer

from tests.support.harness_builders import batch, card, jf, judge_json, make_scorer


def _finding(criterion: str, target: str = "k1", *, evidence_line: int | None = None) -> Finding:
    return Finding(criterion=criterion, target=target, reason="fixture", evidence_line=evidence_line)


# ──: 범위 밖 criterion 드롭(생성기·기록 미전달) ──────────────────
def test_drop_out_of_scope_removes_finding_outside_whitelist() -> None:
    findings = [_finding("not_a_criterion"), _finding(DeltaCriterion.TOPICALITY.value)]
    kept = drop_out_of_scope(Layer.DELTA, findings)
    assert [f.criterion for f in kept] == [DeltaCriterion.TOPICALITY.value]


def test_score_drops_out_of_scope_judge_finding_before_returning() -> None:
    # LLM 심판이 범위 밖 criterion을 뱉어도 채점 함수가 드롭한다(코드 강제).
    scorer = make_scorer([judge_json(findings=[jf("bogus_criterion", "k1")])])
    verdict = scorer.score(layer="delta", mode="per_card", target=batch(card("k1", "content")), context={})
    assert all(f.criterion != "bogus_criterion" for f in verdict.findings)


# ──: 소스-부재 필터(진위 판정 미끄러짐 0) ────────────────────────
def test_drop_source_absent_removes_finding_citing_line_not_in_source() -> None:
    source_index = {1: "line one", 2: "line two"}
    findings = [_finding(DeltaCriterion.TOPICALITY.value, evidence_line=99)]
    kept = drop_source_absent(findings, source_index)
    assert kept == []


def test_drop_source_absent_keeps_finding_citing_present_line() -> None:
    source_index = {1: "line one", 2: "line two"}
    findings = [_finding(DeltaCriterion.TOPICALITY.value, evidence_line=2)]
    kept = drop_source_absent(findings, source_index)
    assert len(kept) == 1


def test_score_source_absence_filter_blocks_fact_absent_from_source() -> None:
    scorer = make_scorer([judge_json(findings=[jf("topicality", "k1", evidence_line=99)])])
    verdict = scorer.score(
        layer="delta",
        mode="per_card",
        target=batch(card("k1", "content")),
        context={"source_index": {1: "only line"}},
    )
    assert verdict.findings == ()


# ──: 근거 인용 부재 finding 드롭(나머지 유지) ─────────────────────
def test_drop_evidence_absent_drops_only_findings_without_valid_citation() -> None:
    findings = [
        _finding(DeltaCriterion.TOPICALITY.value, "k1", evidence_line=2),
        _finding(DeltaCriterion.SPECIFICITY.value, "k2", evidence_line=5),
        _finding(DeltaCriterion.TOPICALITY.value, "k3", evidence_line=None),
    ]
    kept = drop_evidence_absent(findings, frozenset({2}))
    targets = {f.target for f in kept}
    assert targets == {"k1", "k3"}  # k2(line 5 부재) 드롭, k1(실재)·k3(라인 미인용) 유지


def test_apply_abstention_chains_three_filters() -> None:
    findings = [
        _finding("out_of_scope", "k0"),  # 범위 밖 → 드롭
        _finding(DeltaCriterion.TOPICALITY.value, "k1", evidence_line=1),  # 소스 실재·인용 실재 → 유지
        _finding(DeltaCriterion.SPECIFICITY.value, "k2", evidence_line=99),  # 소스 부재 → 드롭
    ]
    kept = apply_abstention(
        Layer.DELTA, findings, source_index={1: "l1"}, evidence_lines=frozenset({1})
    )
    assert [f.target for f in kept] == ["k1"]
