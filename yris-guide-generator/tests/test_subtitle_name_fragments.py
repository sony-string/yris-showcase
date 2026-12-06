"""대사 이름 조각 — 조각의 출처·자격·유일성·역할명 항목·확인된 조각·찾는 방식·전체 표기 스캔 제외.

대상: `pipeline.subtitle.name_fragments`. 순수 계산(DB 무접근·LLM 0). 인물과 대사 줄은 전부 합성이다.
실패 방향을 본다: 무관한 낱말을 이름 조각으로 잡으면 아직 안 밝혀진 이름이 열리고, 진짜 호명을 놓치면 이름이
늦게 열려 그 사이 회차가 가려진다(어드민 검수 부담).
"""

from __future__ import annotations

from dataclasses import dataclass

import pytest
from pipeline.subtitle.name_fragments import FragmentSighting, NameFragments, fragment_hit, is_role_entry
from pipeline.subtitle.presence import surface_key
from pipeline.subtitle.records import NameFragmentConfirmation

_ANIME = 7


@dataclass(frozen=True)
class _Cast:
    entity_ref: str
    name_full: str
    name_native: str | None
    role: str = "SUPPORTING"
    alt_names: tuple[str, ...] = ()
    alt_spoiler_names: tuple[str, ...] = ()


def _fixed(cast) -> dict[str, tuple[str, frozenset[str]]]:
    return NameFragments(cast).active([], 1)


def _confirmed(surface: str, ref: str, episode: int) -> NameFragmentConfirmation:
    return NameFragmentConfirmation(anime_id=_ANIME, episode_ordinal=episode, surface=surface, entity_ref=ref)


# ── 조각의 출처 ─────────────────────────────────────────────────────
def test_separator_fragments_use_the_first_and_last_tokens_only() -> None:
    # 가운데 토큰은 중간 이름·귀족 접사다 — 대사에 홀로 나와도 그 인물을 가리키지 않는다.
    cast = [
        _Cast("c:pix", "Dot Pixis", "ドット・ピクシス"),
        _Cast("c:al", "Al Vi Tania", "アル・ヴィ・タニア"),
    ]

    fixed = _fixed(cast)

    assert {fragment: ref for fragment, (ref, _) in fixed.items()} == {
        "ドット": "c:pix", "ピクシス": "c:pix", "アル": "c:al", "タニア": "c:al",
    }


def test_a_script_boundary_split_needs_the_kana_part_to_spell_the_first_latin_token() -> None:
    # AniList는 인명을 이름·성 순서로 쓰고 역할 설명은 원어 순서 그대로 쓴다 — 첫 토큰 대조가 둘을 가른다.
    cast = [
        _Cast("c:hana", "Hanako Sakurai", "桜井ハナコ"),
        _Cast("c:prod", "Ongaku Producer", "音楽プロデューサー"),
        _Cast("c:bakery", "Pan-ya", "パン屋"),
    ]

    assert set(_fixed(cast)) == {"桜井", "ハナコ"}


def test_kana_with_a_title_and_kanji_with_an_honorific_keep_only_the_name_part() -> None:
    cast = [_Cast("c:boros", "Lord Boros", "ボロス様"), _Cast("c:akai", "Akai-san", "赤井さん")]

    assert set(_fixed(cast)) == {"ボロス", "赤井"}


def test_a_kana_nickname_counts_only_when_it_spells_a_piece_of_the_latin_name() -> None:
    # 별칭 전부를 받으면 직함·일반어·정체를 가린 가명이 섞인다 — 라틴명 안에 자음 골격이 있는 것만.
    cast = [_Cast("c:hana", "Hanako Sakurai", "桜井花子", alt_names=("サク", "ボス", "Saku (サク)"))]

    assert "サク" in _fixed(cast)
    assert "ボス" not in _fixed(cast)


def test_a_two_character_native_name_is_scanned_with_the_boundary_check() -> None:
    # 전체 표기 스캔은 2자 이하 CJK 표기를 통째로 빼므로 이런 이름은 대사에서 불려도 근거가 없었다.
    cast = [
        _Cast("c:tengen", "Tengen", "天元"),
        _Cast("c:tom", "Tom", "トム"),
        _Cast("c:lala", "Lala", "らら"),
    ]
    fragments = NameFragments(cast)

    assert {s.surface for s in fragments.scan(["天元様に会う", "トムが来た"], [], 1)} == {"天元", "トム"}
    assert fragments.scan(["天元突破だ", "トムヤムクン", "ららら"], [], 1) == ()  # 더 긴 낱말 안
    assert [s.surface for s in fragments.scan(["ららちゃん"], [], 1)] == ["らら"]  # 히라가나는 호칭 앞에서만


