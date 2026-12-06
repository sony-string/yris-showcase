"""공개된 이름 방패 · 풀린 한글 가림 표기의 재게이트.

실측(진격거 10/9): 글로서리가 「Jaeger (physician)」(63화 공개)의 한국어 표기를 성만 남은 「예거」로,
「Mr. Leonhart」(64화)를 「레온하트」로 교정하자 이미 공개된 「에렌 예거」·「애니 레온하트」 속 성까지
가려져 한국어 438장에 [???]가 3,749개 생겼다. 표기를 고쳐도 한국어 표기는 원문(영어) 근거 해시에 잡히지
않아 가려진 뷰가 다시 만들어지지 않았다.
"""

from __future__ import annotations

from dataclasses import replace
from types import SimpleNamespace

from gates.name_exposure import mask_text, mask_word_text
from gates.sourced_names import SourceCorpus
from pipeline.materialize.gates import (
    apply_gate2,
    grounded_surfaces,
    masked_name_surfaces,
    translation_name_leaks,
)
from pipeline.materialize.models import BLOCK_CLUE_BOARD, NameSource, ViewKey
from pipeline.materialize.node import published_mask_lifted
from pipeline.process.models import NamePolicyRow

from tests.support.materialize import InMemoryMaterializeRepo, glossary
from tests.test_materialize_node import _config

A = 42
EREN = f"{A}:character:eren-jaeger"
PHYSICIAN = f"{A}:character:jaeger-physician"
ZEKE = f"{A}:character:zeke-yeager"
TERM = f"{A}:term:jaegerist"


def _pol(key, surface, reveal, surfaces=(), source=NameSource.REGISTRY):
    return NamePolicyRow(anime_id=A, name_key=key, surface=surface, reveal_start=reveal, source=source,
                         surfaces=tuple(surfaces) or (surface,))


POLICY = [
    _pol(EREN, "Eren Jaeger", 1),
    _pol(PHYSICIAN, "Jaeger (physician)", 63),
    _pol(ZEKE, "Zeke Yeager", 61),
]
GLOSSARY = [
    glossary(EREN, "Eren Jaeger", display_ko="에렌 예거"),
    glossary(PHYSICIAN, "Jaeger (physician)", display_ko="예거"),
    glossary(ZEKE, "Zeke Yeager", display_ko="지크 예거"),
]


def test_mask_text_leaves_a_masked_token_inside_a_revealed_name_occurrence() -> None:
    assert mask_text("에렌 예거와 예거", ["예거"], shields=["에렌 예거"]) == ("에렌 예거와 [???]", ["예거"])
    # 방패가 없으면 종전대로다.
    assert mask_text("에렌 예거와 예거", ["예거"]) == ("에렌 [???]와 [???]", ["예거"])


def test_a_masked_span_that_only_overlaps_a_shield_is_still_masked() -> None:
    """걸치기만 한 구간은 가린다 — 공개된 이름 바로 뒤에 붙은 미공개 이름이 풀리면 안 된다."""
    out, matched = mask_text("에렌 예거 박사", ["예거 박사"], shields=["에렌 예거"])
    assert out == "에렌 [???]" and matched == ["예거 박사"]


def test_a_revealed_family_name_shields_the_surname_a_hidden_person_now_shares() -> None:
    ms = masked_name_surfaces(POLICY, 5, glossary_rows=GLOSSARY)
    assert "예거" in ms.prose and "지크 예거" in ms.prose
    assert "에렌 예거" in ms.shields
    # 번역 후 게이트는 원문 근거로 좁힌 목록을 쓴다(`grounded_surfaces`) — 방패가 그 좁히기를 지나야 한다.
    source = "Eren Jaeger hears from his father about a doctor called Jaeger (physician). Zeke Yeager waits."
    out = apply_gate2(
        {"d": "에렌 예거는 아버지에게서 예거라는 의사 이야기를 듣는다. 지크 예거는 아직이다."},
        masked_surfaces=grounded_surfaces(ms, source),
    ).payload["d"]
    # 공개된 「에렌 예거」는 그대로, 혼자 선 「예거」와 아직 가려지는 「지크 예거」는 가린다.
    assert out == "에렌 예거는 아버지에게서 [???]라는 의사 이야기를 듣는다. [???]는 아직이다."


