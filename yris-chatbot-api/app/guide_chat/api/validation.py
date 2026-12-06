"""요청 검증(SPEC-FDH-12-chatbot-api §3.2) — 형식이 어긋나면 400 `invalid-request`.

FastAPI 자동 검증은 쓰지 않는다 — 검증 순서(본문 형식 → 질문 길이)와 오류 본문 모양을 직접 정한다.
"""

from __future__ import annotations

import json
import re
import unicodedata
from dataclasses import dataclass
from typing import Any

from app.guide_chat.api.problems import ApiProblem

MAX_BODY_BYTES = 16 * 1024
MAX_QUESTION_CHARS = 500  # NFC · 코드포인트
LANGS = ("en", "ko")
BASIS_KINDS = ("view", "progress", "manual")
LIMIT_DEFAULT, LIMIT_MAX = 20, 50
_UUID = re.compile(r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
_DIGITS = re.compile(r"[0-9]{1,18}")  # BIGINT 안쪽


@dataclass(frozen=True)
class Message:
    question: str
    lang: str
    season: int
    episode: int
    kind: str
    request_id: str


def _invalid() -> ApiProblem:
    return ApiProblem("invalid-request")


def parse_uuid(raw: Any) -> str:
    if not isinstance(raw, str) or not _UUID.fullmatch(raw):
        raise _invalid()
    return raw.lower()


def parse_int(
    raw: str | None, *, minimum: int, maximum: int | None = None, default: int | None = None
) -> int:
    """경로 · 쿼리의 정수. `default`가 있으면 빠진 값을 그것으로 본다."""
    if raw is None and default is not None:
        return default
    if raw is None or not _DIGITS.fullmatch(raw):
        raise _invalid()
    value = int(raw)
    if value < minimum or (maximum is not None and value > maximum):
        raise _invalid()
    return value


def parse_limit(raw: str | None) -> int:
    return parse_int(raw, minimum=1, maximum=LIMIT_MAX, default=LIMIT_DEFAULT)


def _positive(raw: Any) -> int:
    if isinstance(raw, bool) or not isinstance(raw, int) or raw < 1:
        raise _invalid()
    return raw


def _storable(text: str) -> bool:
    """PostgreSQL text에 들어가는가 — NUL과 짝 없는 서로게이트는 못 들어간다."""
    try:
        text.encode("utf-8")
    except UnicodeEncodeError:
        return False
    return "\x00" not in text


def parse_message(body: bytes) -> Message:
    """`send` · `newChat` 본문. 모르는 필드는 무시한다."""
    try:
        data = json.loads(body)
    except (ValueError, RecursionError):
        raise _invalid() from None
    basis = data.get("basis") if isinstance(data, dict) else None
    if not isinstance(basis, dict):
        raise _invalid()
    question = data.get("question")
    if not isinstance(question, str) or not _storable(question):
        raise _invalid()
    if data.get("lang") not in LANGS or basis.get("kind") not in BASIS_KINDS:
        raise _invalid()
    message = Message(
        question=unicodedata.normalize("NFC", question).strip(),
        lang=data["lang"],
        season=_positive(basis.get("season")),
        episode=_positive(basis.get("episode")),
        kind=basis["kind"],
        request_id=parse_uuid(data.get("requestId")),
    )
    if not message.question:
        raise _invalid()
    if len(message.question) > MAX_QUESTION_CHARS:
        raise ApiProblem("question-too-long")
    return message
