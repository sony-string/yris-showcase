""" — 내부 delta 출력 스키마: reasoning 최상단·JSON schema strict·닫힌 어휘(QC-3).

대상: `pipeline.extract.schema`. structured output이 강제하는 것을 코드가 이중 재확인한다
(생성/검증 분리 — 빈 delta '성공' 방지). LLM 무관여(결정적 파싱·구조 검증).
"""

from __future__ import annotations

import json

import pytest
from pipeline.extract import vocab
from pipeline.extract.errors import SchemaViolation
from pipeline.extract.schema import delta_output_schema, parse_extraction
from pipeline.extract.vocab import Block, DeltaKind, EntityKind

from tests.support.extract_builders import cite, extraction_json, minimal_payload, raw_delta

_BLOCK = Block.CHARACTER_GRAPH


def _obj(**kwargs) -> dict:
    return json.loads(extraction_json(**kwargs))


def test_parse_extraction_accepts_reasoning_first_valid_payload() -> None:
    obj = _obj(
        deltas=[raw_delta(name="Reg", citations=[cite(1, "Reg meets")])],
        reasoning_citations=[cite(1, "Reg meets")],
    )
    parsed = parse_extraction(obj, _BLOCK)
    assert parsed.deltas[0].kind is DeltaKind.NEW
    assert parsed.deltas[0].entity_kind is EntityKind.CHARACTER


def test_parse_extraction_rejects_when_deltas_precede_reasoning() -> None:
    # 추론-후-답변 순서 위반(reasoning이 최상단 첫 키가 아님) —.
    obj = _obj(
        deltas=[raw_delta(name="Reg", citations=[cite(1, "Reg")])],
        reasoning_first=False,
    )
    with pytest.raises(SchemaViolation):
        parse_extraction(obj, _BLOCK)


@pytest.mark.parametrize(
    "mutate",
    [
        pytest.param(lambda o: o["deltas"][0].__setitem__("kind", "invented"), id="kind-open-vocab"),
        pytest.param(
            lambda o: o["deltas"][0].__setitem__("entity_kind", "weapon"),
            id="entity-kind-open-vocab",
        ),
        pytest.param(lambda o: o["deltas"][0].pop("citations"), id="missing-required-field"),
        pytest.param(
            lambda o: o["deltas"][0].__setitem__("confident", "yes"), id="confident-not-bool"
        ),
        pytest.param(
            lambda o: o["deltas"][0]["citations"].__setitem__(0, {"line": 0, "quote": "x"}),
            id="line-below-one",
        ),
        pytest.param(lambda o: o.__setitem__("extra", 1), id="additional-top-key"),
        pytest.param(lambda o: o["deltas"][0].__setitem__("payload", {}), id="payload-empty"),
        pytest.param(
            lambda o: o["deltas"][0].__setitem__("payload", {"significance": "자유 어휘"}),
            id="payload-free-vocabulary",
        ),
        pytest.param(
            lambda o: o["deltas"][0]["payload"]["characters"][0].__setitem__("epNum", 3),
            id="payload-code-owned-axis",
        ),
        pytest.param(
            lambda o: o["deltas"][0]["payload"]["characters"][0].pop("description"),
            id="payload-missing-contract-field",
        ),
    ],
)
def test_parse_extraction_rejects_schema_violations(mutate) -> None:
    obj = _obj(deltas=[raw_delta(name="Reg", citations=[cite(1, "Reg")])])
    mutate(obj)
    with pytest.raises(SchemaViolation):
        parse_extraction(obj, _BLOCK)


def test_parse_extraction_rejects_payload_of_another_block() -> None:
    """블록별 어휘 — 다른 블록의 적합 payload도 이 블록에서는 위반이다(닫힌 어휘)."""
    obj = _obj(
        deltas=[
            raw_delta(
                name="Reg",
                payload=minimal_payload(Block.CLUE_BOARD),
                citations=[cite(1, "Reg")],
            )
        ]
    )
    with pytest.raises(SchemaViolation):
        parse_extraction(obj, _BLOCK)


