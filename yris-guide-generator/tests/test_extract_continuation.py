""" — 강화·소멸의 **이어받을 항목 지목** 채널(주제 키 블록).

대상: `pipeline.extract.schema`(지목 어휘·정합 검증) + `pipeline.extract.pure`(지목이 키를 정한다).

지목 채널이 없던 동안 강화·소멸은 제 제목에서 새 주제 키를 받았고, 접기는 키 단위라 그 순간
앞선 항목과 영영 갈렸다. 재사용 수단이 「같은 제목을 글자 그대로 다시 쓰기」뿐이라 모델이 표현을
바꾸면 그대로 분열했다(실측: 「위대한 항로」 → 「위대한 항로의 지리와 전설」, 「악마의 열매」 →
「수영 능력 상실」). 이 스위트는 그 분열이 **구조적으로 불가능**해졌음을 지킨다.
"""

from __future__ import annotations

import json

import pytest
from pipeline.extract.block_payload import block_is_code_owned
from pipeline.extract.errors import SchemaViolation
from pipeline.extract.pure import KnownTopic, extract_block
from pipeline.extract.schema import (
    _NO_CONTINUATION_LABEL,
    delta_output_schema,
    parse_extraction,
)
from pipeline.extract.vocab import Block, DeltaKind, Lane

from tests.support.extract_builders import (
    SAMPLE_LINES,
    FakeStructuredClient,
    cite,
    extraction_json,
    filled_payload,
    raw_delta,
    snapshot,
)

_TOPIC_BLOCK = Block.WORLD_MEMO
_ENTITY_BLOCK = Block.CHARACTER_GRAPH
_CANDIDATES = ("Devil Fruit", "Grand Line")
EXTRACTED_BLOCKS = [b for b in Block if not block_is_code_owned(b)]


def _obj(**kwargs) -> dict:
    return json.loads(extraction_json(**kwargs))


def _topic_delta(**kwargs) -> dict:
    kwargs.setdefault("name", "Loss of Swimming Ability")
    kwargs.setdefault("entity_kind", "setting")
    kwargs.setdefault("citations", [cite(1, "Devil Fruit")])
    kwargs.setdefault("block", _TOPIC_BLOCK)
    kwargs.setdefault("payload", filled_payload(_TOPIC_BLOCK))
    return raw_delta(**kwargs)


# ── 스키마 어휘 ──────────────────────────────────────────────────────
def test_topic_block_schema_closes_the_pointer_to_the_supplied_candidates() -> None:
    """지목 자리는 닫힌 열거다 — 자유 문자열이면 후보 밖 제목을 지어내 해소가 불가능해진다."""
    schema = delta_output_schema(_TOPIC_BLOCK, _CANDIDATES)
    pointer = schema["properties"]["deltas"]["items"]["properties"]["continues"]
    assert pointer["enum"] == ["Devil Fruit", "Grand Line", _NO_CONTINUATION_LABEL]


def test_entity_block_schema_has_no_pointer_field() -> None:
    """엔티티 키 블록은 이 채널을 갖지 않는다 — 그쪽 키는 대장 경유 이름 일치로 이미 재사용된다."""
    schema = delta_output_schema(_ENTITY_BLOCK, _CANDIDATES)
    assert "continues" not in schema["properties"]["deltas"]["items"]["properties"]


def test_a_topic_block_without_candidates_cannot_even_express_a_continuation() -> None:
    """후보가 없으면 강화·소멸은 성립 불가 — 가리킬 대상이 존재하지 않으므로 어휘에서 뺀다.

    열어 두면 모델이 「앞에 있었을 것 같다」는 사전지식으로 강화를 내고, 지목 없는 그 delta가
    고아 키로 앉는다(이 채널이 없애려는 바로 그 상태다).
    """
    schema = delta_output_schema(_TOPIC_BLOCK, ())
    assert schema["properties"]["deltas"]["items"]["properties"]["kind"]["enum"] == ["new"]


def test_candidate_labels_are_deduplicated_in_declaration_order() -> None:
    schema = delta_output_schema(_TOPIC_BLOCK, ("Grand Line", " Grand Line ", "", "Devil Fruit"))
    assert schema["properties"]["deltas"]["items"]["properties"]["continues"]["enum"] == [
        "Grand Line",
        "Devil Fruit",
        _NO_CONTINUATION_LABEL,
    ]


