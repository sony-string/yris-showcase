"""요청 상관관계 ID(W3C `traceparent`) — 로그 `traceId` 필드의 원천(SPEC §2.8 4).

`contextvars`에 둬서 작업 태스크가 접수 POST의 값을 이어받는다: `asyncio.create_task`는 만드는
순간의 컨텍스트를 복사한다. 대화 해시·Langfuse의 `traceId`(UUID v4)와는 다른 값이다(SPEC §1 용어).
"""

from __future__ import annotations

import re
import secrets
from contextvars import ContextVar
from dataclasses import dataclass

_TRACEPARENT = re.compile(r"^([0-9a-f]{2})-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})$")
_ZERO_TRACE = "0" * 32
_ZERO_SPAN = "0" * 16

log_trace_id: ContextVar[str | None] = ContextVar("log_trace_id", default=None)


@dataclass(frozen=True)
class TraceContext:
    trace_id: str  # 32 hex — 로그 `traceId`
    span_id: str  # 16 hex — 이 서버 구간
    flags: str

    def header(self) -> str:
        return f"00-{self.trace_id}-{self.span_id}-{self.flags}"


def continue_or_start(header: str | None) -> TraceContext:
    """받은 `traceparent`를 이어받고(trace-id 유지·새 span-id), 없거나 틀리면 새로 만든다."""
    if header:
        match = _TRACEPARENT.match(header.strip().lower())
        if match:
            version, trace_id, parent_id, flags = match.groups()
            if version != "ff" and trace_id != _ZERO_TRACE and parent_id != _ZERO_SPAN:
                return TraceContext(trace_id=trace_id, span_id=secrets.token_hex(8), flags=flags)
    return TraceContext(trace_id=secrets.token_hex(16), span_id=secrets.token_hex(8), flags="01")
