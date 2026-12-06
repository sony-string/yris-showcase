"""사건 기록기 — 줄 형식 · 허용 칸 · 검증 실패 · 실패 격리 · 켜기 설정 · CORS 허용 헤더.

케이스 11~19 · 43 · 44.
"""

from __future__ import annotations

import logging
import uuid
from collections.abc import Iterator
from typing import Any

import httpx
import pytest
from app import usage_event
from app.episode_recall.settings import USAGE_EVENTS_ENV, SettingsError, load_settings
from app.usage_event import Visitor, emit

from tests.guide_chat.support import CHAT_ENV, production_app
from tests.test_settings import VALID
from tests.usage_event.support import COMMON, FORMATTER, event_lines, warnings

V1 = str(uuid.uuid4())
MARK = Visitor(V1, "cookie", "web")

# 여섯 사건 — 각 사건의 정상 값
SIX: list[tuple[str, str, dict[str, Any]]] = [
    ("guide_chat", "open", {"anime_id": 3}),
    ("guide_chat", "ask", {"anime_id": 3}),
    ("guide_chat", "ask_rejected", {"anime_id": 3, "outcome": "visitor_limit"}),
    ("guide_chat", "answer", {"outcome": "done"}),
    ("episode_finder", "ask", {"anime_id": 3, "turn": 1}),
    ("episode_finder", "answer", {"outcome": "candidates", "turn": 5}),
]
SIX_IDS = ["chat-open", "chat-ask", "chat-ask-rejected", "chat-answer", "finder-ask", "finder-answer"]
PER_EVENT = frozenset({"anime_id", "outcome", "turn"})
BANNED = frozenset({"uid", "ip", "question", "answer", "candidates", "conversation_id", "turn_id"})


@pytest.mark.case(11)
def test_line_has_logger_service_message_and_every_common_field(logs, usage_events_on) -> None:
    emit("guide_chat", "answer", visitor=Visitor(None, None, None), logged_in=False, outcome="done")
    [line] = event_lines(logs)
    assert (line["logger"], line["service"], line["message"]) == (
        "yris.event",
        "yris-chatbot-api",
        "guide_chat.answer",
    )
    assert set(line) >= COMMON
    assert (line["visitor_id"], line["visitor_source"], line["client"]) == (None, None, None)
    assert str(uuid.UUID(line["event_id"])) == line["event_id"]


@pytest.mark.case(12)
def test_numbers_and_booleans_stay_json_numbers_and_booleans(logs, usage_events_on) -> None:
    emit("episode_finder", "ask", visitor=MARK, logged_in=True, anime_id=3, turn=2)
    [line] = event_lines(logs)
    assert (line["anime_id"], line["turn"], line["logged_in"]) == (3, 2, True)
    assert [type(line[k]) for k in ("anime_id", "turn", "logged_in")] == [int, int, bool]


@pytest.mark.case(13)
def test_each_line_gets_its_own_event_id(logs, usage_events_on) -> None:
    for _ in range(2):
        emit("guide_chat", "open", visitor=MARK, logged_in=False, anime_id=3)
    first, second = event_lines(logs)
    assert first["event_id"] != second["event_id"]


@pytest.mark.case(14)
@pytest.mark.parametrize(("action", "category", "fields"), SIX, ids=SIX_IDS)
def test_line_carries_only_common_formatter_and_table_fields(
    logs, usage_events_on, action: str, category: str, fields: dict[str, Any]
) -> None:
    emit(action, category, visitor=MARK, logged_in=True, **fields)
    [line] = event_lines(logs)
    keys = {k for k in line if not k.startswith("dd.")}
    assert keys <= COMMON | FORMATTER | PER_EVENT
    assert keys & BANNED == set()


@pytest.mark.case(15)
@pytest.mark.parametrize(
    ("action", "category", "visitor", "fields"),
    [
        ("guide_chat", "view", MARK, {"anime_id": 3}),
        ("guide_chat", "ask", MARK, {"anime_id": 3, "question": "QUESTION"}),
        ("guide_chat", "answer", MARK, {"outcome": "weird"}),
        ("episode_finder", "ask", MARK, {"anime_id": 3, "turn": 6}),
        ("guide_chat", "open", MARK, {"anime_id": 0}),
        ("guide_chat", "open", MARK, {"anime_id": True}),
        ("guide_chat", "open", Visitor(None, None, "app"), {"anime_id": 3}),  # type: ignore[arg-type]
        ("episode_finder", "ask", MARK, {"anime_id": 3}),
    ],
    ids=[
        "unknown-pair",
        "extra-field",
        "bad-outcome",
        "turn-6",
        "anime-0",
        "anime-bool",
        "client-app",
        "missing",
    ],
)
def test_invalid_event_is_dropped_with_one_warning_and_no_exception(
    logs, usage_events_on, action: str, category: str, visitor: Visitor, fields: dict[str, Any]
) -> None:
    emit(action, category, visitor=visitor, logged_in=True, **fields)
    [warning] = warnings(logs)
    assert event_lines(logs) == []
    assert (warning["level"], warning["message"], warning["error_class"]) == (
        "WARN",
        "이용 사건 버림",
        "InvalidUsageEvent",
    )
    assert set(warning) - FORMATTER == {"action", "category", "error_class"}


