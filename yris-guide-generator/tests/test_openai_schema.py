"""OpenAI 엄격 스키마 방언과 그 역변환 — 강요는 나갈 때, 되돌리기는 들어올 때.

엄격 모드는 선택 필드를 모른다: 전 키가 required이고 모든 객체가 닫혀 있어야 한다. 그래서 선택
필드는 「null을 담을 수 있는 필수 키」가 되는데, 그 null을 그대로 파이프라인에 흘리면 payload
검증이 어휘 위반으로 격리하고 심판 파서는 `str(None)`을 먹는다. 이 스위트가 그 쌍을 고정한다.
"""

from __future__ import annotations

import json

from llm.openai_schema import drop_forced_nulls, to_strict_schema, unwrap_root
from llm.prompts_harness import judge_response_schema
from pipeline.extract.schema import delta_output_schema
from pipeline.extract.vocab import Block


def _violations(schema):
    """엄격 모드가 거부하는 지점(프로브 실증 400 2종): required 누락 · 열린 객체."""
    bad = []

    def walk(node, where):
        if not isinstance(node, dict):
            return
        props = node.get("properties")
        if isinstance(props, dict):
            if set(props) - set(node.get("required") or ()):
                bad.append((where, "required"))
            if node.get("additionalProperties") is not False:
                bad.append((where, "additionalProperties"))
            for key, value in props.items():
                walk(value, f"{where}.{key}")
        if isinstance(node.get("items"), dict):
            walk(node["items"], f"{where}[]")

    walk(schema, "")
    return bad


def test_every_property_becomes_required_and_objects_are_closed() -> None:
    strict = to_strict_schema(
        {
            "type": "object",
            "required": ["a"],
            "properties": {"a": {"type": "string"}, "b": {"type": "string"}},
        }
    )
    assert strict["required"] == ["a", "b"]
    assert strict["additionalProperties"] is False


def test_a_field_that_was_optional_gains_a_null_to_live_in() -> None:
    """강요로 필수가 된 자리에는 「없음」을 표현할 값이 있어야 한다."""
    strict = to_strict_schema(
        {"type": "object", "required": [], "properties": {"note": {"type": "string"}}}
    )
    assert strict["properties"]["note"]["type"] == ["string", "null"]


def test_a_field_that_was_already_required_keeps_its_type() -> None:
    """필수였던 자리에 null을 열면 계약이 느슨해진다 — 강요분에만 연다."""
    strict = to_strict_schema(
        {"type": "object", "required": ["kind"], "properties": {"kind": {"type": "string"}}}
    )
    assert strict["properties"]["kind"]["type"] == "string"


def test_an_enum_only_node_is_not_given_a_guessed_type() -> None:
    """타입을 추측해 넣으면 그 추측이 계약이 된다(Gemini 방언과 반대 방향의 함정)."""
    strict = to_strict_schema(
        {"type": "object", "required": [], "properties": {"kind": {"enum": ["new", "update"]}}}
    )
    assert "type" not in strict["properties"]["kind"]


def test_property_order_survives_the_narrowing() -> None:
    """추론-후-답변처럼 **키 순서가 계약인** 스키마가 있다 — 정렬하면 조용히 뒤집힌다."""
    strict = to_strict_schema(
        {
            "type": "object",
            "required": ["reasoning", "deltas"],
            "properties": {"reasoning": {"type": "object"}, "deltas": {"type": "array"}},
        }
    )
    assert list(strict["properties"]) == ["reasoning", "deltas"]
    assert strict["required"] == ["reasoning", "deltas"]


def test_keywords_the_provider_rejects_are_dropped() -> None:
    strict = to_strict_schema(
        {"$schema": "https://json-schema.org/draft/2020-12/schema", "type": "object", "properties": {}}
    )
    assert "$schema" not in strict


def test_the_real_schemas_pass_the_strict_rules() -> None:
    """이 경로가 막히면 해당 블록·심판 호출 전량이 400으로 죽는다."""
    for layer in ("delta", "view"):
        assert _violations(to_strict_schema(judge_response_schema(layer, ("sec",)))) == []
    for block in (Block.DEDUCTION_BOARD, Block.CHARACTER_GRAPH, Block.MUSIC_RELEASES):
        assert _violations(to_strict_schema(delta_output_schema(block))) == []


# ── 역변환(강요분만 되돌린다) ────────────────────────────────────
def test_only_the_nulls_we_forced_are_removed() -> None:
    schema = {
        "type": "object",
        "required": ["kept"],
        "properties": {"kept": {"type": ["string", "null"]}, "forced": {"type": "string"}},
    }
    assert drop_forced_nulls({"kept": None, "forced": None}, schema) == {"kept": None}


