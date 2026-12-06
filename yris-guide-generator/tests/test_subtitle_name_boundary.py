"""이름 조각 낱말 경계 검사 — 문자 체계 경계·물결표·직함 한자·조사·호칭 앞에서만 받는 두 갈래.

대상: `pipeline.subtitle.name_boundary`. 순수 함수(DB 무접근·LLM 0). 대사 줄은 전부 합성이다(NFKC로 접힌
대사 한 줄을 넣는다). 실패 방향을 본다: 무관한 낱말 안의 같은 글자열을 호명으로 세면 아직 안 밝혀진 이름이
열리고, 진짜 호명을 놓치면 이름이 늦게 열려 그 사이 회차가 가려진다.
"""

from __future__ import annotations

import pytest
from pipeline.subtitle.name_boundary import (
    COMMON_KATAKANA_WORDS,
    TITLE_WORDS,
    boundary_hit,
    compound_only,
    honorific_hit,
    kana_honorific_hit,
    kana_word_hit,
    script_of,
    verb_like_kana,
)


@pytest.mark.parametrize(
    ("text", "fragment", "expected"),
    [
        ("ゼクスが来た", "ゼクス", True),
        ("あれはゼクス!", "ゼクス", True),
        ("ゼクス", "ゼクス", True),
        ("ゼクスターが来た", "ゼクス", False),  # 더 긴 가타카나 낱말의 앞머리
        ("アゼクスだ", "ゼクス", False),  # 앞이 가타카나
        ("ゼクス~~~ターだ", "ゼクス", False),  # 물결표 덩어리 뒤가 가타카나 — 늘인 낱말
        ("ゼクス~!", "ゼクス", True),  # 늘인 호명
        ("ア~ゼクスだ", "ゼクス", False),  # 앞의 물결표를 건너 보면 가타카나
        ("ゼクス隊長", "ゼクス", True),  # 직함 목록
        ("ゼクス戦士長", "ゼクス", True),  # 직함 끝 글자
        ("ゼクス盆地", "ゼクス", False),  # 지명·사물 한자
        ("ゼクスな人", "ゼクス", False),  # 형용 어미 — 조사·호칭이 아닌 히라가나
        ("ゼクスさん", "ゼクス", True),
    ],
    ids=[
        "kata-particle", "kata-punct", "kata-alone", "kata-longer-word", "kata-left-kata",
        "wave-then-kata", "wave-then-punct", "left-wave-kata", "title-listed", "title-ending",
        "place-kanji", "adjective-ending", "honorific",
    ],
)
def test_katakana_fragments_need_word_boundaries(text: str, fragment: str, expected: bool) -> None:
    assert boundary_hit(text, fragment) is expected


# 엄격 매처(가타카나 경계만 본다)가 잡던 진짜 호명 — 이 조각이 이름 정책 표면이 되면 전체 표기 스캔에서 빠지고
# 이 검사로만 찾으므로, 여기서 놓치면 그 표면의 공개가 늦어진다.
@pytest.mark.parametrize(
    ("text", "fragment", "expected"),
    [
        ("ゼクスじゃない", "ゼクス", True),
        ("ゼクスなら平気", "ゼクス", True),
        ("ゼクスまで来た", "ゼクス", True),
        ("ゼクスしかいない", "ゼクス", True),
        ("ゼクスくらいだ", "ゼクス", True),
        ("ゼクスおばさん", "ゼクス", True),  # 친족 호칭
        ("ゼクス爺は元気", "ゼクス", True),  # 조각을 만드는 쪽이 떼어 내는 직함 낱말
        ("ゼクス首相の話", "ゼクス", True),
        ("ゼクス一派だ", "ゼクス", True),  # 무리 낱말
        ("桜井班は待機", "桜井", True),
        ("桜井じゃん", "桜井", True),
        ("あかねOUT", "あかね", True),  # 라틴 표기가 이어진다
        ("ゼクス王国", "ゼクス", False),  # 한 글자 직함은 뒤 한자 덩어리 전체가 그 낱말일 때만
        ("ゼクス王が来た", "ゼクス", True),
    ],
    ids=[
        "ja", "nara", "made", "shika", "kurai", "kinship", "title-word-ji", "title-word-shusho", "group-ippa",
        "kanji-group-han", "kanji-jan", "hira-then-latin", "one-char-title-in-longer-run", "one-char-title",
    ],
)
def test_genuine_calls_that_the_strict_matcher_caught_also_pass_the_boundary_check(
    text: str, fragment: str, expected: bool
) -> None:
    assert boundary_hit(text, fragment) is expected


