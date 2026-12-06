"""운영 조립(`create_app`)에 실제 쿼터 구현이 끼워져 도는지 — 소진 429 · 확인 불가 503(fail-closed)."""

from __future__ import annotations

from datetime import UTC, datetime

import httpx
import pytest

from tests.guide_chat.conftest import PG_DSN, REDIS_URL
from tests.guide_chat.quota.support import DAY_S, set_setting
from tests.guide_chat.support import ANIME, Harness, events, message, production_app, production_env

PROBLEM = "application/problem+json"


@pytest.mark.pg
@pytest.mark.redis
async def test_production_assembly_charges_the_turn_and_rejects_the_next_question_with_429(
    pool, redis, core_api
) -> None:
    assert PG_DSN is not None
    assert REDIS_URL is not None
    h = Harness(pool)
    await set_setting(h, "quota.kind", "turns")  # 코퍼스가 없어 엔진이 곧바로 실패한다(비용 0) — 횟수로 센다
    await set_setting(h, "quota.limit", "1")
    app = production_app(production_env(core_api, PG_DSN, REDIS_URL))
    async with (
        app.router.lifespan_context(app),
        httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://t") as c,
    ):
        url = f"/v1/chat/newChat/{ANIME}/send"
        first = await c.post(url, json=message(), headers=h.auth())
        second = await c.post(url, json=message(), headers=h.auth())
        loaded = await c.get(f"/v1/chat/{events(first)[0]['conversationId']}", headers=h.auth())
    usage = events(first)[1]
    body = second.json()
    reset_in_s = (datetime.fromisoformat(body["resetAt"]) - datetime.now(UTC)).total_seconds()
    assert (usage["event"], usage["remainingRatio"]) == ("usage", 0.0)
    assert (second.status_code, second.headers["content-type"]) == (429, PROBLEM)
    assert body["type"] == "quota-exhausted"
    assert DAY_S - 10 <= reset_in_s <= DAY_S
    assert loaded.json()["usage"]["remainingRatio"] == 0.0
    assert await h.count("turn") == 1  # 거절된 질문은 턴 행을 남기지 않는다


@pytest.mark.pg
async def test_production_assembly_answers_503_quota_unavailable_when_redis_is_down(pool, core_api) -> None:
    assert PG_DSN is not None
    h = Harness(pool)
    conversation_id = await h.seed_conversation()
    app = production_app(production_env(core_api, PG_DSN, "redis://127.0.0.1:1/0"))
    async with (
        app.router.lifespan_context(app),
        httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://t") as c,
    ):
        new_chat = await c.post(f"/v1/chat/newChat/{ANIME}/send", json=message(), headers=h.auth())
        send = await c.post(f"/v1/chat/{conversation_id}/send", json=message(), headers=h.auth())
        loaded = await c.get(f"/v1/chat/{conversation_id}", headers=h.auth())
    answers = [(r.status_code, r.headers["content-type"], r.json()["type"]) for r in (new_chat, send, loaded)]
    assert answers == [(503, PROBLEM, "quota-unavailable")] * 3
    assert (await h.count("turn"), await h.count("conversation")) == (0, 1)  # 통과시키지 않았다
