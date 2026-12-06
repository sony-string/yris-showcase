"""이름 정책의 줄거리 원문 축 — 로스터 전체 표기·용어 표면의 첫 등장 회차로 공개 회차를 내린다."""

from __future__ import annotations

import pytest
from pipeline.process.models import DeriveFact, EntityName, NamePolicyRow, NameSource
from pipeline.process.name_policy import (
    RosterName,
    build_policy,
    prose_first_seen,
    prose_single_name_first_seen,
    single_word_latin_names,
)

A = 3


def _registry(key: str, surface: str, reveal: int) -> NamePolicyRow:
    return NamePolicyRow(
        anime_id=A, name_key=key, surface=surface, reveal_start=reveal,
        source=NameSource.REGISTRY, auto_activated=False, surfaces=(surface,), masks_surfaces=True,
    )


def test_prose_first_seen_two_tokens_and_equivalents_only() -> None:
    prose = [(3, "pressing Eren for details of the Colossal Titan"), (61, "Zeke Jaeger smiles"),
             (5, "a beam of light"), (65, "General Calvi orders")]
    seen = prose_first_seen(
        ["Colossal Titan", "Zeke Yeager", "Beam", "General Calvi", "Eren Yeager"],
        prose, {"yeager": frozenset({"jaeger"})},
    )
    assert seen == {"colossaltitan": 3, "zekeyeager": 61, "generalcalvi": 65}


def test_prose_axis_lowers_display_only_when_strictly_earlier_and_not_alias() -> None:
    roster = [
        RosterName("초대형 거인", ("Colossus Titan",), (), None, ("Colossus Titan",)),
        RosterName("크리스타 렌즈", ("Krista Lenz",), ("히스토리아",), None, ("Krista Lenz",)),
    ]
    seen = prose_first_seen(["Colossal Titan", "Krista Lenz"],
                            [(3, "the Colossal Titan"), (5, "Krista Lenz helps")])
    rows = {r.name_key: r for r in build_policy(
        A, entity_names=[], derive_facts=[], roster_names=roster,
        term_reveals={"Colossal Titan": 4}, prose_reveals=seen,
    )}
    assert rows["초대형 거인"].reveal_start == 3
    assert rows["크리스타 렌즈"].reveal_start == 5
    # 별칭(본명)은 표시명의 줄거리 회차를 물려받지 않는다.
    assert rows["히스토리아"].reveal_start is None


def test_prose_tie_keeps_existing_basis() -> None:
    roster = [RosterName("미나", ("Mina Carolina",), (), None, ("Mina Carolina",))]
    names = [EntityName(entity_id="3:character:mina", anime_id=A, surface_en="Mina Carolina",
                        reveal_episode=3, is_person=True)]
    rows = build_policy(A, entity_names=names, derive_facts=[], roster_names=roster,
                        prose_reveals={"minacarolina": 3})
    roster_row = next(r for r in rows if r.name_key == "미나")
    assert roster_row.reveal_start == 3 and roster_row.reveal_basis == "link"


# ── 한 낱말 이름 꼴 축 ───────────────────────────────────────────────────
def test_single_name_after_a_title_opens_inside_a_longer_epithet() -> None:
    """「Knight Commander Igris the Bloodred」 — 앞 낱말이 칭호라 이름 꼴이다(나 혼자만 레벨업 11화)."""
    prose = [(11, "summons the Knight Commander Igris the Bloodred, who"), (9, "a knight appears")]
    assert prose_single_name_first_seen(["Igris"], prose) == {"igris": 11}


@pytest.mark.parametrize(
    ("surface", "text"),
    [
        ("Beam", "Beam arrives at the scene."),  # 문장 첫머리
        ("Beam", "the city. Beam arrives at the scene."),  # 문장 끝 부호 뒤
        ("Beam", "he shouts ‘Run.’ Beam arrives"),  # 끝 부호 + 닫는 홑따옴표 뒤
        ("Beam", "the devil attacks.[3] Beam arrives"),  # 끝 부호 + 각주 번호 뒤
        ("Beam", "he waits… Beam arrives"),  # 말줄임표 뒤
        ("Beam", "fires a Beam at him"),  # 관사 뒤
        ("Captive", "they free the Captive quickly"),
        ("Hope", "they start Operation Hope tonight"),  # 앞이 칭호 아닌 대문자 낱말
        ("Iron", "the Iron Knight attacks"),
        ("Iron", "while Iron Knight attacks"),  # 뒤에 대문자 낱말
        ("Ymir", "the Subjects of Ymir are"),  # 장소·단체 전치사 뒤
        ("Marley", "they sail from Marley to"),
        ("Igris", "a new Igris-class knight"),  # 하이픈 합성어
        ("Igris", "and so on\nIgris stands"),  # 줄 바뀐 문단 첫머리
        ("Igris", "Igris stands"),  # 앞 낱말 없음
        ("Igris", "while igris stands"),  # 소문자
    ],
    ids=[
        "sentence-initial", "after-period", "after-closing-single-quote", "after-citation",
        "after-ellipsis", "after-article", "the-captive", "operation-hope",
        "iron-knight-article", "followed-by-capital", "after-of", "after-from", "hyphen-compound",
        "paragraph-start", "text-start", "lowercase",
    ],
)
def test_single_name_non_name_shapes_do_not_open(surface: str, text: str) -> None:
    assert prose_single_name_first_seen([surface], [(1, text)]) == {}


