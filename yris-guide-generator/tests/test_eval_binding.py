"""`pipeline.eval_binding` — 바인딩된 결정적 검사기가 케이스 `expected`에 **실제로 민감한가**.

Eval 케이스가 주장하는 성질은 검사기가 그 키를 실제로 대조할 때만 보증된다. 읽지 않는 기대 키
(장식)나 스위치형 검사(`if expected[key]:` — 기대를 false로 바꾸면 검사가 통째로 꺼짐)는 케이스를
**변조에 둔감**하게 만들어, 게이트가 초록인데 아무것도 보증하지 않는 상태를 만든다(적대 검토
confirmed — `fdh-89-ev-4`의 `compared_ordinal_for_season_forms`·`range_compared_on_max`가
미대조였고 `all_future_variants_dropped`는 스위치였다).

방법: 케이스 `expected`의 키 하나를 **타입 보존 변조**하고 그 케이스의 바인딩 검사기를 그대로
돌린다 — 기대를 바꿨으면 판정은 반드시 뒤집혀야 한다(FAIL). 검사기·케이스는 실물을 쓴다
(러너·픽스처 대역 없음 — 이중 채점기 금지 유지).
"""

from __future__ import annotations

from dataclasses import replace
from pathlib import Path
from typing import Any

import pytest
from evalset.loader import load_cases
from pipeline.eval_binding import RULE_CHECKERS

import evalset

_CASES = {case.id: case for case in load_cases(Path(evalset.__file__).parent / "cases").cases}


def _mutate(value: Any) -> Any:
    """타입 보존 변조 — 값만 바꾸고 스키마 형태는 유지한다(로더·검사기 형변환은 그대로 통과)."""
    if isinstance(value, bool):
        return not value
    if isinstance(value, int):
        return value + 1
    if isinstance(value, float):
        return value + 1.0
    if isinstance(value, str):
        return f"{value}-mutated"
    if isinstance(value, list):
        return [_mutate(item) for item in value] if value else [0]
    if isinstance(value, dict):
        return {k: _mutate(v) for k, v in value.items()} if value else {"mutated": 0}
    return value


def _targets() -> list[tuple[str, str]]:
    return [
        (case_id, key)
        for case_id in sorted(RULE_CHECKERS)
        for key in sorted(dict(_CASES[case_id].expected))
    ]


_TARGETS = _targets()


def test_every_bound_case_is_loadable_and_has_expected_keys() -> None:
    """대조군 — 바인딩 케이스가 실재하고 기대 키를 갖는다(변조 축이 공집합이면 아래가 무의미)."""
    assert sorted(RULE_CHECKERS) == [
        "fdh-89-ev-1",
        "fdh-89-ev-14",
        "fdh-89-ev-15",
        "fdh-89-ev-17",
        "fdh-89-ev-19",
        "fdh-89-ev-2",
        "fdh-89-ev-3",
        "fdh-89-ev-4",
        # 실검수 수확 케이스(원피스 1~3화 어드민 확정 판정 유래 — rule층 기계 입력).
        "fdh-90-ev-22",
        "fdh-92-ev-31",
        "fdh-92-ev-32",
        "fdh-93-ev-26",
        "fdh-93-ev-27",
        "fdh-93-ev-28",
        "fdh-95-ev-24",
    ]
    assert _TARGETS
    assert all(case_id in _CASES for case_id, _key in _TARGETS)


@pytest.mark.parametrize("case_id", sorted(RULE_CHECKERS), ids=sorted(RULE_CHECKERS))
def test_bound_checker_passes_the_unmutated_case(case_id: str) -> None:
    """대조군 — 원본 기대로는 합격한다(변조 민감도 단정이 상시 red를 감추지 않는다)."""
    case = _CASES[case_id]
    score = RULE_CHECKERS[case_id].check(case, case.input)
    assert score.passed, f"{case_id} 원본 불합격: {score.detail}"


@pytest.mark.parametrize(
    ("case_id", "key"), _TARGETS, ids=[f"{case_id}.{key}" for case_id, key in _TARGETS]
)
def test_bound_checker_fails_when_one_expected_value_is_mutated(case_id: str, key: str) -> None:
    """기대 키 1개를 변조하면 판정이 뒤집힌다 — 읽지 않는 기대 키·스위치형 검사 금지."""
    case = _CASES[case_id]
    expected = dict(case.expected)
    expected[key] = _mutate(expected[key])
    score = RULE_CHECKERS[case_id].check(replace(case, expected=expected), case.input)
    assert not score.passed, (
        f"{case_id}.{key} 변조에 둔감 — 케이스가 그 성질을 보증하지 않는다(장식 기대·스위치형 검사)"
    )
