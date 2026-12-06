"""JSON Schema → OpenAI 엄격 구조화 출력 방언, 그리고 **그 강요를 되돌리는 역변환**.

OpenAI의 엄격 모드는 Gemini와 요구가 정반대다(프로브 실증):

  - 모든 객체가 `additionalProperties: false`를 **명시해야** 한다. Gemini는 그 키가 있으면 400이다.
  - `required`가 `properties`의 **전 키**를 담아야 한다. 선택 필드라는 개념이 없다.

그래서 선택 필드는 「없어도 되는 키」가 아니라 「**null을 담을 수 있는 필수 키**」로 표현된다.
공식 가이드가 지정하는 방법이 그것이고, 실제로 모델은 `"inference": null` 같은 값을 낸다.

**여기서 끝내면 파이프라인이 깨진다.** 우리 payload 검증은 그 자리에 배열을 기대하므로 null은
어휘 위반으로 격리되고, 심판 파서는 `str(None)`을 먹어 지적 사유가 `"None"`이 된다. 둘 다
조용한 파손이다 — 값이 있는 것처럼 생겼는데 뜻이 없다.

그래서 이 모듈은 **쌍으로** 동작한다: 나갈 때 강요하고(`to_strict_schema`), 들어올 때 그 강요분만
되돌린다(`drop_forced_nulls`). 되돌리는 판정은 **원본 스키마의 `required`**를 기준으로 하므로,
애초에 nullable로 선언된 필드(예: 근거 줄 번호)의 null은 살아남는다 — 그건 우리가 강요한 null이
아니라 원래 뜻이 있는 null이다.
"""

from __future__ import annotations

from collections.abc import Mapping
from typing import Any

# provider가 모르는 키워드 — 남기면 스키마 자체가 거부된다.
_UNSUPPORTED: frozenset[str] = frozenset({"$schema", "$id", "examples"})

# 스칼라 루트를 감쌀 때 쓰는 슬롯 이름. 이 provider는 **루트가 객체가 아니면 요청을 반려한다**
# (실측 400: "schema must be a JSON Schema of 'type: \\"object\\"', got 'type: \\"string\\"'").
# 한쪽은 닫힌 enum 스칼라를 그대로 받는데(인물 택1이 그 형태다) 다른 쪽은 안 받으므로, 그 차이를
# 여기서 흡수한다 — 감싸서 보내고 돌아온 값에서 다시 벗긴다. 호출자는 어느 쪽이든 같은 것을 본다.
_ROOT_SLOT = "value"


def needs_root_wrap(schema: Mapping[str, Any]) -> bool:
    """이 스키마의 루트를 감싸야 하는가 — 객체가 아니면 그렇다."""
    return schema.get("type") != "object" and "properties" not in schema


def to_strict_schema(schema: Mapping[str, Any]) -> dict[str, Any]:
    """JSON Schema → 엄격 모드가 받는 형태(객체 루트 + 전 키 필수 + 닫힌 객체 + 강요분 nullable)."""
    if needs_root_wrap(schema):
        schema = {
            "type": "object",
            "required": [_ROOT_SLOT],
            "properties": {_ROOT_SLOT: dict(schema)},
        }
    return _strict(schema)


def unwrap_root(value: Any, schema: Mapping[str, Any]) -> Any:
    """감싼 루트를 다시 벗긴다 — 감싸지 않은 스키마는 그대로 돌려준다.

    판정 축은 요청 때와 **같은 함수**(`needs_root_wrap`)다. 응답에 별도 표식을 남기지 않는 이유는
    표식과 실제 요청이 어긋날 수 있기 때문이다 — 원본 스키마 하나만 보면 두 방향이 항상 맞는다.
    """
    if not needs_root_wrap(schema):
        return value
    if isinstance(value, Mapping) and _ROOT_SLOT in value:
        return value[_ROOT_SLOT]
    return value  # 형태가 다르면 손대지 않는다(판정은 호출자 몫).


def _strict(node: Any) -> Any:
    if isinstance(node, list):
        return [_strict(item) for item in node]
    if not isinstance(node, Mapping):
        return node
    out: dict[str, Any] = {k: v for k, v in node.items() if k not in _UNSUPPORTED}
    props = out.get("properties")
    if isinstance(props, Mapping):
        required = set(out.get("required") or ())
        out["properties"] = {
            key: _nullable(_strict(value), forced=key not in required)
            for key, value in props.items()
        }
        # 순서를 properties 그대로 둔다 — 추론-후-답변처럼 **키 순서가 계약인** 스키마가 있어서,
        # 정렬하면 그 계약이 조용히 뒤집힌다.
        out["required"] = list(props)
        out["additionalProperties"] = False
    for key in ("items", "prefixItems"):
        if key in out:
            out[key] = _strict(out[key])
    return out


def _nullable(node: Any, *, forced: bool) -> Any:
    """강요로 필수가 된 필드에 null을 허용한다 — 「없음」을 표현할 자리를 남긴다.

    이미 null을 담을 수 있는 선언(`["integer","null"]`)은 그대로 둔다. `type`이 없는 노드
    (enum-only 등)도 손대지 않는다 — 타입을 추측해 넣으면 그 추측이 계약이 된다.
    """
    if not forced or not isinstance(node, Mapping):
        return node
    declared = node.get("type")
    if not isinstance(declared, str) or declared == "null":
        return node
    return {**node, "type": [declared, "null"]}


def drop_forced_nulls(value: Any, schema: Mapping[str, Any]) -> Any:
    """응답에서 **우리가 강요한 null만** 제거한다 — 원본 스키마가 안내한다.

    판정 축은 **원본의 `required` 여부** 하나다. 선택이던 키는 애초에 없을 수 있었으므로 그 자리의
    null은 「키가 없음」과 뜻이 같다 — 지워야 나머지 파이프라인이 Gemini에서 받던 것과 같은 모양을
    본다(원본이 그 키를 nullable로도 선언했든 아니든 마찬가지다. 소비자에게 두 표현은 한 뜻이다).

    필수던 키는 값이 null이어도 그대로 둔다 — 그건 우리가 강요한 자리가 아니라 provider가 계약을
    어긴 것이고, 지워서 감추면 검증이 볼 것을 우리가 없앤 셈이 된다.
    """
    return _drop(value, schema)


def _drop(value: Any, node: Any) -> Any:
    if not isinstance(node, Mapping):
        return value
    if isinstance(value, list):
        item_schema = node.get("items")
        return [_drop(item, item_schema) for item in value]
    if not isinstance(value, Mapping):
        return value
    props = node.get("properties")
    if not isinstance(props, Mapping):
        return dict(value)
    required = set(node.get("required") or ())
    out: dict[str, Any] = {}
    for key, item in value.items():
        child = props.get(key)
        if item is None and key in props and key not in required:
            continue  # 강요로 생긴 자리 — 원래는 키가 없었을 값이다.
        out[key] = _drop(item, child)
    return out