def test_a_two_character_native_name_needs_the_fragment_qualifications() -> None:
    # 일반명사·직업 낱말·정체 별칭 토큰·두 사람이 나눠 가진 이름은 조각이 아니다.
    cast = [
        _Cast("c:soldier", "Heishi", "兵士"),
        _Cast("c:boss", "Boss", "ボス"),
        _Cast("c:kanji", "Kenji", "賢治", alt_spoiler_names=("Masked (仮面)",)),
        _Cast("c:mask", "Mask", "仮面"),
        _Cast("c:ken1", "Ken", "ケン"),
        _Cast("c:ken2", "Ken", "ケン"),
    ]

    assert set(_fixed(cast)) == {"賢治"}


# ── 조각 자격·유일성·역할명 항목 ─────────────────────────────────────
def test_a_surname_shared_by_two_people_is_not_a_fragment() -> None:
    cast = [_Cast("c:hana", "Hanako Sakurai", "桜井ハナコ"), _Cast("c:taro", "Taro Sakurai", "桜井タロウ")]

    assert set(_fixed(cast)) == {"ハナコ", "タロウ"}


def test_ownership_counts_the_affixes_of_another_persons_kanji_name() -> None:
    # 「桜井」는 桜井花子(구분자 없는 한자 성명)의 앞부분이기도 하다 — 어느 쪽인지 갈리지 않는다.
    cast = [_Cast("c:hana", "Hanako Sakurai", "桜井ハナコ"), _Cast("c:hanako", "Hanako Sakurai", "桜井花子")]

    assert "桜井" not in _fixed(cast)
    assert "ハナコ" in _fixed(cast)


def test_role_entries_neither_yield_fragments_nor_share_them() -> None:
    # 「ハナコ父」(이름 + 친족어, 「の」 없음)가 「ハナコ」를 나눠 가진 조각으로 만들면 본인이 늦게 열린다.
    cast = [
        _Cast("c:hana", "Hanako Sakurai", "桜井ハナコ"),
        _Cast("c:father", "Hanako's Father", "ハナコ父"),
        _Cast("c:noble", "Noble Son", "貴族息子"),
        _Cast("c:nurse", "Nurse A", "看護師Ａ"),
    ]

    assert set(_fixed(cast)) == {"桜井", "ハナコ"}
    assert [is_role_entry(row) for row in cast] == [False, True, True, True]


def test_role_nouns_are_never_fragments_but_the_name_half_of_a_titled_entry_stays() -> None:
    # 「補助監督」·「女子学生」은 역할 설명이다 — 그 반쪽을 조각으로 두면 「監督さん」·「学生さん」 같은 흔한
    # 호칭이 그 인물의 이름 호명으로 잡힌다. 「堂島板長」의 「堂島」처럼 이름인 반쪽은 남는다.
    cast = [
        _Cast("c:hojo", "Hojo Kantoku", "補助監督"),
        _Cast("c:joshi", "Joshi Gakusei", "女子学生"),
        _Cast("c:geinin", "Geinin Mizuno", "芸人・水野"),
        _Cast("c:doujima", "Doujima Itaosa", "堂島板長"),
    ]
    fragments = NameFragments(cast)

    assert {"監督", "女子", "学生", "芸人", "板長"}.isdisjoint(_fixed(cast))
    assert {"水野", "堂島"} <= set(_fixed(cast))
    assert fragments.scan(["監督さん、お願いします", "学生さんですか", "芸人が来た"], [], 1) == ()
    assert [s.surface for s in fragments.scan(["堂島さん"], [], 1)] == ["堂島"]


def test_katakana_titles_are_never_fragments() -> None:
    cast = [
        _Cast("c:stone", "Doctor Stoner", "ドクター・ストナー"),
        _Cast("c:king", "King Bradle", "キング・ブラドル"),
    ]

    assert set(_fixed(cast)) == {"ストナー", "ブラドル"}


