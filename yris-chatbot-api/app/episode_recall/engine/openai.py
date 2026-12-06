"""OpenAI 호출 — httpx 비동기, SDK 없음(SD-13, SPEC-FDH-112-engine §3.8).

- `POST /v1/responses`: 구조화 출력 `json_schema` strict, `reasoning.effort`, `store: false`
  (provider 보관 금지 — 파이프라인 `llm/openai.py`와 같은 규율). 지시는 `instructions`, 사용자 입력·
  근거는 `input`의 JSON 데이터로만 넘긴다.
- `POST /v1/embeddings`: `dimensions`를 싣고, 응답 차원이 설정과 다르면 실패(재시도 없음).
- 재시도는 호출마다 1회. 조건: 429·500·503, 연결 오류, 시간 초과, 형식 위반(거부 응답 포함).
  대기(`Retry-After` 초, 없으면 0.5초) + 그 호출 상한 ≤ 남은 기한(`deadline_at` − 지금)일 때만.
- 호출 상한은 전체 시간(`asyncio.timeout`)으로 건다 — httpx 시간 제한은 단계별이라 따로 둔다.
- 취소(`CancelledError`)는 삼키지 않는다. httpx가 진행 중 연결을 닫는다.
- 오류 메시지·로그에 키·본문을 싣지 않는다(클래스·이유 코드만).
"""

from __future__ import annotations

import asyncio
import email.utils
import json
import math
import time
from collections.abc import Awaitable, Callable, Mapping, Sequence
from dataclasses import dataclass
from datetime import UTC, datetime
from typing import Any

import httpx

from app.episode_recall.engine import telemetry as t
from app.episode_recall.obs.metrics import Metrics

BASE_URL = "https://api.openai.com"
RESPONSES_PATH = "/v1/responses"
EMBEDDINGS_PATH = "/v1/embeddings"
RETRYABLE_STATUS = frozenset({429, 500, 503})
DEFAULT_WAIT_S = 0.5  # Retry-After가 없을 때(§3.8)
MAX_ATTEMPTS = 2  # 첫 호출 + 재시도 1회


class LlmCallError(Exception):
    """외부 호출 실패. `reason`은 닫힌 어휘(지표 태그·로그용), 본문·키는 싣지 않는다."""

    retryable = False

    def __init__(self, reason: str, *, retry_after_s: float | None = None) -> None:
        self.reason = reason
        self.retry_after_s = retry_after_s
        super().__init__(reason)


class RetryableCallError(LlmCallError):
    retryable = True


class FormatViolation(RetryableCallError):
    """구조화 출력 위반·거부 응답·깨진 JSON — 같은 호출을 1회 다시 한다(§2)."""

    def __init__(self, reason: str = "format") -> None:
        super().__init__(reason)


class DimensionMismatch(LlmCallError):
    """임베딩 응답 차원이 설정과 다름(§3.3). 재시도하지 않는다."""

    def __init__(self) -> None:
        super().__init__("dimension")


@dataclass(frozen=True)
class CallUsage:
    input_tokens: int
    output_tokens: int


@dataclass(frozen=True)
class LlmReply:
    value: Any  # validate가 돌려준 값
    raw: Mapping[str, Any]  # 파싱한 JSON 출력(트레이스 출력)
    usage: CallUsage | None
    attempts: int


@dataclass(frozen=True)
class EmbedReply:
    vector: list[float]
    usage: CallUsage | None
    attempts: int


def wall_ms() -> int:
    return time.time_ns() // 1_000_000


def parse_retry_after(value: str | None, now: datetime | None = None) -> float | None:
    """`Retry-After` → 초. 숫자 초와 HTTP 날짜를 받는다. 해석 불가·음수는 없음으로 본다."""
    if value is None:
        return None
    value = value.strip()
    try:
        seconds = float(value)
    except ValueError:
        try:
            when = email.utils.parsedate_to_datetime(value)
        except (TypeError, ValueError):
            return None
        if when.tzinfo is None:
            when = when.replace(tzinfo=UTC)
        seconds = (when - (now or datetime.now(UTC))).total_seconds()
    if not math.isfinite(seconds) or seconds < 0:
        return None
    return seconds


