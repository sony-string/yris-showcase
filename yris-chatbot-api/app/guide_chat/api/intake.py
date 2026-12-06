"""접수 · 조회 흐름(SPEC-FDH-12-chatbot-api §2 — 대화 목록과 로딩 · 질문 접수 · 스트림 전달과 재연결).

질문 접수는 아래 순서로 검사하고, 하나라도 실패하면 스트림을 열지 않고 ProblemDetail로 끝낸다.
  1. 본문 형식 · 질문 길이(라우터가 `validation`으로 끝낸다)
  2. 같은 (소유자, `requestId`) 턴이 있으면 새로 만들지 않고 그 턴의 스트림을 준다
  3. `send`: 대화 소유(방문자는 8의 INSERT까지 대화 행을 `FOR SHARE`로 다시 잡는다) / `newChat`: 작품 실존
  4. `basis` 실존
  5. 종료 중이거나 대기열이 가득 참
  6. 그 소유자의 죽은 턴 정리
  7. 회원: 쿼터 포트 확인 / 방문자: 비로그인 한도 포트 `admit`
  8. 턴 INSERT(`newChat`은 대화 행과 한 트랜잭션) — 커밋 직전에 버퍼와 생존 키를 만든다
`send` · `newChat` · 재연결의 응답은 모두 같은 경로(`stream`)다 — `start` 한 줄 뒤 버퍼를 읽고, 새 이벤트가
없는 동안에는 생존 키를 읽어 진행 신호(`progress`)를 끼워 넣는다.
"""

from __future__ import annotations

import json
import logging
from collections.abc import AsyncIterator
from typing import Any

import psycopg
from redis.exceptions import RedisError

from app.guide_chat.api.problems import ApiProblem
from app.guide_chat.api.validation import Message
from app.guide_chat.conversation import (
    ConversationBusy,
    ConversationGone,
    Conversations,
    CursorInvalid,
    Row,
    TurnRef,
)
from app.guide_chat.episode_axis import (
    AnimeNotFound,
    AxisTable,
    AxisUnavailable,
    EpisodeAxis,
    EpisodeNotFound,
)
from app.guide_chat.ports import (
    IpKeys,
    QuotaExhausted,
    QuotaPort,
    QuotaUnavailable,
    Requester,
    VisitorLimitPort,
    VisitorLimitReached,
)
from app.guide_chat.stream import EventBuffer
from app.guide_chat.turn_runner import TurnJob, TurnRunner, iso, usage_payload
from app.usage_event import emit

logger = logging.getLogger(__name__)

# 새 이벤트가 없을 때 진행 신호를 내는 주기 — FE 무이벤트 한도(30초) · ALB 유휴 시간(60초)보다 짧게(LD-11)
PROGRESS_EVERY_S = 10


def _line(event: dict[str, Any]) -> bytes:
    return (json.dumps(event, ensure_ascii=False) + "\n").encode()


def _ip(ip: IpKeys | None) -> IpKeys:
    """방문자의 한도는 접속 IP 없이 볼 수 없다 — 정하지 못했으면 503(fail-closed, LD-28)."""
    if ip is None:
        raise QuotaUnavailable
    return ip


def _event(requester: Requester, category: str, **fields: Any) -> None:
    emit("guide_chat", category, visitor=requester.mark, logged_in=not requester.is_visitor, **fields)


def _conversation(row: Row, table: AxisTable) -> dict[str, Any]:
    return {
        "conversationId": str(row["id"]),
        "animeId": row["anime_id"],
        "title": row["title"],
        "answerBasis": table.locate(row["cut"]),
        "lastTurnAt": iso(row["last_turn_at"]),
    }


