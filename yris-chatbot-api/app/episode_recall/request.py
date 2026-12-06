"""요청 레코드의 원자 전이와 대화 조회 대기(ARCH §3 `request`, SPEC §2.5·§5.2).

Lua 5개(`accept`·`start`·`settle`·`fail`·`expire`)의 얇은 래퍼 + 지연 만료 + 대기 루프.
최종 전이 지표(`job.final`·`job.duration`)와 거절 지표(`transition.rejected`)는 여기서 올린다 —
전이가 실제로 일어난 곳이 한 곳이어야 태그별 건수가 맞는다(케이스 88).
"""

from __future__ import annotations

import asyncio
import json
import time
from collections.abc import Callable
from dataclasses import dataclass
from typing import Any

from app.episode_recall.api.validation import MessageRequest
from app.episode_recall.keys import chat_key, quota_key, resv_key
from app.episode_recall.obs import metrics as m
from app.episode_recall.obs.metrics import Metrics
from app.episode_recall.settings import QUOTA_LIMIT, TURN_LIMIT, Settings
from app.episode_recall.snapshot import FINAL, ChatView, QuotaCounts
from app.episode_recall.store import RedisGateway


def wall_ms() -> int:
    return time.time_ns() // 1_000_000


@dataclass(frozen=True)
class AcceptOutcome:
    code: str
    view: ChatView | None
    quota: QuotaCounts
    earliest_resv_ms: int | None