def test_nulls_are_removed_inside_arrays_and_nested_objects() -> None:
    """격리를 부르는 자리가 배열 안이다(추리보드 열 4종이 그 모양)."""
    schema = {
        "type": "object",
        "required": ["deltas"],
        "properties": {
            "deltas": {
                "type": "array",
                "items": {
                    "type": "object",
                    "required": ["payload"],
                    "properties": {
                        "payload": {
                            "type": "object",
                            "required": ["fact"],
                            "properties": {
                                "fact": {"type": "array"},
                                "inference": {"type": "array"},
                            },
                        }
                    },
                },
            }
        },
    }
    out = drop_forced_nulls(
        {"deltas": [{"payload": {"fact": ["a"], "inference": None}}]}, schema
    )
    assert out == {"deltas": [{"payload": {"fact": ["a"]}}]}


def test_a_required_field_that_came_back_null_is_left_for_validation_to_see() -> None:
    """계약 위반을 지워서 감추면 검증이 볼 것을 우리가 없앤 셈이다."""
    schema = {"type": "object", "required": ["kind"], "properties": {"kind": {"type": "string"}}}
    assert drop_forced_nulls({"kind": None}, schema) == {"kind": None}


def test_keys_the_schema_never_declared_are_left_alone() -> None:
    """모르는 키의 null은 우리가 강요한 것이 아니다 — 판단은 파서·검증 몫이다."""
    schema = {"type": "object", "required": [], "properties": {"a": {"type": "string"}}}
    assert drop_forced_nulls({"b": None}, schema) == {"b": None}


def test_a_judge_finding_comes_back_shaped_like_the_parser_expects() -> None:
    """실제 심판 스키마 왕복 — 빈 자리는 키 없음이 되고 값이 있는 자리는 그대로다.

    되돌리지 않으면 파서가 `str(None)`을 먹어 지적 사유가 문자열 `"None"`이 된다(값이 있는 것처럼
    생겼는데 뜻이 없는 상태 — 검수 화면까지 그대로 간다).
    """
    schema = judge_response_schema("view", ("요약",))
    raw = {
        "confidence": 0.97,
        "findings": [
            {
                "criterion": "translation_quality",
                "section": "요약",
                "target": None,
                "reason": "확정 표기가 아니다",
                "evidence_line": None,
                "repair_note": None,
            }
        ],
    }
    finding = drop_forced_nulls(raw, schema)["findings"][0]
    assert set(finding) == {"criterion", "section", "reason"}
    assert finding["reason"] == "확정 표기가 아니다"


def test_the_stripped_finding_parses_into_the_same_verdict_the_other_provider_gives() -> None:
    """되돌린 결과가 **파서를 통과한 뒤**에도 같은지 본다 — 모양이 아니라 뜻이 기준이다."""
    from harness.scoring import _parse_judge

    schema = judge_response_schema("view", ("요약",))
    forced = {
        "confidence": 0.9,
        "findings": [
            {
                "criterion": "translation_quality",
                "section": "요약",
                "target": None,
                "reason": "이유",
                "evidence_line": None,
                "repair_note": None,
            }
        ],
    }
    omitted = {
        "confidence": 0.9,
        "findings": [{"criterion": "translation_quality", "section": "요약", "reason": "이유"}],
    }
    assert _parse_judge(json.dumps(drop_forced_nulls(forced, schema))) == _parse_judge(
        json.dumps(omitted)
    )


# ── 스칼라 루트(닫힌 enum 택1) ────────────────────────────────────
def test_a_scalar_root_is_wrapped_because_the_provider_demands_an_object() -> None:
    """실측 400: 루트가 객체가 아니면 요청 자체가 반려된다(인물 택1이 그 형태다)."""
    strict = to_strict_schema({"type": "string", "enum": ["루피", "조로", "__none__"]})

    assert strict["type"] == "object"
    assert strict["required"] == ["value"]
    assert strict["properties"]["value"]["enum"] == ["루피", "조로", "__none__"]


def test_the_wrapped_value_comes_back_unwrapped() -> None:
    """호출자는 다른 provider에서 받던 것과 같은 스칼라를 본다 — 감싼 사실이 새어 나가지 않는다."""
    schema = {"type": "string", "enum": ["루피", "__none__"]}
    assert unwrap_root({"value": "루피"}, schema) == "루피"


def test_an_object_schema_is_not_wrapped_or_unwrapped() -> None:
    schema = {"type": "object", "required": ["a"], "properties": {"a": {"type": "string"}}}
    assert to_strict_schema(schema)["properties"].keys() == {"a"}
    assert unwrap_root({"a": "x"}, schema) == {"a": "x"}


def test_a_wrapped_response_of_another_shape_is_left_alone() -> None:
    """형태가 다르면 손대지 않는다 — 여기서 판정하면 파싱 실패 정책이 두 군데로 갈린다."""
    schema = {"type": "string", "enum": ["루피"]}
    assert unwrap_root("루피", schema) == "루피"
