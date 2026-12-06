""" evalset 등재 검증 — 케이스 파일이 스키마·키 규약 준수(DoD ①).

케이스 데이터의 스키마 정합·유일성·평가층 배정·규칙 케이스↔테스트 매핑을 여기서 검증한다. 실제
규칙 검증은 각 criteria가 가리키는 픽스처 테스트가 담당(DoD ②).

⚠️ **미등재 케이스 2건**이 있다 — 두 행(surfaces 해시 완전성·격리율 분모)의 구현·테스트는 develop에
있으나 케이스 파일이 없다(보고 사항). 등재 집합을 명시 열거해 그 공백이 '전 행 등재'로 보이지
않게 한다.
"""

from __future__ import annotations

import ast
from pathlib import Path

import pytest
import yaml

_CASES_DIR = Path(__file__).resolve().parents[1] / "evalset" / "cases" / "fdh-93"
_REPO_ROOT = Path(__file__).resolve().parents[1]

# 필수 필드(5요소 + 메타 필드).
_REQUIRED = {"id", "slice", "layer", "safety_critical", "links", "input", "expected", "criteria"}
# 등재 케이스 =~16 +~25(스키마 개정 2종·해시 2층·비-delta 반경). 그 2건은 공백.
# 26~29는 실검수 수확 케이스(원피스 1~3화 어드민 확정 판정 — 노출 정책 2·fold 백스톱·번역 위생).
_EXPECTED_IDS = {f"fdh-93-ev-{n}" for n in [*range(1, 17), *range(19, 30)]}
# 평가층 하(규칙) =~13·15·16·19~25(하+상, = 중) + 수확 26~28(29 = 중).
_RULE_ONLY_IDS = {
    f"fdh-93-ev-{n}"
    for n in [1, 2, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 15, 16, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28]
}


def _load_all() -> dict[str, dict]:
    docs: dict[str, dict] = {}
    for path in sorted(_CASES_DIR.glob("*.yaml")):
        doc = yaml.safe_load(path.read_text(encoding="utf-8"))
        docs[doc["id"]] = doc
    return docs


def test_evalset_registers_the_expected_case_set():
    """ 케이스 등재 집합(유일 키) — 공백은 명시 열거로 드러난다."""
    docs = _load_all()
    assert set(docs) == _EXPECTED_IDS
    assert len(docs) == len(_EXPECTED_IDS)


@pytest.mark.parametrize("case_id", sorted(_EXPECTED_IDS), ids=sorted(_EXPECTED_IDS))
def test_case_conforms_to_fdh96_schema(case_id):
    """각 케이스가 스키마(필수 필드·슬라이스·키 규약) 준수."""
    doc = _load_all()[case_id]
    assert set(doc) >= _REQUIRED, f"{case_id} 필수 필드 결손: {_REQUIRED - set(doc)}"
    assert doc["slice"] == "fdh-93"
    assert doc["id"] == case_id  # 키 규약: <소관 슬라이스>-<로컬 EV 번호>
    assert isinstance(doc["layer"], list) and doc["layer"]
    assert set(doc["layer"]) <= {"rule", "judge", "human"}
    assert isinstance(doc["safety_critical"], bool)
    assert isinstance(doc["links"], list) and doc["links"]


def test_safety_critical_cases_marked_for_waiver_ban():
    """(스포일러) 연결 케이스는 safety_critical=true(자동 상층·waiver 불가)."""
    docs = _load_all()
    for doc in docs.values():
        # 정확 토큰 membership(부분문자열 금지 — 'Q'이 ''을 오탐).
        links = set(doc["links"])
        if "C-1" in links or "C-5" in links or "FM-1" in links:
            assert doc["safety_critical"] is True, f"{doc['id']} 안전·치명인데 미표기"


def test_human_layer_cases_carry_human_check():
    """상층(human) 병기 케이스는 human_check 문구 보유(체크리스트 원문)."""
    docs = _load_all()
    for doc in docs.values():
        if "human" in doc["layer"]:
            assert doc.get("human_check"), f"{doc['id']} 상층인데 human_check 부재"


def test_rule_cases_point_to_existing_test_module():
    """평가층 하(규칙) 14행의 criteria가 실재 테스트 모듈을 가리킨다(픽스처 기반 검증 매핑)."""
    docs = _load_all()
    for case_id in _RULE_ONLY_IDS:
        criteria = docs[case_id]["criteria"]
        assert "::" in criteria, f"{case_id} criteria 형식(module::test) 아님: {criteria}"
        module_path = criteria.split("::", 1)[0]
        assert (_REPO_ROOT / module_path).is_file(), f"{case_id} criteria 테스트 모듈 부재: {module_path}"


def _test_function_names(module_path: str) -> set[str]:
    """테스트 모듈의 톱레벨 함수 이름 집합 — ast 파싱(수집·import 없이 결정적)."""
    tree = ast.parse((_REPO_ROOT / module_path).read_text(encoding="utf-8"))
    return {
        node.name for node in tree.body if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef))
    }


def test_every_case_criteria_resolves_to_an_existing_test_node():
    """criteria가 실재 테스트 **노드**를 가리킨다 — 모듈 존재만 보면 개명·삭제가 조용히 통과한다.

    실사고: 마스킹 수술이 gate② 폴백 테스트를 개명했는데(safety_critical)의 criteria가 옛 이름을
    계속 가리켰고, 모듈 파일만 단정하던 위 가드가 잡지 못해 앵커 끊긴 채로 전량 초록이었다. 노드
    이름까지 해석해 개명 즉시 실패하게 한다. 등재 케이스 **전량**에 건다 —(하+상)·(중)의
    규칙 검증분도 같은 앵커 계약이다.
    """
    for case_id, doc in sorted(_load_all().items()):
        criteria = doc["criteria"]
        module_path, _, node_id = criteria.partition("::")
        assert node_id, f"{case_id} criteria 형식(module::test) 아님: {criteria}"
        assert node_id in _test_function_names(module_path), (
            f"{case_id} criteria 테스트 노드 부재(개명·삭제?): {criteria}"
        )


def test_ev14_is_judge_layer_non_blocking():
    """ = 중(judge) — semantic 자문(비차단). 안전망은 결정적 게이트+사람(범위 밖)."""
    doc = _load_all()["fdh-93-ev-14"]
    assert doc["layer"] == ["judge"]


def test_ev3_is_rule_plus_human_layer():
    """ = 하+상(rule+human) — resolve 규칙 + 본명 미노출 사람 확인."""
    doc = _load_all()["fdh-93-ev-3"]
    assert set(doc["layer"]) == {"rule", "human"}
