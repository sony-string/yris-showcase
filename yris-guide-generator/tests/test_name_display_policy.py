"""짧게 부른 이름의 표기·가족 지칭 표기·집단 지칭의 가림·공개 회차 근거·은퇴 표기의 캐시 신선도.

사용자 확정 규칙: 원문이 짧게 부른 이름은 한국어도 짧게(「Levi」 → 「리바이」, 「리바이 아커만」 아님).
「King Fritz」 → 「초대 프리츠 왕」은 그대로다(칭호가 든 표기는 줄이지 않는다).
"""

from __future__ import annotations

import dataclasses

from gates.name_exposure import NameExposurePolicyTable
from pipeline.materialize.localize import Localizer, TranslationCache
from pipeline.materialize.models import BLOCK_WORLD_MEMO, RetiredNotation
from pipeline.materialize.node import _retired_rules
from pipeline.process.glossary import (
    CastTokenCensus,
    build_person_entries,
    carry_retired,
    compose_kin_entries,
    short_display,
)
from pipeline.process.models import (
    EntityName,
    GlossaryEntry,
    MatchStage,
    NamePolicyRow,
    NameSource,
    Provenance,
)
from pipeline.process.name_policy import (
    build_policy,
    merge_with_stored,
    retired_registry_keys,
    superseded_roster_keys,
)
from registry.name_class import NAME_CLASS_DESCRIPTIVE, NAME_CLASS_GROUP, NAME_CLASS_KIN

from tests.support.materialize import FixtureLlm
from tests.support.process_builders import FakeGlossaryLlm

_ANIME = 3


def _cid(slug: str) -> str:
    return f"{_ANIME}:character:{slug}"


# ── 짧게 부른 이름 ───────────────────────────────────────────────────
def test_a_short_surface_keeps_only_the_name_it_called() -> None:
    assert short_display("Levi", "리바이 아커만", ("Levi Ackerman",)) == "리바이"
    # 남기는 토막의 발음 대조가 약해도 버리는 토막(「포르스터」↔「Forster」)이 자리를 확인한다.
    assert short_display("Floch", "플록 포르스터", ("Floch Forster",)) == "플록"
    # 성-이름 순 한국어 표기(일본 인명)도 제 자리를 찾는다.
    assert short_display("Yuji", "이타도리 유지", ("Yuji Itadori",)) == "유지"
    # 병기가 이름 하나뿐이면 발음만으로 맞춘다.
    assert short_display("Zofia", "조피아 라이치", ("Zofia",)) == "조피아"


def test_full_surfaces_and_title_bearing_displays_are_untouched() -> None:
    assert short_display("Levi Ackerman", "리바이 아커만", ("Levi Ackerman",)) == "리바이 아커만"
    assert short_display("Fritz", "초대 프리츠 왕", ("King Fritz",)) == "초대 프리츠 왕"


def test_an_unaligned_short_name_blanks_the_display_only_when_the_rest_is_a_spoiler_name() -> None:
    assert short_display("Xavier", "지크 예거", ()) == "지크 예거"
    assert short_display("Xavier", "지크 예거", (), spoiler_names=("Zeke Yeager",)) is None


# ── 가족 지칭 ────────────────────────────────────────────────────────
def _entity(slug: str, surface: str, *, name_class=None, reveal: int = 1) -> EntityName:
    return EntityName(
        entity_id=_cid(slug), anime_id=_ANIME, surface_en=surface, reveal_episode=reveal,
        name_class=name_class,
    )


def _person_entry(slug: str, surface: str, display: str) -> GlossaryEntry:
    return GlossaryEntry(
        entity_id=_cid(slug), anime_id=_ANIME, surface_en=surface, is_person=True,
        provenance=Provenance.EXACT_MATCH, match_stage=MatchStage.EXACT_KEY, exposure_count=1,
        display_ko=display,
    )


def test_a_kin_reference_composes_from_the_base_name_token() -> None:
    reiner = _entity("reiner", "Reiner Braun")
    kin = [
        _entity("mother", "Reiner's mother", name_class=NAME_CLASS_KIN),
        _entity("brother", "Reiner's brother", name_class=NAME_CLASS_KIN),
        _entity("unknown", "Nobody's father", name_class=NAME_CLASS_KIN),
    ]

    base = [_person_entry("reiner", "Reiner Braun", "라이너 브라운")]
    entries = compose_kin_entries(kin, [reiner, *kin], base, [])

    displays = {e.surface_en: e.display_ko for e in entries}
    assert displays == {
        "Reiner's mother": "라이너의 어머니",  # 「라이너 브라운의 어머니」가 아니다
        "Reiner's brother": None,  # 형·오빠·남동생을 영어 한 낱말에서 정할 수 없다
        "Nobody's father": None,
    }
    assert {(e.provenance, e.is_person) for e in entries} == {(Provenance.LLM_GENERATED, True)}


