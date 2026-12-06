"""Langfuse 트레이스 기록기와 반출(SPEC §2.7·§3.6, ARCH §4 4), SD-15·LD-17).

- 엔진이 `TraceRecorder`로 관측을 넘기면 기록기는 **메모리에만** 쌓는다.
- 이름은 ARCH §4 LLM 트레이스 표의 다섯 개만 받는다(종류도 표와 같아야 함). 그 밖은 버리고
  `yris.recall.trace.failed{reason:dropped}`를 올린다.
- ①의 단서 요약(`clueSummary`)은 input·output 어디에 있든 재귀로 지운다.
- 최종 상태가 되면 트레이스 1개를 본문과 함께 ingestion API에 POST 1회로 보낸다. 실패·5초 초과는
  버리고 지표만 올린다. 재시도 없음. 요청·결과에는 영향이 없다.

전송 형식은 파이프라인 반출기(`yris-guide-generator/observability/langfuse.py`)를 httpx 비동기로
옮긴 것이다: `POST {LANGFUSE_BASE_URL}/api/public/ingestion`, Basic(`public:secret`),
본문 `{"batch": [{id, timestamp, type, body}, ...]}`.
"""

from __future__ import annotations

import asyncio
import base64
import dataclasses
import logging
import uuid
from collections.abc import Callable, Mapping
from dataclasses import dataclass, field
from datetime import UTC, datetime
from typing import Any, Protocol

import httpx

from app.episode_recall.obs import metrics as m
from app.episode_recall.obs.metrics import Metrics

logger = logging.getLogger(__name__)

INGESTION_PATH = "/api/public/ingestion"
TRACE_NAME = "episode-recall"
CLUE_SUMMARY_FIELD = "clueSummary"

# ARCH §4 4) LLM 트레이스 표 — 이름 → 관측 종류.
OBSERVATION_KINDS: Mapping[str, str] = {
    "recall:topic": "generation",
    "recall:embed": "generation",
    "recall:search": "span",
    "recall:verify": "generation",
    "recall:select": "event",
}


@dataclass(frozen=True)
class Usage:
    input_tokens: int
    output_tokens: int


class TraceRecorder(Protocol):
    def generation(
        self,
        name: str,
        *,
        input: Any,
        output: Any,
        model: str,
        usage: Usage | None,
        start: datetime,
        end: datetime,
        prompt_hash: str | None,
        level: str = "DEFAULT",
        status_message: str | None = None,
    ) -> None: ...

    def span(self, name: str, *, input: Any, output: Any, start: datetime, end: datetime) -> None: ...

    def event(self, name: str, *, output: Any) -> None: ...


def strip_clue_summary(value: Any) -> Any:
    """`clueSummary` 키를 재귀로 지운다(데이터클래스는 dict로 풀어서 본다)."""
    if dataclasses.is_dataclass(value) and not isinstance(value, type):
        value = dataclasses.asdict(value)
    if isinstance(value, Mapping):
        return {str(k): strip_clue_summary(v) for k, v in value.items() if k != CLUE_SUMMARY_FIELD}
    if isinstance(value, (list, tuple, set, frozenset)):
        return [strip_clue_summary(v) for v in value]
    if isinstance(value, datetime):
        return _iso(value)
    if isinstance(value, (str, int, float, bool)) or value is None:
        return value
    return str(value)


def _iso(moment: datetime) -> str:
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=UTC)
    return moment.astimezone(UTC).isoformat(timespec="milliseconds").replace("+00:00", "Z")


def _utcnow() -> datetime:
    return datetime.now(UTC)