def test_a_spoiler_alias_token_is_never_a_fragment() -> None:
    cast = [
        _Cast("c:hana", "Hanako Sakurai", "桜井ハナコ"),
        _Cast("c:mask", "Masked Woman", "仮面の女", alt_spoiler_names=("ハナコ",)),
    ]

    assert "ハナコ" not in _fixed(cast)


def test_names_with_a_hiragana_no_inside_stay_people() -> None:
    assert is_role_entry(_Cast("c:konomi", "Konomi Ogi", "小木このみ")) is False


# ── 호칭 앞에서만 받는 조각 ─────────────────────────────────────────
def test_a_two_character_hiragana_given_name_is_matched_only_before_an_honorific() -> None:
    cast = [_Cast("c:naho", "Naho Kamado", "竈門なほ")]
    fragments = NameFragments(cast)

    hits = fragments.scan(["ねえ、なほ", "なほちゃん、おいで"], [], 1)

    assert [(s.surface, s.line) for s in hits] == [("なほ", 2)]


def test_a_guessed_kanji_part_is_matched_only_before_an_honorific() -> None:
    cast = [_Cast("c:seiko", "Seiko Shiratori", "白鳥星子")]
    fragments = NameFragments(cast)

    hits = fragments.scan(["白鳥が飛んでいく", "白鳥さん、待って"], [], 1)

    assert [(s.surface, s.line, s.entity_ref) for s in hits] == [("白鳥", 2, "c:seiko")]


# ── 확인된 조각 ─────────────────────────────────────────────────────
def test_a_reading_that_spells_a_latin_token_confirms_a_kanji_part() -> None:
    cast = [_Cast("c:seiko", "Seiko Shiratori", "白鳥星子")]
    fragments = NameFragments(cast)

    # 표기 안의 읽기도 확인이다 — 성·이름 읽기가 각각 라틴명 토큰과 같다.
    assert fragments.confirmations(["（白鳥(しらとり)星子(せいこ)）こんにちは"]) == (
        ("星子", "c:seiko"),
        ("白鳥", "c:seiko"),
    )
    assert fragments.confirmations(["白鳥(はくちょう)が飛ぶ"]) == ()  # 읽기가 라틴명과 다르다


def test_a_confirmed_part_is_matched_with_the_boundary_check_from_its_episode_on() -> None:
    cast = [_Cast("c:seiko", "Seiko Shiratori", "白鳥星子")]
    fragments = NameFragments(cast)
    confirmed = [_confirmed("白鳥", "c:seiko", 5)]
    dialogue = ["白鳥が来た"]

    assert fragments.scan(dialogue, confirmed, 4) == ()
    assert [(s.surface, s.line) for s in fragments.scan(dialogue, confirmed, 5)] == [("白鳥", 1)]


def test_a_confirmation_for_someone_who_cannot_own_the_part_is_ignored() -> None:
    # 출연 목록이 바뀌어 조각이 공유되거나 인물이 달라지면 저장된 확인을 쓰지 않는다.
    cast = [_Cast("c:seiko", "Seiko Shiratori", "白鳥星子")]
    fragments = NameFragments(cast)

    assert fragments.scan(["白鳥が来た"], [_confirmed("白鳥", "c:other", 1)], 1) == ()


def test_a_name_written_with_a_separator_inserted_confirms_both_parts() -> None:
    cast = [_Cast("c:sh", "Sakura Hanako", "サクラハナコ")]
    fragments = NameFragments(cast)

    assert fragments.confirmations(["私はサクラ・ハナコです"]) == (("サクラ", "c:sh"), ("ハナコ", "c:sh"))
    assert fragments.confirmations(["サクラとハナコ"]) == ()  # 구분자를 넣어 쓴 줄이 없다


# ── 같은 성 집안의 이름 ─────────────────────────────────────────────
KIRIGAYA = [
    _Cast("c:satoko", "Satoko Kirigaya", "桐ケ谷紗都子", role="MAIN"),
    _Cast("c:miwako", "Miwako Kirigaya", "桐ヶ谷美和子"),
    _Cast("c:juubei", "Juubei Kirigaya", "桐ヶ谷十兵衛"),
    _Cast("c:rie", "Rie Kirigaya", "桐ケ谷りえ"),
    _Cast("c:shinpei", "Shinpei Gotou", "後藤進平", role="MAIN"),
]