def test_a_name_that_is_itself_masked_or_has_no_known_reveal_is_not_a_shield() -> None:
    """방패는 가림을 빼는 쪽이라 공개 근거가 있는 이름만 선다 — 공개 전 이름·정책 행 없는 용어는 아니다."""
    rows = [*GLOSSARY, glossary(TERM, "Jaegerist", display_ko="예거파")]
    ms = masked_name_surfaces(POLICY, 5, glossary_rows=rows)
    assert "지크 예거" not in ms.shields  # 61화 공개 — 5화에선 가려지는 이름이다
    assert "예거파" not in ms.shields  # 공개 회차를 모르는 용어
    ms_late = masked_name_surfaces(POLICY, 70, glossary_rows=GLOSSARY)
    assert ms_late.shields == ()  # 63화 뒤에는 「예거」 자체가 공개 — 가릴 것이 없으니 방패도 없다


def _repo(policy):
    return InMemoryMaterializeRepo(policy_rows=list(policy), glossary_rows=list(GLOSSARY))


def test_a_korean_mask_surface_that_left_the_mask_set_marks_the_view_for_regating() -> None:
    key = ViewKey(A, 5, "ko", BLOCK_CLUE_BOARD)
    view = SimpleNamespace(masked_surfaces=("예거", "Zeke Yeager"))
    assert not published_mask_lifted(key, view, repo=_repo(POLICY), config=_config())  # 그대로 — 고리 없음

    fixed = [glossary(PHYSICIAN, "Jaeger (physician)", display_ko="의사 예거"), *GLOSSARY[:1], GLOSSARY[2]]
    repo = InMemoryMaterializeRepo(policy_rows=list(POLICY), glossary_rows=fixed)
    assert published_mask_lifted(key, view, repo=repo, config=_config())  # 「예거」가 집합을 떠났다


def test_latin_mask_surfaces_are_left_to_the_source_grounded_hash() -> None:
    """라틴 표기는 원문 근거 성분이 이미 해시에 싣는다 — 이 판정은 한글 표기만 본다."""
    key = ViewKey(A, 5, "ko", BLOCK_CLUE_BOARD)
    view = SimpleNamespace(masked_surfaces=("Grisha Yeager",))
    assert not published_mask_lifted(key, view, repo=_repo(POLICY), config=_config())
    empty = SimpleNamespace(masked_surfaces=())
    assert not published_mask_lifted(key, empty, repo=_repo(POLICY), config=_config())


