"""인물 매칭의 철자 변형·로마자 부분명, 파생 표기의 정본 수렴.

진격의 거인 38~94 프로드 산출 감사에서 나온 두 결함의 회귀 테스트다: 위키 병기와 추출 표면의 철자
체계 차이로 주연이 LLM 음차로 떨어진 것, 전투 표기가 용어 행과 띄어쓰기만 다른 적기로 등재돼 정본
충돌 신호 125건이 된 것.
"""

from __future__ import annotations

from pipeline.process.glossary import (
    CastTokenCensus,
    converge_derived_displays,
    match_person,
)
from pipeline.process.models import GlossaryEntry, MatchStage, Provenance
from pipeline.process.ports import RosterEntry

from tests.support.process_builders import FakeGlossaryLlm

_ROSTER = (
    RosterEntry(display_ko="미카사 아커만", original_readings=("Mikasa Ackerman",)),
    RosterEntry(display_ko="리바이 아커만", original_readings=("Levi Ackerman",)),
    RosterEntry(display_ko="한지 조에", original_readings=("Hanji Zoe",)),
    RosterEntry(display_ko="장 키르슈타인", original_readings=("Jean Kirstein",)),
    RosterEntry(display_ko="엘런 예거", original_readings=("Eren Yeager", "Eren Jäger")),
    RosterEntry(display_ko="지크 예거", original_readings=("Zeke Yeager",)),
    RosterEntry(display_ko="히스토리아 레이스"),
    RosterEntry(display_ko="유미르"),
)


def _census(*names: str) -> CastTokenCensus:
    from pipeline.cast import CastMember
    from pipeline.process.glossary import cast_token_census

    return cast_token_census([CastMember(f"c:{i}", name, "MAIN") for i, name in enumerate(names)])


# 출연 목록 — 철자 변형 규칙은 목록이 있을 때만 근사 토큰을 받는다(닻이 가족 성인지 판정할 근거).
_CENSUS = _census(
    "Mikasa Ackerman", "Levi Ackerman", "Hange Zoë", "Jean Kirstein", "Eren Yeager", "Zeke Yeager"
)


def _match(surface: str, roster=_ROSTER, census=_CENSUS):
    return match_person(surface, roster, FakeGlossaryLlm(), llm_allowed=False, cast_tokens=census)


# ── 병기 전체 이름의 철자 변형 ──────────────────────────────────────


def test_full_name_spelling_variant_resolves_without_the_llm() -> None:
    """추출 표면과 위키 병기의 철자 체계 차이(Ackermann/Ackerman·Kirschtein/Kirstein)는 결정적으로 잇는다."""
    for surface, expected in (
        ("Mikasa Ackermann", "미카사 아커만"),
        ("Jean Kirschtein", "장 키르슈타인"),
    ):
        match = _match(surface)
        assert (match.display_ko, match.provenance, match.match_stage) == (
            expected,
            Provenance.EXACT_MATCH,
            MatchStage.FUZZY,
        )


def test_diacritics_fold_before_the_token_comparison() -> None:
    """「Günther」↔「Gunther」·「Eren Jaeger」↔「Eren Jäger」 — 분음 부호 하나로 갈리지 않는다."""
    roster = (*_ROSTER, RosterEntry(display_ko="군터 슐츠", original_readings=("Günther Schultz",)))
    assert _match("Gunther Schultz", roster).display_ko == "군터 슐츠"
    assert _match("Eren Jaeger").display_ko == "엘런 예거"


def test_variant_near_token_is_strict_and_keeps_the_initial() -> None:
    """형제 이름은 한두 글자만 다를 수 있다 — 첫 글자가 다르면 변형이 아니고, 5자 이하는 한 글자까지다.

    「Yuichirou Tokitou」가 로스터의 「Muichirou Tokitou」로 붙으면 쌍둥이 형의 표기가 정본이 된다.
    「Hange/Hanji」(두 글자 차이, 5자)도 여기서는 붙지 않는다 — 검수 큐로 가는 편이 안전하다."""
    roster = (RosterEntry(display_ko="토키토 무이치로", original_readings=("Muichirou Tokitou",)),)
    assert _match("Yuichirou Tokitou", roster).display_ko is None
    assert _match("Hange Zoë").display_ko is None


