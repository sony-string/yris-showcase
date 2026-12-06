"""자막 줄거리 사후 검사 — 인용·형식·이름(낱말 단위)·용어·묘사 충돌·원문 겹침.

대상: `pipeline.subtitle.synopsis.checks`. 순수 함수(DB 무접근·LLM 0). 자막 줄·인물·문장은 전부 합성이다.
결함 세부에는 낱말·줄 번호만 실린다(원문 금지 — 재작성 지시와 저장 행에 실린다).
"""

from __future__ import annotations

from dataclasses import dataclass, replace

import pytest
from llm.prompts_synopsis import DEFECT_HINTS
from pipeline.subtitle.ports import SubtitleDoc
from pipeline.subtitle.synopsis.checks import (
    CHECK_DEFECTS,
    DEFECT_CITATION_INVALID,
    DEFECT_FUTURE_TERM,
    DEFECT_LINE_REF,
    DEFECT_META,
    DEFECT_NON_LATIN,
    DEFECT_OUT_OF_TABLE,
    DEFECT_QUOTE_MARK,
    DEFECT_RAW_OVERLAP,
    DEFECT_ROSTER_LEAK,
    DEFECT_SHARED_JOIN,
    DEFECT_UNCITED,
    DEFECT_UNREVEALED,
    DEFECT_VOICE,
    CheckContext,
    check_context,
    check_sentence,
)
from pipeline.subtitle.synopsis.inputs import assemble_body
from pipeline.subtitle.synopsis.names import NameUniverse, RegisteredName


@dataclass(frozen=True)
class _Cast:
    entity_ref: str
    name_full: str
    name_native: str | None
    role: str = "SUPPORTING"
    alt_names: tuple[str, ...] = ()
    alt_spoiler_names: tuple[str, ...] = ()
    name_first: str | None = None
    name_last: str | None = None


KAFKA = _Cast("c:kafka", "Kafka Hibino", "日比野カフカ", role="MAIN", name_first="Kafka", name_last="Hibino")
MASK = _Cast("c:mask", "Masked Man", "仮面の男", alt_spoiler_names=("Zane Gray",))
CAST = [KAFKA, MASK]


def _ctx(**overrides) -> CheckContext:
    base = dict(
        episode=3,
        rendered=frozenset({1, 2, 3, 5}),
        allowed_words=frozenset({"Kafka"}),
        roster_words=frozenset({"Kafka", "Hibino"}),
        lines={
            1: "カフカ 行くぞ",
            2: "シュティレを捕まえろ",
            3: "横浜に怪獣が出た",
            5: "WELCOME TO SUGAR PARK",
        },
    )
    base.update(overrides)
    return CheckContext(**base)


def test_every_check_code_has_a_rewrite_hint() -> None:
    assert set(CHECK_DEFECTS) <= set(DEFECT_HINTS)


def test_clean_sentence_passes_and_keeps_its_citations() -> None:
    result = check_sentence("Kafka went to work at the cleanup site.", [1, 3], _ctx())

    assert result.clean
    assert result.lines == (1, 3)
    assert result.terms == ()


def test_invalid_citations_are_dropped_and_only_an_empty_result_is_a_defect() -> None:
    # 4는 렌더 밖(꼬리·복습·단독 표시 줄), 99는 없는 번호다.
    partly = check_sentence("Kafka went to work.", [1, 4, 99], _ctx())
    wholly = check_sentence("Kafka went to work.", [4, 99], _ctx())
    none = check_sentence("Kafka went to work.", [], _ctx())

    assert partly.clean and partly.lines == (1,)
    assert wholly.codes == (DEFECT_CITATION_INVALID,)
    assert none.codes == (DEFECT_UNCITED,)


@pytest.mark.parametrize(
    ("text", "code"),
    [
        ("Kafka said \"go\" to the crew.", DEFECT_QUOTE_MARK),
        ("Kafka went to work (lines 1-3).", DEFECT_LINE_REF),
        ("In the recap, Kafka went to work.", DEFECT_META),
        ("Voice 2 told Kafka to go.", DEFECT_VOICE),
        ("[Voice 1] told Kafka to go.", DEFECT_VOICE),
        ("Kafka shouted カフカ at the crew.", DEFECT_NON_LATIN),
    ],
    ids=["quote", "line-ref", "meta", "voice", "voice-bracket", "non-latin"],
)
def test_format_defects(text: str, code: str) -> None:
    assert code in check_sentence(text, [1], _ctx()).codes