@pytest.mark.parametrize(
    ("text", "fragment", "expected"),
    [
        ("リン800グラム", "リン", False),  # 원소 이름 + 분량 — 실측 강철의 연금술사 2화
        ("リン1.5キロ", "リン", False),
        ("リン30%", "リン", False),
        ("桜井2メートル", "桜井", False),  # 한자 조각도 같다
        ("リン1人で行く", "リン", True),  # 숫자 뒤 셈말 한자 — 호명이다
        ("リン2等兵", "リン", True),
        ("リン5分休憩", "リン", True),
        ("リン3ヶ月ぶり", "リン", True),  # 셈말 「ヶ」로 시작하면 단위가 아니다
        ("オレはリン", "リン", True),
    ],
    ids=[
        "grams", "decimal-kilo", "percent", "kanji-meters", "counter-person", "counter-rank",
        "counter-minute", "counter-ke-month", "plain-call",
    ],
)
def test_a_name_followed_by_a_number_and_a_unit_is_a_quantity_not_a_call(
    text: str, fragment: str, expected: bool
) -> None:
    assert boundary_hit(text, fragment) is expected


def test_a_common_katakana_word_name_right_after_kanji_is_a_compound_not_a_call() -> None:
    # 「キング」처럼 흔한 가타카나 낱말이 곧 이름이면, 앞에 한자가 붙은 자리는 한자어와 이은 합성어다
    # (「上腕二頭キング」 — 실측 원펀맨 1화 괴인 이름). 다른 가타카나 이름은 앞 한자를 막지 않는다.
    assert "キング" in COMMON_KATAKANA_WORDS
    assert boundary_hit("上腕二頭キングが", "キング") is False
    assert boundary_hit("おいキング!", "キング") is True
    assert boundary_hit("騎士ゼクスが来た", "ゼクス") is True
    assert boundary_hit("第二皇子ゼクス", "ゼクス") is True


@pytest.mark.parametrize(
    ("text", "surface", "expected"),
    [
        ("“上腕二頭キング”が", "キング", True),  # 흔한 낱말 이름 + 앞 한자 — 합성어
        ("ランキング上位の上腕二頭キング", "キング", True),  # 가타카나 낱말 속 자리는 세지 않는다
        ("リン800グラム", "リン", True),  # 분량
        ("キングさん S級でも", "キング", False),
        ("S級7位のキング", "キング", False),
        ("上腕二頭キングとキングだ", "キング", False),  # 한 자리라도 호명이면 그 줄은 센다
        ("大総統キング・ブラッドレイ", "キング・ブラッドレイ", False),  # 가타카나 한 낱말이 아니면 거짓
        ("騎士ゼクスが来た", "ゼクス", False),  # 흔한 낱말이 아닌 이름은 앞 한자를 막지 않는다
        ("クリスタ1人くらい", "クリスタ", False),
        ("ｷﾝｸﾞさん", "キング", False),  # 반각은 접어서 본다
    ],
    ids=[
        "compound-word", "inside-kata-and-compound", "quantity", "honorific", "no-particle-end",
        "one-genuine-place", "not-single-katakana", "other-name-after-kanji", "counter", "halfwidth",
    ],
)
def test_compound_only_flags_lines_where_a_katakana_name_is_only_part_of_a_longer_word(
    text: str, surface: str, expected: bool
) -> None:
    assert compound_only(text, surface) is expected


def test_every_title_word_cut_off_by_the_fragment_builder_counts_as_a_title_after_a_name() -> None:
    kanji_titles = [word for word in TITLE_WORDS if all(script_of(ch) == "kanji" for ch in word)]

    assert kanji_titles
    assert all(boundary_hit(f"ゼクス{word}は", "ゼクス") for word in kanji_titles)


