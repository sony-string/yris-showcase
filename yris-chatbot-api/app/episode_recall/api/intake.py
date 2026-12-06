"""접수 POST·대화 조회 GET의 흐름(SPEC §2.3·§2.5). 라우터는 인증·검증 뒤 여기로 넘긴다.

접수 순서: 인증 → 입력 검증 → 작업 슬롯(기다리지 않음, 없으면 Redis 없이 429) → `accept` 1회 →
등록이면 작업 태스크 생성 → 202 스냅샷(ARCH §3 접수 순서).

`accept`와 태스크 생성은 요청이 취소돼도 끝까지 가게 `asyncio.shield`로 감싼 안쪽 태스크에서 한다.
작업 슬롯은 태스크에 넘겼으면 작업이 끝날 때, 그 밖의 경로(중복·거절·Redis 실패·예외)는 응답 전에
안쪽 태스크의 `finally`가 돌려준다(SPEC §2.3 5·12).
"""

from __future__ import annotations

import asyncio
import logging
import uuid
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from typing import Any

from fastapi.responses import JSONResponse

from app.episode_recall.api.problems import ApiProblem, busy, unavailable
from app.episode_recall.api.slots import Slots
from app.episode_recall.api.validation import MessageRequest
from app.episode_recall.obs import metrics as m
from app.episode_recall.obs.metrics import Metrics
from app.episode_recall.recall import JobContext, RecallRunner
from app.episode_recall.request import AcceptOutcome, RequestService
from app.episode_recall.settings import Settings
from app.episode_recall.snapshot import ChatView, QuotaCounts, build_snapshot, ceil_seconds_until, iso_ceil
from app.episode_recall.store import RedisTimeout, RedisUnavailable
from app.usage_event import NO_VISITOR, Visitor, emit

logger = logging.getLogger(__name__)

# `accept` 거절 코드 → 오류 코드(SPEC §3.2).
REJECTIONS: dict[str, str] = {
    "stale": "recall-state-stale",
    "conflict": "recall-request-conflict",
    "in_progress": "recall-in-progress",
    "turn_limit": "recall-turn-limit",
    "state_invalid": "recall-state-invalid",
    "quota_exhausted": "recall-quota-exhausted",
}


@dataclass(frozen=True)
class _Accepted:
    outcome: AcceptOutcome
    snapshot: dict[str, Any] | None  # 등록이면 202 본문