class RequestService:
    def __init__(
        self,
        gateway: RedisGateway,
        settings: Settings,
        metrics: Metrics,
        clock: Callable[[], int] = wall_ms,
    ) -> None:
        self._gateway = gateway
        self._settings = settings
        self._metrics = metrics
        self._clock = clock

    @property
    def gateway(self) -> RedisGateway:
        return self._gateway

    def now_ms(self) -> int:
        return self._clock()

    # ── 지표 ─────────────────────────────────────────────────────
    def _final(self, status: str, by: str, accepted_at_ms: int | None) -> None:
        self._metrics.increment(m.JOB_FINAL, {"status": status, "by": by})
        if accepted_at_ms is not None:
            self._metrics.histogram(
                m.JOB_DURATION, max(0, self._clock() - accepted_at_ms) / 1000, {"status": status}
            )

    def _rejected(self, script: str) -> None:
        self._metrics.increment(m.TRANSITION_REJECTED, {"script": script})

    # ── Lua 래퍼 ─────────────────────────────────────────────────
    async def accept(
        self, uid: str, chat_id: str, msg: MessageRequest, *, now_ms: int, deadline_ms: int, trace_id: str
    ) -> AcceptOutcome:
        reply = await self._gateway.run(
            "accept",
            [chat_key(uid, chat_id), quota_key(uid), resv_key(uid)],
            [
                msg.seq,
                msg.anime_id,
                msg.lang,
                msg.text_hash,
                now_ms,
                deadline_ms,
                trace_id,
                chat_id,
                self._settings.chat_ttl_s,
                self._settings.reservation_ms,
                QUOTA_LIMIT,
                TURN_LIMIT,
            ],
        )
        earliest = reply[11]
        return AcceptOutcome(
            code=reply[0],
            view=ChatView.from_accept(reply),
            quota=QuotaCounts.from_reply(reply[9], reply[10]),
            earliest_resv_ms=int(float(earliest)) if earliest is not None else None,
        )

    async def start(self, uid: str, chat_id: str, seq: int, trace_id: str) -> bool:
        code = await self._gateway.run("start", [chat_key(uid, chat_id)], [seq, trace_id])
        if code != "ok":
            self._rejected("start")
        return code == "ok"

    async def settle(
        self,
        uid: str,
        chat_id: str,
        *,
        seq: int,
        trace_id: str,
        result: dict[str, Any],
        turn: int,
        related: bool,
        text: str,
        now_ms: int,
    ) -> str:
        """반환 `ok`·`already`·`rejected`. 최종 지표는 호출자가 성공으로 확정할 때 올린다."""
        reply = await self._gateway.run(
            "settle",
            [chat_key(uid, chat_id), quota_key(uid), resv_key(uid)],
            [
                seq,
                trace_id,
                json.dumps(result, ensure_ascii=False, separators=(",", ":")),
                turn,
                "1" if related else "0",
                json.dumps(text, ensure_ascii=False),
                now_ms,
                self._settings.quota_window_ms,
                chat_id,
            ],
        )
        code = reply[0]
        if code == "rejected":
            self._rejected("settle")
        return code

    def mark_succeeded(self, accepted_at_ms: int) -> None:
        self._final("succeeded", "job", accepted_at_ms)

    async def fail(
        self, uid: str, chat_id: str, *, seq: int, trace_id: str, code: str, accepted_at_ms: int
    ) -> bool:
        result = await self._gateway.run(
            "fail", [chat_key(uid, chat_id), resv_key(uid)], [seq, trace_id, code, chat_id]
        )
        if result == "ok":
            self._final("failed", "job", accepted_at_ms)
            return True
        self._rejected("fail")
        return False

    async def expire_job(
        self, uid: str, chat_id: str, *, seq: int, trace_id: str, accepted_at_ms: int
    ) -> bool:
        result = await self._gateway.run(
            "expire",
            [chat_key(uid, chat_id), resv_key(uid)],
            [seq, "job", trace_id, self._clock(), chat_id],
        )
        if result == "ok":
            self._final("timed_out", "job", accepted_at_ms)
            return True
        self._rejected("expire")
        return False

    async def expire_reaper(self, uid: str, chat_id: str, view: ChatView) -> bool:
        result = await self._gateway.run(
            "expire",
            [chat_key(uid, chat_id), resv_key(uid)],
            [view.last_seq, "reaper", "", self._clock(), chat_id],
        )
        if result == "ok":
            accepted = (
                view.deadline_at_ms - self._settings.job_deadline_ms
                if view.deadline_at_ms is not None
                else None
            )
            self._final("timed_out", "reaper", accepted)
            return True
        self._rejected("expire")
        return False

    async def status_of(self, uid: str, chat_id: str, seq: int) -> str | None:
        return await self._gateway.hget(chat_key(uid, chat_id), f"msg:{seq}:status")

    # ── 조회 ─────────────────────────────────────────────────────
    async def read(self, uid: str, chat_id: str) -> tuple[ChatView | None, QuotaCounts, dict[str, str]]:
        fields, quota = await self._gateway.read_chat(chat_key(uid, chat_id), quota_key(uid))
        return ChatView.from_hash(fields), QuotaCounts.from_reply(*quota), fields

    async def read_resolved(
        self, uid: str, chat_id: str, view: ChatView | None = None, quota: QuotaCounts | None = None
    ) -> tuple[ChatView | None, QuotaCounts]:
        """(이미 읽은 보기가 없으면 읽고) 마지막 순번이 기한 지난 진행이면 조회가 부르는 만료를 적용한 뒤
        다시 읽는다(SPEC §2.3 7·§2.5 3)."""
        if view is None or quota is None:
            view, quota, _ = await self.read(uid, chat_id)
        if view is not None and self.is_overdue(view):
            await self.expire_reaper(uid, chat_id, view)
            view, quota, _ = await self.read(uid, chat_id)
        return view, quota

    def is_overdue(self, view: ChatView) -> bool:
        return view.in_progress and view.deadline_at_ms is not None and self._clock() >= view.deadline_at_ms

    async def wait_final(
        self, uid: str, chat_id: str, *, seq: int, until_ms: int, disconnected: asyncio.Event
    ) -> str:
        """진입 때 고정한 순번의 `status`만 간격마다 읽는다(SPEC §2.5 2).

        반환 `final`(최종이 됨·해시 없어짐) · `timeout`(대기 상한 또는 기한) · `disconnected`.
        """
        interval = self._settings.poll_interval_s
        while True:
            remaining_ms = until_ms - self._clock()
            if remaining_ms <= 0:
                return "timeout"
            step = min(interval, remaining_ms / 1000)
            try:
                await asyncio.wait_for(disconnected.wait(), timeout=step)
                return "disconnected"
            except TimeoutError:
                pass
            if self._clock() >= until_ms:
                return "timeout"
            status = await self.status_of(uid, chat_id, seq)
            if status is None or status in FINAL:
                return "final"
