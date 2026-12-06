"""방문자 요청자(SPEC-FDH-12-chatbot-api §2 · 작업 11~13) — 케이스 5~7 · 19 · 46의 방문자 쪽과 63~70.

비로그인 한도 포트는 대역(`FakeVisitorLimit`)이다 — 실제 구현을 끼운 경로는 `visitor/test_turn_count.py`.
"""

from __future__ import annotations

import asyncio
import dataclasses
import uuid
from typing import Any

import httpx
import pytest
from app.guide_chat.api.problems import ApiProblem
from app.guide_chat.ports import EngineError, HistoryTurn, QuotaUnavailable
from app.guide_chat.visitor.merge import Merge

from tests.guide_chat.support import (
    ANIME,
    CHAT_ENV,
    FINAL,
    SENTENCES,
    FakeEngine,
    Harness,
    _message,
    events,
    message,
    production_app,
    visitor,
)
from tests.test_settings import VALID

pytestmark = [pytest.mark.pg, pytest.mark.redis]

V1, V2 = str(uuid.uuid4()), str(uuid.uuid4())


def problem(response: httpx.Response) -> tuple[int, str]:
    return response.status_code, response.json()["type"]


def usage(lines: list[dict[str, Any]]) -> dict[str, Any] | None:
    return next((line for line in lines if line["event"] == "usage"), None)


# ── 인가 · 격리 ──────────────────────────────────────────────────


