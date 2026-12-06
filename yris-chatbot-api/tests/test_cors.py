"""CORS(SPEC §2.9) — 케이스 78·79·80."""

from __future__ import annotations

import pytest

from tests.support.fakes import Fault, Step
from tests.support.harness import Harness, base_env, message, new_chat_id

ORIGIN = "https://yris.live"


def assert_cors_allowed(headers) -> None:
    assert headers["access-control-allow-origin"] == ORIGIN
    assert headers["access-control-allow-credentials"] == "true"
    exposed = {h.strip().lower() for h in headers["access-control-expose-headers"].split(",")}
    assert {"retry-after", "traceparent"} <= exposed
    assert "Origin" in headers["vary"]


def assert_no_cors(headers) -> None:
    assert not [k for k in headers if k.lower().startswith("access-control-")]


@pytest.mark.case(78)
async def test_preflight_from_allowed_origin_succeeds_without_auth() -> None:
    async with Harness(base_env(None)) as h:
        response = await h.client.options(
            "/v1/episode-recall/chats/0b8f7c2e-1a2b-4c3d-8e9f-0123456789ab/messages",
            headers={
                "Origin": ORIGIN,
                "Access-Control-Request-Method": "POST",
                "Access-Control-Request-Headers": "authorization, content-type",
            },
        )
    assert response.status_code == 204
    assert_cors_allowed(response.headers)
    assert set(response.headers["access-control-allow-methods"].replace(" ", "").split(",")) == {
        "GET",
        "POST",
        "OPTIONS",
    }
    assert {h.strip() for h in response.headers["access-control-allow-headers"].split(",")} == {
        "Authorization",
        "Content-Type",
        "X-Yris-Visitor-Id",  # 가이드 챗봇 방문자 번호(SPEC-FDH-12-chatbot-api 케이스 70)
        "X-Yris-No-Track",  # 이용 사건 기록 거부 표시
    }


@pytest.mark.case(78)
async def test_simple_response_to_allowed_origin_exposes_retry_after_and_traceparent() -> None:
    async with Harness(base_env(None)) as h:
        response = await h.client.get("/health", headers={"Origin": ORIGIN})
    assert response.status_code == 200
    assert_cors_allowed(response.headers)


@pytest.mark.case(79)
async def test_disallowed_origin_gets_no_cors_headers() -> None:
    async with Harness(base_env(None)) as h:
        simple = await h.client.get("/health", headers={"Origin": "https://evil.example"})
        preflight = await h.client.options(
            "/v1/episode-recall/quota",
            headers={"Origin": "https://evil.example", "Access-Control-Request-Method": "GET"},
        )
        prefix = await h.client.get("/health", headers={"Origin": "https://yris.live.evil.example"})
    assert simple.status_code == 200
    assert_no_cors(simple.headers)
    assert_no_cors(preflight.headers)
    assert preflight.status_code == 403
    assert_no_cors(prefix.headers)


@pytest.mark.case(80)
async def test_401_carries_cors_headers() -> None:
    async with Harness(base_env(None)) as h:
        response = await h.client.get("/v1/episode-recall/quota", headers={"Origin": ORIGIN})
    assert response.status_code == 401
    assert_cors_allowed(response.headers)


@pytest.mark.case(80)
async def test_503_carries_cors_headers_and_retry_after() -> None:
    async with Harness(base_env(None)) as h:
        response = await h.client.get("/v1/episode-recall/quota", headers={**h.headers(), "Origin": ORIGIN})
    assert response.status_code == 503
    assert response.headers["retry-after"] == "5"
    assert_cors_allowed(response.headers)


@pytest.mark.redis
@pytest.mark.case(80)
async def test_429_busy_carries_cors_headers_and_retry_after(admin, redis_url) -> None:
    async with Harness(base_env(redis_url, YRIS_RECALL_MAX_JOBS="1")) as h:
        h.engine.default = Step(hang=True)
        assert (await h.post(new_chat_id(), message())).status_code == 202
        response = await h.post(new_chat_id(), message(), headers={**h.headers(), "Origin": ORIGIN})
        for task in list(h.services.runner.tasks.jobs):
            task.cancel()
    assert response.status_code == 429
    assert response.headers["retry-after"] == "2"
    assert_cors_allowed(response.headers)


@pytest.mark.redis
@pytest.mark.case(80)
async def test_unhandled_500_carries_cors_headers(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        h.gw.inject("quota_read", Fault("before", lambda: RuntimeError("boom")))
        response = await h.client.get("/v1/episode-recall/quota", headers={**h.headers(), "Origin": ORIGIN})
    assert response.status_code == 500
    assert_cors_allowed(response.headers)
    assert "traceparent" in response.headers
