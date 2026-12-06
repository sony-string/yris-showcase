"""자막 화자 표기 근거 규칙 — 정확 일치·유일한 인물·정체 별칭 아님·같은 회차 2줄·후리가나 1줄 예외.

대상: `pipeline.subtitle.speaker_reveal`. 순수 함수(DB 무접근·LLM 0). 자막 줄과 인물은 전부 합성이다.
화자 표기는 제작자가 뒷이야기를 알고 붙이는 이름이라 한 줄이 대사보다 먼저 이름을 연다 — 규칙이 막는 것은
그 경로이고, 실패 방향은 늦게 여는 쪽(과차단)이어야 한다.
"""

from __future__ import annotations

from dataclasses import dataclass

from pipeline.subtitle.speaker_reveal import SpeakerReveal, first_native_calls, speaker_reveals


@dataclass(frozen=True)
class _Cast:
    entity_ref: str
    name_full: str
    name_native: str | None
    role: str = "SUPPORTING"
    alt_names: tuple[str, ...] = ()
    alt_spoiler_names: tuple[str, ...] = ()


ROSTER = [
    # 성을 나눠 가진 형제 — 「カワナミ」는 어느 쪽인지 갈리지 않는다.
    _Cast("c:taro", "Taro Kawanami", "カワナミ・タロウ", role="MAIN"),
    _Cast("c:jiro", "Jiro Kawanami", "カワナミ・ジロウ"),
    # 이름 하나뿐인 원어명(지크형) — 원어 전체명이 곧 짧은 이름이다.
    _Cast("c:zex", "Zex", "ゼクス"),
    # 정체를 숨긴 인물 — 정체 별칭이 다른 인물의 라틴 전체명과 같다.
    _Cast("c:beast", "Beast", "ビースト", alt_spoiler_names=("Zex",)),
    # 구분자 없는 한자 성명(후리가나 소개 관례).
    _Cast("c:hanako", "Hanako Sakurai", "桜井花子"),
    _Cast("c:mina", "Mina", "ミナ"),
]


def _body(count: int) -> list[str]:
    return [f"大事な話がある{n}" for n in range(count)]


def test_a_single_label_line_in_an_episode_is_not_evidence() -> None:
    # 뒷이야기를 아는 제작자의 표기는 대개 한 줄로 샌다 — 대사에는 이름이 없고 표기 한 줄뿐인 회차.
    lines = [*_body(5), "（ゼクス）まだ来ないのか", *_body(3)]

    assert speaker_reveals(lines, ROSTER) == ()


def test_two_label_lines_in_the_same_episode_are_evidence_with_the_first_two_lines() -> None:
    lines = ["（ゼクス）来たか", *_body(2), "（ゼクス）始めよう", "（ゼクス）まだだ"]

    assert speaker_reveals(lines, ROSTER) == (SpeakerReveal(surface="ゼクス", lines=(1, 4)),)


def test_labels_do_not_carry_over_between_episodes() -> None:
    # 회차마다 따로 센다 — 앞 회차의 한 줄과 이번 회차의 한 줄을 합쳐 2줄로 보지 않는다.
    first = [*_body(3), "（ゼクス）まだ来ないのか"]
    second = ["（ゼクス）遅かったな", *_body(3)]

    assert speaker_reveals(first, ROSTER) == ()
    assert speaker_reveals(second, ROSTER) == ()


def test_a_fragment_shared_by_two_characters_is_not_evidence() -> None:
    lines = [
        "（カワナミ）行くぞ", "（カワナミ）早く", "（カワナミ）急げ",
        "（タロウ）うん", "（タロウ）待って",
    ]

    assert speaker_reveals(lines, ROSTER) == (SpeakerReveal(surface="タロウ", lines=(4, 5)),)


def test_a_label_equal_to_a_spoiler_alias_is_not_evidence() -> None:
    # 「Zex」는 다른 인물이 숨긴 정체의 이름이기도 하다 — 표기가 그 정체를 열 수 있으면 세지 않는다.
    lines = ["(Zex) hello", "(Zex) again", "（ゼクス）来たか", "（ゼクス）始めよう"]

    assert speaker_reveals(lines, ROSTER) == (SpeakerReveal(surface="ゼクス", lines=(3, 4)),)


