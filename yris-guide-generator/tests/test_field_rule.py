"""사실 필드 규칙 표 — 생성기·마이그레이션 적재문 일치·소화 검사.

대상: `pipeline.materialize.field_rule`. 생성 구간 일치는 마이그레이션 파일 텍스트로 본다(CI에 PG가 없다).
"""

from __future__ import annotations

import pathlib
import re

import pytest
from pipeline.extract.block_payload import BLOCK_PAYLOAD_RULES, block_is_code_owned
from pipeline.extract.vocab import RELATION_EMOTIONS, RELATION_TYPES, Block
from pipeline.materialize.card_target import REF_FIELDS
from pipeline.materialize.commands import FieldNotEditable
from pipeline.materialize.fact_item import PRIMARY_ITEM_ARRAYS
from pipeline.materialize.field_rule import (
    EDITABLE_KINDS,
    SEED_BEGIN,
    SEED_END,
    ValueKind,
    check_correction,
    field_rules,
    render_seed_sql,
    rule_for,
)
from pipeline.materialize.project import RELATION_TYPE_LABELS

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[1] / "migrations"


def _latest_seed_block() -> str:
    files = [p for p in sorted(_MIGRATIONS.glob("[0-9][0-9][0-9][0-9]_*.sql")) if SEED_BEGIN in p.read_text()]
    text = files[-1].read_text(encoding="utf-8")
    return text[text.index(SEED_BEGIN) : text.index(SEED_END) + len(SEED_END)]


# ── 케이스 53 — 생성 적재문 일치 ────────────────────────────────────
def test_latest_generated_seed_block_equals_the_rendered_rules() -> None:
    assert _latest_seed_block() == render_seed_sql()


def test_closed_values_equal_the_extraction_vocabulary_with_korean_labels() -> None:
    type_tag = rule_for(Block.CHARACTER_GRAPH, "characters.relations", "typeTag")
    line_tag = rule_for(Block.CHARACTER_GRAPH, "characters.relations", "lineTag")

    assert (type_tag.value_kind, type_tag.allowed_values) == (ValueKind.CLOSED_MANY, RELATION_TYPES)
    assert type_tag.allowed_labels_ko == tuple(RELATION_TYPE_LABELS["ko"][v] for v in RELATION_TYPES)
    assert type_tag.min_items == 1
    assert (line_tag.value_kind, line_tag.allowed_values) == (ValueKind.CLOSED_ONE, RELATION_EMOTIONS)
    assert line_tag.allowed_labels_ko == ("호감", "적대", "중립", "복합")
    closed = [r for r in field_rules() if r.value_kind in (ValueKind.CLOSED_ONE, ValueKind.CLOSED_MANY)]
    assert len(closed) == 2


def test_season_summary_has_no_rows_and_every_fact_block_has_some() -> None:
    blocks = {r.block for r in field_rules()}

    assert Block.SEASON_SUMMARY not in blocks
    assert blocks == {b for b in Block if not block_is_code_owned(b)}


def test_every_editable_field_has_a_korean_label() -> None:
    missing = [(r.block.value, r.item_path, r.field) for r in field_rules() if r.editable and not r.label_ko]

    assert missing == []


def test_name_slots_become_reference_rows() -> None:
    fields = {(r.block, r.item_path, r.field): r.value_kind for r in field_rules()}

    assert not [k for k in fields if k[2] in ("characterName", "user")]
    refs = {k[2] for k, kind in fields.items() if kind is ValueKind.REF}
    assert refs == {"entityId", "characterEntityId", "userEntityId"}
    assert refs <= REF_FIELDS


def test_code_owned_paths_are_never_editable() -> None:
    for rule in field_rules():
        path = f"{rule.item_path}.{rule.field}" if rule.item_path else rule.field
        if path in BLOCK_PAYLOAD_RULES[rule.block].code_owned:
            pytest.fail(f"코드 소유 경로가 규칙 행으로 섰다: {rule.block.value} {path}")
    assert rule_for(Block.MUSIC_RELEASES, "music", "lastEpisode").value_kind is ValueKind.CODE_OWNED


def test_primary_item_arrays_have_a_lower_bound_and_array_bounds_carry_over() -> None:
    for rule in field_rules():
        primary = rule.item_path == "" and rule.field in PRIMARY_ITEM_ARRAYS
        if rule.value_kind is ValueKind.ITEM_ARRAY and primary:
            assert (rule.min_items or 0) >= 1, rule
    assert (rule_for(Block.CHARACTER_GRAPH, "", "characters").min_items,
            rule_for(Block.CHARACTER_GRAPH, "", "characters").max_items) == (1, 1)
    assert rule_for(Block.CHARACTER_GRAPH, "characters", "relations").min_items is None


