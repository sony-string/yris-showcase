"""트레이스 기록기·반출(SPEC §2.7·§3.6) — 케이스 83·84·85."""

from __future__ import annotations

import base64
import json
from datetime import UTC, datetime

import httpx
import pytest
from app.episode_recall.trace import (
    CLUE_SUMMARY_FIELD,
    LangfuseExporter,
    MemoryTraceRecorder,
    TraceRecord,
    Usage,
    strip_clue_summary,
)

from tests.support.fakes import LangfuseStub, RecordingMetrics, ScriptedEngine, Step, related
from tests.support.harness import Harness, base_env, message, new_chat_id, now_ms

T0 = datetime(2026, 9, 29, 10, 0, 0, tzinfo=UTC)
ARCH_NAMES = {"recall:topic", "recall:embed", "recall:search", "recall:verify", "recall:select"}


def record_all(tracer) -> None:
    """engine이 부를 모양 그대로 — ARCH §4 4) 표의 다섯 관측 + 표 밖 이름 하나."""
    tracer.generation(
        "recall:topic",
        input={"utterances": ["발화"], "title": "제목", "glossary": ["x"]},
        output={"topic": "related", "searchQuery": "q", CLUE_SUMMARY_FIELD: "CLUE-SUMMARY"},
        model="gpt-x",
        usage=Usage(100, 20),
        start=T0,
        end=T0,
        prompt_hash="abc123",
    )
    tracer.generation(
        "recall:embed",
        input="q",
        output={"dimension": 3072},
        model="emb",
        usage=Usage(3, 0),
        start=T0,
        end=T0,
        prompt_hash=None,
    )
    tracer.span(
        "recall:search",
        input={"q": "q"},
        output={"hits": {"vector": 30, "bm25": 30}, "episodes": [{"ordinal": 1, "chunkKeys": ["k1"]}]},
        start=T0,
        end=T0,
    )
    tracer.generation(
        "recall:verify",
        input={
            "evidence": [{"chunkKey": "k1", "text": "EVIDENCE-BODY"}],
            "nested": [{CLUE_SUMMARY_FIELD: "CLUE-SUMMARY"}],
        },
        output={"verdicts": [{"episodeOrdinal": 1, "verdict": "supported"}]},
        model="gpt-x",
        usage=None,
        start=T0,
        end=T0,
        prompt_hash="def456",
        level="WARNING",
        status_message="retry",
    )
    tracer.event("recall:select", output={"candidates": [[1, 1]]})
    tracer.event("recall:unknown", output={})
    tracer.span("recall:topic", input={}, output={}, start=T0, end=T0)  # 이름은 표에 있으나 종류가 다름


def test_recorder_keeps_only_arch_table_names_and_counts_drops() -> None:
    metrics = RecordingMetrics()
    tracer = MemoryTraceRecorder(metrics)
    record_all(tracer)
    names = [o["body"]["name"] for o in tracer.observations]
    assert names == ["recall:topic", "recall:embed", "recall:search", "recall:verify", "recall:select"]
    assert metrics.count("yris.recall.trace.failed", reason="dropped") == 2


@pytest.mark.case(84)
def test_strip_clue_summary_is_recursive() -> None:
    value = {
        "a": {CLUE_SUMMARY_FIELD: "x", "b": [{CLUE_SUMMARY_FIELD: "y", "c": 1}]},
        CLUE_SUMMARY_FIELD: "z",
    }
    assert strip_clue_summary(value) == {"a": {"b": [{"c": 1}]}}


def test_exporter_batch_shape_matches_ingestion_api() -> None:
    stub = LangfuseStub()
    metrics = RecordingMetrics()
    tracer = MemoryTraceRecorder(metrics)
    record_all(tracer)
    exporter = LangfuseExporter(
        httpx.AsyncClient(transport=stub.transport()),
        base_url="https://jp.cloud.langfuse.com/",
        public_key="pk",
        secret_key="sk",
        timeout_s=5,
        metrics=metrics,
    )
    record = TraceRecord(
        "trace-1", "uid-1", "chat-1", 3, "ko", 2, 2, "succeeded", 1_790_000_000_000, tracer.observations
    )
    batch = exporter.batch(record)
    assert batch[0]["type"] == "trace-create"
    assert batch[0]["body"] == {
        "id": "trace-1",
        "name": "episode-recall",
        "userId": "uid-1",
        "sessionId": "chat-1",
        "timestamp": "2026-09-21T14:13:20.000Z",
        "metadata": {"animeId": 3, "lang": "ko", "turn": 2, "seq": 2, "status": "succeeded"},
    }
    assert [e["type"] for e in batch[1:]] == [
        "generation-create",
        "generation-create",
        "span-create",
        "generation-create",
        "event-create",
    ]
    assert all(e["body"]["traceId"] == "trace-1" for e in batch[1:])
    assert all({"id", "timestamp", "type", "body"} == set(e) for e in batch)
    topic = batch[1]["body"]
    assert topic["usage"] == {"input": 100, "output": 20, "total": 120, "unit": "TOKENS"}
    assert topic["metadata"] == {"promptHash": "abc123"}
    assert CLUE_SUMMARY_FIELD not in json.dumps(batch)


