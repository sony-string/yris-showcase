"""SPEC-FDH-356-chatbot §4 케이스 표의 번호에 시험이 달려 있는지(이 폴더 범위).

케이스 14 · 15(스키마 스냅샷)는 PR CI의 `schema-snapshot` 잡이 맡는다 — 시험 함수가 없다.
"""

from __future__ import annotations

from pathlib import Path

from tests.guide_chat.support import marked_cases

LAST_PYTEST_CASE = 13  # 이 폴더가 맡는 마지막 번호


def test_every_spec_case_has_a_test_and_no_marker_names_an_unknown_case() -> None:
    expected = {f"356-{n}" for n in range(1, LAST_PYTEST_CASE + 1)}
    assert marked_cases(Path(__file__).parent) == expected