def test_delta_output_schema_is_strict_and_reasoning_first() -> None:
    schema = delta_output_schema(_BLOCK)
    assert schema["additionalProperties"] is False
    # reasoning이 required의 첫 원소(추론-후-답변 신호).
    assert schema["required"][0] == "reasoning"
    delta_props = schema["properties"]["deltas"]["items"]["properties"]
    assert set(delta_props["kind"]["enum"]) == {k.value for k in DeltaKind}


def test_delta_output_schema_orders_reasoning_before_the_answer_for_the_provider() -> None:
    """추론-후-답변은 파서가 거부 사유로 삼는 계약이라 순서를 provider에 명시한다.

    프롬프트 문면에만 맡기면 순서 하나 어긋난 응답이 재호출 예산을 태우고 격리로 끝난다.
    """
    schema = delta_output_schema(_BLOCK)
    assert schema["propertyOrdering"][0] == "reasoning"
    assert schema["propertyOrdering"] == schema["required"]


# ── 블록별 종류 닫힘(스키마 강제 ↔ 파이썬 게이트 단일 원천) ────────
@pytest.mark.parametrize(
    ("block", "expected"),
    [
        pytest.param(Block.BATTLE_RECORD, ["battle"], id="battle-record"),
        pytest.param(Block.CHARACTER_GRAPH, ["character"], id="character-graph"),
        pytest.param(Block.ABILITY_TABLE, ["ability"], id="ability-table"),
    ],
)
def test_delta_output_schema_closes_entity_kind_over_the_mapped_block_kind(block, expected) -> None:
    """전투 기록 콜이 setting delta를 내는 조합은 응답 형식부터 성립하지 않아야 한다(실측 사고).

    게이트가 그것을 잡아 격리했지만, 다섯 종류를 다 열어 둔 스키마가 애초에 그 산출을 허용했다.
    """
    entity_kind = delta_output_schema(block)["properties"]["deltas"]["items"]["properties"][
        "entity_kind"
    ]
    assert entity_kind["enum"] == expected


def test_delta_output_schema_keeps_the_full_vocabulary_where_the_mapping_is_silent() -> None:
    """주제 키 블록은 종류가 fold 키에 관여하지 않아 매핑이 아무 말도 하지 않는다.

    스키마가 매핑보다 더 좁히면 게이트가 통과시킬 산출을 provider가 막는 두 벌 규칙이 된다.
    """
    entity_kind = delta_output_schema(Block.CLUE_BOARD)["properties"]["deltas"]["items"][
        "properties"
    ]["entity_kind"]
    assert set(entity_kind["enum"]) == {k.value for k in EntityKind}


def test_delta_output_schema_follows_the_mapping_when_it_changes(monkeypatch) -> None:
    """정본 매핑을 고치면 스키마가 따라온다 — 어휘를 두 벌로 적으면 생기는 드리프트 차단."""
    monkeypatch.setitem(vocab.BLOCK_ENTITY_KIND, Block.CLUE_BOARD, EntityKind.CLUE)
    entity_kind = delta_output_schema(Block.CLUE_BOARD)["properties"]["deltas"]["items"][
        "properties"
    ]["entity_kind"]
    assert entity_kind["enum"] == ["clue"]


def test_delta_output_schema_payload_slot_is_block_scoped_not_free_object() -> None:
    """payload 자리가 블록별로 닫힌다 — 자유 object였다면 provider 강제가 사라진다."""
    payload_slot = delta_output_schema(_BLOCK)["properties"]["deltas"]["items"]["properties"][
        "payload"
    ]
    assert payload_slot["properties"], "payload 자리에 properties가 없다(자유 형식 회귀)"
    assert payload_slot["additionalProperties"] is False
    assert payload_slot["required"] == ["characters"]


