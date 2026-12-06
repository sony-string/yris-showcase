"""한도 계량(SPEC-FDH-12-chatbot-quota §2 「한도 확인과 차감」 · 「한도 단위」) — 케이스 6~10 · 14 · 20."""

from __future__ import annotations

import pytest
from app.guide_chat.quota.limit import Limit, LimitInvalid

TURNS = Limit(20, "turns")


@pytest.mark.case(14)
def test_amount_of_turns_kind_is_one_whatever_the_cost() -> None:
    used = 0
    for cost in (0, 3460, 10**9):
        used += TURNS.amount(cost)
    assert used == 3
    assert (TURNS.exhausted(19), TURNS.exhausted(20)) == (False, True)
    assert TURNS.remaining_ratio(5) == 0.75


@pytest.mark.case(20)
@pytest.mark.parametrize(
    "raw",
    [
        {"limit": "abc", "kind": "cost"},
        {"limit": "100", "kind": "tokens"},
        {"limit": "0", "kind": "cost"},
        {"limit": "-5", "kind": "cost"},
        {"limit": "1.5", "kind": "cost"},
        {"limit": "1_000", "kind": "cost"},
        {"limit": " 100", "kind": "cost"},
        {"limit": "", "kind": "cost"},
        {"kind": "cost"},
        {"limit": "100"},
        {},
    ],
    ids=[
        "limit-word",
        "kind-unknown",
        "limit-zero",
        "limit-negative",
        "limit-float",
        "limit-underscore",
        "limit-space",
        "limit-empty",
        "limit-missing",
        "kind-missing",
        "empty",
    ],
)
def test_parse_malformed_setting_raises_limit_invalid(raw: dict[str, str]) -> None:
    with pytest.raises(LimitInvalid):
        Limit.parse(raw)
