"""결정적 이름 스캔 — 최초 등장·매처 좌표·짧은 CJK 배제·순서 안정.

대상: `pipeline.subtitle.name_scan`. 순수 함수(DB 무접근·LLM 0).
"""

from __future__ import annotations

import pytest
from pipeline.subtitle.name_scan import (
    NameSighting,
    SpeakerLabel,
    dialogue_line,
    parse_speaker_label,
    scan_name_sightings,
    scan_speaker_tags,
    speaker_labels,
    strip_speaker_tag,
    strip_speaker_tags,
)


def test_scan_reports_the_line_where_a_known_surface_first_appears() -> None:
    lines = ["잔잔한 아침이었다", "루피가 로로노아 조로를 불렀다", "조용해졌다"]

    found = scan_name_sightings(lines, ["로로노아 조로"])

    assert found == (NameSighting(surface="로로노아 조로", line=2),)


def test_scan_keeps_only_the_first_appearance_of_each_surface() -> None:
    # 이름이 공개된 시점은 처음 불린 자리다 — 뒤 등장은 노출 판정을 아무것도 바꾸지 않는다.
    lines = ["로로노아 조로가 왔다", "로로노아 조로가 또 왔다", "로로노아 조로는 떠났다"]

    found = scan_name_sightings(lines, ["로로노아 조로"])

    assert found == (NameSighting(surface="로로노아 조로", line=1),)


def test_scan_matches_across_separator_variants_of_the_same_name() -> None:
    # 수집 표기는 전각 가운뎃점, 자막은 반각·무점으로 온다 — 매처가 접어서 대조하므로 같은 이름이다.
    lines = ["おれはロロノア･ゾロだ"]

    found = scan_name_sightings(lines, ["ロロノア・ゾロ"])

    assert found == (NameSighting(surface="ロロノア・ゾロ", line=1),)


def test_scan_treats_the_small_and_large_ke_as_one_letter_and_reports_the_given_surface() -> None:
    # 출연 목록은 「桐ケ谷」, 자막은 「桐ヶ谷」로 적는다 — NFKC는 둘을 접지 않는다. 산출은 넘겨받은 표기
    # 그대로다.
    lines = ["こんにちは", "私は桐ヶ谷紗都子です"]

    assert scan_name_sightings(lines, ["桐ケ谷紗都子"]) == (NameSighting(surface="桐ケ谷紗都子", line=2),)
    assert scan_name_sightings(lines, ["桐ケ谷紗都子", "桐ヶ谷紗都子"]) == (
        NameSighting(surface="桐ケ谷紗都子", line=2),
        NameSighting(surface="桐ヶ谷紗都子", line=2),
    )
    assert scan_name_sightings(["霞ヶ関に行く"], ["桐ケ谷紗都子"]) == ()


def test_scan_excludes_short_cjk_surfaces_that_would_hit_inside_unrelated_words() -> None:
    # 2음절 CJK 표기는 어절 경계가 없어 무관한 낱말 안에서 걸린다 — 그 오탐은 아직 안 밝혀진 이름을
    # 여는 방향이라 스캔 대상에서 뺀다.
    lines = ["ナミダが止まらない"]

    assert scan_name_sightings(lines, ["ナミ"]) == ()


def test_scan_skips_lines_where_a_katakana_name_is_only_part_of_a_longer_word() -> None:
    # 원어 전체명이 흔한 가타카나 낱말(「キング」)이면 앞에 한자가 붙은 괴인 이름(「上腕二頭キング」)은 호명이
    # 아니고(실측 원펀맨 1화가 그 줄로 이름을 열었다), 이름 뒤에 숫자·단위가 붙으면 분량이다. 그 표기는
    # 뒤 줄의 진짜 호명에서 찾는다.
    lines = ["“上腕二頭キング”が", "ゼクス800グラム", "キングさん S級でも", "オレはゼクス"]

    found = scan_name_sightings(lines, ["キング", "ゼクス"])

    assert found == (NameSighting(surface="キング", line=3), NameSighting(surface="ゼクス", line=4))


def test_scan_does_not_match_a_katakana_surface_inside_a_longer_katakana_word() -> None:
    # 자막 1번 줄에 안내 줄이 박혀 있고 그 안의 バージョン에서 등장인물 표기 ジョン이 잡혔다 —
    # 실행마다 그 이름이 1화에 공개된 것으로 기록됐다. 같은 자막의 정상 호명은 계속 잡아야 한다.
    lines = ["バージョン情報", "おれはロロノア･ゾロだ"]

    found = scan_name_sightings(lines, ["ジョン", "ロロノア・ゾロ"])

    assert found == (NameSighting(surface="ロロノア・ゾロ", line=2),)


def test_scan_does_not_match_a_latin_surface_inside_a_longer_word() -> None:
    lines = ["that was a broken promise"]

    assert scan_name_sightings(lines, ["Ken"]) == ()


