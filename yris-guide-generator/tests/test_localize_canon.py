"""한국어 현지화 정본 규율 — 음차 골격·정본 강제 치환·미수렴 신호·게시 문체 검사(전부 결정적)."""

from __future__ import annotations

from pipeline.materialize.localize_canon import (
    build_canon_index,
    canon_signal_lines,
    canonicalize_text,
    derived_canon_conflicts,
    polite_endings,
    strip_trailing_particle,
    style_violations,
    term_canon_misses,
    transliteration_skeleton,
)
from pipeline.materialize.models import GlossaryRow


def _row(entity_id: str, surface_en: str, display_ko: str | None) -> GlossaryRow:
    return GlossaryRow(
        entity_id=entity_id, anime_id=21, lang="ko", surface_en=surface_en, display_ko=display_ko
    )


_HELMEPPO = _row("21:character:helmeppo", "Helmeppo", "헤르메포")
_SHELLS_TOWN = _row("21:term:shellstown", "Shells Town", "셸즈 타운")
_PISTOL = _row("21:ability:gomu-gomu-no-pistol", "Gomu Gomu no Pistol", "고무고무 피스톨")
_BATTLE = _row("21:battle:skirmish", "Skirmish at Shells Town", "쉘즈 타운 해군 기지에서의 충돌")
_NAMI = _row("21:character:nami", "Nami", "나미")


def test_transliteration_skeleton_merges_known_spelling_variants():
    """같은 이름의 다른 적기는 같은 골격이어야 정본으로 이어진다(받침↔채움 모음·ㅖ↔ㅞ)."""
    assert transliteration_skeleton("헬메포") == transliteration_skeleton("헤르메포")
    assert transliteration_skeleton("쉘즈 타운") == transliteration_skeleton("셸즈 타운")
    assert transliteration_skeleton("셸즈타운") == transliteration_skeleton("셸즈 타운")
    assert transliteration_skeleton("아르비다") == transliteration_skeleton("알비다")


def test_transliteration_skeleton_keeps_unrelated_words_apart():
    """모음을 남기는 것이 요점 — 자음만 세는 골격은 '먹은'을 '모건'으로 만든다."""
    assert transliteration_skeleton("먹은") != transliteration_skeleton("모건")
    assert transliteration_skeleton("너무") != transliteration_skeleton("나미")
    assert transliteration_skeleton("고무고무 총") != transliteration_skeleton("고무고무 피스톨")


def test_canon_index_denies_substitution_rights_to_short_canons():
    """두 글자 정본은 일상어와 부딪힌다('남이'↔'나미') — 자격을 빼는 쪽이 실패 방향이다."""
    index = build_canon_index([_NAMI, _HELMEPPO])
    assert "나미" not in index.canons
    assert "헤르메포" in index.canons
    assert canonicalize_text("남이 한 일이다.", index) == ("남이 한 일이다.", ())


def test_canon_index_reports_colliding_canons_as_ambiguous_instead_of_picking_one():
    """골격이 같은 정본이 둘이면 어느 쪽으로 모을지 코드가 정할 수 없다 — 조용히 고르지 않는다."""
    twin = _row("21:character:helmefo", "Helmefo", "헬메포")
    index = build_canon_index([_HELMEPPO, twin])
    assert index.ambiguous == ("헤르메포", "헬메포")
    assert index.canons == ()
    assert canonicalize_text("조로가 헬메포와 싸웠다.", index) == ("조로가 헬메포와 싸웠다.", ())


def test_canonicalize_text_converges_variant_spelling_to_registered_form():
    """실측 결함 — 같은 행 안에서 본문 '헬메포' / 제목 '헤르메포'로 갈렸다."""
    index = build_canon_index([_HELMEPPO])
    assert canonicalize_text("조로와 헬메포의 대치", index) == ("조로와 헤르메포의 대치", ("헬메포",))


def test_canonicalize_text_preserves_korean_particle_after_the_name():
    """이름 뒤 조사는 그대로 남는다 — 후보 창이 조사를 먹으면 골격이 어긋나 떨어진다."""
    index = build_canon_index([_HELMEPPO])
    converged, fixed = canonicalize_text("헬메포가 왔다.", index)
    assert converged == "헤르메포가 왔다."
    assert fixed == ("헬메포",)


def test_canonicalize_text_leaves_latin_residue_attached_to_the_name():
    """복수형 잔재(라틴 접미)가 붙어도 이름만 정본이 된다 — 잔재를 삼키면 치환 단위가 흔들린다."""
    index = build_canon_index([_HELMEPPO])
    assert canonicalize_text("헬메포s", index)[0] == "헤르메포s"