# ── 블록→종류 결정적 매핑·주제어 실재(fold 키 규약) ────────
def _deltas(block, payload=None, *, entity_kind="character", name="Reg"):
    return _obj(
        deltas=[
            raw_delta(
                entity_kind=entity_kind,
                name=name,
                payload=payload if payload is not None else minimal_payload(block),
                citations=[cite(1, "Reg")],
                block=block,
            )
        ]
    )


@pytest.mark.parametrize(
    ("block", "wrong_kind"),
    [
        (Block.CHARACTER_GRAPH, "setting"),
        (Block.ABILITY_TABLE, "character"),
        (Block.BATTLE_RECORD, "clue"),
    ],
    ids=["character-graph", "ability-table", "battle-record"],
)
def test_parse_extraction_rejects_entity_kind_outside_the_block_mapping(block, wrong_kind) -> None:
    """인물 필수 3블록은 블록→종류가 결정적이다 — 어긋난 종류는 의미 검증 실패(격리 경로)."""
    with pytest.raises(SchemaViolation):
        parse_extraction(_deltas(block, entity_kind=wrong_kind), block)


@pytest.mark.parametrize(
    ("block", "expected"),
    [
        (Block.CHARACTER_GRAPH, "character"),
        (Block.ABILITY_TABLE, "ability"),
        (Block.BATTLE_RECORD, "battle"),
    ],
    ids=["character-graph", "ability-table", "battle-record"],
)
def test_parse_extraction_accepts_the_mapped_entity_kind(block, expected) -> None:
    parsed = parse_extraction(_deltas(block, entity_kind=expected), block)
    assert parsed.deltas[0].entity_kind.value == expected


def test_parse_extraction_rejects_empty_music_array() -> None:
    """실질 공백 delta — `{"music": []}`가 '성공'으로 통과하던 경로(재현)를 막는다."""
    with pytest.raises(SchemaViolation):
        parse_extraction(
            _deltas(Block.MUSIC_RELEASES, {"music": []}, entity_kind="setting"),
            Block.MUSIC_RELEASES,
        )


def test_parse_extraction_rejects_blank_topic_word() -> None:
    # 주제어가 공백이면 주제 키를 만들 수 없다 — 스키마는 통과해도 의미 검증에서 걸린다.
    payload = minimal_payload(Block.MUSIC_RELEASES)
    payload["music"][0]["title"] = "   "
    with pytest.raises(SchemaViolation):
        parse_extraction(_deltas(Block.MUSIC_RELEASES, payload, entity_kind="setting"),
                         Block.MUSIC_RELEASES)


def _episode_summary_with(payload: dict) -> dict:
    return _obj(
        deltas=[
            raw_delta(
                entity_kind="setting",
                name="Episode summary",
                payload=payload,
                citations=[cite(1, "Reg")],
                block=Block.EPISODE_SUMMARY,
            )
        ]
    )


def test_parse_extraction_rejects_episode_summary_without_summary_pieces() -> None:
    """빈 조각 배열이 '성공'으로 저장되던 경로(실측 — 작품 17 47화 `summaryBase: []`)를 막는다."""
    payload = {"synopsisText": "Rudeus mourns Paul.", "summaryBase": []}
    with pytest.raises(SchemaViolation):
        parse_extraction(_episode_summary_with(payload), Block.EPISODE_SUMMARY)


@pytest.mark.parametrize("synopsis", ["", "   "], ids=["empty", "blank"])
def test_parse_extraction_rejects_episode_summary_with_blank_synopsis(synopsis: str) -> None:
    """리드 문단이 빈 회차 요약은 회차 요약이 아니다 — 조각이 있어도 거부한다(같은 실측 47화)."""
    payload = {
        "synopsisText": synopsis,
        "summaryBase": [{"title": "Grief", "description": "Rudeus mourns Paul."}],
    }
    with pytest.raises(SchemaViolation):
        parse_extraction(_episode_summary_with(payload), Block.EPISODE_SUMMARY)


