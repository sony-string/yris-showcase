"""블록 payload 스키마 유도 — 어휘 정본이 FE 뷰 계약임을 고정한다.

대상: `pipeline.extract.block_payload`. 유도 결과의 **필드 집합을 여기 다시 적는다**(골든): 계약이
개정되면 이 표가 깨져 유도 규칙을 다시 보게 만드는 것이 목적이다. 자동 생성 값과 대조하면 계약
개정이 조용히 통과한다.

코드 소유 필드(축 스탬프·resolve 산출·링크·집계·표현 전용)가 LLM 어휘에 남으면 회차 스탬프·게이팅 축이
무너지므로
그 부재도 함께 단정한다.
"""

from __future__ import annotations

import pytest
from pipeline.extract.block_payload import (
    BLOCK_ENTITY_REFS,
    BLOCK_PAYLOAD_RULES,
    block_is_code_owned,
    inject_entity_refs,
    payload_schema,
    topic_word,
    view_contract,
)
from pipeline.extract.vocab import (
    BLOCK_ENTITY_KIND,
    RELATION_EMOTIONS,
    TOPIC_KEY_BLOCKS,
    Block,
)

# 골든 — (블록, 최상단 필드, 항목 배열 필드). 항목 필드는 그 배열의 항목 스키마 어휘다.
GOLDEN_VOCABULARY: dict[Block, tuple[tuple[str, ...], dict[str, tuple[str, ...]]]] = {
    Block.EPISODE_SUMMARY: (
        ("synopsisText", "summaryBase"),
        {"summaryBase": ("title", "description")},
    ),
    Block.CHARACTER_GRAPH: (
        ("characters",),
        {"characters": ("alias", "groupTag", "description", "subDescription", "relations")},
    ),
    Block.CLUE_BOARD: (("clue",), {"clue": ("title", "description")}),
    Block.TIMELINE: (("timeline",), {"timeline": ("title", "description")}),
    Block.MUSIC_RELEASES: (
        ("music",),
        {"music": ("title", "type", "artist")},
    ),
    Block.WORLD_MEMO: (("worldMemo",), {"worldMemo": ("title", "description")}),
    Block.BATTLE_RECORD: (
        ("note", "battle"),
        {
            "battle": (
                "title",
                "titleSub",
                "place",
                "cause",
                "sidesLabel",
                "sides",
                "result",
                "aftermath",
                "fought",
                "concluded",
            )
        },
    ),
    # 헤더 스칼라(eyebrow·title·sub)와 scopeKind는 계약에서 내려갔다 — 보드 한 장은 여러 대상의
    # 사실을 모으는 표면이라 단일 제목이 항상 어긋나고, 라벨은 FE 고정값이다. 남는 대상 축은
    # scope 하나이며 그것이 주제어(fold 키)다.
    Block.DEDUCTION_BOARD: (
        ("scope", "columns"),
        {},
    ),
    Block.ABILITY_TABLE: (("rows",), {"rows": ("user", "ability", "description")}),
}

# 코드가 채우는 자리 — LLM 어휘에 남으면 안 되는 필드명(축 스탬프·resolve 산출·링크·집계·표현 전용).
CODE_OWNED_NAMES = frozenset(
    {
        "epNum",
        "epTitle",
        "seasonId",
        "episodeId",
        "episodeAbsolute",
        "seasonNumber",
        "episodeNumber",
        "seasonNum",
        "startEpNum",
        "endEpNum",
        "startEp",
        "endEp",
        "animeTitle",
        "imageMode",
        "image",
        "youtubeLink",
        "spotifyLink",
        "meta",
        "relationType",
        "relationLine",
        "color",
        "x",
        "y",
    }
)

_BLOCK_IDS = {b: b.value for b in Block}
# 카드 전량을 코드가 만드는 블록은 추출 스키마가 없다 — 유도 규칙을 도는 표의 모수에서 뺀다.
EXTRACTED_BLOCKS = [b for b in Block if not block_is_code_owned(b)]


