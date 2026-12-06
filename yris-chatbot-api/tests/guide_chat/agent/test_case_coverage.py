"""SPEC-FDH-12-chatbot-core §4.2 결정론 케이스 표(T-1~T-36)의 모든 번호에 시험이 달려 있는지.

이 폴더의 `test_*.py`만 훑는다. Eval 케이스(§4.1 EV-n)는 `evalset/guide_chat/`의
파일이고 `tests/guide_chat/eval/test_evalset.py`가 대조한다.
"""

from __future__ import annotations

from pathlib import Path

from tests.guide_chat.support import marked_cases

LAST_CASE = 36  # SPEC §4.2 표의 마지막 번호


def test_every_spec_case_has_a_test_and_no_marker_names_an_unknown_case() -> None:
    assert marked_cases(Path(__file__).parent) == set(range(1, LAST_CASE + 1))
