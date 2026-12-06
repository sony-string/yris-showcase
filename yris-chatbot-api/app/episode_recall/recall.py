"""작업 실행(ARCH §3 `recall`, SPEC §2.4·§2.7·§2.10, LD-18·LD-20).

접수 POST가 `accept` 등록 뒤 `launch`로 독립 태스크를 만든다(요청은 기다리지 않음). 태스크 참조는
인스턴스 set에 보관하고 끝나면 빼며 남은 예외를 기록한다. 작업 슬롯은 작업이 끝날 때 돌려준다.

작업 순서: `start`(queued→running, 거절이면 엔진 없이 끝) → 엔진(기한은 엔진 호출에만) → 결과 모양
검사·매핑 → `settle`(연결 오류·시간 초과면 0.2·0.5초 뒤 최대 2회, 기한 전까지) → 실패면 `fail`.
어떤 최종 전이도 부르지 않고 빠져나가면 `finally`가 `fail`을 1회 부른다(`start` 거절이면 부르지 않음).
최종 뒤 트레이스를 후처리 태스크로 반출한다.
"""

from __future__ import annotations

import asyncio
import contextlib
import logging
from collections.abc import Callable, Coroutine
from dataclasses import dataclass
from typing import Any

from app.episode_recall.api.slots import Slots
from app.episode_recall.engine_port import CorpusUnavailable, RecallEngine, RecallInput, RecallOutcome
from app.episode_recall.obs import metrics as m
from app.episode_recall.obs.metrics import Metrics
from app.episode_recall.request import RequestService
from app.episode_recall.settings import TURN_LIMIT
from app.episode_recall.store import RedisUnavailable
from app.episode_recall.trace import LangfuseExporter, MemoryTraceRecorder, TraceRecord
from app.usage_event import NO_VISITOR, Visitor, emit

logger = logging.getLogger(__name__)

ERR_UPSTREAM = "recall-upstream-failed"
ERR_UNSUPPORTED = "recall-unsupported"
MAX_CANDIDATES = 3
SETTLE_RETRY_DELAYS_S = (0.2, 0.5)


class OutcomeShapeError(Exception):
    """엔진 결과가 SPEC §3.5 모양 검사를 어김."""


def check_outcome(outcome: Any) -> RecallOutcome:
    """후보 3개 이하·중복 없음·`off_topic`이면 0개·시즌·회차 1 이상(SPEC §3.5)."""
    if not isinstance(outcome, RecallOutcome) or outcome.topic not in ("related", "off_topic"):
        raise OutcomeShapeError
    candidates = outcome.candidates
    if not isinstance(candidates, list) or len(candidates) > MAX_CANDIDATES:
        raise OutcomeShapeError
    if outcome.topic == "off_topic" and candidates:
        raise OutcomeShapeError
    seen: set[tuple[int, int]] = set()
    for pair in candidates:
        if not isinstance(pair, tuple) or len(pair) != 2:
            raise OutcomeShapeError
        season, episode = pair
        for number in (season, episode):
            if isinstance(number, bool) or not isinstance(number, int) or number < 1:
                raise OutcomeShapeError
        if pair in seen:
            raise OutcomeShapeError
        seen.add(pair)
    return outcome


def finder_outcome(trace_status: str, result_status: str | None, fail_code: str | None) -> str:
    """답 확정 사건의 결과 — 성공이면 결과 상태 그대로, 실패면 미지원 · 오류, 그 밖은 시간 초과.

    성공인데 결과가 없으면(`fail` 거절 뒤 확인했더니 이미 성공) 이 작업은 답을 모른다 — 오류로 적는다.
    """
    if trace_status == "succeeded":
        return result_status or "error"
    if trace_status == "failed":
        return "unsupported" if fail_code == ERR_UNSUPPORTED else "error"
    return "timed_out"