def test_an_unmatched_but_name_shaped_person_may_be_transliterated() -> None:
    """출연 목록과 못 이은 실명(「Nile Dawk」)은 음차가 표기 공백보다 낫다 — 칭호가 든 표면은 아니다."""
    from pipeline.cast import CastMember, build_cast_gate

    members = [
        CastMember("c:nile", "Nile Dok", "SUPPORTING"),
        CastMember("c:eren", "Eren Yeager", "MAIN"),
    ]
    entities = [
        _entity("eren-yeager", "Eren Yeager"),
        _entity("nile-dawk", "Nile Dawk"),
        _entity("lord-wald", "Lord Wald"),
    ]
    gate = build_cast_gate(
        members, {e.entity_id: [e.surface_en] for e in entities}, min_match_ratio=0.0
    )
    llm = FakeGlossaryLlm(transliterations={"Nile Dawk": "나일 도크", "Lord Wald": "로드 발드"})
    census = CastTokenCensus(
        shared=frozenset(), known=frozenset(), owned=frozenset({"nile", "eren", "yeager"})
    )

    entries = build_person_entries(entities, [], [], llm, cast_gate=gate, cast_tokens=census)

    displays = {e.surface_en: e.display_ko for e in entries}
    assert displays["Nile Dawk"] == "나일 도크"
    assert displays["Lord Wald"] is None
    assert "Lord Wald" not in llm.transliterate_calls


# ── 집단·서술 지칭의 가림 ────────────────────────────────────────────
def test_group_and_descriptive_names_stop_masking_unless_they_carry_a_person_name() -> None:
    entities = [
        _entity("scout-regiment", "Scout Regiment", name_class=NAME_CLASS_GROUP),
        _entity("tybur-family", "Tybur family", name_class=NAME_CLASS_GROUP, reveal=61),
        _entity("willy-tybur", "Willy Tybur", reveal=63),
        _entity("the-king", "the King", name_class=NAME_CLASS_DESCRIPTIVE, reveal=24),
    ]

    rows = {r.name_key: r for r in build_policy(_ANIME, entity_names=entities, derive_facts=())}

    assert rows[_cid("scout-regiment")].masks_surfaces is False
    assert rows[_cid("the-king")].masks_surfaces is False
    # 「Tybur」는 63화에 공개되는 고유명이다 — 집단 이름을 풀면 그 이름이 먼저 나간다.
    assert rows[_cid("tybur-family")].masks_surfaces is True
    assert rows[_cid("willy-tybur")].masks_surfaces is True
    table = NameExposurePolicyTable.from_rows(rows.values())
    assert table.prose_leaks("the King met the Scout Regiment", _ANIME, boundary_n=10) == []
    assert table.prose_leaks("the Tybur family", _ANIME, boundary_n=10) == ["Tybur family"]
    # 공개 회차는 여전히 안전 검사 축으로 남는다.
    assert table.reveal_episode(_ANIME, _cid("the-king")) == 24


# ── 공개 회차 근거 ───────────────────────────────────────────────────
def _row(key: str, reveal, *, source=NameSource.ROSTER, basis=None, surfaces=()) -> NamePolicyRow:
    return NamePolicyRow(
        anime_id=_ANIME, name_key=key, surface=key, reveal_start=reveal, source=source,
        auto_activated=source is not NameSource.REGISTRY, surfaces=surfaces or (key,),
        reveal_basis=basis,
    )