def test_battle_flags_and_empty_text_allowances() -> None:
    assert rule_for(Block.BATTLE_RECORD, "battle", "fought").value_kind is ValueKind.FLAG
    assert rule_for(Block.BATTLE_RECORD, "battle", "concluded").value_kind is ValueKind.FLAG
    assert rule_for(Block.MUSIC_RELEASES, "music", "artist").allow_empty is True
    assert rule_for(Block.DEDUCTION_BOARD, "columns.fact", "detail").allow_empty is True
    assert rule_for(Block.BATTLE_RECORD, "battle", "aftermath").allow_empty is True
    assert rule_for(Block.CLUE_BOARD, "clue", "description").allow_empty is False


def test_topic_fields_follow_the_topic_spec() -> None:
    topics = {(r.block, r.item_path, r.field) for r in field_rules() if r.topic}

    assert topics == {
        (Block.CLUE_BOARD, "clue", "title"),
        (Block.TIMELINE, "timeline", "title"),
        (Block.WORLD_MEMO, "worldMemo", "title"),
        (Block.MUSIC_RELEASES, "music", "title"),
        (Block.DEDUCTION_BOARD, "", "scope"),
    }


def test_ddl_checks_list_the_same_value_kinds_and_blocks() -> None:
    ddl = (_MIGRATIONS / "0201_materialize_delta_field_rule.sql").read_text(encoding="utf-8")
    kinds = re.search(r"value_kind IN \(([^)]*)\)\),", ddl).group(1)

    assert re.findall(r"'([a-z_]+)'", kinds) == [k.value for k in ValueKind]
    assert {k.value for k in EDITABLE_KINDS} == {"text", "text_list", "closed_one", "closed_many", "flag"}
    for block in Block:
        assert f"'{block.value}'" in ddl


# ── 케이스 31·32·33 — 소화 검사 ────────────────────────────────────
@pytest.mark.parametrize(
    ("fact_path", "fields"),
    [
        ("characters.0.relations.2", {"typeTag": "friend"}),
        ("characters.0.relations.2", {"typeTag": ["friend", "rival"]}),
        ("characters.0.relations.2", {"lineTag": "Love"}),
        ("characters.0.relations.2", {"characterEntityId": "1:character:x"}),
        ("characters.0", {"entityId": "1:character:x"}),
        ("music.0", {"lastEpisode": 3}),
        ("battle.0", {"fought": "yes"}),
        ("characters.0", {"groupTag": "Scouts"}),
        ("characters.0", {"description": 3}),
    ],
    ids=["typetag-string", "typetag-out-of-list", "linetag-out-of-list", "relation-ref", "subject-ref",
         "code-owned", "flag-string", "text-list-string", "text-number"],
)
def test_check_correction_rejects_refs_wrong_types_and_closed_values(fact_path, fields) -> None:
    block = Block.BATTLE_RECORD if fact_path.startswith("battle") else (
        Block.MUSIC_RELEASES if fact_path.startswith("music") else Block.CHARACTER_GRAPH
    )
    with pytest.raises(FieldNotEditable):
        check_correction(block, fact_path, fields)


@pytest.mark.parametrize(
    ("block", "fact_path", "fields"),
    [
        (Block.CHARACTER_GRAPH, "characters.0.relations.2", {"description": "now a friend"}),
        (Block.CHARACTER_GRAPH, "characters.0.relations.2", {"typeTag": ["friend", "family"]}),
        (Block.CHARACTER_GRAPH, "characters.0", {"relations": [{"description": "통째"}]}),
        (Block.EPISODE_SUMMARY, "", {"summaryBase": [{"title": "t", "description": "d"}]}),
        (Block.EPISODE_SUMMARY, "", {"synopsisText": "고친 줄거리"}),
        (Block.CHARACTER_GRAPH, "characters.0", {"notInTheTable": 1}),
        (Block.BATTLE_RECORD, "battle.0", {"concluded": False}),
    ],
    ids=["text", "closed-many", "item-array-whole", "root-item-array-whole", "root-text", "unknown-field",
         "flag"],
)
def test_check_correction_accepts_editable_values_whole_arrays_and_unknown_fields(
    block, fact_path, fields
) -> None:
    check_correction(block, fact_path, fields)


def test_check_correction_only_looks_at_the_submitted_fields() -> None:
    """목록 밖 옛 typeTag가 남은 항목의 description만 고치는 것은 막지 않는다(케이스 32)."""
    check_correction(Block.CHARACTER_GRAPH, "characters.0.relations.0", {"description": "고침"})
