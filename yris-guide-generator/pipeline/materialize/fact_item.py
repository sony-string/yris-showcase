"""사실 payload 안 항목(배열 속 객체) — 경로·지문·찾기(순수 계층, DB 무접근).

어드민 사실 목록은 항목을 **경로 + 지문**으로 가리킨다. 경로의 배열 번호는 앞 항목이 지워지면 당겨지므로
번호만으로는 엉뚱한 항목을 고치거나 지운다 — 적재 시점 항목 값의 지문을 함께 실어, 소화 때 같은 값의 원소를
다시 찾는다.

## 지문

항목 지문 = 저장 원소의 PostgreSQL `jsonb::text` 표기를 UTF-8 sha256 16진으로. 계약 뷰(`v_delta_fact`)가
같은 값을 SQL(`encode(sha256(convert_to(elem::text,'UTF8')),'hex')`)로 내고 어드민은 그 값을 복사만 한다 —
그래서 여기 표기는 PG 출력의 거울이다(객체 키는 UTF-8 바이트 길이 → 바이트순, 구분자 `", "`·`": "`, 문자열
이스케이프는 따옴표·역빗금·`\\b`·`\\f`·`\\n`·`\\r`·`\\t`와 그 밖 0x20 미만 `\\u00xx`, 비ASCII는 그대로).
실수는 사실 payload에 없어 거절한다(PG 숫자 표기를 재현할 이유가 없다).

자기 필드 지문 = 원소에서 객체 배열 값(모든 원소가 객체인 배열 — 빈 배열 포함)을 뺀 사본의 같은 해시.
자손만 바뀐 조상을 찾을 때 쓴다(자식 항목을 고치면 부모의 전체 지문이 바뀐다).

## 경로

카드 지목(`card_target._mark_into`)과 같은 표기다 — 점 구분, 배열 원소는 번호 마디
(`characters.0.relations.2`), 루트는 빈 경로. 스키마 경로는 번호 마디를 뺀 것(`characters.relations`)이다.
순회 순서도 같다(부모 먼저).
"""

from __future__ import annotations

import copy
import hashlib
from dataclasses import dataclass
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from collections.abc import Iterator, Mapping, Sequence

_ESCAPES = {'"': '\\"', "\\": "\\\\", "\b": "\\b", "\f": "\\f", "\n": "\\n", "\r": "\\r", "\t": "\\t"}

# 마지막 원소를 지울 수 없는 배열 — 사실의 주 항목 배열(최상위). 비우면 키만 남은 껍데기 사실이 된다.
PRIMARY_ITEM_ARRAYS: frozenset[str] = frozenset(
    {"characters", "summaryBase", "clue", "timeline", "worldMemo", "battle", "rows", "music"}
)


def jsonb_text(value: Any) -> str:
    """PostgreSQL `jsonb::text` 출력의 거울."""
    if value is None:
        return "null"
    if isinstance(value, bool):
        return "true" if value else "false"
    if isinstance(value, int):
        return str(value)
    if isinstance(value, float):
        msg = "사실 payload에 실수는 없다 — PG 숫자 표기를 재현하지 않는다"
        raise TypeError(msg)
    if isinstance(value, str):
        return _quote(value)
    if isinstance(value, (list, tuple)):
        return "[" + ", ".join(jsonb_text(item) for item in value) + "]"
    if isinstance(value, dict):
        keys = sorted(value, key=lambda k: (len(k.encode("utf-8")), k.encode("utf-8")))
        return "{" + ", ".join(f"{_quote(k)}: {jsonb_text(value[k])}" for k in keys) + "}"
    msg = f"JSON으로 표기할 수 없는 값: {type(value).__name__}"
    raise TypeError(msg)


def _quote(text: str) -> str:
    out = []
    for ch in text:
        if ch in _ESCAPES:
            out.append(_ESCAPES[ch])
        elif ord(ch) < 0x20:
            out.append(f"\\u{ord(ch):04x}")
        else:
            out.append(ch)
    return '"' + "".join(out) + '"'


def digest_of(value: Any) -> str:
    return hashlib.sha256(jsonb_text(value).encode("utf-8")).hexdigest()


def own_fields(element: Mapping[str, Any]) -> dict[str, Any]:
    """객체 배열 값을 뺀 원소 사본 — 자기 필드만."""
    return {
        k: v
        for k, v in element.items()
        if not (isinstance(v, list) and all(isinstance(x, dict) for x in v))
    }


def item_digest(element: Mapping[str, Any]) -> str:
    return digest_of(dict(element))


def own_digest(element: Mapping[str, Any]) -> str:
    return digest_of(own_fields(element))


def schema_path(path: str) -> str:
    return ".".join(part for part in path.split(".") if part and not part.isdigit())


def path_depth(path: str) -> int:
    return len([part for part in path.split(".") if part])


def iter_items(payload: Mapping[str, Any]) -> Iterator[tuple[str, dict[str, Any]]]:
    """(경로, 원소) — 배열 속 객체 전부, 부모 먼저(카드 지목 순회와 같은 순서)."""
    yield from _walk(payload, "")


def _walk(node: Any, path: str) -> Iterator[tuple[str, dict[str, Any]]]:
    if isinstance(node, dict):
        for name, value in node.items():
            yield from _walk(value, f"{path}.{name}" if path else name)
    elif isinstance(node, list):
        for index, item in enumerate(node):
            child = f"{path}.{index}"
            if isinstance(item, dict):
                yield child, item
            yield from _walk(item, child)


