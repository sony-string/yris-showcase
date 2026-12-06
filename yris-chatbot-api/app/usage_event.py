"""이용 사건 기록기 — 전용 로거 `yris.event`에 사건 줄을 JSON 한 줄로 남긴다.

- 줄은 운영 로그와 같은 루트 핸들러(JSON 포맷터 · 금지 내용 필터)를 탄다. 로그 경로가 로거 이름으로
  사건 줄만 골라 따로 보관한다.
- 칸은 공통 칸과 사건마다 정한 칸뿐이다(`_FIELDS`). 표 밖의 칸 · 값이 오면 줄을 남기지 않고 운영 로거에
  경고만 남긴다 — 질문 · 답 · 회원 번호 같은 값이 실수로 실리지 않게 기록기가 막는다.
- 기록은 켜기 설정(`configure`)이 참일 때만 한다. 기본은 꺼짐이다.
- 기록기 안의 어떤 실패도 호출자에게 넘기지 않는다 — 응답 · 턴 저장 · 차감은 사건 기록과 무관하게 간다.

방문자 번호와 출처(`visitor_from`)도 여기서 정한다. 기록 거부 신호(`Sec-GPC: 1` · `X-Yris-No-Track: 1`)가
있으면 번호 없이 `opted_out`으로 적는다. 챗봇은 번호를 발급하지 않으므로 `new` 출처는 없다.
"""

from __future__ import annotations

import logging
import re
import uuid
from collections.abc import Callable, Iterable
from contextlib import suppress
from dataclasses import dataclass
from typing import Any, Literal

from starlette.requests import HTTPConnection

logger = logging.getLogger(__name__)
_events = logging.getLogger("yris.event")

COOKIE = "yris_vid"
HEADER = "x-yris-visitor-id"
NO_TRACK_HEADER = "x-yris-no-track"
GPC_HEADER = "sec-gpc"
EXTENSION_PREFIX = "chrome-extension://"

# 8-4-4-4-12 16진만 — core-api 방문자 번호 필터와 같은 규칙(짧은 묶음을 0으로 채워 받지 않는다).
VISITOR_ID = re.compile(r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

Source = Literal["cookie", "header", "opted_out"]
Client = Literal["web", "extension"]


@dataclass(frozen=True)
class Visitor:
    """사건 줄의 방문자 칸 — 번호(소문자) · 출처 · 웹/확장 구분. 모르면 None."""

    id: str | None
    source: Source | None
    client: Client | None


NO_VISITOR = Visitor(None, None, None)


def parse_visitor_id(raw: str | None) -> str | None:
    """형식이 맞으면 소문자 번호, 아니면 None."""
    return raw.lower() if raw is not None and VISITOR_ID.fullmatch(raw) else None


def _web_origins(origins: Iterable[str]) -> frozenset[str]:
    return frozenset(o for o in origins if o.startswith(("http://", "https://")) and "*" not in o)


def client_of(origin: str | None, origins: Iterable[str], sec_fetch_site: str | None = None) -> Client | None:
    """`Origin`으로 웹 · 확장을 가른다 — 확장 접두어를 먼저 본다(허용 목록에 든 확장도 `extension`).

    크롬은 확장 프로그램이 보내는 GET에 `Origin`을 싣지 않고 `Sec-Fetch-Site: none`만 붙인다.
    그래서 `Origin`이 없으면 `Sec-Fetch-Site`가 `none`일 때만 확장으로 본다.
    """
    if origin is None:
        return "extension" if sec_fetch_site == "none" else None
    if origin.startswith(EXTENSION_PREFIX):
        return "extension"
    return "web" if origin in _web_origins(origins) else None


def opted_out(conn: HTTPConnection) -> bool:
    headers = conn.headers
    return headers.get(GPC_HEADER) == "1" or headers.get(NO_TRACK_HEADER) == "1"


def visitor_from(conn: HTTPConnection, web_origins: frozenset[str]) -> Visitor:
    """기록 거부 → 쿠키 → 헤더 순. `web_origins`는 CORS 허용 목록 그대로 받는다(거르기는 여기서)."""
    client = client_of(conn.headers.get("origin"), web_origins, conn.headers.get("sec-fetch-site"))
    if opted_out(conn):
        return Visitor(None, "opted_out", client)
    cookie = parse_visitor_id(conn.cookies.get(COOKIE))
    if cookie is not None:
        return Visitor(cookie, "cookie", client)
    header = parse_visitor_id(conn.headers.get(HEADER))
    if header is not None:
        return Visitor(header, "header", client)
    return Visitor(None, None, client)


# ── 켜기 설정 ────────────────────────────────────────────────────

_enabled = False


def configure(enabled: bool) -> None:
    global _enabled  # noqa: PLW0603 - 앱 조립이 설정 값으로 한 번 정한다
    _enabled = enabled


# ── 사건 표 ──────────────────────────────────────────────────────


class InvalidUsageEvent(ValueError):
    """사건 표 · 칸 형식 위반 — 코드 결함이다. 줄은 버린다."""


def _positive_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool) and value >= 1


