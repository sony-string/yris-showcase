"""사실 필드 규칙 표 — 블록 × 항목 경로 × 필드의 값 종류·허용 값·한국어 이름표(순수 계층).

어드민 사실 목록은 고치기 폼을 이 표로 그리고, 파이프라인은 원천 사실 고치기를 소화할 때 같은 표로 거른다.
정본은 추출 어휘(`payload_schema`)다 — 표는 그것을 걸어 만든 생성물이고, 마이그레이션의 생성 구간에 적재문으로
실린다(`render_seed_sql`). 코드와 적재문이 어긋나면 정적 테스트가 실패한다.

저장된 사실의 어휘 기준이다: 추출이 이름으로 받는 칸(`characterName`·`user`)은 저장 때 참조 id로 바뀌므로
표에는 참조 칸(`characterEntityId`·`userEntityId`)으로 선다. 카드 전량을 코드가 만드는 블록(시즌 요약)은
사실이 없어 행이 없다.
"""

from __future__ import annotations

from collections.abc import Mapping  # 런타임 형태 검사에 쓴다.
from dataclasses import dataclass, replace
from enum import Enum
from functools import cache
from typing import Any

from pipeline.extract.block_payload import (
    BLOCK_ENTITY_REFS,
    BLOCK_PAYLOAD_RULES,
    block_is_code_owned,
    payload_schema,
)
from pipeline.extract.vocab import Block
from pipeline.materialize.fact_item import PRIMARY_ITEM_ARRAYS, schema_path
from pipeline.materialize.project import RELATION_LINE_LEGENDS, RELATION_TYPE_LABELS


class ValueKind(str, Enum):
    TEXT = "text"
    TEXT_LIST = "text_list"
    CLOSED_ONE = "closed_one"
    CLOSED_MANY = "closed_many"
    FLAG = "flag"
    REF = "ref"
    ITEM_ARRAY = "item_array"
    CODE_OWNED = "code_owned"


# 값으로 고칠 수 있는 종류. 참조는 고치지 않고(틀리면 항목을 지운다), 항목 배열은 항목 단위로 고친다.
EDITABLE_KINDS: frozenset[ValueKind] = frozenset(
    {ValueKind.TEXT, ValueKind.TEXT_LIST, ValueKind.CLOSED_ONE, ValueKind.CLOSED_MANY, ValueKind.FLAG}
)


@dataclass(frozen=True)
class FieldRule:
    block: Block
    item_path: str  # 숫자 마디 없는 항목 경로 — ''는 payload 루트
    field: str
    value_kind: ValueKind
    allowed_values: tuple[str, ...] = ()
    allowed_labels_ko: tuple[str, ...] = ()
    allow_empty: bool = False
    min_items: int | None = None
    max_items: int | None = None
    topic: bool = False
    label_ko: str | None = None
    sort_order: int = 0

    @property
    def editable(self) -> bool:
        return self.value_kind in EDITABLE_KINDS


