"""SPEC-FDH-371-chatbot §4 케이스 표의 서버 번호(1~10)에 시험이 달려 있는지(이 폴더 범위).

케이스 11~14는 확장(`yris-cowatch-extension`)의 시험이다.
"""

from __future__ import annotations

from pathlib import Path

from tests.guide_chat.support import marked_cases

LAST_PYTEST_CASE = 10  # 이 폴더가 맡는 마지막 번호


def test_every_spec_case_has_a_test_and_no_marker_names_an_unknown_case() -> None:
    expected = {f"371-{n}" for n in range(1, LAST_PYTEST_CASE + 1)}
    assert marked_cases(Path(__file__).parent) == expected
