"""방문자 번호 · 출처 · 기록 거부 · 웹/확장 구분과 요청자 표지 — 케이스 1~10 · 46."""

from __future__ import annotations

import uuid

import pytest
from app.episode_recall.auth import AccessTokenVerifier
from app.guide_chat.ports import Requester
from app.guide_chat.visitor.identity import Identity
from app.usage_event import Visitor, visitor_from
from starlette.requests import Request

from tests.support.tokens import ACCESS_SECRET, access_token
from tests.usage_event.support import EXTENSION, WEB

UID = str(uuid.uuid4())
A, B = str(uuid.uuid4()), str(uuid.uuid4())
NONE = frozenset[str]()


def request(
    *,
    cookie: str | None = None,
    header: str | None = None,
    origin: str | None = None,
    authorization: str | None = None,
    **extra: str,
) -> Request:
    headers: list[tuple[bytes, bytes]] = []
    if authorization is not None:
        headers.append((b"authorization", authorization.encode()))
    if cookie is not None:
        headers.append((b"cookie", f"yris_vid={cookie}".encode()))
    if header is not None:
        headers.append((b"x-yris-visitor-id", header.encode()))
    if origin is not None:
        headers.append((b"origin", origin.encode()))
    headers += [(name.replace("_", "-").encode(), value.encode()) for name, value in extra.items()]
    return Request({"type": "http", "headers": headers})


class FakeMerge:
    async def run(self, uid: str, visitor_id: str) -> int:
        return 0


async def resolve(req: Request) -> Requester:
    return await Identity(AccessTokenVerifier(ACCESS_SECRET), FakeMerge()).resolve(req)  # type: ignore[arg-type]


@pytest.mark.case(1)
def test_valid_cookie_is_the_number_lowercased_with_source_cookie() -> None:
    assert visitor_from(request(cookie=A.upper()), NONE) == Visitor(A, "cookie", None)


@pytest.mark.case(2)
def test_malformed_cookie_falls_back_to_a_valid_header() -> None:
    assert visitor_from(request(cookie="abc", header=B), NONE) == Visitor(B, "header", None)


@pytest.mark.case(3)
def test_cookie_wins_over_header_when_both_are_valid() -> None:
    assert visitor_from(request(cookie=A, header=B), NONE) == Visitor(A, "cookie", None)


@pytest.mark.case(4)
@pytest.mark.parametrize(
    ("cookie", "header"),
    [(None, None), ("1-2-3-4-5", "0000000-0000-0000-0000-000000000000")],
    ids=["absent", "short-groups"],
)
def test_no_valid_number_leaves_id_and_source_empty(cookie: str | None, header: str | None) -> None:
    assert visitor_from(request(cookie=cookie, header=header), NONE) == Visitor(None, None, None)


@pytest.mark.case(5)
def test_gpc_signal_drops_the_number_as_opted_out() -> None:
    assert visitor_from(request(cookie=A, sec_gpc="1"), NONE) == Visitor(None, "opted_out", None)


@pytest.mark.case(6)
def test_no_track_header_drops_the_number_as_opted_out() -> None:
    assert visitor_from(request(header=A, x_yris_no_track="1"), NONE) == Visitor(None, "opted_out", None)


@pytest.mark.case(7)
@pytest.mark.parametrize(
    "signal",
    [{"sec_gpc": "0"}, {"x_yris_no_track": "true"}, {"sec_gpc": ""}, {"x_yris_no_track": ""}],
    ids=["gpc-0", "no-track-true", "gpc-empty", "no-track-empty"],
)
def test_signal_other_than_exactly_one_is_not_an_opt_out(signal: dict[str, str]) -> None:
    assert visitor_from(request(cookie=A, **signal), NONE) == Visitor(A, "cookie", None)


@pytest.mark.case(8)
@pytest.mark.parametrize(
    ("origin", "client"),
    [
        (WEB, "web"),
        ("chrome-extension://abc", "extension"),
        (EXTENSION, "extension"),
        ("https://yris.live.evil.example", None),
        ("https://other.example", None),
        (None, None),
    ],
    ids=["web", "unlisted-extension", "listed-extension", "suffix-lookalike", "other", "absent"],
)
def test_client_is_extension_by_prefix_then_web_by_exact_listed_origin(
    origin: str | None, client: str | None
) -> None:
    listed = frozenset({WEB, EXTENSION, "*"})
    assert visitor_from(request(cookie=A, origin=origin), listed).client == client


@pytest.mark.case(8)
@pytest.mark.parametrize(
    ("sec_fetch_site", "client"),
    [("none", "extension"), ("same-site", None), ("cross-site", None)],
    ids=["extension-get", "same-site", "cross-site"],
)
def test_request_without_origin_is_extension_only_when_sec_fetch_site_is_none(
    sec_fetch_site: str, client: str | None
) -> None:
    listed = frozenset({WEB, EXTENSION})
    assert visitor_from(request(cookie=A, sec_fetch_site=sec_fetch_site), listed).client == client


@pytest.mark.case(9)
async def test_member_and_visitor_requesters_carry_the_mark_without_changing_equality() -> None:
    member = await resolve(request(authorization=f"Bearer {access_token(UID)}", cookie=A))
    guest = await resolve(request(header=B))
    assert (member.mark.source, guest.mark.source) == ("cookie", "header")
    assert member == Requester("member", UID, A)


@pytest.mark.case(10)
async def test_opt_out_keeps_ownership_and_only_empties_the_mark() -> None:
    requester = await resolve(request(cookie=A, x_yris_no_track="1"))
    assert (requester, requester.visitor_id, requester.mark.id) == (Requester("visitor", A, A), A, None)


@pytest.mark.case(46)
async def test_member_without_a_number_but_with_gpc_is_opted_out_never_new() -> None:
    requester = await resolve(request(authorization=f"Bearer {access_token(UID)}", sec_gpc="1"))
    assert requester.mark == Visitor(None, "opted_out", None)