class LlmPort:
    """엔진이 보는 LLM 호출 경계(①·④·judge). 녹화 재생·가짜 응답은 이 경계를 대신한다."""

    async def respond(
        self,
        *,
        call: str,
        model: str,
        effort: str,
        instructions: str,
        data: Mapping[str, Any],
        schema_name: str,
        schema: Mapping[str, Any],
        timeout_s: float,
        deadline_at_ms: int,
        validate: Callable[[Any], Any],
    ) -> LlmReply:
        raise NotImplementedError


class EmbedPort:
    """엔진이 보는 임베딩 경계(②)."""

    async def embed(
        self, *, text: str, model: str, dimension: int, timeout_s: float, deadline_at_ms: int
    ) -> EmbedReply:
        raise NotImplementedError


class OpenAIClient(LlmPort, EmbedPort):
    def __init__(
        self,
        api_key: str,
        *,
        http: httpx.AsyncClient,
        metrics: Metrics,
        base_url: str = BASE_URL,
        clock_ms: Callable[[], int] = wall_ms,
        sleep: Callable[[float], Awaitable[None]] = asyncio.sleep,
    ) -> None:
        self._headers = {"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"}
        self._http = http
        self._metrics = metrics
        self._base = base_url.rstrip("/")
        self._now_ms = clock_ms
        self._sleep = sleep

    def __repr__(self) -> str:  # 키가 repr로 새지 않게
        return "OpenAIClient()"

    # ── 공용 재시도 ─────────────────────────────────────────────────

    async def _with_retry(
        self, call: str, timeout_s: float, deadline_at_ms: int, attempt: Callable[[], Awaitable[Any]]
    ) -> tuple[Any, int]:
        for number in range(1, MAX_ATTEMPTS + 1):
            try:
                async with asyncio.timeout(timeout_s):
                    return await attempt(), number
            except TimeoutError:
                error: LlmCallError = RetryableCallError("timeout")
            except RetryableCallError as exc:
                error = exc
            self._metrics.increment(t.RETRY, {"call": call, "reason": error.reason})
            if number == MAX_ATTEMPTS:
                raise error
            wait_s = error.retry_after_s if error.retry_after_s is not None else DEFAULT_WAIT_S
            remaining_s = (deadline_at_ms - self._now_ms()) / 1000
            if wait_s + timeout_s > remaining_s:
                raise error
            await self._sleep(wait_s)
        raise AssertionError("unreachable")  # pragma: no cover

    async def _post(self, path: str, body: Mapping[str, Any], timeout_s: float) -> dict[str, Any]:
        try:
            response = await self._http.post(
                self._base + path, json=body, headers=self._headers, timeout=timeout_s
            )
        except httpx.TimeoutException:
            raise RetryableCallError("timeout") from None
        except httpx.TransportError:
            raise RetryableCallError("connection") from None
        if response.status_code in RETRYABLE_STATUS:
            raise RetryableCallError(
                f"status_{response.status_code}",
                retry_after_s=parse_retry_after(response.headers.get("retry-after")),
            )
        if response.status_code != 200:
            raise LlmCallError(f"status_{response.status_code}")
        try:
            payload = response.json()
        except ValueError:
            raise FormatViolation("format") from None
        if not isinstance(payload, dict):
            raise FormatViolation("format")
        return payload

    # ── ①·④·judge ─────────────────────────────────────────────────

    async def respond(
        self,
        *,
        call: str,
        model: str,
        effort: str,
        instructions: str,
        data: Mapping[str, Any],
        schema_name: str,
        schema: Mapping[str, Any],
        timeout_s: float,
        deadline_at_ms: int,
        validate: Callable[[Any], Any],
    ) -> LlmReply:
        body = responses_body(
            model=model,
            effort=effort,
            instructions=instructions,
            data=data,
            schema_name=schema_name,
            schema=schema,
        )

        async def attempt() -> LlmReply:
            payload = await self._post(RESPONSES_PATH, body, timeout_s)
            raw = parse_structured_output(payload)
            return LlmReply(value=validate(raw), raw=raw, usage=responses_usage(payload), attempts=0)

        reply, attempts = await self._with_retry(call, timeout_s, deadline_at_ms, attempt)
        return LlmReply(value=reply.value, raw=reply.raw, usage=reply.usage, attempts=attempts)

    # ── ② ──────────────────────────────────────────────────────────

    async def embed(
        self, *, text: str, model: str, dimension: int, timeout_s: float, deadline_at_ms: int
    ) -> EmbedReply:
        body = {"model": model, "input": text, "dimensions": dimension, "encoding_format": "float"}

        async def attempt() -> EmbedReply:
            payload = await self._post(EMBEDDINGS_PATH, body, timeout_s)
            vector = parse_embedding(payload)
            if len(vector) != dimension:
                raise DimensionMismatch
            return EmbedReply(vector=vector, usage=embedding_usage(payload), attempts=0)

        reply, attempts = await self._with_retry("embed", timeout_s, deadline_at_ms, attempt)
        return EmbedReply(vector=reply.vector, usage=reply.usage, attempts=attempts)