def test_typographic_apostrophes_and_dashes_are_not_foreign_letters() -> None:
    assert check_sentence("Kafka’s crew—tired—went home…", [1], _ctx()).clean


def test_an_unspoken_word_of_a_roster_name_is_a_leak_even_if_the_rest_is_allowed() -> None:
    result = check_sentence("Kafka Hibino went to work.", [1], _ctx())

    assert result.codes == (DEFECT_ROSTER_LEAK,)
    assert result.defects[0].detail == "Hibino"


def test_sentence_initial_common_words_are_not_names() -> None:
    assert check_sentence("Later, Kafka went home.", [1], _ctx()).clean


def test_registry_names_split_at_the_episode() -> None:
    ctx = _ctx(
        allowed_words=frozenset({"Kafka", "Mina"}),
        future_person_words=frozenset({"Hoshina"}),
        future_terms=frozenset({"wall"}),
    )

    assert check_sentence("Kafka and Mina left.", [1], ctx).clean
    assert check_sentence("Kafka met Hoshina.", [1], ctx).codes == (DEFECT_OUT_OF_TABLE,)
    # 미래 용어는 일반어여도 문장 가운데 대문자로 쓰면 걸린다(문장 첫머리 일반어는 그대로 둔다).
    assert check_sentence("Kafka climbed the Wall.", [1], ctx).codes == (DEFECT_FUTURE_TERM,)
    assert check_sentence("Wall paint fell on Kafka.", [1], ctx).clean


def test_forward_vocabulary_is_a_future_term() -> None:
    ctx = _ctx(is_forward_vocab=lambda term: term == "Wallmaria")

    assert check_sentence("Kafka spoke of Wallmaria.", [1], ctx).codes == (DEFECT_FUTURE_TERM,)


def test_a_katakana_backed_term_passes_and_a_kanji_term_goes_to_the_verifier() -> None:
    # 가나가 끼워 넣는 모음을 무시하고 자음 골격으로 맞춘다(「シュティレ」 ↔ Stille).
    backed = check_sentence("Kafka caught a Stille.", [2], _ctx())
    kanji = check_sentence("A Kaiju appeared in Yokohama.", [3], _ctx())
    elsewhere = check_sentence("Kafka caught a Stille.", [1], _ctx())

    assert backed.clean and backed.terms == ()
    assert kanji.clean and kanji.terms == ("Kaiju", "Yokohama")
    # 그 가타카나가 인용 줄에 없으면 확인할 고유명사로 넘어간다(결함이 아니라 검증기 몫).
    assert elsewhere.clean and elsewhere.terms == ("Stille",)


def test_an_unrevealed_policy_surface_collides_unless_the_table_allows_it() -> None:
    ctx = _ctx(unrevealed_surfaces=("Zane Gray", "Kafka"))

    result = check_sentence("Kafka chased Zane Gray.", [1], ctx)

    assert result.codes == (DEFECT_UNREVEALED,)
    assert result.defects[0].detail == "Zane Gray"


def test_copying_latin_text_from_a_line_is_a_raw_overlap() -> None:
    ctx = _ctx()

    assert DEFECT_RAW_OVERLAP in check_sentence("A sign read welcome to sugar park.", [5], ctx).codes
    assert check_sentence("Kafka read a welcome sign.", [5], ctx).clean


def test_check_context_is_built_from_the_body_table_and_registry() -> None:
    lines = ["カフカ 行くぞ", "日比野カフカだ", *[f"大事な話がある{n}" for n in range(20)]]
    body = assemble_body(1, SubtitleDoc(track="plain", lines=tuple(lines)))
    universe = NameUniverse(CAST)
    table = universe.build_table(universe.scan_episodes([body]), 1)

    ctx = check_context(
        body,
        table,
        universe,
        registered=[RegisteredName("Mina Ashiro", 1), RegisteredName("Soshiro Hoshina", 4)],
        policy_surfaces=[("Kafka", 1), ("Number Eight", 5), ("怪獣８号", 5)],
    )

    assert {"Kafka", "Hibino", "Mina", "Ashiro"} <= ctx.allowed_words
    assert ctx.future_person_words == {"Soshiro", "Hoshina"}
    assert set(ctx.unrevealed_surfaces) == {"Number Eight", "Zane Gray"}
    assert ctx.rendered == body.kept_numbers
    assert check_sentence("Kafka Hibino met Mina Ashiro.", [1, 2], ctx).clean
    assert check_sentence("Kafka became Number Eight.", [1], ctx).codes == (DEFECT_UNREVEALED,)