# 한국어 필드 이름표 — (블록, 항목 경로, 필드).
FIELD_LABELS_KO: dict[tuple[Block, str, str], str] = {
    (Block.EPISODE_SUMMARY, "", "synopsisText"): "줄거리",
    (Block.EPISODE_SUMMARY, "", "summaryBase"): "요약 카드",
    (Block.EPISODE_SUMMARY, "summaryBase", "title"): "제목",
    (Block.EPISODE_SUMMARY, "summaryBase", "description"): "설명",
    (Block.CHARACTER_GRAPH, "", "characters"): "인물",
    (Block.CHARACTER_GRAPH, "characters", "alias"): "별칭",
    (Block.CHARACTER_GRAPH, "characters", "groupTag"): "소속",
    (Block.CHARACTER_GRAPH, "characters", "description"): "설명",
    (Block.CHARACTER_GRAPH, "characters", "subDescription"): "세부 항목",
    (Block.CHARACTER_GRAPH, "characters.subDescription", "title"): "제목",
    (Block.CHARACTER_GRAPH, "characters.subDescription", "content"): "내용",
    (Block.CHARACTER_GRAPH, "characters", "relations"): "관계",
    (Block.CHARACTER_GRAPH, "characters.relations", "characterEntityId"): "상대 인물",
    (Block.CHARACTER_GRAPH, "characters.relations", "description"): "관계 설명",
    (Block.CHARACTER_GRAPH, "characters.relations", "typeTag"): "관계 종류",
    (Block.CHARACTER_GRAPH, "characters.relations", "lineTag"): "감정",
    (Block.CLUE_BOARD, "", "clue"): "단서",
    (Block.CLUE_BOARD, "clue", "title"): "제목",
    (Block.CLUE_BOARD, "clue", "description"): "설명",
    (Block.TIMELINE, "", "timeline"): "사건",
    (Block.TIMELINE, "timeline", "title"): "제목",
    (Block.TIMELINE, "timeline", "description"): "설명",
    (Block.WORLD_MEMO, "", "worldMemo"): "설정",
    (Block.WORLD_MEMO, "worldMemo", "title"): "제목",
    (Block.WORLD_MEMO, "worldMemo", "description"): "설명",
    (Block.MUSIC_RELEASES, "", "music"): "곡",
    (Block.MUSIC_RELEASES, "music", "title"): "곡명",
    (Block.MUSIC_RELEASES, "music", "artist"): "가수",
    (Block.MUSIC_RELEASES, "music", "type"): "종류",
    (Block.BATTLE_RECORD, "", "note"): "비고",
    (Block.BATTLE_RECORD, "", "battle"): "전투",
    (Block.BATTLE_RECORD, "battle", "title"): "이름",
    (Block.BATTLE_RECORD, "battle", "titleSub"): "부제",
    (Block.BATTLE_RECORD, "battle", "place"): "장소",
    (Block.BATTLE_RECORD, "battle", "cause"): "원인",
    (Block.BATTLE_RECORD, "battle", "sidesLabel"): "진영 표기",
    (Block.BATTLE_RECORD, "battle", "result"): "결과",
    (Block.BATTLE_RECORD, "battle", "aftermath"): "여파",
    (Block.BATTLE_RECORD, "battle", "fought"): "교전 있음",
    (Block.BATTLE_RECORD, "battle", "concluded"): "이 회차에 끝남",
    (Block.BATTLE_RECORD, "battle", "sides"): "진영",
    (Block.BATTLE_RECORD, "battle.sides", "name"): "진영 이름",
    (Block.BATTLE_RECORD, "battle.sides", "forces"): "병력",
    (Block.BATTLE_RECORD, "battle.sides.forces", "role"): "역할",
    (Block.BATTLE_RECORD, "battle.sides.forces", "members"): "구성원",
    (Block.DEDUCTION_BOARD, "", "scope"): "대상",
    (Block.DEDUCTION_BOARD, "columns", "fact"): "사실",
    (Block.DEDUCTION_BOARD, "columns", "evidence"): "근거",
    (Block.DEDUCTION_BOARD, "columns", "inference"): "추론",
    (Block.DEDUCTION_BOARD, "columns", "suspicion"): "의심",
    **{
        (Block.DEDUCTION_BOARD, f"columns.{column}", name): label
        for column in ("fact", "evidence", "inference", "suspicion")
        for name, label in (("title", "제목"), ("detail", "세부"))
    },
    (Block.ABILITY_TABLE, "", "rows"): "능력 행",
    (Block.ABILITY_TABLE, "rows", "userEntityId"): "사용자",
    (Block.ABILITY_TABLE, "rows", "ability"): "능력",
    (Block.ABILITY_TABLE, "rows", "description"): "설명",
}

# 빈 글을 받는 글 칸 — 그 밖 글 칸은 빈 값을 받지 않는다(글 목록은 전부 빈 목록을 받는다).
_EMPTY_TEXT_OK: frozenset[tuple[Block, str, str]] = frozenset(
    {
        (Block.MUSIC_RELEASES, "music", "artist"),
        *(
            (Block.DEDUCTION_BOARD, f"columns.{column}", "detail")
            for column in ("fact", "evidence", "inference", "suspicion")
        ),
    }
)