def map_outcome(outcome: RecallOutcome, turn: int) -> dict[str, Any]:
    """엔진 결과 → `last.result`(SPEC §3.3 결과 매핑 표)."""
    if outcome.topic == "off_topic":
        status = "off_topic"
    elif outcome.candidates:
        status = "candidates"
    elif turn < TURN_LIMIT:
        status = "need_more"
    else:
        status = "exhausted"
    return {
        "status": status,
        "candidates": [{"seasonNumber": s, "episodeNumber": e} for s, e in outcome.candidates],
        "canSubmit": turn < TURN_LIMIT,
        "turn": turn,
    }


@dataclass(frozen=True)
class JobContext:
    uid: str
    chat_id: str
    seq: int
    trace_id: str
    anime_id: int
    lang: str
    text: str
    utterances: list[str]
    turn: int
    accepted_at_ms: int
    deadline_at_ms: int
    visitor: Visitor = NO_VISITOR  # 이용 사건 줄의 방문자 칸


class TaskRegistry:
    """작업·후처리 태스크를 인스턴스 set에 보관한다 — 참조가 없으면 GC가 실행 중 태스크를 거둘 수 있다."""

    def __init__(self, metrics: Metrics) -> None:
        self.jobs: set[asyncio.Task[Any]] = set()
        self.posts: set[asyncio.Task[Any]] = set()
        self._metrics = metrics

    def _track(
        self, bucket: set[asyncio.Task[Any]], coro: Coroutine[Any, Any, Any], name: str
    ) -> asyncio.Task[Any]:
        task = asyncio.create_task(coro, name=name)
        bucket.add(task)
        task.add_done_callback(lambda t: self._done(bucket, t))
        return task

    def _done(self, bucket: set[asyncio.Task[Any]], task: asyncio.Task[Any]) -> None:
        bucket.discard(task)
        if task.cancelled():
            return
        exc = task.exception()
        if exc is not None:
            self._metrics.increment(m.JOB_CRASHED)
            logger.error("태스크가 예외로 끝남", exc_info=exc, extra={"task": task.get_name()})

    def spawn_job(self, coro: Coroutine[Any, Any, Any]) -> asyncio.Task[Any]:
        return self._track(self.jobs, coro, "recall-job")

    def spawn_post(self, coro: Coroutine[Any, Any, Any]) -> asyncio.Task[Any]:
        return self._track(self.posts, coro, "recall-post")