def test_canonicalize_text_ignores_candidates_inside_a_word():
    """후보는 어절 시작에서만 뜬다 — 어절 내부 부분치환은 프로즈를 가른다."""
    index = build_canon_index([_HELMEPPO])
    assert canonicalize_text("가헬메포", index) == ("가헬메포", ())


def test_canonicalize_text_converges_derived_item_strings():
    """전투명처럼 구성 요소를 품은 파생 문자열도 프로즈에서는 정본으로 수렴한다."""
    index = build_canon_index([_SHELLS_TOWN])
    converged, fixed = canonicalize_text("쉘즈 타운 해군 기지 소동", index)
    assert converged == "셸즈 타운 해군 기지 소동"
    assert fixed == ("쉘즈 타운",)


def test_canonicalize_text_yields_to_the_resolved_display_name():
    """이름의 권위는 resolve다 — 프로즈만 글로서리 쪽으로 옮기면 인물 카드와 본문이 어긋난다."""
    index = build_canon_index([_HELMEPPO])
    assert canonicalize_text("헬메포가 왔다.", index, protected=frozenset({"헬메포"})) == (
        "헬메포가 왔다.",
        (),
    )


def test_canonicalize_text_leaves_already_canonical_text_untouched():
    """정본 그대로면 손대지 않는다(멱등) — 치환 기록도 남지 않는다."""
    index = build_canon_index([_HELMEPPO, _SHELLS_TOWN])
    assert canonicalize_text("헤르메포는 셸즈 타운에 있다.", index) == (
        "헤르메포는 셸즈 타운에 있다.",
        (),
    )


def test_term_canon_misses_reports_terms_that_did_not_converge():
    """골격이 갈리는 표기(의미역↔음차)는 결정적으로 이을 수 없다 — 고치지 말고 신호로 남긴다."""
    index = build_canon_index([_PISTOL])
    missed = term_canon_misses("Luffy used Gomu Gomu no Pistol.", "루피는 고무고무 총을 썼다.", index)
    assert missed == (("Gomu Gomu no Pistol", "고무고무 피스톨"),)


def test_term_canon_misses_requires_a_word_boundary_not_a_substring_hit():
    """「Jujutsu Tech」가 「Jujutsu Technical School」 안쪽에 걸리면 안 된다 — 정식 명칭을 정확히
    옮긴 뷰가 미수렴으로 기록되던 자리(어절 경계 판정). 약칭이 홀로 선 자리는 종전대로 잡는다."""
    index = build_canon_index([_row("t-jujutsu-tech", "Jujutsu Tech", "주술고전")])

    inside = term_canon_misses(
        "Tokyo Metropolitan Jujutsu Technical School", "도쿄 도립 주술 고등전문학교", index
    )
    assert inside == ()

    standalone = term_canon_misses("Jujutsu Tech is strict.", "주술 학교는 엄격하다.", index)
    assert standalone == (("Jujutsu Tech", "주술고전"),)


def test_term_canon_misses_separates_missing_canon_from_unfollowed_canon():
    """정본이 없는 것과 정본을 안 따른 것은 검수자가 손대는 곳이 다르다."""
    index = build_canon_index([_row("21:term:redline", "Red Line", None)])
    assert term_canon_misses("They crossed the Red Line.", "그들은 레드라인을 넘었다.", index) == (
        ("Red Line", ""),
    )


def test_term_canon_misses_silent_when_the_registered_form_is_present():
    """정본이 실렸으면 신호가 없다 — 조사가 붙어도 정본 문자열은 그대로 들어 있다."""
    index = build_canon_index([_HELMEPPO])
    assert term_canon_misses("Helmeppo arrived.", "헤르메포가 도착했다.", index) == ()


def test_term_canon_misses_stay_quiet_for_masked_names():
    """마스킹된 이름은 원문이 이미 토큰이라 등재 원어가 없다 — 과검출이 원리적으로 없다."""
    index = build_canon_index([_HELMEPPO])
    assert term_canon_misses("[???] arrived.", "[???]가 도착했다.", index) == ()


def test_derived_canon_conflicts_report_registry_internal_contradiction():
    """글로서리 자체가 어긋난 경우 — 파생 등재가 구성 요소의 정본을 안 따랐다. 고치지 않고 낸다."""
    index = build_canon_index([_SHELLS_TOWN, _BATTLE])
    assert derived_canon_conflicts(index) == (
        ("쉘즈 타운 해군 기지에서의 충돌", "셸즈 타운 해군 기지에서의 충돌"),
    )