def test_variant_match_needs_an_exact_anchor_token_and_a_unique_entry() -> None:
    """닻 토큰(정확 일치) 없이 전부 근사면 타인이고, 두 엔트리에 걸리면 애매다 — 어느 쪽도 승급 없음."""
    # 「Ackermann」은 미카사·리바이 둘 다에 근사하지만 「Kenny」가 어느 이름과도 안 맞는다.
    assert _match("Kenny Ackermann").display_ko is None
    # 「Marlew」는 두 형제 이름 모두와 한 글자 차이다 — 후보가 둘이면 고르지 않는다.
    siblings = (
        RosterEntry(display_ko="마를로 샌드", original_readings=("Marlow Sand",)),
        RosterEntry(display_ko="마를라 샌드", original_readings=("Marlaw Sand",)),
    )
    assert _match("Marlew Sand", siblings).display_ko is None


def test_single_token_surface_never_uses_edit_distance() -> None:
    """짧은 단일 토큰의 근사는 타인이다 — 「Lena」는 「Levi」의 변형이 아니다(부분명 정확 일치만)."""
    match = _match("Lena")
    assert match.display_ko is None
    assert match.match_stage is MatchStage.TRANSLITERATION


# ── 병기 없는 표시명의 로마자 부분명·채움 모음 ─────────────────────────


def test_romanized_partial_needs_a_name_shaped_display() -> None:
    """성우 표기가 붙거나(「- CV …」) 이명형(「단두대의 아우라」)인 표시명은 결정적 승급 재료가 아니다."""
    roster = (
        RosterEntry(display_ko="칸자키 아오이 - CV 에하라 유리"),
        RosterEntry(display_ko="단두대의 아우라"),
    )
    assert _match("Aoi", roster).display_ko is None
    assert _match("Aura", roster).match_stage is not MatchStage.EXACT_KEY


def test_readings_less_display_matches_by_romanized_token_and_filler_free_ratio() -> None:
    """「히스토리아 레이스」는 병기가 없다 — 첫 이름은 로마자 토큰으로, 전체 이름은 ㅡ를 뗀 유사도로."""
    for surface, display in (("Historia", "히스토리아"), ("Historia Reiss", "히스토리아 레이스")):
        census = CastTokenCensus(shared=frozenset({"ackerman"}), known=frozenset({"historia", "reiss"}))
        match = match_person(surface, _ROSTER, FakeGlossaryLlm(), llm_allowed=False, cast_tokens=census)
        # 표기는 표면이 부른 만큼이고(이름만 부르면 이름 토막), 로스터 연결은 전체 이름으로 남는다.
        assert (match.display_ko, match.match_stage) == (display, MatchStage.FUZZY)
        assert match.roster_display == "히스토리아 레이스"
    # 성만으로는 안 붙는다 — 로마자화(`reis`)가 원어(`Reiss`)와 정확히 같지 않고 유사도도 문턱 아래.
    assert _match("Reiss").display_ko is None


def test_bare_surname_and_title_or_pair_displays_do_not_promote() -> None:
    """한 토큰짜리 표면은 출연 목록이 그 토큰을 한 사람의 이름으로 알 때만 붙고(장모음 접기로 판정),
    칭호·무리·두 사람 묶음 표시명은 이름이 아니다.

    교차 작품 판정에서 걸린 꼴이다 — 「Ikari」→이카리 신지(겐도도 이카리), 「Kano」→카노 사쿠라(언니
    Sumire Kanou), 「Soichiro」→성우 호시 소이치로(목록 인물 이름 아님), 「Granat」→그라나트 백작,
    「Bin」→빈 형제, 「Kiki」→카카와 키키. 출연 목록을 모르면 한 토큰은 승급하지 않는다."""
    from pipeline.cast import CastMember
    from pipeline.process.glossary import cast_token_census

    roster = (
        RosterEntry(display_ko="이카리 신지"),
        RosterEntry(display_ko="후시구로 메구미"),
        RosterEntry(display_ko="카노 사쿠라"),
        RosterEntry(display_ko="호시 소이치로"),
        RosterEntry(display_ko="그라나트 백작"),
        RosterEntry(display_ko="빈 형제"),
        RosterEntry(display_ko="카카와 키키"),
    )
    cast = [
        CastMember("c:shinji", "Shinji Ikari", "MAIN"),
        CastMember("c:gendo", "Gendou Ikari", "SUPPORTING"),
        CastMember("c:megumi", "Megumi Fushiguro", "MAIN"),
        CastMember("c:dad", "Megumi no Chichi", "BACKGROUND"),
        CastMember("c:sakura", "Sakura Kanou", "SUPPORTING"),
        CastMember("c:sumire", "Sumire Kanou", "SUPPORTING"),
        CastMember("c:tanjiro", "Tanjirou Kamado", "MAIN", ("Soichiro",)),
    ]
    census = cast_token_census(cast)
    assert census.shared == frozenset({"ikari", "kano"})

    def match(surface, tokens=census):
        return match_person(surface, roster, FakeGlossaryLlm(), llm_allowed=False, cast_tokens=tokens)

    assert match("Ikari").display_ko is None
    assert match("Kano").display_ko is None
    assert match("Soichiro").display_ko is None
    assert match("Megumi").display_ko == "메구미"  # 이름만 불렀다 — 성-이름 순 표기에서 이름 토막
    assert match("Megumi", tokens=None).display_ko is None
    assert match("Granat").display_ko is None
    assert match("Bin").display_ko is None
    assert match("Kiki").display_ko is None
    three = (RosterEntry(display_ko="시무라 켄"),)
    ken = match_person("Ken", three, FakeGlossaryLlm(), llm_allowed=False, cast_tokens=census)
    assert ken.display_ko is None