@dataclass
class MemoryTraceRecorder:
    """턴 하나의 관측을 메모리에 쌓는다. 스레드 없음 — 작업 태스크 하나가 쓴다."""

    metrics: Metrics
    clock: Callable[[], datetime] = _utcnow
    id_gen: Callable[[], str] = lambda: str(uuid.uuid4())
    observations: list[dict[str, Any]] = field(default_factory=list)

    def _accept(self, name: str, kind: str) -> bool:
        if OBSERVATION_KINDS.get(name) != kind:
            self.metrics.increment(m.TRACE_FAILED, {"reason": "dropped"})
            logger.warning("트레이스 관측을 버림", extra={"observation": name, "kind": kind})
            return False
        return True

    def generation(
        self,
        name: str,
        *,
        input: Any,
        output: Any,
        model: str,
        usage: Usage | None,
        start: datetime,
        end: datetime,
        prompt_hash: str | None,
        level: str = "DEFAULT",
        status_message: str | None = None,
    ) -> None:
        if not self._accept(name, "generation"):
            return
        body: dict[str, Any] = {
            "id": self.id_gen(),
            "name": name,
            "input": strip_clue_summary(input),
            "output": strip_clue_summary(output),
            "model": model,
            "startTime": _iso(start),
            "endTime": _iso(end),
            "level": level,
            "metadata": {"promptHash": prompt_hash},
        }
        if usage is not None:
            body["usage"] = {
                "input": usage.input_tokens,
                "output": usage.output_tokens,
                "total": usage.input_tokens + usage.output_tokens,
                "unit": "TOKENS",
            }
        if status_message is not None:
            body["statusMessage"] = status_message
        self.observations.append({"type": "generation-create", "body": body})

    def span(self, name: str, *, input: Any, output: Any, start: datetime, end: datetime) -> None:
        if not self._accept(name, "span"):
            return
        body = {
            "id": self.id_gen(),
            "name": name,
            "input": strip_clue_summary(input),
            "output": strip_clue_summary(output),
            "startTime": _iso(start),
            "endTime": _iso(end),
        }
        self.observations.append({"type": "span-create", "body": body})

    def event(self, name: str, *, output: Any) -> None:
        if not self._accept(name, "event"):
            return
        body = {
            "id": self.id_gen(),
            "name": name,
            "output": strip_clue_summary(output),
            "startTime": _iso(self.clock()),
        }
        self.observations.append({"type": "event-create", "body": body})


@dataclass(frozen=True)
class TraceRecord:
    trace_id: str
    uid: str
    chat_id: str
    anime_id: int
    lang: str
    turn: int
    seq: int
    status: str  # succeeded | failed | timed_out
    accepted_at_ms: int
    observations: list[dict[str, Any]]


class LangfuseExporter:
    def __init__(
        self,
        client: httpx.AsyncClient,
        *,
        base_url: str,
        public_key: str,
        secret_key: str,
        timeout_s: float,
        metrics: Metrics,
        clock: Callable[[], datetime] = _utcnow,
        id_gen: Callable[[], str] = lambda: str(uuid.uuid4()),
    ) -> None:
        self._client = client
        self._url = base_url.rstrip("/") + INGESTION_PATH
        self._auth = base64.b64encode(f"{public_key}:{secret_key}".encode()).decode()
        self._timeout = timeout_s
        self._metrics = metrics
        self._clock = clock
        self._id_gen = id_gen

    def batch(self, record: TraceRecord) -> list[dict[str, Any]]:
        now = _iso(self._clock())
        trace_body = {
            "id": record.trace_id,
            "name": TRACE_NAME,
            "userId": record.uid,
            "sessionId": record.chat_id,
            "timestamp": _iso(datetime.fromtimestamp(record.accepted_at_ms / 1000, UTC)),
            "metadata": {
                "animeId": record.anime_id,
                "lang": record.lang,
                "turn": record.turn,
                "seq": record.seq,
                "status": record.status,
            },
        }
        events = [{"id": self._id_gen(), "timestamp": now, "type": "trace-create", "body": trace_body}]
        for observation in record.observations:
            body = dict(observation["body"])
            body["traceId"] = record.trace_id
            events.append({"id": self._id_gen(), "timestamp": now, "type": observation["type"], "body": body})
        return events

    async def export(self, record: TraceRecord) -> bool:
        try:
            # httpx의 timeout은 단계별 상한이라 전체 상한(SPEC §2.7 4 「5초」)은 따로 건다.
            async with asyncio.timeout(self._timeout):
                response = await self._client.post(
                    self._url,
                    json={"batch": self.batch(record)},
                    headers={"Authorization": f"Basic {self._auth}"},
                    timeout=self._timeout,
                )
        except (TimeoutError, httpx.TimeoutException):
            self._metrics.increment(m.TRACE_FAILED, {"reason": "timeout"})
            return False
        except Exception as exc:
            self._metrics.increment(m.TRACE_FAILED, {"reason": "error"})
            logger.warning("트레이스 반출 실패", extra={"error_class": type(exc).__name__})
            return False
        # 207(부분 성공)도 성공 계열 — 개별 이벤트 거부는 관측 손실이지 요청 실패가 아니다.
        if response.status_code not in (200, 201, 207):
            self._metrics.increment(m.TRACE_FAILED, {"reason": "status"})
            logger.warning("트레이스 반출 거절", extra={"http_status": response.status_code})
            return False
        return True