def test_the_translate_node_replans_a_view_whose_korean_only_mask_was_lifted() -> None:
    """한국어에만 있는 표기로 가린 판 — 그 표기가 가림 집합을 떠나면 계획에 다시 오르고, 그대로면 안 오른다.

    실측(프리렌): 묵은 명단 행 「비어벨」(공개 회차 없음)을 지워도 원문 근거 해시가 그대로라 [???]가 남은
    18~32화 한국어 뷰 16장이 다시 만들어지지 않았다.
    """
    from dataclasses import replace

    from orchestration.job import EpisodeRange
    from pipeline.materialize.localize import Localizer
    from pipeline.materialize.translate_node import TranslateNode, translated_view_unit

    from tests.support.builders import make_spec
    from tests.support.materialize import FixtureLlm
    from tests.test_translate_view import _MODEL_ID, _PROMPTS, _assemble_en, _assemble_ko, _clue

    roster = _pol("비어벨", "비어벨", None, source=NameSource.ROSTER)  # 9/30에 만든 묵은 명단 행
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=[{"title": "First clue", "description": "Alpha"}])],
        policy_rows=[roster],
    )
    key = ViewKey(A, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    _assemble_ko(repo, key)
    # 그 표기로 [???]가 남은 게시본(번역 누출 잔존으로 가린 판) — 해시는 조립 때 그대로다.
    stored_key = (key.anime_id, key.boundary_n, key.lang, key.block_type)
    repo.views[stored_key] = replace(repo.views[stored_key], masked_surfaces=("비어벨",))

    node = TranslateNode(
        repo,
        _config(),
        Localizer(FixtureLlm(default="번역:"), model="gemini-3.5-flash"),
        blocks=(BLOCK_CLUE_BOARD,),
        model_identity=_MODEL_ID,
        render_prompts=_PROMPTS,
    )
    spec = make_spec(anime_id=A, episode_range=EpisodeRange(start=5, end=5))
    unit = translated_view_unit(key)
    assert key not in node.planned_keys(spec) and node.exists(unit)  # 상태 그대로 — 다시 만들지 않는다

    repo.policy_rows = []  # 묵은 명단 행 정리
    assert key in node.planned_keys(spec)
    assert not node.exists(unit)


# ── 검증에서 확인된 구멍(10/9) ─────────────────────────────────────────────


def test_a_shield_does_not_reach_across_sentence_quote_or_dash_boundaries() -> None:
    """방패는 가림을 빼는 쪽이라 가림 축의 넓은 연결(마침표·따옴표·줄표·줄바꿈)을 쓰지 않는다.

    넘으면 문장 끝 이름과 다음 문장 첫 낱말이 공개 이름으로 묶여, 따로 선 미공개 표기가 풀린다.
    """
    shields = ["에렌 예거"]
    assert mask_text("아들의 이름은 에렌. 예거는 의사였다.", ["예거"], shields=shields)[0] == (
        "아들의 이름은 에렌. [???]는 의사였다."
    )
    assert mask_text("‘에렌’ 예거는", ["예거"], shields=shields)[0] == "‘에렌’ [???]는"
    assert mask_text("에렌 - 예거 의사", ["예거"], shields=shields)[0] == "에렌 - [???] 의사"
    latin = mask_text("Members: Annie\nLeonhart stays.", ["Leonhart"], shields=["Annie Leonhart"])[0]
    assert latin == "Members: Annie\n[???] stays."
    # 이름 안 가운뎃점은 그 이름이다(エレン・イェーガー → 「에렌·예거」).
    assert mask_text("에렌·예거와 예거", ["예거"], shields=shields)[0] == "에렌·예거와 [???]"


def test_a_shield_covers_copula_forms_on_the_word_axis_too() -> None:
    """번역 누출 잔존은 낱말 축으로 가린다 — 서술격이 붙은 공개 이름(「에렌 예거였다」)도 방패가 덮는다."""
    shields = ["에렌 예거"]
    for text in ("그는 에렌 예거였다", "에렌 예거다.", "에렌 예거며", "에렌 예거임을"):
        assert mask_word_text(text, ["예거"], shields=shields) == (text, [])
    out = mask_word_text("에렌 예거다. 예거는 의사", ["예거"], shields=shields)[0]
    assert out == "에렌 예거다. [???]는 의사"


def test_the_residual_path_keeps_a_revealed_name_with_a_copula() -> None:
    """실측 경로 — 원문에 근거가 없는 묶음(「Jaeger (physician)」)의 표기는 번역 누출 잔존으로만 가려진다."""
    ms = masked_name_surfaces(POLICY, 5, glossary_rows=GLOSSARY)
    source = "Eren Jaeger was the boy who swore revenge."
    g2 = replace(grounded_surfaces(ms, source), residual=("예거",))
    out = apply_gate2({"d": "복수를 맹세한 소년은 에렌 예거였다."}, masked_surfaces=g2).payload["d"]
    assert out == "복수를 맹세한 소년은 에렌 예거였다."


def test_translation_name_leaks_ignores_a_surface_inside_a_revealed_name() -> None:
    """누출 검사도 같은 방패를 건다 — 안 걸면 가리지도 않을 자리마다 성을 빼라는 지적과 재번역 콜을 쓴다."""
    ms = masked_name_surfaces(POLICY, 5, glossary_rows=GLOSSARY)
    source = SourceCorpus([(1, "Eren swore revenge.")], {}).upto(1)
    core = "Eren Jaeger was the boy who swore revenge."
    clean = "복수를 맹세한 소년은 에렌 예거였다."
    assert translation_name_leaks([(core, clean)], ms, core, source) == {}
    leak = "그 아이는 예거라는 의사를 찾아간다."
    assert translation_name_leaks([(core, leak)], ms, core, source) == {core: ("예거",)}


def test_a_name_equal_to_a_masked_surface_up_to_ignored_characters_is_not_a_shield() -> None:
    """매처가 무시하는 문자만 다른 공개 이름(「예거.」)은 가리는 표기와 같은 이름이다.

    방패로 세우면 그 표기의 가림이 전부 풀린다. 같은 표기를 두 엔티티가 나눠 쓰면 가리는 쪽이 이긴다.
    """
    grisha = f"{A}:character:grisha"
    policy = [*POLICY, _pol(grisha, "Grisha Jaeger", 1)]
    for display in ("예거.", "예거 ", "·예거", "예거\u200b"):
        rows = [*GLOSSARY, glossary(grisha, "Grisha Jaeger", display_ko=display)]
        ms = masked_name_surfaces(policy, 5, glossary_rows=rows)
        assert display not in ms.shields
        out = apply_gate2({"d": "예거라는 의사가 있었다."}, masked_surfaces=ms).payload["d"]
        assert out == "[???]라는 의사가 있었다."


def test_a_fold_only_containment_still_raises_a_shield() -> None:
    """접힘으로만 같아지는 표기(매크론)도 방패를 얻는다 — 문자열 그대로 비교하면 공개 이름이 가려진다."""
    satomi = f"{A}:character:rentaro-satomi"
    rentaro = f"{A}:character:rentaro"
    policy = [_pol(satomi, "Rentarō Satomi", 1), _pol(rentaro, "Rentaro", 40)]
    ms = masked_name_surfaces(policy, 10)
    assert "Rentarō Satomi" in ms.shields
    assert mask_text("Rentarō Satomi arrives. Rentaro waits.", ["Rentaro"], shields=ms.shields)[0] == (
        "Rentarō Satomi arrives. [???] waits."
    )


def test_a_latin_spelling_variant_literal_does_not_loop_the_regating_check() -> None:
    """철자 변형 구간은 본문 문자열 그대로 기록된다(「Ryū Tadera」).

    장음 부호가 든 라틴 표기를 「라틴 아님」으로 세면 정책 표면이 아니라 집합에 영영 없어, 막 조립한 판도
    매 잡 다시 만들어진다(검증 재현).
    """
    key = ViewKey(A, 5, "ko", BLOCK_CLUE_BOARD)
    tadera = _pol(f"{A}:character:ryuu-tadera", "Ryuu Tadera", 9)
    repo = InMemoryMaterializeRepo(policy_rows=[tadera])
    for literal in ("Ryū Tadera", "Ryu–Tadera", "Ryōsuke"):
        view = SimpleNamespace(masked_surfaces=(literal,))
        assert not published_mask_lifted(key, view, repo=repo, config=_config())


SL = 11
KAISEL = f"{SL}:character:kaisel"
KAISELIN = f"{SL}:term:kaiselin"


def _sl_pol(key, surface, reveal, *, masks=True):
    return NamePolicyRow(anime_id=SL, name_key=key, surface=surface, reveal_start=reveal,
                         source=NameSource.REGISTRY, surfaces=(surface,), masks_surfaces=masks)


def test_a_revealed_term_shields_a_later_name_inside_it() -> None:
    """나혼렙 실측: 20화 공개 용어 「카이셀린」 안의 「카이셀」(늦게 공개)이 가려져 「[???]린」이 됐다."""
    policy = [_sl_pol(KAISEL, "Kaisel", 30)]
    rows = [
        glossary(KAISEL, "Kaisel", display_ko="카이셀", anime_id=SL),
        glossary(KAISELIN, "Kaiselin", display_ko="카이셀린", anime_id=SL, is_person=False, first_episode=20),
    ]
    ms = masked_name_surfaces(policy, 25, glossary_rows=rows)
    assert "카이셀" in ms.prose and "카이셀린" in ms.shields
    assert mask_text("카이셀린의 날개 옆에 카이셀이 있다", list(ms.prose), shields=ms.shields)[0] == (
        "카이셀린의 날개 옆에 [???]이 있다"
    )
    # 원문이 그 용어를 부르기 전 회차에는 방패가 없다.
    assert "카이셀린" not in masked_name_surfaces(policy, 15, glossary_rows=rows).shields


def test_a_term_that_carries_a_masked_name_token_is_not_a_shield() -> None:
    """용어가 가려야 할 인물 이름을 낱말로 품으면 방패가 아니다 — 인물 이름이 용어를 타고 먼저 나간다."""
    kruger = f"{SL}:character:eren-kruger"
    legacy = f"{SL}:term:legacy"
    policy = [_sl_pol(kruger, "Eren Kruger", 58)]
    rows = [
        glossary(kruger, "Eren Kruger", display_ko="에렌 크루거", anime_id=SL),
        glossary(legacy, "Eren Kruger's Legacy", display_ko="에렌 크루거의 유산", anime_id=SL,
                 is_person=False, first_episode=10),
    ]
    assert "에렌 크루거의 유산" not in masked_name_surfaces(policy, 20, glossary_rows=rows).shields


def test_a_revealed_group_row_and_its_glossary_notation_are_shields() -> None:
    """가림 제외 행(집단 지칭)도 공개 회차가 지나면 방패다 — 안의 토막이 늦게 공개될 이름과 겹쳐도."""
    ryu = f"{SL}:character:ryu"
    clan = f"{SL}:group:ryuuguu-clan"
    policy = [_sl_pol(ryu, "Ryu", 30), _sl_pol(clan, "Ryuuguu Clan", 2, masks=False)]
    rows = [
        glossary(ryu, "Ryu", display_ko="류", anime_id=SL),
        glossary(clan, "Ryuuguu Clan", display_ko="류구 일족", anime_id=SL, is_person=False),
    ]
    ms = masked_name_surfaces(policy, 10, glossary_rows=rows)
    assert "류구 일족" in ms.shields


def test_a_group_whose_korean_label_names_a_hidden_person_is_not_a_shield() -> None:
    """한국어 표기에만 든 미공개 인물 이름(「리바이 반」)은 방패를 타고 열리지 않는다 — 누출 검사가 잡는다."""
    levi = f"{SL}:character:levi"
    squad = f"{SL}:group:special-operations-squad"
    policy = [_sl_pol(levi, "Levi", 30), _sl_pol(squad, "Special Operations Squad", 10, masks=False)]
    rows = [
        glossary(levi, "Levi", display_ko="리바이", anime_id=SL),
        glossary(squad, "Special Operations Squad", display_ko="리바이 반", anime_id=SL, is_person=False),
    ]
    ms = masked_name_surfaces(policy, 15, glossary_rows=rows)
    assert "리바이 반" not in ms.shields
    core = "The Special Operations Squad heads into the forest."
    source = SourceCorpus([(1, core)], {}).upto(1)
    ko = "리바이 반이 숲으로 향했다."
    assert translation_name_leaks([(core, ko)], ms, core, source) == {core: ("리바이",)}
    assert mask_word_text(ko, ["리바이"], shields=ms.shields)[0].startswith("[???] 반이")


def test_a_term_whose_korean_label_names_a_hidden_person_is_not_a_shield() -> None:
    ymir = f"{SL}:character:ymir-fritz"
    founder = f"{SL}:term:founder"
    policy = [_sl_pol(ymir, "Ymir Fritz", 40)]
    rows = [
        glossary(ymir, "Ymir Fritz", display_ko="유미르", anime_id=SL),
        glossary(founder, "Founder", display_ko="시조 유미르", anime_id=SL, is_person=False, first_episode=5),
    ]
    assert "시조 유미르" not in masked_name_surfaces(policy, 10, glossary_rows=rows).shields


def test_a_term_sharing_a_folded_or_plural_name_token_with_a_hidden_name_is_not_a_shield() -> None:
    """장음 부호(「Ryū Tadera」↔「Tadera Style」)·복수형(「Ackerman」↔「Ackermans」)도 같은 이름 토큰이다."""
    ryu = f"{SL}:character:ryu-tadera"
    style = f"{SL}:term:tadera-style"
    ackerman = f"{SL}:character:ackerman"
    clan = f"{SL}:term:ackermans"
    policy = [_sl_pol(ryu, "Ryū Tadera", 30), _sl_pol(ackerman, "Ackerman", 50)]
    rows = [
        glossary(ryu, "Ryū Tadera", display_ko="타데라 류", anime_id=SL),
        glossary(style, "Tadera Style", display_ko="타데라류", anime_id=SL, is_person=False, first_episode=5),
        glossary(ackerman, "Ackerman", display_ko="아커만", anime_id=SL),
        glossary(clan, "Ackermans", display_ko="아커만가", anime_id=SL, is_person=False, first_episode=5),
    ]
    shields = masked_name_surfaces(policy, 10, glossary_rows=rows).shields
    assert "타데라류" not in shields and "Tadera Style" not in shields
    assert "아커만가" not in shields and "Ackermans" not in shields


def test_function_words_of_masked_names_do_not_switch_off_an_unrelated_term_shield() -> None:
    monarch = f"{SL}:character:monarch-of-destruction"
    sky = f"{SL}:term:kaiselin-of-the-sky"
    policy = [_sl_pol(KAISEL, "Kaisel", 30), _sl_pol(monarch, "Monarch of Destruction", 60)]
    rows = [
        glossary(KAISEL, "Kaisel", display_ko="카이셀", anime_id=SL),
        glossary(sky, "Kaiselin of the Sky", display_ko="하늘의 카이셀린", anime_id=SL, is_person=False,
                 first_episode=20),
    ]
    assert "하늘의 카이셀린" in masked_name_surfaces(policy, 25, glossary_rows=rows).shields


def test_a_term_shield_needs_the_source_to_have_called_the_term_when_a_source_is_given() -> None:
    """용어 첫 등장은 추출문에서 센 회차라 원천보다 이를 수 있다 — 원천을 받으면 원천이 부른 뒤에만 선다."""
    policy = [_sl_pol(KAISEL, "Kaisel", 30)]
    rows = [
        glossary(KAISEL, "Kaisel", display_ko="카이셀", anime_id=SL),
        glossary(KAISELIN, "Kaiselin", display_ko="카이셀린", anime_id=SL, is_person=False, first_episode=20),
    ]
    silent = SourceCorpus([(20, "Jinwoo summons a winged shadow.")], {}).upto(25)
    called = SourceCorpus([(20, "Jinwoo summons Kaiselin, a winged shadow.")], {}).upto(25)
    assert "카이셀린" not in masked_name_surfaces(policy, 25, glossary_rows=rows, name_source=silent).shields
    assert "카이셀린" in masked_name_surfaces(policy, 25, glossary_rows=rows, name_source=called).shields


def test_a_glued_korean_label_with_a_hidden_name_is_not_a_shield_either() -> None:
    """붙여 쓴 「리바이반」·「지크파」도 띄어 쓴 표기와 같다 — 그 이름의 로마자가 원어에 없으면 방패가 아니고
    누출 검사·잔존 가림이 그대로 잡는다(한국어 낱말 경계로 판정하지 않는다)."""
    levi = f"{SL}:character:levi"
    zeke = f"{SL}:character:zeke"
    squad = f"{SL}:group:special-operations-squad"
    faction = f"{SL}:term:restorationists"
    policy = [_sl_pol(levi, "Levi", 30), _sl_pol(zeke, "Zeke", 30),
              _sl_pol(squad, "Special Operations Squad", 10, masks=False)]
    rows = [
        glossary(levi, "Levi", display_ko="리바이", anime_id=SL),
        glossary(zeke, "Zeke", display_ko="지크", anime_id=SL),
        glossary(squad, "Special Operations Squad", display_ko="리바이반", anime_id=SL, is_person=False),
        glossary(faction, "Restorationists", display_ko="지크파", anime_id=SL, is_person=False,
                 first_episode=5),
    ]
    ms = masked_name_surfaces(policy, 15, glossary_rows=rows)
    assert "리바이반" not in ms.shields and "지크파" not in ms.shields
    core = "The Special Operations Squad heads into the forest."
    source = SourceCorpus([(1, core)], {}).upto(1)
    leak = translation_name_leaks([(core, "리바이반이 숲으로 향했다.")], ms, core, source)
    assert leak == {core: ("리바이",)}


def test_a_term_with_a_particle_like_syllable_after_the_hidden_name_keeps_its_shield() -> None:
    """「카이로스」 안의 「카이」 — 뒤 음절이 조사처럼 보여도 원어 Kairos가 Kai를 품으므로 방패다."""
    kai = f"{SL}:character:kai"
    kairos = f"{SL}:term:kairos"
    policy = [_sl_pol(kai, "Kai", 30)]
    rows = [
        glossary(kai, "Kai", display_ko="카이", anime_id=SL),
        glossary(kairos, "Kairos", display_ko="카이로스", anime_id=SL, is_person=False, first_episode=10),
    ]
    ms = masked_name_surfaces(policy, 15, glossary_rows=rows)
    assert "카이로스" in ms.shields and "Kairos" in ms.shields
    core = "Jinwoo enters the hidden domain Kairos."
    source = SourceCorpus([(10, core)], {}).upto(15)
    assert translation_name_leaks([(core, "진우는 숨겨진 영역 카이로스에 들어간다.")], ms, core, source) == {}


def test_the_latin_shield_does_not_depend_on_the_machine_korean_label() -> None:
    """원어 표기의 방패는 원어 기준이다 — 기계 한국어 표기가 다시 뽑혀도 해시에 싣는 라틴 방패는 같다."""
    from pipeline.materialize import node

    kai = f"{SL}:character:kai"
    kairos = f"{SL}:term:kairos"
    policy = [_sl_pol(kai, "Kai", 30)]
    lanes = [("main", "Jinwoo enters the hidden domain Kairos.")]
    hashed = []
    for label in ("카이로스", "케이로스", "카이로스 "):
        rows = [
            glossary(kai, "Kai", display_ko="카이", anime_id=SL),
            glossary(kairos, "Kairos", display_ko=label, anime_id=SL, is_person=False, first_episode=10),
        ]
        hashed.append(node._shield_rows(masked_name_surfaces(policy, 15, glossary_rows=rows), lanes))
    assert hashed[0] == hashed[1] == hashed[2] == [("shields", "main", "Kairos")]


def test_a_korean_label_that_is_the_hidden_name_plus_a_particle_is_not_a_shield() -> None:
    """「카이가」(카이+가)·「유키와」·「린네」 — 표기 안에서 이름 뒤가 조사·호칭뿐이면 본문의 「이름+조사」가
    용어로 읽혀 이름이 나간다. 원어(Kaiga 등)가 그 로마자로 시작해도 한국어 표기는 방패가 아니다."""
    cases = [
        ("Kai", "카이", "Kaiga", "카이가"),
        ("Yuki", "유키", "Yukiwa", "유키와"),
        ("Rin", "린", "Rinne", "린네"),
    ]
    for name_en, name_ko, term_en, term_ko in cases:
        person = f"{SL}:character:{name_en.lower()}"
        term = f"{SL}:term:{term_en.lower()}"
        policy = [_sl_pol(person, name_en, 30)]
        rows = [
            glossary(person, name_en, display_ko=name_ko, anime_id=SL),
            glossary(term, term_en, display_ko=term_ko, anime_id=SL, is_person=False, first_episode=5),
        ]
        assert term_ko not in masked_name_surfaces(policy, 10, glossary_rows=rows).shields, term_ko


def test_a_short_romanization_inside_an_unrelated_word_does_not_validate_a_shield() -> None:
    """짧은 로마자(Al·Cia)는 무관한 원어(「Special」) 안에 우연히 든다 — 원어 낱말 첫머리에서 맞아야 한다."""
    for name_en, name_ko in (("Al", "알"), ("Cia", "시아")):
        person = f"{SL}:character:{name_en.lower()}"
        squad = f"{SL}:group:special-squad"
        policy = [_sl_pol(person, name_en, 30), _sl_pol(squad, "Special Squad", 10, masks=False)]
        rows = [
            glossary(person, name_en, display_ko=name_ko, anime_id=SL),
            glossary(squad, "Special Squad", display_ko=f"{name_ko}분대", anime_id=SL, is_person=False),
        ]
        assert f"{name_ko}분대" not in masked_name_surfaces(policy, 15, glossary_rows=rows).shields


def test_an_exempt_row_is_vetoed_when_any_of_its_latin_surfaces_carries_the_hidden_name() -> None:
    kai = f"{SL}:character:kai"
    guild = f"{SL}:group:kai-guild"
    policy = [
        _sl_pol(kai, "Kai", 30),
        NamePolicyRow(anime_id=SL, name_key=guild, surface="Guild of Kaiga", reveal_start=5,
                      source=NameSource.REGISTRY, surfaces=("Guild of Kaiga", "Kai's Guild"),
                      masks_surfaces=False),
    ]
    rows = [glossary(kai, "Kai", display_ko="카이", anime_id=SL)]
    shields = masked_name_surfaces(policy, 10, glossary_rows=rows).shields
    assert "Kai's Guild" not in shields and "Guild of Kaiga" not in shields


def test_a_korean_only_shield_carries_its_source_spelling_into_the_hash() -> None:
    """명단 「카이셀」{Kaisel} 병기로만 이어진 묶음 — 원어 Kaiselin의 한국어 표기만 방패가 돼도 해시가
    원어로 움직인다."""
    from pipeline.materialize import node

    roster = NamePolicyRow(anime_id=SL, name_key="카이셀", surface="카이셀", reveal_start=30,
                           source=NameSource.ROSTER, surfaces=("카이셀",), readings=("Kaisel",))
    rows = [glossary(KAISELIN, "Kaiselin", display_ko="카이셀린", anime_id=SL, is_person=False,
                     first_episode=20)]
    ms = masked_name_surfaces([roster], 25, glossary_rows=rows)
    assert "카이셀린" in ms.shields and "Kaiselin" in ms.shield_sources
    assert node._shield_rows(ms, [("main", "The Kaiselin wings shine.")]) == [("shields", "main", "Kaiselin")]


def test_a_korean_label_whose_tail_starts_a_particle_is_not_a_shield() -> None:
    """「신조」의 「조」는 「조차」의 앞부분이다 — 본문 「신조차」에서 방패가 「신」을 덮는다. 꼬리가
    조사·호칭·서술격의 앞부분이기만 해도 방패가 아니다(「텐마」·「카이하」·「유키보」·「카이까」·「신부」)."""
    cases = [
        ("Shin", "신", "Shinzo", "신조"),
        ("Ten", "텐", "Tenma", "텐마"),
        ("Kai", "카이", "Kaiha", "카이하"),
        ("Yuki", "유키", "Yukibo", "유키보"),
        ("Kai", "카이", "Kaika", "카이까"),
        ("Shin", "신", "Shinbu", "신부"),
    ]
    for name_en, name_ko, term_en, term_ko in cases:
        person = f"{SL}:character:{name_en.lower()}"
        term = f"{SL}:term:{term_en.lower()}"
        policy = [_sl_pol(person, name_en, 30)]
        rows = [
            glossary(person, name_en, display_ko=name_ko, anime_id=SL),
            glossary(term, term_en, display_ko=term_ko, anime_id=SL, is_person=False, first_episode=3),
        ]
        assert term_ko not in masked_name_surfaces(policy, 10, glossary_rows=rows).shields, term_ko