@pytest.mark.parametrize(
    ("text", "fragment", "expected"),
    [
        ("桜井が来た", "桜井", True),
        ("桜井、来い", "桜井", True),
        ("桜井さん", "桜井", True),
        ("桜井ハナコ", "桜井", True),  # 가타카나 이름이 이어진다
        ("桜井町に行く", "桜井", False),  # 2자 한자 뒤에 한자 — 더 긴 한자어
        ("大桜井が", "桜井", False),  # 앞이 한자
        ("炭次郎が来た", "炭次郎", True),
        ("炭次郎君", "炭次郎", True),
        ("炭次郎丸", "炭次郎", False),  # 3자 이상 한자 뒤에 한자
        ("炭次郎長官", "炭次郎", True),  # 직함이면 예외
    ],
    ids=[
        "two-particle", "two-punct", "two-honorific", "two-then-kata", "two-then-kanji",
        "two-left-kanji", "three-particle", "three-honorific", "three-then-kanji", "three-title",
    ],
)
def test_kanji_fragments_need_word_boundaries(text: str, fragment: str, expected: bool) -> None:
    assert boundary_hit(text, fragment) is expected


@pytest.mark.parametrize(
    ("text", "fragment", "expected"),
    [
        ("しのぶが来た", "しのぶ", True),
        ("しのぶ様", "しのぶ", True),
        ("おしのぶだ", "しのぶ", False),  # 앞이 히라가나
        ("話しのぶん", "しのぶ", False),  # 앞이 한자
    ],
    ids=["hira-particle", "hira-title", "hira-left-hira", "hira-left-kanji"],
)
def test_hiragana_fragments_need_word_boundaries(text: str, fragment: str, expected: bool) -> None:
    assert boundary_hit(text, fragment) is expected


def test_a_two_character_hiragana_name_counts_only_right_before_a_personal_honorific() -> None:
    assert kana_honorific_hit("なほちゃん、おいで", "なほ") is True
    assert kana_honorific_hit("ほら、なほさん", "なほ") is True
    assert kana_honorific_hit("あなほちゃん", "なほ") is False  # 앞이 히라가나
    assert kana_honorific_hit("なほです", "なほ") is False  # 호칭 없음


@pytest.mark.parametrize(
    ("fragment", "expected"),
    [
        ("わたる", True),
        ("しのぶ", True),
        ("あおい", True),
        ("ふうき", False),
        ("りょう", False),  # 장음으로 끝나는 이름
        ("ひな", False),  # 두 글자는 호칭 앞 갈래가 따로 있다
        ("ヒカル", False),  # 가타카나
    ],
    ids=["ru", "bu", "adjective-i", "ki", "long-vowel-u", "two-chars", "katakana"],
)
def test_verb_like_kana_spots_hiragana_names_shaped_like_verbs_or_adjectives(
    fragment: str, expected: bool
) -> None:
    assert verb_like_kana(fragment) is expected


@pytest.mark.parametrize(
    ("text", "expected"),
    [
        ("わたる 11時方向", True),
        ("わたる!", True),
        ("(わたる)", True),
        ("わたるさん", True),
        ("わたる隊長", True),
        ("わたる", True),
        ("この橋 わたるか?", False),  # 뒤에 조사 — 동사
        ("早く わたるよ", False),
        ("わたる橋", False),  # 뒤에 한자 낱말 — 꾸밈말
        ("川をわたる", False),  # 앞이 히라가나
    ],
    ids=[
        "space", "bang", "paren", "honorific", "title", "alone",
        "particle-ka", "particle-yo", "kanji-noun", "left-hira",
    ],
)
def test_a_verb_shaped_hiragana_name_counts_only_where_it_stands_alone(text: str, expected: bool) -> None:
    assert kana_word_hit(text, "わたる") is expected


def test_a_guessed_kanji_part_counts_only_right_before_a_personal_honorific() -> None:
    assert honorific_hit("白鳥さん、待って", "白鳥") is True
    assert honorific_hit("ねえ白鳥先輩", "白鳥") is True
    assert honorific_hit("大白鳥さん", "白鳥") is False  # 앞이 한자
    assert honorific_hit("白鳥が飛ぶ", "白鳥") is False  # 일반 낱말