def _ids(blocks):
    return [_BLOCK_IDS[b] for b in blocks]


def _field_names(schema: dict) -> set[str]:
    """스키마가 선언한 전 필드명(중첩 포함) — 코드 소유 필드 부재 검사의 모수."""
    names: set[str] = set()
    if schema.get("type") == "object":
        for name, sub in (schema.get("properties") or {}).items():
            names.add(name)
            names |= _field_names(sub)
    elif schema.get("type") == "array":
        names |= _field_names(schema.get("items") or {})
    return names


def _contract_paths(schema: dict, root: dict, prefix: str = "") -> set[str]:
    """계약이 실제로 가진 점 경로 전량 — 규칙표의 코드 소유 선언과 같은 표기(배열 항목은 배열 경로에 이어).

    `$ref`는 대상 정의로 펼쳐서 센다(정의로 뺀 필드가 '계약에 없는 것'으로 보이지 않게).
    """
    if "$ref" in schema:
        name = schema["$ref"].rpartition("/")[2]
        schema = (root.get("$defs") or {}).get(name, {})
    paths: set[str] = set()
    if schema.get("type") == "object":
        for name, sub in (schema.get("properties") or {}).items():
            child = f"{prefix}.{name}" if prefix else name
            paths.add(child)
            paths |= _contract_paths(sub, root, child)
    elif schema.get("type") == "array":
        paths |= _contract_paths(schema.get("items") or {}, root, prefix)
    return paths


@pytest.mark.parametrize("block", list(Block), ids=_ids(Block))
def test_every_code_owned_declaration_still_matches_a_contract_field(block: Block) -> None:
    """코드 소유 선언은 **계약에 있는 필드를 빼는 것**이다 — 계약에 없는 경로는 아무 연산도 하지 않는다.

    계약이 개정되며 필드가 사라지면 그 선언은 조용히 죽은 채로 남고(유도 결과는 그대로), 읽는 사람은
    아직 코드가 채우는 필드가 있다고 오해한다. 프로즈 3블록의 요약 문단 선언이 실제로 그 상태였다.
    """
    contract = view_contract(block)
    dead = sorted(set(BLOCK_PAYLOAD_RULES[block].code_owned) - _contract_paths(contract, contract))
    assert dead == []


@pytest.mark.parametrize("block", EXTRACTED_BLOCKS, ids=_ids(EXTRACTED_BLOCKS))
def test_payload_schema_matches_the_golden_vocabulary(block: Block) -> None:
    top, items = GOLDEN_VOCABULARY[block]
    schema = payload_schema(block)
    assert tuple(schema["properties"]) == top
    for array_name, item_fields in items.items():
        assert tuple(schema["properties"][array_name]["items"]["properties"]) == item_fields


@pytest.mark.parametrize("block", EXTRACTED_BLOCKS, ids=_ids(EXTRACTED_BLOCKS))
def test_payload_schema_omits_code_owned_fields(block: Block) -> None:
    """축 스탬프·resolve 산출·링크·집계는 LLM이 내지 않는다(코드가 찍는다)."""
    assert _field_names(payload_schema(block)) & CODE_OWNED_NAMES == set()


@pytest.mark.parametrize("block", EXTRACTED_BLOCKS, ids=_ids(EXTRACTED_BLOCKS))
def test_payload_schema_is_closed_and_rejects_empty_payload(block: Block) -> None:
    """닫힌 어휘 + 필수 필드 — 자유 키와 공집합 산출이 provider·파서 양쪽에서 막힌다."""
    schema = payload_schema(block)
    assert schema["additionalProperties"] is False
    assert schema["required"], "필수 필드가 없으면 빈 payload가 '성공'으로 통과한다"


@pytest.mark.parametrize("block", EXTRACTED_BLOCKS, ids=_ids(EXTRACTED_BLOCKS))
def test_payload_vocabulary_comes_from_the_contract(block: Block) -> None:
    """어휘 정본 = 계약 — 유도 필드는 계약 필드이거나 **선언된 추가 필드**뿐이다(발명 0)."""
    from pipeline.extract.block_payload import BLOCK_PAYLOAD_RULES

    declared_additions = {path.rpartition(".")[2] for path in BLOCK_PAYLOAD_RULES[block].added}
    contract_names = _field_names(view_contract(block)) | _defs_names(view_contract(block))
    assert _field_names(payload_schema(block)) <= contract_names | declared_additions