def test_derived_canon_conflicts_empty_when_registry_is_self_consistent():
    """정본끼리 어긋나지 않으면 낼 것이 없다."""
    index = build_canon_index([_SHELLS_TOWN, _HELMEPPO, _PISTOL])
    assert derived_canon_conflicts(index) == ()


def test_polite_endings_detect_formal_polite_sentence_endings():
    """실측 위반 문장 — '-습니다/-합니다'가 평서체 문단 사이에 섞였다."""
    assert polite_endings("모건이 독재적으로 지배하고 있습니다.") == ("습니다",)
    assert polite_endings("이후 알비다를 패배시키고, 탈출합니다.") == ("합니다",)
    assert polite_endings("그것이 사실입니까?") == ("입니까",)


def test_polite_endings_detect_casual_polite_sentence_endings():
    """해요체도 존댓말이다 — 앞 음절이 받침 없는 ㅏㅐㅓㅔ 계열일 때 결정적으로 잡힌다."""
    assert polite_endings("여기서 기다리세요.") == ("세요",)
    assert polite_endings("그건 배가 아니에요.") == ("에요",)


def test_polite_endings_ignore_plain_declarative_style():
    """확정 문체는 평서체 '-다' — 위반이 없으면 빈 튜플이다."""
    assert polite_endings("루피는 바다로 나선다.") == ()
    assert polite_endings("셸즈 타운은 해군 기지가 있는 마을이다.") == ()


def test_polite_endings_ignore_plain_verbs_that_merely_end_in_nida():
    """'다니다'의 '니다'는 앞 음절에 ㅂ 받침이 없다 — 격식체 검출은 오검출이 원리적으로 없다."""
    assert polite_endings("그는 학교에 다니다.") == ()


def test_polite_endings_ignore_nouns_that_are_not_at_a_sentence_end():
    """종결 위치만 본다 — 문장 중간의 같은 글자를 세면 제목·인용이 통째로 걸린다."""
    assert polite_endings("주요 인물은 셋이다.") == ()
    assert polite_endings("중요합니다만 근거가 없다.") == ()


def test_style_violations_walk_every_string_leaf_of_the_payload():
    """게시 문면의 문체는 그 문자열이 어디서 왔는지와 무관하게 한 덩어리로 읽힌다."""
    payload = {
        "synopsisText": "모건이 지배하고 있습니다.",
        "items": [{"description": "루피가 출항한다."}, {"description": "그리고 도착합니다."}],
    }
    assert style_violations(payload) == ("습니다", "합니다")


def test_canon_signal_lines_render_all_three_failure_kinds_deterministically():
    """검수자가 읽을 한 줄 — 미수렴·정본 미확보·복수 후보가 같은 입력이면 같은 순서로 선다."""
    lines = canon_signal_lines(
        [("Gomu Gomu no Pistol", "고무고무 피스톨"), ("Red Line", "")], ["헤르메포", "헬메포"]
    )
    assert lines == (
        "미수렴 Gomu Gomu no Pistol → 고무고무 피스톨",
        "정본 미확보 Red Line",
        "복수 후보 헤르메포",
        "복수 후보 헬메포",
    )


def test_substitution_refits_the_following_particle_to_the_new_final():
    """치환으로 끝 받침이 달라지면 바로 뒤 조사를 새 받침에 맞춘다(으로/로는 ㄹ 받침 예외).

    실측: 표기 개명·정본 치환 뒤 조사가 옛 단어 기준으로 남아 조사 전량 수동 교정이 필요했다.
    """
    index = build_canon_index([_row("42:character:helmeppo", "Helmeppo", "헬메포")])
    fixed, hits = canonicalize_text("헤르메포가 왔다. 헤르메포는 떠났다.", index)
    assert hits == ("헤르메포",)
    assert fixed == "헬메포가 왔다. 헬메포는 떠났다."


def test_substitution_particle_refit_handles_final_consonant_change():
    """무받침→받침 단어로 치환되면 를→을·와→과로 갈아 끼운다."""
    index = build_canon_index([_row("42:ability:snapshot", "Snapshot", "스냅샷")])
    fixed, _hits = canonicalize_text("스냅샸를 보관한다", index)
    assert fixed == "스냅샷을 보관한다"


