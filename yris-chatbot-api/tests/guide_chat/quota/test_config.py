"""설정 읽기(SPEC-FDH-12-chatbot-quota §2 「설정 읽기」) — 케이스 16~19."""

from __future__ import annotations

import pytest
from app.guide_chat.config import CACHE_KEY, Config

from tests.guide_chat.quota.support import set_setting
from tests.guide_chat.support import Harness

pytestmark = pytest.mark.redis

@pytest.mark.case(17)
async def test_quota_on_cache_hit_does_not_touch_the_database_or_the_cache_expiry(redis) -> None:
    cached = {"limit": "777", "kind": "turns"}
    await redis.hset(CACHE_KEY, mapping=cached)
    await redis.expire(CACHE_KEY, 120)
    values = await Config(None, redis).quota()  # 풀이 없다 — DB를 읽으면 터진다
    assert values == cached
    assert 118 <= await redis.ttl(CACHE_KEY) <= 120


@pytest.mark.pg
@pytest.mark.case(18)
async def test_quota_reads_the_row_with_the_latest_effective_from_per_key(pool, redis) -> None:
    h = Harness(pool)
    await set_setting(h, "quota.limit", "70000")
    await set_setting(h, "quota.limit", "50000", age_s=3600)  # 나중에 넣었지만 더 옛 행이다
    await set_setting(h, "quota.kind", "turns")
    assert await Config(pool, redis).quota() == {"limit": "70000", "kind": "turns"}