class Intake:
    def __init__(
        self,
        *,
        settings: Settings,
        requests: RequestService,
        runner: RecallRunner,
        job_slots: Slots,
        waiter_slots: Slots,
        metrics: Metrics,
    ) -> None:
        self._settings = settings
        self._requests = requests
        self._runner = runner
        self._job_slots = job_slots
        self._waiter_slots = waiter_slots
        self._metrics = metrics

    # ── 접수 POST ────────────────────────────────────────────────
    async def submit(
        self, uid: str, chat_id: str, msg: MessageRequest, *, visitor: Visitor = NO_VISITOR
    ) -> JSONResponse:
        """`visitor`는 이용 사건 줄의 방문자 칸이다 — 접수 판단에는 쓰지 않는다."""
        if not self._job_slots.try_acquire():
            self._metrics.increment(m.ACCEPT, {"result": "busy"})
            raise busy()
        inner = asyncio.ensure_future(self._accept_and_launch(uid, chat_id, msg, visitor))
        inner.add_done_callback(_consume_exception)
        accepted = await asyncio.shield(inner)
        if accepted.snapshot is not None:
            return JSONResponse(accepted.snapshot, status_code=202)
        outcome = accepted.outcome
        if outcome.code == "duplicate":
            return JSONResponse(await self._duplicate_snapshot(uid, chat_id, outcome), status_code=202)
        raise self._rejection(outcome)

    async def _accept_and_launch(
        self, uid: str, chat_id: str, msg: MessageRequest, visitor: Visitor
    ) -> _Accepted:
        handed_off = False
        try:
            now = self._requests.now_ms()
            deadline = now + self._settings.job_deadline_ms
            trace_id = str(uuid.uuid4())
            try:
                outcome = await self._requests.accept(
                    uid, chat_id, msg, now_ms=now, deadline_ms=deadline, trace_id=trace_id
                )
            except RedisTimeout:
                outcome = await self._recover_after_timeout(uid, chat_id, msg.seq, trace_id)
            except RedisUnavailable:
                self._metrics.increment(m.ACCEPT, {"result": "unavailable"})
                raise unavailable() from None
            self._metrics.increment(m.ACCEPT, {"result": outcome.code})
            if outcome.code != "registered" or outcome.view is None:
                return _Accepted(outcome, None)
            turn = outcome.view.turns + 1
            self._runner.launch(
                JobContext(
                    uid=uid,
                    chat_id=chat_id,
                    seq=msg.seq,
                    trace_id=trace_id,
                    anime_id=msg.anime_id,
                    lang=msg.lang,
                    text=msg.text,
                    utterances=outcome.view.utterances,
                    turn=turn,
                    accepted_at_ms=now,
                    deadline_at_ms=deadline,
                    visitor=visitor,
                )
            )
            handed_off = True
            emit("episode_finder", "ask", visitor=visitor, logged_in=True, anime_id=msg.anime_id, turn=turn)
            snapshot = build_snapshot(
                chat_id, outcome.view, outcome.quota, window_ms=self._settings.quota_window_ms
            )
            return _Accepted(outcome, snapshot)
        finally:
            if not handed_off:
                self._job_slots.release()

    async def _recover_after_timeout(self, uid: str, chat_id: str, seq: int, trace_id: str) -> AcceptOutcome:
        """`accept` 시간 초과 → 대화 해시를 다시 읽어 이 요청의 등록이 반영됐는지 본다(SPEC §2.3 11)."""
        try:
            view, quota, fields = await self._requests.read(uid, chat_id)
        except RedisUnavailable:
            self._metrics.increment(m.ACCEPT, {"result": "unavailable"})
            raise unavailable() from None
        if view is None or fields.get(f"msg:{seq}:traceId") != trace_id:
            self._metrics.increment(m.ACCEPT, {"result": "unavailable"})
            raise unavailable()
        logger.warning("accept 응답 유실 — 다시 읽어 등록 확인", extra={"seq": seq})
        return AcceptOutcome(code="registered", view=view, quota=quota, earliest_resv_ms=None)

    async def _duplicate_snapshot(self, uid: str, chat_id: str, outcome: AcceptOutcome) -> dict[str, Any]:
        """같은 순번 재전송 — 실행·차감·대기 없이 현재 스냅샷. 기한 지난 진행이면 만료를 먼저(§2.3 6~7)."""
        view, quota = outcome.view, outcome.quota
        if view is not None and self._requests.is_overdue(view):
            try:
                resolved, quota = await self._requests.read_resolved(uid, chat_id, view, quota)
            except RedisUnavailable:
                raise unavailable() from None
            view = resolved or view
        assert view is not None  # duplicate는 해시가 있을 때만 나온다
        return build_snapshot(chat_id, view, quota, window_ms=self._settings.quota_window_ms)

    def _rejection(self, outcome: AcceptOutcome) -> ApiProblem:
        code = REJECTIONS[outcome.code]
        if outcome.code != "quota_exhausted":
            return ApiProblem(code)
        resets_ms = outcome.quota.resets_at_ms(self._settings.quota_window_ms) or outcome.earliest_resv_ms
        if resets_ms is None:
            return ApiProblem(code, extensions={"resetsAt": None})
        return ApiProblem(
            code,
            headers={"Retry-After": str(ceil_seconds_until(resets_ms, self._requests.now_ms()))},
            extensions={"resetsAt": iso_ceil(resets_ms)},
        )

    # ── 대화 조회 GET ────────────────────────────────────────────
    async def fetch(
        self, uid: str, chat_id: str, watch_disconnect: Callable[[], Awaitable[asyncio.Event]]
    ) -> dict[str, Any] | None:
        """스냅샷 본문, 또는 연결이 끊겨 응답을 쓰지 않을 때 None."""
        try:
            view, quota, _ = await self._requests.read(uid, chat_id)
            if view is None:
                raise ApiProblem("recall-chat-not-found")
            if not view.in_progress:
                return self._snapshot(chat_id, view, quota)
            if self._requests.is_overdue(view):
                resolved, quota = await self._requests.read_resolved(uid, chat_id, view, quota)
                return self._snapshot_or_404(chat_id, resolved, quota)
        except RedisUnavailable:
            raise unavailable() from None
        if not self._waiter_slots.try_acquire():
            self._metrics.increment(m.POLL_OVERFLOW)
            return self._snapshot(chat_id, view, quota, overflow=True)
        try:
            disconnected = await watch_disconnect()
            until = self._requests.now_ms() + round(self._settings.poll_wait_s * 1000)
            if view.deadline_at_ms is not None:
                until = min(until, view.deadline_at_ms)  # 기한이 더 이르면 그때까지(ARCH §5)
            ended = await self._requests.wait_final(
                uid, chat_id, seq=view.last_seq, until_ms=until, disconnected=disconnected
            )
            if ended == "disconnected":
                return None
            resolved, quota = await self._requests.read_resolved(uid, chat_id)
            return self._snapshot_or_404(chat_id, resolved, quota)
        except RedisUnavailable:
            raise unavailable() from None
        finally:
            self._waiter_slots.release()

    def _snapshot(
        self, chat_id: str, view: ChatView, quota: QuotaCounts, *, overflow: bool = False
    ) -> dict[str, Any]:
        return build_snapshot(
            chat_id, view, quota, window_ms=self._settings.quota_window_ms, overflow=overflow
        )

    def _snapshot_or_404(self, chat_id: str, view: ChatView | None, quota: QuotaCounts) -> dict[str, Any]:
        if view is None:
            raise ApiProblem("recall-chat-not-found")
        return self._snapshot(chat_id, view, quota)


def _consume_exception(task: asyncio.Future[Any]) -> None:
    """요청이 취소돼 아무도 기다리지 않는 안쪽 태스크의 예외를 거둔다(경고 방지)."""
    if not task.cancelled():
        task.exception()