def test_canon_already_in_place_does_not_eat_the_filler_vowel_of_the_next_particle():
    """골격이 ㅡ를 탈락시키므로 「스쿠나의 그릇으」와 「스쿠나의 그릇」의 골격이 같다.

    창을 넓은 쪽부터 보기 때문에 긴 쪽이 먼저 걸리고, 정본으로 치환하면서 조사의 채움 모음 '으'가
    사라져 「스쿠나의 그릇로서」가 됐다. 번역기는 매번 「그릇으로서」를 정확히 내놓는데 그 뒤 치환이
    망가뜨리는 자리라, 심판이 매 라운드 같은 지적을 하고 재번역이 매번 같은 자리에서 다시 망가진다
    — 수리로 절대 수렴하지 않는다(실측: 이 한 버그가 live9 검수 신호 5장 중 3장).
    """
    index = build_canon_index([_row("42:term:vessel", "Vessel", "스쿠나의 그릇")])

    out, hits = canonicalize_text(
        "그가 스쿠나의 그릇으로서 주술고교에 입학한다.", index, protected=frozenset()
    )

    assert out == "그가 스쿠나의 그릇으로서 주술고교에 입학한다."
    assert hits == ()  # 고칠 것이 없는 자리다


def test_a_replaced_variant_before_a_compound_particle_keeps_the_particle_correct():
    """치환으로 끝 받침이 달라지면 뒤 조사가 어긋난다 — 복합 조사도 같은 규율 아래 있다.

    종전엔 「으로」가 「으로서」의 앞부분을 집어가고 뒤에 한글(「서」)이 남아 조사 판정이 통째로
    무산됐다(어절 안 음절을 조사로 오독하지 않으려는 방어에 걸렸다).
    """
    # 받침 있는 정본(「운」) → 「으로서」로 맞춘다
    index = build_canon_index([_SHELLS_TOWN])
    out, hits = canonicalize_text("쉘즈 타운로서 알려졌다.", index, protected=frozenset())
    assert out == "셸즈 타운으로서 알려졌다."
    assert hits == ("쉘즈 타운",)

    # 받침 없는 정본(「포」) → 「로서」로 맞춘다
    index2 = build_canon_index([_HELMEPPO])
    out2, _ = canonicalize_text("헬메포으로서 싸운다.", index2, protected=frozenset())
    assert out2 == "헤르메포로서 싸운다."


def test_strip_trailing_particle_leaves_the_stem_and_keeps_particle_only_words() -> None:
    """어절 끝 조사를 떼되(「야가가」→「야가」·「학장으로서」→「학장」), 조사뿐인 어절은 그대로 둔다."""
    assert strip_trailing_particle("야가가") == "야가"
    assert strip_trailing_particle("학장으로서") == "학장"
    assert strip_trailing_particle("가") == "가"
    assert strip_trailing_particle("교장") == "교장"


def test_the_unresolved_component_shares_the_miss_detector_predicate() -> None:
    """정본 미확보 해시 성분과 미수렴 사유 판정이 **같은 함수 하나**를 쓴다 — 갈리면 사유가 안
    서는 뷰가 표기 등재·해제만으로 재물질화된다(어절 경계 오탐의 성분 쪽 재현)."""
    from pipeline.materialize import localize_canon, node

    assert node.surface_in_source is localize_canon.surface_in_source


def test_canonicalize_text_does_not_read_a_stem_plus_particle_as_a_spelling_variant():
    """정본과 마지막 음절(조사)만 다른 창은 어간+조사다 — 실측: 조각 용어 「거인의」가 「거인이 되었다」를
    「거인의 되었다」로 바꿔 한국어 뷰 114장이 비문이 됐다. 이름 안쪽이 갈리는 진짜 변형은 그대로 모은다."""
    index = build_canon_index([_row("t", "Titans of", "거인의"), _HELMEPPO])
    assert canonicalize_text("결국 유미르는 거인이 되었다. 갑옷 거인이다.", index) == (
        "결국 유미르는 거인이 되었다. 갑옷 거인이다.",
        (),
    )
    assert canonicalize_text("헬메포가 왔다.", index) == ("헤르메포가 왔다.", ("헬메포",))


def test_particle_guard_needs_a_particle_ending_canon_so_final_voicing_drift_still_converges():
    """정본이 보통 음절로 끝나면 끝 음절의 유·무성 흔들림(쇼토/쇼도·켄토/켄도)은 적기 변형이다 — 수렴한다."""
    index = build_canon_index(
        [
            _row("x:character:shoto", "Shoto Todoroki", "토도로키 쇼토"),
            _row("x:character:kento", "Kento Nanami", "나나미 켄토"),
        ]
    )
    assert canonicalize_text("토도로키 쇼도는 얼음을 썼다.", index)[0] == "토도로키 쇼토는 얼음을 썼다."
    assert canonicalize_text("나나미 켄도가 말했다.", index)[0] == "나나미 켄토가 말했다."