# 추출 어휘에 없지만 저장 사실에 실리는 코드 소유 칸 — 수집 곡 사실의 곡 범위 끝(뷰가 그 회차 곡을 고르는 축).
_FACT_CODE_FIELDS: dict[Block, tuple[tuple[str, str], ...]] = {
    Block.MUSIC_RELEASES: (("music", "lastEpisode"),),
}


def _value_labels_ko(field: str, values: tuple[str, ...]) -> tuple[str, ...]:
    if field == "typeTag":
        return tuple(RELATION_TYPE_LABELS["ko"][v] for v in values)
    if field == "lineTag":
        style_of = {name: style for style, name in RELATION_LINE_LEGENDS["en"]}
        ko_by_style = dict(RELATION_LINE_LEGENDS["ko"])
        return tuple(ko_by_style[style_of[v]] for v in values)
    msg = f"닫힌 값의 한국어 이름표 원천이 없다: {field}"
    raise KeyError(msg)


@cache
def field_rules() -> tuple[FieldRule, ...]:
    """블록 순서 × 스키마 속성 순서로 규칙 행을 만든다(결정적)."""
    out: list[FieldRule] = []
    for block in Block:
        if block_is_code_owned(block):
            continue
        rows: list[FieldRule] = []
        _walk_object(block, payload_schema(block), "", rows)
        for item_path, field in _FACT_CODE_FIELDS.get(block, ()):
            rows.append(FieldRule(block, item_path, field, ValueKind.CODE_OWNED))
        out.extend(
            replace(r, label_ko=FIELD_LABELS_KO.get((block, r.item_path, r.field)), sort_order=i)
            for i, r in enumerate(rows, start=1)
        )
    return tuple(out)


def _walk_object(block: Block, node: Mapping[str, Any], path: str, out: list[FieldRule]) -> None:
    refs = BLOCK_ENTITY_REFS.get(block)
    if refs is not None and refs.subject is not None and refs.subject.path == path:
        out.append(FieldRule(block, path, refs.subject.ref_field, ValueKind.REF))
    renamed = {n.name_field: n.ref_field for n in (refs.names if refs else ()) if n.path == path}
    for name, child in (node.get("properties") or {}).items():
        if name in renamed:
            out.append(FieldRule(block, path, renamed[name], ValueKind.REF))
            continue
        _field(block, path, name, child, out)


def _field(block: Block, path: str, name: str, node: Mapping[str, Any], out: list[FieldRule]) -> None:
    kind = node.get("type")
    child_path = f"{path}.{name}" if path else name
    if kind == "object":
        # 객체 칸(추론 보드 `columns`)은 값이 아니라 그릇이다 — 행 없이 안으로 들어간다.
        _walk_object(block, node, child_path, out)
        return
    if kind == "array":
        items = node.get("items") or {}
        if items.get("type") == "object":
            low, high = _item_bounds(block, child_path)
            out.append(FieldRule(block, path, name, ValueKind.ITEM_ARRAY, min_items=low, max_items=high))
            _walk_object(block, items, child_path, out)
            return
        values = tuple(items.get("enum") or ())
        out.append(
            FieldRule(
                block,
                path,
                name,
                ValueKind.CLOSED_MANY if values else ValueKind.TEXT_LIST,
                allowed_values=values,
                allowed_labels_ko=_value_labels_ko(name, values) if values else (),
                allow_empty=not values,
                min_items=node.get("minItems"),
                max_items=node.get("maxItems"),
            )
        )
        return
    if kind == "boolean":
        out.append(FieldRule(block, path, name, ValueKind.FLAG))
        return
    values = tuple(node.get("enum") or ())
    rule = BLOCK_PAYLOAD_RULES[block]
    out.append(
        FieldRule(
            block,
            path,
            name,
            ValueKind.CLOSED_ONE if values else ValueKind.TEXT,
            allowed_values=values,
            allowed_labels_ko=_value_labels_ko(name, values) if values else (),
            allow_empty=(block, path, name) in _EMPTY_TEXT_OK,
            topic=rule.topic is not None and rule.topic.path == child_path,
        )
    )


def _item_bounds(block: Block, path: str) -> tuple[int | None, int | None]:
    low, high = BLOCK_PAYLOAD_RULES[block].array_bounds.get(path, (None, None))
    if path in PRIMARY_ITEM_ARRAYS:
        low = max(low or 0, 1)
    return low, high


