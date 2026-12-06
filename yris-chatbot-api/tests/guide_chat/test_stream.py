"""이벤트 버퍼 · 생존 키 · 재연결(SPEC-FDH-12-chatbot-api §2 「스트림 전달과 재연결」 · §3.5).

케이스 44~46 · 59.
"""

from __future__ import annotations

import asyncio
import uuid
from typing import Any

import pytest
from app.guide_chat import stream as stream_module
from app.guide_chat.conversation import TurnRef
from app.guide_chat.stream import EventBuffer

from tests.guide_chat.support import SENTENCES, Harness, events, message

pytestmark = pytest.mark.redis

TURN = 7
KEY = f"chatbot:turn:{TURN}"
ALIVE = f"{KEY}:alive"
TEXTS = ("하나. ", "둘. ", "셋. ", "넷.")
TAIL = [
    {"event": "evidence", "seq": 5, "items": []},
    {"event": "usage", "seq": 6, "remainingRatio": 1.0, "resetAt": None, "answerBasis": None},
    {"event": "done", "seq": 7, "result": "answered"},
]


async def filled(redis: Any) -> EventBuffer:
    """`delta` seq 1~4 뒤 `evidence` · `usage` · `done`까지 쓴 버퍼."""
    buffer = EventBuffer(redis)
    await buffer.open(TURN, "running")
    for seq, text in enumerate(TEXTS, 1):
        await buffer.append(TURN, seq, "delta", {"text": text})
    for event in TAIL:
        payload = {k: v for k, v in event.items() if k not in ("event", "seq")}
        await buffer.append(TURN, event["seq"], event["event"], payload)
    return buffer


async def collect(buffer: EventBuffer, after: int = 0) -> list[dict[str, Any]]:
    return [event async for event in buffer.read(TURN, after, 60) if event is not None]


@pytest.mark.case(44)
async def test_read_after_cursor_merges_missed_deltas_into_one_event(redis) -> None:
    got = await collect(await filled(redis), after=2)
    assert got == [{"event": "delta", "seq": 4, "text": "셋. 넷."}, *TAIL]


@pytest.mark.case(44)
async def test_read_from_zero_skips_the_open_marker_and_merges_every_delta(redis) -> None:
    got = await collect(await filled(redis))
    assert got == [{"event": "delta", "seq": 4, "text": "".join(TEXTS)}, *TAIL]


async def test_read_single_missed_delta_is_passed_as_is(redis) -> None:
    got = await collect(await filled(redis), after=3)
    assert got == [{"event": "delta", "seq": 4, "text": "넷."}, *TAIL]


async def test_read_after_last_delta_returns_only_the_tail(redis) -> None:
    assert await collect(await filled(redis), after=4) == TAIL


async def test_read_live_events_arrive_one_by_one_in_order(redis) -> None:
    buffer = EventBuffer(redis)
    await buffer.open(TURN, "running")
    reader = asyncio.create_task(collect(buffer))
    await asyncio.sleep(0.05)  # 첫 읽기(밀린 것 없음)가 지나가게 — 이 뒤로는 병합하지 않는다
    await buffer.append(TURN, 1, "delta", {"text": "하나. "})
    await asyncio.sleep(0.05)
    await buffer.append(TURN, 2, "delta", {"text": "둘."})
    await buffer.append(TURN, 3, "error", {"type": "upstream-unavailable"})
    assert await reader == [
        {"event": "delta", "seq": 1, "text": "하나. "},
        {"event": "delta", "seq": 2, "text": "둘."},
        {"event": "error", "seq": 3, "type": "upstream-unavailable"},
    ]


@pytest.mark.case(45)
async def test_read_missing_buffer_ends_at_once(redis) -> None:
    assert await collect(EventBuffer(redis)) == []


async def test_read_yields_none_each_time_no_event_came_for_the_idle_period(redis, monkeypatch) -> None:
    monkeypatch.setattr(stream_module, "STREAM_BLOCK_MS", 20)
    buffer = EventBuffer(redis)
    await buffer.open(TURN, "running")
    await buffer.append(TURN, 1, "delta", {"text": "하나. "})
    got: list[dict[str, Any] | None] = []
    async for event in buffer.read(TURN, 0, 0.05):
        got.append(event)
        if event is None and got.count(None) == 2:  # 읽는 쪽이 진행 신호를 두 번 낼 동안 조용했다
            await buffer.append(TURN, 2, "done", {"result": "answered"})
    assert got == [
        {"event": "delta", "seq": 1, "text": "하나. "},
        None,
        None,
        {"event": "done", "seq": 2, "result": "answered"},
    ]


