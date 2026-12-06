"""설정값 읽기(SPEC-FDH-12-chatbot-quota §2 「설정 읽기」 · §3.2, ARCH §4 · LD-5).

정본은 `setting`의 append-only 행(현재 값 = 키별 최신 행)이고 Redis `chatbot:config:quota`는 300초 사본이다.
어드민이 행을 더한 뒤 캐시를 지운다 — 지우지 못해도 만료가 따라잡는다(반영 지연 ≤ 5분). 여기서는 읽기만 한다.

값은 원문(문자열) 그대로 돌려준다 — 뜻을 푸는 것은 `quota.limit`이다.
보내는 Redis 명령은 `HGETALL` · `HSET` · `EXPIRE`뿐이다(ACL — SPEC §6). 파이프라인은 `transaction=False`.
"""

from __future__ import annotations

import redis.asyncio as aioredis
from psycopg_pool import AsyncConnectionPool

CACHE_KEY = "chatbot:config:quota"
CACHE_TTL_S = 300
_PREFIX = "quota."

_LATEST = """
    SELECT DISTINCT ON (key) key, value FROM setting
    WHERE starts_with(key, 'quota.')
    ORDER BY key, effective_from DESC, id DESC
"""


class Config:
    def __init__(self, pool: AsyncConnectionPool, redis: aioredis.Redis) -> None:
        self._pool = pool
        self._redis = redis

    async def quota(self) -> dict[str, str]:
        """`{limit, kind}` — 캐시에 있으면 그것, 없으면 `setting` 최신 행을 읽어 캐시에 300초로 쓴다."""
        cached = await self._redis.hgetall(CACHE_KEY)
        if cached:
            return cached
        async with self._pool.connection() as conn:
            rows = await (await conn.execute(_LATEST)).fetchall()
        values = {row["key"].removeprefix(_PREFIX): row["value"] for row in rows}
        if values:
            pipe = self._redis.pipeline(transaction=False)
            pipe.hset(CACHE_KEY, mapping=values)
            pipe.expire(CACHE_KEY, CACHE_TTL_S)
            await pipe.execute()
        return values
