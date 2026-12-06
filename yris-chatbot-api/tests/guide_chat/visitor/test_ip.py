"""접속 IP · 대역 · 해시(SPEC-FDH-12-visitor §3.3) — 케이스 19~21 · 27."""

from __future__ import annotations

import ipaddress
import re

import pytest
from app.episode_recall.settings import SettingsError
from app.guide_chat.settings import load_settings
from app.guide_chat.visitor import ip
from starlette.requests import Request

from tests.guide_chat.support import IP_HASH_KEY
from tests.support.chat_env import CHAT_ENV

SOCKET = "192.0.2.10"


def request(forwarded: str | None = None, client: str | None = SOCKET) -> Request:
    headers = [] if forwarded is None else [(b"x-forwarded-for", forwarded.encode())]
    scope = {"type": "http", "headers": headers, "client": None if client is None else (client, 5000)}
    return Request(scope)


def keys_of(text: str, key: bytes = IP_HASH_KEY) -> ip.IpKeys:
    address = ip._parse(text)
    assert address is not None
    return ip.keys(address, key)


@pytest.mark.case(19)
@pytest.mark.parametrize(
    ("forwarded", "expected"),
    [
        ("1.2.3.4, 10.0.0.5, 198.51.100.7", "198.51.100.7"),
        ("203.0.113.9, 198.51.100.7", "198.51.100.7"),  # 왼쪽은 클라이언트가 넣은 값
        ("1.2.3.4, 10.0.0.5", "1.2.3.4"),  # 오른쪽부터 사설을 건너뛴다
        ("10.0.0.1, 192.168.0.2", SOCKET),
        ("fc00::1, 127.0.0.1, fe80::1, 169.254.1.1, ::", SOCKET),
        ("example.com, 999.1.1.1", SOCKET),  # IP 리터럴이 아니면 읽지 않는다
        (None, SOCKET),
    ],
    ids=[
        "right-public",
        "left-is-client",
        "skip-private",
        "all-private",
        "non-public-kinds",
        "garbage",
        "none",
    ],
)
def test_client_address_is_the_first_public_hop_from_the_right(forwarded: str | None, expected: str) -> None:
    assert ip.client_address(request(forwarded)) == ipaddress.ip_address(expected)


@pytest.mark.case(19)
def test_resolve_without_header_or_socket_address_is_none() -> None:
    assert ip.resolve(request(None, client=None), IP_HASH_KEY) is None


@pytest.mark.case(20)
def test_ipv6_shares_the_64_limit_key_and_the_48_band_without_a_fine_band() -> None:
    a, b, c = keys_of("2001:db8:1:2::1"), keys_of("2001:db8:1:2::ffff"), keys_of("2001:db8:1:3::1")
    assert (a.limit_key == b.limit_key, a.band_fine, b.band_fine) == (True, None, None)
    assert (a.limit_key != c.limit_key, a.band_coarse == c.band_coarse) == (True, True)


@pytest.mark.case(20)
def test_ipv4_bands_group_by_24_and_16_while_32_keys_differ() -> None:
    a, b, c = keys_of("198.51.100.7"), keys_of("198.51.100.8"), keys_of("198.51.7.7")
    assert (a.band_fine == b.band_fine, a.band_fine != c.band_fine) == (True, True)
    assert a.band_coarse == b.band_coarse == c.band_coarse
    assert len({a.limit_key, b.limit_key, c.limit_key}) == 3


@pytest.mark.case(20)
def test_ipv4_mapped_ipv6_is_the_same_key_as_its_ipv4() -> None:
    assert keys_of("::ffff:198.51.100.7") == keys_of("198.51.100.7")
    assert ip.client_address(request("::ffff:198.51.100.7")) == ipaddress.ip_address("198.51.100.7")


@pytest.mark.case(21)
def test_hash_depends_on_the_key_and_is_64_lowercase_hex() -> None:
    same, again = keys_of("198.51.100.7"), keys_of("198.51.100.7")
    other = keys_of("198.51.100.7", b"another-ip-hash-key-32-bytes-long!!")
    assert same == again
    assert (same.limit_key != other.limit_key, same.band_coarse != other.band_coarse) == (True, True)
    assert all(re.fullmatch(r"[0-9a-f]{64}", h) for h in (same.limit_key, same.band_coarse, same.band_fine))


@pytest.mark.case(27)
@pytest.mark.parametrize("value", [None, "  ", "x" * 31], ids=["missing", "blank", "31-bytes"])
def test_settings_refuse_a_missing_or_short_ip_hash_key(value: str | None) -> None:
    env = {k: v for k, v in CHAT_ENV.items() if k != "YRIS_CHAT_IP_HASH_KEY"}
    if value is not None:
        env["YRIS_CHAT_IP_HASH_KEY"] = value
    with pytest.raises(SettingsError) as info:
        load_settings(env)
    assert info.value.missing + info.value.invalid == ["YRIS_CHAT_IP_HASH_KEY"]  # 이름만 — 값은 싣지 않는다


@pytest.mark.case(27)
def test_settings_accept_a_32_byte_ip_hash_key() -> None:
    assert load_settings(CHAT_ENV | {"YRIS_CHAT_IP_HASH_KEY": "가" * 11}).ip_hash_key == ("가" * 11).encode()
