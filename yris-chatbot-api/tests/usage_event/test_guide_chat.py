"""가이드 챗봇 사건 — 열기 · 질문 접수 · 질문 거절 · 턴 종료 · 꺼짐 통합. 케이스 22~35 · 45(가이드 챗봇 쪽).

실 PostgreSQL · Redis 위의 라우터 + 서비스(엔진 · 쿼터 · 비로그인 한도 · core-api만 대역)다.
"""

from __future__ import annotations

import asyncio
import json
import uuid
from datetime import UTC, datetime, timedelta
from typing import Any

import httpx
import pytest
from app.episode_recall.settings import USAGE_EVENTS_ENV
from app.guide_chat.ports import EngineError

from tests.guide_chat.conftest import PG_DSN, REDIS_URL
from tests.guide_chat.support import (
    ANIME,
    FINAL,
    QUESTION,
    SENTENCES,
    FakeEngine,
    Harness,
    events,
    message,
    production_app,
    production_env,
)
from tests.support.tokens import access_token, bearer
from tests.usage_event.support import EXTENSION, WEB, event_lines, named

pytestmark = [pytest.mark.pg, pytest.mark.redis]

V1 = str(uuid.uuid4())
WEB_ONLY = frozenset({WEB})


def guest(visitor_id: str = V1, **extra: str) -> dict[str, str]:
    return {"cookie": f"yris_vid={visitor_id}", **extra}


def opens(logs: Any) -> list[dict[str, Any]]:
    return named(logs, "guide_chat.open")


async def new_chat(h: Harness, headers: dict[str, str], body: dict[str, Any] | None = None) -> httpx.Response:
    response = await h.client.post(f"/v1/chat/newChat/{ANIME}/send", json=body or message(), headers=headers)
    await h.drain()
    return response


# ── 열기 ─────────────────────────────────────────────────────────


@pytest.mark.case(22)
async def test_first_page_of_the_list_is_one_open_with_visitor_and_web_client(
    pool, redis, logs, usage_events_on
) -> None:
    async with Harness(pool, redis, web_origins=WEB_ONLY) as h:
        response = await h.client.get(f"/v1/chat/conversation/{ANIME}", headers=guest(origin=WEB))
    [line] = opens(logs)
    assert response.status_code == 200
    assert {k: line[k] for k in ("anime_id", "logged_in", "visitor_id", "visitor_source", "client")} == {
        "anime_id": ANIME,
        "logged_in": False,
        "visitor_id": V1,
        "visitor_source": "cookie",
        "client": "web",
    }


@pytest.mark.case(23)
async def test_next_page_of_the_list_is_not_another_open(pool, redis, logs, usage_events_on) -> None:
    async with Harness(pool, redis) as h:
        for _ in range(2):
            await h.seed_conversation(visitor=V1)
        first = await h.list(visitor=V1, limit=1)
        second = await h.list(visitor=V1, limit=1, cursor=first.json()["nextCursor"])
    assert (first.status_code, second.status_code) == (200, 200)
    assert len(opens(logs)) == 1


@pytest.mark.case(24)
async def test_loading_first_page_is_one_open_with_that_conversations_anime(
    pool, redis, logs, usage_events_on
) -> None:
    async with Harness(pool, redis) as h:
        conversation_id = await h.seed_conversation(visitor=V1, anime_id=ANIME + 1)
        await h.seed_turn(conversation_id, visitor=V1)
        later = await h.seed_turn(conversation_id, visitor=V1)
        first = await h.load(conversation_id, visitor=V1)
        older = await h.load(conversation_id, visitor=V1, cursor=later)
    assert (first.status_code, older.status_code) == (200, 200)
    assert [line["anime_id"] for line in opens(logs)] == [ANIME + 1]


@pytest.mark.case(25)
async def test_rejected_requests_leave_no_event(pool, redis, logs, usage_events_on) -> None:
    async with Harness(pool, redis) as h:
        responses = [
            await h.client.get(f"/v1/chat/conversation/{ANIME}"),
            await h.client.get(f"/v1/chat/conversation/{ANIME}", headers={"authorization": "Bearer x"}),
            await h.load(str(uuid.uuid4()), visitor=V1),
        ]
    assert [r.status_code for r in responses] == [400, 401, 404]
    assert event_lines(logs) == []


# ── 질문 접수 · 거절 ─────────────────────────────────────────────


@pytest.mark.case(26)
async def test_new_chat_is_one_ask_and_no_line_carries_the_question(
    pool, redis, logs, usage_events_on
) -> None:
    async with Harness(pool, redis) as h:
        response = await new_chat(h, guest())
    [ask] = named(logs, "guide_chat.ask")
    assert response.status_code == 200
    assert (ask["anime_id"], ask["visitor_id"], ask["logged_in"]) == (ANIME, V1, False)
    assert QUESTION not in json.dumps(event_lines(logs), ensure_ascii=False)


