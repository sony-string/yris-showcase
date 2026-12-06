"""요청 검증(SPEC-FDH-12-chatbot-api §3.2) — 케이스 31 · 32. 검증은 저장소보다 앞이라 저장소 없이 돈다."""

from __future__ import annotations

import json
import unicodedata
import uuid
from typing import Any

import pytest
from app.guide_chat.api.problems import ApiProblem
from app.guide_chat.api.validation import MAX_BODY_BYTES, parse_message

from tests.guide_chat.support import Harness, message


def _parse(**over: Any) -> Any:
    return parse_message(json.dumps(message(**over)).encode())


def _code(body: bytes) -> str:
    with pytest.raises(ApiProblem) as info:
        parse_message(body)
    return info.value.code


def test_parse_message_normalizes_nfc_and_strips_question() -> None:
    parsed = _parse(question="  " + unicodedata.normalize("NFD", "리바이는 누구야?") + "\n")
    assert parsed.question == "리바이는 누구야?"


@pytest.mark.case(31)
def test_parse_message_question_length_counts_code_points_after_nfc() -> None:
    assert len(_parse(question="가" * 500).question) == 500
    assert len(_parse(question=unicodedata.normalize("NFD", "가" * 500)).question) == 500
    assert _code(json.dumps(message(question="가" * 501)).encode()) == "question-too-long"


@pytest.mark.case(31)
@pytest.mark.parametrize(
    "question",
    ["", "   \n\t", 123, None, "널\x00문자", "짝 없는 \ud800 서로게이트"],
    ids=["empty", "blank", "number", "null", "nul-char", "lone-surrogate"],
)
def test_parse_message_blank_unstorable_or_non_string_question_is_invalid(question: object) -> None:
    assert _code(json.dumps(message(question=question)).encode()) == "invalid-request"


@pytest.mark.case(32)
@pytest.mark.parametrize(
    "body",
    [
        message(lang="jp"),
        {k: v for k, v in message().items() if k != "requestId"},
        message(requestId="not-a-uuid"),
        message(kind="other"),
        message(season=0),
        message(episode="12"),
        message(season=True),
        {k: v for k, v in message().items() if k != "basis"},
        [message()],
    ],
    ids=[
        "lang-jp",
        "no-request-id",
        "bad-request-id",
        "kind-other",
        "season-0",
        "episode-str",
        "season-bool",
        "no-basis",
        "array",
    ],
)
def test_parse_message_malformed_field_is_invalid(body: object) -> None:
    assert _code(json.dumps(body).encode()) == "invalid-request"


@pytest.mark.case(32)
def test_parse_message_format_error_wins_over_question_length() -> None:
    assert _code(json.dumps(message(question="가" * 501, lang="jp")).encode()) == "invalid-request"


def test_parse_message_accepts_every_basis_kind_and_ignores_unknown_fields() -> None:
    kinds = [_parse(kind=kind, extra=1).kind for kind in ("view", "progress", "manual")]
    assert kinds == ["view", "progress", "manual"]


@pytest.mark.case(31, 32)
@pytest.mark.parametrize(
    ("body", "status", "code"),
    [
        (message(question="가" * 501), 422, "question-too-long"),
        (message(question="   "), 400, "invalid-request"),
        (message(lang="jp"), 400, "invalid-request"),
        (message(kind="other"), 400, "invalid-request"),
    ],
    ids=["too-long", "blank", "lang", "kind"],
)
async def test_send_endpoints_answer_validation_problem(body: dict[str, Any], status: int, code: str) -> None:
    async with Harness() as h:
        responses = [await h.new_chat(body), await h.send(str(uuid.uuid4()), body)]
    assert [(r.status_code, r.json()["type"]) for r in responses] == [(status, code)] * 2
    assert all(r.headers["content-type"] == "application/problem+json" for r in responses)
    assert all("가가" not in r.text for r in responses)  # `detail`에 입력 값을 넣지 않는다


async def test_send_body_over_limit_or_not_json_is_invalid() -> None:
    bodies = [b"{" + b" " * MAX_BODY_BYTES + b"}", b"{not json", b"[" * 10_000, b"\xff\xfe"]
    async with Harness() as h:
        responses = [
            await h.client.post("/v1/chat/newChat/42/send", content=body, headers=h.auth()) for body in bodies
        ]
    assert [(r.status_code, r.json()["type"]) for r in responses] == [(400, "invalid-request")] * 4


@pytest.mark.parametrize(
    "path",
    [
        "/v1/chat/conversation/abc",
        "/v1/chat/conversation/0",
        "/v1/chat/conversation/42?limit=0",
        "/v1/chat/conversation/42?limit=51",
        "/v1/chat/conversation/42?cursor=7",
        "/v1/chat/not-a-uuid",
        f"/v1/chat/{uuid.uuid4()}?cursor=abc",
        f"/v1/chat/{uuid.uuid4()}?limit=x",
        f"/v1/chat/{uuid.uuid4()}/turns/0/stream",
        f"/v1/chat/{uuid.uuid4()}/turns/1/stream?after=-1",
        f"/v1/chat/{uuid.uuid4()}/turns/x/stream",
    ],
    ids=[
        "anime-alpha",
        "anime-0",
        "limit-0",
        "limit-51",
        "list-cursor",
        "chat-id",
        "turn-cursor",
        "limit-x",
        "turn-0",
        "after-neg",
        "turn-x",
    ],
)
async def test_get_endpoints_reject_malformed_path_or_query(path: str) -> None:
    async with Harness() as h:
        response = await h.client.get(path, headers=h.auth())
    assert (response.status_code, response.json()["type"]) == (400, "invalid-request")