def _defs_names(contract: dict) -> set[str]:
    names: set[str] = set()
    for definition in (contract.get("$defs") or {}).values():
        names |= _field_names(definition)
    return names


def _described_paths(schema: dict, path: str = "") -> set[str]:
    """`description` 키워드를 단 스키마 노드의 점 경로(배열은 경로를 늘리지 않는다)."""
    paths: set[str] = set()
    if not isinstance(schema, dict):
        return paths
    if "description" in schema:
        paths.add(path)
    for name, sub in (schema.get("properties") or {}).items():
        paths |= _described_paths(sub, f"{path}.{name}" if path else name)
    if "items" in schema:
        paths |= _described_paths(schema["items"], path)
    return paths


@pytest.mark.parametrize("block", EXTRACTED_BLOCKS, ids=_ids(EXTRACTED_BLOCKS))
def test_derived_payload_carries_no_contract_description(block: Block) -> None:
    """계약 설명문은 **FE 렌더 규칙**이다 — 정렬·항목 상한·압축 카드 대체·이미지 폴백 같은 조립 규칙이
    추출 지시로 실리면 모델이 그것을 사실인 양 따라간다(루트만 걷어내고 하위는 그대로 새어 나갔다).

    남아도 되는 설명문은 **코드가 직접 더한 추출 전용 필드**의 것뿐이다(그건 애초에 LLM에게 쓴
    지시문이다). 블록 의미 지시는 계약이 아니라 블록 의미 카탈로그가 전담한다.
    """
    described = _described_paths(payload_schema(block))
    assert described == set(BLOCK_PAYLOAD_RULES[block].added)


def test_deduction_board_payload_has_no_header_scalars_and_keys_on_the_subject() -> None:
    """보드 한 장은 여러 대상의 집계 표면이라 단일 제목·부제가 항상 어긋난다 — 헤더는 FE 고정 라벨.

    남는 대상 축은 scope 하나이고 그것이 주제어(fold 키)다: 제목과 대상이 서로 다른 것을 가리키던
    경합(실측 — 제목=그랜드라인, scope=쉘즈타운) 자체가 사라진다.
    """
    schema = payload_schema(Block.DEDUCTION_BOARD)
    assert set(schema["properties"]) == {"scope", "columns"}
    assert "scope" in schema["required"]
    assert topic_word(Block.DEDUCTION_BOARD, {"scope": "Roronoa Zoro"}) == "Roronoa Zoro"


def test_deduction_board_inference_column_is_optional() -> None:
    """추론 열은 근거가 없으면 비는 것이 정상이다 — 필수로 두면 빈 배열 강제가 곧 계약 노이즈다."""
    columns = payload_schema(Block.DEDUCTION_BOARD)["properties"]["columns"]
    assert "inference" in columns["properties"]
    assert "inference" not in columns["required"]
    assert set(columns["required"]) == {"fact", "evidence", "suspicion"}


def test_episode_summary_rule_bounds_the_call_to_one_delta() -> None:
    """콜당 delta 상한은 블록 규칙표가 정본이다(스키마·파서가 같은 값을 읽는다)."""
    from pipeline.extract.block_payload import max_deltas

    assert max_deltas(Block.EPISODE_SUMMARY) == 1
    assert max_deltas(Block.CLUE_BOARD) is None


