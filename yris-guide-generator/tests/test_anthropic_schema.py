"""Anthropic 구조화 출력 방언 — 운영 스키마 전량이 provider가 받는 형태로 좁혀지는가(실 API 0).

provider가 400으로 반려하는 키워드가 하나라도 남으면 그 용도 콜이 **전부** 실패하고, 그 실패는 첫
실 호출에서야 드러난다(그 시점의 비용은 런 하나가 통째로 정지하는 것이다). 순서가 계약인 스키마
(추론-후-답변)는 이 provider의 출력 순서 규칙(required 먼저, 각 묶음은 선언 순서)으로도 같은 순서가
나와야 한다.
"""

from __future__ import annotations

from typing import Any

import pytest
from harness.vocab import Layer
from llm.anthropic_schema import complexity, emitted_order, to_anthropic_schema
from llm.prompts_harness import judge_response_schema
from llm.prompts_semantic import SEMANTIC_SCHEMA
from llm.prompts_subtitle import DERIVE_SCHEMA, ENRICH_SCHEMA, SCORE_RECHECK_SCHEMA, SCORE_SCHEMA
from llm.prompts_synopsis import REWRITE_SCHEMA, SYNOPSIS_SCHEMA, VERDICT_SCHEMA
from llm.prose_channel import PROSE_TEXT_SCHEMA
from pipeline.extract.block_payload import block_is_code_owned
from pipeline.extract.schema import delta_output_schema
from pipeline.extract.vocab import Block, uses_topic_key
from pipeline.process.llm_bindings import PICK_NONE, TERM_TRANSLATION_SCHEMA, compact_cards_schema

# 요청당 한도(공식 문서): 선택 파라미터 24개, 유니온(anyOf·타입 배열) 16개.
_MAX_OPTIONAL = 24
_MAX_UNIONS = 16

_REJECTED = {
    "propertyOrdering",
    "minimum",
    "maximum",
    "exclusiveMinimum",
    "exclusiveMaximum",
    "multipleOf",
    "minLength",
    "maxLength",
    "maxItems",
    "pattern",
    "$schema",
}

_SCHEMAS: list[tuple[str, dict[str, Any]]] = [
    ("derive", DERIVE_SCHEMA),
    ("score", SCORE_SCHEMA),
    ("score_recheck", SCORE_RECHECK_SCHEMA),
    ("enrich", ENRICH_SCHEMA),
    ("judge_delta", judge_response_schema(Layer.DELTA)),
    ("judge_view", judge_response_schema(Layer.VIEW)),
    ("semantic", SEMANTIC_SCHEMA),
    ("term_translation", dict(TERM_TRANSLATION_SCHEMA)),
    ("compact_cards", compact_cards_schema(3)),
    ("prose_text", PROSE_TEXT_SCHEMA),
    ("synopsis", SYNOPSIS_SCHEMA),
    ("synopsis_rewrite", REWRITE_SCHEMA),
    ("synopsis_verdict", VERDICT_SCHEMA),
    ("glossary_pick", {"type": "string", "enum": ["Eren Yeager", "Grisha Yeager", PICK_NONE]}),
    *[(f"delta_{b.value}", delta_output_schema(b)) for b in Block if not block_is_code_owned(b)],
    # 지목 후보·기존 이름이 실린 형태 — 운영 콜은 대부분 이 모양이다(enum·선택 키가 늘어난다).
    *[
        (
            f"delta_{b.value}_with_context",
            delta_output_schema(
                b,
                topic_candidates=("Battle of Trost", "Clash of the Titans"),
                known_names=("Eren Yeager", "Mikasa Ackerman"),
            ),
        )
        for b in Block
        if not block_is_code_owned(b) and uses_topic_key(b)
    ],
    # 기존 항목 이름 채널(`used_known`)은 엔티티 키 블록(능력 정리 등)에 실린다 — 주제 키 블록만 돌면
    # 2화부터 실제로 나가는 그 모양이 빠진다.
    *[
        (
            f"delta_{b.value}_with_known",
            delta_output_schema(b, known_names=("Eren Yeager", "Founding Titan")),
        )
        for b in Block
        if not block_is_code_owned(b) and not uses_topic_key(b)
    ],
]
_IDS = [name for name, _ in _SCHEMAS]