# ── 이름 검사 우회 ─────────────────────────────────────────────────────
def _roster_ctx(**overrides) -> CheckContext:
    """이름 우주에 일반어 이름(Slur·Boiled·Apart)과 철자 변형 별칭(Leno)이 있는 문맥 — 허용은 Kafka뿐."""
    base = dict(
        roster_words=frozenset({"Kafka", "Hibino", "Reno", "Leno", "Ichikawa", "Slur", "Boiled", "Apart"}),
        whole_names=frozenset({"Leno", "Slur", "Boiled", "Apart"}),
        name_pairs=frozenset(
            {("kafka", "hibino"), ("hibino", "kafka"), ("reno", "ichikawa"), ("ichikawa", "reno")}
        ),
        allowed_phrases=frozenset({"Kafka"}),
        allowed_groups=(frozenset({"Kafka"}),),
    )
    base.update(overrides)
    return _ctx(**base)


@pytest.mark.parametrize(
    ("text", "detail"),
    [
        ("Shin learned that Slur had put a bounty on him.", "Slur"),
        ("Kafka argued with Leno.", "Leno"),
        ("Kafka thanked Reno-kun.", "Reno"),
        ("Kafka thanked RENO.", "Reno"),
        ("Boiled attacked the store.", "Boiled"),
        ("Later, Boiled-san arrived.", "Boiled"),
    ],
    ids=[
        "common-word-alias",
        "spelling-variant",
        "hyphen-honorific",
        "all-caps",
        "sentence-initial",
        "honorific",
    ],
)
def test_names_that_are_common_words_variants_or_carry_honorifics_still_leak(text: str, detail: str) -> None:
    result = check_sentence(text, [1], _roster_ctx())

    assert result.codes == (DEFECT_ROSTER_LEAK,)
    assert result.defects[0].detail == detail
    assert result.terms == ()


def test_an_allowed_name_with_an_honorific_or_another_spelling_is_not_a_leak() -> None:
    ctx = _roster_ctx(
        allowed_words=frozenset({"Kafka", "Reno"}), allowed_groups=(frozenset({"Kafka", "Reno"}),)
    )

    assert check_sentence("Kafka thanked Reno-kun.", [1], ctx).clean
    assert check_sentence("Kafka thanked Leno.", [1], ctx).clean


def test_a_sentence_initial_common_word_before_from_is_ordinary_english() -> None:
    assert check_sentence("Apart from that, Kafka rested.", [1], _roster_ctx()).clean
    assert check_sentence("Then Apart attacked.", [1], _roster_ctx()).codes == (DEFECT_ROSTER_LEAK,)


def test_two_separately_allowed_words_that_form_another_persons_full_name_leak() -> None:
    # 「Kenny」는 케니에게, 「Ackerman」은 리바이에게 허용됐다 — 붙이면 아직 안 불린 케니의 전체명이다.
    ctx = _ctx(
        allowed_words=frozenset({"Kenny", "Levi", "Ackerman"}),
        roster_words=frozenset({"Kenny", "Levi", "Ackerman"}),
        name_pairs=frozenset(
            {("keny", "ackerman"), ("ackerman", "keny"), ("rebi", "ackerman"), ("ackerman", "rebi")}
        ),
        allowed_phrases=frozenset({"Kenny", "Levi", "Ackerman"}),
        allowed_groups=(frozenset({"Kenny"}), frozenset({"Levi", "Ackerman"})),
        unrevealed_surfaces=("Kenny Ackerman",),
    )

    leaked = check_sentence("Kenny Ackerman ambushed the squad.", [1], ctx)

    assert set(leaked.codes) == {DEFECT_ROSTER_LEAK, DEFECT_UNREVEALED}
    assert {d.detail for d in leaked.defects} == {"Kenny Ackerman"}
    assert check_sentence("Levi Ackerman ambushed Kenny.", [1], ctx).clean
    assert check_sentence("Kenny ambushed the squad.", [1], ctx).clean


