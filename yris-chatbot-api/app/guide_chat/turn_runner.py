"""턴 실행(SPEC-FDH-12-chatbot-api §2 「턴 실행」 · 「죽은 턴과 종료」, ARCH §5.2 · LD-22 · LD-23 · LD-24).

접수가 턴 INSERT 뒤 `launch`로 요청과 분리된 태스크를 만든다 — 클라이언트 연결이 끊겨도 생성 · 저장 ·
차감을 끝까지 한다. 태스크는 이벤트 버퍼에만 쓴다.

동시 턴 자리가 없으면 태스크가 먼저 온 순서로 기다린다(대기열 — 인스턴스마다 따로). 대기 시간 상한을
넘기면 엔진을 돌리지 않고 `aborted`로 끝낸다. 턴 제한 시간은 자리를 얻은 뒤부터 센다.

태스크는 살아 있는 동안(대기 중 포함) 생존 키를 주기적으로 다시 쓴다. 생존 키가 없는 `streaming` 턴이
죽은 턴이고, 만난 쪽(다음 질문 · 재연결 · 스트림 전달)이 `aborted`로 바꾼다.

끝나는 순서: ① 턴 행 갱신(조건부 UPDATE) ② 회원은 쿼터 차감, 방문자는 단가 행 적기(`record_price`)와
비로그인 셈(`settle` — 정상 종료만)을 따로 시도 ③ 버퍼에 종료 이벤트.
- 정상: `evidence` → `usage` → `done`.
- 실패(`aborted`): `usage` → `error`. 문장을 0개 냈고 일시 오류면 재실행 한도 안에서 엔진을 처음부터
  다시 돌린다. 문장을 1개라도 냈으면 다시 돌리지 않는다 — 이미 보낸 문장과 이어지지 않는다.
- 버퍼 쓰기가 한 번 실패하면 그 턴은 버퍼에 더 쓰지 않고 정본 저장까지 간다(순번에 구멍을 내지 않는다 —
  클라이언트는 대화 로딩으로 읽는다).
"""

from __future__ import annotations

import asyncio
import logging
import time
from collections import deque
from collections.abc import Coroutine, Mapping
from contextlib import aclosing, suppress
from dataclasses import dataclass, field
from datetime import UTC, datetime
from http import HTTPStatus
from typing import Any

import psycopg
from redis.exceptions import RedisError

from app.guide_chat.conversation import RECENT_TURNS, Conversations, TurnRef
from app.guide_chat.ports import (
    AnswerEngine,
    Charged,
    EngineError,
    Final,
    HistoryTurn,
    IpKeys,
    QuotaPort,
    Requester,
    SummaryInput,
    Tokens,
    TurnInput,
    Usage,
    VisitorLimitPort,
)
from app.guide_chat.stream import TERMINAL, EventBuffer
from app.usage_event import emit

logger = logging.getLogger(__name__)

ALIVE_BEAT_S = 10  # 생존 키를 다시 쓰는 주기 — 수명(`stream.ALIVE_TTL_S`)의 1/3
FINISH_GRACE_S = 10  # 종료 유예 뒤 끊은 턴이 저장 · 차감 · 종료 이벤트를 마칠 시간

ERROR_PAYLOAD = {
    "type": "upstream-unavailable",
    "title": HTTPStatus.SERVICE_UNAVAILABLE.phrase,
    "detail": "답변을 끝내지 못했습니다. 잠시 뒤 다시 질문해 주세요.",
}
# 자리를 얻지 못하고 끝난 턴(대기 시간 상한 · 종료)
BUSY_PAYLOAD = {
    "type": "server-busy",
    "title": HTTPStatus.SERVICE_UNAVAILABLE.phrase,
    "detail": "질문이 많아 답변을 시작하지 못했습니다. 잠시 뒤 다시 질문해 주세요.",
}