def test_deterministic_evidence_is_recomputed_and_subtitle_evidence_stays_monotone() -> None:
    stored = [
        # 옛 규칙이 짧은 이름 행에서 물려준 4화 — 옛 규칙은 자막 근거가 하나라도 있으면 출처를 자막으로
        # 적었다(근거 열 없음). 근거 열이 없는 옛 행은 한 번 새로 계산한다.
        _row("리바이 아커만", 4, source=NameSource.SUBTITLE),
        # 자막이 3화에 부른 이름(근거 열이 적힌 행) — LLM 산출이라 다음 실행이 못 찾아도 3화를 지킨다.
        _row("한지 조에", 3, source=NameSource.SUBTITLE, basis="subtitle"),
        # 레지스트리 행 — 이름이 바뀐 행에 옛 표면을 남기면 공개가 옛 회차로 샌다.
        _row(_cid("dr-jaeger"), 1, source=NameSource.REGISTRY, surfaces=("Dr. Jaeger", "Grisha Yeager")),
    ]
    fresh = [
        _row("리바이 아커만", 49, basis="link"),
        _row("한지 조에", 7, basis="link"),
        _row(_cid("dr-jaeger"), 3, source=NameSource.REGISTRY, basis="registry", surfaces=("Grisha Yeager",)),
    ]

    merged = {r.name_key: r for r in merge_with_stored(fresh, stored)}

    assert merged["리바이 아커만"].reveal_start == 49
    assert (merged["한지 조에"].reveal_start, merged["한지 조에"].reveal_basis) == (3, "subtitle")
    assert merged[_cid("dr-jaeger")].reveal_start == 3
    assert merged[_cid("dr-jaeger")].all_surfaces() == ("Grisha Yeager",)


def test_retired_registry_keys_refuse_a_mass_deletion() -> None:
    stored = [_row(_cid(s), 1, source=NameSource.REGISTRY) for s in ("a", "b", "c", "iso")]
    fresh = [_row(_cid(s), 1, source=NameSource.REGISTRY) for s in ("a", "b", "c")]

    assert retired_registry_keys(fresh, stored) == (_cid("iso"),)
    assert retired_registry_keys([], stored) == ()  # 이름 행 읽기 실패 — 지우지 않는다
    assert retired_registry_keys(fresh[:1], stored) == ()  # 절반 넘게 사라짐 — 지우지 않는다


def test_superseded_roster_keys_drop_only_roster_rows_a_registry_name_now_covers() -> None:
    """로스터 표기를 레지스트리 이름(인물 KO 표기·EN 표면)이 맡게 되면 저장분의 옛 로스터 행을 지운다.

    새 계산은 그 표기로 행을 만들지 않는데 upsert는 옛 행을 지우지 않아, 이미 공개된 이름이 전 회차
    가림으로 남는다(프리렌 「비어벨」 — Wirbel 18화 공개, 18~32화 한국어 뷰 16장). 로스터를 못 읽어
    빠졌을 뿐인 행·로스터 아닌 행·이번 계산에 있는 행은 남긴다.
    """
    stored = [
        _row("비어벨", None),  # 글로서리가 Wirbel 표기를 「비어벨」로 교정하기 전에 만든 sentinel
        _row("아우라", 5),  # 공개 회차가 있어도 같다 — 그 표기는 레지스트리 행이 가린다
        _row("슈타르크", None),  # 레지스트리 표면과 안 겹친다 — 로스터 일시 실패일 수 있다
        _row("Wirbel", None, source=NameSource.SUBTITLE),  # 로스터 행이 아니다
        _row("페른", 1),  # 이번 계산에도 있다 — upsert가 덮는다
        _row(_cid("wirbel"), 18, source=NameSource.REGISTRY),
    ]
    fresh = [_row("페른", 1), _row(_cid("wirbel"), 18, source=NameSource.REGISTRY)]
    covered = ["비어벨", "아우라", "페른", "Wirbel"]

    assert superseded_roster_keys(fresh, stored, registry_surfaces=covered) == ("비어벨", "아우라")
    assert superseded_roster_keys(fresh, stored, registry_surfaces=()) == ()
    # 반각·전각 이형은 같은 이름이다(대조 키 정본 `normalize_name_key`).
    assert superseded_roster_keys([], [_row("몽키･D･루피", None)], registry_surfaces=["몽키・D・루피"]) == (
        "몽키･D･루피",
    )


def test_rows_a_human_pinned_are_never_cleaned_up() -> None:
    """정리 삭제 둘 다 근거 manual 행은 남긴다 — 가리는 쪽이라 안전하고, 어드민이 정한 값이 말없이 사라지지
    않는다(완결도 판정도 같은 함수라 매 잡 재진입하지 않는다)."""
    stored = [
        _row(_cid(s), 1, source=NameSource.REGISTRY) for s in ("a", "b", "c")
    ] + [
        dataclasses.replace(_row(_cid("iso"), 9, source=NameSource.REGISTRY), reveal_basis="manual"),
        dataclasses.replace(_row("비어벨", 30), reveal_basis="manual"),
        _row("아우라", 5),
    ]
    fresh = [_row(_cid(s), 1, source=NameSource.REGISTRY) for s in ("a", "b", "c")]

    assert retired_registry_keys(fresh, stored) == ()
    assert superseded_roster_keys(fresh, stored, registry_surfaces=["비어벨", "아우라"]) == ("아우라",)


