"""입력 검증(SPEC §2.2·§3.1) — 케이스 9~14·101."""

from __future__ import annotations

import json

import pytest
from app.episode_recall.api.problems import ApiProblem
from app.episode_recall.api.validation import MAX_BODY_BYTES, parse_chat_id, parse_message

from tests.support.asserts import assert_problem
from tests.support.harness import Harness, base_env, message, new_chat_id


def body(**fields: object) -> bytes:
    base: dict[str, object] = {"seq": 1, "animeId": 3, "lang": "ko", "text": "장면"}
    base.update(fields)
    return json.dumps({k: v for k, v in base.items() if v is not ...}).encode()


@pytest.mark.case(9)
@pytest.mark.parametrize(
    "raw",
    [
        "abc",
        "0b8f7c2e-1a2b-4c3d-8e9f-0123456789a",
        "0b8f7c2e1a2b4c3d8e9f0123456789ab",
        "0b8f7c2e-1a2b-4c3d-8e9f-0123456789ab\n",  # 정규식 `$`는 끝 개행 앞에서도 맞는다
        "0b8f7c2e-1a2b-4c3d-8e9f-0123456789ab ",
    ],
    ids=["abc", "35", "no-hyphen", "trailing-newline", "trailing-space"],
)
def test_parse_chat_id_rejects_non_uuid(raw: str) -> None:
    with pytest.raises(ApiProblem) as info:
        parse_chat_id(raw)
    assert info.value.code == "invalid-request"


@pytest.mark.case(9)
@pytest.mark.parametrize("suffix", ["%0A", "%0D%0A"], ids=["lf", "crlf"])
async def test_endpoints_reject_chat_id_with_encoded_newline_before_redis(suffix: str) -> None:
    chat_id = "0b8f7c2e-1a2b-4c3d-8e9f-0123456789ab" + suffix
    async with Harness(base_env(None)) as h:  # Redis 127.0.0.1:1 — 검증을 지나치면 503이 된다
        responses = [await h.post(chat_id, message()), await h.get_chat(chat_id)]
        assert sum(h.gw.calls.values()) == 0
    # `instance`는 Starlette URL 파싱이 개행을 지워 요청 경로와 글자가 달라 상태·`type`만 본다.
    assert [(r.status_code, r.json()["type"]) for r in responses] == [(400, "invalid-request")] * 2


@pytest.mark.case(10)
def test_parse_chat_id_lowercases_uppercase_uuid() -> None:
    assert parse_chat_id("0B8F7C2E-1A2B-4C3D-8E9F-0123456789AB") == "0b8f7c2e-1a2b-4c3d-8e9f-0123456789ab"


@pytest.mark.case(11)
@pytest.mark.parametrize(
    ("text", "ok"),
    [
        ("   \t\n ", False),
        ("가" * 501, False),
        ("😀" * 250 + "가" * 250, True),
        ("  " + "가" * 500 + "  ", True),
        ("", False),
    ],
    ids=["blank", "501-cp", "emoji-500-cp", "500-cp-padded", "empty"],
)
def test_parse_message_text_bounds_in_code_points(text: str, ok: bool) -> None:
    if ok:
        parsed = parse_message(body(text=text))
        assert len(parsed.text) == 500
        assert parsed.text == text.strip()
    else:
        with pytest.raises(ApiProblem):
            parse_message(body(text=text))


@pytest.mark.case(12)
@pytest.mark.parametrize(
    "fields",
    [
        {"seq": 0},
        {"seq": 1000},
        {"seq": "2"},
        {"seq": True},
        {"seq": 2.0},
        {"animeId": 0},
        {"animeId": True},
        {"animeId": "3"},
        {"lang": "ja"},
        {"lang": "KO"},
        {"text": 12},
    ],
    ids=[
        "seq0",
        "seq1000",
        "seq-str",
        "seq-bool",
        "seq-float",
        "anime0",
        "anime-bool",
        "anime-str",
        "ja",
        "KO",
        "text-int",
    ],
)
def test_parse_message_rejects_type_coercion_and_ranges(fields: dict[str, object]) -> None:
    with pytest.raises(ApiProblem) as info:
        parse_message(body(**fields))
    assert info.value.code == "invalid-request"


@pytest.mark.case(13)
@pytest.mark.parametrize(
    "raw",
    [b"not json", b"[]", b"null", b'"x"', b"{", "\xff".encode("latin-1")],
    ids=["text", "array", "null", "string", "cut", "bad-utf8"],
)
def test_parse_message_rejects_non_object_json(raw: bytes) -> None:
    with pytest.raises(ApiProblem):
        parse_message(raw)


@pytest.mark.case(13)
def test_parse_message_rejects_body_over_16kib() -> None:
    raw = body(text="가") + b" " * (MAX_BODY_BYTES)
    assert len(raw) > MAX_BODY_BYTES
    with pytest.raises(ApiProblem):
        parse_message(raw)


