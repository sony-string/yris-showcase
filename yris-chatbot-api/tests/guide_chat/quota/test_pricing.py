"""단가 행 선택과 비용 SQL(SPEC-FDH-12-chatbot-quota §2 「단가와 비용」 · §3.3) — 케이스 23~27 · 33."""

from __future__ import annotations

import uuid

import pytest
from app.guide_chat.ports import Tokens
from app.guide_chat.pricing import COST, PRICE_JOIN, Pricing

from tests.guide_chat.quota.support import EMBED_MODEL, LOOP_MODEL, add_price, priced_turn
from tests.guide_chat.support import Harness

pytestmark = pytest.mark.pg

TOKENS = Tokens(prompt=10000, cached=4000, completion=500, reasoning=300, embedding=2000)
DAY = 86400


async def price_ids(h: Harness, turn_id: int) -> tuple[int | None, int | None]:
    turn = await h.turn(turn_id)
    return turn["model_price_id"], turn["embedding_model_price_id"]


@pytest.mark.case(23)
async def test_price_picks_the_latest_row_effective_at_the_turns_created_at(pool) -> None:
    h = Harness(pool)
    await add_price(h, LOOP_MODEL, age_s=2 * DAY, input=100000, output=100000)
    current = await add_price(h, LOOP_MODEL, age_s=DAY, input=250000, output=2000000)
    await add_price(h, LOOP_MODEL, age_s=-DAY, input=900000, output=9000000)  # 턴보다 뒤에 유효해진다
    turn_id = await priced_turn(h, Tokens(prompt=1000, completion=1000), embedding_model=None)
    cost = await Pricing(pool).price(turn_id)
    assert await price_ids(h, turn_id) == (current, None)
    assert cost == (1000 * 250000 + 1000 * 2000000) // 1_000_000


@pytest.mark.case(24)
async def test_price_without_a_matching_row_leaves_the_fks_null_and_costs_zero(pool) -> None:
    h = Harness(pool)
    await add_price(h, "another-model", input=250000, output=2000000)
    await add_price(h, LOOP_MODEL, age_s=-DAY, input=250000, output=2000000)  # 아직 유효하지 않다
    turn_id = await priced_turn(h, TOKENS)
    cost = await Pricing(pool).price(turn_id)
    assert await price_ids(h, turn_id) == (None, None)
    assert cost == 0


@pytest.mark.case(24)
async def test_price_with_only_the_embedding_row_counts_only_the_embedding_share(pool) -> None:
    h = Harness(pool)
    embedding = await add_price(h, EMBED_MODEL, embedding=130000)
    turn_id = await priced_turn(h, TOKENS)
    cost = await Pricing(pool).price(turn_id)
    assert await price_ids(h, turn_id) == (None, embedding)
    assert cost == 260


async def test_price_of_a_turn_without_model_names_costs_zero(pool) -> None:
    h = Harness(pool)
    await add_price(h, LOOP_MODEL, input=250000, output=2000000)
    turn_id = await priced_turn(h, TOKENS, model=None, embedding_model=None, status="aborted")
    assert await Pricing(pool).price(turn_id) == 0
    assert await price_ids(h, turn_id) == (None, None)


@pytest.mark.case(25)
async def test_cost_is_answer_share_plus_embedding_share_over_one_million(pool) -> None:
    h = Harness(pool)
    answer = await add_price(h, LOOP_MODEL, input=250000, cached_input=25000, output=2000000)
    embedding = await add_price(h, EMBED_MODEL, embedding=130000)
    turn_id = await priced_turn(h, TOKENS)
    cost = await Pricing(pool).price(turn_id)
    assert await price_ids(h, turn_id) == (answer, embedding)
    assert cost == (3_200_000_000 + 260_000_000) // 1_000_000 == 3460


@pytest.mark.case(26)
async def test_cost_without_cached_input_price_charges_cached_tokens_at_input_price(pool) -> None:
    h = Harness(pool)
    await add_price(h, LOOP_MODEL, input=250000, output=2000000)
    turn_id = await priced_turn(h, TOKENS, embedding_model=None)
    cost = await Pricing(pool).price(turn_id)
    assert cost == (10000 * 250000 + 800 * 2000000) // 1_000_000 == 4100


@pytest.mark.case(27)
@pytest.mark.parametrize(
    ("embedding_tokens", "expected"),
    [(1_999_999, 1), (999_999, 0), (2_000_000, 2)],
    ids=["1999999-is-1", "999999-is-0", "2000000-is-2"],
)
async def test_cost_is_rounded_down(pool, embedding_tokens: int, expected: int) -> None:
    h = Harness(pool)
    await add_price(h, EMBED_MODEL, embedding=1)
    turn_id = await priced_turn(h, Tokens(embedding=embedding_tokens))
    assert await Pricing(pool).price(turn_id) == expected


async def test_cost_of_token_counts_and_prices_near_the_column_limits_does_not_overflow(pool) -> None:
    h = Harness(pool)
    await add_price(h, LOOP_MODEL, input=10**12, output=10**12)
    big = 2**31 - 1
    turn_id = await priced_turn(h, Tokens(prompt=big, completion=big, reasoning=big), embedding_model=None)
    assert await Pricing(pool).price(turn_id) == 3 * big * 10**12 // 1_000_000


async def test_cost_expression_gives_the_same_number_when_aggregated_afterwards(pool) -> None:
    """사후 집계(MON-3)는 `COST` · `PRICE_JOIN`을 그대로 쓴다 — 차감이 센 값과 같아야 한다."""
    h = Harness(pool)
    await add_price(h, LOOP_MODEL, input=250000, cached_input=25000, output=2000000)
    await add_price(h, EMBED_MODEL, embedding=130000)
    pricing = Pricing(pool)
    charged = [await pricing.price(await priced_turn(h, TOKENS)) for _ in range(2)]
    unpriced = await priced_turn(h, TOKENS)  # 차감 전 — FK가 NULL이라 0으로 센다
    rows = await h.rows(f"SELECT t.id, {COST} AS cost FROM turn t {PRICE_JOIN} ORDER BY t.id")
    assert [row["cost"] for row in rows] == [*charged, 0] == [3460, 3460, 0]
    assert rows[-1]["id"] == unpriced


@pytest.mark.case(33)
async def test_visitor_cost_is_the_cost_expression_summed_over_visitor_turns_only(pool) -> None:
    """비로그인 질문의 하루 비용(MON-3)은 회원과 같은 비용 SQL에 `visitor_id IS NOT NULL`만 더한다."""
    h = Harness(pool)
    await add_price(h, LOOP_MODEL, input=250000, cached_input=25000, output=2000000)
    await add_price(h, EMBED_MODEL, embedding=130000)
    pricing = Pricing(pool)
    visitors = [await priced_turn(h, TOKENS, visitor=str(uuid.uuid4())) for _ in range(2)]
    await pricing.price(await priced_turn(h, Tokens(prompt=1000)))  # 회원 턴 — 집계에 들지 않는다
    for turn_id in visitors:
        await pricing.price(turn_id)
    rows = await h.rows(f"SELECT sum({COST}) AS cost FROM turn t {PRICE_JOIN} WHERE t.visitor_id IS NOT NULL")
    assert rows[0]["cost"] == 2 * 3460