def test_a_short_names_reveal_is_not_inherited_by_a_spoiler_full_name() -> None:
    from pipeline.cast import CastMatch, CastMember
    from pipeline.process.node import _spoiler_linked

    levi = CastMember("c:levi", "Levi", "MAIN", alt_spoiler_names=("Levi Ackerman (リヴァイ・アッカーマン)",))
    zeke = CastMember("c:zeke", "Zeke", "MAIN", ("Beast Titan",), ("Zeke Yeager",))
    carla = CastMember("c:carla", "Carla Yeager", "SUPPORTING")

    assert _spoiler_linked("리바이 아커만", "리바이", CastMatch(member=levi, kind="real"))
    assert _spoiler_linked("지크 예거", "지크", CastMatch(member=zeke, kind="real"))
    assert not _spoiler_linked("카를라 예거", "카를라", CastMatch(member=carla, kind="real"))
    assert not _spoiler_linked("리바이 아커만", "리바이 아커만", CastMatch(member=levi, kind="real"))


def test_an_epithet_roster_name_inherits_the_reveal_of_its_registry_person_body() -> None:
    """병기 없는 명단 이명(「단두대의 아우라」)은 몸통 인물(「아우라」)의 공개 회차를 물려받는다 — 원어가 없어
    어느 근거 축과도 대조되지 않으면 전 회차 가림으로 남아, 원천이 「Aura the Guillotine」이라 불러도 한국어
    뷰에서만 [???]가 된다. 몸통이 인물이 아니거나(「시조의 거인」) 공개 회차가 없으면 잇지 않는다."""
    from types import SimpleNamespace

    from pipeline.process.name_policy import normalize_name_key
    from pipeline.process.node import _epithet_reveals

    def _entry(entity_id, ko, *, person=True, withdrawn=False):
        return SimpleNamespace(entity_id=entity_id, display_ko=ko, is_person=person, is_withdrawn=withdrawn)

    roster = [
        SimpleNamespace(display_ko=name)
        for name in (
            "단두대의 아우라", "전지의 슐라흐트", "시조의 거인", "옥좌의 바자르트", "남부의 용사", "아우라",
        )
    ]
    glossary = [
        _entry("6:character:aura", "아우라"),
        _entry("6:character:schlacht", "슐라흐트"),
        _entry("6:term:titan", "거인", person=False),
        _entry("6:character:hero", "용사", withdrawn=True),
    ]
    reveal = {normalize_name_key(k): v for k, v in (("아우라", 7), ("슐라흐트", 9), ("거인", 1), ("용사", 2))}
    no_cast = SimpleNamespace(match_of=lambda _entity_id: None)

    linked = _epithet_reveals(roster, glossary, reveal, no_cast)

    assert linked == {normalize_name_key("단두대의 아우라"): 7, normalize_name_key("전지의 슐라흐트"): 9}
    # 이미 공개 회차가 있는 표기는 덮지 않는다(글로서리 연결이 먼저다).
    reveal[normalize_name_key("단두대의 아우라")] = 5
    assert normalize_name_key("단두대의 아우라") not in _epithet_reveals(roster, glossary, reveal, no_cast)


def test_an_epithet_that_the_cast_list_marks_as_a_spoiler_name_is_not_linked() -> None:
    """출연 목록이 이명 전체를 스포일러 별칭으로 표시했으면, 몸통 이름이 불린 회차에 이명까지 공개된 것이
    아니다."""
    from types import SimpleNamespace

    from pipeline.cast import CastMatch, CastMember
    from pipeline.process.name_policy import normalize_name_key
    from pipeline.process.node import _epithet_reveals

    aura = CastMember("c:aura", "Aura", "MAIN", alt_spoiler_names=("Dantoudai no Aura",))
    cast = SimpleNamespace(match_of=lambda _entity_id: CastMatch(member=aura, kind="real"))
    roster = [SimpleNamespace(display_ko="단두대의 아우라")]
    glossary = [
        SimpleNamespace(entity_id="6:character:aura", display_ko="아우라", is_person=True, is_withdrawn=False)
    ]

    assert _epithet_reveals(roster, glossary, {normalize_name_key("아우라"): 7}, cast) == {}