class RecallRunner:
    def __init__(
        self,
        *,
        requests: RequestService,
        engine: RecallEngine,
        exporter: LangfuseExporter,
        tasks: TaskRegistry,
        slots: Slots,
        metrics: Metrics,
        sleep: Callable[[float], Coroutine[Any, Any, None]] = asyncio.sleep,
    ) -> None:
        self._requests = requests
        self._engine = engine
        self._exporter = exporter
        self._tasks = tasks
        self._slots = slots
        self._metrics = metrics
        self._sleep = sleep

    @property
    def tasks(self) -> TaskRegistry:
        return self._tasks

    def launch(self, ctx: JobContext) -> asyncio.Task[Any]:
        """작업 태스크 생성. 슬롯 반환 책임이 작업으로 넘어간다."""
        return self._tasks.spawn_job(self._run(ctx))

    async def _run(self, ctx: JobContext) -> None:
        try:
            await self._execute(ctx)
        finally:
            self._slots.release()

    async def _execute(self, ctx: JobContext) -> None:
        tracer = MemoryTraceRecorder(self._metrics)
        start_rejected = False
        final_called = False
        trace_status: str | None = None
        result_status: str | None = None
        fail_code: str | None = None  # `fail`에 넘긴 코드 — 답 확정 사건이 미지원 · 오류를 가른다
        try:
            try:
                started = await self._requests.start(ctx.uid, ctx.chat_id, ctx.seq, ctx.trace_id)
            except RedisUnavailable:
                started = None  # 모름 — finally의 `fail`이 queued·running 모두 받는다
            if started is False:
                start_rejected = True
                logger.info("시작 거절 — 엔진 없이 끝냄", extra={"seq": ctx.seq})
                return
            if started is None:
                return
            inp = RecallInput(
                anime_id=ctx.anime_id,
                lang=ctx.lang,  # type: ignore[arg-type]
                text=ctx.text,
                utterances=list(ctx.utterances),
                turn=ctx.turn,
                deadline_at=ctx.deadline_at_ms,
            )
            outcome_or_code = await self._call_engine(inp, tracer, ctx)
            if outcome_or_code == "timed_out":
                final_called = True
                trace_status = await self._expire_by_job(ctx)
                return
            if isinstance(outcome_or_code, str):
                final_called = True
                fail_code = outcome_or_code
                trace_status = await self._fail(ctx, outcome_or_code)
                return
            result = map_outcome(outcome_or_code, ctx.turn)
            result_status = result["status"]
            final_called = True
            fail_code = ERR_UPSTREAM  # 정산이 끝내 실패하면 `_settle`이 이 코드로 `fail`한다
            trace_status = await self._settle(ctx, result, related=outcome_or_code.topic == "related")
        except asyncio.CancelledError:
            logger.warning("작업 취소됨(종료 대기 초과)", extra={"seq": ctx.seq})
            raise
        except Exception as exc:
            self._metrics.increment(m.JOB_CRASHED)
            logger.error("작업 중 예상 밖 예외", exc_info=exc, extra={"seq": ctx.seq})
        finally:
            if not start_rejected and not final_called:
                fail_code = ERR_UPSTREAM
                trace_status = await self._fail(ctx, ERR_UPSTREAM)
            if not start_rejected:
                status = trace_status or "timed_out"
                self._export(ctx, tracer, status)
                emit(
                    "episode_finder",
                    "answer",
                    visitor=ctx.visitor,
                    logged_in=True,
                    outcome=finder_outcome(status, result_status, fail_code),
                    turn=ctx.turn,
                )

    async def _call_engine(
        self, inp: RecallInput, tracer: MemoryTraceRecorder, ctx: JobContext
    ) -> RecallOutcome | str:
        """엔진 호출. 결과 또는 `timed_out`·오류 코드 문자열. 기한은 엔진 호출에만 건다(SPEC §2.4 9)."""
        loop = asyncio.get_running_loop()
        remaining_s = (ctx.deadline_at_ms - self._requests.now_ms()) / 1000
        cm = asyncio.timeout_at(loop.time() + max(0.0, remaining_s))
        try:
            async with cm:
                outcome = await self._engine.run(inp, tracer)
        except TimeoutError:
            if cm.expired():
                return "timed_out"
            logger.warning("엔진 실패", extra={"error_class": "TimeoutError"})
            return ERR_UPSTREAM
        except CorpusUnavailable:
            return ERR_UNSUPPORTED
        except asyncio.CancelledError:
            raise
        except Exception as exc:
            # 엔진·외부 호출 예외는 클래스 이름만(SPEC §2.8 3).
            logger.warning("엔진 실패", extra={"error_class": type(exc).__name__})
            return ERR_UPSTREAM
        try:
            return check_outcome(outcome)
        except OutcomeShapeError:
            logger.warning("엔진 결과 모양 위반", extra={"reason": "shape"})
            return ERR_UPSTREAM

    async def _settle(self, ctx: JobContext, result: dict[str, Any], *, related: bool) -> str:
        """정산. 연결 오류·시간 초과면 기한 전까지 0.2·0.5초 뒤 최대 2회 다시(SPEC §2.4 6~7).

        재시도가 `already`(같은 traceId로 이미 succeeded — 앞선 시도가 반영됐으나 응답 유실)를 받으면
        성공으로 본다. 끝내 실패하면 `fail`을 부른다.
        """
        retries = 0
        while True:
            try:
                code = await self._requests.settle(
                    ctx.uid,
                    ctx.chat_id,
                    seq=ctx.seq,
                    trace_id=ctx.trace_id,
                    result=result,
                    turn=ctx.turn,
                    related=related,
                    text=ctx.text,
                    now_ms=self._requests.now_ms(),
                )
            except RedisUnavailable as exc:
                if retries > 0:
                    self._metrics.increment(m.SETTLE_RETRY, {"outcome": "error"})
                if (
                    not exc.retryable
                    or retries >= len(SETTLE_RETRY_DELAYS_S)
                    or self._requests.now_ms() >= ctx.deadline_at_ms
                ):
                    return await self._fail(ctx, ERR_UPSTREAM)
                await self._sleep(SETTLE_RETRY_DELAYS_S[retries])
                retries += 1
                if self._requests.now_ms() >= ctx.deadline_at_ms:
                    self._metrics.increment(m.SETTLE_RETRY, {"outcome": "deadline"})
                    return await self._fail(ctx, ERR_UPSTREAM)
                continue
            if retries > 0:
                self._metrics.increment(m.SETTLE_RETRY, {"outcome": code})
            if code in ("ok", "already"):
                self._requests.mark_succeeded(ctx.accepted_at_ms)
                return "succeeded"
            # rejected: 조회가 이미 timed_out을 확정했거나 세대가 바뀜 — 늦은 결과는 버린다.
            return "timed_out"

    async def _fail(self, ctx: JobContext, code: str) -> str:
        try:
            ok = await self._requests.fail(
                ctx.uid,
                ctx.chat_id,
                seq=ctx.seq,
                trace_id=ctx.trace_id,
                code=code,
                accepted_at_ms=ctx.accepted_at_ms,
            )
        except RedisUnavailable:
            # 레코드는 진행으로 남고 조회가 기한 뒤 timed_out으로 정리한다(SPEC §8).
            return "timed_out"
        if ok:
            return "failed"
        return await self._status_after_rejection(ctx)

    async def _expire_by_job(self, ctx: JobContext) -> str:
        with contextlib.suppress(RedisUnavailable):
            await self._requests.expire_job(
                ctx.uid, ctx.chat_id, seq=ctx.seq, trace_id=ctx.trace_id, accepted_at_ms=ctx.accepted_at_ms
            )
        return "timed_out"

    async def _status_after_rejection(self, ctx: JobContext) -> str:
        """`fail` 거절 → HGET으로 확인해 `succeeded`면 성공, 그 밖은 `timed_out`(SPEC §2.4 11)."""
        try:
            status = await self._requests.status_of(ctx.uid, ctx.chat_id, ctx.seq)
        except RedisUnavailable:
            return "timed_out"
        return "succeeded" if status == "succeeded" else "timed_out"

    def _export(self, ctx: JobContext, tracer: MemoryTraceRecorder, status: str) -> None:
        record = TraceRecord(
            trace_id=ctx.trace_id,
            uid=ctx.uid,
            chat_id=ctx.chat_id,
            anime_id=ctx.anime_id,
            lang=ctx.lang,
            turn=ctx.turn,
            seq=ctx.seq,
            status=status,
            accepted_at_ms=ctx.accepted_at_ms,
            observations=list(tracer.observations),
        )
        self._tasks.spawn_post(self._exporter.export(record))

    async def shutdown(self, *, job_grace_s: float, post_grace_s: float, cancel_grace_s: float) -> None:
        """종료 순서(SPEC §2.10 2~3): 작업을 최대 `job_grace_s` 기다리고 남은 것은 취소(→ `finally`가
        `fail`, 최대 `cancel_grace_s`), 후처리(트레이스 반출)를 최대 `post_grace_s` 기다린 뒤 남은 것은
        버리고 지표."""
        jobs = set(self._tasks.jobs)
        if jobs:
            _, pending = await asyncio.wait(jobs, timeout=job_grace_s)
            for task in pending:
                task.cancel()
            if pending:
                logger.warning("종료 대기 초과 — 작업 취소", extra={"jobs": len(pending)})
                # 취소된 작업의 `finally`(fail 1회 + 필요하면 HGET 1회)가 끝날 시간만 준다.
                await asyncio.wait(pending, timeout=cancel_grace_s)
        posts = set(self._tasks.posts)
        if posts:
            _, pending = await asyncio.wait(posts, timeout=post_grace_s)
            for task in pending:
                task.cancel()
                self._metrics.increment(m.TRACE_FAILED, {"reason": "shutdown"})