@cache
def _rules_by_key() -> dict[tuple[Block, str, str], FieldRule]:
    return {(r.block, r.item_path, r.field): r for r in field_rules()}


def rule_for(block: Block, item_path: str, field: str) -> FieldRule | None:
    return _rules_by_key().get((block, item_path, field))


def check_correction(block: Block, fact_path: str, fields: Mapping[str, Any]) -> None:
    """원천 사실 고치기의 필드 검사 — 참조·코드 소유 칸, 잘못된 JSON 타입, 닫힌 값 목록 밖만 거절한다.

    고친 필드만 본다(목록 밖 옛 값이 남은 항목의 다른 칸을 고치는 것은 막지 않는다). 규칙 표에 없는 필드와
    항목 배열 통째 교체는 받는다 — 블록 뷰 탭의 옛 고치기 형태다.
    """
    from pipeline.materialize.commands import FieldNotEditable

    item_path = schema_path(fact_path)
    for name, value in fields.items():
        rule = rule_for(block, item_path, name)
        if rule is None or rule.value_kind is ValueKind.ITEM_ARRAY:
            continue
        reason = _violation(rule, value)
        if reason is not None:
            msg = f"고칠 수 없는 필드 값(block={block.value}, {item_path or '<루트>'}.{name}): {reason}"
            raise FieldNotEditable(msg)


def _violation(rule: FieldRule, value: Any) -> str | None:
    kind = rule.value_kind
    if kind in (ValueKind.REF, ValueKind.CODE_OWNED):
        return f"{kind.value} 칸"
    if kind is ValueKind.TEXT:
        return None if isinstance(value, str) else "글이 아니다"
    if kind is ValueKind.FLAG:
        return None if isinstance(value, bool) else "참/거짓이 아니다"
    if kind is ValueKind.CLOSED_ONE:
        return None if isinstance(value, str) and value in rule.allowed_values else "허용 값 밖"
    if not isinstance(value, list) or not all(isinstance(v, str) for v in value):
        return "글 목록이 아니다"
    if kind is ValueKind.CLOSED_MANY and not set(value) <= set(rule.allowed_values):
        return "허용 값 밖"
    return None


# ── 적재문(마이그레이션 생성 구간) ──────────────────────────────────────
SEED_BEGIN = "-- BEGIN generated: pipeline.materialize.field_rule.render_seed_sql"
SEED_END = "-- END generated"

_COLUMNS = (
    "block_type, item_path, field, value_kind, allowed_values, allowed_labels_ko, allow_empty,"
    " min_items, max_items, topic, label_ko, sort_order"
)


def render_seed_sql(rules: tuple[FieldRule, ...] | None = None) -> str:
    """규칙 표 적재문 — 표시 구간까지 포함한 결정적 텍스트(한 행 한 줄)."""
    rows = field_rules() if rules is None else rules
    values = ",\n".join(f"    ({_row_sql(r)})" for r in rows)
    return (
        f"{SEED_BEGIN}\n"
        "DELETE FROM delta_field_rule;\n"
        f"INSERT INTO delta_field_rule ({_COLUMNS}) VALUES\n"
        f"{values};\n"
        f"{SEED_END}"
    )


def _row_sql(rule: FieldRule) -> str:
    return ", ".join(
        (
            _text(rule.block.value),
            _text(rule.item_path),
            _text(rule.field),
            _text(rule.value_kind.value),
            _array(rule.allowed_values),
            _array(rule.allowed_labels_ko),
            "true" if rule.allow_empty else "false",
            _int(rule.min_items),
            _int(rule.max_items),
            "true" if rule.topic else "false",
            "NULL" if rule.label_ko is None else _text(rule.label_ko),
            str(rule.sort_order),
        )
    )


def _text(value: str) -> str:
    return "'" + value.replace("'", "''") + "'"


def _array(values: tuple[str, ...]) -> str:
    return "ARRAY[" + ", ".join(_text(v) for v in values) + "]::TEXT[]" if values else "'{}'::TEXT[]"


def _int(value: int | None) -> str:
    return "NULL" if value is None else str(value)
