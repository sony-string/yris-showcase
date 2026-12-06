"""입력 가드의 판정 풀이(SPEC-FDH-12-chatbot-core §4.2 T-21) — 모르면 통과. 엔진 쪽은 `test_engine.py`."""

from __future__ import annotations

from typing import Any

import pytest
from app.guide_chat import guard

OK = {"verdict": "ok", "reason": None}


@pytest.mark.case(21)
@pytest.mark.parametrize(
    "out",
    [
        None,
        [],
        {},
        {"guard": "refuse"},
        {"guard": {"verdict": "refuse"}},
        {"guard": {"verdict": "refuse", "reason": "spoiler"}},
        {"guard": {"verdict": "ok", "reason": "dump"}},
        {"guard": {"verdict": "maybe", "reason": "abuse"}},
    ],
    ids=["none", "list", "empty", "text", "no-reason", "unknown-reason", "ok-with-reason", "unknown-verdict"],
)
def test_parse_anything_but_a_refusal_with_a_known_reason_passes(out: Any) -> None:
    assert guard.parse(out) == OK


@pytest.mark.case(22)
@pytest.mark.parametrize("reason", guard.REASONS, ids=guard.REASONS)
def test_parse_refusal_with_a_known_reason_refuses(reason: str) -> None:
    assert guard.parse({"guard": {"verdict": "refuse", "reason": reason}}) == {
        "verdict": "refuse",
        "reason": reason,
    }


def test_system_prompt_fills_the_title_and_the_boundary() -> None:
    assert guard.system_prompt("about {title} up to {n}", "Attack on Titan", 12) == (
        "about Attack on Titan up to 12"
    )