@dataclass(frozen=True)
class TurnJob:
    ref: TurnRef
    requester: Requester  # 턴의 소유자
    anime_id: int
    episode_cut: int  # 실효 N
    lang: str
    question: str
    answer_basis: dict[str, int] | None  # 실효 N을 (시즌, 회차)로 푼 값 — `usage` 이벤트에 싣는다
    ip: IpKeys | None = None  # 방문자의 접속 IP 해시 — 턴 종료 셈이 쓴다
    # 접수 시점(단조 시계) — 응답 시간 두 칸의 기준. 람다는 시험이 이 모듈의 `time`을 바꿔 끼울 자리다.
    accepted_at: float = field(default_factory=lambda: time.monotonic())  # noqa: PLW0108
    display_offset: Mapping[int, int] = field(default_factory=dict)  # 접수 때 회차 축 표의 표시 번호 차이


def elapsed_ms(since: float) -> int:
    """`since`(단조 시계)부터 지금까지 — 밀리초."""
    return round((time.monotonic() - since) * 1000)


def iso(value: datetime | None) -> str | None:
    """와이어의 시각 — ISO-8601 UTC(`2026-09-11T03:12:00Z`)."""
    if value is None:
        return None
    return value.astimezone(UTC).isoformat(timespec="seconds").replace("+00:00", "Z")


def usage_payload(usage: Usage) -> dict[str, Any]:
    return {"remainingRatio": usage.remaining_ratio, "resetAt": iso(usage.reset_at)}


def answer_outcome(*, final: Final | None, timed_out: bool, gave_up: bool, save_failed: bool) -> str:
    """턴 종료 사건의 결과 — `done` · `aborted`(시간 · 자리 부족으로 끊김) · `error`(그 밖의 실패)."""
    if gave_up:
        return "aborted"
    if save_failed:
        return "error"
    if final is not None:
        return "done"
    return "aborted" if timed_out else "error"


def _answer_event(job: TurnJob, outcome: str) -> None:
    requester = job.requester
    emit("guide_chat", "answer", visitor=requester.mark, logged_in=not requester.is_visitor, outcome=outcome)


@dataclass
class _Outcome:
    """엔진 실행이 남긴 것 — 제한 시간에 끊겨도 그때까지의 문장 · 토큰이 남는다."""

    sentences: list[str] = field(default_factory=list)
    tokens: Tokens = field(default_factory=Tokens)
    final: Final | None = None
    failure: EngineError | None = None
    attempts: int = 0
    timed_out: bool = False  # 턴 제한 시간 · 종료 유예에 끊겼다
    first_sentence_ms: int | None = None  # 접수부터 첫 문장까지 — 재실행이 있어도 접수 시점부터 잰다


class _Writer:
    """턴 하나의 버퍼 쓰기 — `seq`를 매기고, 한 번 실패하면 그 뒤로는 쓰지 않는다."""

    def __init__(self, buffer: EventBuffer, turn_id: int) -> None:
        self._buffer = buffer
        self._turn_id = turn_id
        self._seq = 0
        self._ok = True
        self.closed = False  # 종료 이벤트를 썼다 — 이 뒤로는 생존 키 갱신이 버퍼 수명을 밀지 않는다

    async def write(self, event: str, payload: dict[str, Any]) -> None:
        if event in TERMINAL:
            self.closed = True
        if not self._ok:
            return
        self._seq += 1
        try:
            await self._buffer.append(self._turn_id, self._seq, event, payload)
        except (RedisError, OSError) as exc:
            self._ok = False
            logger.warning(
                "버퍼 쓰기 실패 — 정본 저장까지 간다",
                extra={"turn_id": self._turn_id, "error_class": type(exc).__name__},
            )


