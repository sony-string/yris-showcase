"""쿼터 포트의 실제 구현(SPEC-FDH-12-chatbot-quota §3.1 · §3.4, SPEC-FDH-12-chatbot-api §3.4).

쿼터 수명(`window`) · 한도 계량(`limit`) · 설정(`config`) · 단가(`pricing`)를 묶는다. 조립(`api/services.py`의
`mount`)이 「항상 통과」 구현 자리에 이것을 끼운다.

- `admit` · `snapshot`: Redis나 설정을 읽지 못하면 `QuotaUnavailable` — 한도 없이 통과시키지 않는다(LD-3).
- `charge`: 실패하면 예외를 그대로 올린다 — 부르는 쪽(턴 실행)이 차감 누락으로 로그에 남긴다.
- `record_price`: 방문자 턴 — 단가 행 FK만 적고 쿼터를 열거나 차감하지 않는다. 실패하면 예외를 올린다.
"""

from __future__ import annotations

import logging
from collections.abc import Callable
from datetime import datetime

import psycopg
import redis.asyncio as aioredis
from psycopg_pool import AsyncConnectionPool
from redis.exceptions import RedisError

from app.guide_chat.config import Config
from app.guide_chat.ports import Charged, QuotaExhausted, QuotaUnavailable, Usage
from app.guide_chat.pricing import Pricing
from app.guide_chat.quota.limit import Limit, LimitInvalid
from app.guide_chat.quota.window import QuotaWindow, Window, utcnow

logger = logging.getLogger(__name__)

NO_QUOTA = Usage(1.0, None)  # 쿼터가 없다 — 다음 질문이 새로 연다
_UNREADABLE = (RedisError, OSError, psycopg.Error, LimitInvalid)


def _usage(limit: Limit, window: Window) -> Usage:
    return Usage(limit.remaining_ratio(window.used), window.reset_at)


class QuotaService:
    def __init__(
        self, pool: AsyncConnectionPool, redis: aioredis.Redis, *, clock: Callable[[], datetime] = utcnow
    ) -> None:
        self._window = QuotaWindow(redis, clock)
        self._config = Config(pool, redis)
        self._pricing = Pricing(pool)

    async def _limit(self) -> Limit:
        return Limit.parse(await self._config.quota())

    async def snapshot(self, user_uid: str) -> Usage:
        """읽기 전용 — 쿼터를 열지 않는다. 쿼터가 없으면 `1` · `null`."""
        try:
            window = await self._window.peek(user_uid)
            return NO_QUOTA if window is None else _usage(await self._limit(), window)
        except _UNREADABLE as exc:
            raise _unavailable(exc) from None

    async def admit(self, user_uid: str) -> Usage:
        """쿼터가 없으면 열고 한도를 본다. `used ≥ limit`이면 `QuotaExhausted` — 미만이면 통과다."""
        try:
            limit = await self._limit()  # 설정을 먼저 — 한도를 못 읽는 질문이 24시간 쿼터를 열지 않게
            window = await self._window.open_or_get(user_uid)
        except _UNREADABLE as exc:
            raise _unavailable(exc) from None
        if limit.exhausted(window.used):
            raise QuotaExhausted(window.reset_at)
        return _usage(limit, window)

    async def charge(self, user_uid: str, turn_id: int, already_charged: int = 0) -> Charged:
        """턴 행의 토큰으로 차감한다 — ① 단가 FK · 비용 ② 턴의 양 ③ `used`에 더하기(SPEC §3.4).

        같은 턴을 다시 부르면(요약 토큰이 더해진 뒤) 「지금의 양 − `already_charged`」만 더한다.
        """
        cost = await self._pricing.price(turn_id)
        limit = await self._limit()
        amount = limit.amount(cost)
        window = await self._window.charge(user_uid, max(0, amount - already_charged))
        # 쿼터가 턴 도중 만료돼 못 더한 양도 총량에 넣는다 — 뒤의 요약 차감이 그 사이 새로 열린 쿼터에
        # 턴 전체를 다시 얹지 않게.
        total = max(amount, already_charged)
        return Charged(NO_QUOTA if window is None else _usage(limit, window), total)

    async def record_price(self, turn_id: int) -> None:
        """방문자 턴 — 단가 행 FK 둘만 적는다(비로그인 비용 집계 MON-3이 회원과 같은 비용 SQL을 쓴다)."""
        await self._pricing.price(turn_id)


def _unavailable(exc: Exception) -> QuotaUnavailable:
    logger.warning("쿼터 확인 불가", extra={"error_class": type(exc).__name__})
    return QuotaUnavailable()
