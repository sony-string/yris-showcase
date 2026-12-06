"""요청 검증(SPEC §2.2·§3.1). 실패는 전부 400 `invalid-request` — FastAPI 기본 422는 쓰지 않는다.

- 본문 필드는 모두 필수, 타입 변환 없음(pydantic strict: `"2"`·`true`·`2.0`을 정수로 받지 않음).
- 모르는 본문 필드는 무시.
- `chatId`는 UUID 문자열(대소문자 무관)이고 소문자로 바꿔 쓴다.
- `text`는 앞뒤 공백을 뺀 값의 코드 포인트 수가 1~500이다. 뺀 값을 해시·엔진에 넘긴다.
- 오류 본문과 로그에 입력 값을 넣지 않는다 — pydantic 오류는 어디에도 싣지 않고 버린다.
"""

from __future__ import annotations

import hashlib
import re
from dataclasses import dataclass
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, ValidationError

from app.episode_recall.api.problems import ApiProblem, invalid_request

MAX_BODY_BYTES = 16 * 1024
TEXT_MAX_CODE_POINTS = 500
_CHAT_ID = re.compile(r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")


class _MessageBody(BaseModel):
    model_config = ConfigDict(strict=True, extra="ignore")

    seq: Annotated[int, Field(ge=1, le=999)]
    animeId: Annotated[int, Field(ge=1)]
    lang: Literal["ko", "en"]
    text: str


@dataclass(frozen=True)
class MessageRequest:
    seq: int
    anime_id: int
    lang: str
    text: str  # 앞뒤 공백을 뺀 값

    @property
    def text_hash(self) -> str:
        return hashlib.sha256(self.text.encode("utf-8")).hexdigest()


def parse_chat_id(raw: str) -> str:
    if not _CHAT_ID.fullmatch(raw):
        raise invalid_request()
    return raw.lower()


def parse_message(body: bytes) -> MessageRequest:
    if len(body) > MAX_BODY_BYTES:
        raise invalid_request()
    try:
        parsed = _MessageBody.model_validate_json(body, strict=True)
    except ValidationError:
        raise invalid_request() from None
    text = parsed.text.strip()
    if not 1 <= len(text) <= TEXT_MAX_CODE_POINTS:
        raise invalid_request()
    try:
        text.encode("utf-8")
    except UnicodeEncodeError:  # 짝 없는 서로게이트(`"\ud800"`) — 해시·Redis에 실을 수 없다.
        raise invalid_request() from None
    return MessageRequest(seq=parsed.seq, anime_id=parsed.animeId, lang=parsed.lang, text=text)


__all__ = ["MAX_BODY_BYTES", "ApiProblem", "MessageRequest", "parse_chat_id", "parse_message"]
