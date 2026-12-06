"""시험 대역 — 가짜 엔진(각본 결과·지연·예외), 지표 기록기, Langfuse 대역, 결함 주입 게이트웨이."""

from __future__ import annotations

import asyncio
import json
from collections import Counter
from collections.abc import Callable, Mapping
from dataclasses import dataclass, field
from typing import Any

import httpx
from app.episode_recall.engine_port import (
    EpisodeVerdict,
    RecallInput,
    RecallOutcome,
    SearchedEpisode,
)
from app.episode_recall.store import RedisGateway
from app.episode_recall.trace import TraceRecorder
from redis import exceptions as rexc

# ── 가짜 엔진 ────────────────────────────────────────────────────────


SEARCH_QUERY = "a boy fights a colossal giant at the wall"


def related(*candidates: tuple[int, int]) -> RecallOutcome:
    return RecallOutcome(
        topic="related",
        candidates=list(candidates),
        search_query=SEARCH_QUERY,
        searched=[SearchedEpisode(episode_ordinal=1, chunk_keys=["k1"])],
        verdicts=[EpisodeVerdict(episode_ordinal=1, verdict="supported")],
        prompt_hashes={"topic": "t" * 8, "verify": "v" * 8},
        models={"topic": "m-topic", "embed": "m-embed", "verify": "m-verify"},
    )


def off_topic() -> RecallOutcome:
    return RecallOutcome(
        topic="off_topic",
        candidates=[],
        search_query=None,
        searched=[],
        verdicts=[],
        prompt_hashes={"topic": "t" * 8},
        models={"topic": "m-topic"},
    )


@dataclass
class Step:
    outcome: Any = None
    error: BaseException | None = None
    delay: float = 0.0
    hang: bool = False
    record: Callable[[TraceRecorder], None] | None = None
    gate: asyncio.Event | None = None  # 이 이벤트가 설 때까지 기다림


@dataclass
class ScriptedEngine:
    steps: list[Step] = field(default_factory=list)
    default: Step = field(default_factory=lambda: Step(outcome=related((1, 2))))
    calls: list[RecallInput] = field(default_factory=list)
    cancelled: int = 0
    finished: int = 0
    closed: bool = False

    def then(self, *steps: Step) -> ScriptedEngine:
        self.steps.extend(steps)
        return self

    async def run(self, inp: RecallInput, tracer: TraceRecorder) -> RecallOutcome:
        self.calls.append(inp)
        step = self.steps.pop(0) if self.steps else self.default
        try:
            if step.record is not None:
                step.record(tracer)
            if step.gate is not None:
                await step.gate.wait()
            if step.hang:
                await asyncio.Event().wait()
            if step.delay:
                await asyncio.sleep(step.delay)
        except asyncio.CancelledError:
            self.cancelled += 1
            raise
        self.finished += 1
        if step.error is not None:
            raise step.error
        return step.outcome

    async def aclose(self) -> None:
        self.closed = True


def engine_factory(engine: ScriptedEngine) -> Callable[[Mapping[str, str]], Any]:
    async def factory(env: Mapping[str, str]) -> ScriptedEngine:
        return engine

    return factory


# ── 지표 ─────────────────────────────────────────────────────────────


@dataclass
class RecordingMetrics:
    events: list[tuple[str, str, float, dict[str, str]]] = field(default_factory=list)

    def increment(self, name: str, tags: Mapping[str, str] | None = None, value: int = 1) -> None:
        self.events.append(("count", name, value, dict(tags or {})))

    def gauge(self, name: str, value: float, tags: Mapping[str, str] | None = None) -> None:
        self.events.append(("gauge", name, value, dict(tags or {})))

    def histogram(self, name: str, value: float, tags: Mapping[str, str] | None = None) -> None:
        self.events.append(("histogram", name, value, dict(tags or {})))

    def count(self, name: str, **tags: str) -> int:
        return sum(
            int(v)
            for kind, n, v, t in self.events
            if kind == "count" and n == name and all(t.get(k) == val for k, val in tags.items())
        )

    def of(self, name: str) -> list[tuple[str, str, float, dict[str, str]]]:
        return [e for e in self.events if e[1] == name]


# ── Langfuse 대역 ───────────────────────────────────────────────────


@dataclass
class LangfuseStub:
    status: int = 207
    delay: float = 0.0
    requests: list[httpx.Request] = field(default_factory=list)

    def transport(self) -> httpx.MockTransport:
        async def handler(request: httpx.Request) -> httpx.Response:
            self.requests.append(request)
            if self.delay:
                await asyncio.sleep(self.delay)
            return httpx.Response(self.status, json={"successes": [], "errors": []})

        return httpx.MockTransport(handler)

    def batches(self) -> list[list[dict[str, Any]]]:
        return [json.loads(r.content)["batch"] for r in self.requests]

    def traces(self) -> list[dict[str, Any]]:
        out = []
        for batch in self.batches():
            trace = next(e["body"] for e in batch if e["type"] == "trace-create")
            trace = dict(trace)
            trace["observations"] = [e for e in batch if e["type"] != "trace-create"]
            out.append(trace)
        return out


# ── 결함 주입 게이트웨이 ─────────────────────────────────────────────


@dataclass
class Fault:
    """`before`: 실행 전 실패(반영 안 됨) · `lost`: 실행 뒤 응답 유실(반영됨) · `slow`: 늦게 정상 실행."""

    kind: str
    make: Callable[[], Exception] = lambda: RuntimeError("fault")
    delay: float = 0.0


def conn_error() -> Exception:
    return rexc.ConnectionError("Connection refused")


def timeout_error() -> Exception:
    return rexc.TimeoutError("Timeout reading from socket")


def oom_error() -> Exception:
    return rexc.OutOfMemoryError("OOM command not allowed when used memory > 'maxmemory'.")


class FaultyGateway(RedisGateway):
    """스크립트 이름·`hget`·`read_chat`별 결함 큐와 호출 수."""

    def __init__(self, client: Any, metrics: Any) -> None:
        super().__init__(client, metrics)
        self.faults: dict[str, list[Fault]] = {}
        self.calls: Counter[str] = Counter()

    def inject(self, op: str, *faults: Fault) -> None:
        self.faults.setdefault(op, []).extend(faults)

    async def _maybe(self, op: str, call: Callable[[], Any]) -> Any:
        self.calls[op] += 1
        queue = self.faults.get(op)
        fault = queue.pop(0) if queue else None
        if fault is None:
            return await call()
        if fault.delay:
            await asyncio.sleep(fault.delay)
        if fault.kind == "slow":
            return await call()
        if fault.kind == "lost":
            await call()
        raise self._fail(op, fault.make()) from None

    async def run(self, name: str, keys: list[str], args: list[Any]) -> Any:
        return await self._maybe(name, lambda: super(FaultyGateway, self).run(name, keys, args))

    async def hget(self, key: str, field: str) -> str | None:
        return await self._maybe("hget", lambda: super(FaultyGateway, self).hget(key, field))

    async def read_chat(self, chat_key: str, quota_key: str) -> tuple[dict[str, str], list[Any]]:
        return await self._maybe(
            "read_chat", lambda: super(FaultyGateway, self).read_chat(chat_key, quota_key)
        )
