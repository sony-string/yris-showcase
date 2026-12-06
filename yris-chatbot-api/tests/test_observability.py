"""관측(SPEC §2.8) — 케이스 86·87, 로그 필터·DogStatsD 형식."""

from __future__ import annotations

import logging
import socket
from datetime import UTC, datetime

import pytest
from app.episode_recall.obs.context import continue_or_start, log_trace_id
from app.episode_recall.obs.metrics import DogStatsdMetrics
from app.episode_recall.trace import Usage

from tests.support.fakes import SEARCH_QUERY, ScriptedEngine, Step, related
from tests.support.harness import Harness, base_env, message, new_chat_id

INCOMING = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"


def test_continue_or_start_keeps_trace_id_and_issues_new_span() -> None:
    ctx = continue_or_start(INCOMING)
    assert ctx.trace_id == "4bf92f3577b34da6a3ce929d0e0e4736"
    assert ctx.span_id != "00f067aa0ba902b7"
    assert ctx.header().startswith("00-4bf92f3577b34da6a3ce929d0e0e4736-")


@pytest.mark.parametrize(
    "header",
    [
        None,
        "garbage",
        "00-" + "0" * 32 + "-00f067aa0ba902b7-01",
        "ff-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
    ],
    ids=["none", "garbage", "zero-trace", "version-ff"],
)
def test_continue_or_start_invalid_header_starts_new_trace(header: str | None) -> None:
    ctx = continue_or_start(header)
    assert len(ctx.trace_id) == 32
    assert ctx.trace_id not in ("0" * 32, "4bf92f3577b34da6a3ce929d0e0e4736")


@pytest.mark.case(86)
def test_log_filter_drops_forbidden_keys_and_redacts_tokens(logs) -> None:
    logger = logging.getLogger("tests.filter")
    logger.info(
        "Authorization: Bearer abc.def.ghi 받음 eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.c2lnbmF0dXJlLXZhbHVl",
        extra={"text": "SECRET-UTTERANCE", "utterances": ["SECRET-UTTERANCE"], "clueSummary": "x", "seq": 2},
    )
    line = logs.lines()[-1]
    assert "text" not in line
    assert "utterances" not in line
    assert "clueSummary" not in line
    assert line["seq"] == 2
    assert "SECRET-UTTERANCE" not in logs.text()
    assert "abc.def.ghi" not in logs.text()
    assert "eyJ" not in logs.text()


@pytest.mark.case(86)
def test_log_filter_keeps_exception_class_only(logs) -> None:
    logger = logging.getLogger("tests.filter")
    try:
        raise ValueError("SECRET-UTTERANCE inside message")
    except ValueError as exc:
        logger.error("실패", exc_info=exc)
    line = logs.lines()[-1]
    assert line["error_class"] == "ValueError"
    assert "SECRET-UTTERANCE" not in logs.text()
    assert "Traceback" not in logs.text()


def test_json_log_has_required_fields(logs) -> None:
    logging.getLogger("tests.fields").info("hello")
    line = logs.lines()[-1]
    assert {"timestamp", "level", "service", "traceId", "logger", "message"} <= set(line)
    assert line["service"] == "yris-chatbot-api"
    assert line["level"] == "INFO"
    assert line["timestamp"].endswith("Z")


def test_json_log_datadog_injected_int_ids_are_emitted_as_strings_and_trace_id_stays_app_value(logs) -> None:
    # ddtrace 로그 주입은 레코드 속성으로 dd.* 를 넣는다 — 같은 모양을 extra로 흉내 낸다.
    big_trace_id = (1 << 127) + 12345
    token = log_trace_id.set("4bf92f3577b34da6a3ce929d0e0e4736")
    try:
        logging.getLogger("tests.dd").info(
            "hello",
            extra={
                "dd.trace_id": big_trace_id,
                "dd.span_id": 7_000_000_000_000_000_001,
                "dd.service": "yris-chatbot-api",
                "dd.env": "prod",
                "dd.version": None,
            },
        )
    finally:
        log_trace_id.reset(token)
    line = logs.lines()[-1]
    assert line["dd.trace_id"] == str(big_trace_id)
    assert line["dd.span_id"] == "7000000000000000001"
    assert line["dd.service"] == "yris-chatbot-api"
    assert line["dd.env"] == "prod"
    assert line["dd.version"] == ""
    assert line["traceId"] == "4bf92f3577b34da6a3ce929d0e0e4736"


