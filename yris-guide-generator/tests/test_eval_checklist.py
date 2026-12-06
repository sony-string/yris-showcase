"""케이스 14·15·16 — 상층 사람 확인 체크리스트.

소관 한정 산출(14 — 변경 반경 비례)·안전 제약 미체크=fail(15 머지 조건)·비안전 상층=비차단(16).
"""

from __future__ import annotations

from evalset.checklist import build_checklist, verify_checklist
from evalset.schema import CaseLayer

from tests.support.eval_builders import make_case


def _human_case(case_id: str, *, safety_critical: bool) -> dict:
    return {
        case_id: make_case(
            case_id,
            layer=(CaseLayer.RULE, CaseLayer.HUMAN),
            safety_critical=safety_critical,
            human_check=f"사람 확인: {case_id}",
        )
    }


def test_build_checklist_includes_only_cases_of_changed_slices() -> None:
    """ 소관 경로만 변경 시 소관 상층 케이스는 목록 미포함(케이스 14)."""
    cases = {
        **_human_case("fdh-91-ev-1", safety_critical=True),
        **_human_case("fdh-95-ev-1", safety_critical=False),
    }
    checklist = build_checklist(cases, ["harness/judge.py"])  # harness/ → fdh-95.
    ids = [item.case_id for item in checklist.items]
    assert ids == ["fdh-95-ev-1"]  # 변경 반경(fdh-95)에 비례 — fdh-91 제외.


def test_verify_checklist_fails_when_safety_item_unchecked_and_passes_when_checked() -> None:
    """안전 제약 상층 체크박스가 PR 본문에 미체크면 fail·체크 시 통과(케이스 15)."""
    cases = _human_case("fdh-91-ev-2", safety_critical=True)
    checklist = build_checklist(cases, ["pipeline/subtitle/score.py"])  # → fdh-91.

    unchecked = verify_checklist(checklist, pr_body="검역 라벨은 확인 예정")
    assert not unchecked.passed
    assert "fdh-91-ev-2" in unchecked.unchecked_safety

    checked = verify_checklist(checklist, pr_body="- [x] fdh-91-ev-2 검역 정탐 확인")
    assert checked.passed


def test_verify_checklist_treats_non_safety_upper_as_non_blocking() -> None:
    """비안전 상층 케이스만 있으면 표시만·게이트 판정 불변(케이스 16 — PR 본문 존재·미체크)."""
    cases = _human_case("fdh-95-ev-2", safety_critical=False)
    checklist = build_checklist(cases, ["harness/dispatcher.py"])
    verdict = verify_checklist(checklist, pr_body="아직 미체크")
    assert verdict.passed  # 비차단.
    assert "fdh-95-ev-2" in verdict.displayed_non_safety


def test_verify_checklist_fails_when_pr_body_absent_even_for_non_safety_only() -> None:
    """체크리스트 산출 대상인데 PR 본문이 아예 없으면 fail — 비안전만이어도(트립와이어)."""
    cases = _human_case("fdh-95-ev-3", safety_critical=False)
    checklist = build_checklist(cases, ["harness/dispatcher.py"])
    verdict = verify_checklist(checklist, pr_body=None)
    assert not verdict.passed  # 케이스 16(비안전 비차단)은 본문 존재+미체크 경로만 — 본문 부재는 규율 위반.


# ── Defect A — fail-safe escalation(미매핑·전역 트리거 = 전 슬라이스 상층 안전 케이스) ──
def _multi_slice_cases() -> dict:
    return {
        **_human_case("fdh-91-ev-9", safety_critical=True),
        **_human_case("fdh-95-ev-9", safety_critical=False),
    }


def test_build_checklist_escalates_to_all_slices_for_global_config_change() -> None:
    """config(모델 배정) 전역 변경 = 전 슬라이스 상층 안전 케이스 산출(빈 체크리스트 우회 차단 — Defect A)."""
    checklist = build_checklist(_multi_slice_cases(), ["config/pipeline.toml"])
    ids = {item.case_id for item in checklist.items}
    assert ids == {"fdh-91-ev-9", "fdh-95-ev-9"}  # 전 슬라이스 산출.
    assert any(item.safety_critical for item in checklist.items)  # 안전 케이스 포함 → 머지 조건.


def test_build_checklist_escalates_for_gates_central_vocab_change() -> None:
    """gates(중앙 안전 어휘) 변경 = 전 슬라이스 escalate(안전 어휘 전역 영향 — Defect A)."""
    checklist = build_checklist(_multi_slice_cases(), ["gates/policy.py"])
    assert {item.case_id for item in checklist.items} == {"fdh-91-ev-9", "fdh-95-ev-9"}


def test_build_checklist_escalates_for_unmapped_trigger_path() -> None:
    """트리거 경로인데 미매핑(예: 신설 llm 경로)이면 fail-safe 전역 산출(조용한 통과 금지 — Defect A)."""
    checklist = build_checklist(_multi_slice_cases(), ["llm/brand-new-node/prompt.txt"])
    assert {item.case_id for item in checklist.items} == {"fdh-91-ev-9", "fdh-95-ev-9"}


def test_build_checklist_maps_llm_slice_path_to_owning_slice() -> None:
    """매핑된 llm 슬라이스 경로는 그 슬라이스만 산출(escalation 아님 — 변경 반경 비례)."""
    checklist = build_checklist(_multi_slice_cases(), ["llm/subtitle/score-prompt.txt"])
    assert {item.case_id for item in checklist.items} == {"fdh-91-ev-9"}  # fdh-91만.


def test_global_change_without_pr_check_fails_gate_surface() -> None:
    """모델/안전 전역 변경 → 안전 체크리스트 산출 → PR 미체크 = fail(빈 체크리스트 fail-open 봉쇄)."""
    checklist = build_checklist(_multi_slice_cases(), ["config/models.toml"])
    verdict = verify_checklist(checklist, pr_body="모델 교체 — 확인 예정")  # 안전 항목 미체크.
    assert not verdict.passed
    assert "fdh-91-ev-9" in verdict.unchecked_safety