# ── 요청·응답 모양(녹화 재생도 같은 함수를 쓴다) ─────────────────────


def responses_body(
    *,
    model: str,
    effort: str,
    instructions: str,
    data: Mapping[str, Any],
    schema_name: str,
    schema: Mapping[str, Any],
) -> dict[str, Any]:
    return {
        "model": model,
        "instructions": instructions,
        "input": [
            {
                "role": "user",
                "content": [{"type": "input_text", "text": json.dumps(data, ensure_ascii=False)}],
            }
        ],
        "reasoning": {"effort": effort},
        "text": {"format": {"type": "json_schema", "name": schema_name, "schema": schema, "strict": True}},
        "store": False,
    }


def parse_structured_output(payload: Mapping[str, Any]) -> dict[str, Any]:
    """`output[]`의 message 항목에서 `output_text`를 이어 JSON으로. 거부·미완료·깨진 JSON은 형식 위반."""
    status = payload.get("status")
    if status is not None and status != "completed":
        raise FormatViolation("incomplete")
    parts: list[str] = []
    for item in payload.get("output") or ():
        if not isinstance(item, Mapping) or item.get("type") != "message":
            continue
        for content in item.get("content") or ():
            if not isinstance(content, Mapping):
                continue
            if content.get("type") == "refusal":
                raise FormatViolation("refusal")
            if content.get("type") == "output_text":
                parts.append(str(content.get("text", "")))
    text = "".join(parts)
    if not text.strip():
        raise FormatViolation("format")
    try:
        parsed = json.loads(text)
    except json.JSONDecodeError:
        raise FormatViolation("format") from None
    if not isinstance(parsed, dict):
        raise FormatViolation("format")
    return parsed


def responses_usage(payload: Mapping[str, Any]) -> CallUsage | None:
    usage = payload.get("usage")
    if not isinstance(usage, Mapping):
        return None
    input_tokens, output_tokens = usage.get("input_tokens"), usage.get("output_tokens")
    if not isinstance(input_tokens, int) or not isinstance(output_tokens, int):
        return None
    return CallUsage(input_tokens=input_tokens, output_tokens=output_tokens)


def parse_embedding(payload: Mapping[str, Any]) -> list[float]:
    data = payload.get("data")
    if not isinstance(data, Sequence) or not data or not isinstance(data[0], Mapping):
        raise FormatViolation("format")
    values = data[0].get("embedding")
    if not isinstance(values, Sequence) or isinstance(values, (str, bytes)):
        raise FormatViolation("format")
    try:
        vector = [float(v) for v in values]
    except (TypeError, ValueError):
        raise FormatViolation("format") from None
    if not all(math.isfinite(v) for v in vector):
        raise FormatViolation("format")
    return vector


def embedding_usage(payload: Mapping[str, Any]) -> CallUsage | None:
    usage = payload.get("usage")
    if not isinstance(usage, Mapping) or not isinstance(usage.get("prompt_tokens"), int):
        return None
    return CallUsage(input_tokens=usage["prompt_tokens"], output_tokens=0)