def test_a_shared_family_name_splits_off_the_kanji_given_names_of_its_members() -> None:
    # 「桐ケ谷紗都子」는 「ケ」가 한자를 이어 한 덩어리라 문자 경계로도 2|나머지 추정으로도 못 가른다. 같은
    # 라틴 성을 가진 인물들의 공통 앞머리(「ヶ」·「ケ」를 접어 「桐ケ谷」)가 성이고 나머지가 이름이다. 가나
    # 이름 「りえ」는 종전대로 문자 경계 분할이 갈라 호칭 앞에서만 받고, 성 자체는 여럿이 가져 조각이 아니다.
    fixed = _fixed(KIRIGAYA)

    assert {fragment: (ref, sorted(gates)) for fragment, (ref, gates) in fixed.items()} == {
        "紗都子": ("c:satoko", ["boundary"]),
        "美和子": ("c:miwako", ["boundary"]),
        "十兵衛": ("c:juubei", ["boundary"]),
        "りえ": ("c:rie", ["kana_honorific"]),
        "後藤": ("c:shinpei", ["honorific"]),
        "進平": ("c:shinpei", ["honorific"]),
    }


def test_a_split_given_name_is_found_alone_and_inside_the_whole_name_in_either_ke_spelling() -> None:
    fragments = NameFragments(KIRIGAYA)
    dialogue = ["紗都子さま 朝です", "私は桐ヶ谷紗都子", "美和子さん", "十兵衛!", "都子が来た"]

    hits = fragments.scan(dialogue, [], 1)

    assert [(s.surface, s.line, s.entity_ref) for s in hits] == [
        ("紗都子", 1, "c:satoko"),
        ("美和子", 3, "c:miwako"),
        ("十兵衛", 4, "c:juubei"),
    ]
    # 앵커 확인도 같은 판정이다 — 자막이 작은 「ヶ」로 적은 전체명 안의 조각.
    assert fragments.spoken("私は桐ヶ谷紗都子", "紗都子") is True


def test_a_two_character_split_given_name_is_matched_only_before_an_honorific() -> None:
    # 두 글자 한자 이름은 보통 낱말과 같은 글자일 몫이 크다(「未来」) — 2|나머지 추정처럼 호칭 앞에서만.
    cast = [
        _Cast("c:sanemi", "Sanemi Shinazugawa", "不死川実弥"),
        _Cast("c:mirai", "Mirai Shinazugawa", "不死川未来"),
    ]
    fragments = NameFragments(cast)

    assert {fragment: sorted(gates) for fragment, (_, gates) in fragments.active([], 1).items()} == {
        "実弥": ["honorific"],
        "未来": ["honorific"],
    }
    hits = fragments.scan(["未来は誰にも分からない", "実弥が来た", "未来ちゃん!"], [], 1)
    assert [(s.surface, s.line, s.entity_ref) for s in hits] == [("未来", 3, "c:mirai")]


def test_a_person_alone_in_a_family_gets_no_family_split() -> None:
    cast = [
        _Cast("c:satoko", "Satoko Kirigaya", "桐ケ谷紗都子"),
        _Cast("c:shinpei", "Shinpei Gotou", "後藤進平"),
    ]

    assert "紗都子" not in _fixed(cast)


def test_the_family_prefix_is_measured_over_every_member_so_a_shared_given_initial_stays_given() -> None:
    # 「竈門炭治郎」·「竈門炭十郎」은 이름 첫 글자 「炭」까지 같다 — 둘만 보면 성이 「竈門炭」이 된다.
    # 전원에서 재면 성은 「竈門」이다.
    family = [
        _Cast("c:tanjiro", "Tanjirou Kamado", "竈門炭治郎"),
        _Cast("c:nezuko", "Nezuko Kamado", "竈門禰豆子"),
        _Cast("c:tanjuro", "Tanjuurou Kamado", "竈門炭十郎"),
    ]

    fixed = _fixed(family)

    assert {fragment: ref for fragment, (ref, _) in fixed.items()} == {
        "炭治郎": "c:tanjiro", "禰豆子": "c:nezuko", "炭十郎": "c:tanjuro",
    }
    assert {"竈門", "竈門炭", "治郎", "十郎"}.isdisjoint(fixed)