def _walk(node: Any, path: str, visit) -> None:
    if isinstance(node, list):
        for i, item in enumerate(node):
            _walk(item, f"{path}[{i}]", visit)
        return
    if not isinstance(node, dict):
        return
    visit(node, path)
    for key, value in node.items():
        if key in ("enum", "required", "const", "default"):
            continue
        if key in ("properties", "$defs", "definitions") and isinstance(value, dict):
            for name, sub in value.items():
                _walk(sub, f"{path}.{name}", visit)
            continue
        _walk(value, f"{path}/{key}", visit)


@pytest.mark.parametrize(("name", "schema"), _SCHEMAS, ids=_IDS)
def test_every_structured_schema_narrows_to_keywords_the_provider_accepts(name, schema) -> None:
    narrowed = to_anthropic_schema(schema)
    assert narrowed.get("type") == "object"  # 루트는 객체(스칼라는 감싼다)

    def visit(node: dict, path: str) -> None:
        assert not (set(node) & _REJECTED), f"{path}: 미지원 키워드 {sorted(set(node) & _REJECTED)}"
        if node.get("properties"):
            assert node.get("additionalProperties") is False, f"{path}: 닫히지 않은 객체"
        if "minItems" in node:
            assert node["minItems"] in (0, 1), f"{path}: minItems {node['minItems']}"

    _walk(narrowed, name, visit)


@pytest.mark.parametrize(("name", "schema"), _SCHEMAS, ids=_IDS)
def test_ordered_schemas_come_out_in_their_contract_order(name, schema) -> None:
    """추론-후-답변: 원본의 `propertyOrdering`이 이 provider의 실제 출력 순서와 같아야 한다."""
    narrowed = to_anthropic_schema(schema)
    originals: dict[str, list[str]] = {}

    def collect(node: dict, path: str) -> None:
        if isinstance(node.get("propertyOrdering"), list):
            originals[path] = [k for k in node["propertyOrdering"] if k in node.get("properties", {})]

    def check(node: dict, path: str) -> None:
        if path in originals:
            assert emitted_order(node)[: len(originals[path])] == originals[path], path

    _walk(schema, name, collect)
    _walk(narrowed, name, check)


@pytest.mark.parametrize(("name", "schema"), _SCHEMAS, ids=_IDS)
def test_every_structured_schema_fits_the_per_request_complexity_limits(name, schema) -> None:
    optional, unions = complexity(to_anthropic_schema(schema))
    assert optional <= _MAX_OPTIONAL, f"{name}: 선택 파라미터 {optional}"
    assert unions <= _MAX_UNIONS, f"{name}: 유니온 {unions}"


def test_a_property_named_like_a_keyword_survives_the_narrowing() -> None:
    """속성 이름은 키워드가 아니다 — 「pattern」이라는 필드가 키워드로 오인돼 떨어지면 응답에서 사라진다."""
    schema = {
        "type": "object",
        "required": ["pattern", "format"],
        "properties": {"pattern": {"type": "string", "pattern": "^a$"}, "format": {"type": "string"}},
    }
    narrowed = to_anthropic_schema(schema)
    assert set(narrowed["properties"]) == {"pattern", "format"}
    assert narrowed["properties"]["pattern"] == {"type": "string"}


def test_a_free_form_object_is_left_unconstrained_rather_than_closed_empty() -> None:
    """속성 없는 object를 닫으면 빈 객체만 합법이 된다 — 강제하지 않고 통과시킨다."""
    narrowed = to_anthropic_schema(
        {"type": "object", "required": ["payload"], "properties": {"payload": {"type": "object"}}}
    )
    assert narrowed["properties"]["payload"] == {}


def test_dropped_bounds_stay_visible_to_the_model_as_a_description() -> None:
    """강제는 파서가 다시 하지만, 상한 흔적까지 지우면 모델은 「1개만」을 모른 채 여러 개를 낸다."""
    narrowed = to_anthropic_schema(
        {
            "type": "object",
            "required": ["music", "line"],
            "properties": {
                "music": {
                    "type": "array",
                    "maxItems": 1,
                    "description": "삽입곡",
                    "items": {"type": "string"},
                },
                "line": {"type": "integer", "minimum": 1},
            },
        }
    )
    music = narrowed["properties"]["music"]
    assert "maxItems" not in music
    assert music["description"] == "삽입곡 (constraints: maxItems 1)"
    assert narrowed["properties"]["line"] == {"type": "integer", "description": "(constraints: minimum 1)"}


def test_a_minimum_item_count_above_one_is_lowered_to_non_empty() -> None:
    narrowed = to_anthropic_schema(
        {"type": "object", "required": ["xs"], "properties": {"xs": {"type": "array", "minItems": 3}}}
    )
    assert narrowed["properties"]["xs"]["minItems"] == 1
