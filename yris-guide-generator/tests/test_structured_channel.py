"""JSON 소비처 전수의 LLM 채널 계약 — structured output(responseSchema) 강제.

대상: `pipeline.subtitle.derive`·`score`·`enrich` · `harness.scoring` · `pipeline.extract.call` ·
`pipeline.materialize.semantic` · `pipeline.process.llm_bindings`(용어 번역·압축 카드) ·
`llm.prompts_*` 스키마 + **산문 위생 채널 전수**(`pipeline.materialize.localize` · 요약 본문 3종 ·
음차 · 곡 해설 번역 — `llm.prose_channel`).

두 부류가 한 스위트에 있는 이유는 어긋남의 모양이 같아서다. 앞쪽은 파서가 JSON을 기대하는데 산문이
오는 것이고, 뒤쪽은 게시 본문 자리에 모델의 말이 함께 오는 것이다 — 둘 다 「형식을 프롬프트 문면에만
맡긴 채널」에서 나온다.

이 스위트가 지키는 사고는 하나다: **파서는 JSON을 기대하는데 호출은 산문 채널로 나가는 어긋남**.
프롬프트 원문 정본이 ai/ 레포라 이 레포는 "JSON으로 답하라"는 문면을 보장할 수 없고, 산문 채널로
두면 실 모델이 한국어 산문을 돌려줘 각 소비처의 K회 재호출 예산이 전량 파싱 실패로 소진된다
(score 격리율 1.00 → 러너 차단 전환. 실 스모크 정지 원인). 결정적 스위트는 픽스처가 산문 채널로
JSON을 돌려주는 한 이 어긋남을 못 본다 — 그래서 픽스처를 structured 전용으로 두고, 여기서 채널·
스키마·프로바이더 방언 통과를 못박는다.
"""

from __future__ import annotations

import pytest
from harness.vocab import Layer, judge_criteria_for
from llm.gemini import _to_response_schema
from llm.prompts_harness import HarnessPromptStore, judge_response_schema
from llm.prompts_semantic import SEMANTIC_SCHEMA
from llm.prompts_subtitle import (
    DERIVE_SCHEMA,
    ENRICH_SCHEMA,
    SCORE_SCHEMA,
    SubtitlePromptStore,
)
from llm.prose_channel import PROSE_TEXT_SCHEMA
from orchestration.job import EpisodeRange
from pipeline.extract.block_payload import block_is_code_owned
from pipeline.extract.call import ExtractionInput, call_and_parse
from pipeline.extract.errors import LlmCallError
from pipeline.extract.schema import delta_output_schema
from pipeline.extract.vocab import Block
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import BLOCK_CLUE_BOARD, ViewKey
from pipeline.materialize.semantic import SemanticCandidate, run_semantic
from pipeline.materialize.signals import RiskSignals
from pipeline.process.glossary import TermContext
from pipeline.process.llm_bindings import (
    TERM_TRANSLATION_SCHEMA,
    PromptedGlossaryLlm,
    PromptedSummaryLlm,
    compact_cards_schema,
)
from pipeline.subtitle.derive import derive_once
from pipeline.subtitle.enrich import EnrichNode, candidate_id_for
from pipeline.subtitle.enums import SubtitleFactType
from pipeline.subtitle.records import ReliabilityScore
from pipeline.subtitle.score import ScoreNode
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.builders import config_snapshot, make_spec
from tests.support.extract_builders import (
    FakeStructuredClient,
    cite,
    extraction_json,
    filled_payload,
    raw_delta,
)
from tests.support.harness_builders import batch, card, judge_json, make_scorer
from tests.support.materialize import FixtureSemanticLlm
from tests.support.subtitle_support import (
    FakeDeltaPort,
    FakeEpisodeAxis,
    FakeLlm,
    FakeRegistry,
    FixedDeltaScorer,
    delta_ref,
    derive_response,
    enrich_response,
    run_node_units,
    score_response,
    seed_subtitle_fact,
    subtitle_config,
    subtitle_doc,
)

_PROMPTS = SubtitlePromptStore()
_LINE = "교장이 회의를 소집했다"