def test_character_graph_render_fields_are_not_required_by_the_contract() -> None:
    """색·좌표·이미지·이미지 모드는 **FE 렌더 소관**이라 계약이 요구하지 않는다.

    색이 없으면 FE가 표시명에서 결정적으로 파생하고 좌표도 FE가 배치하므로, 필수로 두면 값이
    없는 것이 곧 뷰 격리가 된다. 반면 관계 유형·감정 선은 범례의 재료라 필수를 유지한다.
    """
    contract = view_contract(Block.CHARACTER_GRAPH)
    item_required = set(contract["properties"]["characters"]["items"]["required"])
    assert item_required & {"color", "x", "y", "image"} == set()
    root_required = set(contract["required"])
    assert "imageMode" not in root_required
    assert {"relationType", "relationLine"} <= root_required


def test_character_graph_payload_carries_one_character_per_delta() -> None:
    """delta 하나 = 민팅된 인물 하나 — 항목이 늘면 주체 참조가 갈라진다."""
    characters = payload_schema(Block.CHARACTER_GRAPH)["properties"]["characters"]
    assert (characters["minItems"], characters["maxItems"]) == (1, 1)


# ── 엔티티 참조 주입(raw 이름 비영속) ───────────────────────────
def test_inject_entity_refs_stamps_the_subject_and_replaces_the_relation_name() -> None:
    payload = {
        "characters": [
            {
                "alias": "장송의 프리렌",
                "groupTag": ["엘프"],
                "description": "마법사",
                "subDescription": [],
                "relations": [{"characterName": "페른", "tag": ["동료"], "description": "제자"}],
            }
        ]
    }
    out = inject_entity_refs(
        Block.CHARACTER_GRAPH,
        payload,
        subject_id="42:character:frieren",
        # 민팅 키는 이름과 무관한 슬러그다(이름을 키에 끼워 넣으면 잔존 검사가 무의미해진다).
        mint_name=lambda name: {"페른": "42:character:fern"}[name],
    )
    character = out["characters"][0]
    assert character["entityId"] == "42:character:frieren"
    assert character["relations"][0]["characterEntityId"] == "42:character:fern"
    assert "characterName" not in character["relations"][0]
    assert "페른" not in str(out), "관계 대상 raw 이름이 payload에 남았다(C-1)"


def test_inject_entity_refs_replaces_the_ability_user_name() -> None:
    payload = {"rows": [{"user": "프리렌", "ability": "조르트라크", "description": ""}]}
    out = inject_entity_refs(
        Block.ABILITY_TABLE,
        payload,
        subject_id="42:ability:zoltraak",
        mint_name=lambda name: {"프리렌": "42:character:frieren"}[name],
    )
    assert out["rows"][0]["userEntityId"] == "42:character:frieren"
    assert "user" not in out["rows"][0]
    assert "프리렌" not in str(out), "능력 사용자 raw 이름이 payload에 남았다(C-1)"


def test_inject_entity_refs_drops_items_whose_target_cannot_be_minted() -> None:
    """민팅 불가·빈 이름 항목은 버린다 — 가리킬 대상 없는 관계를 raw 이름으로 남기지 않는다."""
    payload = {
        "characters": [
            {
                "alias": "a",
                "groupTag": [],
                "description": "d",
                "subDescription": [],
                "relations": [
                    {"characterName": "  ", "tag": ["x"], "description": "y"},
                    {"characterName": "페른", "tag": ["x"], "description": "y"},
                ],
            }
        ]
    }
    out = inject_entity_refs(
        Block.CHARACTER_GRAPH,
        payload,
        subject_id="s",
        mint_name=lambda name: None if name == "페른" else f"e:{name}",
    )
    assert out["characters"][0]["relations"] == []


@pytest.mark.parametrize(
    "block",
    [b for b in Block if b not in BLOCK_ENTITY_REFS],
    ids=_ids([b for b in Block if b not in BLOCK_ENTITY_REFS]),
)
def test_inject_entity_refs_is_identity_for_blocks_without_entity_slots(block: Block) -> None:
    payload = {"note": "x"}
    assert inject_entity_refs(block, payload, subject_id="s", mint_name=lambda n: n) == payload


