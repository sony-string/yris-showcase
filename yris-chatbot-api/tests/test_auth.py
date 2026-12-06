"""AT 검증(SPEC §2.1) — 케이스 1~8·105. 108은 test_submit.py."""

from __future__ import annotations

import time
import uuid

import pytest
from app.episode_recall.auth import AccessTokenVerifier, derive_key

from tests.support.asserts import assert_problem
from tests.support.harness import Harness, base_env, chat_fields, message, new_chat_id, now_ms
from tests.support.tokens import ACCESS_SECRET, REFRESH_SECRET, access_token, bearer, refresh_token, sign

NOW = 1_800_000_000.0


def verifier(clock: float = NOW) -> AccessTokenVerifier:
    return AccessTokenVerifier(ACCESS_SECRET, clock=lambda: clock)


def claims(**extra: object) -> dict[str, object]:
    out: dict[str, object] = {
        "sub": "0b8f7c2e-1a2b-4c3d-8e9f-0123456789ab",
        "iat": int(NOW),
        "exp": int(NOW) + 600,
    }
    out.update(extra)
    return out


def test_derive_key_matches_core_api_sha256_of_utf8() -> None:
    import hashlib

    assert derive_key("키-secret") == hashlib.sha256("키-secret".encode()).digest()


@pytest.mark.case(1)
def test_verify_valid_token_returns_lowercase_uid() -> None:
    token = sign(claims(sub="0B8F7C2E-1A2B-4C3D-8E9F-0123456789AB"))
    assert verifier().uid_from_header(f"Bearer {token}") == "0b8f7c2e-1a2b-4c3d-8e9f-0123456789ab"


@pytest.mark.case(2)
@pytest.mark.parametrize(
    "header",
    [None, "", "bearer x", "Token x", "Bearer", "Bearer "],
    ids=["none", "empty", "lower", "token", "bare", "blank"],
)
def test_verify_header_missing_or_wrong_prefix_rejected(header: str | None) -> None:
    assert verifier().uid_from_header(header) is None


@pytest.mark.case(2)
def test_verify_lowercase_bearer_prefix_rejected_even_with_valid_token() -> None:
    token = sign(claims())
    assert verifier().uid_from_header(f"bearer {token}") is None


@pytest.mark.case(3)
@pytest.mark.parametrize(
    "token",
    [
        sign(claims(), secret=REFRESH_SECRET),
        sign(claims(), secret="some-random-key"),
        sign(claims(), secret=ACCESS_SECRET, raw_key=True),
        sign(claims(), alg="none"),
        sign(claims(), alg="HS512"),
        sign(claims(), alg="HS384"),
    ],
    ids=["rt-key", "random-key", "raw-key-not-derived", "alg-none", "alg-hs512", "alg-hs384"],
)
def test_verify_wrong_signature_or_algorithm_rejected(token: str) -> None:
    assert verifier().verify(token) is None


@pytest.mark.case(3)
def test_verify_core_api_refresh_token_rejected() -> None:
    """core-api v0.0.10 RT({sub, jti, iat, exp}, RT 키) — 서명과 `jti` 두 겹으로 막힌다."""
    rt = refresh_token(str(uuid.uuid4()))
    assert AccessTokenVerifier(ACCESS_SECRET).verify(rt) is None


@pytest.mark.case(3)
@pytest.mark.parametrize(
    "token",
    ["abc", "a.b", "a.b.c.d", "!!.@@.##", "e30.e30.", "W10.W10.abc"],
    ids=["one", "two", "four", "junk", "empty-sig", "array"],
)
def test_verify_malformed_token_rejected(token: str) -> None:
    assert verifier().verify(token) is None


@pytest.mark.case(4)
@pytest.mark.parametrize(
    ("exp", "present"),
    [(int(NOW), True), (int(NOW) - 1, True), (None, False), ("9999999999", True), (True, True)],
    ids=["exp-now", "exp-minus-1", "no-exp", "exp-string", "exp-bool"],
)
def test_verify_expired_or_missing_exp_rejected(exp: object, present: bool) -> None:
    body = claims()
    if present:
        body["exp"] = exp
    else:
        body.pop("exp")
    assert verifier().verify(sign(body)) is None


@pytest.mark.case(4)
def test_verify_exp_one_second_ahead_accepted_zero_tolerance() -> None:
    assert verifier().verify(sign(claims(exp=int(NOW) + 1))) is not None
    assert verifier(clock=NOW + 1).verify(sign(claims(exp=int(NOW) + 1))) is None


@pytest.mark.case(5)
@pytest.mark.parametrize(
    "extra", [{"jti": "abc"}, {"purpose": "onboarding"}, {"jti": None}], ids=["jti", "purpose", "jti-null"]
)
def test_verify_forbidden_claim_rejected(extra: dict[str, object]) -> None:
    assert verifier().verify(sign(claims(**extra))) is None