def test_single_name_after_a_plural_possessive_or_a_mid_sentence_citation_still_opens() -> None:
    """닫는 홑따옴표·각주 번호만으로는 문장 끝이 아니다 — 앞에 끝 부호가 있을 때만 문장 첫머리로 본다."""
    assert prose_single_name_first_seen(["Tank"], [(4, "the hunters’ Tank advances")]) == {"tank": 4}
    assert prose_single_name_first_seen(["Beam"], [(2, "the devil[3] Beam arrives")]) == {"beam": 2}


def test_single_name_matches_the_impact_query_contexts() -> None:
    """운영 영향 조회가 잡은 첫 등장의 앞뒤 낱말(Igris 「Commander _ the」·Tank 「while _ advances」·Kaisel
    「name _」·Hana 「doll, _」·Fushi 「that _ didn't」)이 같은 회차를 낸다. 더 이른 회차의 이름 꼴 아닌
    등장(관사 뒤·문장 첫머리)은 회차를 앞당기지 않는다."""
    prose = [
        (5, "The Tank was empty. A Tank rolls on."),
        (11, "the Knight Commander Igris the Bloodred kneels"),
        (20, "the knights fall back while Tank advances alone"),
        (21, "he gives the dragon the name Kaisel."),
        (3, "Hana smiles."),
        (11, "holding the doll, Hana runs"),
        (7, "she says that Fushi didn't come"),
    ]
    seen = prose_single_name_first_seen(["Igris", "Tank", "Kaisel", "Hana", "Fushi"], prose)
    assert seen == {"igris": 11, "tank": 20, "kaisel": 21, "hana": 11, "fushi": 7}


def test_single_name_axis_targets_rows_whose_latin_notations_are_all_one_word() -> None:
    """안전장치는 한국어 띄어쓰기가 아니라 선언 라틴 표기다 — 여러 낱말 라틴 표기가 하나라도 있으면 이름만
    불렸을 때 전체 이름 표면이 함께 열린다."""
    assert single_word_latin_names(RosterName("이그리트", ("이그리트", "Igris"), (), None, ("Igris",))) == (
        "Igris",
    )
    # 한국어 표시명은 붙어 있어도 라틴 표기가 여러 낱말이면 대상이 아니다(한국 원작 성명·합성 표기).
    assert single_word_latin_names(RosterName("성진아", ("성진아", "Jinah Sung", "Jinah"))) == ()
    assert single_word_latin_names(RosterName("리바이", ("리바이", "Levi", "Levi Ackerman"))) == ()
    assert single_word_latin_names(RosterName("고건희/고토 키요미", ("고건희/고토 키요미",))) == ()
    assert single_word_latin_names(RosterName("왕", ("왕", "King"))) == ()


def test_single_name_axis_lowers_only_the_display_row_of_an_eligible_entry() -> None:
    roster = [
        RosterName("이그리트", ("이그리트", "Igris"), ("Bloodred",), None, ("Igris",)),
        RosterName("리바이 아커만", ("리바이 아커만", "Levi", "Levi Ackerman"), (), None, ("Levi",)),
        RosterName("탱크", ("탱크", "Tank"), (), None, ("Tank",)),
    ]
    rows = {r.name_key: r for r in build_policy(
        A, entity_names=[], derive_facts=[], roster_names=roster,
        term_reveals={"Iron": 2},
        single_name_reveals={"igris": 11, "bloodred": 2, "levi": 4, "tank": 20, "iron": 1},
    )}
    assert (rows["이그리트"].reveal_start, rows["이그리트"].reveal_basis) == (11, "link")
    assert rows["Bloodred"].reveal_start is None  # 별칭 행은 물려받지 않는다
    assert rows["리바이 아커만"].reveal_start is None  # 여러 낱말 라틴 표기가 있는 행
    assert rows["탱크"].reveal_start == 20
    assert "Iron" not in rows  # 용어 표면은 행이 되지 않는다