# ── 지목 ↔ 종류 정합 ─────────────────────────────────────────────────
@pytest.mark.parametrize("kind", ["strengthen", "dissipate"], ids=["strengthen", "dissipate"])
def test_a_continuation_without_a_pointer_is_rejected(kind: str) -> None:
    """강화·소멸을 지목 없이 통과시키면 그 delta가 제 제목에서 새 키를 받아 영구 분열한다."""
    obj = _obj(deltas=[_topic_delta(kind=kind)], reasoning_citations=[cite(1, "Devil Fruit")])
    with pytest.raises(SchemaViolation, match="지목이 없음"):
        parse_extraction(obj, _TOPIC_BLOCK, _CANDIDATES)


@pytest.mark.parametrize("kind", ["strengthen", "dissipate"], ids=["strengthen", "dissipate"])
def test_a_continuation_pointing_outside_the_candidates_is_rejected(kind: str) -> None:
    obj = _obj(
        deltas=[_topic_delta(kind=kind, continues="Red Line")],
        reasoning_citations=[cite(1, "Devil Fruit")],
    )
    with pytest.raises(SchemaViolation, match="후보 목록 밖"):
        parse_extraction(obj, _TOPIC_BLOCK, _CANDIDATES)


def test_a_new_delta_that_points_at_an_existing_item_is_rejected() -> None:
    """신규에 지목을 허용하면 이번 회차에 처음 나온 대상이 남의 키에 얹혀 그 서술을 덮는다."""
    obj = _obj(
        deltas=[_topic_delta(kind="new", continues="Devil Fruit")],
        reasoning_citations=[cite(1, "Devil Fruit")],
    )
    with pytest.raises(SchemaViolation, match="지목하지 않는다"):
        parse_extraction(obj, _TOPIC_BLOCK, _CANDIDATES)


def test_a_continuation_with_a_valid_pointer_parses() -> None:
    obj = _obj(
        deltas=[_topic_delta(kind="strengthen", continues="Devil Fruit")],
        reasoning_citations=[cite(1, "Devil Fruit")],
    )
    parsed = parse_extraction(obj, _TOPIC_BLOCK, _CANDIDATES)
    assert parsed.deltas[0].kind is DeltaKind.STRENGTHEN
    assert parsed.deltas[0].continues == "Devil Fruit"


def test_a_missing_pointer_field_reads_as_no_pointer_and_new_still_parses() -> None:
    """부재는 '지목 없음'이다 — 결손이 더 엄격한 경로로 떨어지므로 관대해도 안전이 안 열린다.

    부재 선언 필드와 같은 규율이다. 신규 산출은 그대로 통과하고, 같은 부재 상태에서 강화·소멸은
    바로 위 케이스가 거부한다.
    """
    obj = _obj(deltas=[_topic_delta(kind="new")], reasoning_citations=[cite(1, "Devil Fruit")])
    parsed = parse_extraction(obj, _TOPIC_BLOCK, _CANDIDATES)
    assert parsed.deltas[0].continues == ""


def test_an_entity_block_ignores_the_pointer_channel_entirely() -> None:
    """엔티티 키 블록에는 지목이 아예 없다 — 강화가 지목 없이도 정상 파싱된다(종전 계약 유지)."""
    obj = _obj(
        deltas=[raw_delta(kind="strengthen", name="Luffy", citations=[cite(1, "Luffy")])],
        reasoning_citations=[cite(1, "Luffy")],
    )
    parsed = parse_extraction(obj, _ENTITY_BLOCK, _CANDIDATES)
    assert parsed.deltas[0].kind is DeltaKind.STRENGTHEN
    assert parsed.deltas[0].continues == ""