@pytest.mark.case(6)
@pytest.mark.parametrize(
    "sub",
    [
        "123",
        "",
        None,
        123,
        "0b8f7c2e1a2b4c3d8e9f0123456789ab",
        "{0b8f7c2e-1a2b-4c3d-8e9f-0123456789ab}",
        "0b8f7c2e-1a2b-4c3d-8e9f-0123456789ab\n",  # 정규식 `$`는 끝 개행 앞에서도 맞는다
        " 0b8f7c2e-1a2b-4c3d-8e9f-0123456789ab",
    ],
    ids=["digits", "empty", "null", "int", "no-hyphen", "braces", "trailing-newline", "leading-space"],
)
def test_verify_sub_not_uuid_rejected(sub: object) -> None:
    assert verifier().verify(sign(claims(sub=sub))) is None


@pytest.mark.case(105)
@pytest.mark.parametrize(
    "extra",
    [{"iat": int(NOW) + 5}, {"nbf": int(NOW) + 5}, {"iss": "someone"}, {"aud": ["x", "y"]}],
    ids=["iat-future", "nbf-future", "iss", "aud"],
)
def test_verify_ignores_iat_nbf_iss_aud(extra: dict[str, object]) -> None:
    assert verifier().verify(sign(claims(**extra))) is not None


# ── 엔드포인트(실 Redis) ─────────────────────────────────────────


@pytest.mark.redis
@pytest.mark.case(1)
async def test_quota_get_with_valid_token_returns_200(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        response = await h.quota()
    assert response.status_code == 200


@pytest.mark.redis
@pytest.mark.case(105)
async def test_quota_get_with_future_iat_nbf_and_foreign_iss_aud_returns_200(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        now = int(time.time())
        token = sign({"sub": h.uid, "exp": now + 600, "iat": now + 5, "nbf": now + 5, "iss": "x", "aud": "y"})
        response = await h.quota(token=token)
    assert response.status_code == 200


@pytest.mark.redis
@pytest.mark.case(2, 3, 4, 5, 6)
@pytest.mark.parametrize(
    "authorization",
    [
        None,
        "bearer x",
        "Token x",
        "Bearer " + sign({"sub": str(uuid.uuid4()), "exp": 9999999999}, secret=REFRESH_SECRET),
        "Bearer " + sign({"sub": str(uuid.uuid4()), "exp": 9999999999}, alg="none"),
        "Bearer " + sign({"sub": str(uuid.uuid4()), "exp": 1}),
        "Bearer " + sign({"sub": str(uuid.uuid4()), "exp": 9999999999, "jti": "x"}),
        "Bearer " + sign({"sub": "123", "exp": 9999999999}),
    ],
    ids=["missing", "lower-bearer", "token-scheme", "rt-key", "alg-none", "expired", "jti", "sub-digits"],
)
async def test_endpoints_reject_bad_token_without_touching_redis_or_engine(
    admin, redis_url, authorization
) -> None:
    headers = {} if authorization is None else {"Authorization": authorization}
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        responses = [
            await h.client.get("/v1/episode-recall/quota", headers=headers),
            await h.post(chat, message(), headers=headers),
            await h.get_chat(chat, headers=headers),
        ]
        for response in responses:
            assert_problem(response, 401, "unauthenticated")
        assert sum(h.gw.calls.values()) == 0
        assert h.engine.calls == []
        assert h.services.job_slots.in_use == 0


@pytest.mark.redis
@pytest.mark.case(3)
async def test_endpoints_reject_core_api_refresh_token_as_bearer(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        response = await h.quota(token=refresh_token(h.uid))
        assert_problem(response, 401, "unauthenticated")
        assert sum(h.gw.calls.values()) == 0


@pytest.mark.redis
@pytest.mark.case(7)
async def test_post_without_token_and_bad_body_returns_401_not_400(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        response = await h.post("not-a-uuid", b"{not json", headers={})
    assert_problem(response, 401, "unauthenticated")


@pytest.mark.redis
@pytest.mark.case(8)
async def test_expired_token_mid_conversation_leaves_record_job_and_counts_unchanged(
    admin, redis_url
) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        deadline = now_ms() + 30_000
        await admin.seed_chat(
            h.uid,
            chat,
            chat_fields(
                seqs=[{"status": "running", "textHash": "h", "deadlineAt": deadline, "traceId": "t"}]
            ),
        )
        await admin.seed_quota(h.uid, used=2)
        before_chat = await admin.chat(h.uid, chat)
        before_quota = await admin.quota(h.uid)
        expired = sign({"sub": h.uid, "exp": int(time.time()) - 1})
        post = await h.post(chat, message(seq=2), headers=bearer(expired))
        get = await h.get_chat(chat, headers=bearer(expired))
        assert_problem(post, 401, "unauthenticated")
        assert_problem(get, 401, "unauthenticated")
        assert await admin.chat(h.uid, chat) == before_chat
        assert await admin.quota(h.uid) == before_quota
        assert h.engine.calls == []
        assert not h.services.runner.tasks.jobs
        assert sum(h.gw.calls.values()) == 0


@pytest.mark.redis
async def test_valid_token_uid_is_lowercased_for_keys(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        token = access_token(h.uid.upper())
        chat = new_chat_id()
        response = await h.post(chat, message(), token=token)
        assert response.status_code == 202
        await h.drain()
        assert await admin.chat(h.uid, chat)