async def test_buffer_expiry_is_600s_while_live_and_60s_after_terminal_event(redis) -> None:
    buffer = EventBuffer(redis)
    await buffer.open(TURN, "running")
    opened = await redis.ttl(KEY)
    await buffer.append(TURN, 1, "delta", {"text": "하나."})
    live = await redis.ttl(KEY)
    await buffer.append(TURN, 2, "done", {"result": "answered"})
    closed = await redis.ttl(KEY)
    assert (590 < opened <= 600, 590 < live <= 600, 50 < closed <= 60) == (True, True, True)
    assert await redis.xrange(KEY, count=1) == [("0-1", {"event": "open"})]


@pytest.mark.case(59)
async def test_alive_key_is_set_on_open_and_each_beat_renews_it_and_pushes_the_buffer_expiry(redis) -> None:
    buffer = EventBuffer(redis)
    await buffer.open(TURN, "queued")
    opened = (await buffer.alive(TURN), await redis.ttl(ALIVE))
    await redis.expire(ALIVE, 5)
    await redis.expire(KEY, 100)
    await buffer.beat(TURN, "running", extend=True)
    beaten = (await buffer.alive(TURN), await redis.ttl(ALIVE), await redis.ttl(KEY))
    await redis.expire(KEY, 60)  # 종료 이벤트를 쓴 뒤의 수명
    await buffer.beat(TURN, "running", extend=False)
    closed = await redis.ttl(KEY)
    await buffer.drop_alive(TURN)
    assert (opened[0], 20 < opened[1] <= 30) == ("queued", True)
    assert (beaten[0], 20 < beaten[1] <= 30, 590 < beaten[2] <= 600) == ("running", True, True)
    assert 50 < closed <= 60  # 종료 뒤에는 밀지 않는다
    assert await buffer.alive(TURN) is None


async def test_events_tells_expired_buffer_from_open_but_empty(redis) -> None:
    buffer = EventBuffer(redis)
    missing = await buffer.events(TURN)
    await buffer.open(TURN, "running")
    assert (missing, await buffer.events(TURN)) == (None, [])


async def test_stream_closes_after_start_when_redis_is_unreachable(dead_redis) -> None:
    async with Harness(redis=dead_redis) as h:
        lines = [line async for line in h.intake.stream(TurnRef("c", TURN))]
    assert lines == [b'{"event": "start", "conversationId": "c", "turnId": 7}\n']


# ── 재연결 엔드포인트(실 PostgreSQL) ─────────────────────────────


@pytest.mark.pg
@pytest.mark.case(44)
async def test_reconnect_after_seq_returns_start_then_the_rest(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        start = events(await h.new_chat())[0]
        again = await h.reconnect(start["conversationId"], start["turnId"], after=2)
    assert again.headers["content-type"] == "application/x-ndjson; charset=utf-8"
    assert events(again)[:2] == [start, {"event": "delta", "seq": 3, "text": SENTENCES[2]}]
    assert [e["event"] for e in events(again)[2:]] == ["evidence", "usage", "done"]


@pytest.mark.pg
@pytest.mark.case(45)
async def test_reconnect_and_resend_with_expired_buffer_give_start_only(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        body = message()
        start = events(await h.new_chat(body))[0]
        await redis.flushdb()
        reconnected = await h.reconnect(start["conversationId"], start["turnId"])
        resent = await h.new_chat(body)
    assert events(reconnected) == events(resent) == [start]


@pytest.mark.pg
@pytest.mark.case(46)
async def test_reconnect_to_foreign_or_missing_turn_is_404(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        owner = str(uuid.uuid4())
        theirs = await h.seed_conversation(uid=owner)
        their_turn = await h.seed_turn(theirs, uid=owner)
        mine = await h.seed_conversation()
        elsewhere = await h.seed_turn(await h.seed_conversation())
        foreign = await h.reconnect(theirs, their_turn)
        missing = await h.reconnect(mine, 999_999)
        wrong_conversation = await h.reconnect(mine, elsewhere)
        owned = await h.reconnect(theirs, their_turn, uid=owner)
    assert (foreign.status_code, foreign.json()["type"]) == (404, "conversation-not-found")
    assert (missing.status_code, missing.json()["type"]) == (404, "turn-not-found")
    assert (wrong_conversation.status_code, wrong_conversation.json()["type"]) == (404, "turn-not-found")
    assert owned.status_code == 200
