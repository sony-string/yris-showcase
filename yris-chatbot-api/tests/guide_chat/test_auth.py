"""AT 검증과 401(SPEC-FDH-12-chatbot-api §2 「인증과 인가」 · §3.2) — 케이스 1~4.

검증기는 `app/episode_recall/auth.py`(FDH-256 브랜치와 같은 파일)다. 401은 DB · Redis · 엔진보다 앞이라
엔드포인트 시험도 저장소 없이 돈다.
"""

from __future__ import annotations

import uuid

import httpx
import pytest
from app.episode_recall.auth import AccessTokenVerifier

from tests.guide_chat.support import Harness, message
from tests.support.tokens import ACCESS_SECRET, REFRESH_SECRET, access_token, bearer, refresh_token, sign

NOW = 1_800_000_000.0
UID = "0b8f7c2e-1a2b-4c3d-8e9f-0123456789ab"


def verifier() -> AccessTokenVerifier:
    return AccessTokenVerifier(ACCESS_SECRET, clock=lambda: NOW)


def claims(**extra: object) -> dict[str, object]:
    return {"sub": UID, "iat": int(NOW), "exp": int(NOW) + 600} | extra


@pytest.mark.case(1)
def test_verify_core_api_signed_token_returns_sub_as_uid() -> None:
    assert verifier().uid_from_header(f"Bearer {sign(claims(sub=UID.upper()))}") == UID


@pytest.mark.case(2)
@pytest.mark.parametrize(
    "header",
    [
        None,
        "Bearer ",
        "Bearer " + sign(claims(), secret="some-other-secret"),
        "Bearer " + sign(claims(), raw_key=True),
        "Bearer " + sign(claims(exp=int(NOW))),
        "Bearer " + sign({"sub": UID}),
    ],
    ids=["no-header", "blank", "wrong-secret", "raw-key-not-derived", "expired", "no-exp"],
)
def test_verify_missing_header_bad_signature_or_expired_rejected(header: str | None) -> None:
    assert verifier().uid_from_header(header) is None


@pytest.mark.case(3)
@pytest.mark.parametrize("alg", ["none", "HS512"], ids=["none", "hs512"])
def test_verify_tampered_alg_rejected(alg: str) -> None:
    assert verifier().verify(sign(claims(), alg=alg)) is None


@pytest.mark.case(4)
@pytest.mark.parametrize(
    "token",
    [sign(claims(jti="x")), sign(claims(purpose="onboarding")), sign(claims(jti="x"), secret=REFRESH_SECRET)],
    ids=["jti", "purpose", "refresh-token"],
)
def test_verify_refresh_or_ticket_shaped_token_rejected(token: str) -> None:
    assert verifier().verify(token) is None


def _calls(h: Harness, headers: dict[str, str]) -> list[httpx.Request]:
    chat = str(uuid.uuid4())
    return [
        h.client.build_request("GET", "/v1/chat/conversation/42", headers=headers),
        h.client.build_request("GET", f"/v1/chat/{chat}", headers=headers),
        h.client.build_request("POST", f"/v1/chat/{chat}/send", json=message(), headers=headers),
        h.client.build_request("POST", "/v1/chat/newChat/42/send", json=message(), headers=headers),
        h.client.build_request("GET", f"/v1/chat/{chat}/turns/1/stream", headers=headers),
    ]


@pytest.mark.case(2, 3, 4)
@pytest.mark.parametrize(
    "authorization",
    [
        "Bearer " + sign({"sub": UID, "exp": 9999999999}, secret="some-other-secret"),
        "Bearer " + sign({"sub": UID, "exp": 1}),
        "Bearer " + sign({"sub": UID, "exp": 9999999999}, alg="none"),
        "Bearer " + sign({"sub": UID, "exp": 9999999999}, alg="HS512"),
        "Bearer " + sign({"sub": UID, "exp": 9999999999, "jti": "x"}),
        "Bearer " + sign({"sub": UID, "exp": 9999999999, "purpose": "ticket"}),
        "Bearer " + refresh_token(UID),
    ],
    ids=["wrong-secret", "expired", "alg-none", "alg-hs512", "jti", "purpose", "refresh-token"],
)
async def test_every_endpoint_rejects_bad_token_with_401_before_touching_stores(authorization: str) -> None:
    # 방문자 번호가 함께 있어도 방문자로 내려가지 않는다(LD-25). AT가 없으면 visitor 케이스 4.
    headers = {"Authorization": authorization, "X-Yris-Visitor-Id": str(uuid.uuid4())}
    async with Harness() as h:  # 저장소 없음 — 401보다 먼저 닿으면 시험이 터진다
        responses = [await h.client.send(request) for request in _calls(h, headers)]
        assert [r.status_code for r in responses] == [401] * 5
        assert {r.json()["type"] for r in responses} == {"unauthenticated"}
        assert {r.headers["content-type"] for r in responses} == {"application/problem+json"}
        assert h.engine.calls == []
        assert h.quota.admits == []


@pytest.mark.case(2)
async def test_bad_token_wins_over_malformed_path_and_body() -> None:
    async with Harness() as h:
        response = await h.client.post(
            "/v1/chat/not-a-uuid/send", content=b"{not json", headers={"Authorization": "Bearer x"}
        )
    assert response.status_code == 401


@pytest.mark.pg
@pytest.mark.case(1)
async def test_endpoint_with_valid_token_reads_as_its_sub(pool) -> None:
    async with Harness(pool) as h:
        await h.seed_conversation(uid=UID, title="내 대화")
        mine = await h.client.get("/v1/chat/conversation/42", headers=bearer(access_token(UID.upper())))
        other = await h.list()
    assert [c["title"] for c in mine.json()["conversations"]] == ["내 대화"]
    assert other.json() == {"conversations": [], "nextCursor": None}