@pytest.mark.parametrize(
    "family",
    [
        [
            _Cast("c:tanjiro", "Tanjirou Kamado", "竈門炭治郎"),
            _Cast("c:tanjuro", "Tanjuurou Kamado", "竈門炭十郎"),
        ],
        [
            _Cast("c:hakari", "Hakari Hanazono", "花園羽香里"),
            _Cast("c:hahari", "Hahari Hanazono", "花園羽々里"),
        ],
    ],
    ids=["kamado_father_and_son", "hanazono_mother_and_daughter"],
)
def test_a_family_whose_given_names_all_start_alike_is_not_split(family) -> None:
    # 전원의 라틴 이름이 같은 음절로 시작하면 공통 앞머리가 이름 첫 글자까지 먹었을 수 있다
    # (「竈門炭」·「花園羽」). 그런 집안은 가르지 않는다 — 「治郎」·「香里」·「々里」 같은 반쪽 이름이 조각이
    # 되면 안 된다.
    fixed = _fixed(family)

    assert {"治郎", "十郎", "香里", "々里"}.isdisjoint(fixed)


def test_a_given_part_inside_another_persons_name_or_a_different_latin_family_is_not_split() -> None:
    cast = [
        *KIRIGAYA[:4],
        _Cast("c:oosatoko", "Oosatoko", "大紗都子"),  # 「紗都子」를 품은 다른 인물
        _Cast("c:taro", "Tarou Kamada", "竈門太郎"),  # 한자가 같아도 라틴 성이 다르면 한 집안이 아니다
        _Cast("c:hanako", "Hanako Kamado", "竈門花子"),
    ]

    fixed = _fixed(cast)

    assert "紗都子" not in fixed
    assert {"美和子", "十兵衛"} <= set(fixed)
    # 4자 2|나머지 추정은 종전대로 호칭 앞에서만 — 집안으로 갈라 낱말 경계 검사까지 얻지 않는다.
    assert fixed["太郎"] == ("c:taro", frozenset({"honorific"}))
    assert fixed["花子"] == ("c:hanako", frozenset({"honorific"}))


def test_a_separator_written_family_member_keeps_its_separator_fragments_only() -> None:
    # 「姫宮 沙織」는 구분자 조각이 이미 가른다 — 집안 가르기는 앞머리를 재는 데만 쓰고 조각을 보태지 않는다.
    cast = [
        _Cast("c:saori", "Saori Himemiya", "姫宮 沙織"),
        _Cast("c:iori", "Iori Himemiya", "姫宮伊織"),
    ]

    fixed = _fixed(cast)

    assert fixed["沙織"] == ("c:saori", frozenset({"boundary"}))
    assert fixed["伊織"] == ("c:iori", frozenset({"honorific"}))


def test_ke_spellings_of_one_surname_are_one_owned_unit() -> None:
    # 출연 목록이 한 성을 「桐ヶ谷」·「桐ケ谷」로 섞어 적으면 두 표기는 같은 성이다 — 따로 세면 각자 유일한
    # 조각이 되어, 자막이 어느 쪽으로 적든 다른 사람의 성이 그 사람 것으로 열린다.
    cast = [
        _Cast("c:kazuto", "Kazuto Kirigaya", "桐ヶ谷カズト"),
        _Cast("c:suguha", "Suguha Kirigaya", "桐ケ谷スグハ"),
    ]
    fragments = NameFragments(cast)

    assert set(fragments.active([], 1)) == {"カズト", "スグハ"}
    assert fragments.shared_fragments() == {"桐ヶ谷": ("boundary", frozenset({"c:kazuto", "c:suguha"}))}