def test_the_surface_is_the_label_as_written_not_the_roster_name() -> None:
    # 공개 판정은 표기 단위다 — 표기 이형(반각 가운뎃점)을 로스터 표기로 바꿔 쓰지 않는다.
    lines = ["（カワナミ･タロウ）はい", "（カワナミ･タロウ）行く"]

    assert speaker_reveals(lines, ROSTER) == (SpeakerReveal(surface="カワナミ･タロウ", lines=(1, 2)),)


def test_a_latin_full_name_label_is_matched_case_and_space_insensitively() -> None:
    lines = ["(Taro Kawanami) hi", "( taro  kawanami ) bye"]

    assert speaker_reveals(lines, ROSTER) == (SpeakerReveal(surface="Taro Kawanami", lines=(1, 2)),)


def test_descriptive_titled_and_composite_labels_are_not_evidence() -> None:
    # 정확 일치만 받는다 — 서술·호칭·합성 표기는 몇 줄이 붙든 근거가 아니다.
    lines = [
        "（タロウの父）おい", "（タロウの父）待て",
        "（兵士）はっ", "（兵士）了解",
        "（タロウさん）え", "（タロウさん）ん",
        "（タロウ･ジロウ）せーの", "（タロウ･ジロウ）よし",
    ]

    assert speaker_reveals(lines, ROSTER) == ()


def test_a_furigana_label_counts_on_one_line_when_it_is_the_native_full_name() -> None:
    # 첫 등장 소개 관례 — 읽기를 단 원어 전체명 표기는 한 줄뿐이어도 그 인물이 화면에서 말한 것이다.
    lines = [*_body(2), "（桜井花子(さくらいはなこ)）はじめまして", *_body(2)]

    assert speaker_reveals(lines, ROSTER) == (SpeakerReveal(surface="桜井花子", lines=(3,)),)


def test_the_furigana_exception_needs_the_full_name_three_chars_and_a_reading() -> None:
    plain_full_name = ["（桜井花子）はじめまして"]  # 읽기가 없으면 소개 표기가 아니다
    short_full_name = ["（ミナ(みな)）こんにちは"]  # 짧은 이름은 다른 낱말·인물과 겹칠 몫이 크다
    given_name_only = ["（花子(はなこ)）はい"]  # 원어 전체명이 아니다(조각도 아님 — 구분자 없음)

    assert speaker_reveals(plain_full_name, ROSTER) == ()
    assert speaker_reveals(short_full_name, ROSTER) == ()
    assert speaker_reveals(given_name_only, ROSTER) == ()


def test_the_furigana_exception_does_not_apply_to_a_spoiler_alias() -> None:
    roster = [
        _Cast("c:hanako", "Hanako Sakurai", "桜井花子"),
        _Cast("c:x", "X", "エックス", alt_spoiler_names=("桜井花子",)),
    ]

    assert speaker_reveals(["（桜井花子(さくらいはなこ)）はじめまして"], roster) == ()


def test_a_label_behind_ass_override_residue_is_read() -> None:
    lines = ["{\\an8}（ゼクス）来たか", "{\\an8}{\\pos(10,20)}（ゼクス）始めよう"]

    assert speaker_reveals(lines, ROSTER) == (SpeakerReveal(surface="ゼクス", lines=(1, 2)),)


def test_labels_from_the_cutoff_line_onward_are_not_counted() -> None:
    # 예고처럼 본편 밖으로 자른 구간의 표기는 이 회차 2줄 조건을 채우지 못하고, 다음 화로 넘기지도 않는다.
    lines = [*_body(8), "（ゼクス）来たか", "次回予告", "（ゼクス）始めよう", "（ゼクス）まだだ"]

    assert speaker_reveals(lines, ROSTER, cutoff=10) == ()
    assert speaker_reveals(lines, ROSTER) == (SpeakerReveal(surface="ゼクス", lines=(9, 11)),)