# ── 주제 키 규약 이행(비인물 7블록은 주제어 필드를 지정한다) ──────
@pytest.mark.parametrize(
    "block",
    sorted(TOPIC_KEY_BLOCKS.intersection(EXTRACTED_BLOCKS), key=lambda b: b.value),
    ids=lambda b: b.value,
)
def test_topic_key_blocks_designate_exactly_one_topic_source(block: Block) -> None:
    """규약이 요구하는 「주제어 필드 1개 지정」 — 필드 경로이거나 요약 계열의 고정 상수다."""
    topic = BLOCK_PAYLOAD_RULES[block].topic
    assert topic is not None, f"{block.value}에 주제어 지정이 없다(주제 키를 만들 수 없다)"
    assert bool(topic.path) != bool(topic.constant), "경로와 상수 중 정확히 하나"


@pytest.mark.parametrize(
    "block", sorted(BLOCK_ENTITY_KIND, key=lambda b: b.value), ids=lambda b: b.value
)
def test_entity_key_blocks_have_no_topic_source(block: Block) -> None:
    """인물 필수 3블록은 엔티티 참조 키다 — 두 계열 혼용 0(단일 규칙)."""
    assert BLOCK_PAYLOAD_RULES[block].topic is None


@pytest.mark.parametrize(
    "block",
    sorted((b for b in TOPIC_KEY_BLOCKS if BLOCK_PAYLOAD_RULES[b].topic.path), key=lambda b: b.value),
    ids=lambda b: b.value,
)
def test_designated_topic_field_is_required_in_the_derived_schema(block: Block) -> None:
    """주제어 필드는 계약에서 선택이어도 유도 스키마에서 필수가 된다(provider 강제 + 파서 재확인)."""
    path = BLOCK_PAYLOAD_RULES[block].topic.path
    parent, _, leaf = path.rpartition(".")
    schema = payload_schema(block)
    holder = schema["properties"][parent]["items"] if parent else schema
    assert leaf in holder.get("required", ()), f"{path}가 필수가 아니다"


@pytest.mark.parametrize(
    "block",
    sorted(TOPIC_KEY_BLOCKS.intersection(EXTRACTED_BLOCKS), key=lambda b: b.value),
    ids=lambda b: b.value,
)
def test_topic_word_is_readable_from_a_filled_payload(block: Block) -> None:
    """항목이 있는 payload에서는 주제어가 나온다 — 유도 스키마와 주제 키 규약의 정합."""
    from tests.support.extract_builders import filled_payload

    assert topic_word(block, filled_payload(block))


@pytest.mark.parametrize(
    "block",
    [Block.CLUE_BOARD, Block.TIMELINE, Block.WORLD_MEMO],
    ids=["clue-board", "timeline", "world-memo"],
)
def test_unbounded_topic_blocks_reject_empty_arrays_only_at_the_semantic_layer(block: Block) -> None:
    """이번 라운드의 하한은 music만이다 — 나머지 주제 키 블록의 빈 배열은 **스키마를
    통과**하고 주제어 부재로 의미 검증에서 걸린다(재호출 K회 → 격리).

    같은 결과(실질 공백 격리)에 도달하지만 provider 강제가 없어 재호출 1회를 더 태운다 —
    항목 하한을 나머지 블록으로 넓히는 문면은 스펙 확정 대기(보고 대상).
    """
    array_name = BLOCK_PAYLOAD_RULES[block].topic.path.partition(".")[0]
    assert "minItems" not in payload_schema(block)["properties"][array_name]
    assert topic_word(block, {array_name: []}) is None


def test_music_payload_carries_exactly_one_song_per_delta() -> None:
    """ — 빈 배열 차단(하한) + 주제어 단일성(상한). character-graph와 같은 형태."""
    music = payload_schema(Block.MUSIC_RELEASES)["properties"]["music"]
    assert (music["minItems"], music["maxItems"]) == (1, 1)


def test_episode_summary_payload_requires_at_least_one_summary_piece() -> None:
    """빈 조각 배열 차단 — provider 스키마가 먼저 막고 파서가 다시 확인한다(music 하한과 같은 축)."""
    pieces = payload_schema(Block.EPISODE_SUMMARY)["properties"]["summaryBase"]
    assert pieces["minItems"] == 1