# ── 원어명이 일본어가 아닌 인물의 일본어 별칭 ─────────────────────────
def test_a_hangul_native_person_is_found_by_the_japanese_name_in_a_regular_alias() -> None:
    # 한국어 원작은 원어명이 한글이라 일본어 자막과 한 글자도 겹치지 않는다(실측 나 혼자만 레벨업 0명). 일반
    # 별칭의 일본어 이름을 원어명처럼 쓴다 — 별칭 전체는 낱말 경계 검사로, 조각 재료는 원어명과 같은 규칙으로.
    cast = [
        _Cast("c:inukai", "Jin-Cheol U", "우진철", alt_names=("Akira Inukai (犬飼晃)", "Woo Jin-Chul")),
        _Cast("c:laura", "Laura Walker", "로라워커", alt_names=("ローラ",)),
        _Cast("c:fuuki", "Eun-Seok", "은석", alt_names=("Fuuki Satsuki (颯樹ふうき)",)),
    ]
    fragments = NameFragments(cast)

    assert {fragment: gates for fragment, (_, gates) in fragments.active([], 1).items()} == {
        "犬飼晃": frozenset({"boundary"}),
        "犬飼": frozenset({"honorific"}),  # 별칭 라틴명(Akira Inukai)이 두 토큰 — 2|나머지 추정
        "ローラ": frozenset({"boundary"}),
        "颯樹ふうき": frozenset({"boundary"}),
        "颯樹": frozenset({"boundary"}),  # 가나 덩어리가 별칭 라틴명 첫 토큰(Fuuki)과 같다
        "ふうき": frozenset({"boundary"}),
    }
    hits = fragments.scan(["課長の犬飼晃です", "ローラ、俺が", "いくぞ颯樹!", "犬飼が来た"], [], 1)
    assert [(s.surface, s.line, s.entity_ref) for s in hits] == [
        ("犬飼晃", 1, "c:inukai"),
        ("ローラ", 2, "c:laura"),
        ("颯樹", 3, "c:fuuki"),
    ]


def test_a_hiragana_alias_keeps_the_boundary_check() -> None:
    cast = [_Cast("c:wataru", "Jin-Seok", "진숙", alt_names=("Wataru (わたる)",))]

    hits = NameFragments(cast).scan(["川をわたるんだ", "わたる 11時方向"], [], 1)

    assert [(s.surface, s.line) for s in hits] == [("わたる", 2)]  # 동사 「渡る」의 가나 표기는 아니다


@pytest.mark.parametrize(
    ("line", "expected"),
    [
        ("この橋 わたるか?", False),
        ("早く わたるよ", False),
        ("わたる 11時方向", True),
        ("わたる!", True),
        ("わたるくん 待って", True),
    ],
    ids=["verb-question", "verb-particle", "call-space", "call-bang", "call-honorific"],
)
def test_a_verb_shaped_hiragana_alias_counts_only_where_it_stands_alone(line: str, expected: bool) -> None:
    # 「わたる」는 동사 「渡る」와 같은 글자다 — 앞이 히라가나가 아니어도 뒤에 조사·어미가 붙으면 동사다. 끊어
    # 쓴 자리(줄 끝·문장부호·공백)나 호칭 앞만 이름 호명으로 센다.
    cast = [_Cast("c:wataru", "Jin-Seok", "진숙", alt_names=("Wataru (わたる)",))]
    fragments = NameFragments(cast)

    assert fragments.active([], 1) == {"わたる": ("c:wataru", frozenset({"kana_word"}))}
    assert bool(fragments.scan([line], [], 1)) is expected


def test_a_verb_shaped_hiragana_given_name_is_narrowed_for_japanese_native_people_too() -> None:
    # 원어명에서 나온 조각도 같다(「胡蝶しのぶ」의 「しのぶ」 — 「忍ぶ」). 동사 모양이 아닌 이름은 그대로다.
    cast = [
        _Cast("c:shinobu", "Shinobu Kochou", "胡蝶しのぶ"),
        _Cast("c:kanao", "Kanao Tsuyuri", "栗花落カナヲ"),
        _Cast("c:akane", "Akane Kurokawa", "黒川あかね"),
    ]
    fragments = NameFragments(cast)

    gates = {fragment: gate for fragment, (_, gate) in fragments.active([], 1).items()}
    assert gates["しのぶ"] == frozenset({"kana_word"})
    assert gates["あかね"] == frozenset({"boundary"})
    assert fragments.scan(["耐え しのぶの"], [], 1) == ()
    assert [(s.surface, s.line) for s in fragments.scan(["しのぶ", "あかねは"], [], 1)] == [
        ("しのぶ", 1),
        ("あかね", 2),
    ]


def test_spoiler_aliases_are_never_used_for_a_hangul_native_person() -> None:
    # 정체 별칭은 보지 않고, 다른 인물의 일반 별칭이 정체 별칭 토큰과 같으면 그것도 쓰지 않는다.
    cast = [
        _Cast("c:iron", "Iron", "아이언", alt_spoiler_names=("Yuuma Uehara (上原悠真)", "Kenji Mori")),
        _Cast("c:son", "Ki-Hoon Son", "손기훈", alt_names=("Yuuma Uehara (上原悠真)",)),
        _Cast("c:mori", "Ki-Cheol Hyeon", "현기철", alt_names=("Kenji Mori (森健二)",)),
    ]
    fragments = NameFragments(cast)

    assert fragments.active([], 1) == {}  # 조각 재료(「上原」·「森健」)도 남지 않는다
    assert fragments.scan(["上原悠真だ", "上原さん", "森健二です"], [], 1) == ()