def test_single_name_axis_only_lowers_and_keeps_an_earlier_subtitle_basis() -> None:
    roster = [
        RosterName("카이셀", ("카이셀", "Kaisel"), (), None, ("Kaisel",)),
        RosterName("이그리트", ("이그리트", "Igris"), (), None, ("Igris",)),
    ]
    facts = [
        DeriveFact(anime_id=A, episode=3, surface="Kaisel"),
        DeriveFact(anime_id=A, episode=15, surface="Igris"),
    ]
    rows = {r.name_key: r for r in build_policy(
        A, entity_names=[], derive_facts=facts, roster_names=roster,
        single_name_reveals={"kaisel": 21, "igris": 11},
    )}
    assert (rows["카이셀"].reveal_start, rows["카이셀"].reveal_basis) == (3, "subtitle")
    assert (rows["이그리트"].reveal_start, rows["이그리트"].reveal_basis) == (11, "link")


def test_prose_all_caps_first_seen_counts_only_the_exact_upper_case_form() -> None:
    from pipeline.process.name_policy import prose_all_caps_first_seen

    prose = [
        (2, "THE ORDER OF KNIGHTS is a heading."),  # 대문자 연속열 — 제목 표기
        (3, "He disobeys the order."),
        (4, "Order is restored at the shop."),
        (5, "Taro once belonged to ORDER before he retired."),
        (6, "ORDER's agents arrive."),
    ]
    seen = prose_all_caps_first_seen(["ORDER", "Order", "Taro", "JCC"], prose)

    assert seen == {"ORDER": 5}


def test_build_policy_lowers_a_subtitle_row_to_the_all_caps_prose_episode() -> None:
    from tests.support.process_builders import make_derive_fact

    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[make_derive_fact("ORDER", 8)],
        caps_reveals={"ORDER": 5},
    )

    (row,) = rows
    assert (row.reveal_start, row.source, row.reveal_basis) == (5, NameSource.SUBTITLE, "link")


def test_build_policy_keeps_the_subtitle_episode_when_the_caps_axis_is_not_earlier() -> None:
    from tests.support.process_builders import make_derive_fact

    for caps in ({"ORDER": 9}, {"ORDER": 8}, {}):
        (row,) = build_policy(
            42, entity_names=[], derive_facts=[make_derive_fact("ORDER", 8)], caps_reveals=caps
        )
        assert (row.reveal_start, row.reveal_basis) == (8, "subtitle")


def test_build_policy_lowers_a_one_word_all_caps_roster_row() -> None:
    roster = [RosterName("오더", ("ORDER",), (), None, ("ORDER",))]

    (row,) = build_policy(A, entity_names=[], derive_facts=[], roster_names=roster, caps_reveals={"ORDER": 5})

    assert row.reveal_start == 5


def test_all_caps_evidence_does_not_open_a_differently_cased_roster_name() -> None:
    """단체 「ROSE」의 대문자 등장은 같은 철자의 인물 「Rose」 행 근거가 아니다(키는 대문자 원형)."""
    from pipeline.process.name_policy import prose_all_caps_first_seen

    roster = [
        RosterName("로즈 기관", ("ROSE",), (), None, ("ROSE",)),
        RosterName("로즈", ("Rose",), (), None, ("Rose",)),
    ]
    prose = [(3, "The agents of ROSE storm the lab."), (20, "Later, Mira meets Rose at the station.")]
    caps = prose_all_caps_first_seen([s for r in roster for s in single_word_latin_names(r)], prose)

    rows = {r.name_key: r for r in build_policy(A, entity_names=[], derive_facts=[], roster_names=roster,
                                                caps_reveals=caps)}

    assert caps == {"ROSE": 3}
    assert rows["로즈 기관"].reveal_start == 3
    assert rows["로즈"].reveal_start is None


def test_all_caps_axis_skips_title_words_and_caps_runs_across_a_line_break() -> None:
    from pipeline.process.name_policy import all_caps_names, prose_all_caps_first_seen

    assert all_caps_names(["KING", "ORDER", "HQ"]) == ("ORDER",)
    prose = [
        (2, "BREAKING\nORDER is formed."),  # 앞 줄 끝 낱말은 다음 줄 머리의 이웃이 아니다
        (3, "Agents of ORDER2 wait."),  # 숫자가 붙으면 다른 낱말이다
    ]
    assert prose_all_caps_first_seen(["ORDER"], prose) == {"ORDER": 2}
    assert prose_all_caps_first_seen(["ORDER"], [(4, "THE ORDER arrives")]) == {}
