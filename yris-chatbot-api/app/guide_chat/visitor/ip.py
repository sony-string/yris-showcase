"""접속 IP · 대역 · 해시(SPEC-FDH-12-visitor §3.3, ARCH-FDH-12 LD-29).

읽기는 core-api `IpKeyResolver`와 같은 규칙이다 — `X-Forwarded-For`를 오른쪽부터 보고 처음 만나는 공인 주소
(`api.yris.live`는 ALB 직결이라 오른쪽 끝이 ALB가 붙인 값이다). 왼쪽부터 읽으면 클라이언트가 넣은 값이 키가
돼 한도를 끝없이 우회한다. 헤더가 없거나 공인 주소가 없으면 소켓의 상대 주소다.

대역마다 키로 HMAC-SHA256 한 값만 다룬다 — IP 원문은 DB · 로그 · 응답 어디에도 남기지 않는다(SD-21).
"""

from __future__ import annotations

import hashlib
import hmac
import ipaddress
import re

from fastapi import Request

from app.guide_chat.ports import IpKeys

Address = ipaddress.IPv4Address | ipaddress.IPv6Address

_IP_LITERAL = re.compile(r"[0-9a-fA-F.:]+")
# 공인이 아닌 것 = 사설(사이트 로컬) · 루프백 · 링크 로컬 · 미지정 · IPv6 유니크 로컬. `is_private`는 쓰지
# 않는다 — 문서용 대역(198.51.100.0/24 따위)까지 사설로 쳐서 core-api와 판정이 갈린다.
_NOT_PUBLIC = tuple(
    ipaddress.ip_network(net)
    for net in (
        "10.0.0.0/8",
        "172.16.0.0/12",
        "192.168.0.0/16",
        "127.0.0.0/8",
        "169.254.0.0/16",
        "0.0.0.0/32",
        "fec0::/10",
        "::1/128",
        "fe80::/10",
        "::/128",
        "fc00::/7",
    )
)


def _parse(text: str) -> Address | None:
    """IP 리터럴만 — IPv4-mapped IPv6(`::ffff:a.b.c.d`)는 IPv4로 본다."""
    text = text.strip()
    if not _IP_LITERAL.fullmatch(text):
        return None
    try:
        address = ipaddress.ip_address(text)
    except ValueError:
        return None
    if isinstance(address, ipaddress.IPv6Address) and address.ipv4_mapped is not None:
        return address.ipv4_mapped
    return address


def _public(address: Address) -> bool:
    return not any(address.version == net.version and address in net for net in _NOT_PUBLIC)


def client_address(request: Request) -> Address | None:
    for hop in reversed(request.headers.get("x-forwarded-for", "").split(",")):
        address = _parse(hop)
        if address is not None and _public(address):
            return address
    return _parse(request.client.host) if request.client else None


def _digest(key: bytes, address: Address, prefix: int) -> str:
    band = str(ipaddress.ip_network(f"{address}/{prefix}", strict=False))
    return hmac.new(key, band.encode(), hashlib.sha256).hexdigest()


def keys(address: Address, key: bytes) -> IpKeys:
    """IPv4 /32 · /16 · /24, IPv6 /64 · /48 · 없음."""
    if address.version == 4:
        return IpKeys(_digest(key, address, 32), _digest(key, address, 16), _digest(key, address, 24))
    return IpKeys(_digest(key, address, 64), _digest(key, address, 48), None)


def resolve(request: Request, key: bytes) -> IpKeys | None:
    """정하지 못하면 None — 부르는 쪽이 503 `quota-unavailable`로 끝낸다."""
    address = client_address(request)
    return None if address is None else keys(address, key)