def test_without_a_cast_nothing_is_evidence() -> None:
    # 유일성·정체 별칭을 판정할 재료가 없으면 규칙의 방어선이 통째로 빠진다 — 세지 않는다.
    assert speaker_reveals(["（ゼクス）来たか", "（ゼクス）始めよう"], []) == ()


def test_reveals_are_ordered_by_first_line_then_surface() -> None:
    lines = ["（タロウ）あ", "（ゼクス）い", "（ゼクス）う", "（タロウ）え"]

    assert speaker_reveals(lines, ROSTER) == (
        SpeakerReveal(surface="タロウ", lines=(1, 4)),
        SpeakerReveal(surface="ゼクス", lines=(2, 3)),
    )


def test_role_name_characters_are_not_label_evidence() -> None:
    # 단역을 인물로 싣는 출연 목록에서는 역할명 표기도 정확 일치로 걸린다 — 일반명사·조사 「の」 서술·배역
    # 번호는 몇 줄이 붙든 근거로 받지 않는다.
    roster = [
        _Cast("c:soldier", "Soldier", "兵士"),
        _Cast("c:father", "Taro's Father", "タロウの父"),
        _Cast("c:nurse", "Nurse A", "看護師Ａ"),
        _Cast("c:guard", "Guard 2", "衛兵2"),
    ]
    lines = [
        "（兵士）はっ", "（兵士）了解",
        "（タロウの父）おい", "（タロウの父）待て",
        "（看護師Ａ）どうぞ", "（看護師Ａ）こちらへ",
        "(Nurse A) here", "(Nurse A) there",
        "（衛兵2）止まれ", "（衛兵2）通れ",
    ]

    assert speaker_reveals(lines, roster) == ()


def test_names_that_only_look_like_role_names_stay_evidence() -> None:
    # 히라가나 이름 안의 「の」, 소문자로 끝나는 라틴 이름, 이니셜은 역할명이 아니다.
    roster = [
        _Cast("c:konomi", "Konomi Ogi", "小木このみ"),
        _Cast("c:erica", "Erica", "エリカ"),
        _Cast("c:kc", "KC", "ケーシー"),
    ]
    lines = ["（小木このみ）はい", "（小木このみ）ええ", "(Erica) hi", "(Erica) bye", "(KC) yo", "(KC) ok"]

    assert [reveal.surface for reveal in speaker_reveals(lines, roster)] == ["小木このみ", "Erica", "KC"]


def test_a_label_with_readings_on_several_parts_counts_once_as_a_furigana_full_name() -> None:
    roster = [_Cast("c:hanako2", "Hanako Sakurai", "桜井ハナコ")]

    assert speaker_reveals(["（桜井(さくらい)ハナコ）はじめまして", "よろしく"], roster) == (
        SpeakerReveal(surface="桜井ハナコ", lines=(1,)),
    )


def test_a_label_broken_across_two_lines_counts_as_one_label_line() -> None:
    lines = ["（カワナミ･", "タロウ）来たか", *_body(2), "（カワナミ・タロウ）行こう"]

    assert speaker_reveals(lines, ROSTER) == (SpeakerReveal(surface="カワナミ･タロウ", lines=(1, 5)),)
    assert speaker_reveals(lines[:4], ROSTER) == ()  # 끊긴 표기는 두 줄이어도 한 번만 센다


def test_colon_labels_follow_the_same_two_line_rule() -> None:
    lines = ["((ﾀﾛｳ:来たか", *_body(2), "((ﾀﾛｳ:行こう"]

    assert speaker_reveals(lines, ROSTER) == (SpeakerReveal(surface="タロウ", lines=(1, 4)),)
    assert speaker_reveals(lines[:3], ROSTER) == ()


def test_a_single_label_line_counts_when_the_same_episode_dialogue_calls_the_name() -> None:
    # 그 회차 대사에서 이름이 실제로 불렸다 — 표기가 대사보다 앞서지 않는다. 앵커는 표기 줄 하나다.
    lines = ["（タロウ）来たか", *_body(2), "タロウ隊長、遅いぞ"]

    assert speaker_reveals(lines, ROSTER) == (SpeakerReveal(surface="タロウ", lines=(1,)),)


