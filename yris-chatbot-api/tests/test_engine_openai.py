"""OpenAI 호출·재시도·기한·취소(SPEC-FDH-112-engine §3.8, §4.3 케이스 11·12·13·22·25)."""

from __future__ import annotations

import asyncio
import json

import httpx
import pytest
from app.episode_recall.engine import telemetry as t
from app.episode_recall.engine.openai import (
    DimensionMismatch,
    LlmCallError,
    OpenAIClient,
    RetryableCallError,
    parse_retry_after,
)
from app.episode_recall.engine.prompts import TOPIC_SCHEMA, TOPIC_SCHEMA_NAME
from app.episode_recall.engine.steps import parse_topic

from tests.support.engine_fakes import (
    API_KEY,
    FakeClock,
    FakeOpenAI,
    Reply,
    build_rig,
    embed_reply,
    topic_reply,
)
from tests.support.fakes import RecordingMetrics


def _client(
    openai: FakeOpenAI, clock: FakeClock, metrics: RecordingMetrics
) -> tuple[OpenAIClient, httpx.AsyncClient]:
    http = httpx.AsyncClient(transport=openai.transport())
    return OpenAIClient(API_KEY, http=http, metrics=metrics, clock_ms=clock.ms, sleep=clock.sleep), http


async def _topic_call(client: OpenAIClient, clock: FakeClock, *, remaining_s: float, timeout_s: float = 10):
    return await client.respond(
        call="topic",
        model="gpt-test",
        effort="low",
        instructions="PROMPT",
        data={"currentMessage": "x"},
        schema_name=TOPIC_SCHEMA_NAME,
        schema=TOPIC_SCHEMA,
        timeout_s=timeout_s,
        deadline_at_ms=clock.now_ms + round(remaining_s * 1000),
        validate=parse_topic,
    )


# ── 요청 모양 ────────────────────────────────────────────────────────


async def test_responses_request_is_strict_structured_output_without_storage() -> None:
    openai, clock, metrics = FakeOpenAI(), FakeClock(), RecordingMetrics()
    client, http = _client(openai, clock, metrics)
    reply = await _topic_call(client, clock, remaining_s=45)
    await http.aclose()
    body = openai.calls("topic")[0]
    assert body["model"] == "gpt-test"
    assert body["instructions"] == "PROMPT"
    assert body["reasoning"] == {"effort": "low"}
    assert body["store"] is False
    fmt = body["text"]["format"]
    assert fmt == {"type": "json_schema", "name": "recall_topic", "schema": TOPIC_SCHEMA, "strict": True}
    assert json.loads(body["input"][0]["content"][0]["text"]) == {"currentMessage": "x"}
    assert reply.value.topic == "related"
    assert (reply.usage.input_tokens, reply.usage.output_tokens) == (120, 30)
    assert reply.attempts == 1


async def test_embeddings_request_sends_model_dimensions_and_input() -> None:
    openai, clock, metrics = FakeOpenAI(), FakeClock(), RecordingMetrics()
    client, http = _client(openai, clock, metrics)
    reply = await client.embed(
        text="gate",
        model="text-embedding-3-large",
        dimension=3072,
        timeout_s=5,
        deadline_at_ms=clock.now_ms + 45_000,
    )
    await http.aclose()
    body = openai.calls("embed")[0]
    assert body == {
        "model": "text-embedding-3-large",
        "input": "gate",
        "dimensions": 3072,
        "encoding_format": "float",
    }
    assert len(reply.vector) == 3072


# ── 재시도 ──────────────────────────────────────────────────────────


@pytest.mark.engine_case(11)
@pytest.mark.parametrize("status", [429, 500, 503], ids=["429", "500", "503"])
async def test_retryable_status_then_200_succeeds(status) -> None:
    openai, clock, metrics = FakeOpenAI(), FakeClock(), RecordingMetrics()
    openai.script("topic", Reply(status=status, body={"error": {}}), topic_reply("related", "gate"))
    client, http = _client(openai, clock, metrics)
    reply = await _topic_call(client, clock, remaining_s=45)
    await http.aclose()
    assert reply.value.search_query == "gate"
    assert reply.attempts == 2
    assert clock.slept == [0.5]
    assert metrics.count(t.RETRY, call="topic", reason=f"status_{status}") == 1


@pytest.mark.engine_case(11)
@pytest.mark.parametrize(
    "error",
    [httpx.ConnectError("refused"), httpx.ReadTimeout("slow")],
    ids=["connection", "timeout"],
)
async def test_connection_error_or_timeout_is_retried(error) -> None:
    openai, clock, metrics = FakeOpenAI(), FakeClock(), RecordingMetrics()
    openai.script("topic", Reply(error=error), topic_reply("related", "gate"))
    client, http = _client(openai, clock, metrics)
    reply = await _topic_call(client, clock, remaining_s=45)
    await http.aclose()
    assert reply.attempts == 2


@pytest.mark.engine_case(11)
async def test_whole_call_cap_timeout_is_retried() -> None:
    openai, clock, metrics = FakeOpenAI(), FakeClock(), RecordingMetrics()
    openai.script("topic", Reply(delay=0.3), topic_reply("related", "gate"))
    client, http = _client(openai, clock, metrics)
    reply = await _topic_call(client, clock, remaining_s=45, timeout_s=0.1)
    await http.aclose()
    assert reply.attempts == 2
    assert metrics.count(t.RETRY, call="topic", reason="timeout") == 1


