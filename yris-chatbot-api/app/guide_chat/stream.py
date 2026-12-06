"""이벤트 버퍼와 턴 생존 키(SPEC-FDH-12-chatbot-api §3.5, ARCH §4 Redis · LD-11 · LD-22 · LD-23).

턴의 스트림 이벤트(`start` 제외)를 `seq`와 함께 잠시 쌓는 Redis Stream이다. 턴 실행은 여기에만 쓰고
응답 · 재연결은 여기만 읽는다. 정본이 아니다 — 만료 뒤에는 대화 로딩으로 읽는다.

- 키 `chatbot:turn:{turnId}`, 항목 id = `{seq}-0`, 필드 = `event`(이름) · `data`(페이로드 JSON).
- 접수 때 내부 표지 항목(id `0-1`)으로 연다 — 그래서 「키 없음」은 항상 만료다.
- 쓸 때마다 `EXPIRE 600`, 종료 이벤트(`done` · `error`) 뒤 `EXPIRE 60`.
- 생존 키 `chatbot:turn:{turnId}:alive` = `queued` | `running`, 수명 30초. 버퍼를 열 때 함께 만들고 턴 실행
  태스크가 주기적으로 다시 쓴다 — 없으면 그 턴을 돌리던 서버가 죽은 것이다. 다시 쓸 때 버퍼 수명도 민다.
- 보내는 명령은 `XADD` · `XREAD` · `XRANGE` · `EXPIRE` · `EXISTS` · `SET` · `GET` · `DEL`뿐이다(ACL —
  SPEC §6). 파이프라인은 `transaction=False`(MULTI·EXEC 없음).
"""

from __future__ import annotations

import json
import time
from collections.abc import AsyncIterator
from itertools import takewhile
from typing import Any

import redis.asyncio as aioredis

from app.guide_chat.store import STREAM_BLOCK_MS

OPEN_ID = "0-1"
TTL_LIVE_S = 600
TTL_CLOSED_S = 60
ALIVE_TTL_S = 30
TERMINAL = ("done", "error")

Event = dict[str, Any]  # 와이어 모양 그대로 — {"event": 이름, "seq": n, …페이로드}


def _key(turn_id: int) -> str:
    return f"chatbot:turn:{turn_id}"


def _alive_key(turn_id: int) -> str:
    return f"chatbot:turn:{turn_id}:alive"


def _event(entry_id: str, fields: dict[str, str]) -> Event:
    return {"event": fields["event"], "seq": int(entry_id.partition("-")[0]), **json.loads(fields["data"])}


def _merge_leading_deltas(events: list[Event]) -> list[Event]:
    """밀린 `delta`가 연달아 있으면 `text`를 이어 붙인 한 이벤트(`seq` = 마지막 것)로."""
    run = list(takewhile(lambda e: e["event"] == "delta", events))
    if len(run) < 2:
        return events
    merged = {"event": "delta", "seq": run[-1]["seq"], "text": "".join(e["text"] for e in run)}
    return [merged, *events[len(run) :]]


class EventBuffer:
    def __init__(self, redis: aioredis.Redis) -> None:
        self._redis = redis

    async def open(self, turn_id: int, state: str) -> None:
        """버퍼를 열고 생존 키를 `state`로 만든다."""
        key = _key(turn_id)
        pipe = self._redis.pipeline(transaction=False)
        pipe.xadd(key, {"event": "open"}, id=OPEN_ID)
        pipe.expire(key, TTL_LIVE_S)
        pipe.set(_alive_key(turn_id), state, ex=ALIVE_TTL_S)
        await pipe.execute()

    async def beat(self, turn_id: int, state: str, *, extend: bool) -> None:
        """생존 키를 다시 쓴다. `extend`면 버퍼 수명도 민다 — 종료 이벤트를 쓴 뒤에는 밀지 않는다."""
        pipe = self._redis.pipeline(transaction=False)
        pipe.set(_alive_key(turn_id), state, ex=ALIVE_TTL_S)
        if extend:
            pipe.expire(_key(turn_id), TTL_LIVE_S)
        await pipe.execute()

    async def alive(self, turn_id: int) -> str | None:
        """생존 키의 값(`queued` | `running`). 없으면 None — 턴이 끝났거나 돌리던 서버가 죽었다."""
        return await self._redis.get(_alive_key(turn_id))

    async def drop_alive(self, turn_id: int) -> None:
        await self._redis.delete(_alive_key(turn_id))

    async def append(self, turn_id: int, seq: int, event: str, payload: dict[str, Any]) -> None:
        key = _key(turn_id)
        pipe = self._redis.pipeline(transaction=False)
        pipe.xadd(key, {"event": event, "data": json.dumps(payload, ensure_ascii=False)}, id=f"{seq}-0")
        pipe.expire(key, TTL_CLOSED_S if event in TERMINAL else TTL_LIVE_S)
        await pipe.execute()

    async def events(self, turn_id: int) -> list[Event] | None:
        """지금 버퍼에 있는 이벤트 전부(죽은 턴 정리용). 키가 없으면(만료) None."""
        entries = await self._redis.xrange(_key(turn_id))
        if not entries:
            return None
        return [_event(entry_id, fields) for entry_id, fields in entries if entry_id != OPEN_ID]

    async def read(self, turn_id: int, after: int, idle_s: float) -> AsyncIterator[Event | None]:
        """`after` 다음부터 종료 이벤트까지. 버퍼가 없으면 그냥 끝난다.

        `idle_s` 동안 새 이벤트가 없을 때마다 None을 한 번 낸다 — 읽는 쪽이 진행 신호를 낼 차례다.
        """
        key = _key(turn_id)
        cursor = f"{after}-1"  # `{after}-0`보다 크고 `{after + 1}-0`보다 작다 — after=0이면 표지 항목 자신
        quiet_since = time.monotonic()
        first = True
        while True:
            reply = await self._redis.xread({key: cursor}, block=None if first else STREAM_BLOCK_MS)
            entries = reply[0][1] if reply else []
            if not entries:
                if not await self._redis.exists(key):
                    return
                first = False
                if time.monotonic() - quiet_since >= idle_s:
                    quiet_since = time.monotonic()
                    yield None
                continue
            events = [_event(entry_id, fields) for entry_id, fields in entries]
            if first:
                events = _merge_leading_deltas(events)
                first = False
            for event in events:
                yield event
                if event["event"] in TERMINAL:
                    return
            cursor = entries[-1][0]
            quiet_since = time.monotonic()