def test_topic_word_of_summary_blocks_is_a_stable_constant() -> None:
    """요약 계열은 주제어가 고정 상수여도 된다(회차 축은 delta 체인이 이미 가진다)."""
    first = topic_word(Block.EPISODE_SUMMARY, {"synopsisText": "a", "summaryBase": []})
    second = topic_word(Block.EPISODE_SUMMARY, {"synopsisText": "b", "summaryBase": []})
    assert first == second


def test_topic_word_is_absent_when_the_item_array_is_empty() -> None:
    # 실질 공백 payload — 주제어가 없으니 키도 없다(파서가 이 None을 실패로 승격한다).
    assert topic_word(Block.MUSIC_RELEASES, {"music": []}) is None


# ── 인물 간선의 두 축(관계 종류·감정) ──────────────────────────────────
def _relation_schema() -> dict:
    graph = payload_schema(Block.CHARACTER_GRAPH)
    return graph["properties"]["characters"]["items"]["properties"]["relations"]["items"]


def test_an_edge_must_declare_both_the_relationship_kind_and_the_emotion() -> None:
    """두 축 다 필수다 — 하나라도 선택이면 모델이 그쪽을 비우고, 그 간선은 화면에 못 그린다."""
    relation = _relation_schema()
    assert {"typeTag", "lineTag"} <= set(relation["required"])


def test_the_emotion_axis_is_a_closed_four_value_enum() -> None:
    """열거로 받아야 provider가 값 자체를 강제한다 — 자유 문자열이면 임의 낱말이 들어온다."""
    line = _relation_schema()["properties"]["lineTag"]
    assert line["enum"] == list(RELATION_EMOTIONS)
    assert len(set(line["enum"])) == 4


def test_the_relationship_kind_axis_needs_at_least_one_value() -> None:
    """빈 배열이 통과하면 관계 종류 범례가 빈 채로 나가 간선 색을 정할 수 없다."""
    kinds = _relation_schema()["properties"]["typeTag"]
    assert kinds["minItems"] == 1


def test_the_composed_tag_array_is_not_part_of_the_extraction_vocabulary() -> None:
    """합성 배열을 모델이 직접 채우면 두 축 강제가 무너진다 — 코드가 만든다."""
    assert "tag" not in _relation_schema()["properties"]


def test_the_emotion_values_match_the_line_legend_the_view_renders() -> None:
    """추출 열거와 뷰 범례가 어긋나면 프로젝션이 선 모양을 못 고른다(두 표의 드리프트 차단)."""
    from pipeline.materialize.project import RELATION_LINE_LEGENDS

    assert [name for _, name in RELATION_LINE_LEGENDS["en"]] == list(RELATION_EMOTIONS)


def test_field_examples_are_never_values_the_output_language_guard_would_reject() -> None:
    """예시값을 한국어로 들면 모델이 그대로 값으로 뱉고, 출력 언어 고정 검사가 그 delta를 격리한다.

    지시를 잘 따를수록 전멸하는 자리다. 실측: 인물관계도 관계 종류 축의 예시가 한국어라 한 회차
    delta 6건이 전량 격리됐고, 그 블록 뷰가 초반 경계에서 통째로 비었다. 판정 이전 단계라 심판도
    못 잡는다. 한국어 표기는 자유 어휘 축의 뒤 번역 단계가 만든다 — 추출 예시는 원문 언어로만 든다.

    검사 술어를 격리를 집행하는 그 함수로 두는 것이 핵심이다: 가드가 바뀌면 이 표도 함께 깨진다.
    """
    from pipeline.extract.grounding import payload_language_drift

    for block, rule in BLOCK_PAYLOAD_RULES.items():
        for field_path, spec in rule.added.items():
            _, marker, tail = str(spec.get("description", "")).partition("예:")
            if not marker:
                continue
            examples = tail.split(".")[0]  # 예시 나열은 첫 마침표에서 끝난다.
            assert not payload_language_drift(examples), f"{block.value} {field_path}: {examples}"