# ── 민팅 — 지목이 제목을 이긴다 ──────────────────────────────────────
def _world_memo_response(*, title: str, kind: str, continues: str | None) -> str:
    payload = filled_payload(_TOPIC_BLOCK)
    payload["worldMemo"][0]["title"] = title
    return extraction_json(
        deltas=[
            raw_delta(
                kind=kind,
                entity_kind="setting",
                name=title,
                payload=payload,
                citations=[cite(1, SAMPLE_LINES[0][:12])],
                block=_TOPIC_BLOCK,
                continues=continues,
            )
        ],
        reasoning_citations=[cite(1, SAMPLE_LINES[0][:12])],
    )


def _extract(response: str, *, known: tuple[KnownTopic, ...]):
    return extract_block(
        client=FakeStructuredClient(responses=[response]),
        model="m",
        retries=0,
        block=_TOPIC_BLOCK,
        lines=SAMPLE_LINES,
        episode_ordinal=4,
        anime_id=21,
        lane=Lane.CANON,
        filler_arc_id=None,
        snapshot=snapshot(),
        known_topics=known,
    )


_DEVIL_FRUIT = KnownTopic(
    fold_key="21:world-memo:devil-fruit", topic="Devil Fruit", first_episode=1
)


def test_a_pointed_continuation_folds_onto_the_existing_key_despite_a_new_title() -> None:
    """이 스위트의 핵심 회귀 — 제목이 완전히 달라도 지목이 있으면 **기존 키**로 접힌다.

    실측 그대로의 형태다: 4화가 「Loss of Swimming Ability」라는 새 제목으로 1화 「Devil Fruit」을
    강화했는데, 지목 채널이 없던 동안 그 delta는 `21:world-memo:loss-of-swimming-ability`라는
    새 키를 받아 별개 카드로 앉았다. 지목이 키를 정하면 제목 표현은 키 정체성에 관여하지 않는다.
    """
    result = _extract(
        _world_memo_response(
            title="Loss of Swimming Ability", kind="strengthen", continues="Devil Fruit"
        ),
        known=(_DEVIL_FRUIT,),
    )
    assert not result.isolated
    assert [f.fold_key for f in result.facts] == ["21:world-memo:devil-fruit"]


def test_an_unpointed_new_delta_still_mints_from_its_own_title() -> None:
    """지목이 없으면 종전대로 제목에서 키가 나온다 — 신규 산출 경로는 그대로다."""
    result = _extract(
        _world_memo_response(title="Sea King Species", kind="new", continues=None),
        known=(_DEVIL_FRUIT,),
    )
    assert not result.isolated
    assert [f.fold_key for f in result.facts] == ["21:world-memo:sea-king-species"]


def test_a_continuation_that_cannot_be_pointed_is_isolated_not_silently_reminted() -> None:
    """후보가 없는 회차에서 강화가 오면 격리한다 — 조용히 새 키를 만들면 분열이 되돌아온다."""
    result = _extract(
        _world_memo_response(title="Loss of Swimming Ability", kind="strengthen", continues=None),
        known=(),
    )
    assert result.isolated


# ── provider 적합성 ─────────────────────────────────────────────────
@pytest.mark.parametrize("block", EXTRACTED_BLOCKS, ids=[b.value for b in EXTRACTED_BLOCKS])
def test_no_enum_in_the_response_schema_carries_an_empty_value(block: Block) -> None:
    """응답 스키마의 어떤 열거값도 비어 있지 않다 — provider가 빈 열거값을 거부한다.

    실측: 「지목 없음」을 빈 문자열로 두었더니 `response_schema…enum[0]: cannot be empty`로
    주제 키 블록 전량이 400을 받았고 추출 격리율 0.625로 차단 전환됐다. 유닛 스위트는 스키마를
    **만들기만** 하고 provider에 태우지 않으므로 이 축은 단정으로만 지킬 수 있다.
    """

    def walk(node: object, path: str) -> None:
        if isinstance(node, dict):
            values = node.get("enum")
            if isinstance(values, list):
                assert all(
                    isinstance(v, str) and v.strip() for v in values
                ), f"{path}.enum에 빈 값: {values!r}"
            for name, child in node.items():
                walk(child, f"{path}.{name}")
        elif isinstance(node, list):
            for index, child in enumerate(node):
                walk(child, f"{path}[{index}]")

    walk(delta_output_schema(block, _CANDIDATES), block.value)
    walk(delta_output_schema(block, ()), f"{block.value}<no-candidates>")


