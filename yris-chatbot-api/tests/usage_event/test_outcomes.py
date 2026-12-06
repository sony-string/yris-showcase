"""턴 종료 · 답 확정 사건의 결과 매핑 — 케이스 20 · 21."""

from __future__ import annotations

import pytest
from app.episode_recall.recall import ERR_UNSUPPORTED, ERR_UPSTREAM, finder_outcome
from app.guide_chat.turn_runner import answer_outcome

from tests.guide_chat.support import FINAL


@pytest.mark.case(20)
@pytest.mark.parametrize(
    ("kwargs", "expected"),
    [
        ({"final": FINAL, "timed_out": False, "gave_up": False, "save_failed": False}, "done"),
        ({"final": None, "timed_out": True, "gave_up": False, "save_failed": False}, "aborted"),
        ({"final": None, "timed_out": False, "gave_up": False, "save_failed": False}, "error"),
        ({"final": FINAL, "timed_out": False, "gave_up": False, "save_failed": True}, "error"),
        ({"final": None, "timed_out": True, "gave_up": False, "save_failed": True}, "error"),
        ({"final": None, "timed_out": False, "gave_up": True, "save_failed": False}, "aborted"),
        ({"final": None, "timed_out": False, "gave_up": True, "save_failed": True}, "aborted"),
    ],
    ids=[
        "saved-final",
        "saved-timeout",
        "saved-other-failure",
        "save-failed-final",
        "save-failed-timeout",
        "gave-up-saved",
        "gave-up-save-failed",
    ],
)
def test_answer_outcome_follows_the_finish_table(kwargs: dict, expected: str) -> None:
    assert answer_outcome(**kwargs) == expected


@pytest.mark.case(21)
@pytest.mark.parametrize(
    ("trace_status", "result_status", "fail_code", "expected"),
    [
        ("succeeded", "candidates", None, "candidates"),
        ("succeeded", "need_more", None, "need_more"),
        ("succeeded", "exhausted", None, "exhausted"),
        ("succeeded", "off_topic", None, "off_topic"),
        ("succeeded", None, ERR_UPSTREAM, "error"),
        ("failed", None, ERR_UNSUPPORTED, "unsupported"),
        ("failed", None, ERR_UPSTREAM, "error"),
        ("failed", "candidates", ERR_UPSTREAM, "error"),
        ("timed_out", None, None, "timed_out"),
        ("timed_out", "candidates", ERR_UPSTREAM, "timed_out"),
    ],
    ids=[
        "candidates",
        "need-more",
        "exhausted",
        "off-topic",
        "succeeded-without-result",
        "unsupported",
        "upstream",
        "settle-failed",
        "timed-out",
        "settle-rejected",
    ],
)
def test_finder_outcome_follows_the_final_status_table(
    trace_status: str, result_status: str | None, fail_code: str | None, expected: str
) -> None:
    assert finder_outcome(trace_status, result_status, fail_code) == expected
