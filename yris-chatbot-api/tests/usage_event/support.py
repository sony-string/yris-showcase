"""이용 사건 시험 도구."""

from __future__ import annotations

from typing import Any

from tests.conftest import LogCapture

COMMON = frozenset({"event_id", "action", "category", "visitor_id", "visitor_source", "logged_in", "client"})
FORMATTER = frozenset({"timestamp", "service", "logger", "level", "message", "traceId"})
WEB = "https://yris.live"
EXTENSION = "chrome-extension://bfeeeonfknhgbggnaimejilgfcbengpn"


def event_lines(logs: LogCapture) -> list[dict[str, Any]]:
    return [line for line in logs.lines() if line["logger"] == "yris.event"]


def named(logs: LogCapture, message: str) -> list[dict[str, Any]]:
    return [line for line in event_lines(logs) if line["message"] == message]


def warnings(logs: LogCapture) -> list[dict[str, Any]]:
    return [line for line in logs.lines() if line["logger"] == "app.usage_event"]