def test_scan_ignores_blank_surfaces_and_collapses_duplicates() -> None:
    lines = ["로로노아 조로가 왔다"]

    found = scan_name_sightings(lines, ["로로노아 조로", " 로로노아 조로 ", "", "   "])

    assert found == (NameSighting(surface="로로노아 조로", line=1),)


def test_scan_orders_sightings_by_line_then_surface() -> None:
    # 산출 순서가 흔들리면 같은 입력이 다른 버전 해시로 갈린다(사실 배치가 이 순서를 탄다).
    lines = ["나미가 왔다", "로로노아 조로와 몽키 D. 루피가 왔다"]

    found = scan_name_sightings(lines, ["몽키 D. 루피", "로로노아 조로", "나미가"])

    assert [(s.line, s.surface) for s in found] == [
        (1, "나미가"),
        (2, "로로노아 조로"),
        (2, "몽키 D. 루피"),
    ]


def test_scan_without_lines_or_surfaces_yields_nothing() -> None:
    assert scan_name_sightings([], ["로로노아 조로"]) == ()
    assert scan_name_sightings(["로로노아 조로가 왔다"], []) == ()


# ── 화자 표기 읽기(ASS 잔재·후리가나) ─────────────────────────────────
def test_a_speaker_label_behind_ass_override_residue_is_read_and_stripped() -> None:
    # SRT 경로는 위치 지정 잔재를 지우지 않는다 — 잔재 뒤의 표기를 못 읽으면 표기가 대사로 남는다.
    line = "{\\an8}{\\pos(10,20)} （ゼクス）来たか"

    assert parse_speaker_label(line) == SpeakerLabel(name="ゼクス")
    assert strip_speaker_tag(line) == "来たか"


def test_a_furigana_label_yields_only_the_name_part() -> None:
    # 읽기가 표기로 남으면 같은 인물이 두 표기로 갈린다 — 이름 부분만 쓴다(전각·반각 괄호 모두).
    assert parse_speaker_label("（桜井花子(さくらいはなこ)）はじめまして") == SpeakerLabel(
        name="桜井花子", furigana=True
    )
    assert parse_speaker_label("（桜井 花子（さくらい はなこ））ええ") == SpeakerLabel(
        name="桜井 花子", furigana=True
    )
    assert strip_speaker_tag("（桜井花子(さくらいはなこ)）はじめまして") == "はじめまして"


def test_a_nested_parenthesis_that_is_not_a_kana_reading_is_not_a_label() -> None:
    # 읽기는 가나·공백만 받는다 — 괄호 안이 한자면 후리가나가 아니라 다른 꼴이라 그대로 둔다.
    line = "（ミナ(美奈)）こんにちは"

    assert parse_speaker_label(line) is None
    assert strip_speaker_tag(line) == line


def test_a_plain_label_keeps_its_previous_reading() -> None:
    assert parse_speaker_label("（ゼクス ）来たか") == SpeakerLabel(name="ゼクス")
    assert parse_speaker_label("ただの (괄호) 줄") is None
    assert strip_speaker_tag("{\\an8}行くぞ") == "{\\an8}行くぞ"  # 표기 없는 잔재 줄은 손대지 않는다


def test_a_label_with_readings_on_several_parts_yields_the_name_without_any_reading() -> None:
    # 읽기를 성에만 달거나 성·이름에 따로 다는 꼴 — 종전 정규식은 읽기 괄호 하나만 받아 표기를 못 읽고,
    # 표기가 대사로 남아 그 안의 이름이 대사 스캔에 걸렸다.
    assert parse_speaker_label("（桜井(さくらい)ハナコ）はじめまして") == SpeakerLabel(
        name="桜井ハナコ", furigana=True
    )
    assert parse_speaker_label("（桜井(さくらい) 花子(はなこ)）ええ") == SpeakerLabel(
        name="桜井 花子", furigana=True
    )
    assert strip_speaker_tag("（桜井(さくらい)ハナコ）はじめまして") == "はじめまして"


@pytest.mark.parametrize(
    ("line", "name"),
    [
        ("（桜井(さくらい)あかり）おはよう", "桜井あかり"),
        ("（桜井(さくらい)ハナコの声）", "桜井ハナコの声"),
        ("（扉(とびら)が閉まる音）", "扉が閉まる音"),
        ("（桜井(さくらい)の荒い息遣い）", "桜井の荒い息遣い"),
        ("（桜井(さくらい)たち）行くぞ", "桜井たち"),
        ("（桜井(さくらい):小声で）待って", "桜井:小声で"),
    ],
    ids=["surname-hira-given", "voice-of", "sound", "no-description", "plural", "manner"],
)
def test_a_label_with_readings_keeps_names_and_noun_descriptions(line: str, name: str) -> None:
    label = parse_speaker_label(line)

    assert label is not None
    assert label.name == name