def test_variant_rule_does_not_pick_a_relative_by_a_family_name_anchor() -> None:
    """닻이 가족 성뿐이면 이름 자리 근사가 형제·부모를 가른다 — 병기 있는 아들로 아버지를 덮지 않는다.

    실측 재현: 로스터가 탄지로만 병기(「Tanjiro Kamado」)를 싣고 아버지 탄쥬로는 병기 없이 실으면,
    「Tanjuro Kamado」가 아들 표기로 붙었다. 병기 없는 행이 퍼지 임계를 넘기면 그 행도 후보다."""
    from pipeline.cast import CastMember
    from pipeline.process.glossary import cast_token_census

    roster = (
        RosterEntry(display_ko="카마도 탄지로", original_readings=("Tanjiro Kamado",)),
        RosterEntry(display_ko="카마도 탄쥬로"),
    )
    census = cast_token_census(
        [CastMember("c:t", "Tanjirou Kamado", "MAIN"), CastMember("c:f", "Tanjurou Kamado", "SUPPORTING")]
    )
    got = match_person("Tanjuro Kamado", roster, FakeGlossaryLlm(), llm_allowed=False, cast_tokens=census)
    assert got.display_ko != "카마도 탄지로"
    # 성이 가족 공유가 아니면(미카사) 종전대로 철자 변형으로 붙는다.
    assert _match("Mikasa Ackermann").display_ko == "미카사 아커만"


def test_without_a_cast_list_the_variant_rule_takes_no_approximate_token() -> None:
    """출연 목록이 없으면 닻이 가족 성인지 알 수 없다 — 근사 토큰이 낀 변형은 받지 않는다(목록이 있을 때의
    가족 가드가 꺼진 채 아들 표기가 아버지에게 붙는 경로). 토큰이 전부 정확히 같은 어순 변형은 받는다."""
    roster = (RosterEntry(display_ko="카마도 탄지로", original_readings=("Tanjiro Kamado",)),)
    assert _match("Tanjuro Kamado", roster, census=None).display_ko is None
    assert _match("Kamado Tanjiro", roster, census=None).display_ko == "카마도 탄지로"


def test_a_reordered_surface_with_every_token_exact_is_the_same_person() -> None:
    """어순만 다른 표면(「Yeager Eren」)은 근사 토큰이 없어 가족 가드 대상이 아니다 — 닻이 전부 가족
    공유 토큰(Eren 두 명·Yeager 여럿)이어도 같은 사람이다."""
    census = _census("Eren Yeager", "Eren Kruger", "Grisha Yeager", "Carla Yeager")
    assert _match("Yeager Eren", census=census).display_ko == "엘런 예거"
    # 근사 토큰이 끼면 종전대로 막힌다(「Kruger」 쪽 인물이 로스터에 없어도).
    assert _match("Yeager Eran", census=census).display_ko is None


def test_uppercase_ligatures_fold_at_the_start_of_a_name() -> None:
    """접기 표는 소문자 합자만 안다 — 소문자화가 먼저여야 이름 첫 글자의 「Æ」·「Ø」가 토큰을 끊지 않는다."""
    from pipeline.cast import match_slug
    from pipeline.process.glossary import _name_token_list

    assert _name_token_list("Æthelwulf") == ("aethelwulf",)
    assert _name_token_list("BJØRN Ironside") == ("bjorn", "ironside")
    assert match_slug("Æthelred II") == "aethelred-ii"


def test_only_final_less_eu_syllables_are_filler() -> None:
    """「은」의 eu는 채움 모음이 아니다 — 전부 지우면 「이다은」이 idan이 되어 「Aidan」에 붙었다."""
    roster = (RosterEntry(display_ko="이다은"), RosterEntry(display_ko="히스토리아 레이스"))
    assert _match("Aidan", roster).display_ko is None
    assert _match("Historia Reiss", roster).display_ko == "히스토리아 레이스"