def test_an_unrevealed_surface_is_exempt_only_as_a_whole_allowed_form() -> None:
    ctx = _ctx(
        allowed_words=frozenset({"Kafka", "Kiri"}),
        allowed_phrases=frozenset({"Kafka", "Kiri"}),
        allowed_groups=(frozenset({"Kafka"}), frozenset({"Kiri"})),
        unrevealed_surfaces=("Kiri",),
    )
    combined = replace(ctx, unrevealed_surfaces=("Kafka Kiri",))

    # 대사에서 불린 정체 별칭(이름표 표기)은 통째로 허용된 표기다.
    assert check_sentence("Then Kiri left first.", [1], ctx).clean
    # 각자 허용된 두 낱말을 이은 표면은 허용 표기가 아니다.
    assert check_sentence("Kafka Kiri left first.", [1], combined).codes == (DEFECT_UNREVEALED,)


def test_a_capitalised_common_word_mid_sentence_is_not_a_term_to_confirm() -> None:
    result = check_sentence("Kafka joined the Order.", [1], _ctx())

    assert result.clean and result.terms == ()


def test_a_shared_family_name_joined_to_another_name_is_a_defect_unless_the_table_allows_the_pair() -> None:
    # 「Tadera」는 여러 인물이 함께 가진 성 줄이다. 별칭 「Dera」에 바로 붙이면 데라를 그 집안으로 잇는다.
    # 따로 쓰거나(the Tadera family) 이름표가 그 짝을 함께 허용했으면 결함이 아니다.
    ctx = _ctx(
        allowed_words=frozenset({"Dera", "Tadera", "Rouei"}),
        roster_words=frozenset({"Dera", "Tadera", "Ryuu", "Rouei"}),
        allowed_phrases=frozenset({"Dera", "Tadera", "Rouei Tadera"}),
        allowed_groups=(frozenset({"Dera"}), frozenset({"Tadera"}), frozenset({"Rouei", "Tadera"})),
        shared_words=frozenset({"tadera"}),
    )

    joined = check_sentence("Dera Tadera fled the village.", [1], ctx)
    possessive = check_sentence("The Tadera's Dera fled.", [1], ctx)

    assert joined.codes == (DEFECT_SHARED_JOIN,)
    assert {d.detail for d in joined.defects} == {"Dera Tadera"}
    assert possessive.codes == (DEFECT_SHARED_JOIN,)
    assert check_sentence("Dera fled the Tadera village.", [1], ctx).clean
    assert check_sentence("Rouei Tadera chased Dera.", [1], ctx).clean


def test_a_shared_family_name_join_is_caught_across_hyphens_dashes_and_brackets_and_reported_once() -> None:
    # 하이픈·대시·괄호로 붙여도 이은 것이다. 본명 짝은 짝 누출 하나만 단다(이어 붙임을 겹쳐 달지 않는다).
    ctx = _ctx(
        allowed_words=frozenset({"Dera", "Tadera", "Asa", "Kagemori"}),
        roster_words=frozenset({"Dera", "Tadera", "Ryuu", "Asa", "Kagemori"}),
        name_pairs=frozenset({("asa", "kagemori"), ("kagemori", "asa")}),
        allowed_phrases=frozenset({"Dera", "Tadera", "Asa", "Kagemori"}),
        allowed_groups=tuple(frozenset({word}) for word in ("Dera", "Tadera", "Asa", "Kagemori")),
        shared_words=frozenset({"tadera", "kagemori"}),
    )

    for text in ("Dera-Tadera fled.", "Dera — Tadera fled.", "Dera (Tadera) fled."):
        assert check_sentence(text, [1], ctx).codes == (DEFECT_SHARED_JOIN,), text
    assert check_sentence("Asa Kagemori ran.", [1], ctx).codes == (DEFECT_ROSTER_LEAK,)
    assert check_sentence("Dera, who fled, met the Tadera elders.", [1], ctx).clean
