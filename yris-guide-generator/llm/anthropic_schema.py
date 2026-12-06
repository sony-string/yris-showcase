"""JSON Schema → Anthropic 구조화 출력(`output_config.format`) 방언.

우리 스키마 자산은 JSON Schema 형태이고, 세 provider가 그중 서로 다른 부분집합을 받는다. 이쪽의
요구는 OpenAI 엄격 모드에 가깝지만 같지는 않다(공식 문서 structured-outputs, 2026-10 확인):

  - 속성이 있는 객체는 `additionalProperties: false`를 **명시해야** 한다(다른 값은 400).
  - 선택 필드를 그대로 받는다 — OpenAI처럼 전 키를 required로 강요하고 null로 되돌릴 필요가 없다.
  - **수치·길이 제약을 받지 않는다**: `minimum`·`maximum`·`multipleOf`·`minLength`·`maxLength`,
    `minItems`는 0·1만, `maxItems`는 없다. 남기면 그 용도 콜이 전부 400이다. 이 제약들은 파서가
    이미 다시 확인하는 값이라(예: 전투 delta 상한·인용 줄 번호) 여기서 떼도 검증이 사라지지 않는다.
  - Gemini 전용 `propertyOrdering`은 모르는 키워드다. 대신 **출력 순서는 「required 먼저, 그다음
    선택 — 각 묶음 안에서는 properties 선언 순서」**다. 그래서 `propertyOrdering`이 있으면 그 순서로
    properties를 다시 놓고 뗀다 — 추론-후-답변(`reasoning`이 맨 앞)이 이 provider에서도 지켜지는
    자리다. 순서가 계약인 스키마는 그 필드들이 전부 required라 묶음 규칙과 충돌하지 않는다.

스칼라 루트(인물 택1의 닫힌 enum)는 OpenAI 경로와 같은 방식으로 감싸 보내고 돌아온 값에서 벗긴다
(`llm.openai_schema.needs_root_wrap`·`unwrap_root` 재사용 — 판정 축이 한 곳이어야 두 방향이 맞는다).
"""

from __future__ import annotations

from collections.abc import Mapping
from typing import Any

from llm.openai_schema import needs_root_wrap

# 이 provider가 400으로 반려하는 키워드(남기면 스키마 자체가 거부된다) + 뜻 없는 메타 키.
_DROPPED: frozenset[str] = frozenset(
    {
        "$schema",
        "$id",
        "examples",
        "propertyOrdering",
        "minimum",
        "maximum",
        "exclusiveMinimum",
        "exclusiveMaximum",
        "multipleOf",
        "minLength",
        "maxLength",
        "maxItems",
        "uniqueItems",
        # 정규식은 단순형만 받는다(역참조·전후방 탐색·`\b` 불가). 판정을 provider 문법 컴파일러에
        # 맡기면 패턴 하나가 바뀌는 날 그 용도 콜이 통째로 400이 된다 — 검증은 파서 몫으로 둔다.
        "pattern",
    }
)

# provider가 아는 문자열 형식 — 그 밖의 `format`은 떼어 낸다(모르는 형식은 400).
_SUPPORTED_FORMATS: frozenset[str] = frozenset(
    {"date-time", "time", "date", "duration", "email", "hostname", "uri", "ipv4", "ipv6", "uuid"}
)

# 스칼라 루트를 감쌀 때의 슬롯 이름 — OpenAI 방언과 같은 값(되돌리는 `unwrap_root`가 이 이름을 안다).
_ROOT_SLOT = "value"


def to_anthropic_schema(schema: Mapping[str, Any]) -> dict[str, Any]:
    """JSON Schema → 이 provider가 받는 형태(객체 루트 + 닫힌 객체 + 미지원 제약 제거 + 순서 반영)."""
    if needs_root_wrap(schema):
        schema = {"type": "object", "required": [_ROOT_SLOT], "properties": {_ROOT_SLOT: dict(schema)}}
    return _narrow(schema)


# 떼어 내되 **모델에게는 문장으로 남기는** 제약. 강제는 파서가 다시 하지만, 스키마에서 흔적까지 지우면
# 모델 쪽에는 상한을 알려 주는 신호가 하나도 남지 않는다(예: 「항목 1개」 상한을 모른 채 여러 개를 내고
# 응답 전체가 파서에서 거부돼 재호출을 태운다). 정규식은 문장으로 옮기지 않는다(읽히는 지시가 아니다).
_HINTED: tuple[str, ...] = (
    "minimum",
    "maximum",
    "exclusiveMinimum",
    "exclusiveMaximum",
    "multipleOf",
    "minLength",
    "maxLength",
    "maxItems",
)