# ── 은퇴 표기 ────────────────────────────────────────────────────────
def test_a_narrowed_person_display_retires_the_old_one_but_manual_and_term_changes_do_not() -> None:
    previous = _person_entry("levi", "Levi", "리바이 아커만")
    narrowed = _person_entry("levi", "Levi", "리바이")

    assert carry_retired(narrowed, previous).retired_display_ko == ("리바이 아커만",)
    from dataclasses import replace

    manual = replace(previous, provenance=Provenance.MANUAL)
    assert carry_retired(narrowed, manual).retired_display_ko == ()
    term = replace(previous, is_person=False)
    assert carry_retired(narrowed, term).retired_display_ko == ()
    # 이미 은퇴한 표기는 다음 산출에도 남는다.
    kept = replace(narrowed, retired_display_ko=("리바이 아커만",))
    assert carry_retired(narrowed, kept).retired_display_ko == ("리바이 아커만",)


def test_a_cached_retired_form_is_retranslated_only_where_the_short_name_was_called() -> None:
    rule = RetiredNotation(retired_ko="리바이 아커만", surface_en="Levi", legit_en=("Levi Ackermann",))
    llm = FixtureLlm(table={"Levi fought.": "리바이는 싸웠다."})
    cache = TranslationCache()
    cache.put("Levi fought.", "리바이 아커만은 싸웠다.")
    cache.put("Kenny called him Levi Ackermann.", "케니는 그를 리바이 아커만이라고 불렀다.")
    localizer = Localizer(llm, model="gemini-3.5-flash")

    short = localizer.localize_payload(
        {"text": "Levi fought."}, block=BLOCK_WORLD_MEMO, cache=cache, retired_notations=(rule,)
    )
    full = localizer.localize_payload(
        {"text": "Kenny called him Levi Ackermann."},
        block=BLOCK_WORLD_MEMO,
        cache=cache,
        retired_notations=(rule,),
    )

    assert short.payload["text"] == "리바이는 싸웠다."
    assert cache.get("Levi fought.") == "리바이는 싸웠다."  # 다시 옮긴 번역이 캐시에 앉는다(수렴)
    assert full.payload["text"] == "케니는 그를 리바이 아커만이라고 불렀다."


def test_a_narrowed_display_retranslates_the_cached_long_form_with_the_production_rule_shape() -> None:
    """운영 규칙은 지금 표기(「리바이」)를 싣는다 — 그 표기를 먼저 지우던 동안 옛 표기 「리바이 아커만」까지
    깨져 판정이 늘 거짓이었고, 9화부터 한국어 뷰 209장에 성이 남았다(실측). 원문이 위키 철자로 성까지
    부른 자리(「Levi Ackermann」)는 목록 철자(「Levi Ackerman」)와 달라도 정당한 표기로 둔다."""
    rule = RetiredNotation(
        retired_ko="리바이 아커만",
        surface_en="Levi",
        legit_en=("Levi Ackerman",),
        current_ko="리바이",
    )
    short_source = "Erwin orders Levi and the squad to retreat."
    full_source = "Kenny called him Levi Ackermann."
    llm = FixtureLlm(table={short_source: "엘빈은 리바이와 분대에 퇴각을 명령한다."})
    cache = TranslationCache()
    cache.put(short_source, "엘빈은 리바이 아커만과 리바이 반에 퇴각을 명령한다.")
    cache.put(full_source, "케니는 그를 리바이 아커만이라고 불렀다.")
    localizer = Localizer(llm, model="gemini-3.5-flash")

    short = localizer.localize_payload(
        {"text": short_source}, block=BLOCK_WORLD_MEMO, cache=cache, retired_notations=(rule,)
    )
    full = localizer.localize_payload(
        {"text": full_source}, block=BLOCK_WORLD_MEMO, cache=cache, retired_notations=(rule,)
    )

    assert short.payload["text"] == "엘빈은 리바이와 분대에 퇴각을 명령한다."
    assert full.payload["text"] == "케니는 그를 리바이 아커만이라고 불렀다."


