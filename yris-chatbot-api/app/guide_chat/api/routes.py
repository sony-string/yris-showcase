"""라우터 5개(ARCH-FDH-12 §5.1).

모든 엔드포인트는 입력 검증보다 먼저 요청자를 판정한다(SPEC-FDH-12-visitor — 회원 AT 검증 · 방문자 번호 ·
회원이면 그 번호의 대화 옮기기). 401 · 400 `visitor-unidentified`면 DB · Redis · 엔진을 부르지 않는다.
방문자의 접속 IP 해시는 여기서 정해 넘긴다 — 정하지 못했으면 한도를 볼 때(접수 · 조회) 503이다.
리터럴 경로(`conversation` · `newChat`)를 먼저 등록한다.
"""

from __future__ import annotations

from collections.abc import AsyncIterator
from typing import TYPE_CHECKING

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse, StreamingResponse

from app.guide_chat.api.problems import ApiProblem
from app.guide_chat.api.validation import (
    MAX_BODY_BYTES,
    Message,
    parse_int,
    parse_limit,
    parse_message,
    parse_uuid,
)
from app.guide_chat.ports import IpKeys, Requester
from app.guide_chat.visitor import ip

if TYPE_CHECKING:
    from app.guide_chat.api.services import Services

router = APIRouter(prefix="/v1/chat")

_STREAM_HEADERS = {"Cache-Control": "no-store", "X-Accel-Buffering": "no"}


def _services(request: Request) -> Services:
    return request.app.state.guide_chat


async def _requester(request: Request) -> tuple[Requester, IpKeys | None]:
    """(요청자, 방문자면 접속 IP 해시 — 회원은 None)."""
    services = _services(request)
    requester = await services.identity.resolve(request)
    return requester, ip.resolve(request, services.ip_hash_key) if requester.is_visitor else None


async def _message(request: Request) -> Message:
    """본문을 상한까지만 읽어 검증한다."""
    declared = request.headers.get("content-length")
    if declared is not None and declared.isdigit() and int(declared) > MAX_BODY_BYTES:
        raise ApiProblem("invalid-request")
    body = bytearray()
    async for chunk in request.stream():
        body += chunk
        if len(body) > MAX_BODY_BYTES:
            raise ApiProblem("invalid-request")
    return parse_message(bytes(body))


def _query(request: Request, name: str) -> str | None:
    """쿼리 값 — 빈 값(`?cursor=`)은 없는 것으로 본다."""
    return request.query_params.get(name) or None


def _ndjson(lines: AsyncIterator[bytes]) -> StreamingResponse:
    return StreamingResponse(lines, media_type="application/x-ndjson; charset=utf-8", headers=_STREAM_HEADERS)


@router.get("/conversation/{animeId}")
async def list_conversations(request: Request, animeId: str) -> JSONResponse:
    requester, keys = await _requester(request)
    anime_id = parse_int(animeId, minimum=1)
    cursor = _query(request, "cursor")
    body = await _services(request).intake.list_conversations(
        requester,
        keys,
        anime_id,
        None if cursor is None else parse_uuid(cursor),
        parse_limit(_query(request, "limit")),
    )
    return JSONResponse(body)


@router.post("/newChat/{animeId}/send")
async def new_chat(request: Request, animeId: str) -> StreamingResponse:
    requester, keys = await _requester(request)
    anime_id = parse_int(animeId, minimum=1)
    intake = _services(request).intake
    ref = await intake.new_chat(requester, keys, anime_id, await _message(request))
    return _ndjson(intake.stream(ref))


@router.get("/{conversationId}")
async def load_conversation(request: Request, conversationId: str) -> JSONResponse:
    requester, keys = await _requester(request)
    conversation_id = parse_uuid(conversationId)
    cursor = _query(request, "cursor")
    body = await _services(request).intake.load_conversation(
        requester,
        keys,
        conversation_id,
        None if cursor is None else parse_int(cursor, minimum=1),
        parse_limit(_query(request, "limit")),
    )
    return JSONResponse(body)


@router.post("/{conversationId}/send")
async def send(request: Request, conversationId: str) -> StreamingResponse:
    requester, keys = await _requester(request)
    conversation_id = parse_uuid(conversationId)
    intake = _services(request).intake
    ref = await intake.send(requester, keys, conversation_id, await _message(request))
    return _ndjson(intake.stream(ref))


@router.get("/{conversationId}/turns/{turnId}/stream")
async def reconnect(request: Request, conversationId: str, turnId: str) -> StreamingResponse:
    requester, _ = await _requester(request)
    conversation_id = parse_uuid(conversationId)
    turn_id = parse_int(turnId, minimum=1)
    after = parse_int(_query(request, "after"), minimum=0, default=0)
    intake = _services(request).intake
    ref = await intake.reconnect(requester, conversation_id, turn_id)
    return _ndjson(intake.stream(ref, after))