def _constraint_hint(node: Mapping[str, Any]) -> str:
    parts = [f"{key} {node[key]}" for key in _HINTED if key in node]
    min_items = node.get("minItems")
    if isinstance(min_items, int) and not isinstance(min_items, bool) and min_items > 1:
        parts.append(f"minItems {min_items}")
    return f"(constraints: {', '.join(parts)})" if parts else ""


def _narrow(node: Any) -> Any:
    if isinstance(node, list):
        return [_narrow(item) for item in node]
    if not isinstance(node, Mapping):
        return node
    out: dict[str, Any] = {}
    hint = _constraint_hint(node)
    if hint:
        described = node.get("description")
        out["description"] = f"{described} {hint}" if isinstance(described, str) and described else hint
    for key, value in node.items():
        if key == "description" and hint:
            continue  # 위에서 제약 문장을 덧붙여 이미 실었다
        if key in _DROPPED:
            continue
        if key == "format" and value not in _SUPPORTED_FORMATS:
            continue
        if key == "minItems":
            # 0·1만 받는다. 1보다 큰 하한은 1로 낮춘다 — 「비어 있지 않다」는 뜻은 살리고 나머지는
            # 파서가 다시 센다(떼어 버리면 빈 배열이 합법 응답이 된다).
            if isinstance(value, int) and not isinstance(value, bool) and value > 0:
                out[key] = 1
            continue
        if key in ("enum", "required", "const", "default"):
            out[key] = value
            continue
        if key in ("properties", "$defs", "definitions") and isinstance(value, Mapping):
            # 이 자리의 키는 키워드가 아니라 **이름**이다 — 「pattern」이라는 속성이 키워드로 오인돼
            # 떨어지면 그 필드가 응답에서 통째로 사라진다.
            out[key] = {name: _narrow(sub) for name, sub in value.items()}
            continue
        out[key] = _narrow(value)
    props = out.get("properties")
    if isinstance(props, Mapping) and props:
        order = node.get("propertyOrdering")
        if isinstance(order, list):
            # 선언 순서 = 출력 순서(같은 required 묶음 안). 순서 목록에 없는 키는 뒤에 원래 순서대로.
            ranked = [k for k in order if k in props] + [k for k in props if k not in order]
            out["properties"] = {k: props[k] for k in ranked}
        out["additionalProperties"] = False
    elif out.get("type") == "object":
        # 형태 없는 자유 object — 닫으면 빈 객체만 합법이 된다. 강제하지 않고 통과시킨다(빈 스키마 =
        # 임의 JSON, Gemini 방언과 같은 처리). 검증은 파싱 단계 코드가 이미 한다.
        return {k: v for k, v in out.items() if k in ("description",)}
    return out


def emitted_order(node: Mapping[str, Any]) -> list[str]:
    """이 provider가 실제로 쓰는 키 순서 — required 먼저, 그다음 선택(각 묶음은 선언 순서).

    순서가 계약인 스키마가 이 방언에서도 그 순서로 나오는지를 시험이 확인하는 축이다.
    """
    props = node.get("properties")
    if not isinstance(props, Mapping):
        return []
    required = set(node.get("required") or ())
    return [k for k in props if k in required] + [k for k in props if k not in required]


def complexity(schema: Mapping[str, Any]) -> tuple[int, int]:
    """(선택 파라미터 수, 유니온 파라미터 수) — provider 요청당 한도(24·16)를 시험이 대조하는 값."""
    optional = 0
    unions = 0

    def walk(node: Any) -> None:
        nonlocal optional, unions
        if isinstance(node, list):
            for item in node:
                walk(item)
            return
        if not isinstance(node, Mapping):
            return
        if "anyOf" in node or isinstance(node.get("type"), list):
            unions += 1
        props = node.get("properties")
        if isinstance(props, Mapping):
            required = set(node.get("required") or ())
            optional += sum(1 for key in props if key not in required)
            for sub in props.values():
                walk(sub)
        for key, value in node.items():
            if key not in ("enum", "required", "const", "default", "properties"):
                walk(value)

    walk(schema)
    return optional, unions