def test_gate2_shortens_a_long_retired_form_only_in_views_whose_source_never_called_the_full_name() -> None:
    """번역기가 세계 지식으로 성을 덧붙인 자리의 안전망 — 조사는 새 표기 받침에 맞춘다."""
    from pipeline.materialize.gates import shorten_retired

    rule = RetiredNotation(
        retired_ko="리바이 아커만",
        surface_en="Levi",
        legit_en=("Levi Ackerman",),
        current_ko="리바이",
    )
    text = "리바이 아커만 병장이 리바이 아커만과 함께 싸운다."

    shortened, fixed = shorten_retired(text, (rule,), "Captain Levi fights beside Levi.")
    assert shortened == "리바이 병장이 리바이와 함께 싸운다."
    assert fixed == ["리바이 아커만"]
    # 원문 어딘가가 성까지 불렀으면(위키 철자여도) 그 뷰에서 성은 공개된 것이다 — 건드리지 않는다.
    assert shorten_retired(text, (rule,), "Levi Ackermann fights.")[0] == text
    # 원문이 그 인물을 안 부르거나 원문을 모르면 교체하지 않는다.
    assert shorten_retired(text, (rule,), "Erwin fights.")[0] == text
    assert shorten_retired(text, (rule,), None)[0] == text
    # 끝 음절 받침이 사라지는 교체라 받침 민감 어미·괄호 뒤 조사도 새 표기에 맞춘다.
    endings = {
        "리바이 아커만과의 대결": "리바이와의 대결",
        "「리바이 아커만」은 웃었다": "「리바이」는 웃었다",
        "리바이 아커만인 그는": "리바이인 그는",
        "리바이 아커만이자 병장": "리바이자 병장",
        "리바이 아커만이지만": "리바이지만",
        "리바이 아커만님": "리바이님",
        "리바이 아커만에게는": "리바이에게는",
        "리바이 아커만과는": "리바이와는",
        "리바이 아커만으로는": "리바이로는",
    }
    source = "Levi fights."
    assert {k: shorten_retired(k, (rule,), source)[0] for k in endings} == endings
    # 표기가 늘어난 규칙(옛 표기 ⊂ 지금 표기)은 이 안전망의 대상이 아니다.
    grown = RetiredNotation(retired_ko="리바이", surface_en="Levi", current_ko="리바이 아커만")
    assert shorten_retired("리바이가 싸운다.", (grown,), "Levi fights.")[0] == "리바이가 싸운다."


def test_the_retired_rule_moves_only_views_whose_source_calls_the_short_name() -> None:
    rule = RetiredNotation(retired_ko="리바이 아커만", surface_en="Levi", legit_en=("Levi Ackermann",))

    assert _retired_rules((rule,), ["Levi fought."]) == [("retired", "Levi", "리바이 아커만")]
    assert _retired_rules((rule,), ["Levi Ackermann fought."]) == []
    assert _retired_rules((rule,), ["Eren fought."]) == []


def test_an_entity_left_with_two_names_writes_one_stable_glossary_row() -> None:
    """옛 병합이 한 엔티티에 두 이름을 남기면 매 잡 행이 뒤집혔다 — 그 id를 민팅한 이름 하나로 고정."""
    from pipeline.process.ports import RosterEntry

    entities = [_entity("woermann", "Kitz Weilman", reveal=5), _entity("woermann", "Woermann", reveal=5)]
    roster = (RosterEntry(display_ko="키츠 뵈르만", original_readings=("Kitz Woermann",)),)

    entries = build_person_entries(entities, [], roster, FakeGlossaryLlm())

    assert [(e.surface_en, e.display_ko) for e in entries] == [("Woermann", "뵈르만")]


def test_both_name_orders_are_scored_before_a_roster_reading_is_trusted() -> None:
    """성-이름 순 표기에서 성이 이름처럼 들리면 앞 어순이 먼저 받아져 이름·성이 뒤바뀌었다(「Ken Kaneki」)."""
    # 확실한 쪽이 없으면 전체 표기를 지킨다 — 어느 경우에도 남의 토막(성↔이름)으로 바뀌지 않는다.
    assert short_display("Kaneki", "카네키 켄", ("Ken Kaneki",)) in ("카네키", "카네키 켄")
    assert short_display("Ken", "카네키 켄", ("Ken Kaneki",)) in ("켄", "카네키 켄")
    assert short_display("Yuji", "이타도리 유지", ("Yuji Itadori",)) == "유지"