@pytest.mark.engine_case(11)
async def test_no_retry_when_remaining_deadline_is_below_wait_plus_cap() -> None:
    openai, clock, metrics = FakeOpenAI(), FakeClock(), RecordingMetrics()
    openai.script("topic", Reply(status=429, body={}), topic_reply("related", "gate"))
    client, http = _client(openai, clock, metrics)
    with pytest.raises(RetryableCallError) as info:
        await _topic_call(client, clock, remaining_s=10.4)  # 0.5 + 10 > 10.4
    await http.aclose()
    assert info.value.reason == "status_429"
    assert openai.count("topic") == 1
    assert clock.slept == []


async def test_non_retryable_status_raises_immediately() -> None:
    openai, clock, metrics = FakeOpenAI(), FakeClock(), RecordingMetrics()
    openai.script("topic", Reply(status=401, body={}))
    client, http = _client(openai, clock, metrics)
    with pytest.raises(LlmCallError) as info:
        await _topic_call(client, clock, remaining_s=45)
    await http.aclose()
    assert info.value.reason == "status_401" and not info.value.retryable
    assert openai.count("topic") == 1


async def test_second_failure_raises_after_one_retry() -> None:
    openai, clock, metrics = FakeOpenAI(), FakeClock(), RecordingMetrics()
    openai.script("topic", Reply(status=503, body={}), Reply(status=503, body={}), topic_reply())
    client, http = _client(openai, clock, metrics)
    with pytest.raises(RetryableCallError):
        await _topic_call(client, clock, remaining_s=45)
    await http.aclose()
    assert openai.count("topic") == 2


@pytest.mark.engine_case(12)
async def test_retry_after_header_is_waited_before_retry() -> None:
    openai, clock, metrics = FakeOpenAI(), FakeClock(), RecordingMetrics()
    openai.script(
        "topic", Reply(status=429, body={}, headers={"Retry-After": "3"}), topic_reply("related", "g")
    )
    client, http = _client(openai, clock, metrics)
    reply = await _topic_call(client, clock, remaining_s=13)  # 3 + 10 ≤ 13
    await http.aclose()
    assert clock.slept == [3.0]
    assert reply.attempts == 2


@pytest.mark.engine_case(25)
async def test_retry_after_longer_than_remaining_deadline_raises_without_waiting() -> None:
    openai, clock, metrics = FakeOpenAI(), FakeClock(), RecordingMetrics()
    openai.script("topic", Reply(status=429, body={}, headers={"Retry-After": "40"}), topic_reply())
    client, http = _client(openai, clock, metrics)
    with pytest.raises(RetryableCallError):
        await _topic_call(client, clock, remaining_s=30)
    await http.aclose()
    assert clock.slept == []
    assert openai.count("topic") == 1


def test_parse_retry_after_accepts_seconds_and_http_date_rejects_garbage() -> None:
    from datetime import UTC, datetime

    now = datetime(2026, 9, 29, 12, 0, 0, tzinfo=UTC)
    assert parse_retry_after("3") == 3.0
    assert parse_retry_after("Tue, 29 Sep 2026 12:00:05 GMT", now) == 5.0
    assert parse_retry_after("soon") is None
    assert parse_retry_after("-1") is None
    assert parse_retry_after(None) is None


# ── 임베딩 차원 ─────────────────────────────────────────────────────


@pytest.mark.engine_case(13)
async def test_embedding_dimension_mismatch_raises_without_retry() -> None:
    openai = FakeOpenAI().script("embed", embed_reply([0.1] * 1536))
    rig = build_rig(openai=openai)
    with pytest.raises(DimensionMismatch):
        await rig.engine.run(rig.input(), rig.tracer())
    await rig.aclose()
    assert openai.count("embed") == 1
    assert openai.count("verify") == 0


# ── 취소 ────────────────────────────────────────────────────────────


class HangingServer:
    """요청을 받고 답하지 않는 로컬 HTTP 서버 — 연결이 닫히면 알린다."""

    def __init__(self) -> None:
        self.received = asyncio.Event()
        self.closed = asyncio.Event()
        self.server: asyncio.Server | None = None

    async def _handle(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        await reader.readuntil(b"\r\n\r\n")
        self.received.set()
        while await reader.read(1024):
            pass  # 본문·이후 바이트는 버린다
        self.closed.set()
        writer.close()

    async def start(self) -> str:
        self.server = await asyncio.start_server(self._handle, "127.0.0.1", 0)
        port = self.server.sockets[0].getsockname()[1]
        return f"http://127.0.0.1:{port}"

    async def stop(self) -> None:
        assert self.server is not None
        self.server.close()


@pytest.mark.engine_case(22)
async def test_cancel_during_call_propagates_and_closes_the_http_connection() -> None:
    server = HangingServer()
    base = await server.start()
    rig = build_rig()
    real_http = httpx.AsyncClient()
    client = OpenAIClient(API_KEY, http=real_http, metrics=rig.metrics, base_url=base, clock_ms=rig.clock.ms)
    rig.engine._llm = client  # ① 호출을 실제 소켓으로
    task = asyncio.create_task(rig.engine.run(rig.input(), rig.tracer()))
    await asyncio.wait_for(server.received.wait(), 5)
    task.cancel()
    with pytest.raises(asyncio.CancelledError):
        await task
    await asyncio.wait_for(server.closed.wait(), 5)
    stage = [e for e in rig.metrics.of(t.STAGE_DURATION) if e[3]["stage"] == "topic"]
    assert stage[0][3]["status"] == "cancelled"
    await real_http.aclose()
    await rig.aclose()
    await server.stop()


def test_client_repr_hides_the_key() -> None:
    http = httpx.AsyncClient()
    assert API_KEY not in repr(OpenAIClient(API_KEY, http=http, metrics=RecordingMetrics()))