def test_the_sentinel_label_reads_back_as_no_pointer() -> None:
    """표식은 「지목 없음」과 같은 뜻이다 — 신규가 그것을 골라도 통과한다."""
    obj = _obj(
        deltas=[_topic_delta(kind="new", continues=_NO_CONTINUATION_LABEL)],
        reasoning_citations=[cite(1, "Devil Fruit")],
    )
    parsed = parse_extraction(obj, _TOPIC_BLOCK, _CANDIDATES)
    assert parsed.deltas[0].continues == ""


def test_a_candidate_colliding_with_the_sentinel_is_dropped() -> None:
    """표식과 같은 라벨은 후보에서 뺀다 — 두면 지목이 「없음」으로 오독돼 대응 키를 잃는다."""
    schema = delta_output_schema(_TOPIC_BLOCK, ("Devil Fruit", _NO_CONTINUATION_LABEL))
    assert schema["properties"]["deltas"]["items"]["properties"]["continues"]["enum"] == [
        "Devil Fruit",
        _NO_CONTINUATION_LABEL,
    ]


# ── 거부 사유를 싣는 재시도 ──────────────────────────────────────────
def test_all_continuation_violations_in_one_response_are_reported_together() -> None:
    """첫 위반에서 멈추면 재시도가 하나만 고치고 다른 하나로 다시 거부된다(실측 84화 첫 응답)."""
    obj = _obj(
        deltas=[
            _topic_delta(kind="strengthen", name="Anti-personnel ODM gear"),
            _topic_delta(kind="new", name="Campfire Altercation", continues="Devil Fruit"),
        ],
        reasoning_citations=[cite(1, "Devil Fruit")],
    )
    with pytest.raises(SchemaViolation, match="지목이 없음") as caught:
        parse_extraction(obj, _TOPIC_BLOCK, _CANDIDATES)

    assert "지목하지 않는다" in str(caught.value)
    problems = caught.value.problems
    assert len(problems) == 2
    assert "Anti-personnel ODM gear" in problems[0] and "kind=new" in problems[0]
    assert "Campfire Altercation" in problems[1] and "「Devil Fruit」" in problems[1]


def test_a_structural_violation_after_a_continuation_violation_keeps_both_reasons() -> None:
    obj = _obj(
        deltas=[
            _topic_delta(kind="strengthen", name="Anti-personnel ODM gear"),
            _topic_delta(kind="rename"),
        ],
        reasoning_citations=[cite(1, "Devil Fruit")],
    )
    with pytest.raises(SchemaViolation, match="kind 닫힌 어휘") as caught:
        parse_extraction(obj, _TOPIC_BLOCK, _CANDIDATES)

    assert any("Anti-personnel ODM gear" in p for p in caught.value.problems)
    assert any(p.startswith("응답 형식 위반") for p in caught.value.problems)


def _retry_extract(*responses: str):
    client = FakeStructuredClient(responses=list(responses))
    result = extract_block(
        client=client,
        model="m",
        retries=1,
        block=_TOPIC_BLOCK,
        lines=SAMPLE_LINES,
        episode_ordinal=4,
        anime_id=21,
        lane=Lane.CANON,
        filler_arc_id=None,
        snapshot=snapshot(),
        known_topics=(_DEVIL_FRUIT,),
    )
    return result, client


def test_a_retry_that_drops_the_rejected_facts_into_no_events_is_isolated() -> None:
    """규칙을 피하려 사실을 버리고 「사건 없음」으로 빠지면 빈 버전이 저장돼 다시 뽑히지 않는다."""
    rejected = _world_memo_response(title="Anti-personnel ODM gear", kind="strengthen", continues=None)
    escaped = extraction_json(deltas=[], no_events=True)

    result, _client = _retry_extract(rejected, escaped)

    assert result.isolated


def test_a_first_call_that_declares_no_events_is_still_accepted() -> None:
    """거부가 없던 첫 콜의 사건 없음 선언은 종전대로 정상 0건 종료다."""
    result, client = _retry_extract(extraction_json(deltas=[], no_events=True))

    assert not result.isolated and not result.facts
    assert client.call_count == 1

