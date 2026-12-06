"""한 줄 JSON 로그와 금지 내용 필터(SPEC §2.8 1~3, `backend/observability.md`).

필수 필드: `timestamp`(ISO-8601 UTC)·`level`·`service`(D-14 레포명)·`traceId`·`logger`·`message`.
추가 필드는 `logger.info(..., extra={...})`로 싣되, **금지 키는 필터가 지운다** — 개별 로그 문장의
재량에 맡기면 사람 실수 한 번이 곧 C-4 위반이다.

- 사용자 내용(발화·검색문·근거 본문·단서 요약·결과)과 비밀(AT·키·비밀번호)은 키 이름으로 막는다.
- 메시지 본문의 `Bearer …`·JWT 모양 문자열은 가린다.
- 예외는 클래스 이름만 남긴다(`error_class`). 트레이스백은 싣지 않는다 — 엔진·외부 호출 예외
  메시지에 입력 값이 섞여 올 수 있다(SPEC §2.8 3). 예상 밖 예외의 위치는 `error_where`
  (모듈·함수·줄 번호, 값 없음)로 남긴다.
- `ddtrace-run`의 로그 주입이 레코드에 넣는 `dd.trace_id`·`dd.span_id`·`dd.service`·`dd.env`·`dd.version`은
  Datadog Logs가 로그 줄을 APM 트레이스에 잇는 값이다. ddtrace는 이미 문자열을 넣지만, 정수가 와도
  JSON 소비자에서 자릿수를 잃지 않게 문자열로 고정한다. `traceId`는 그대로 앱의 W3C 값이다.
"""

from __future__ import annotations

import json
import logging
import re
import sys
import traceback
from datetime import UTC, datetime
from typing import Any

from app.episode_recall.obs.context import log_trace_id

SERVICE_NAME = "yris-chatbot-api"

# LogRecord 기본 속성 — 이것 밖의 속성이 `extra`로 들어온 필드다.
_RESERVED = frozenset(vars(logging.LogRecord("", 0, "", 0, "", (), None)).keys()) | {
    "message",
    "asctime",
    "color_message",  # uvicorn의 ANSI 색 복사본
}

# 로그에 절대 남기지 않는 키(대소문자·구분자 무시 비교).
FORBIDDEN_KEYS = frozenset(
    {
        "text",
        "texts",
        "utterance",
        "utterances",
        "input",
        "output",
        "query",
        "searchquery",
        "search_query",
        "cluesummary",
        "evidence",
        "chunktext",
        "chunk_text",
        "result",
        "body",
        "authorization",
        "token",
        "accesstoken",
        "access_token",
        "secret",
        "password",
        "apikey",
        "api_key",
        "key",
    }
)

# Datadog 로그 주입 필드의 접두사(`dd.trace_id` 등).
_DD_PREFIX = "dd."

_BEARER = re.compile(r"(?i)bearer\s+\S+")
_JWT = re.compile(r"[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}")


def _normalize(key: str) -> str:
    return key.replace("-", "").replace("_", "").lower()


_FORBIDDEN_NORMALIZED = frozenset(_normalize(k) for k in FORBIDDEN_KEYS)


def is_forbidden_key(key: str) -> bool:
    return _normalize(key) in _FORBIDDEN_NORMALIZED or key.lower() in FORBIDDEN_KEYS


def scrub_text(value: str) -> str:
    return _JWT.sub("[redacted]", _BEARER.sub("Bearer [redacted]", value))


class ContentFilter(logging.Filter):
    """금지 키 삭제 + 메시지 가림 + 예외 본문 제거(클래스 이름만)."""

    def filter(self, record: logging.LogRecord) -> bool:
        for key in list(vars(record)):
            if key not in _RESERVED and is_forbidden_key(key):
                delattr(record, key)
        message = record.getMessage()
        record.msg = scrub_text(message)
        record.args = None
        if record.exc_info and record.exc_info[1] is not None:
            exc = record.exc_info[1]
            record.error_class = type(exc).__name__
            frames = traceback.extract_tb(exc.__traceback__)
            if frames:
                last = frames[-1]
                record.error_where = f"{last.filename.rsplit('/', 1)[-1]}:{last.name}:{last.lineno}"
            record.exc_info = None
            record.exc_text = None
        record.stack_info = None
        return True


class JsonFormatter(logging.Formatter):
    def __init__(self, service: str = SERVICE_NAME) -> None:
        super().__init__()
        self._service = service

    def format(self, record: logging.LogRecord) -> str:
        payload: dict[str, Any] = {
            "timestamp": datetime.fromtimestamp(record.created, UTC)
            .isoformat(timespec="milliseconds")
            .replace("+00:00", "Z"),
            "level": _level(record.levelno),
            "service": self._service,
            "traceId": getattr(record, "trace_id_override", None) or log_trace_id.get(),
            "logger": record.name,
            "message": scrub_text(record.getMessage()),
        }
        for key, value in vars(record).items():
            if key in _RESERVED or key == "trace_id_override" or is_forbidden_key(key):
                continue
            if key.startswith(_DD_PREFIX):
                payload[key] = "" if value is None else str(value)
                continue
            payload[key] = value if isinstance(value, (str, int, float, bool, type(None))) else str(value)
        return json.dumps(payload, ensure_ascii=False)


def _level(levelno: int) -> str:
    if levelno >= logging.ERROR:
        return "ERROR"
    if levelno >= logging.WARNING:
        return "WARN"
    if levelno >= logging.INFO:
        return "INFO"
    return "DEBUG"


def build_handler(stream: Any = None) -> logging.Handler:
    handler = logging.StreamHandler(stream or sys.stdout)
    handler.setFormatter(JsonFormatter())
    handler.addFilter(ContentFilter())
    return handler


def configure_logging() -> None:
    """루트 로거를 JSON 한 줄로 바꾸고 uvicorn 로거를 루트로 모은다.

    uvicorn 접근 로그는 끈다 — 요청 요약은 관측 미들웨어가 경로 템플릿으로 남긴다(경로의
    `chatId` 값이 로그 줄마다 실리지 않게).
    """
    root = logging.getLogger()
    for existing in list(root.handlers):
        root.removeHandler(existing)
    root.addHandler(build_handler())
    root.setLevel(logging.INFO)
    for name in ("uvicorn", "uvicorn.error"):
        uv_logger = logging.getLogger(name)
        uv_logger.handlers.clear()
        uv_logger.propagate = True
    access = logging.getLogger("uvicorn.access")
    access.handlers.clear()
    access.propagate = False
    access.disabled = True
