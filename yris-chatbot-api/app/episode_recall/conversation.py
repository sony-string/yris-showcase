"""한도 조회(ARCH §3 `conversation`, SPEC §2.6). 계수 변경은 `request`의 Lua가 한다."""

from __future__ import annotations

from typing import Any

from app.episode_recall.keys import quota_key
from app.episode_recall.snapshot import QuotaCounts
from app.episode_recall.store import RedisGateway


class ConversationService:
    def __init__(self, gateway: RedisGateway, *, window_ms: int) -> None:
        self._gateway = gateway
        self._window_ms = window_ms

    async def read(self, uid: str) -> QuotaCounts:
        used, window_start = await self._gateway.run("quota_read", [quota_key(uid)], [])
        return QuotaCounts.from_reply(used, window_start)

    async def quota_body(self, uid: str) -> dict[str, Any]:
        """한도 GET 본문 `{remaining, limit, resetsAt}`."""
        return (await self.read(uid)).body(self._window_ms, with_limit=True)
