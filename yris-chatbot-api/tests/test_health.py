"""`/health`(SPEC §2.11 4) — 인증·의존성 확인 없이 200."""

from __future__ import annotations

import httpx
from app.main import create_app

from tests.guide_chat.support import CHAT_ENV
from tests.test_settings import VALID


async def test_health_returns_200_without_auth_or_dependencies() -> None:
    app = create_app(dict(VALID, **CHAT_ENV, REDIS_PORT="1"), configure_logs=False)
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://t") as client:
        response = await client.get("/health")
    assert response.status_code == 200
    assert response.json() == {"status": "ok"}
