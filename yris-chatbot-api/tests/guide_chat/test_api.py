"""앱 조립과 로그(SPEC-FDH-12-chatbot-api §3.1 · §3.4) — 케이스 54와 운영 조립(`create_app`) 확인."""

from __future__ import annotations

import uuid
from datetime import UTC, datetime

import httpx
import pytest
from app.guide_chat.ports import EngineError
from app.guide_chat.turn_runner import ERROR_PAYLOAD

from tests.guide_chat.conftest import PG_DSN, REDIS_URL
from tests.guide_chat.support import (
    ANIME,
    CHAT_ENV,
    FakeEngine,
    Harness,
    events,
    message,
    production_app,
    production_env,
)
from tests.support.tokens import access_token, bearer
from tests.test_settings import VALID


def chat_calls(client: httpx.AsyncClient, headers: dict[str, str]) -> list[httpx.Request]:
    chat = str(uuid.uuid4())
    return [
        client.build_request("GET", f"/v1/chat/conversation/{ANIME}", headers=headers),
        client.build_request("GET", f"/v1/chat/{chat}", headers=headers),
        client.build_request("POST", f"/v1/chat/{chat}/send", json=message(), headers=headers),
        client.build_request("POST", f"/v1/chat/newChat/{ANIME}/send", json=message(), headers=headers),
        client.build_request("GET", f"/v1/chat/{chat}/turns/1/stream", headers=headers),
    ]


async def test_create_app_mounts_five_chat_routes_and_keeps_health() -> None:
    """의존성(PostgreSQL · Redis · core-api)이 죽어 있어도 뜨고, 라우트 5개가 요청자 판정 뒤에 선다."""
    app = production_app(dict(VALID, **CHAT_ENV))
    transport = httpx.ASGITransport(app=app)
    async with (
        app.router.lifespan_context(app),
        httpx.AsyncClient(transport=transport, base_url="http://t") as c,
    ):
        anonymous = [await c.send(request) for request in chat_calls(c, {})]
        forged = [await c.send(request) for request in chat_calls(c, {"authorization": "Bearer x"})]
        health = await c.get("/health")
        unknown = await c.get("/v1/chat")
    # AT도 방문자 번호도 없으면 400 · 무효 AT면 401(SPEC-FDH-12-visitor 케이스 2 · 4)
    assert [(r.status_code, r.json()["type"]) for r in anonymous] == [(400, "visitor-unidentified")] * 5
    assert [(r.status_code, r.json()["type"]) for r in forged] == [(401, "unauthenticated")] * 5
    assert (health.status_code, unknown.status_code) == (200, 404)


@pytest.mark.pg
@pytest.mark.redis
async def test_production_assembly_accepts_a_question_and_ends_it_as_aborted(pool, redis, core_api) -> None:
    """`create_app` 그대로 — 쿼터 · 엔진 = 실제 구현. 코퍼스가 없어 엔진이 첫 조회에서 실패한다."""
    assert PG_DSN is not None
    assert REDIS_URL is not None
    app = production_app(production_env(core_api, PG_DSN, REDIS_URL))
    headers = bearer(access_token())
    transport = httpx.ASGITransport(app=app)
    async with (
        app.router.lifespan_context(app),
        httpx.AsyncClient(transport=transport, base_url="http://t") as c,
    ):
        sent = await c.post(f"/v1/chat/newChat/{ANIME}/send", json=message(), headers=headers)
        start = events(sent)[0]
        loaded = (await c.get(f"/v1/chat/{start['conversationId']}", headers=headers)).json()
        listed = (await c.get(f"/v1/chat/conversation/{ANIME}", headers=headers)).json()
        again = await c.get(
            f"/v1/chat/{start['conversationId']}/turns/{start['turnId']}/stream", headers=headers
        )
    usage, error = events(sent)[1:]
    reset_at = datetime.fromisoformat(usage["resetAt"])  # 첫 질문이 24시간 쿼터를 열었다
    assert usage == {
        "event": "usage",
        "seq": 1,
        "remainingRatio": 1.0,  # 엔진이 토큰을 쓰지 않았다 — 차감 0
        "resetAt": usage["resetAt"],
        "answerBasis": {"season": 1, "episode": 12},
    }
    assert 86390 <= (reset_at - datetime.now(UTC)).total_seconds() <= 86400
    assert error == {"event": "error", "seq": 2, **ERROR_PAYLOAD}
    assert events(again) == events(sent)
    assert [(t["status"], t["result"], t["answer"]) for t in loaded["turns"]] == [("aborted", "aborted", "")]
    assert loaded["usage"]["remainingRatio"] == 1.0
    assert abs((datetime.fromisoformat(loaded["usage"]["resetAt"]) - reset_at).total_seconds()) <= 1
    assert [c["conversationId"] for c in listed["conversations"]] == [start["conversationId"]]


@pytest.mark.pg
@pytest.mark.redis
@pytest.mark.case(54)
async def test_turn_logs_carry_no_question_answer_or_summary_text(pool, redis, logs) -> None:
    engine = FakeEngine()
    async with Harness(pool, redis, engine=engine) as h:
        conversation_id = await h.seed_conversation()
        for _ in range(10):
            await h.seed_turn(conversation_id)
        await h.send(conversation_id)  # 정상 종료 + 요약
        await h.drain()
        engine.scripts = [["ANSWER-BODY 부분 답. ", EngineError(transient=False)]]
        await h.send(conversation_id)  # 실패 종료
        engine.scripts = [[ValueError("QUESTION-BODY in exception")]]
        await h.send(conversation_id)  # 예상 밖 예외
    text = logs.text()
    ended = [line for line in logs.lines() if line["message"] == "턴 종료"]
    assert [line["status"] for line in ended] == ["done", "aborted", "aborted"]
    assert {line["logger"] for line in ended} == {"app.guide_chat.turn_runner"}
    assert [body for body in ("QUESTION-BODY", "ANSWER-BODY", "SUMMARY-BODY") if body in text] == []