def item_digests(payload: Mapping[str, Any]) -> dict[str, dict[str, str]]:
    """경로 → {"full", "own"} — 계약 뷰 `item_digests` 열과 같은 값."""
    return {path: {"full": item_digest(e), "own": own_digest(e)} for path, e in iter_items(payload)}


def element_at(payload: Mapping[str, Any], path: str) -> dict[str, Any] | None:
    node: Any = payload
    for part in path.split("."):
        if isinstance(node, list):
            if not part.isdigit() or int(part) >= len(node):
                return None
            node = node[int(part)]
        elif isinstance(node, dict) and part in node:
            node = node[part]
        else:
            return None
    return node if isinstance(node, dict) else None


def remove_at(payload: Mapping[str, Any], path: str) -> dict[str, Any]:
    """그 경로 원소를 뺀 사본(경로가 배열 원소를 가리켜야 한다 — 호출자가 확인한다)."""
    out = copy.deepcopy(dict(payload))
    parent_path, _, index = path.rpartition(".")
    parent: Any = out if not parent_path else _node_at(out, parent_path)
    if not isinstance(parent, list) or not index.isdigit() or int(index) >= len(parent):
        msg = f"지울 항목 경로가 배열 원소가 아니다: {path!r}"
        raise LookupError(msg)
    del parent[int(index)]
    return out


def array_length(payload: Mapping[str, Any], path: str) -> int:
    """그 원소가 든 배열의 길이."""
    parent_path, _, _ = path.rpartition(".")
    parent = _node_at(payload, parent_path) if parent_path else None
    return len(parent) if isinstance(parent, list) else 0


def _node_at(payload: Any, path: str) -> Any:
    node: Any = payload
    for part in path.split("."):
        if isinstance(node, list):
            if not part.isdigit() or int(part) >= len(node):
                return None
            node = node[int(part)]
        elif isinstance(node, dict) and part in node:
            node = node[part]
        else:
            return None
    return node


def is_primary_last(payload: Mapping[str, Any], path: str) -> bool:
    """그 원소가 주 항목 배열의 마지막 원소인가(지우면 사실이 비는 자리)."""
    return schema_path(path) in PRIMARY_ITEM_ARRAYS and array_length(payload, path) <= 1


@dataclass(frozen=True)
class Located:
    """지문으로 찾은 지금 원소의 경로."""

    path: str


def locate(
    payload: Mapping[str, Any],
    path: str,
    digest: str,
    history: Sequence[Mapping[str, Any]],
) -> Located | None:
    """지문의 지금 자리 — ① 그 경로 ② 같은 스키마 경로의 순회 첫 일치 ③ 자손만 바뀐 조상. 없으면 None.

    `history`는 같은 체인·같은 저장 키 사실의 과거 payload(활성 아래, 최신부터)다. ③은 그 안에서 지문의
    원소를 찾아 그 자기 필드 지문과 같은 지금 원소를 고른다 — 자식 항목만 고쳐진 부모가 거기 걸린다.
    """
    here = element_at(payload, path)
    if here is not None and item_digest(here) == digest:
        return Located(path)
    shape = schema_path(path)
    current = [(p, e) for p, e in iter_items(payload) if schema_path(p) == shape]
    for p, e in current:
        if item_digest(e) == digest:
            return Located(p)
    past = _past_element(history, shape, digest)
    if past is not None:
        own = own_digest(past)
        for p, e in current:
            if own_digest(e) == own:
                return Located(p)
    return None


def _past_element(
    history: Sequence[Mapping[str, Any]], shape: str, digest: str
) -> dict[str, Any] | None:
    for old in history:
        for p, e in iter_items(old):
            if schema_path(p) == shape and item_digest(e) == digest:
                return e
    return None


def correction_already_applied(
    payload: Mapping[str, Any],
    path: str,
    digest: str,
    fields: Mapping[str, Any],
    history: Sequence[Mapping[str, Any]],
) -> bool:
    """고치기 재전달인가 — 과거의 그 원소에 필드를 합친 값이 지금 같은 스키마 경로에 있다."""
    shape = schema_path(path)
    past = _past_element(history, shape, digest)
    if past is None:
        return False
    merged = item_digest({**past, **dict(fields)})
    return any(schema_path(p) == shape and item_digest(e) == merged for p, e in iter_items(payload))


def removal_already_applied(
    payload: Mapping[str, Any],
    path: str,
    digest: str,
    history: Sequence[Mapping[str, Any]],
    identity: Any,
) -> bool:
    """삭제 재전달인가 — 과거에 그 지문의 원소가 있었고 지금 같은 정체의 원소가 없다.

    정체는 `identity(원소)`(접기 병합이 항목을 같은 것으로 보는 식별 필드 — 없으면 None)이고, 정체가 없는
    항목은 자기 필드 지문으로 본다.
    """
    shape = schema_path(path)
    past = _past_element(history, shape, digest)
    if past is None:
        return False
    key = identity(past)
    current = [e for p, e in iter_items(payload) if schema_path(p) == shape]
    if key is not None:
        return all(identity(e) != key for e in current)
    own = own_digest(past)
    return all(own_digest(e) != own for e in current)