@pytest.mark.parametrize(
    "line",
    [
        "（巨人(きょじん)が来る前に逃げよう）",
        "（エレン(えれん)のせいだ）",
        "（桜井(さくらい)の家に行く）",
        "（約束(やくそく)を守れなかった）",
        "（桜井(さくらい)、待って）",
    ],
    ids=["clause", "copula-after-no", "particle-after-no", "clause-without-no", "punctuation"],
)
def test_a_parenthesised_monologue_with_a_reading_is_not_a_label(line: str) -> None:
    # 괄호 독백도 읽기를 달 수 있다 — 표기로 읽으면 그 줄이 대사에서 빠지고 그 안의 이름도 스캔되지 않는다.
    assert parse_speaker_label(line) is None
    assert strip_speaker_tags([line]) == [line]


def test_a_two_run_kanji_and_hiragana_parenthesis_stays_a_label_like_the_plain_form() -> None:
    # 성 + 히라가나 이름(「桜井あかり」)과 갈리지 않는다 — 읽기 없는 종전 꼴도 같은 줄을 표기로 읽는다.
    with_reading = parse_speaker_label("（約束(やくそく)したのに）")

    assert with_reading == SpeakerLabel(name="約束したのに", furigana=True)
    assert parse_speaker_label("（約束したのに）") == SpeakerLabel(name="約束したのに")


def test_a_label_after_a_speaker_change_dash_is_read_and_stripped() -> None:
    # 한 큐에 두 화자를 담는 줄은 줄 머리 대시로 화자를 바꾼다 — 대시 때문에 표기를 못 읽으면 표기가 대사로
    # 남아 표기 속 이름이 대사보다 먼저 열린다.
    assert parse_speaker_label("-(ハナコ)うん") == SpeakerLabel(name="ハナコ")
    assert parse_speaker_label("{\\an8}－（ハナコ）うん") == SpeakerLabel(name="ハナコ")
    assert parse_speaker_label("-(ﾀﾛｳ:行くぞ") == SpeakerLabel(name="タロウ")
    assert strip_speaker_tags(["-(ハナコ)うん", "-いいよ"]) == ["うん", "-いいよ"]


def test_a_colon_label_is_read_up_to_the_colon_with_halfwidth_kana_folded() -> None:
    # 반각 괄호를 겹치거나 겹화살괄호를 열고 콜론으로 화자를 끝내는 트랙 — 대사에서는 콜론까지만 뗀다.
    assert parse_speaker_label("((ﾀﾛｳ:行くぞ))") == SpeakerLabel(name="タロウ")
    assert strip_speaker_tag("((ﾀﾛｳ:行くぞ))") == "行くぞ))"
    assert parse_speaker_label("《ゼクス：来たか》") == SpeakerLabel(name="ゼクス")
    assert strip_speaker_tag("《ゼクス：来たか》") == "来たか》"


def test_a_closed_label_with_a_colon_inside_keeps_its_previous_reading() -> None:
    assert parse_speaker_label("(電話:タロウ)もしもし") == SpeakerLabel(name="電話:タロウ")
    assert strip_speaker_tag("(電話:タロウ)もしもし") == "もしもし"


def test_a_label_broken_across_two_lines_is_read_once_and_stripped_from_both_lines() -> None:
    lines = ["（カワナミ･", "タロウ）行くぞ", "はい"]

    assert speaker_labels(lines) == ((1, SpeakerLabel(name="カワナミ･タロウ")),)
    assert strip_speaker_tags(lines) == ["", "行くぞ", "はい"]
    assert scan_speaker_tags(lines) == (NameSighting(surface="カワナミ･タロウ", line=1),)
    # 한 줄만 보고는 끊긴 표기를 알 수 없다 — 줄 목록을 받는 쪽만 읽는다.
    assert parse_speaker_label(lines[0]) is None


def test_an_open_parenthesis_without_a_closing_next_line_is_not_a_label() -> None:
    lines = ["（ずっと待ってた", "本当に", "（最後の行"]

    assert speaker_labels(lines) == ()
    assert strip_speaker_tags(lines) == lines


_DIALOGUE_LINE_CASES = [
    ["（カワナミ･", "タロウ）行くぞ", "（ゼクス）来たか", "ただの台詞"],
    ["{\\an8}（ゼクス）来たか", "((ﾀﾛｳ:行くぞ", "（桜井(さくらい)ハナコ）ええ"],
    ["（開いたまま", "（カワナミ･", "タロウ）", "）閉じ"],
]


@pytest.mark.parametrize(
    "lines", _DIALOGUE_LINE_CASES, ids=["broken-then-plain", "residue-colon-reading", "dangling-opens"]
)
def test_dialogue_line_matches_the_stripped_list_on_every_line(lines: list[str]) -> None:
    # 인용 줄만 보는 경로(모델 사실 사후 검사)와 전 줄을 떼는 경로(대사 스캔)가 같은 대사를 봐야 한다.
    stripped = strip_speaker_tags(lines)

    assert [dialogue_line(lines, number) for number in range(1, len(lines) + 1)] == stripped
