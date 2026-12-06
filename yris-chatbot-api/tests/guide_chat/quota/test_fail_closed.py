"""확인할 수 없으면 답하지 않는다(SPEC-FDH-12-chatbot-quota §2 · §8, ARCH LD-3) — 케이스 21."""

from __future__ import annotations

import uuid

import pytest
from app.guide_chat.ports import QuotaUnavailable, Tokens
from app.guide_chat.quota.service import QuotaService
from psycopg.rows import dict_row
from psycopg_pool import AsyncConnectionPool
from redis.exceptions import RedisError

from tests.guide_chat.quota.support import EMBED_MODEL, add_price, priced_turn, quota_key
from tests.guide_chat.support import Harness

UID = str(uuid.uuid4())


@pytest.mark.case(21)
async def test_admit_when_redis_is_unreachable_is_unavailable_not_admitted(dead_redis) -> None:
    quota = QuotaService(None, dead_redis)  # type: ignore[arg-type]
    with pytest.raises(QuotaUnavailable):
        await quota.admit(UID)


@pytest.mark.case(21)
async def test_snapshot_when_redis_is_unreachable_is_unavailable(dead_redis) -> None:
    quota = QuotaService(None, dead_redis)  # type: ignore[arg-type]
    with pytest.raises(QuotaUnavailable):
        await quota.snapshot(UID)


@pytest.mark.redis
async def test_admit_when_the_setting_table_is_unreachable_is_unavailable_and_opens_no_quota(redis) -> None:
    pool = AsyncConnectionPool(
        "postgresql://nobody@127.0.0.1:1/none", open=False, timeout=0.3, kwargs={"row_factory": dict_row}
    )
    await pool.open(wait=False)
    try:
        with pytest.raises(QuotaUnavailable):
            await QuotaService(pool, redis).admit(UID)
    finally:
        await pool.close()
    assert await redis.exists(quota_key(UID)) == 0


@pytest.mark.pg
async def test_charge_when_redis_is_unreachable_raises_and_keeps_the_price_fk(pool, dead_redis) -> None:
    """차감 누락은 부르는 쪽(턴 실행)이 로그로 남긴다 — FK는 적혀 있어 MON-3 대조가 잡는다(SPEC §8)."""
    h = Harness(pool)
    price_id = await add_price(h, EMBED_MODEL, embedding=130000)
    turn_id = await priced_turn(h, Tokens(embedding=2000))
    with pytest.raises(RedisError):
        await QuotaService(pool, dead_redis).charge(h.uid, turn_id)
    assert (await h.turn(turn_id))["embedding_model_price_id"] == price_id