class _ProseOnlyLlm:
    """산문 채널만 가진 클라이언트 — structured 소비처가 붙잡으면 AttributeError.

    실 클라이언트(`llm.gemini.GeminiClient`)는 두 메서드를 다 갖고 있어 타입으로는 회귀가 안 잡힌다.
    이 fake가 결정적 스위트에서 그 자리를 대신한다.
    """

    def complete(self, *, model: str, system: str, user: str) -> str:  # pragma: no cover - 미도달 기대
        msg = "산문 채널 호출 — structured 소비처의 회귀"
        raise AssertionError(msg)


class _RecordingStructured:
    """고정 응답 structured fake — 실린 스키마를 기록한다(강제가 실제로 걸렸는지의 축)."""

    def __init__(self, reply: str) -> None:
        self.reply = reply
        self.schemas: list[object] = []

    def complete_structured(self, *, model: str, system: str, user: str, schema, purpose="") -> str:
        self.schemas.append(schema)
        return self.reply


def _glossary_binding(structured) -> PromptedGlossaryLlm:
    return PromptedGlossaryLlm(
        generation_model="fake-gen", scoring_model="fake-score", extraction=structured
    )


def _summary_binding(structured) -> PromptedSummaryLlm:
    return PromptedSummaryLlm(
        model="fake-gen", season_max_sentences=3, season_max_chars=600, extraction=structured
    )


# ── 소비처별 채널·스키마 대응 ─────────────────────────────────────────
def test_derive_once_forces_the_derive_schema_on_the_structured_channel() -> None:
    llm = FakeLlm([derive_response([("event", "회의 소집", [(1, "회의")])])])

    out = derive_once(
        doc=subtitle_doc([_LINE]), model="fake-derive", llm=llm, prompts=_PROMPTS
    )

    assert out.parse_ok is True
    assert llm.schemas == [DERIVE_SCHEMA]  # 산문 채널이면 여기 닿기 전에 AttributeError


def test_derive_once_on_a_prose_only_client_fails_loudly() -> None:
    with pytest.raises(AttributeError):
        derive_once(
            doc=subtitle_doc([_LINE]),
            model="fake-derive",
            llm=_ProseOnlyLlm(),
            prompts=_PROMPTS,
        )