class TurnRunner:
    def __init__(
        self,
        *,
        conversations: Conversations,
        buffer: EventBuffer,
        quota: QuotaPort,
        visitor_limit: VisitorLimitPort,
        engine: AnswerEngine,
        time_limit_s: float,
        retry_max: int,
        max_turns: int,
        max_queued: int,
        queue_wait_s: float,
        shutdown_grace_s: float,
    ) -> None:
        self._conversations = conversations
        self._buffer = buffer
        self._quota = quota
        self._visitor_limit = visitor_limit
        self._engine = engine
        self.time_limit_s = time_limit_s
        self._retry_max = retry_max
        self._queue_wait_s = queue_wait_s
        self._shutdown_grace_s = shutdown_grace_s
        self._capacity = max_turns + max_queued  # 접수해 둘 수 있는 턴 — 실행 중 + 대기 중
        self._admitted = 0
        self._free = max_turns  # 빈 동시 턴 자리
        # 자리를 기다리는 턴 — 먼저 온 순서. 결과 True = 자리를 넘겨받음, False = 종료 중이라 포기
        self._waiters: deque[asyncio.Future[bool]] = deque()
        self._deadlines: dict[int, asyncio.Timeout] = {}  # 실행 중인 턴의 제한 시간
        self._tasks: set[asyncio.Task[None]] = set()
        self.closing = False

    # ── 용량 · 대기열 · 종료 ────────────────────────────────────

    def reserve(self) -> str | None:
        """접수 자리 하나. 돌려주는 것은 생존 키의 첫 값이다 — 자리를 바로 얻었으면 `running`, 줄을 서면
        `queued`. 종료 중이거나 대기열이 가득 찼으면 None(→ 503 `server-busy`)."""
        if self.closing or self._admitted >= self._capacity:
            return None
        self._admitted += 1
        if self._free == 0:  # 기다리는 턴이 있으면 빈 자리도 없다 — 자리는 빌 때 맨 앞에 넘어간다
            return "queued"
        self._free -= 1
        return "running"

    def release(self, state: str) -> None:
        """`reserve`가 준 자리를 돌려준다 — 실행 자리를 쥐고 있었으면 맨 앞에서 기다리는 턴에 넘긴다."""
        self._admitted -= 1
        if state != "running":
            return
        while self._waiters:
            waiter = self._waiters.popleft()
            if not waiter.done():
                waiter.set_result(True)
                return
        self._free += 1

    async def _wait_slot(self) -> bool:
        """실행 자리를 기다린다. 대기 시간 상한을 넘겼거나 종료 중이면 False."""
        waiter: asyncio.Future[bool] = asyncio.get_running_loop().create_future()
        self._waiters.append(waiter)
        try:
            async with asyncio.timeout(self._queue_wait_s):
                return await waiter
        except TimeoutError:
            if waiter.done() and not waiter.cancelled():
                return waiter.result()  # 시간 초과와 같은 순간에 자리가 넘어왔다 — 받은 자리를 쓴다
            with suppress(ValueError):
                self._waiters.remove(waiter)
            return False

    def launch(self, job: TurnJob, state: str) -> None:
        """예약한 자리를 넘겨받아 턴을 돌린다 — 요청은 기다리지 않는다."""
        self._spawn(self._run(job, state))

    def _spawn(self, coro: Coroutine[Any, Any, None]) -> None:
        task = asyncio.create_task(coro)
        self._tasks.add(task)
        task.add_done_callback(self._tasks.discard)

    async def wait_idle(self) -> None:
        while self._tasks:
            await asyncio.wait(self._tasks)

    async def _idle_within(self, seconds: float) -> bool:
        try:
            await asyncio.wait_for(self.wait_idle(), seconds)
        except TimeoutError:
            return False
        return True

    async def shutdown(self) -> None:
        """새 질문을 막고, 대기 중인 턴은 바로 끝내고, 실행 중인 턴(과 요약)은 종료 유예까지 기다린다.

        종료 유예 안에 못 끝난 턴은 제한 시간을 지금으로 당긴다 — 턴 제한 시간을 넘긴 턴과 같은 길로
        `aborted`가 된다(부분 답 저장 · 차감 · `error`).
        """
        self.closing = True
        while self._waiters:
            waiter = self._waiters.popleft()
            if not waiter.done():
                waiter.set_result(False)
        if await self._idle_within(self._shutdown_grace_s):
            return
        now = asyncio.get_running_loop().time()
        for deadline in self._deadlines.values():
            with suppress(RuntimeError):  # 막 끝난 제한 시간
                deadline.reschedule(now)
        if await self._idle_within(FINISH_GRACE_S):
            return
        # 남은 턴은 `streaming`으로 남고 생존 키가 만료된 뒤 죽은 턴 정리가 `aborted`로 바꾼다
        leftover = list(self._tasks)
        for task in leftover:
            task.cancel()
        await asyncio.gather(*leftover, return_exceptions=True)

    # ── 죽은 턴 ─────────────────────────────────────────────────

    async def abort_dead(self, owner: Requester) -> None:
        """그 요청자의 죽은 턴(생존 키가 없는 `streaming`)을 `aborted`로 바꾼다."""
        for turn_id in await self._conversations.streaming(owner):
            await self.abort_if_dead(turn_id)

    async def abort_if_dead(self, turn_id: int) -> None:
        """생존 키가 없으면 그 턴을 `aborted`로 — 버퍼에 남은 문장이 부분 답이다. 차감은 없다.

        이미 끝난 턴이면 아무것도 바꾸지 않는다. 생존 키를 읽지 못하면(Redis 오류) 판정하지 않는다.
        """
        try:
            if await self._buffer.alive(turn_id) is not None:
                return
            events = await self._buffer.events(turn_id)
        except (RedisError, OSError):
            return
        texts = [e["text"] for e in events or [] if e["event"] == "delta"]
        if not await self._conversations.finish(
            turn_id, status="aborted", result="aborted", answer="".join(texts)
        ):
            return
        logger.info("죽은 턴 정리", extra={"turn_id": turn_id, "sentences": len(texts)})
        if events is None or (events and events[-1]["event"] in TERMINAL):
            return  # 버퍼가 만료됐거나 이미 종료 이벤트가 있다
        seq = events[-1]["seq"] + 1 if events else 1
        with suppress(RedisError, OSError):
            await self._buffer.append(turn_id, seq, "error", ERROR_PAYLOAD)

    # ── 실행 ────────────────────────────────────────────────────

    async def _run(self, job: TurnJob, state: str) -> None:
        turn_id = job.ref.turn_id
        writer = _Writer(self._buffer, turn_id)

        async def beat() -> None:
            while True:
                await asyncio.sleep(ALIVE_BEAT_S)
                with suppress(RedisError, OSError):  # 못 써도 턴은 돈다
                    await self._buffer.beat(turn_id, state, extend=not writer.closed)

        beating = asyncio.create_task(beat())
        charged: Charged | None = None
        done = False
        try:
            if state == "queued" and await self._wait_slot():
                state = "running"
                with suppress(RedisError, OSError):
                    await self._buffer.beat(turn_id, state, extend=True)
            if state == "running":
                done, charged = await self._execute(job, writer)
            else:
                await self._give_up(job, writer)
        except Exception:
            logger.exception("턴 실행 중 예상 밖 오류", extra={"turn_id": turn_id})
        finally:
            beating.cancel()
            self.release(state)
            with suppress(RedisError, OSError):
                await self._buffer.drop_alive(turn_id)
        if done:
            self._spawn(self._summarize(job, charged))

    async def _give_up(self, job: TurnJob, writer: _Writer) -> None:
        """자리를 얻지 못한 턴 — 엔진을 돌리지 않고 `aborted`로 끝낸다. 차감은 없다."""
        turn_id = job.ref.turn_id
        try:
            saved = await self._conversations.finish(turn_id, status="aborted", result="aborted", answer="")
        except psycopg.Error as exc:
            # 턴은 `streaming`으로 남는다 — 생존 키를 지우므로 죽은 턴 정리가 나중에 `aborted`로 바꾼다.
            logger.error("턴 종료 저장 실패", extra={"turn_id": turn_id, "error_class": type(exc).__name__})
            saved = True
        if saved:
            await writer.write("error", BUSY_PAYLOAD)
        logger.info("자리를 얻지 못한 턴", extra={"turn_id": turn_id, "closing": self.closing})
        if saved:
            _answer_event(job, answer_outcome(final=None, timed_out=False, gave_up=True, save_failed=False))

    async def _execute(self, job: TurnJob, writer: _Writer) -> tuple[bool, Charged | None]:
        turn_id = job.ref.turn_id
        out = _Outcome()
        try:
            async with asyncio.timeout(self.time_limit_s) as deadline:
                self._deadlines[turn_id] = deadline
                await self._generate(job, writer, out)
        except TimeoutError:
            out.timed_out = True
            logger.warning(
                "턴 제한 시간 초과" if not self.closing else "종료 유예 안에 못 끝난 턴",
                extra={"turn_id": turn_id, "sentences": len(out.sentences)},
            )
        except Exception:
            logger.exception("턴 실패", extra={"turn_id": turn_id})
        finally:
            self._deadlines.pop(turn_id, None)
        return await self._finish(job, writer, out)

    async def _generate(self, job: TurnJob, writer: _Writer, out: _Outcome) -> None:
        """엔진을 돌려 문장을 버퍼에 쓴다. 문장 0개 + 일시 오류면 재실행 한도 안에서 처음부터 다시."""
        history = await self._conversations.history(job.requester, job.ref.conversation_id)
        turn = TurnInput(job.anime_id, job.episode_cut, job.lang, job.question, history, job.display_offset)
        while out.final is None:
            out.attempts += 1
            try:
                async with aclosing(self._engine.run(turn)) as items:
                    async for item in items:
                        if isinstance(item, Final):
                            out.final = item
                            break
                        if out.first_sentence_ms is None:
                            out.first_sentence_ms = elapsed_ms(job.accepted_at)
                        out.sentences.append(item.text)
                        await writer.write("delta", {"text": item.text})
                if out.final is None:  # 엔진이 `Final` 없이 끝났다
                    return
            except EngineError as exc:
                out.tokens += exc.tokens
                out.failure = exc
                if not exc.transient or out.sentences or out.attempts > self._retry_max:
                    return

    async def _finish(self, job: TurnJob, writer: _Writer, out: _Outcome) -> tuple[bool, Charged | None]:
        """① 턴 행 갱신 ② 차감 ③ 버퍼 종료 이벤트. 돌려주는 것은 (`done`으로 끝났는가, 차감 결과)."""
        turn_id, final, failure = job.ref.turn_id, out.final, out.failure
        answer = "".join(out.sentences)
        try:
            if final is not None:
                saved = await self._conversations.finish(
                    turn_id,
                    status="done",
                    result=final.result,
                    answer=answer,
                    evidence=final.evidence,
                    tokens=out.tokens + final.tokens,
                    model=final.model,
                    embedding_model=final.embedding_model,
                    prompt_version=final.prompt_version,
                    first_sentence_ms=out.first_sentence_ms,
                    duration_ms=elapsed_ms(job.accepted_at),
                )
            else:
                saved = await self._conversations.finish(
                    turn_id,
                    status="aborted",
                    result="aborted",
                    answer=answer,
                    tokens=out.tokens,
                    model=failure and failure.model,
                    embedding_model=failure and failure.embedding_model,
                    prompt_version=failure and failure.prompt_version,
                    first_sentence_ms=out.first_sentence_ms,  # 응답 시간은 정상 완료만 — 비워 둔다
                )
        except psycopg.Error as exc:
            # 턴은 `streaming`으로 남는다 — 생존 키를 지우므로 죽은 턴 정리가 나중에 `aborted`로 바꾼다.
            logger.error("턴 종료 저장 실패", extra={"turn_id": turn_id, "error_class": type(exc).__name__})
            await writer.write("error", ERROR_PAYLOAD)
            _answer_event(job, answer_outcome(final=None, timed_out=False, gave_up=False, save_failed=True))
            return False, None
        if not saved:  # 죽은 턴 정리가 먼저 끝냈다 — 종료 이벤트는 그쪽이 썼고 차감은 없다
            return False, None

        charged: Charged | None = None
        usage: dict[str, Any] | None = None
        if job.requester.is_visitor:
            usage = await self._settle_visitor(job, final)
        else:
            try:
                charged = await self._quota.charge(job.requester.id, turn_id)
                usage = usage_payload(charged.usage) | {"answerBasis": job.answer_basis}
            except Exception as exc:  # 턴은 그대로 둔다 — 사용자에게 유리한 쪽(SPEC §8)
                logger.error("차감 누락", extra={"turn_id": turn_id, "error_class": type(exc).__name__})

        if final is not None:
            await writer.write("evidence", {"items": final.evidence})
        if usage is not None:
            await writer.write("usage", usage)
        if final is not None:
            await writer.write("done", {"result": final.result})
        else:
            await writer.write("error", ERROR_PAYLOAD)
        logger.info(
            "턴 종료",
            extra={
                "turn_id": turn_id,
                "status": "done" if final is not None else "aborted",
                "sentences": len(out.sentences),
                "attempts": out.attempts,
            },
        )
        _answer_event(
            job, answer_outcome(final=final, timed_out=out.timed_out, gave_up=False, save_failed=False)
        )
        return final is not None, charged

    async def _settle_visitor(self, job: TurnJob, final: Final | None) -> dict[str, Any] | None:
        """방문자 턴 — 단가 행 적기와 셈을 따로 시도한다(하나가 실패해도 다른 하나는 한다). 차감은 없다.

        셈은 정상 종료만 — 가드 거절이면 `guard_refused`, 아니면 `answered`. 실패 턴(`aborted`)은 세지 않는다.
        돌려주는 것은 `usage` 이벤트(`{canAsk}`) — 셈을 못 했으면 None(이벤트 없이 끝낸다).
        """
        turn_id = job.ref.turn_id
        try:
            await self._quota.record_price(turn_id)
        except Exception as exc:
            logger.error("단가 행 적기 실패", extra={"turn_id": turn_id, "error_class": type(exc).__name__})
        if final is None or job.ip is None:
            return None
        outcome = "guard_refused" if final.guard_refused else "answered"
        try:
            return {"canAsk": await self._visitor_limit.settle(job.requester.id, job.ip, outcome)}
        except Exception as exc:  # 턴은 그대로 둔다
            logger.error("비로그인 셈 누락", extra={"turn_id": turn_id, "error_class": type(exc).__name__})
            return None

    # ── 롤링 요약(LD-7) ─────────────────────────────────────────

    async def _summarize(self, job: TurnJob, charged: Charged | None) -> None:
        """요약 밖 `done` 턴이 10개를 넘으면 초과분을 요약에 접는다. 실패하면 그대로 두고 다음 턴에 다시.

        요약 토큰은 그 턴 행에 더한다. 방문자 턴은 토큰만 더하고 차감하지 않는다(`record_price`도 다시 부르지
        않는다).
        """
        owner, conversation_id, turn_id = job.requester, job.ref.conversation_id, job.ref.turn_id
        try:
            summary, through, rows = await self._conversations.unsummarized(owner, conversation_id)
            excess = rows[:-RECENT_TURNS]
            if not excess:
                return
            result = await self._engine.summarize(
                SummaryInput(
                    job.anime_id,
                    job.episode_cut,
                    job.lang,
                    summary,
                    tuple(HistoryTurn(r["question"], r["answer"]) for r in excess),
                    job.display_offset,
                )
            )
            if not await self._conversations.save_summary(
                owner,
                conversation_id,
                summary=result.summary,
                through=excess[-1]["id"],
                previous_through=through,
                turn_id=turn_id,
                tokens=result.tokens,
            ):
                return
            if not owner.is_visitor:
                await self._quota.charge(owner.id, turn_id, charged.charged if charged else 0)
        except Exception as exc:
            logger.warning("요약 실패", extra={"turn_id": turn_id, "error_class": type(exc).__name__})