def test_log_filter_keeps_datadog_fields_and_still_drops_forbidden_keys(logs) -> None:
    logging.getLogger("tests.dd").info(
        "hello",
        extra={
            "dd.trace_id": "6f0a1b2c3d4e5f60718293a4b5c6d7e8",
            "dd.span_id": "1234567890",
            "dd.service": "yris-chatbot-api",
            "dd.env": "prod",
            "dd.version": "v1.2.3",
            "text": "SECRET-UTTERANCE",
            "key": "SECRET-KEY-VALUE",
        },
    )
    line = logs.lines()[-1]
    assert {"dd.trace_id", "dd.span_id", "dd.service", "dd.env", "dd.version"} <= set(line)
    assert line["dd.trace_id"] == "6f0a1b2c3d4e5f60718293a4b5c6d7e8"
    assert "text" not in line
    assert "key" not in line
    assert "SECRET-UTTERANCE" not in logs.text()
    assert "SECRET-KEY-VALUE" not in logs.text()


def test_dogstatsd_line_format_and_forbidden_tags_dropped() -> None:
    receiver = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    receiver.bind(("127.0.0.1", 0))
    receiver.settimeout(2)
    port = receiver.getsockname()[1]
    metrics = DogStatsdMetrics("127.0.0.1", port, service="chatbot-api", env="prod")
    metrics.increment("yris.recall.accept", {"result": "registered", "uid": "u", "chatId": "c"})
    metrics.histogram("yris.recall.job.duration", 1.5, {"status": "succeeded"})
    metrics.gauge("yris.recall.poll.waiters", 3)
    lines = [receiver.recv(1024).decode() for _ in range(3)]
    metrics.close()
    receiver.close()
    assert lines[0] == "yris.recall.accept:1|c|#service:chatbot-api,env:prod,result:registered"
    assert lines[1] == "yris.recall.job.duration:1.5|h|#service:chatbot-api,env:prod,status:succeeded"
    assert lines[2] == "yris.recall.poll.waiters:3|g|#service:chatbot-api,env:prod"


def record_everything(tracer) -> None:
    now = datetime.now(UTC)
    tracer.generation(
        "recall:topic",
        input={"utterances": ["SECRET-UTTERANCE"]},
        output={"topic": "related", "searchQuery": SEARCH_QUERY, "clueSummary": "CLUE-SUMMARY"},
        model="m",
        usage=Usage(10, 5),
        start=now,
        end=now,
        prompt_hash="h",
    )
    tracer.span(
        "recall:search", input={"q": SEARCH_QUERY}, output={"evidence": ["EVIDENCE-BODY"]}, start=now, end=now
    )


@pytest.mark.redis
@pytest.mark.case(86)
async def test_full_flow_logs_and_metrics_contain_no_user_content_or_secrets(admin, redis_url, logs) -> None:
    engine = ScriptedEngine(
        steps=[
            Step(outcome=related((1, 2)), record=record_everything),
            Step(error=RuntimeError("SECRET-UTTERANCE")),
        ]
    )
    async with Harness(base_env(redis_url), engine=engine) as h:
        chat = new_chat_id()
        assert (await h.post(chat, message(text="SECRET-UTTERANCE 장면"))).status_code == 202
        await h.get_chat(chat)
        await h.drain()
        assert (await h.post(chat, message(seq=2, text="SECRET-UTTERANCE 둘째"))).status_code == 202
        await h.drain()
        await h.get_chat(chat)
        await h.quota()
        text = logs.text()
        for forbidden in (
            "SECRET-UTTERANCE",
            SEARCH_QUERY,
            "EVIDENCE-BODY",
            "CLUE-SUMMARY",
            h.token,
            "sk-test",
        ):
            assert forbidden not in text
        tag_values = [v for _, _, _, tags in h.metrics.events for v in tags.values()]
        assert h.uid not in tag_values
        assert chat not in tag_values
        assert "SECRET-UTTERANCE" not in str(h.metrics.events)


@pytest.mark.redis
@pytest.mark.case(87)
async def test_traceparent_is_continued_and_returned_and_logged(admin, redis_url, logs) -> None:
    async with Harness(base_env(redis_url)) as h:
        response = await h.client.get(
            "/v1/episode-recall/quota", headers={**h.headers(), "traceparent": INCOMING}
        )
    assert response.headers["traceparent"].split("-")[1] == "4bf92f3577b34da6a3ce929d0e0e4736"
    request_log = next(line for line in logs.lines() if line["message"] == "요청 처리")
    assert request_log["traceId"] == "4bf92f3577b34da6a3ce929d0e0e4736"


@pytest.mark.redis
@pytest.mark.case(87)
async def test_traceparent_missing_is_generated_and_job_logs_inherit_it(admin, redis_url, logs) -> None:
    engine = ScriptedEngine(steps=[Step(error=RuntimeError("engine down"))])
    async with Harness(base_env(redis_url), engine=engine) as h:
        response = await h.post(new_chat_id(), message())
        await h.drain()
    trace_id = response.headers["traceparent"].split("-")[1]
    assert len(trace_id) == 32
    job_log = next(line for line in logs.lines() if line["message"] == "엔진 실패")
    assert job_log["traceId"] == trace_id
    assert job_log["error_class"] == "RuntimeError"
