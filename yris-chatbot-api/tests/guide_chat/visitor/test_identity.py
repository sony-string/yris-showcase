"""요청자 판정(SPEC-FDH-12-visitor §2 「요청자 판정」) — 케이스 1~4."""

from __future__ import annotations

import uuid

import pytest
from app.episode_recall.auth import AccessTokenVerifier
from app.guide_chat.api.problems import ApiProblem
from app.guide_chat.ports import Requester
from app.guide_chat.visitor.identity import Identity
from starlette.requests import Request

from tests.support.tokens import ACCESS_SECRET, access_token, sign

UID = str(uuid.uuid4())
A, B = str(uuid.uuid4()), str(uuid.uuid4())


class FakeMerge:
    def __init__(self) -> None:
        self.runs: list[tuple[str, str]] = []

    async def run(self, uid: str, visitor_id: str) -> int:
        self.runs.append((uid, visitor_id))
        return 0


def request(
    *, authorization: str | None = None, cookie: str | None = None, header: str | None = None
) -> Request:
    headers = []
    if authorization is not None:
        headers.append((b"authorization", authorization.encode()))
    if cookie is not None:
        headers.append((b"cookie", f"yris_vid={cookie}".encode()))
    if header is not None:
        headers.append((b"x-yris-visitor-id", header.encode()))
    return Request({"type": "http", "headers": headers})


async def resolve(req: Request) -> tuple[Requester, list[tuple[str, str]]]:
    merge = FakeMerge()
    requester = await Identity(AccessTokenVerifier(ACCESS_SECRET), merge).resolve(req)  # type: ignore[arg-type]
    return requester, merge.runs


@pytest.mark.case(1)
async def test_valid_token_is_a_member_without_visitor_id_and_moves_nothing() -> None:
    requester, runs = await resolve(request(authorization=f"Bearer {access_token(UID)}"))
    assert (requester, runs) == (Requester("member", UID, None), [])


@pytest.mark.case(1)
async def test_member_with_a_visitor_cookie_moves_that_visitors_conversations_first() -> None:
    requester, runs = await resolve(request(authorization=f"Bearer {access_token(UID)}", cookie=A, header=B))
    assert (requester, runs) == (Requester("member", UID, A), [(UID, A)])


@pytest.mark.case(2)
async def test_invalid_token_with_a_valid_cookie_is_401_not_a_visitor() -> None:
    expired = "Bearer " + sign({"sub": UID, "exp": 1})
    with pytest.raises(ApiProblem) as info:
        await resolve(request(authorization=expired, cookie=A))
    assert info.value.code == "unauthenticated"


@pytest.mark.case(3)
@pytest.mark.parametrize(
    ("cookie", "header", "expected"),
    [
        (A, None, A),
        (None, B, B),
        (A, B, A),
        ("abc", B, B),
        (None, B.upper(), B),
    ],
    ids=["cookie", "header", "cookie-wins", "bad-cookie-falls-to-header", "uppercase-header"],
)
async def test_visitor_number_is_cookie_then_header_lowercased(
    cookie: str | None, header: str | None, expected: str
) -> None:
    requester, runs = await resolve(request(cookie=cookie, header=header))
    assert (requester, runs) == (Requester("visitor", expected, expected), [])


@pytest.mark.case(4)
@pytest.mark.parametrize(
    ("cookie", "header"), [(None, None), (None, "abc"), ("abc", "1-2-3-4-5")], ids=["none", "bad", "both-bad"]
)
async def test_no_token_and_no_valid_visitor_number_is_400_visitor_unidentified(
    cookie: str | None, header: str | None
) -> None:
    with pytest.raises(ApiProblem) as info:
        await resolve(request(cookie=cookie, header=header))
    assert (info.value.code, info.value.status) == ("visitor-unidentified", 400)
