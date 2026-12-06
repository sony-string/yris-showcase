"""시험용 JWT 서명 — core-api AT·RT 발급기와 같은 방식(HS256·SHA-256 유도 키)."""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import time
import uuid
from typing import Any

ACCESS_SECRET = "test-access-signing-secret"
REFRESH_SECRET = "test-refresh-signing-secret"  # core-api v0.0.10부터 AT와 다른 키


def _b64(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def sign(
    claims: dict[str, Any], *, secret: str = ACCESS_SECRET, alg: str = "HS256", raw_key: bool = False
) -> str:
    header = {"alg": alg}
    head = _b64(json.dumps(header, separators=(",", ":")).encode())
    body = _b64(json.dumps(claims, separators=(",", ":")).encode())
    key = secret.encode() if raw_key else hashlib.sha256(secret.encode()).digest()
    digest = {"HS256": hashlib.sha256, "HS512": hashlib.sha512, "HS384": hashlib.sha384}.get(
        alg, hashlib.sha256
    )
    signature = "" if alg == "none" else _b64(hmac.new(key, f"{head}.{body}".encode(), digest).digest())
    return f"{head}.{body}.{signature}"


def access_token(uid: str | None = None, *, ttl_s: int = 600, **extra: Any) -> str:
    now = int(time.time())
    claims: dict[str, Any] = {"sub": uid or str(uuid.uuid4()), "iat": now, "exp": now + ttl_s}
    claims.update(extra)
    return sign(claims)


def refresh_token(uid: str) -> str:
    """core-api RT 모양 — {sub, jti, iat, exp}, RT 키로 서명."""
    now = int(time.time())
    return sign(
        {"sub": uid, "jti": str(uuid.uuid4()), "iat": now, "exp": now + 1209600}, secret=REFRESH_SECRET
    )


def bearer(token: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}"}
