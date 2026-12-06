"""AT 검증(SPEC §2.1, ARCH LD-2) — core-api `AccessTokenProvider`와 같은 판정에 `jti` 거절을 더한다.

- 키: `YRIS_AUTH_ACCESS_SIGNING_SECRET`의 UTF-8 바이트 SHA-256(core-api `SecretKeys.derive`).
  core-api v0.0.10부터 AT·RT 서명 키가 다르므로, RT는 서명 검증에서 떨어진다.
- 알고리즘: 헤더 `alg`가 정확히 `HS256`일 때만. `none`·HS512·RS256 등은 서명을 보기 전에 거절.
- 만료: `exp`(초, 숫자)가 없거나 현재 시각 이하이면 거절. 시계 오차 허용 0.
- `sub`: UUID(8-4-4-4-12 16진)만. 소문자로 바꾼 값이 `uid`다.
- `jti`(RT 모양)·`purpose`(티켓 모양) 클레임이 있으면 거절 — 값이 null이어도 키가 있으면 거절.
- `iat`·`nbf`·`iss`·`aud`는 보지 않는다.

라이브러리 없이 직접 검증한다: 판정 규칙이 위 목록과 1:1이어야 하고(PyJWT는 `iat`·`nbf`를 기본으로
본다), 비교는 `hmac.compare_digest`다.
"""

from __future__ import annotations

import base64
import binascii
import hashlib
import hmac
import json
import re
import time
from collections.abc import Callable
from typing import Any

BEARER_PREFIX = "Bearer "
_UUID = re.compile(r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
_FORBIDDEN_CLAIMS = ("jti", "purpose")


def derive_key(secret: str) -> bytes:
    return hashlib.sha256(secret.encode("utf-8")).digest()


def _b64url_decode(segment: str) -> bytes:
    if not segment or not re.fullmatch(r"[A-Za-z0-9_-]+", segment):
        raise ValueError("segment")
    padded = segment + "=" * (-len(segment) % 4)
    try:
        return base64.urlsafe_b64decode(padded)
    except (binascii.Error, ValueError) as exc:
        raise ValueError("segment") from exc


def _json_object(raw: bytes) -> dict[str, Any]:
    value = json.loads(raw.decode("utf-8"))
    if not isinstance(value, dict):
        raise ValueError("not an object")
    return value


class AccessTokenVerifier:
    def __init__(self, secret: str, clock: Callable[[], float] = time.time) -> None:
        self._key = derive_key(secret)
        self._clock = clock

    def uid_from_header(self, authorization: str | None) -> str | None:
        """`Authorization` 헤더 → 검증된 `uid`(소문자 UUID) 또는 None."""
        if authorization is None or not authorization.startswith(BEARER_PREFIX):
            return None
        return self.verify(authorization[len(BEARER_PREFIX) :])

    def verify(self, token: str) -> str | None:
        try:
            return self._verify(token)
        except (ValueError, UnicodeDecodeError, json.JSONDecodeError):
            return None

    def _verify(self, token: str) -> str | None:
        parts = token.split(".")
        if len(parts) != 3:
            return None
        header_b64, payload_b64, signature_b64 = parts
        header = _json_object(_b64url_decode(header_b64))
        if header.get("alg") != "HS256":
            return None
        expected = hmac.new(self._key, f"{header_b64}.{payload_b64}".encode("ascii"), hashlib.sha256).digest()
        if not hmac.compare_digest(expected, _b64url_decode(signature_b64)):
            return None
        claims = _json_object(_b64url_decode(payload_b64))
        if any(name in claims for name in _FORBIDDEN_CLAIMS):
            return None
        exp = claims.get("exp")
        if isinstance(exp, bool) or not isinstance(exp, (int, float)) or exp <= self._clock():
            return None
        sub = claims.get("sub")
        if not isinstance(sub, str) or not _UUID.fullmatch(sub):
            return None
        return sub.lower()
