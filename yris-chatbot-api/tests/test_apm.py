"""APM 스팬 정리(app/apm.py) — 예외는 클래스 이름만, 요청 URL은 경로 템플릿(SPEC §2.8 2·3, SD-15)."""

from __future__ import annotations

import sys

import pytest
from app import apm
from ddtrace.trace import Span

UTTERANCE = "UTTERANCE-CANARY 거인이 벽을 부수는 장면"

STACK = f"""Traceback (most recent call last):
  File "/app/app/episode_recall/recall.py", line 120, in _run
    result = await self._engine.recall(job)
  File "/app/.venv/lib/python3.12/site-packages/psycopg/cursor_async.py", line 97, in execute
    raise ex.with_traceback(None)
psycopg.errors.InvalidTextRepresentation: invalid input syntax for type integer: "{UTTERANCE}"
LINE 1: SELECT * FROM t WHERE id = '{UTTERANCE}'
                                   ^

During handling of the above exception, another exception occurred:

  + Exception Group Traceback (most recent call last):
  |   File "<frozen runpy>", line 198, in _run_module_as_main
  | ExceptionGroup: unhandled errors in a TaskGroup (1 sub-exception)
  +-+---------------- 1 ----------------
    | Traceback (most recent call last):
    |   File "/app/app/main.py", line 10, in handler
    | ValueError: {UTTERANCE}
    +------------------------------------
"""


def error_span() -> Span:
    span = Span("redis.command")
    span.set_tag("error.type", "psycopg.errors.InvalidTextRepresentation")
    span.set_tag("error.message", f'invalid input syntax for type integer: "{UTTERANCE}"')
    span.set_tag("error.stack", STACK)
    return span


def test_scrub_error_message_becomes_class_name() -> None:
    span = error_span()
    apm.ScrubSpanContent().process_trace([span])
    assert span.get_tag("error.message") == "InvalidTextRepresentation"
    assert span.get_tag("error.type") == "psycopg.errors.InvalidTextRepresentation"


def test_scrub_error_stack_keeps_only_frame_locations() -> None:
    span = error_span()
    apm.ScrubSpanContent().process_trace([span])
    assert span.get_tag("error.stack") == "\n".join(
        [
            '  File "/app/app/episode_recall/recall.py", line 120, in _run',
            '  File "/app/.venv/lib/python3.12/site-packages/psycopg/cursor_async.py", line 97, in execute',
            '  |   File "<frozen runpy>", line 198, in _run_module_as_main',
            '    |   File "/app/app/main.py", line 10, in handler',
        ]
    )


@pytest.mark.parametrize(
    "line",
    [
        f'  File "/app/{UTTERANCE}.py", line 1, in f',
        f'  File "/app/a.py", line 1, in {UTTERANCE}',
        '  File "/app/a.py", line 1, in f extra',
        "ValueError: x",
        "    result = await self._engine.recall(job)",
    ],
    ids=["path-with-text", "func-with-text", "trailing-words", "message", "source"],
)
def test_frames_only_drops_lines_that_are_not_plain_frames(line: str) -> None:
    assert apm.frames_only(line) == ""


def server_span(url: str, route: str | None) -> Span:
    span = Span("fastapi.request", resource="OPTIONS /v1/episode-recall/chats/63a0f9a7-5ca9/messages")
    span.set_tag("span.kind", "server")
    span.set_tag("http.method", "OPTIONS")
    span.set_tag("http.url", url)
    if route is not None:
        span.set_tag("http.route", route)
    return span


def test_scrub_request_url_becomes_route_template() -> None:
    span = server_span(
        "http://api.yris.live/v1/episode-recall/chats/63a0f9a7-5ca9/messages?x=1",
        "/v1/episode-recall/chats/{chatId}/messages",
    )
    apm.ScrubSpanContent().process_trace([span])
    assert span.get_tag("http.url") == "http://api.yris.live/v1/episode-recall/chats/{chatId}/messages"


def test_scrub_unrouted_request_drops_path_from_url_and_resource() -> None:
    span = server_span("http://api.yris.live/v1/episode-recall/chats/63a0f9a7-5ca9/messages", None)
    apm.ScrubSpanContent().process_trace([span])
    assert span.get_tag("http.url") == "http://api.yris.live"
    assert span.resource == "OPTIONS"


def test_scrub_client_span_without_error_is_untouched() -> None:
    span = Span("http.request")
    span.set_tag("span.kind", "client")
    span.set_tag("http.url", "http://core-api.example.internal:8080/v1/anime/42/episodes")
    result = apm.ScrubSpanContent().process_trace([span])
    assert result == [span]
    assert span.get_tag("http.url") == "http://core-api.example.internal:8080/v1/anime/42/episodes"
    assert span.get_tag("error.message") is None


def test_scrub_failure_drops_whole_trace() -> None:
    class Broken:
        def get_tag(self, key: str) -> str | None:
            raise RuntimeError("boom")

        def set_tag(self, key: str, value: str | None = None) -> None:
            raise RuntimeError("boom")

    assert apm.ScrubSpanContent().process_trace([error_span(), Broken()]) == []


def test_install_without_ddtrace_run_is_noop(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delitem(sys.modules, "ddtrace.bootstrap.sitecustomize", raising=False)
    monkeypatch.setattr(apm, "_installed", False)
    apm.install()
    assert apm._installed is False