def _term_row(entity_id: str, surface_en: str, display_ko: str, provenance=Provenance.LLM_GENERATED):
    return GlossaryEntry(
        entity_id=entity_id,
        anime_id=3,
        surface_en=surface_en,
        is_person=False,
        provenance=provenance,
        match_stage=MatchStage.SEMANTIC,
        exposure_count=4,
        display_ko=display_ko,
    )


# ── 파생 표기의 정본 수렴 ────────────────────────────────────────────


def test_converge_derived_displays_folds_the_spacing_variant_into_the_term_canon() -> None:
    """전투 표기 속 「시간시나구」는 용어 행 「시간시나 구」의 변형이다 — 정본 수렴, 사람 권위 행은 불변."""
    battle = _term_row("3:battle:shiganshina", "Battle of Shiganshina", "시간시나구 공방전")
    district = _term_row("3:term:shiganshinadistrict", "Shiganshina District", "시간시나 구")
    manual = _term_row(
        "3:battle:shiganshina-2", "Second Battle of Shiganshina", "시간시나구 결전", Provenance.MANUAL
    )
    person = GlossaryEntry(
        entity_id="3:character:eren",
        anime_id=3,
        surface_en="Eren",
        is_person=True,
        provenance=Provenance.LLM_GENERATED,
        match_stage=MatchStage.TRANSLITERATION,
        exposure_count=9,
        display_ko="엘런 시간시나구",
    )
    canon = {e.surface_en: e.display_ko for e in (battle, district, manual, person)}
    converged = converge_derived_displays([battle, district, manual, person], canon)
    assert [e.display_ko for e in converged] == [
        "시간시나 구 공방전",
        "시간시나 구",
        "시간시나구 결전",
        "엘런 시간시나구",
    ]
    assert converge_derived_displays([battle], {}) == [battle]


def test_a_derived_term_is_not_pulled_back_by_its_own_old_display() -> None:
    """「Eldia → 에르디아」 교정 뒤 「엘디아인」이 「에르디아인」으로 고쳐졌다가 음차 골격이 같은 자기 표기로
    되돌아갔다(실측) — 행 자기 표기는 그 행의 정본이 될 수 없다."""
    eldian = _term_row("3:term:eldian", "Eldian", "엘디아인")
    eldia = _term_row("3:term:eldia", "Eldia", "에르디아", Provenance.MANUAL)
    canon = {"Eldia": "에르디아", "Eldian": "엘디아인"}

    converged = converge_derived_displays([eldian, eldia], canon)

    assert [e.display_ko for e in converged] == ["에르디아인", "에르디아"]


def test_self_exclusion_keeps_homophone_ambiguity_and_human_canons() -> None:
    """자기 표기를 빼되, 동음이표기로 애매한 두 기계 행은 서로 바뀌지 않고 같은 원어의 사람 값은 이긴다."""
    first = _term_row("3:term:a", "Shiganshina District", "시간시나 구")
    second = _term_row("3:term:b", "Shiganshina Ward", "시간시나구")
    canon = {"Shiganshina District": "시간시나 구", "Shiganshina Ward": "시간시나구"}
    assert [e.display_ko for e in converge_derived_displays([first, second], canon)] == [
        "시간시나 구",
        "시간시나구",
    ]

    # 같은 원어의 정본이 사람 값이면(지도 값 ≠ 이 행 표기) 빼지 않는다 — 기계 행이 그 값으로 모인다.
    machine = _term_row("3:term:shiganshina-ward", "Shiganshina Ward", "시간시나구")
    human_canon = {"Shiganshina Ward": "시간시나 구"}
    assert converge_derived_displays([machine], human_canon)[0].display_ko == "시간시나 구"


def test_article_led_surfaces_take_no_approximate_match() -> None:
    """「the King」·「the Founder」은 이름이 아니라 지칭이다 — 부분명이 「the First King Fritz」에 걸려
    「초대 프리츠 왕」이 검수 없이 KO 본문 전체에 강제됐다(실측). 정확 키는 그대로 받고, 관사 없는
    이름의 부분명(「King Fritz」)도 종전대로다."""
    roster = (
        *_ROSTER,
        RosterEntry(display_ko="초대 프리츠 왕", original_readings=("the First King Fritz",)),
        RosterEntry(display_ko="시조 유미르", original_readings=("Founder Ymir",)),
    )
    for surface in ("the King", "the Founder", "the First King"):
        assert _match(surface, roster).display_ko is None
    assert _match("the First King Fritz", roster).display_ko == "초대 프리츠 왕"
    assert _match("King Fritz", roster).display_ko == "초대 프리츠 왕"
    theo = (RosterEntry(display_ko="테오 마가트", original_readings=("Theo Magath",)),)
    assert _match("Theo Magath", theo).display_ko == "테오 마가트"  # 「the」로 시작하는 이름이 아니다