@pytest.mark.case(16)
def test_logger_failure_does_not_reach_the_caller(monkeypatch, usage_events_on) -> None:
    def explode(*args: object, **kwargs: object) -> None:
        raise RuntimeError("log sink down")

    monkeypatch.setattr(logging.getLogger("yris.event"), "info", explode)
    assert emit("guide_chat", "open", visitor=MARK, logged_in=False, anime_id=3) is None


@pytest.fixture
def dd_injection() -> Iterator[None]:
    """`ddtrace-run` 로그 주입처럼 레코드에 `dd.*`를 넣는다."""
    previous = logging.getLogRecordFactory()

    def factory(*args: Any, **kwargs: Any) -> logging.LogRecord:
        record = previous(*args, **kwargs)
        setattr(record, "dd.trace_id", 123456789012345678901234567890)
        setattr(record, "dd.span_id", 42)
        return record

    logging.setLogRecordFactory(factory)
    yield
    logging.setLogRecordFactory(previous)


@pytest.mark.case(17)
def test_dd_injection_coexists_with_event_fields(logs, usage_events_on, dd_injection) -> None:
    emit("episode_finder", "answer", visitor=MARK, logged_in=True, outcome="need_more", turn=2)
    [line] = event_lines(logs)
    assert (line["outcome"], line["turn"], line["visitor_id"], line["client"]) == ("need_more", 2, V1, "web")
    assert (line["dd.trace_id"], line["dd.span_id"]) == ("123456789012345678901234567890", "42")


@pytest.mark.case(18)
@pytest.mark.parametrize(("action", "category", "fields"), SIX, ids=SIX_IDS)
def test_event_line_cannot_match_the_turn_failed_alarm(
    logs, usage_events_on, action: str, category: str, fields: dict[str, Any]
) -> None:
    emit(action, category, visitor=MARK, logged_in=True, **fields)
    [line] = event_lines(logs)
    assert line["message"] != "턴 종료"
    assert "status" not in line


@pytest.mark.case(19)
@pytest.mark.parametrize("enabled", ["true", None], ids=["on", "off"])
async def test_preflight_allows_visitor_id_and_no_track_headers(enabled: str | None) -> None:
    env = dict(VALID, **CHAT_ENV) | ({USAGE_EVENTS_ENV: enabled} if enabled else {})
    app = production_app(env)
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://t") as client:
        response = await client.options(
            "/v1/chat/conversation/42",
            headers={
                "Origin": VALID["YRIS_CORS_ALLOWED_ORIGINS"],
                "Access-Control-Request-Method": "GET",
                "Access-Control-Request-Headers": "authorization,x-yris-visitor-id,x-yris-no-track",
            },
        )
    allowed = {h.strip().lower() for h in response.headers["access-control-allow-headers"].split(",")}
    assert response.status_code == 204
    assert {"authorization", "x-yris-visitor-id", "x-yris-no-track"} <= allowed


@pytest.mark.case(43)
@pytest.mark.parametrize(
    ("raw", "expected"),
    [(None, False), ("", False), ("false", False), ("TRUE", True)],
    ids=["absent", "empty", "false", "upper-true"],
)
def test_enable_setting_reads_true_false_and_defaults_off(raw: str | None, expected: bool) -> None:
    env = VALID | ({USAGE_EVENTS_ENV: raw} if raw is not None else {})
    assert load_settings(env).usage_events_enabled is expected


@pytest.mark.case(43)
def test_enable_setting_outside_true_false_stops_startup_by_name() -> None:
    with pytest.raises(SettingsError) as info:
        load_settings(VALID | {USAGE_EVENTS_ENV: "yes"})
    assert (info.value.invalid, info.value.missing) == ([USAGE_EVENTS_ENV], [])


@pytest.mark.case(44)
@pytest.mark.parametrize(
    ("action", "category", "fields"),
    [("guide_chat", "open", {"anime_id": 3}), ("guide_chat", "view", {"anime_id": 3})],
    ids=["valid", "unknown-pair"],
)
def test_disabled_recorder_writes_neither_lines_nor_warnings(
    logs, action: str, category: str, fields: dict[str, Any]
) -> None:
    usage_event.configure(False)
    emit(action, category, visitor=MARK, logged_in=False, **fields)
    assert (event_lines(logs), warnings(logs)) == ([], [])