@pytest.mark.case(5)
async def test_load_across_visitors_and_between_member_and_visitor_is_the_same_404(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        v1 = await h.seed_conversation(visitor=V1)
        member = await h.seed_conversation()
        missing = await h.load(str(uuid.uuid4()), visitor=V2)
        responses = [
            await h.load(v1, visitor=V2),  # 방문자 V2 → V1의 것
            await h.load(v1),  # 회원 → 방문자의 것(번호를 싣지 않아 옮기기 없음)
            await h.load(member, visitor=V1),  # 방문자 → 회원의 것
        ]
        own = await h.load(v1, visitor=V1)
    bodies = {str(r.json() | {"instance": ""}) for r in [*responses, missing]}
    assert [problem(r) for r in responses] == [(404, "conversation-not-found")] * 3
    assert len(bodies) == 1  # 없는 id와 상태 · 본문이 같다
    assert own.status_code == 200


@pytest.mark.case(6)
async def test_send_and_reconnect_across_owners_is_404_without_turns_or_engine_calls(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        v1 = await h.seed_conversation(visitor=V1)
        v1_turn = await h.seed_turn(v1, visitor=V1)
        member = await h.seed_conversation()
        member_turn = await h.seed_turn(member)
        responses = [
            await h.send(v1, visitor=V2),
            await h.reconnect(v1, v1_turn, visitor=V2),
            await h.send(v1),
            await h.reconnect(v1, v1_turn),
            await h.send(member, visitor=V1),
            await h.reconnect(member, member_turn, visitor=V1),
        ]
        turns = await h.count("turn")
    assert [problem(r) for r in responses] == [(404, "conversation-not-found")] * 6
    assert (turns, h.engine.calls, h.visitor_limit.admits, h.quota.admits) == (2, [], [], [])


@pytest.mark.case(7)
async def test_visitor_history_holds_only_that_conversations_turns(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        mine = events(await h.new_chat(message("방문자 첫 질문"), visitor=V1))[0]["conversationId"]
        await h.new_chat(message("다른 방문자의 질문"), visitor=V2)
        await h.new_chat(message("회원의 질문"))
        await h.drain()
        await h.send(mine, message("방문자 둘째 질문"), visitor=V1)
    assert h.engine.calls[-1].history.turns == (HistoryTurn("방문자 첫 질문", "".join(SENTENCES)),)


@pytest.mark.case(19)
async def test_visitor_list_shows_only_that_visitors_conversations(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        mine = await h.seed_conversation(visitor=V1)
        await h.seed_conversation(visitor=V2)
        await h.seed_conversation()
        listed = (await h.list(visitor=V1)).json()
    assert [c["conversationId"] for c in listed["conversations"]] == [mine]


@pytest.mark.case(46)
async def test_visitor_reconnect_to_foreign_or_missing_turn_is_404(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        mine = await h.seed_conversation(visitor=V1)
        theirs = await h.seed_conversation(visitor=V2)
        their_turn = await h.seed_turn(theirs, visitor=V2)
        foreign = await h.reconnect(theirs, their_turn, visitor=V1)
        missing = await h.reconnect(mine, 999_999, visitor=V1)
    assert (problem(foreign), problem(missing)) == ((404, "conversation-not-found"), (404, "turn-not-found"))


# ── 방문자 접수 · 셈 ─────────────────────────────────────────────


@pytest.mark.case(63)
async def test_visitor_new_chat_owns_rows_by_visitor_id_and_uses_the_visitor_limit(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        lines = events(await h.new_chat(visitor=V1))
        conversation = (await h.rows("SELECT user_uid, visitor_id::text FROM conversation"))[0]
        turn = (await h.rows("SELECT user_uid, visitor_id::text FROM turn"))[0]
    assert lines[-1]["event"] == "done"
    assert conversation == turn == {"user_uid": None, "visitor_id": V1}
    assert (h.quota.admits, h.quota.charges, [v for v, _ in h.visitor_limit.admits]) == ([], [], [V1])


@pytest.mark.case(64)
async def test_visitor_over_the_limit_gets_429_without_reset_at_or_rows(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        h.visitor_limit.reached = True
        response = await h.new_chat(visitor=V1)
        rows = (await h.count("conversation"), await h.count("turn"))
    assert problem(response) == (429, "visitor-limit-reached")
    assert set(response.json()) == {"type", "title", "status", "detail", "instance"}
    assert rows == (0, 0)


@pytest.mark.case(65)
async def test_visitor_limit_unavailable_is_503_without_rows(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        h.visitor_limit.unavailable = True
        response = await h.new_chat(visitor=V1)
        rows = (await h.count("conversation"), await h.count("turn"))
    assert (problem(response), rows) == ((503, "quota-unavailable"), (0, 0))


@pytest.mark.case(65)
async def test_visitor_without_a_client_address_is_503(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        with pytest.raises(ApiProblem) as info:  # 라우터가 접속 IP를 정하지 못했다
            await h.intake.new_chat(visitor(V1), None, ANIME, _message(message()))
        rows = await h.count("turn")
    assert (info.value.code, rows) == ("quota-unavailable", 0)


@pytest.mark.case(66)
@pytest.mark.parametrize(
    ("script", "settled"),
    [
        ([*SENTENCES, FINAL], [(V1, "answered")]),
        (
            ["거절문.", dataclasses.replace(FINAL, result="refused_scope", guard_refused=True)],
            [(V1, "guard_refused")],
        ),
        ([EngineError(transient=False)], []),
    ],
    ids=["answered", "guard-refused", "aborted"],
)
async def test_visitor_turn_end_settles_by_outcome_and_records_price_without_charging(
    pool, redis, script: list[Any], settled: list[tuple[str, str]]
) -> None:
    async with Harness(pool, redis, engine=FakeEngine(script)) as h:
        lines = events(await h.new_chat(visitor=V1))
        await h.drain()
    assert h.visitor_limit.settles == settled
    assert (len(h.quota.priced), h.quota.charges) == (1, [])
    assert lines[-1]["event"] == ("error" if not settled else "done")


@pytest.mark.case(66)
async def test_price_and_count_are_tried_separately(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        h.quota.price_error = RuntimeError("price")
        priced_failed = events(await h.new_chat(visitor=V1))
        await h.drain()
        h.quota.price_error = None
        h.visitor_limit.settle_error = QuotaUnavailable()
        count_failed = events(await h.new_chat(visitor=V2))
        await h.drain()
    assert h.visitor_limit.settles == [(V1, "answered"), (V2, "answered")]
    assert len(h.quota.priced) == 2
    assert usage(priced_failed) == {"event": "usage", "seq": 5, "canAsk": True}
    assert (usage(count_failed), count_failed[-1]["event"]) == (None, "done")  # 셈을 못 했으면 usage 없이


@pytest.mark.case(67)
async def test_visitor_usage_is_can_ask_alone_in_event_load_and_empty_list(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        h.visitor_limit.can_ask = False
        empty = (await h.list(visitor=V2)).json()
        lines = events(await h.new_chat(visitor=V1))
        await h.drain()
        loaded = (await h.load(lines[0]["conversationId"], visitor=V1)).json()
        member_list = (await h.list()).json()
    assert usage(lines) == {"event": "usage", "seq": 5, "canAsk": False}
    assert loaded["usage"] == empty["usage"] == {"canAsk": False}
    assert empty["conversations"] == []
    assert "usage" not in member_list  # 목록의 usage는 방문자에게만
    assert h.quota.snapshots == []


@pytest.mark.case(68)
async def test_visitor_has_one_streaming_turn_and_resend_returns_the_same_turn(pool, redis) -> None:
    gate = asyncio.Event()
    async with Harness(pool, redis, engine=FakeEngine([gate, *SENTENCES, FINAL])) as h:
        body = message()
        first = await h.accept_new_chat(body, visitor_id=V1)
        busy = await h.new_chat(visitor=V1)
        again = events(await asyncio.wait_for(_resend(h, body, gate), 5))
    assert problem(busy) == (409, "conversation-busy")
    assert again[0] == {"event": "start", "conversationId": first.conversation_id, "turnId": first.turn_id}


@pytest.mark.case(69)
async def test_merge_waits_for_a_visitor_send_holding_for_share_then_skips_that_conversation(
    pool, redis
) -> None:
    async with Harness(pool, redis) as h:
        conversation = await h.seed_conversation(visitor=V1)
        await h.seed_turn(conversation, visitor=V1)
        holding, release = asyncio.Event(), asyncio.Event()
        buffer = h.intake._buffer
        open_buffer = buffer.open

        async def slow_open(turn_id: int, state: str) -> None:  # 접수 트랜잭션이 FOR SHARE를 쥔 채 멈춘다
            await open_buffer(turn_id, state)
            holding.set()
            await release.wait()

        buffer.open = slow_open  # type: ignore[method-assign]
        send = asyncio.create_task(h.send(conversation, visitor=V1))
        await asyncio.wait_for(holding.wait(), 5)
        merge = asyncio.create_task(Merge(pool).run(h.uid, V1))
        await asyncio.sleep(0.3)
        waited = not merge.done()
        release.set()
        sent, moved = await send, await merge
        await h.drain()
        owners = await h.rows(
            "SELECT DISTINCT user_uid, visitor_id::text FROM (SELECT user_uid, visitor_id FROM conversation"
            " UNION ALL SELECT user_uid, visitor_id FROM turn) o"
        )
    assert (sent.status_code, waited, moved) == (200, True, 0)
    assert owners == [{"user_uid": None, "visitor_id": V1}]


@pytest.mark.case(70)
async def test_preflight_allows_the_visitor_header_with_credentials() -> None:
    app = production_app(dict(VALID, **CHAT_ENV))
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://t") as client:
        response = await client.options(
            "/v1/chat/conversation/42",
            headers={
                "Origin": VALID["YRIS_CORS_ALLOWED_ORIGINS"],
                "Access-Control-Request-Method": "GET",
                "Access-Control-Request-Headers": "x-yris-visitor-id",
            },
        )
    allowed = {h.strip().lower() for h in response.headers["access-control-allow-headers"].split(",")}
    assert response.status_code == 204
    assert "x-yris-visitor-id" in allowed
    assert response.headers["access-control-allow-credentials"] == "true"


async def _resend(h: Harness, body: dict[str, Any], gate: asyncio.Event) -> httpx.Response:
    asyncio.get_running_loop().call_later(0.2, gate.set)
    return await h.new_chat(body, visitor=V1)