def _episode_summary_deltas(count: int) -> dict:
    return _obj(
        deltas=[
            raw_delta(
                entity_kind="setting",
                name=f"topic {index}",
                payload=minimal_payload(Block.EPISODE_SUMMARY),
                citations=[cite(1, "Reg")],
                block=Block.EPISODE_SUMMARY,
            )
            for index in range(count)
        ]
    )


def test_episode_summary_call_yields_exactly_one_delta() -> None:
    """회차 요약은 회차 하나를 통째로 요약한다 — 콜당 1건이 정의고, 그 1건은 통과한다."""
    parsed = parse_extraction(_episode_summary_deltas(1), Block.EPISODE_SUMMARY)
    assert len(parsed.deltas) == 1


def test_episode_summary_call_with_two_deltas_is_a_schema_violation() -> None:
    """다건은 정의 위반이자 실측 소실의 기전이다(고정 주제어 탓에 fold 키가 겹쳐 한 건만 남았다).

    잘라서 통과시키지 않는다 — 어느 건을 버릴지의 근거가 없다. 위반은 기존 실패 정책 경로(결정적
    재호출 → 격리)로 간다.
    """
    with pytest.raises(SchemaViolation, match="상한 초과"):
        parse_extraction(_episode_summary_deltas(2), Block.EPISODE_SUMMARY)


def test_episode_summary_output_schema_declares_the_single_delta_bound() -> None:
    """provider 단계에서 먼저 막는다 — 코드 재확인은 방언 변환이 상한을 떨어뜨릴 때의 이중 방어다."""
    schema = delta_output_schema(Block.EPISODE_SUMMARY)
    assert schema["properties"]["deltas"]["maxItems"] == 1


@pytest.mark.parametrize(
    "block",
    [Block.CLUE_BOARD, Block.TIMELINE, Block.WORLD_MEMO],
    ids=["clue-board", "timeline", "world-memo"],
)
def test_blocks_without_a_delta_bound_keep_the_array_open(block: Block) -> None:
    """상한은 회차 요약만의 규율이다 — 누적 블록은 한 회차에 여러 사실을 낸다."""
    assert "maxItems" not in delta_output_schema(block)["properties"]["deltas"]


@pytest.mark.parametrize("entity_kind", ["clue", "battle", "setting"], ids=["clue", "battle", "setting"])
def test_parse_extraction_accepts_any_entity_kind_on_topic_key_blocks(entity_kind) -> None:
    """주제 키 블록에는 종류 매핑이 없다 — 종류 값이 무엇이든 파싱은 통과한다(키에 무관여).

    민팅이 그 값을 쓰지 않는다는 단정은 `test_extract_pure`가 결과 키로 확인한다.
    """
    parsed = parse_extraction(
        _deltas(Block.MUSIC_RELEASES, entity_kind=entity_kind), Block.MUSIC_RELEASES
    )
    assert parsed.deltas[0].payload["music"][0]["title"]


# ── 시즌 요약 콜당 1건 ────────────────────────────────────────────────
# ── 사건 없음 선언 ────────────────────────────────────────────────────
def test_parse_extraction_reads_the_declared_absence_of_events() -> None:
    """선언은 정상 0건 종료의 근거다 — 파서가 그 값을 산출에 실어 상위가 격리와 나눌 수 있게 한다."""
    parsed = parse_extraction(
        _obj(deltas=[], no_events=True, note="이번 회차 줄거리에 전투 서술이 없다"),
        Block.BATTLE_RECORD,
    )
    assert parsed.no_events is True
    assert parsed.deltas == ()


def test_parse_extraction_treats_a_missing_absence_field_as_no_declaration() -> None:
    """선언 필드가 없는 응답은 '선언 없음'이다 — 침묵을 '없음'으로 읽으면 빈 delta가 성공한다."""
    obj = _obj(deltas=[raw_delta(name="Reg", citations=[cite(1, "Reg meets")])])
    obj.pop("no_events")
    assert parse_extraction(obj, _BLOCK).no_events is False


