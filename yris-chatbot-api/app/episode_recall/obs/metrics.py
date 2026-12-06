"""DogStatsD 지표(SPEC §3.8). 태그에 계정·대화 값을 넣지 않는다(SPEC §2.8 5).

SDK 없이 UDP 한 줄 프로토콜(`name:value|type|#tag:v,...`)을 직접 보낸다. 전송은 비차단이고 실패는
삼킨다 — 지표 때문에 요청이 멈추면 안 된다. 공통 태그는 `service`·`env`(DD_SERVICE·DD_ENV).
"""

from __future__ import annotations

import contextlib
import logging
import socket
from collections.abc import Mapping
from typing import Protocol

logger = logging.getLogger(__name__)

# 지표 이름(SPEC §3.8 표) — 이름은 여기 한 곳에서만 만든다.
ACCEPT = "yris.recall.accept"
JOB_FINAL = "yris.recall.job.final"
JOB_DURATION = "yris.recall.job.duration"
TRANSITION_REJECTED = "yris.recall.transition.rejected"
SETTLE_RETRY = "yris.recall.settle.retry"
POLL_WAITERS = "yris.recall.poll.waiters"
POLL_OVERFLOW = "yris.recall.poll.overflow"
HTTP_DURATION = "yris.recall.http.duration"
TRACE_FAILED = "yris.recall.trace.failed"
REDIS_ERROR = "yris.recall.redis.error"
JOB_CRASHED = "yris.recall.job.crashed"

# 태그 금지 키 — 무한 증식 값(계정·대화)은 카디널리티 폭발이자 NFR-2 위반.
_FORBIDDEN_TAGS = frozenset({"uid", "chatid", "chat_id", "user", "userid", "user_id", "traceid", "trace_id"})


class Metrics(Protocol):
    def increment(self, name: str, tags: Mapping[str, str] | None = None, value: int = 1) -> None: ...
    def gauge(self, name: str, value: float, tags: Mapping[str, str] | None = None) -> None: ...
    def histogram(self, name: str, value: float, tags: Mapping[str, str] | None = None) -> None: ...


def safe_tags(tags: Mapping[str, str] | None) -> dict[str, str]:
    if not tags:
        return {}
    return {k: str(v) for k, v in tags.items() if k.lower() not in _FORBIDDEN_TAGS}


class DogStatsdMetrics:
    def __init__(self, host: str, port: int, *, service: str, env: str) -> None:
        self._address = (host, port)
        self._constant = f"service:{service},env:{env}"
        self._sock: socket.socket | None = None

    def _socket(self) -> socket.socket:
        if self._sock is None:
            sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            sock.setblocking(False)
            self._sock = sock
        return self._sock

    def _send(self, name: str, value: float, kind: str, tags: Mapping[str, str] | None) -> None:
        extra = ",".join(f"{k}:{v}" for k, v in safe_tags(tags).items())
        tag_part = self._constant + ("," + extra if extra else "")
        line = f"{name}:{value:g}|{kind}|#{tag_part}"
        # 에이전트 부재·버퍼 가득 — 지표 손실은 요청 실패가 아니다.
        with contextlib.suppress(OSError):
            self._socket().sendto(line.encode(), self._address)

    def increment(self, name: str, tags: Mapping[str, str] | None = None, value: int = 1) -> None:
        self._send(name, value, "c", tags)

    def gauge(self, name: str, value: float, tags: Mapping[str, str] | None = None) -> None:
        self._send(name, value, "g", tags)

    def histogram(self, name: str, value: float, tags: Mapping[str, str] | None = None) -> None:
        self._send(name, value, "h", tags)

    def close(self) -> None:
        if self._sock is not None:
            self._sock.close()
            self._sock = None