def _turn(value: Any) -> bool:
    return _positive_int(value) and value <= 5


def _one_of(*allowed: str) -> Callable[[Any], bool]:
    values = frozenset(allowed)
    return lambda value: isinstance(value, str) and value in values


GUIDE_CHAT_ANSWER = ("done", "aborted", "error")
FINDER_ANSWER = ("candidates", "need_more", "exhausted", "off_topic", "unsupported", "error", "timed_out")

_FIELDS: dict[tuple[str, str], dict[str, Callable[[Any], bool]]] = {
    ("guide_chat", "open"): {"anime_id": _positive_int},
    ("guide_chat", "ask"): {"anime_id": _positive_int},
    ("guide_chat", "ask_rejected"): {
        "anime_id": _positive_int,
        "outcome": _one_of("visitor_limit", "quota_exhausted"),
    },
    ("guide_chat", "answer"): {"outcome": _one_of(*GUIDE_CHAT_ANSWER)},
    ("episode_finder", "ask"): {"anime_id": _positive_int, "turn": _turn},
    ("episode_finder", "answer"): {"outcome": _one_of(*FINDER_ANSWER), "turn": _turn},
}

_SOURCES = frozenset({"cookie", "header", "opted_out"})
_CLIENTS = frozenset({"web", "extension"})


def _validate(action: str, category: str, visitor: Visitor, logged_in: Any, fields: dict[str, Any]) -> None:
    spec = _FIELDS.get((action, category))
    if spec is None or set(fields) != set(spec):
        raise InvalidUsageEvent
    if not all(check(fields[name]) for name, check in spec.items()):
        raise InvalidUsageEvent
    if not isinstance(logged_in, bool):
        raise InvalidUsageEvent
    if visitor.id is not None and (not isinstance(visitor.id, str) or not VISITOR_ID.fullmatch(visitor.id)):
        raise InvalidUsageEvent
    if visitor.source is not None and visitor.source not in _SOURCES:
        raise InvalidUsageEvent
    if visitor.client is not None and visitor.client not in _CLIENTS:
        raise InvalidUsageEvent


def emit(action: str, category: str, *, visitor: Visitor, logged_in: bool, **fields: Any) -> None:
    """사건 줄 하나. 꺼져 있으면 아무것도 하지 않는다. 어떤 예외도 밖으로 내지 않는다."""
    if not _enabled:
        return
    try:
        _validate(action, category, visitor, logged_in, fields)
        _events.info(
            f"{action}.{category}",
            extra={
                "event_id": str(uuid.uuid4()),
                "action": action,
                "category": category,
                "visitor_id": visitor.id,
                "visitor_source": visitor.source,
                "logged_in": logged_in,
                "client": visitor.client,
                **fields,
            },
        )
    except Exception as exc:
        with suppress(Exception):  # 운영 로그마저 실패하면 조용히 버린다
            logger.warning(
                "이용 사건 버림",
                extra={"action": str(action), "category": str(category), "error_class": type(exc).__name__},
            )