def test_score_node_forces_the_score_schema_on_every_retry() -> None:
    # 재호출도 같은 강제를 타야 한다 — 형식이 프롬프트 운에 좌우되면 K회가 같은 산문을 K번 받는다.
    store = InMemorySubtitleStore()
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="delta")])
    node = ScoreNode(
        store=store,
        delta_port=delta_port,
        axis=FakeEpisodeAxis(aired=[5]),
        llm=(llm := FakeLlm(["이건 JSON이 아니라 한국어 산문 판정입니다."])),
        prompts=_PROMPTS,
        subtitle_config=subtitle_config(derive_retry_k=2, buffer_k=0),
    )

    run_node_units(node, make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    assert llm.schemas == [SCORE_SCHEMA, SCORE_SCHEMA, SCORE_SCHEMA]  # 1 초기 + K 재호출
    assert store.reliability_score(42, "d1").scoring_incomplete_isolated is True


def test_enrich_forces_enrich_and_score_schemas_on_their_own_calls() -> None:
    store = InMemorySubtitleStore()
    store.put_reliability_score(
        ReliabilityScore(
            anime_id=42, delta_id="d1", target_kind="delta",
            confidence_score=0.5, coverage_gap=True,
        )
    )
    seed_subtitle_fact(store, 42, 5, _LINE, line_anchors=(1,))
    llm = FakeLlm(
        [
            enrich_response(
                block_type="episode-summary", content="Supplement",
                refs=[(1, "회의를 소집")], entity_refs=["42:character:e1"],
            ),
            score_response(confidence=0.9, forward_bleed=False),
        ]
    )
    node = EnrichNode(
        store=store,
        delta_port=FakeDeltaPort([delta_ref("d1", 42, 5, content="gap 원인 delta")]),
        axis=FakeEpisodeAxis(aired=[5]),
        registry=FakeRegistry(known=["42:character:e1"]),
        scorer=FixedDeltaScorer(),
        llm=llm,
        prompts=_PROMPTS,
        subtitle_config=subtitle_config(enrich_repair_k=2),
    )

    run_node_units(node, make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    # 구조화 호출은 ENRICH_SCHEMA, 후보 채점 호출은 SCORE_SCHEMA(같은 클라이언트·다른 강제).
    assert llm.schemas == [ENRICH_SCHEMA, SCORE_SCHEMA]
    assert store.get_candidate(candidate_id_for(42, "d1")).state == "auto_promoted"


def test_harness_judge_forces_the_layer_scoped_schema() -> None:
    scorer = make_scorer([judge_json(confidence=0.9)])

    verdict = scorer.score(
        layer="delta", mode="per_card", target=batch(card("k", "내용")), context={}
    )

    assert verdict.parse_failed is False
    assert scorer._llm.calls[0]["schema"] == judge_response_schema(Layer.DELTA)


def test_extract_call_forces_the_block_scoped_delta_schema() -> None:
    """추출은 (회차×블록) 콜마다 **그 블록의** 스키마를 싣는다 — 종류·payload가 블록별로 닫힌다."""
    client = FakeStructuredClient(
        responses=[
            extraction_json(
                deltas=[
                    raw_delta(
                        entity_kind="battle",
                        name="Marineford",
                        payload=filled_payload(Block.BATTLE_RECORD),
                        citations=[cite(1, _LINE)],
                        block=Block.BATTLE_RECORD,
                    )
                ]
            )
        ]
    )

    call_and_parse(
        client,
        model="fake-extract",
        inp=ExtractionInput(block=Block.BATTLE_RECORD, lines=[_LINE]),
    )

    assert client.calls[0]["schema"] == delta_output_schema(Block.BATTLE_RECORD)


def test_extract_call_on_a_prose_only_client_fails_loudly() -> None:
    with pytest.raises(LlmCallError):
        call_and_parse(
            _ProseOnlyLlm(),
            model="fake-extract",
            inp=ExtractionInput(block=Block.BATTLE_RECORD, lines=[_LINE]),
        )


def test_semantic_review_forces_the_semantic_schema() -> None:
    """자문 판정도 파싱해 쓰는 산출이다 — 산문 채널이면 실 모델이 보고서를 돌려준다(실측)."""
    llm = FixtureSemanticLlm(leak=False, severity="none")

    reviews = run_semantic(
        [SemanticCandidate(key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD), signals=RiskSignals())],
        {(42, 5, "ko", BLOCK_CLUE_BOARD): "본문"},
        llm=llm,
        model="fake-semantic",
    )

    assert reviews[0].failed is False
    assert llm.schemas == [SEMANTIC_SCHEMA]


def test_glossary_term_translation_forces_the_term_schema() -> None:
    """(표기, 의미역 여부) 2필드 — 자유 서식 파싱이 곧 오분류다(역로마자화 적용 여부가 갈린다)."""
    structured = _RecordingStructured(
        '{"reasoning": "의미역", "display_ko": "영역전개", "is_semantic": true}'
    )

    result = _glossary_binding(structured).translate_term("Domain Expansion", TermContext())

    assert result.is_semantic is True
    assert structured.schemas == [TERM_TRANSLATION_SCHEMA]


def test_compact_cards_force_the_card_schema() -> None:
    """카드 수·그룹 귀속이 회차 좌표 스탬프의 전제라 형식이 프롬프트 운에 좌우되면 안 된다 — 그룹마다 필수
    칸 하나(`group_k`)의 스키마를 콜마다 짓고, 칸을 그룹 순서의 카드로 되돌린다."""
    structured = _RecordingStructured(
        '{"reasoning": "r", "cards": {"group_2": {"title": "B", "description": "b"},'
        ' "group_1": {"title": "A", "description": "a"}}}'
    )

    cards = _summary_binding(structured).compact_cards([["a1"], ["b1"]])

    assert cards == [
        {"group": 1, "title": "A", "description": "a"},
        {"group": 2, "title": "B", "description": "b"},
    ]
    assert structured.schemas == [compact_cards_schema(2)]


def test_compact_cards_schema_has_exactly_one_required_slot_per_group() -> None:
    cards = compact_cards_schema(3)["properties"]["cards"]
    slots = ["group_1", "group_2", "group_3"]
    assert cards["type"] == "object" and cards["additionalProperties"] is False
    assert list(cards["properties"]) == slots
    assert cards["required"] == slots and cards["propertyOrdering"] == slots
    for slot in slots:
        card = cards["properties"][slot]
        assert card["required"] == ["title", "description"]
        assert card["additionalProperties"] is False
    assert compact_cards_schema(3)["propertyOrdering"] == ["reasoning", "cards"]


def test_a_missing_card_slot_shortens_the_cards_instead_of_being_filled() -> None:
    """빠진 칸은 메우지 않는다 — 개수가 어긋나 호출측 형태 검증이 잡는다."""
    structured = _RecordingStructured(
        '{"reasoning": "r", "cards": {"group_1": {"title": "A", "description": "a"}}}'
    )

    assert _summary_binding(structured).compact_cards([["a1"], ["b1"]]) == [
        {"group": 1, "title": "A", "description": "a"}
    ]


# ── 산문 위생 채널 전수(게시 문자열을 내는 콜) ─────────────────────────
_PROSE_REPLY = '{"reasoning": "후보를 나열하고 택1을 선언한 숙고", "text": "게시 본문"}'


def test_every_prose_channel_forces_the_prose_text_schema() -> None:
    """게시되는 문자열을 내는 콜 전수 — 하나라도 산문 채널로 남으면 그 콜이 유출 통로다.

    실검수 2건(시즌 요약 선두의 편집 라벨 · 회차 요약에 실린 제목 번역 숙고)이 그 통로에서 나왔다.
    소비자가 돌려받는 것이 `text`뿐이라는 것도 같이 못박는다 — 스키마만 실어 보내고 응답 전문을
    쓰면 강제가 장식이다.
    """
    transliterate = _RecordingStructured(_PROSE_REPLY)
    summary = _RecordingStructured(_PROSE_REPLY)
    localize = _RecordingStructured(_PROSE_REPLY)
    assert _glossary_binding(transliterate).transliterate("Eren") == "게시 본문"
    assert _summary_binding(summary).roll("이전", "이번 회차") == "게시 본문"
    localized = Localizer(localize, model="fake-gen").localize_payload(
        {"text": "He sails."}, block=BLOCK_CLUE_BOARD
    )
    assert localized.payload["text"] == "게시 본문"

    for recorder in (transliterate, summary, localize):
        assert recorder.schemas == [PROSE_TEXT_SCHEMA]


def test_harness_prompt_render_carries_the_layer_schema() -> None:
    # 순환 import(`harness` ↔ `llm.prompts_harness`) 때문에 채점기는 스키마를 렌더 산출로 받는다 —
    # 그 배달 경로가 끊기면 심판이 스키마 없이 호출된다.
    rendered = HarnessPromptStore().render(
        Layer.VIEW, "whole_view", rendered_input="입력", context={}
    )

    assert rendered.schema == judge_response_schema(Layer.VIEW)


# ── 스키마 ↔ 파서 1:1(파서가 정본) ────────────────────────────────────
def test_derive_schema_fact_types_match_the_closed_parser_vocabulary() -> None:
    fact_type = DERIVE_SCHEMA["properties"]["facts"]["items"]["properties"]["fact_type"]
    assert set(fact_type["enum"]) == {member.value for member in SubtitleFactType}


@pytest.mark.parametrize(
    ("schema", "expected"),
    [
        (SCORE_SCHEMA, {"confidence_score", "forward_bleed", "hallucination", "coverage_gap"}),
        (ENRICH_SCHEMA, {"block_type", "content", "fact_refs", "entity_refs"}),
        (DERIVE_SCHEMA, {"facts"}),
    ],
    ids=["score", "enrich", "derive"],
)
def test_subtitle_schemas_require_every_field_the_parser_reads(schema, expected) -> None:
    assert expected <= set(schema["required"])


@pytest.mark.parametrize("layer", [Layer.DELTA, Layer.VIEW], ids=["delta", "view"])
def test_judge_schema_closes_criterion_over_the_layer_whitelist(layer) -> None:
    schema = judge_response_schema(layer)
    criterion = schema["properties"]["findings"]["items"]["properties"]["criterion"]
    assert set(criterion["enum"]) == set(judge_criteria_for(layer))
    assert set(schema["required"]) == {"confidence", "findings"}


def test_a_schema_that_opens_sections_makes_the_judge_choose_one() -> None:
    """자리를 선택으로 두면 빈 값이 오고, 그때 수리는 대상 문자열을 섹션 키로 조회한다.

    대상은 심판이 채점한 산출의 말이라 원문 구조의 키와 맞을 리가 없어 번역 축이든 결정적
    도구든 전부 헛돈다. 정체 비교 키도 같은 값으로 떨어지는데 그 문자열은 라운드마다 바뀌어
    정체가 영영 안 잡힌다.
    """
    opened = judge_response_schema(Layer.VIEW, ("clue", "summaryText"))
    item = opened["properties"]["findings"]["items"]

    assert set(item["required"]) == {"criterion", "section"}
    assert set(item["properties"]["section"]["enum"]) == {"clue", "summaryText"}


def test_a_schema_without_a_section_vocabulary_does_not_demand_one() -> None:
    """어휘를 안 연 층(delta)에는 고를 목록이 없다 — 없는 값을 요구하면 그 콜이 통째로 거부된다."""
    item = judge_response_schema(Layer.DELTA)["properties"]["findings"]["items"]

    assert set(item["required"]) == {"criterion"}
    assert "section" not in item["properties"]


# ── 프로바이더 방언 통과(실측 400 2종 재발 방지) ───────────────────────
_ALL_SCHEMAS = [
    ("derive", DERIVE_SCHEMA),
    ("score", SCORE_SCHEMA),
    ("enrich", ENRICH_SCHEMA),
    ("judge_delta", judge_response_schema(Layer.DELTA)),
    ("judge_view", judge_response_schema(Layer.VIEW)),
    ("semantic", SEMANTIC_SCHEMA),
    ("term_translation", TERM_TRANSLATION_SCHEMA),
    ("compact_cards", compact_cards_schema(3)),
    ("prose_text", PROSE_TEXT_SCHEMA),
    # 카드 전량을 코드가 만드는 블록은 추출 스키마가 없다 — 부를 자리가 아니라 도는 대상도 아니다.
    *[(f"delta_{b.value}", delta_output_schema(b)) for b in Block if not block_is_code_owned(b)],
]


@pytest.mark.parametrize(
    ("name", "schema"),
    [
        ("derive", DERIVE_SCHEMA),
        ("enrich", ENRICH_SCHEMA),
        ("delta_battle", delta_output_schema(Block.BATTLE_RECORD)),
        # 산문 위생 채널도 순서 강제가 본질이다 — 본문을 먼저 쓰게 하면 숙고가 본문 뒤에 붙고,
        # 그 순간 게시 필드 안에서 본문과 숙고가 다시 섞인다.
        ("prose_text", PROSE_TEXT_SCHEMA),
        ("term_translation", TERM_TRANSLATION_SCHEMA),
        ("compact_cards", compact_cards_schema(3)),
    ],
    ids=["derive", "enrich", "delta_battle", "prose_text", "term_translation", "compact_cards"],
)
def test_property_ordering_survives_the_gemini_dialect_narrowing(name, schema) -> None:
    """순서 강제는 provider 키워드로 나간다 — 좁히기가 그것을 걷어내면 강제가 조용히 사라진다.

    추론-후-답변은 파서가 거부 사유로 삼는 계약이라(추출), 강제가 빠지면 형식 하나로 콜이
    재호출·격리를 탄다.
    """
    assert _to_response_schema(schema)["propertyOrdering"] == schema["propertyOrdering"]


def test_derive_fact_citations_precede_the_fact_conclusion() -> None:
    """사실 단위에서도 근거 선행이다 — 인용을 먼저 쓰게 해야 content가 인용의 증류가 된다.

    순서가 뒤집히면(결론 먼저) 인용이 사후 정당화로 채워져 그라운딩 대조가 잡을 표면이 흐려진다.
    중첩 propertyOrdering도 방언 좁히기를 그대로 살아 나가야 provider 강제가 성립한다.
    """
    items = DERIVE_SCHEMA["properties"]["facts"]["items"]
    assert items["propertyOrdering"][0] == "citations"
    assert set(items["propertyOrdering"]) == set(items["properties"])

    narrowed = _to_response_schema(DERIVE_SCHEMA)
    assert (
        narrowed["properties"]["facts"]["items"]["propertyOrdering"] == items["propertyOrdering"]
    )


def test_derive_citation_requires_a_verbatim_quote_and_drops_the_old_claim_slot() -> None:
    """인용은 줄 번호와 원문 그대로 옮긴 quote가 둘 다 필수다 — 원문 대조가 이 값 하나로 성립한다.

    옛 자리(claim)는 무엇을 쓰라는 지시가 없어 모델이 한국어 번역을 냈고, 일본어 줄과 대조가 성립하지
    않아 사실이 전량 탈락했다. 두 자리를 같이 두면 모델이 어느 쪽에 무엇을 쓸지 다시 흔들린다.
    """
    from llm.openai_schema import to_strict_schema

    citation = DERIVE_SCHEMA["properties"]["facts"]["items"]["properties"]["citations"]["items"]
    assert citation["required"] == ["line", "quote"]
    assert set(citation["properties"]) == {"line", "quote"}
    assert citation["properties"]["quote"]["minLength"] == 1
    # 엄격 방언에서도 필수 그대로 — 강요된 nullable이 붙으면 「원문 없음」이 합법 응답이 된다.
    strict = to_strict_schema(DERIVE_SCHEMA)
    strict_quote = strict["properties"]["facts"]["items"]["properties"]["citations"]["items"]["properties"][
        "quote"
    ]
    assert strict_quote["type"] == "string"


@pytest.mark.parametrize(("name", "schema"), _ALL_SCHEMAS, ids=[n for n, _ in _ALL_SCHEMAS])
def test_every_structured_schema_survives_the_gemini_dialect_narrowing(name, schema) -> None:
    """좁히기 후 ①미지 키워드 0 ②모든 노드 type 보유 ③properties 없는 object 0.

    셋 다 실측 400의 원인이다(2026-07-29 프로브). 스키마를 늘릴 때 이 계약을 깨면 첫 실 호출에서야
    드러나는데, 그 시점의 비용은 런 하나가 통째로 정지하는 것이다.
    """
    narrowed = _to_response_schema(schema)
    assert narrowed  # 최상단이 통째로 비면 강제가 사라진다

    unsupported = {"$schema", "$id", "$defs", "definitions", "additionalProperties", "examples"}

    def _walk(node: dict, path: str) -> None:
        assert not (set(node) & unsupported), f"{path}: 미지 키워드 잔존"
        if node:
            assert "type" in node, f"{path}: type 결손(enum-only 노드 포함)"
        if node.get("type") == "object":
            assert node.get("properties"), f"{path}: properties 없는 object"
            for key, sub in node["properties"].items():
                _walk(sub, f"{path}.{key}")
        if node.get("type") == "array":
            _walk(node["items"], f"{path}[]")

    _walk(narrowed, name)


def test_the_per_call_card_schema_survives_every_provider_dialect() -> None:
    """그룹 칸 객체(필수 칸·추가 칸 금지)가 세 방언을 지나도 그대로여야 개수·귀속이 구조로 보장된다."""
    from llm.anthropic_schema import to_anthropic_schema
    from llm.openai_schema import to_strict_schema

    slots = ["group_1", "group_2", "group_3"]
    schema = compact_cards_schema(3)
    for narrowed in (to_anthropic_schema(schema), to_strict_schema(schema), _to_response_schema(schema)):
        cards = narrowed["properties"]["cards"]
        assert sorted(cards["properties"]) == slots
        assert sorted(cards["required"]) == slots
        for slot in slots:
            assert sorted(cards["properties"][slot]["required"]) == ["description", "title"]
    for narrowed in (to_anthropic_schema(schema), to_strict_schema(schema)):
        assert narrowed["properties"]["cards"]["additionalProperties"] is False