@pytest.mark.case(27)
async def test_resent_request_id_is_not_another_ask(pool, redis, logs, usage_events_on) -> None:
    async with Harness(pool, redis) as h:
        conversation_id = await h.seed_conversation(visitor=V1)
        body = message()
        for _ in range(2):
            await h.send(conversation_id, body, visitor=V1)
            await h.drain()
    assert len(named(logs, "guide_chat.ask")) == 1


@pytest.mark.case(28)
@pytest.mark.parametrize("who", ["visitor", "member"], ids=["visitor-limit", "member-quota"])
async def test_limit_rejection_is_one_ask_rejected_and_keeps_the_error(
    pool, redis, logs, usage_events_on, who: str
) -> None:
    async with Harness(pool, redis) as h:
        if who == "visitor":
            h.visitor_limit.reached = True
            headers = guest()
        else:
            h.quota.exhausted_until = datetime.now(UTC) + timedelta(hours=1)
            headers = h.auth()
        response = await new_chat(h, headers)
    [rejected] = named(logs, "guide_chat.ask_rejected")
    expected = {
        "visitor": ("visitor-limit-reached", "visitor_limit"),
        "member": ("quota-exhausted", "quota_exhausted"),
    }
    assert (response.status_code, response.json()["type"]) == (429, expected[who][0])
    assert (rejected["outcome"], rejected["anime_id"]) == (expected[who][1], ANIME)
    assert named(logs, "guide_chat.ask") == []


@pytest.mark.case(29)
@pytest.mark.parametrize("failure", ["server-busy", "episode-not-found", "quota-unavailable"])
async def test_other_intake_rejections_leave_no_ask_events(
    pool, redis, logs, usage_events_on, failure: str
) -> None:
    async with Harness(pool, redis) as h:
        body = message()
        if failure == "server-busy":
            h.runner.closing = True
        elif failure == "episode-not-found":
            body = message(season=9, episode=1)
        else:
            h.visitor_limit.unavailable = True
        response = await new_chat(h, guest(), body)
        h.runner.closing = False
    assert response.json()["type"] == failure
    assert [line["category"] for line in event_lines(logs)] == []


@pytest.mark.case(30)
async def test_opted_out_ask_has_no_number_but_the_conversation_is_still_owned(
    pool, redis, logs, usage_events_on
) -> None:
    async with Harness(pool, redis) as h:
        await new_chat(h, guest(**{"x-yris-no-track": "1"}))
        listed = (await h.list(visitor=V1)).json()
    [ask] = named(logs, "guide_chat.ask")
    assert (ask["visitor_id"], ask["visitor_source"]) == (None, "opted_out")
    assert len(listed["conversations"]) == 1


# ── 턴 종료 ─────────────────────────────────────────────────────


async def _extension_member_answer(pool: Any, redis: Any, logs: Any) -> tuple[dict[str, Any], str]:
    async with Harness(pool, redis, web_origins=WEB_ONLY) as h:
        headers = h.auth() | {"x-yris-visitor-id": V1, "origin": EXTENSION}
        response = await new_chat(h, headers)
    assert [e["event"] for e in events(response)][-1] == "done"
    [answer] = named(logs, "guide_chat.answer")
    return answer, json.dumps(answer, ensure_ascii=False)


@pytest.mark.case(31)
async def test_member_answer_from_the_extension_is_done_with_header_number(
    pool, redis, logs, usage_events_on
) -> None:
    answer, _ = await _extension_member_answer(pool, redis, logs)
    assert {k: answer[k] for k in ("outcome", "logged_in", "visitor_source", "visitor_id", "client")} == {
        "outcome": "done",
        "logged_in": True,
        "visitor_source": "header",
        "visitor_id": V1,
        "client": "extension",
    }


@pytest.mark.case(32)
@pytest.mark.parametrize(
    ("script", "time_limit_s", "expected"),
    [([EngineError(transient=False)], 5.0, "error"), ([1.0], 0.2, "aborted")],
    ids=["engine-error", "turn-time-limit"],
)
async def test_failed_turn_answer_outcome(
    pool, redis, logs, usage_events_on, script: list[Any], time_limit_s: float, expected: str
) -> None:
    async with Harness(pool, redis, engine=FakeEngine(script), time_limit_s=time_limit_s) as h:
        await h.accept_new_chat()
        await h.drain()
    assert [line["outcome"] for line in named(logs, "guide_chat.answer")] == [expected]