def test_spoiler_names_only_count_aliases_that_extend_the_real_name() -> None:
    from pipeline.cast import CastMember
    from pipeline.process.glossary import member_spoiler_names

    levi = CastMember("c:levi", "Levi", "MAIN", alt_spoiler_names=("Levi Ackerman (リヴァイ・アッカーマン)",))
    kaneki = CastMember("c:kaneki", "Ken Kaneki", "MAIN", alt_spoiler_names=("Centipede", "Haise Sasaki"))
    thorden = CastMember("c:laios", "Laios Thorden", "MAIN", ("Laios",), ("King Laios",))

    assert member_spoiler_names(levi) == ("Levi Ackerman",)
    assert member_spoiler_names(kaneki) == ()  # 본명 토막이 없는 별칭은 다른 이름이다
    assert member_spoiler_names(thorden) == ()  # 공개 이름에 없는 토막이 칭호뿐 — 새 이름이 아니다


def test_a_judged_roster_pick_is_shortened_like_a_deterministic_match() -> None:
    from pipeline.process.glossary import match_person
    from pipeline.process.ports import RosterEntry

    roster = (RosterEntry(display_ko="카마도 탄지로", original_readings=("Tanjiro Kamado",)),)
    llm = FakeGlossaryLlm(judgments={"Tanjirou": "카마도 탄지로"})

    match = match_person("Tanjirou", roster, llm)

    assert (match.display_ko, match.roster_display, match.provenance) == (
        "탄지로",
        "카마도 탄지로",
        Provenance.LLM_GENERATED,
    )


def test_stored_llm_displays_never_cross_between_person_and_term_rows() -> None:
    from dataclasses import replace

    from pipeline.process.glossary import reused_llm_match

    person = replace(
        _person_entry("scouts", "Scout Regiment", "스카우트 레지먼트"),
        provenance=Provenance.LLM_GENERATED,
        match_stage=MatchStage.TRANSLITERATION,
    )

    assert reused_llm_match("Scout Regiment", person, is_person=False) is None
    assert reused_llm_match("Scout Regiment", person, is_person=True).display_ko == "스카우트 레지먼트"


def test_a_kin_reference_uses_the_hand_corrected_spelling_of_the_base_name() -> None:
    reiner = _entity("reiner", "Reiner Braun")
    kin = [_entity("mother", "Reiner's mother", name_class=NAME_CLASS_KIN)]

    entries = compose_kin_entries(
        kin,
        [reiner, *kin],
        [_person_entry("reiner", "Reiner Braun", "라이너 브라운")],
        [],
        manual_displays={_cid("reiner"): "라이나 브라운"},
    )

    assert entries[0].display_ko == "라이나의 어머니"


def test_a_retired_form_inside_the_current_display_is_not_kept() -> None:
    """표기가 늘어난 경우(「리바이」→「리바이 아커만」) 옛 표기는 지금 표기 안에 있어 가려낼 수 없다."""
    grown = carry_retired(
        _person_entry("levi", "Levi Ackerman", "리바이 아커만"),
        _person_entry("levi", "Levi Ackerman", "리바이"),
    )
    assert grown.retired_display_ko == ()

    rule = RetiredNotation(
        retired_ko="리바이", surface_en="Levi", legit_en=(), current_ko="리바이 아커만"
    )
    llm = FixtureLlm(table={})
    cache = TranslationCache()
    cache.put("Levi fought.", "리바이 아커만은 싸웠다.")
    result = Localizer(llm, model="gemini-3.5-flash").localize_payload(
        {"text": "Levi fought."}, block=BLOCK_WORLD_MEMO, cache=cache, retired_notations=(rule,)
    )
    assert result.payload["text"] == "리바이 아커만은 싸웠다."  # 지금 표기 안의 옛 표기는 무시


def test_a_group_name_keeps_masking_a_surname_spelled_the_other_way() -> None:
    entities = [
        _entity("clan", "Ackerman clan", name_class=NAME_CLASS_GROUP),
        _entity("mikasa", "Mikasa Ackermann"),
        _entity("scouts", "Scout Regiment", name_class=NAME_CLASS_GROUP),
        _entity("colt", "Colt Grice"),
    ]

    rows = {r.name_key: r for r in build_policy(_ANIME, entity_names=entities, derive_facts=())}

    assert rows[_cid("clan")].masks_surfaces is True
    assert rows[_cid("scouts")].masks_surfaces is False  # 「Scout」와 「Colt」는 같은 이름이 아니다
