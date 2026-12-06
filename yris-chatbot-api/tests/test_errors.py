"""오류 본문(SPEC §3.4) — 케이스 76·77."""

from __future__ import annotations

import hashlib
from collections.abc import Awaitable, Callable

import httpx
import pytest

from tests.support.asserts import assert_problem
from tests.support.fakes import ScriptedEngine, Step
from tests.support.harness import Harness, RedisAdmin, base_env, chat_fields, message, new_chat_id, now_ms
from tests.support.tokens import access_token


def text_hash(text: str) -> str:
    return hashlib.sha256(text.encode()).hexdigest()


def final_seq(text: str = "처음 장면") -> dict[str, object]:
    return {
        "status": "succeeded",
        "textHash": text_hash(text),
        "result": {"status": "need_more"},
        "traceId": "t",
    }


Scenario = Callable[[Harness, RedisAdmin], Awaitable[httpx.Response]]


async def invalid_request(h: Harness, admin: RedisAdmin) -> httpx.Response:
    return await h.post("abc", message())


async def state_invalid(h: Harness, admin: RedisAdmin) -> httpx.Response:
    chat = new_chat_id()
    await admin.seed_chat(h.uid, chat, chat_fields(seqs=[final_seq()], turns=1, charged=1))
    return await h.post(chat, message(seq=2, anime_id=4))


async def unauthenticated(h: Harness, admin: RedisAdmin) -> httpx.Response:
    return await h.quota(token="x")


async def chat_not_found(h: Harness, admin: RedisAdmin) -> httpx.Response:
    return await h.get_chat(new_chat_id())


async def state_stale(h: Harness, admin: RedisAdmin) -> httpx.Response:
    return await h.post(new_chat_id(), message(seq=2))


async def request_conflict(h: Harness, admin: RedisAdmin) -> httpx.Response:
    chat = new_chat_id()
    await admin.seed_chat(h.uid, chat, chat_fields(seqs=[final_seq("원래 글")], turns=1, charged=1))
    return await h.post(chat, message(seq=1, text="다른 글"))


async def in_progress(h: Harness, admin: RedisAdmin) -> httpx.Response:
    chat = new_chat_id()
    running = {"status": "running", "textHash": "h", "deadlineAt": now_ms() + 30_000, "traceId": "t"}
    await admin.seed_chat(h.uid, chat, chat_fields(seqs=[running]))
    return await h.post(chat, message(seq=2))


async def busy(h: Harness, admin: RedisAdmin) -> httpx.Response:
    h.engine.default = Step(hang=True)
    for _ in range(h.services.settings.max_jobs):
        assert (await h.post(new_chat_id(), message(), token=access_token())).status_code == 202
    return await h.post(new_chat_id(), message())


SCENARIOS: list[tuple[str, int, str, Scenario]] = [
    ("invalid-request", 400, "invalid-request", invalid_request),
    ("state-invalid", 400, "recall-state-invalid", state_invalid),
    ("unauthenticated", 401, "unauthenticated", unauthenticated),
    ("chat-not-found", 404, "recall-chat-not-found", chat_not_found),
    ("state-stale", 409, "recall-state-stale", state_stale),
    ("request-conflict", 409, "recall-request-conflict", request_conflict),
    ("in-progress", 409, "recall-in-progress", in_progress),
    ("busy", 429, "recall-busy", busy),
]


@pytest.mark.redis
@pytest.mark.case(76)
@pytest.mark.parametrize(
    ("status", "code", "scenario"), [s[1:] for s in SCENARIOS], ids=[s[0] for s in SCENARIOS]
)
async def test_error_paths_return_problem_json_with_five_fields(
    admin, redis_url, status, code, scenario
) -> None:
    async with Harness(base_env(redis_url, YRIS_RECALL_MAX_JOBS="2"), engine=ScriptedEngine()) as h:
        response = await scenario(h, admin)
        extra = {"resetsAt"} if code == "recall-quota-exhausted" else None
        body = assert_problem(response, status, code, extra=extra)
        assert body["title"] == {
            400: "Bad Request",
            401: "Unauthorized",
            404: "Not Found",
            409: "Conflict",
        }.get(status, body["title"])
        h.engine.default = Step()
        for task in list(h.services.runner.tasks.jobs):
            task.cancel()


@pytest.mark.case(76, 34)
async def test_redis_unavailable_returns_problem_json_503() -> None:
    async with Harness(base_env(None)) as h:
        response = await h.quota()
    body = assert_problem(response, 503, "recall-unavailable")
    assert body["title"] == "Service Unavailable"
    assert response.headers["retry-after"] == "5"


@pytest.mark.case(77)
@pytest.mark.parametrize(
    ("method", "path", "status"),
    [
        ("GET", "/v1/episode-recall/x", 404),
        ("GET", "/nope", 404),
        ("DELETE", "/v1/episode-recall/quota", 405),
        ("GET", "/v1/episode-recall/quota/", 404),  # 끝 `/` — 307 리다이렉트가 아님
        ("GET", "/health/", 404),
        ("GET", "/v1/episode-recall/chats/0b8f7c2e-1a2b-4c3d-8e9f-0123456789ab/", 404),
        ("POST", "/v1/episode-recall/chats/0b8f7c2e-1a2b-4c3d-8e9f-0123456789ab/messages/", 404),
    ],
    ids=[
        "unknown-recall-path",
        "unknown-root",
        "method-not-allowed",
        "quota-trailing-slash",
        "health-trailing-slash",
        "chat-trailing-slash",
        "messages-trailing-slash",
    ],
)
async def test_undefined_route_returns_about_blank(method: str, path: str, status: int) -> None:
    async with Harness(base_env(None)) as h:
        response = await h.client.request(method, path, headers=h.headers())
    assert response.status_code == status
    assert response.headers["content-type"].startswith("application/problem+json")
    body = response.json()
    assert body["type"] == "about:blank"
    assert body["status"] == status
    assert body["instance"] == path
    assert set(body) == {"type", "title", "status", "detail", "instance"}


@pytest.mark.redis
@pytest.mark.case(77)
async def test_unhandled_exception_returns_500_about_blank_without_detail(admin, redis_url, logs) -> None:
    async with Harness(base_env(redis_url)) as h:
        from tests.support.fakes import Fault

        h.gw.inject("quota_read", Fault("before", lambda: RuntimeError("boom with SECRET-DETAIL")))
        response = await h.quota()
    assert response.status_code == 500
    assert response.headers["content-type"].startswith("application/problem+json")
    body = response.json()
    assert body == {
        "type": "about:blank",
        "title": "Internal Server Error",
        "status": 500,
        "instance": "/v1/episode-recall/quota",
    }
    assert "SECRET-DETAIL" not in response.text
    assert "SECRET-DETAIL" not in logs.text()
    record = next(line for line in logs.lines() if line["message"] == "처리 못 한 예외")
    assert record["error_class"] == "RuntimeError"