def test_render_rules_row_rides_only_translated_views(monkeypatch):
    """후처리 규칙은 번역 산출만 바꾼다 — EN 뷰 해시에 실리면 EN 전량이 재채점된다(규칙 개정 때마다)."""
    from pipeline.materialize import node

    monkeypatch.setattr(node, "_prefix_lanes", lambda prefix: ())
    en = node._prefix_masking_component(None, glossary=(), grounded_entities=())
    ko = node._prefix_masking_component(None, glossary=(), grounded_entities=(), render_rules=True)
    assert ("rules", node.RENDER_RULES_VERSION) not in en
    assert ("rules", node.RENDER_RULES_VERSION) in ko
    # 규칙 버전을 해시에 처음 실은 세대는 번역 레인에만 선다 — 바이트 동일 산출은 이 한 라운드에
    # 심판을 승계하고, 원어 레인은 해시가 그대로라 세대도 그대로다.
    assert node.prose_hash_epoch("ko") == node.TRANSLATED_PROSE_HASH_EPOCH >= 4
    assert node.prose_hash_epoch("en") == node.PROSE_HASH_EPOCH


def test_derived_canon_conflicts_report_spacing_only_pairs_a_machine_cannot_fix():
    """띄어쓰기만 다른 쌍도 낸다 — 사람이 등재한 「트로스트 구 주둔병단」 안쪽을 기계 산출 짧은 정본
    「트로스트구」가 본문에서 덮으면, 이 신호가 글로서리 화면에서 원인을 가리키는 유일한 표면이다."""
    index = build_canon_index(
        [
            _row("3:term:trostdistrict", "Trost District", "트로스트구"),
            _row("3:term:garrison", "Trost District Garrison", "트로스트 구 주둔병단"),
        ]
    )
    assert derived_canon_conflicts(index) == (("트로스트 구 주둔병단", "트로스트구 주둔병단"),)


def test_symbol_led_display_is_not_a_canon_because_it_matches_its_own_tail():
    """「~의 거인」·「거인의 ~」는 골격이 기호를 버려 조각과 같다 — 정본이면 「~~의 거인」이 된다."""
    index = build_canon_index(
        [
            _row("3:term:titanof", "Titan of", "~의 거인"),
            _row("3:term:t2", "Titans of", "거인의 ~"),
            _HELMEPPO,
        ]
    )
    assert "~의 거인" not in index.canons
    assert "거인의 ~" not in index.canons
    assert canonicalize_text("~의 거인", index) == ("~의 거인", ())
    assert canonicalize_text("짐승의 거인이 왔다", index) == ("짐승의 거인이 왔다", ())


def test_shield_rows_ride_only_translated_views_and_only_where_the_core_names_the_shield(monkeypatch):
    """방패는 가림 표면 집합과 따로 움직인다 — 번역 뷰 해시에 실어야 새 방패가 이미 게시된 뷰에 닿는다.
    원문이 그 라틴 표기를 부르는 레인만, 라틴 원어로만 싣는다(기계 한국어 표기는 잡마다 흔들린다)."""
    from types import SimpleNamespace

    from pipeline.materialize import node

    masked = SimpleNamespace(shields=("Kaiselin", "카이셀린"))
    lanes = [("a", "The Kaiselin wings shine."), ("b", "Jinwoo walks home.")]
    assert node._shield_rows(masked, lanes) == [("shields", "a", "Kaiselin")]
    assert node._shield_rows(SimpleNamespace(shields=("카이셀린",)), lanes) == []

    monkeypatch.setattr(node, "_prefix_lanes", lambda prefix: ())
    monkeypatch.setattr(node, "_shield_rows", lambda masked_surfaces, lane_texts: [("shields", "a", "X")])
    en = node._prefix_masking_component(None, glossary=(), grounded_entities=())
    ko = node._prefix_masking_component(None, glossary=(), grounded_entities=(), render_rules=True)
    assert ("shields", "a", "X") not in en and ("shields", "a", "X") in ko


def test_shield_rows_count_accented_and_curly_latin_shields() -> None:
    from types import SimpleNamespace

    from pipeline.materialize import node

    masked = SimpleNamespace(shields=("Ryūjin Gate", "Granny’s Den"))
    lanes = [("a", "They pass the Ryūjin Gate near Granny’s Den.")]
    assert node._shield_rows(masked, lanes) == [("shields", "a", "Granny’s Den", "Ryūjin Gate")]