async def test_exporter_posts_once_with_basic_auth() -> None:
    stub = LangfuseStub()
    exporter = LangfuseExporter(
        httpx.AsyncClient(transport=stub.transport()),
        base_url="https://jp.cloud.langfuse.com",
        public_key="pk-lf",
        secret_key="sk-lf",
        timeout_s=5,
        metrics=RecordingMetrics(),
    )
    record = TraceRecord("t", "u", "c", 3, "ko", 1, 1, "failed", 0, [])
    assert await exporter.export(record) is True
    assert len(stub.requests) == 1
    request = stub.requests[0]
    assert str(request.url) == "https://jp.cloud.langfuse.com/api/public/ingestion"
    assert request.headers["authorization"] == "Basic " + base64.b64encode(b"pk-lf:sk-lf").decode()
    assert set(json.loads(request.content)) == {"batch"}


@pytest.mark.redis
@pytest.mark.case(83)
async def test_each_final_status_exports_exactly_one_trace(admin, redis_url) -> None:
    engine = ScriptedEngine(
        steps=[
            Step(outcome=related((1, 1)), record=record_all),
            Step(error=RuntimeError("down"), record=record_all),
            Step(hang=True, record=record_all),
        ]
    )
    env = base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="0.5")
    async with Harness(env, engine=engine) as h:
        chats = [new_chat_id() for _ in range(3)]
        for chat in chats:
            await h.post(chat, message())
            await h.drain()
        traces = h.langfuse.traces()
    assert len(traces) == 3
    assert [t["metadata"]["status"] for t in traces] == ["succeeded", "failed", "timed_out"]
    for trace, chat in zip(traces, chats, strict=True):
        assert trace["userId"] == h.uid
        assert trace["sessionId"] == chat
        assert trace["name"] == "episode-recall"
        assert set(trace["metadata"]) == {"animeId", "lang", "turn", "seq", "status"}
        assert {o["body"]["name"] for o in trace["observations"]} <= ARCH_NAMES
    trace_ids = {t["id"] for t in traces}
    stored = {(await admin.chat(h.uid, c))["msg:1:traceId"] for c in chats}
    assert trace_ids == stored


@pytest.mark.redis
@pytest.mark.case(84)
async def test_exported_trace_has_no_clue_summary(admin, redis_url) -> None:
    engine = ScriptedEngine(default=Step(outcome=related((1, 1)), record=record_all))
    async with Harness(base_env(redis_url), engine=engine) as h:
        await h.post(new_chat_id(), message())
        await h.drain()
        raw = h.langfuse.requests[0].content.decode()
    assert CLUE_SUMMARY_FIELD not in raw
    assert "CLUE-SUMMARY" not in raw
    assert "EVIDENCE-BODY" in raw  # 근거 본문은 전문 반출(SD-15)


@pytest.mark.redis
@pytest.mark.case(85)
@pytest.mark.parametrize(
    ("status", "delay", "reason"), [(500, 0.0, "status"), (207, 0.5, "timeout")], ids=["500", "slow"]
)
async def test_export_failure_changes_nothing_but_the_metric(admin, redis_url, status, delay, reason) -> None:
    stub = LangfuseStub(status=status, delay=delay)
    async with Harness(base_env(redis_url, YRIS_TRACE_TIMEOUT_S="0.2"), langfuse=stub) as h:
        chat = new_chat_id()
        started = now_ms()
        response = await h.post(chat, message())
        assert response.status_code == 202
        assert now_ms() - started < 1000  # 반출(느린 Langfuse)을 기다리지 않음
        await h.drain()
        assert (await h.get_chat(chat)).json()["last"]["status"] == "succeeded"
        assert h.metrics.count("yris.recall.trace.failed", reason=reason) == 1
        assert len(stub.requests) == 1
