"""SPEC-FDH-12-chatbot-quota §4 케이스 표의 모든 번호에 시험이 달려 있는지(이 폴더 범위)."""

from __future__ import annotations

from pathlib import Path

from tests.guide_chat.support import marked_cases

LAST_CASE = 33  # SPEC §4 표의 마지막 번호


def test_every_spec_case_has_a_test_and_no_marker_names_an_unknown_case() -> None:
    assert marked_cases(Path(__file__).parent) == set(range(1, LAST_CASE + 1))