def test_a_single_label_line_does_not_count_when_the_name_only_hits_inside_a_longer_word() -> None:
    # 느슨한 부분 문자열로 보면 무관한 낱말과 우연히 겹친 자리에서 열린다 — 지크형 누출 경로다.
    lines = ["（タロウ）来たか", "タロウマルが来た", "ゼクスターだ", "（ゼクス）待て"]

    assert speaker_reveals(lines, ROSTER) == ()


def test_dialogue_after_the_cutoff_does_not_confirm_a_single_label_line() -> None:
    lines = ["（タロウ）来たか", *_body(3), "次回予告", "タロウが現れる"]

    assert speaker_reveals(lines, ROSTER, cutoff=6) == ()


def test_the_dialogue_confirmation_keeps_the_other_label_conditions() -> None:
    # 공유 조각·정체 별칭·역할명·한 글자 표기는 대사에 불려도 화자 근거가 아니다.
    roster = [*ROSTER, _Cast("c:soldier", "Soldier", "兵士"), _Cast("c:l", "L", "エル")]
    lines = [
        "（カワナミ）おい", "カワナミが来た",
        "(Zex) hey", "Zex is here",
        "（兵士）はっ", "兵士が来た",
        "(L) yes", "L is here",
    ]

    assert speaker_reveals(lines, roster) == ()


# ── 원어 이름 첫 호출(단독 별칭 초상의 하한) ────────────────────────────────
def test_first_native_calls_take_the_earliest_call_of_a_full_name_or_fragment() -> None:
    calls = [("ゼクス", 9), ("タロウ", 4), ("ゼクス", 7), ("カワナミ・タロウ", 2)]

    assert first_native_calls(ROSTER, calls) == {"c:zex": 7, "c:taro": 2}


def test_first_native_calls_count_a_fragment_call_that_comes_first() -> None:
    # 성·명을 구분자로 나눈 원어 조각(2자 이상)만 불려도 그 인물의 호출이다 — 전체 이름은 그 뒤에 불린다.
    assert first_native_calls(ROSTER, [("タロウ", 4), ("カワナミ・タロウ", 6)]) == {"c:taro": 4}


def test_first_native_calls_skip_a_one_character_fragment() -> None:
    roster = [_Cast("c:a", "A Ko", "ア・コウタ")]

    assert first_native_calls(roster, [("ア", 1), ("コウタ", 3)]) == {"c:a": 3}


def test_first_native_calls_skip_a_fragment_shared_by_two_people() -> None:
    # 형제가 나눠 가진 성은 누구를 부른 것인지 알 수 없다.
    assert first_native_calls(ROSTER, [("カワナミ", 1)]) == {}


def test_first_native_calls_skip_a_key_that_is_someone_s_spoiler_alias() -> None:
    roster = [*ROSTER, _Cast("c:mask", "Mask", "仮面", alt_spoiler_names=("Ghost (ゴースト)",)),
              _Cast("c:ghost", "Ghost", "ゴースト")]

    assert first_native_calls(roster, [("ゴースト", 3)]) == {}


def test_first_native_calls_keep_a_no_particle_name_and_ignore_latin_full_names() -> None:
    # 「コウモリの悪魔」는 화자 표기 축에서는 역할명 꼴이지만 이 인물의 본명이다. 라틴 전체명은 축이 아니다.
    roster = [_Cast("c:bat", "Koumori no Akuma", "コウモリの悪魔")]

    assert first_native_calls(roster, [("コウモリの悪魔", 3), ("Koumori no Akuma", 1)]) == {"c:bat": 3}


def test_first_native_calls_do_not_cut_a_kanji_name_without_a_separator() -> None:
    # 구분자 없는 한자 성명은 조각을 만들지 않는다(「桜井」 호출은 「桜井花子」의 호출이 아니다).
    assert first_native_calls(ROSTER, [("桜井", 2), ("桜井花子", 5)]) == {"c:hanako": 5}