def test_a_japanese_alias_surname_shared_by_two_people_is_not_a_fragment() -> None:
    cast = [
        _Cast("c:shun", "Jin-U Seong", "성진우", alt_names=("Shun Mizushino (水篠旬)",)),
        _Cast("c:aoi", "Jin-A Seong", "성진아", alt_names=("Aoi Mizushino (水篠葵)",)),
    ]
    fragments = NameFragments(cast)

    assert set(fragments.active([], 1)) == {"水篠旬", "水篠葵"}
    assert fragments.scan(["水篠さん"], [], 1) == ()


def test_aliases_of_a_person_without_a_native_name_are_not_names() -> None:
    # 원어명이 비어 있는 인물의 별칭은 직함·별명·설명(「黒幕」·「魔女」·「じいさん」)일 몫이 크다 — 원어명이
    # 일본어인 인물의 별칭과 같이 쓰지 않는다.
    cast = [_Cast("c:boss", "The Boss", None, alt_names=("黒幕", "魔女", "じいさん"))]
    fragments = NameFragments(cast)

    assert fragments.active([], 1) == {}
    assert fragments.scan(["黒幕は誰だ", "魔女め", "じいさん!"], [], 1) == ()


def test_a_kana_head_is_not_split_off_a_titled_alias() -> None:
    # 별칭의 [가나][직함]은 별명이다(「アリ王」 — 개미 왕). 가나 덩어리 「アリ」를 떼면 흔한 낱말 「アリ」
    # (개미)가 그 인물의 이름 호명이 된다. 별칭 전체는 그대로 조각이다.
    cast = [_Cast("c:beru", "Beru", "베르", alt_names=("Ant King (アリ王)",))]
    fragments = NameFragments(cast)

    assert set(fragments.active([], 1)) == {"アリ王"}
    assert fragments.scan(["アリが一匹", "アリ王が来た"], [], 1) == (
        FragmentSighting(surface="アリ王", line=2, entity_ref="c:beru"),
    )


def test_aliases_of_a_japanese_native_person_and_descriptive_aliases_are_not_names() -> None:
    # 원어명이 일본어인 인물의 별칭은 직함·별명·설명이 섞여 있어 별명 규칙으로만 쓰고, 조사 「の」로 이은
    # 서술 별칭(「アリの王」)은 원어명이 한글이어도 이름이 아니다.
    cast = [
        _Cast("c:kirito", "Kirito", "キリト", alt_names=("Kazuto Kirigaya (桐ヶ谷和人)",)),
        _Cast("c:beru", "Beru", "베르", alt_names=("アリの王",)),
    ]
    fragments = NameFragments(cast)

    assert fragments.active([], 1) == {}
    assert fragments.scan(["桐ヶ谷和人です", "アリの王が"], [], 1) == ()


# ── 찾기 · 산출 ─────────────────────────────────────────────────────
def test_scan_reports_the_first_boundary_hit_per_fragment_in_line_order() -> None:
    cast = [_Cast("c:pix", "Dot Pixis", "ドット・ピクシス"), _Cast("c:hana", "Hanako Sakurai", "桜井ハナコ")]
    fragments = NameFragments(cast)
    dialogue = ["ピクシスターが来た", "ハナコ!", "ピクシス司令だ", "ハナコさん"]

    hits = fragments.scan(dialogue, [], 1)

    assert [(s.surface, s.line, s.entity_ref) for s in hits] == [
        ("ハナコ", 2, "c:hana"),
        ("ピクシス", 3, "c:pix"),
    ]


def test_the_surface_is_the_fragment_not_the_full_name() -> None:
    # 전체 이름으로 바꿔 쓰면 조각 하나가 성까지 붙은 전체 이름 행을 연다.
    cast = [_Cast("c:pix", "Dot Pixis", "ドット・ピクシス")]

    (hit,) = NameFragments(cast).scan(["ピクシスが来た"], [], 1)

    assert hit.surface == "ピクシス"