@pytest.mark.case(32)
async def test_turn_that_never_got_a_slot_answers_aborted(pool, redis, logs, usage_events_on) -> None:
    gate = asyncio.Event()
    engine = FakeEngine([gate, *SENTENCES, FINAL])
    async with Harness(pool, redis, engine=engine, max_turns=1, max_queued=1, queue_wait_s=0.1) as h:
        await h.accept_new_chat()
        await h.accept_new_chat(uid=str(uuid.uuid4()))  # 다른 회원 — 자리가 없어 줄을 선다
        await asyncio.sleep(0.3)
        gate.set()
        await h.drain()
    assert sorted(line["outcome"] for line in named(logs, "guide_chat.answer")) == ["aborted", "done"]


@pytest.mark.case(33)
async def test_member_without_any_number_is_counted_with_empty_visitor_fields(
    pool, redis, logs, usage_events_on
) -> None:
    async with Harness(pool, redis) as h:
        await new_chat(h, h.auth())
    lines = named(logs, "guide_chat.ask") + named(logs, "guide_chat.answer")
    assert [(x["visitor_id"], x["visitor_source"], x["logged_in"]) for x in lines] == [(None, None, True)] * 2


@pytest.mark.case(34)
async def test_dead_turn_cleaned_by_the_next_question_has_no_answer(
    pool, redis, logs, usage_events_on
) -> None:
    async with Harness(pool, redis) as h:
        conversation_id = await h.seed_conversation(visitor=V1)
        stale = await h.seed_turn(conversation_id, visitor=V1, status="streaming", answer="")
        await h.send(conversation_id, visitor=V1)
        await h.drain()
        stale_status = (await h.turn(stale))["status"]
    assert stale_status == "aborted"
    assert [line["outcome"] for line in named(logs, "guide_chat.answer")] == ["done"]


@pytest.mark.case(35)
async def test_answer_line_carries_no_answer_text_evidence_or_turn_id(
    pool, redis, logs, usage_events_on
) -> None:
    answer, raw = await _extension_member_answer(pool, redis, logs)
    assert not any(sentence.strip() in raw for sentence in SENTENCES)
    assert {"answer", "evidence", "turn_id", "question"} & set(answer) == set()


# ── 꺼짐 통합 ───────────────────────────────────────────────────


async def _production_run(core_api: str, enabled: bool) -> dict[str, Any]:
    """운영 조립 그대로 — 방문자 새 대화 접수 · 턴 종료와 회원 회차 찾기 첫 POST."""
    assert PG_DSN is not None
    assert REDIS_URL is not None
    env = (
        production_env(core_api, PG_DSN, REDIS_URL)
        | {"LANGFUSE_BASE_URL": "http://127.0.0.1:1"}  # 회차 찾기 트레이스 반출이 밖으로 나가지 않게
        | ({USAGE_EVENTS_ENV: "true"} if enabled else {})
    )
    app = production_app(env)
    visitor_id, uid = str(uuid.uuid4()), str(uuid.uuid4())
    async with (
        app.router.lifespan_context(app),
        httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://t") as c,
    ):
        chat = await c.post(f"/v1/chat/newChat/{ANIME}/send", json=message(), headers=guest(visitor_id))
        await app.state.guide_chat.runner.wait_idle()
        listed = (await c.get(f"/v1/chat/conversation/{ANIME}", headers=guest(visitor_id))).json()
        loaded = (
            await c.get(f"/v1/chat/{listed['conversations'][0]['conversationId']}", headers=guest(visitor_id))
        ).json()
        finder = await c.post(
            f"/v1/episode-recall/chats/{uuid.uuid4()}/messages",
            json={"seq": 1, "animeId": 3, "lang": "ko", "text": "벽 앞의 소년"},
            headers=bearer(access_token(uid)),
        )
        tasks = app.state.services.runner.tasks
        while tasks.jobs or tasks.posts:
            await asyncio.gather(*list(tasks.jobs | tasks.posts), return_exceptions=True)
        quota = (await c.get("/v1/episode-recall/quota", headers=bearer(access_token(uid)))).json()
    return {
        "chat": (chat.status_code, [e["event"] for e in events(chat)]),
        "turns": [(t["status"], t["result"]) for t in loaded["turns"]],
        "visitor_usage": loaded["usage"],
        "finder": (finder.status_code, finder.json()["last"]["status"]),
        "quota": (quota["remaining"], quota["limit"]),  # 1회 차감 — 시각 칸은 실행마다 다르다
    }


@pytest.mark.case(45)
async def test_disabled_app_behaves_the_same_and_writes_no_event_lines(pool, redis, core_api, logs) -> None:
    on = await _production_run(core_api, enabled=True)
    lines_when_on = len(event_lines(logs))
    off = await _production_run(core_api, enabled=False)
    assert off == on
    assert lines_when_on > 0
    assert len(event_lines(logs)) == lines_when_on