class Intake:
    def __init__(
        self,
        *,
        conversations: Conversations,
        axis: EpisodeAxis,
        buffer: EventBuffer,
        quota: QuotaPort,
        visitor_limit: VisitorLimitPort,
        runner: TurnRunner,
    ) -> None:
        self._conversations = conversations
        self._axis = axis
        self._buffer = buffer
        self._quota = quota
        self._visitor_limit = visitor_limit
        self._runner = runner

    # ── 회차 축 · 쿼터 오류 → ProblemDetail ─────────────────────

    async def _table(self, anime_id: int) -> AxisTable:
        try:
            return await self._axis.table(anime_id)
        except AnimeNotFound:
            raise ApiProblem("anime-not-found") from None
        except AxisUnavailable:
            raise ApiProblem("upstream-unavailable") from None

    async def _absolute(self, anime_id: int, msg: Message) -> int:
        try:
            return await self._axis.absolute(anime_id, msg.season, msg.episode)
        except AnimeNotFound:
            raise ApiProblem("anime-not-found") from None
        except AxisUnavailable:
            raise ApiProblem("upstream-unavailable") from None
        except EpisodeNotFound:
            raise ApiProblem("episode-not-found") from None

    async def _usage(self, requester: Requester, ip: IpKeys | None) -> dict[str, Any]:
        """읽기 전용 — 쿼터도 한도 창도 열지 않는다. 방문자는 `{canAsk}` 하나다(남은 횟수 · 시각 없음)."""
        try:
            if not requester.is_visitor:
                return usage_payload(await self._quota.snapshot(requester.id))
            return {"canAsk": await self._visitor_limit.snapshot(requester.id, _ip(ip))}
        except QuotaUnavailable:
            raise ApiProblem("quota-unavailable") from None

    async def _admit(self, requester: Requester, ip: IpKeys | None, anime_id: int) -> None:
        try:
            if requester.is_visitor:
                await self._visitor_limit.admit(requester.id, _ip(ip))
            else:
                await self._quota.admit(requester.id)
        except QuotaExhausted as exc:
            _event(requester, "ask_rejected", anime_id=anime_id, outcome="quota_exhausted")
            raise ApiProblem("quota-exhausted", resetAt=iso(exc.reset_at)) from None
        except VisitorLimitReached:
            _event(requester, "ask_rejected", anime_id=anime_id, outcome="visitor_limit")
            raise ApiProblem("visitor-limit-reached") from None
        except QuotaUnavailable:
            raise ApiProblem("quota-unavailable") from None

    # ── 목록 · 로딩 ─────────────────────────────────────────────

    async def list_conversations(
        self, requester: Requester, ip: IpKeys | None, anime_id: int, cursor: str | None, limit: int
    ) -> dict[str, Any]:
        try:
            rows, more = await self._conversations.page(requester, anime_id, cursor, limit)
        except CursorInvalid:
            raise ApiProblem("cursor-invalid") from None
        table = await self._table(anime_id) if rows else None
        body: dict[str, Any] = {
            "conversations": [_conversation(row, table) for row in rows],
            "nextCursor": str(rows[-1]["id"]) if more else None,
        }
        if requester.is_visitor:  # 대화가 없는 첫 방문에도 입력 가능 여부를 안다
            body["usage"] = await self._usage(requester, ip)
        if cursor is None:  # 다음 쪽 읽기는 같은 열기다
            _event(requester, "open", anime_id=anime_id)
        return body

    async def load_conversation(
        self, requester: Requester, ip: IpKeys | None, conversation_id: str, cursor: int | None, limit: int
    ) -> dict[str, Any]:
        conversation = await self._conversations.get(requester, conversation_id)
        if conversation is None:
            raise ApiProblem("conversation-not-found")
        try:
            rows, more = await self._conversations.turns(requester, conversation_id, cursor, limit)
        except CursorInvalid:
            raise ApiProblem("cursor-invalid") from None
        table = await self._table(conversation["anime_id"])
        usage = await self._usage(requester, ip)
        body = {
            "conversation": _conversation(conversation, table),
            "turns": [
                {
                    "turnId": row["id"],
                    "question": row["question"],
                    "answer": row["answer"],
                    "evidence": row["evidence"],
                    "result": row["result"],
                    "status": row["status"],
                    "answerBasis": table.locate(row["episode_cut_answer"]),
                    "createdAt": iso(row["created_at"]),
                }
                for row in rows
            ],
            "nextCursor": rows[0]["id"] if more else None,
            "usage": usage,
        }
        if cursor is None:
            _event(requester, "open", anime_id=conversation["anime_id"])
        return body

    # ── 질문 접수 ───────────────────────────────────────────────

    async def send(
        self, requester: Requester, ip: IpKeys | None, conversation_id: str, msg: Message
    ) -> TurnRef:
        existing = await self._resent(requester, msg.request_id)
        if existing is not None:
            return existing
        conversation = await self._conversations.get(requester, conversation_id)
        if conversation is None:
            raise ApiProblem("conversation-not-found")
        return await self._accept(requester, ip, conversation_id, conversation["anime_id"], msg)

    async def new_chat(self, requester: Requester, ip: IpKeys | None, anime_id: int, msg: Message) -> TurnRef:
        existing = await self._resent(requester, msg.request_id)
        if existing is not None:
            return existing
        return await self._accept(requester, ip, None, anime_id, msg)  # 작품 실존은 회차 축 적재가 가른다

    async def _resent(self, requester: Requester, request_id: str) -> TurnRef | None:
        """같은 `requestId`의 턴 — 본문 · 경로를 비교하지 않는다. 그 턴이 죽은 턴이면 여기서 정리된다."""
        existing = await self._conversations.find_by_request(requester, request_id)
        if existing is not None:
            await self._runner.abort_dead(requester)
        return existing

    async def _accept(
        self,
        requester: Requester,
        ip: IpKeys | None,
        conversation_id: str | None,
        anime_id: int,
        msg: Message,
    ) -> TurnRef:
        basis_n = await self._absolute(anime_id, msg)
        table = await self._table(anime_id)  # 방금 읽은 표 — `usage`의 `answerBasis`를 풀 때 쓴다
        state = self._runner.reserve()
        if state is None:
            raise ApiProblem("server-busy")
        try:
            await self._runner.abort_dead(requester)
            await self._admit(requester, ip, anime_id)
            try:
                ref, cut = await self._conversations.add_turn(
                    requester,
                    conversation_id=conversation_id,
                    anime_id=anime_id,
                    question=msg.question,
                    lang=msg.lang,
                    cut=basis_n,
                    kind=msg.kind,
                    request_id=msg.request_id,
                    before_commit=lambda turn_id: self._buffer.open(turn_id, state),
                )
            except ConversationBusy:
                raise ApiProblem("conversation-busy") from None
            except ConversationGone:
                raise ApiProblem("conversation-not-found") from None
            except (RedisError, OSError) as exc:
                # 생존 키 없이 커밋하면 그 턴이 곧바로 죽은 턴으로 보인다 — INSERT를 되돌리고 받지 않는다.
                logger.warning("버퍼 · 생존 키 열기 실패", extra={"error_class": type(exc).__name__})
                raise ApiProblem("quota-unavailable") from None
        except BaseException:
            self._runner.release(state)
            raise
        if cut is None:  # 같은 `requestId`의 동시 재전송 — 먼저 들어간 턴의 스트림을 준다
            self._runner.release(state)
            return ref
        self._runner.launch(
            TurnJob(
                ref,
                requester,
                anime_id,
                cut,
                msg.lang,
                msg.question,
                table.locate(cut),
                ip,
                display_offset=table.display_offset,
            ),
            state,
        )
        _event(requester, "ask", anime_id=anime_id)
        return ref

    # ── 스트림 ──────────────────────────────────────────────────

    async def reconnect(self, requester: Requester, conversation_id: str, turn_id: int) -> TurnRef:
        if await self._conversations.get(requester, conversation_id) is None:
            raise ApiProblem("conversation-not-found")
        if not await self._conversations.has_turn(requester, conversation_id, turn_id):
            raise ApiProblem("turn-not-found")
        await self._runner.abort_dead(requester)
        return TurnRef(conversation_id, turn_id)

    async def stream(self, ref: TurnRef, after: int = 0) -> AsyncIterator[bytes]:
        """`start` 한 줄 뒤 버퍼를 `after` 다음부터 — `done` · `error`에서 닫는다.

        새 이벤트가 없는 동안에는 생존 키를 읽어 진행 신호를 낸다(버퍼에 쓰지 않는다). 생존 키가 없으면
        죽은 턴으로 정리하고 계속 읽다가, 다음에도 없으면 닫는다 — 버퍼 쓰기가 실패한 턴은 종료 이벤트가
        오지 않는다.
        """
        turn_id = ref.turn_id
        yield _line({"event": "start", "conversationId": ref.conversation_id, "turnId": turn_id})
        try:
            if await self._buffer.alive(turn_id) == "queued":
                yield _line({"event": "progress", "state": "queued"})
            gone = False
            async for event in self._buffer.read(turn_id, after, PROGRESS_EVERY_S):
                if event is not None:
                    yield _line(event)
                    continue
                state = await self._buffer.alive(turn_id)
                if state is not None:
                    gone = False
                    yield _line({"event": "progress", "state": state})
                elif gone:
                    return
                else:
                    gone = True
                    await self._runner.abort_if_dead(turn_id)
        except psycopg.Error as exc:
            logger.warning("죽은 턴 정리 실패", extra={"turn_id": turn_id, "error_class": type(exc).__name__})
        except (RedisError, OSError) as exc:
            # 닫기만 한다 — 클라이언트는 재연결하거나 대화를 로딩한다.
            logger.warning(
                "버퍼 읽기 실패", extra={"turn_id": ref.turn_id, "error_class": type(exc).__name__}
            )