@pytest.mark.case(14)
def test_parse_message_ignores_unknown_fields() -> None:
    assert parse_message(body(extra={"a": 1}, more=[1, 2])).seq == 1


@pytest.mark.case(101)
@pytest.mark.parametrize(
    "missing", ["seq", "text", "lang", "animeId"], ids=["seq", "text", "lang", "animeId"]
)
def test_parse_message_missing_field_rejected(missing: str) -> None:
    with pytest.raises(ApiProblem):
        parse_message(body(**{missing: ...}))


def test_parse_message_lone_surrogate_rejected() -> None:
    with pytest.raises(ApiProblem):
        parse_message(b'{"seq":1,"animeId":3,"lang":"ko","text":"\\ud800"}')


def test_text_hash_is_sha256_hex_of_stripped_text() -> None:
    import hashlib

    parsed = parse_message(body(text="  장면  "))
    assert parsed.text_hash == hashlib.sha256("장면".encode()).hexdigest()
    assert len(parsed.text_hash) == 64


# ── 엔드포인트(실 Redis) ─────────────────────────────────────────


@pytest.mark.redis
@pytest.mark.case(9)
@pytest.mark.parametrize("chat_id", ["abc", "0b8f7c2e-1a2b-4c3d-8e9f-0123456789a"], ids=["abc", "35-chars"])
async def test_endpoints_reject_malformed_chat_id(admin, redis_url, chat_id: str) -> None:
    async with Harness(base_env(redis_url)) as h:
        assert_problem(await h.post(chat_id, message()), 400, "invalid-request")
        assert_problem(await h.get_chat(chat_id), 400, "invalid-request")
        assert sum(h.gw.calls.values()) == 0


@pytest.mark.redis
@pytest.mark.case(10)
async def test_uppercase_chat_id_post_then_lowercase_get_is_same_chat(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        posted = await h.post(chat.upper(), message())
        assert posted.status_code == 202
        assert posted.json()["chatId"] == chat
        await h.drain()
        fetched = await h.get_chat(chat)
        assert fetched.status_code == 200
        assert fetched.json()["chatId"] == chat
        assert fetched.json()["last"]["status"] == "succeeded"


@pytest.mark.redis
@pytest.mark.case(11)
@pytest.mark.parametrize(
    ("text", "status"),
    [("   ", 400), ("가" * 501, 400), ("😀🏽" * 100 + "나" * 300, 202)],
    ids=["blank", "501-cp", "emoji-500-cp"],
)
async def test_post_text_boundaries(admin, redis_url, text: str, status: int) -> None:
    async with Harness(base_env(redis_url)) as h:
        response = await h.post(new_chat_id(), message(text=text))
        assert response.status_code == status
        if status == 400:
            assert_problem(response, 400, "invalid-request")


@pytest.mark.redis
@pytest.mark.case(12)
@pytest.mark.parametrize(
    "fields",
    [
        {"seq": 0},
        {"seq": 1000},
        {"seq": "2"},
        {"seq": True},
        {"animeId": 0},
        {"animeId": True},
        {"animeId": "3"},
        {"lang": "ja"},
    ],
    ids=["seq0", "seq1000", "seq-str", "seq-bool", "anime0", "anime-bool", "anime-str", "ja"],
)
async def test_post_field_format_returns_400_without_echoing_input(admin, redis_url, logs, fields) -> None:
    async with Harness(base_env(redis_url)) as h:
        payload = message(text="ECHO-CANARY-장면")
        payload.update(fields)
        response = await h.post(new_chat_id(), payload)
        problem = assert_problem(response, 400, "invalid-request")
        assert "ECHO-CANARY" not in response.text
        assert all(str(v) not in problem["detail"] for v in fields.values() if not isinstance(v, bool))
        assert "ECHO-CANARY" not in logs.text()
        assert response.status_code != 422


@pytest.mark.redis
@pytest.mark.case(13)
@pytest.mark.parametrize(
    "raw",
    [b"not json", json.dumps(dict(message(), pad="x" * (17 * 1024))).encode()],
    ids=["not-json", "over-16kib"],
)
async def test_post_malformed_or_oversized_body_returns_400(admin, redis_url, raw: bytes) -> None:
    async with Harness(base_env(redis_url)) as h:
        assert_problem(await h.post(new_chat_id(), raw), 400, "invalid-request")


@pytest.mark.redis
@pytest.mark.case(14)
async def test_post_unknown_field_ignored(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        response = await h.post(new_chat_id(), dict(message(), extra="x"))
    assert response.status_code == 202


@pytest.mark.redis
@pytest.mark.case(101)
@pytest.mark.parametrize("missing", ["seq", "text", "lang"], ids=["seq", "text", "lang"])
async def test_post_missing_field_returns_400(admin, redis_url, missing: str) -> None:
    async with Harness(base_env(redis_url)) as h:
        payload = message()
        payload.pop(missing)
        assert_problem(await h.post(new_chat_id(), payload), 400, "invalid-request")
