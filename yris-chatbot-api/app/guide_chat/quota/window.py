"""usage 쿼터 수명(SPEC-FDH-12-chatbot-quota §2 「쿼터 수명」 · §3.2, ARCH §4 Redis · LD-3 · LD-4).

키 `chatbot:quota:{user_uid}`(HASH `{opened_at, used}`)의 존재가 곧 쿼터다 — 첫 질문이 열고 86400초 뒤
Redis가 지운다. 만료 뒤 다음 질문 때 새로 열리고 질문마다 연장되지 않는다(텀블링).

한도 단위 · `limit` · 단가 · 턴을 모른다 — 한도 쪽(`quota.limit`)과의 접점은 `used`에 더할 정수 하나다.

- 여는 것과 더하는 것은 Lua 한 번씩이다(`lua/open_or_get.lua` · `lua/charge.lua`). `EVALSHA`로 부르고
  스크립트 캐시가 비었으면(`NOSCRIPT`) `EVAL`로 한 번 더 부른다.
- 읽기 전용 조회는 `HGET used` + `PTTL` — 쿼터를 열지 않는다.
- 보내는 명령은 `EVALSHA` · `EVAL` · `HGET` · `PTTL`, 스크립트 안에서 `HGET` · `HSET` · `EXPIRE` · `HINCRBY` ·
  `PTTL`뿐이다(ACL — SPEC §6). 파이프라인은 `transaction=False`.
"""

from __future__ import annotations

import hashlib
from collections.abc import Callable
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from importlib import resources
from typing import Any

import redis.asyncio as aioredis
from redis.exceptions import NoScriptError

WINDOW_S = 86400


def _key(user_uid: str) -> str:
    return f"chatbot:quota:{user_uid}"


def utcnow() -> datetime:
    return datetime.now(UTC)


@dataclass(frozen=True)
class Window:
    used: int
    reset_at: datetime  # 지금 + 남은 만료 시간


class _Script:
    def __init__(self, name: str) -> None:
        self._source = (resources.files("app.guide_chat") / "lua" / f"{name}.lua").read_text(encoding="utf-8")
        self._sha = hashlib.sha1(self._source.encode("utf-8")).hexdigest()

    async def run(self, redis: aioredis.Redis, key: str, *args: Any) -> Any:
        try:
            return await redis.evalsha(self._sha, 1, key, *args)
        except NoScriptError:  # 스크립트 캐시가 비었다(재시작 · SCRIPT FLUSH) — `EVAL`이 다시 올린다
            return await redis.eval(self._source, 1, key, *args)


_OPEN_OR_GET = _Script("open_or_get")
_CHARGE = _Script("charge")


class QuotaWindow:
    def __init__(self, redis: aioredis.Redis, clock: Callable[[], datetime] = utcnow) -> None:
        self._redis = redis
        self._clock = clock

    def _window(self, used: Any, ttl_ms: int) -> Window:
        return Window(int(used), self._clock() + timedelta(milliseconds=ttl_ms))

    async def open_or_get(self, user_uid: str) -> Window:
        """쿼터가 없으면 연다(만료는 이때만 건다). 있으면 만료를 건드리지 않고 읽는다."""
        opened_at = self._clock().isoformat(timespec="seconds")
        return self._window(*await _OPEN_OR_GET.run(self._redis, _key(user_uid), opened_at, WINDOW_S))

    async def peek(self, user_uid: str) -> Window | None:
        """읽기 전용 — 쿼터를 열지 않는다. 없으면 None."""
        key = _key(user_uid)
        pipe = self._redis.pipeline(transaction=False)
        pipe.hget(key, "used")
        pipe.pttl(key)
        used, ttl_ms = await pipe.execute()
        if used is None or ttl_ms < 0:  # 두 명령 사이에 만료됐어도 없는 것이다
            return None
        return self._window(used, ttl_ms)

    async def charge(self, user_uid: str, amount: int) -> Window | None:
        """`used`에 `amount`를 더한다. 쿼터가 만료돼 없으면 더하지 않고 None — 키를 새로 만들지 않는다."""
        reply = await _CHARGE.run(self._redis, _key(user_uid), amount)
        return None if reply is None else self._window(*reply)
