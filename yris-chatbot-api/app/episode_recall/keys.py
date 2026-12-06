"""Redis 키(ARCH §4 1)) — 키에는 토큰의 `uid`와 검증한 `chatId`만 들어간다(SPEC §5.1)."""

from __future__ import annotations


def chat_key(uid: str, chat_id: str) -> str:
    return f"recall:chat:{uid}:{chat_id}"


def quota_key(uid: str) -> str:
    return f"recall:quota:{uid}"


def resv_key(uid: str) -> str:
    return f"recall:resv:{uid}"