def test_absence_declaration_with_deltas_is_a_schema_violation() -> None:
    """선언과 산출의 동시 제출은 모순이다 — 어느 쪽이 참인지 고를 근거가 없다."""
    obj = _obj(
        deltas=[raw_delta(name="Reg", citations=[cite(1, "Reg meets")])],
        no_events=True,
    )
    with pytest.raises(SchemaViolation, match="동시 제출"):
        parse_extraction(obj, _BLOCK)


def test_absence_declaration_without_a_reason_is_a_schema_violation() -> None:
    """사유 없는 선언은 판단하지 않은 것과 구분되지 않는다 — 값싼 탈출구를 막는다."""
    with pytest.raises(SchemaViolation, match="사유"):
        parse_extraction(_obj(deltas=[], no_events=True, note=""), Block.BATTLE_RECORD)


@pytest.mark.parametrize(
    "block",
    [Block.EPISODE_SUMMARY, Block.SEASON_SUMMARY],
    ids=["episode-summary", "season-summary"],
)
def test_absence_declaration_is_rejected_on_blocks_that_always_have_content(block) -> None:
    """회차·시즌 요약에는 '없는 회차'가 없다 — 선언을 허용하면 결손이 정상 종료로 숨는다."""
    with pytest.raises(SchemaViolation, match="선언 대상이 아님"):
        parse_extraction(_obj(deltas=[], no_events=True, note="없음"), block)


def test_absence_field_is_required_in_the_output_schema_of_declarable_blocks() -> None:
    """선택 필드면 모델이 대개 생략한다 — 그러면 '없음'과 '못 뽑음'이 다시 같은 침묵이 된다."""
    schema = delta_output_schema(Block.BATTLE_RECORD)
    assert "no_events" in schema["required"]
    assert schema["properties"]["no_events"]["type"] == "boolean"


def test_absence_field_is_absent_from_the_output_schema_of_non_declarable_blocks() -> None:
    schema = delta_output_schema(Block.EPISODE_SUMMARY)
    assert "no_events" not in schema["properties"]
    assert "no_events" not in schema["required"]


def test_parse_extraction_strips_inline_line_markers_but_keeps_the_citation_field() -> None:
    """모델이 인용 칸에 적을 줄 번호를 본문에도 괄호로 붙여 낸다(자막 줄거리 입력 실측). 파서가 이름·
    payload 본문의 표기만 지우고 인용 칸은 그대로 넘긴다 — 주제어(주제 키의 재료)도 지운 값이다."""
    from pipeline.extract.block_payload import topic_word
    from pipeline.extract.delta import RawCitation

    payload = {
        "scope": "Yuru's guardians (line 4)",
        "columns": {
            "fact": [{"title": "Loyalty", "detail": "The guardians answer to Yuru, not Dera (line 4)."}],
            "evidence": [{"title": "Oath", "detail": "They swore it twice (lines 14, 15)."}],
            "suspicion": [],
        },
    }
    obj = _obj(
        deltas=[
            raw_delta(
                entity_kind="clue",
                name="Guardians (line 4)",
                payload=payload,
                citations=[cite(4, "answer to Yuru"), cite(14, "swore")],
                block=Block.DEDUCTION_BOARD,
            )
        ],
        reasoning_citations=[cite(4, "answer to Yuru")],
    )

    delta = parse_extraction(obj, Block.DEDUCTION_BOARD).deltas[0]

    assert delta.name == "Guardians"
    assert delta.payload == {
        "scope": "Yuru's guardians",
        "columns": {
            "fact": [{"title": "Loyalty", "detail": "The guardians answer to Yuru, not Dera."}],
            "evidence": [{"title": "Oath", "detail": "They swore it twice."}],
            "suspicion": [],
        },
    }
    assert topic_word(Block.DEDUCTION_BOARD, delta.payload) == "Yuru's guardians"
    assert tuple(delta.citations) == (
        RawCitation(line=4, quote="answer to Yuru"),
        RawCitation(line=14, quote="swore"),
    )