def test_scan_keys_hold_fragments_but_not_full_names() -> None:
    # 조각과 같은 정책 표면은 전체 표기 스캔에서 뺀다 — 엄격 매처는 「ゼクス盆地」 같은 자리를 못 거른다.
    cast = [_Cast("c:pix", "Dot Pixis", "ドット・ピクシス"), _Cast("c:zex", "Zex", "ゼクス")]

    keys = NameFragments(cast).scan_keys([], 1)

    assert keys == {surface_key("ドット"), surface_key("ピクシス")}


@pytest.mark.parametrize(
    ("line", "fragment", "expected"),
    [("ピクシス司令", "ピクシス", True), ("なほちゃん", "なほ", True), ("ピクシスター", "ピクシス", False)],
    ids=["boundary", "kana-honorific", "inside-word"],
)
def test_fragment_hit_checks_a_line_with_any_matching_way(line: str, fragment: str, expected: bool) -> None:
    assert fragment_hit(line, fragment) is expected


# ── 전체 이름 안에서 불린 조각 ──────────────────────────────────────────
def test_a_structural_fragment_counts_on_a_line_that_calls_the_whole_native_name() -> None:
    # 「桜井」은 뒤에 히라가나 이름이 붙고 「あかり」는 앞이 한자라 조각 혼자로는 경계 검사를 못 지난다. 전체
    # 이름이 불렸으면 성과 이름도 불린 것이다 — 이 경로가 없으면 엄격 매처가 잡던 공개가 늦어진다.
    cast = [_Cast("c:akari", "Akari Sakurai", "桜井あかり")]

    hits = NameFragments(cast).scan(["ねえ", "桜井あかりです"], [], 1)

    assert [(s.surface, s.line) for s in hits] == [("あかり", 2), ("桜井", 2)]


def test_a_spaced_native_name_also_counts_when_the_subtitle_writes_it_without_the_space() -> None:
    cast = [_Cast("c:nobuo", "Nobuo Kawa", "かわ のぶお")]

    hits = NameFragments(cast).scan(["かわのぶおが来た"], [], 1)

    assert [(s.surface, s.line) for s in hits] == [("のぶお", 1)]


def test_a_two_character_hiragana_given_name_counts_inside_the_whole_name() -> None:
    # 혼자서는 호칭 앞에서만 받는 이름(「ゆき」는 일반 낱말이기도 하다)이지만 전체명 안이면 이름이다.
    cast = [_Cast("c:yuki", "Yuki Shirai", "白井ゆき")]
    fragments = NameFragments(cast)

    assert [s.surface for s in fragments.scan(["ゆきが降る"], [], 1)] == []
    assert {s.surface for s in fragments.scan(["白井ゆきだ"], [], 1)} == {"白井", "ゆき"}


def test_a_guessed_kanji_part_does_not_count_inside_the_whole_name() -> None:
    # 2|나머지 추정은 성명을 잘못 가른 문자열일 수 있다 — 전체명이 불려도 호칭 앞에서만 받는다.
    cast = [_Cast("c:hana", "Hanako Aoyama", "青山花子")]

    assert NameFragments(cast).scan(["青山花子が来た"], [], 1) == ()


def test_the_whole_name_route_needs_the_whole_name_to_keep_word_boundaries() -> None:
    cast = [_Cast("c:akari", "Akari Sakurai", "桜井あかり")]

    assert NameFragments(cast).scan(["大桜井あかりんご"], [], 1) == ()


def test_spoken_accepts_a_fragment_inside_any_whole_native_name_for_anchor_checks() -> None:
    # 구분자 없는 가타카나 전체명 안의 조각은 엄격 매처·경계 검사 모두 놓친다(뒤가 가타카나) — 저장된 조각
    # 사실의 앵커를 확인하는 쪽도 조각 스캔과 같은 판정을 써야 같은 파일을 다른 파일로 오판하지 않는다.
    fragments = NameFragments([_Cast("c:ruri", "Rurika Ruriru", "ルリカルリル")])

    assert fragment_hit("ルリカルリルです", "ルリカ") is False
    assert fragments.spoken("ルリカルリルです", "ルリカ") is True
    assert fragments.spoken("ルリカルリルです", "カル") is False  # 앞머리도 끝도 아니다
    assert fragments.spoken("ピクシス司令", "ピクシス") is True  # 종전 방식도 그대로
