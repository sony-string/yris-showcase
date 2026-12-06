"""라우터(ARCH §5) — 엔드포인트 3개와 `/health`.

모든 엔드포인트는 입력 검증보다 먼저 AT를 검증한다(SPEC §2.1 1). 401이면 Redis·엔진을 부르지
않는다(PRD EV-22). FastAPI 본문 자동 파싱은 쓰지 않는다 — 검증 순서와 400 형식을 직접 정한다.
"""

from __future__ import annotations

import asyncio
from typing import Any

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse, Response

from app.episode_recall.api.problems import invalid_request, unauthenticated, unavailable
from app.episode_recall.api.services import Services
from app.episode_recall.api.validation import MAX_BODY_BYTES, parse_chat_id, parse_message
from app.episode_recall.store import RedisUnavailable
from app.usage_event import visitor_from

router = APIRouter()

CLIENT_CLOSED = 499  # 응답을 쓰지 않음(연결 끊김) — 지표·로그 표시용


def _services(request: Request) -> Services:
    return request.app.state.services


def _authenticate(request: Request, services: Services) -> str:
    uid = services.verifier.uid_from_header(request.headers.get("authorization"))
    if uid is None:
        raise unauthenticated()
    return uid


async def _read_body(request: Request) -> bytes:
    declared = request.headers.get("content-length")
    if declared is not None and declared.isdigit() and int(declared) > MAX_BODY_BYTES:
        raise invalid_request()
    body = bytearray()
    async for chunk in request.stream():
        body += chunk
        if len(body) > MAX_BODY_BYTES:
            raise invalid_request()
    return bytes(body)


@router.get("/health")
async def health() -> dict[str, str]:
    return {"status": "ok"}


@router.get("/v1/episode-recall/quota")
async def get_quota(request: Request) -> JSONResponse:
    services = _services(request)
    uid = _authenticate(request, services)
    try:
        body = await services.conversation.quota_body(uid)
    except RedisUnavailable:
        raise unavailable() from None
    return JSONResponse(body)


@router.post("/v1/episode-recall/chats/{chatId}/messages")
async def post_message(request: Request, chatId: str) -> JSONResponse:
    services = _services(request)
    uid = _authenticate(request, services)
    chat_id = parse_chat_id(chatId)
    msg = parse_message(await _read_body(request))
    visitor = visitor_from(request, frozenset(services.settings.cors_allowed_origins))
    return await services.intake.submit(uid, chat_id, msg, visitor=visitor)


class _DisconnectWatch:
    """대기 중 연결 끊김 감지 — 대기에 들어갈 때만 `receive`를 지켜본다(SPEC §2.5 2)."""

    def __init__(self, request: Request) -> None:
        self._request = request
        self._task: asyncio.Task[Any] | None = None
        self.event = asyncio.Event()

    async def start(self) -> asyncio.Event:
        if self._task is None:
            self._task = asyncio.create_task(self._watch())
        return self.event

    async def _watch(self) -> None:
        while True:
            message = await self._request.receive()
            if message["type"] == "http.disconnect":
                self.event.set()
                return

    def stop(self) -> None:
        if self._task is not None:
            self._task.cancel()


@router.get("/v1/episode-recall/chats/{chatId}")
async def get_chat(request: Request, chatId: str) -> Response:
    services = _services(request)
    uid = _authenticate(request, services)
    chat_id = parse_chat_id(chatId)
    watch = _DisconnectWatch(request)
    try:
        body = await services.intake.fetch(uid, chat_id, watch.start)
    finally:
        watch.stop()
    if body is None:
        return Response(status_code=CLIENT_CLOSED)
    return JSONResponse(body)
