"""ASGI 층 셋 — 바깥부터 CORS → 관측 → 예외 500 → 라우터(SPEC §2.9 4).

Starlette의 `ServerErrorMiddleware`는 사용자 미들웨어보다 바깥이라, 거기서 만든 500에는 CORS 헤더가
붙지 않는다. 그래서 예외를 500으로 바꾸는 층을 CORS 안쪽에 따로 둔다 — 처리 못 한 예외의 500까지
허용 출처·자격 증명 헤더가 실린다(케이스 80). 셋 다 순수 ASGI다(`BaseHTTPMiddleware`는 요청 태스크
취소·스트리밍과 얽힌다).
"""

from __future__ import annotations

import logging
import time
from collections.abc import Iterable
from typing import Any

from starlette.datastructures import Headers, MutableHeaders
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from app.episode_recall.api.problems import blank_response
from app.episode_recall.obs import metrics as m
from app.episode_recall.obs.context import continue_or_start, log_trace_id
from app.episode_recall.obs.metrics import Metrics

logger = logging.getLogger("app.episode_recall.http")

CORS_METHODS = "GET, POST, OPTIONS"
# 뒤 둘 = 가이드 챗봇 방문자 번호 · 이용 사건 기록 거부 표시
CORS_REQUEST_HEADERS = "Authorization, Content-Type, X-Yris-Visitor-Id, X-Yris-No-Track"
CORS_EXPOSE_HEADERS = "Retry-After, traceparent"
CORS_MAX_AGE = "600"


class CorsMiddleware:
    """허용 출처 정확 일치·자격 증명 허용(SPEC §2.9 2~3). 허용 밖 출처에는 CORS 헤더를 하나도 싣지 않는다."""

    def __init__(self, app: ASGIApp, allowed_origins: Iterable[str]) -> None:
        self.app = app
        self.allowed = frozenset(allowed_origins)

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        headers = Headers(scope=scope)
        origin = headers.get("origin")
        preflight = scope["method"] == "OPTIONS" and "access-control-request-method" in headers
        if origin is None:
            await self.app(scope, receive, send)
            return
        allowed = origin in self.allowed
        if preflight:
            # 사전 요청은 인증 없이 여기서 끝낸다(401 아님, 케이스 78). 노출 헤더는 실요청 응답이 쓰지만
            # 케이스 78 문구대로 사전 요청 응답에도 싣는다.
            if allowed:
                response_headers = [
                    (b"access-control-allow-origin", origin.encode()),
                    (b"access-control-allow-credentials", b"true"),
                    (b"access-control-allow-methods", CORS_METHODS.encode()),
                    (b"access-control-allow-headers", CORS_REQUEST_HEADERS.encode()),
                    (b"access-control-expose-headers", CORS_EXPOSE_HEADERS.encode()),
                    (b"access-control-max-age", CORS_MAX_AGE.encode()),
                    (b"vary", b"Origin"),
                    (b"content-length", b"0"),
                ]
                await send({"type": "http.response.start", "status": 204, "headers": response_headers})
            else:
                await send(
                    {
                        "type": "http.response.start",
                        "status": 403,
                        "headers": [(b"content-length", b"0"), (b"vary", b"Origin")],
                    }
                )
            await send({"type": "http.response.body", "body": b""})
            return
        if not allowed:
            await self.app(scope, receive, send)
            return

        async def send_with_cors(message: Message) -> None:
            if message["type"] == "http.response.start":
                response_headers = MutableHeaders(scope=message)
                response_headers["Access-Control-Allow-Origin"] = origin
                response_headers["Access-Control-Allow-Credentials"] = "true"
                response_headers["Access-Control-Expose-Headers"] = CORS_EXPOSE_HEADERS
                response_headers.add_vary_header("Origin")
            await send(message)

        await self.app(scope, receive, send_with_cors)


class ObservabilityMiddleware:
    """`traceparent` 이어받기·응답 헤더, 요청 요약 로그, `yris.recall.http.duration`(SPEC §2.8 4·§3.8)."""

    def __init__(self, app: ASGIApp, metrics: Metrics) -> None:
        self.app = app
        self.metrics = metrics

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        trace = continue_or_start(Headers(scope=scope).get("traceparent"))
        token = log_trace_id.set(trace.trace_id)
        started = time.perf_counter()
        status_holder: dict[str, Any] = {"status": 499}

        async def send_with_trace(message: Message) -> None:
            if message["type"] == "http.response.start":
                status_holder["status"] = message["status"]
                MutableHeaders(scope=message)["traceparent"] = trace.header()
            await send(message)

        try:
            await self.app(scope, receive, send_with_trace)
        finally:
            elapsed = time.perf_counter() - started
            route = scope.get("route")
            route_path = getattr(route, "path", None) or "unmatched"
            status = status_holder["status"]
            self.metrics.histogram(m.HTTP_DURATION, elapsed, {"route": route_path, "status": str(status)})
            logger.info(
                "요청 처리",
                extra={
                    "method": scope["method"],
                    "route": route_path,
                    "status": status,
                    "duration_ms": round(elapsed * 1000, 1),
                },
            )
            log_trace_id.reset(token)


class CatchAllMiddleware:
    """처리 못 한 예외 → 500 `about:blank`(detail 없음). 로그에는 예외 클래스 이름만."""

    def __init__(self, app: ASGIApp) -> None:
        self.app = app

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        started = {"value": False}

        async def send_tracking(message: Message) -> None:
            if message["type"] == "http.response.start":
                started["value"] = True
            await send(message)

        try:
            await self.app(scope, receive, send_tracking)
        except Exception as exc:
            # 필터가 트레이스백을 떼고 클래스 이름·위치만 남긴다(obs.logging.ContentFilter).
            logger.error(
                "처리 못 한 예외", exc_info=exc, extra={"route": getattr(scope.get("route"), "path", None)}
            )
            if started["value"]:
                raise
            response = blank_response(500, scope.get("path", ""))
            await response(scope, receive, send)
