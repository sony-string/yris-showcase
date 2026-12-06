"""Datadog APM 스팬 정리 — 이미지가 `ddtrace-run`으로 뜰 때만 건다(Dockerfile).

트레이스에도 로그·지표와 같은 선을 긋는다(SPEC-FDH-112-api §2.8 2·3, SD-15 — 발화는 Redis 대화 해시와
Langfuse에만 남는다):

- 예외는 클래스 이름만: `error.message`를 예외 클래스 이름으로 바꾸고, `error.stack`에는 프레임 위치
  (`File "…", line N, in 함수`)만 남긴다. 엔진·외부 호출·DB 예외 메시지에 입력 값이 섞여 올 수 있다.
- 요청 스팬의 `http.url`은 경로 템플릿으로 바꾼다. 경로의 `chatId` 값이 스팬마다 실리지 않게 하려는
  것이고, 로그 요청 요약과 같은 규칙이다(`obs/logging.py`). 라우트에 닿지 않은 요청(CORS 사전 요청·404)은
  템플릿이 없어 경로를 떼고 리소스 이름을 메서드만 남긴다. ddtrace는 그 리소스에 실제 경로를 쓴다.

Redis 명령 인자(발화가 실린다)는 여기서 다루지 않는다. Dockerfile의 `DD_REDIS_CMD_MAX_LENGTH`가 자른다.
정리하다가 예외가 나면 그 트레이스를 버린다. ddtrace는 처리기 예외를 삼키고 원본을 그대로 보내기 때문이다.
"""

from __future__ import annotations

import re
import sys
from collections.abc import Sequence
from typing import Any, Protocol
from urllib.parse import urlsplit, urlunsplit

ERROR_TYPE = "error.type"
ERROR_MSG = "error.message"
ERROR_STACK = "error.stack"
HTTP_URL = "http.url"
HTTP_ROUTE = "http.route"
HTTP_METHOD = "http.method"
SPAN_KIND = "span.kind"

# 프레임 위치 줄만 통과시킨다. 경로와 함수 이름은 공백 없는 ASCII만 허용한다. 예외 메시지 줄
# (`ValueError: …`)과 소스 줄은 이 모양이 아니라서 걸러진다. 예외 그룹 프레임의 `|` 앞머리도 받는다.
_FRAME = re.compile(r'^[ |+]*File "(?:[!#-~]+|<frozen [\w.]+>)", line \d+, in [!-~]+$')

# ddtrace-run(과 `import ddtrace.auto`)만 이 모듈을 싣는다. 시험·로컬 `uv run uvicorn`에는 없다.
_BOOTSTRAP_MODULE = "ddtrace.bootstrap.sitecustomize"

_installed = False


class SpanLike(Protocol):
    resource: str

    def get_tag(self, key: str) -> str | None: ...

    def set_tag(self, key: str, value: str | None = None) -> None: ...


class ScrubSpanContent:
    """ddtrace TraceFilter 규약(`process_trace`) — 끝난 스팬 묶음을 받아 정리한 묶음을 돌려준다."""

    def process_trace(self, trace: Sequence[Any]) -> list[Any]:
        try:
            for span in trace:
                _scrub(span)
        except Exception:
            return []  # 반쯤 정리된 스팬을 내보내지 않는다(빈 목록 = 이 트레이스를 버림)
        return list(trace)


def _scrub(span: SpanLike) -> None:
    if span.get_tag(ERROR_MSG) is not None:
        error_type = span.get_tag(ERROR_TYPE) or ""
        span.set_tag(ERROR_MSG, error_type.rsplit(".", 1)[-1])
    stack = span.get_tag(ERROR_STACK)
    if stack is not None:
        span.set_tag(ERROR_STACK, frames_only(stack))
    url = span.get_tag(HTTP_URL)
    if url is None or span.get_tag(SPAN_KIND) != "server":
        return  # 나가는 호출(core-api·OpenAI·Langfuse)의 URL은 그대로 둔다
    route = span.get_tag(HTTP_ROUTE)
    span.set_tag(HTTP_URL, templated_url(url, route or ""))
    if not route:
        span.resource = span.get_tag(HTTP_METHOD) or ""


def frames_only(stack: str) -> str:
    """트레이스백 문자열에서 프레임 위치 줄만 남긴다(메시지·소스 줄 제거)."""
    return "\n".join(line for line in stack.splitlines() if _FRAME.match(line))


def templated_url(url: str, route: str) -> str:
    """URL의 경로를 경로 템플릿으로 바꾸고 쿼리를 뗀다."""
    parts = urlsplit(url)
    return urlunsplit((parts.scheme, parts.netloc, route, "", ""))


def install() -> None:
    """`ddtrace-run`으로 떴을 때 전역 트레이서에 정리기를 건다. 아니면 아무것도 하지 않는다."""
    global _installed  # noqa: PLW0603 - 프로세스당 한 번(앱 팩토리가 여러 번 불려도 처리기는 하나)
    if _installed or _BOOTSTRAP_MODULE not in sys.modules:
        return
    from ddtrace.trace import tracer

    tracer.configure(trace_processors=[ScrubSpanContent()])
    _installed = True
