"""content-addressed 해시 유틸 — 멱등 단위 키·입력 해시(단계 간 계약).

멱등 단위 = 노드×(회차|블록|뷰)의 결정적 키. 재개·2단 검증의 축이다. 키는 **읽을 수 있는
결정적 문자열**로 만든다(디버그·진단 가독). 입력 해시는 산출물 content-addressed 식별(드리프트
감지·멱등 재실행 흡수)에 쓰는 sha256이다.

⚠️ 좌표(coords)에 원문(자막 등) 유입 금지 — 회차 번호·언어·블록 타입 같은 축 값만(원문 비저장).
"""

from __future__ import annotations

import hashlib
import json
from typing import Any

# 좌표 값 구분자(키 문자열 안에서 충돌 방지). 좌표 값 자체엔 이 문자를 쓰지 않는다.
_KV = "="
_SEP = ","


def _canonical(value: Any) -> str:
    """결정적 정규 직렬화 — 키 정렬·구분자 고정(같은 내용 → 같은 문자열)."""
    return json.dumps(value, sort_keys=True, ensure_ascii=True, separators=(",", ":"))


def unit_key(node: str, kind: str, **coords: Any) -> str:
    """멱등 단위 키 — `node:kind:k1=v1,k2=v2`(좌표 키 사전순). 결정적·가독.

    예) `unit_key("subtitle_derive", "episode", n=12)` → `subtitle_derive:episode:n=12`
        `unit_key("materialize", "view", anime=42, n=12, lang="ko", block="episode-summary")`
    """
    parts = _SEP.join(f"{k}{_KV}{coords[k]}" for k in sorted(coords))
    return f"{node}:{kind}:{parts}"


def input_hash(payload: dict[str, Any] | list[Any] | str) -> str:
    """산출물/입력의 content-addressed 식별자 — sha256 hex(정규 직렬화 후).

    같은 입력 → 같은 해시(멱등 재실행이 이중 산출을 흡수). 물질화 입력 해시의 완전성은
    각 노드 소관이나, 러너의 드리프트 판정·재개 흡수는 이 안정성에 기댄다.
    """
    raw = payload if isinstance(payload, str) else _canonical(payload)
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()
