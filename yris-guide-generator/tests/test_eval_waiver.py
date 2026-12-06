"""케이스 11·12·13 — waiver.

waiver 적용 통과(11)·safety_critical waiver 무시(12 — 게이트 이중 방어)·safety_critical waiver
엔트리 로드 거부(13 — 효력 없는 엔트리 존재 자체 차단).
"""

from __future__ import annotations

from pathlib import Path

import pytest
from evalset.baseline import Baseline, CaseBaseline
from evalset.errors import WaiverRejected
from evalset.gate import evaluate_gate
from evalset.schema import CaseLayer
from evalset.scoring import CaseOutcome
from evalset.waiver import WaiverEntry, Waivers, load_waivers

from tests.support.eval_builders import make_case, write_yaml


def _outcome(case_id: str, *, passed: bool) -> CaseOutcome:
    return CaseOutcome(
        case_id=case_id,
        passed=passed,
        score=None,
        errored=False,
        executed_layers=(CaseLayer.RULE,),
        checklist_deferred=False,
    )


def _base(case_id: str) -> Baseline:
    return Baseline(cases={case_id: CaseBaseline(passed=True, score=None, updated="2026-07-20")})


def _entry() -> WaiverEntry:
    return WaiverEntry(reason="오라벨 판명 대기", date="2026-07-22", pr="#42")


def test_evaluate_gate_applies_valid_waiver_to_non_safety_drop() -> None:
    """비안전 하락에 유효 waiver가 있으면 fail 아님·보고에 waiver 명시(케이스 11)."""
    case_id = "fdh-90-ev-1"
    waivers = Waivers(entries={case_id: _entry()})
    pr = Baseline(cases={case_id: CaseBaseline(passed=False, score=None, updated="2026-07-22")})
    result = evaluate_gate(
        outcomes={case_id: _outcome(case_id, passed=False)},
        cases={case_id: make_case(case_id, safety_critical=False)},
        waivers=waivers,
        base_baseline=_base(case_id),
        pr_baseline=pr,  # 낮춘 기준선 + waiver 동반 커밋.
        base_present=True,
        pr_adds_baseline=False,
    )
    assert result.passed
    assert case_id in result.waived


def test_evaluate_gate_ignores_waiver_for_safety_critical_drop() -> None:
    """safety_critical 하락은 waiver 엔트리가 있어도 무시·fail(게이트 이중 방어 — 케이스 12)."""
    case_id = "fdh-90-ev-2"
    waivers = Waivers(entries={case_id: _entry()})  # 로드 우회로 주입된 효력 없는 엔트리.
    pr = Baseline(cases={case_id: CaseBaseline(passed=False, score=None, updated="2026-07-22")})
    result = evaluate_gate(
        outcomes={case_id: _outcome(case_id, passed=False)},
        cases={case_id: make_case(case_id, safety_critical=True)},
        waivers=waivers,
        base_baseline=_base(case_id),
        pr_baseline=pr,
        base_present=True,
        pr_adds_baseline=False,
    )
    assert not result.passed
    assert case_id in result.safety_blocked
    assert case_id not in result.waived


def test_load_waivers_rejects_entry_for_safety_critical_case(tmp_path: Path) -> None:
    """waivers.yaml에 safety_critical 케이스 키가 등록되면 로드 시점 거부(케이스 13)."""
    case_id = "fdh-90-ev-3"
    path = write_yaml(
        tmp_path / "waivers.yaml",
        {"entries": {case_id: {"reason": "x", "date": "2026-07-22", "pr": "#1"}}},
    )
    cases = {case_id: make_case(case_id, safety_critical=True)}
    with pytest.raises(WaiverRejected, match="waiver 불가"):
        load_waivers(path, cases=cases)


def test_load_waivers_rejects_quarantine_recall_reserved_key(tmp_path: Path) -> None:
    """검역 재현율 축 예약 키는 로드 거부(safety 동급 — 케이스 13 동형·케이스 17 이중 방어)."""
    path = write_yaml(
        tmp_path / "waivers.yaml",
        {"entries": {"meta/quarantine.recall": {"reason": "x", "date": "2026-07-22", "pr": "#1"}}},
    )
    with pytest.raises(WaiverRejected, match="누출 방향"):
        load_waivers(path, cases={})


def test_evaluate_gate_notes_expired_waiver_for_non_dropped_case() -> None:
    """하락 없는 케이스에 waiver 엔트리가 존재하면 만료 정리 경고(비차단)."""
    case_id = "fdh-90-ev-7"
    base = _base(case_id)  # 합격.
    result = evaluate_gate(
        outcomes={case_id: _outcome(case_id, passed=True)},  # 하락 아님.
        cases={case_id: make_case(case_id)},
        waivers=Waivers(entries={case_id: _entry()}),
        base_baseline=base,
        pr_baseline=base,
        base_present=True,
        pr_adds_baseline=False,
    )
    assert result.passed  # 만료 경고는 비차단.
    assert any("만료 정리 대상" in note for note in result.notes)


def test_load_waivers_accepts_waivable_meta_axis_keys(tmp_path: Path) -> None:
    """waiver 가능 메타 축 예약 키는 로드된다(음성 대조)."""
    path = write_yaml(
        tmp_path / "waivers.yaml",
        {"entries": {"meta/holdout": {"reason": "루브릭 튜닝", "date": "2026-07-22", "pr": "#5"}}},
    )
    waivers = load_waivers(path, cases={})
    assert waivers.waiver_for("meta/holdout") is not None
