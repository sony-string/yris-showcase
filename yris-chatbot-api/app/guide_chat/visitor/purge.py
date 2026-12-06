"""만료 행 주기 삭제(SPEC-FDH-12-visitor §2 「만료 행 삭제」, SD-21 · LD-28).

창이 끝난 IP 해시를 남기지 않는다(SD-21) — 만난 행만 지우는 지연 삭제로는 접근이 없는 행이 남는다.
판정은 만료 행을 없는 것으로 보므로 삭제가 늦어도 한도는 틀리지 않는다. 기동 직후 한 번, 그 뒤 주기마다.
실패하면 로그만 — 다음 주기가 다시 지운다. 종료 때는 진행 중인 DELETE를 기다리지 않고 멈춘다.
"""

from __future__ import annotations

import asyncio
import logging
from contextlib import suppress

import psycopg
from psycopg_pool import AsyncConnectionPool

logger = logging.getLogger(__name__)


async def purge_once(pool: AsyncConnectionPool) -> int:
    async with pool.connection() as conn:
        return (await conn.execute("DELETE FROM visitor_limit_window WHERE expires_at < now()")).rowcount


class Purger:
    def __init__(self, pool: AsyncConnectionPool, interval_s: float) -> None:
        self._pool = pool
        self._interval_s = interval_s
        self._task: asyncio.Task[None] | None = None

    def start(self) -> None:
        self._task = asyncio.create_task(self._loop())

    async def stop(self) -> None:
        if self._task is not None:
            self._task.cancel()
            with suppress(asyncio.CancelledError):
                await self._task

    async def _loop(self) -> None:
        while True:
            try:
                deleted = await purge_once(self._pool)
                logger.info("만료 한도 창 삭제", extra={"deleted": deleted})
            except (psycopg.Error, OSError) as exc:
                logger.warning("만료 한도 창 삭제 실패", extra={"error_class": type(exc).__name__})
            await asyncio.sleep(self._interval_s)
