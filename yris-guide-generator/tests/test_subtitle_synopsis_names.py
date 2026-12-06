"""자막 줄거리 이름표 — 대사에서 불린 낱말만·화자 표시는 정책과 같은 규칙·불린 비스포일러 별칭·영문 철자.

대상: `pipeline.subtitle.synopsis.names`. 순수 계산(DB 무접근·LLM 0). 인물과 자막 줄은 전부 합성이다.
이름표가 대사보다 이른 이름을 들이면 줄거리를 이름 근거로 읽는 안전 논증이 깨지므로, 실패 방향은 늦게 여는
쪽이어야 한다.
"""

from __future__ import annotations

from dataclasses import dataclass

from pipeline.subtitle.ports import SubtitleDoc
from pipeline.subtitle.synopsis.inputs import assemble_body
from pipeline.subtitle.synopsis.names import (
    KIND_ALIAS,
    KIND_FAMILY,
    KIND_FULL,
    KIND_GIVEN,
    NameUniverse,
    RegisteredName,
    fold_romaji,
    kana_to_romaji,
    mask_description,
    registry_allow_set,
    registry_future_names,
    spelling_key,
)
from pipeline.subtitle.synopsis.store import NAME_SOURCE_ALIAS, NAME_SOURCE_LABEL, NAME_SOURCE_SPOKEN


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


TARO = _Cast("c:taro", "Tarou Kawanami", "川波タロウ", role="MAIN", name_first="Tarou", name_last="Kawanami")
HANAKO = _Cast("c:hanako", "Hanako Mori", "森ハナコ", name_first="Hanako", name_last="Mori")
KIRI = _Cast("c:kiri", "Kiri", "キリ")
MINA = _Cast("c:mina", "Mina", "ミナ")
SLUR = _Cast(
    "c:uzuki", "Kei Uzuki", "有月憬", alt_names=("Slur (スラー)", "X"), name_first="Kei", name_last="Uzuki"
)
BEAST = _Cast("c:beast", "Beast", "ビースト", alt_spoiler_names=("Zex (ゼクス)",))
EXTRAS = [
    _Cast("c:narrator", "Narrator", "ナレーター", role="BACKGROUND"),
    _Cast("c:soldier", "Soldier A", "兵士Ａ"),
    _Cast("c:zombie", "Zombie Devil", "ゾンビの悪魔"),
]
CAST = [TARO, HANAKO, KIRI, MINA, SLUR, BEAST, *EXTRAS]


def _filler(count: int) -> list[str]:
    return [f"大事な話がある{n}" for n in range(count)]


def _body(episode: int, lines: list[str], track: str = "plain"):
    return assemble_body(episode, SubtitleDoc(track=track, lines=tuple(lines)))


def _table(cast, episodes: dict[int, list[str]], upto: int, **kwargs):
    universe = NameUniverse(cast)
    bodies = [_body(n, lines) for n, lines in sorted(episodes.items())]
    scans = universe.scan_episodes(bodies)
    return universe, bodies, scans, universe.build_table(scans, upto, **kwargs)


def _forms(table) -> set[tuple[str, str, int, str]]:
    return {(form.english, form.japanese, form.first_episode, form.kind) for form in table.forms}


def test_only_the_spoken_word_of_a_name_enters_the_table() -> None:
    # 1화에는 이름만 불린다 — 성은 2화에 전체 이름으로 불릴 때 들어온다.
    episodes = {1: ["タロウ 行くぞ", *_filler(20)], 2: ["川波タロウです", *_filler(20)]}

    _, _, _, first = _table(CAST, episodes, 1)
    _, _, _, second = _table(CAST, episodes, 2)

    assert _forms(first) == {("Taro", "タロウ", 1, KIND_GIVEN)}
    assert {
        ("Taro Kawanami", "川波タロウ", 2, KIND_FULL),
        ("Kawanami", "川波", 2, KIND_FAMILY),
    } <= _forms(second)
    assert "Kawanami" not in first.english_words()


def test_a_two_letter_name_inside_a_longer_katakana_word_is_not_spoken() -> None:
    # 의성어 「キリッ」 안의 キリ는 호명이 아니다 — 단독 낱말로 불린 회차에 들어온다.
    episodes = {1: ["キリッとした顔だな", *_filler(20)], 2: ["キリ！ こっちだ", *_filler(20)]}

    _, _, _, table = _table(CAST, episodes, 2)

    assert ("Kiri", "キリ", 2, KIND_FULL) in _forms(table)
    assert all(form.first_episode == 2 for form in table.forms if form.japanese == "キリ")


def test_a_label_enters_only_under_the_same_episode_two_line_rule() -> None:
    # 화자 표시 규칙은 이름 정책과 같은 함수다 — 표시가 원어 전체명과 정확히 같고 같은 회차 2줄이어야 한다.
    one_line = ["（ミナ）行かないで", *_filler(20)]
    two_lines = ["（ミナ）行かないで", "（ミナ）待って", *_filler(20)]

    universe, bodies, _, table = _table(CAST, {1: one_line}, 1)
    assert table.forms == ()
    assert universe.decide_labels(bodies[0], table) == {"ミナ": "Voice 1"}

    universe, bodies, _, table = _table(CAST, {1: two_lines}, 1)
    assert _forms(table) == {("Mina", "ミナ", 1, KIND_FULL)}
    assert table.forms[0].source == NAME_SOURCE_LABEL
    assert universe.decide_labels(bodies[0], table) == {"ミナ": "Mina"}


def test_a_spoiler_alias_label_stays_opaque_and_its_spoken_form_is_not_tied_to_the_person() -> None:
    lines = ["（ゼクス）始めよう", "（ゼクス）終わりだ", "ゼクス 来たか", *_filler(20)]

    universe, bodies, _, table = _table(CAST, {1: lines}, 1)

    # 화자 표시는 정체 별칭이면 늘 불투명 표지다 — 표시가 정체를 알려 줄 수 있다.
    assert universe.decide_labels(bodies[0], table) == {"ゼクス": "Voice 1"}
    # 대사에서 불린 정체 별칭은 쓸 수 있지만 인물(Beast)에 잇지 않고 따로 한 줄이다.
    [zex] = [form for form in table.forms if form.japanese == "ゼクス"]
    assert (zex.english, zex.entity_ref, zex.source, zex.kind) == ("Zex", None, NAME_SOURCE_ALIAS, KIND_ALIAS)
    assert [row.forms[0].english for row in table.prompt_rows()] == ["Zex"]


def test_a_spoken_non_spoiler_alias_enters_with_its_latin_form() -> None:
    episodes = {1: [*_filler(20)], 2: ["スラーが動いた", *_filler(20)]}

    _, _, _, first = _table(CAST, episodes, 1)
    _, _, _, second = _table(CAST, episodes, 2)

    assert first.forms == ()
    [alias] = [form for form in second.forms if form.kind == KIND_ALIAS]
    assert (alias.english, alias.japanese, alias.first_episode, alias.source) == (
        "Slur",
        "スラー",
        2,
        NAME_SOURCE_ALIAS,
    )
    # 한 글자 별칭(「X」)은 이름 꼴이 아니라 들이지 않는다.
    assert "X" not in second.english_words()


def test_aliases_that_collide_or_only_address_someone_are_not_names() -> None:
    cast = [
        _Cast("c:a", "Ichiro Sato", "佐藤一郎", alt_names=("Boss (ボス)", "Sato Taichou (佐藤隊長)")),
        _Cast("c:b", "Jiro Suzuki", "鈴木次郎", alt_names=("Rocky (ロッキー)",)),
        _Cast("c:c", "Saburo Kato", "加藤三郎", alt_names=("Rocky (ロッキー)",)),
        _Cast("c:d", "Hidden", "ヒドゥン", alt_spoiler_names=("Shiro (シロ)",)),
        _Cast("c:e", "Goro Ito", "伊藤五郎", alt_names=("Shiro (シロ)",)),
    ]
    lines = ["ボス ロッキー シロ", *_filler(20)]

    _, _, _, table = _table(cast, {1: lines}, 1)

    # 직함 낱말(ボス)·두 사람이 가진 별칭은 버리고, 누군가의 정체 별칭과 같은 별칭(シロ)은 고로의 이름으로
    # 잇지 않는다 — 불린 정체 별칭이라 인물에 잇지 않은 따로 한 줄로만 든다.
    forms = {(form.english, form.japanese, form.entity_ref) for form in table.forms}
    assert forms == {("Shiro", "シロ", None)}


def test_a_spoken_address_form_alias_opens_the_name_before_its_title() -> None:
    # 「保科副隊長」(직함을 붙인 호칭 별칭)이 불리면 직함 앞 조각 「保科」를 부른 것이다.
    hoshina = _Cast(
        "c:hoshina", "Soushirou Hoshina", "保科宗四郎", alt_names=("Vice-Commander Hoshina (保科副隊長)",),
        name_first="Soushirou", name_last="Hoshina",
    )
    brother = _Cast("c:brother", "Souichirou Hoshina", "保科宗一郎", role="BACKGROUND")
    episodes = {1: ["副隊長が来るぞ", *_filler(20)], 2: ["保科副隊長！", *_filler(20)]}

    _, _, _, first = _table([hoshina, brother], episodes, 1)
    _, _, _, second = _table([hoshina, brother], episodes, 2)

    assert first.forms == ()
    assert _forms(second) == {("Hoshina", "保科", 2, KIND_FAMILY)}
    assert second.forms[0].entity_ref == "c:hoshina"
    assert "Soushirou" not in second.english_words()


def test_a_spoiler_alias_enters_only_once_spoken_and_never_joins_the_person_row() -> None:
    episodes = {1: ["ビーストだ", *_filler(20)], 2: ["ゼクスの正体は", "ビーストだ", *_filler(20)]}

    _, _, _, first = _table(CAST, episodes, 1)
    _, _, _, second = _table(CAST, episodes, 2)

    assert {form.japanese for form in first.forms} == {"ビースト"}
    assert {(form.japanese, form.entity_ref, form.first_episode) for form in second.forms} == {
        ("ビースト", "c:beast", 1),
        ("ゼクス", None, 2),
    }
    rows = second.prompt_rows()
    assert [[form.english for form in row.forms] for row in rows] == [["Beast"], ["Zex"]]
    assert {entry.entity_ref for entry in second.entries() if entry.japanese == "ゼクス"} == {None}


def test_a_two_letter_spoiler_alias_inside_a_longer_katakana_word_is_not_spoken() -> None:
    hidden = _Cast("c:fake", "Fake Asa", "偽アサ", alt_spoiler_names=("Kiri (キリ)",))
    episodes = {1: ["キリッとした顔だな", *_filler(20)], 2: ["キリ！ こっちだ", *_filler(20)]}

    _, _, _, first = _table([hidden], episodes, 1)
    _, _, _, second = _table([hidden], episodes, 2)

    assert first.forms == ()
    assert ("Kiri", "キリ", 2, KIND_ALIAS) in _forms(second)


def test_names_in_the_preview_or_after_the_ending_do_not_enter_that_episode() -> None:
    # 예고에서만 불린 이름은 그 회차 이름표에 없고, 다음 회차 본편에서 불릴 때 들어온다.
    episode_1 = [*_filler(40), "次回予告", "ハナコが来る"]
    episode_2 = ["ハナコさん おはよう", *_filler(20)]

    _, _, _, first = _table(CAST, {1: episode_1}, 1)
    _, _, _, second = _table(CAST, {1: episode_1, 2: episode_2}, 2)

    assert first.forms == ()
    assert ("Hanako", "ハナコ", 2, KIND_GIVEN) in _forms(second)


def test_people_outside_the_name_universe_never_enter() -> None:
    lines = ["ナレーター 兵士Ａ ゾンビの悪魔", "（兵士Ａ）撃て", "（兵士Ａ）撃て", *_filler(20)]

    _, _, _, table = _table(CAST, {1: lines}, 1)

    assert table.forms == ()


def test_english_spelling_prefers_registered_then_alternative_then_romaji() -> None:
    lines = ["川波タロウです", *_filler(20)]
    base = dict(episodes={1: lines}, upto=1)

    def full(cast, **kwargs) -> str:
        _, _, _, table = _table(cast, base["episodes"], base["upto"], **kwargs)
        return next(form.english for form in table.forms if form.kind == KIND_FULL)

    assert full([TARO]) == "Taro Kawanami"  # 일본어 이름 로마자 장음 접기
    variant = _Cast(
        "c:taro",
        "Tarou Kawanami",
        "川波タロウ",
        alt_names=("Tarō Kawanami",),
        name_first="Tarou",
        name_last="Kawanami",
    )
    assert full([variant]) == "Tarō Kawanami"  # AniList 영어 별칭(철자 변형)
    registered = [RegisteredName("Tarō Kawanami", 1)]
    assert full([TARO], registered=registered) == "Tarō Kawanami"
    # N화 뒤에 공개되는 등록 철자·가면에 연결된 이름은 쓰지 않는다.
    assert full([TARO], registered=[RegisteredName("Tarō Kawanami", 2)]) == "Taro Kawanami"
    assert full([TARO], registered=[RegisteredName("Tarō Kawanami", 1, masked=True)]) == "Taro Kawanami"


def test_a_registered_code_name_never_becomes_the_spelling_of_a_person_who_has_it_as_an_alias() -> None:
    # 본명 인물의 비스포일러 별칭에 코드명(「Zero」)이 실려 있어도, 코드명이 레지스트리에서 따로 열렸다고
    # 본명의 원어 표기가 코드명 철자로 바뀌면 이름표가 정체를 잇는다 — 등록 철자는 전체명·이름 성 짝으로만
    # 맞춘다.
    lelouch = _Cast(
        "c:lelouch", "Lelouch Lamperouge", "ルルーシュ・ランペルージ", alt_names=("Zero",),
        name_first="Lelouch", name_last="Lamperouge",
    )
    lines = ["ルルーシュ・ランペルージ", "ルルーシュ 待て", *_filler(20)]

    _, _, _, table = _table([lelouch], {1: lines}, 1, registered=[RegisteredName("Zero", 1)])

    assert {form.english for form in table.forms} == {"Lelouch Lamperouge", "Lelouch", "Lamperouge"}
    assert "Zero" not in table.english_words()


def test_a_missing_name_split_reads_an_english_title_alternative_as_the_family_name() -> None:
    # AniList가 전체를 이름 하나로 둔 행(성 칸 빔) — 직함을 붙인 원어명(「堂島板長」)을 일본어 순서로 적은
    # 통칭을 서양 순서로 읽으면 직함이 성이 된다. 영어 직함 + 전체명 낱말 하나인 별칭이 그 낱말을 성으로
    # 가린다.
    chef = _Cast(
        "c:chef", "Doujima Itaosa", "堂島板長", alt_names=("Head Chef Doujima",), name_first="Doujima Itaosa"
    )
    plain = _Cast("c:plain", "Reno Ichikawa", "市川レノ", alt_names=("Captain Reno",))

    _, _, _, chef_table = _table([chef], {1: ["堂島さん 頼む", *_filler(20)]}, 1)
    _, _, _, plain_table = _table([plain], {1: ["市川さん 頼む", *_filler(20)]}, 1)

    assert {form.english for form in chef_table.forms if form.japanese == "堂島"} == {"Dojima"}
    # 이름·성이 둘 다 빈 행은 별칭과 무관하게 AniList 전체명 관례(이름·성 순서)대로 읽는다.
    assert {form.english for form in plain_table.forms if form.japanese == "市川"} == {"Ichikawa"}


def test_romaji_folding_is_only_for_japanese_names() -> None:
    louis = _Cast("c:louis", "Louis", "ルイ")
    kyouka = _Cast("c:kyouka", "Kyouka", "キョウカ")

    _, _, _, table = _table([louis, kyouka], {1: ["ルイ！ キョウカ！", *_filler(20)]}, 1)

    assert {form.english for form in table.forms} == {"Louis", "Kyoka"}


def test_a_one_word_kanji_native_opens_only_its_latin_word() -> None:
    # 원어명이 성 하나(「北川」)인데 라틴 이름이 두 낱말이면 불린 것은 성뿐이다.
    kitagawa = _Cast("c:kita", "Ichiro Kitagawa", "北川", name_first="Ichiro", name_last="Kitagawa")

    _, _, _, table = _table([kitagawa], {1: ["北川さん 来たよ", *_filler(20)]}, 1)

    assert _forms(table) == {("Kitagawa", "北川", 1, KIND_FAMILY)}


def test_katakana_names_in_family_first_order_map_by_sound() -> None:
    wang = _Cast("c:wang", "Xiaoming Wang", "ワン・シャオミン", name_first="Xiaoming", name_last="Wang")

    _, _, _, table = _table([wang], {1: ["ワン 来い", "シャオミン 待て", *_filler(20)]}, 1)

    assert {(form.english, form.japanese, form.kind) for form in table.forms} == {
        ("Wang", "ワン", KIND_FAMILY),
        ("Xiaoming", "シャオミン", KIND_GIVEN),
    }


def test_a_compound_label_renders_when_every_part_is_in_the_table() -> None:
    lines = ["タロウ ハナコ", "（タロウ・ハナコ）せーの", "（モブ）えっ", *_filler(20)]

    universe, bodies, _, table = _table(CAST, {1: lines}, 1)

    assert universe.decide_labels(bodies[0], table) == {"タロウ・ハナコ": "Taro & Hanako", "モブ": "Voice 1"}


def test_prompt_rows_group_forms_per_person_full_name_first() -> None:
    episodes = {1: ["タロウ 行くぞ", *_filler(20)], 2: ["川波タロウです", "スラー", *_filler(20)]}

    _, _, _, table = _table(CAST, episodes, 2)

    rows = table.prompt_rows()
    taro = next(row for row in rows if any(form.japanese == "タロウ" for form in row.forms))
    assert [form.japanese for form in taro.forms] == ["川波タロウ", "タロウ", "川波"]
    assert [form.english for form in rows[-1].forms] == ["Slur"]
    assert all(not row.shared for row in rows)


def test_table_entries_become_store_rows_with_sources() -> None:
    episodes = {1: ["タロウ 行くぞ", "（ミナ）あ", "（ミナ）い", *_filler(20)]}

    _, _, _, table = _table(CAST, episodes, 1)

    entries = {(entry.japanese, entry.source, entry.entity_ref) for entry in table.entries()}
    assert entries == {("タロウ", NAME_SOURCE_SPOKEN, "c:taro"), ("ミナ", NAME_SOURCE_LABEL, "c:mina")}
    assert table.known() == {"タロウ": "Taro", "ミナ": "Mina"}


def test_registry_allow_set_and_future_names_are_split_at_the_episode() -> None:
    names = [
        RegisteredName("Taro", 1),
        RegisteredName("Hanako", 3),
        RegisteredName("Old Town", 2, person=False),
        RegisteredName("Mask", 1, masked=True),
        RegisteredName("Pending", None),
    ]

    assert registry_allow_set(names, 2) == {"Taro", "Old Town"}
    assert registry_future_names(names, 2) == {"Hanako", "Mask", "Pending"}


def test_romanisation_helpers() -> None:
    assert kana_to_romaji("キョウカ") == "kyouka"
    assert kana_to_romaji("リーパー") == "riipaa"
    assert kana_to_romaji("ガッコウ") == "gakkou"
    assert fold_romaji("Ryuu Satou") == "Ryu Sato"
    assert fold_romaji("Tarō") == "Taro"


def test_a_short_katakana_name_needs_its_exact_letters_not_a_voicing_fold() -> None:
    # 게이트 매처는 탁점을 접는다 — 세 글자 이하 이름에서는 다른 낱말(「ジャン」)이 「シャン」으로 걸린다.
    shan = _Cast("c:shan", "Shan", "シャン")
    episodes = {1: ["ジャン 来い", *_filler(20)], 2: ["シャン 来い", *_filler(20)]}

    _, _, _, first = _table([shan], episodes, 1)
    _, _, _, second = _table([shan], episodes, 2)

    assert first.forms == ()
    assert ("Shan", "シャン", 2, KIND_FULL) in _forms(second)


def test_roster_words_cover_aliases_and_mark_single_word_names() -> None:
    cast = [
        _Cast("c:uzuki", "Kei Uzuki", "有月憬", alt_names=("Slur (スラー)", "X"), name_first="Kei",
              name_last="Uzuki"),
        _Cast("c:reno", "Reno Ichikawa", "市川レノ", alt_names=("Leno",), name_first="Reno",
              name_last="Ichikawa"),
        _Cast("c:boiled", "Boiled", "ボイル"),
        _Cast("c:chef", "Doujima Itaosa", "堂島板長", alt_names=("Head Chef Doujima",)),
        _Cast(
            "c:fake",
            "Fake Asa",
            "偽アサ",
            alt_spoiler_names=("Kiri (キリ)", "Zashiki-Warashi (ザシキワラシ)"),
        ),
    ]

    roster = NameUniverse(cast).roster_words()

    assert {"Kei", "Uzuki", "Slur", "Reno", "Leno", "Ichikawa", "Boiled", "Doujima", "Kiri"} <= roster.words
    assert {"Zashiki", "Warashi"} <= roster.words
    # 여러 낱말 별칭의 영어 일반어(직함)와 한 글자 별칭은 이름 낱말이 아니다.
    assert not {"Head", "Chef", "X"} & roster.words
    assert {"Slur", "Leno", "Boiled", "Kiri"} <= roster.whole
    assert ("reno", "ichikawa") in roster.pairs and ("ichikawa", "reno") in roster.pairs


def test_spelling_key_folds_romanisation_variants_of_one_name() -> None:
    assert spelling_key("Leno") == spelling_key("Reno")
    assert spelling_key("Souichirou") == spelling_key("Soichiro")
    assert spelling_key("Kenny") == spelling_key("Keny")
    assert spelling_key("Hoshina") != spelling_key("Hoshino")


def test_word_groups_tie_allowed_words_to_one_person() -> None:
    episodes = {1: ["川波タロウです", "ハナコ 待って", *_filler(20)]}

    _, _, _, table = _table(CAST, episodes, 1)

    groups = set(table.word_groups())
    assert frozenset({"Taro", "Kawanami"}) in groups
    assert frozenset({"Hanako"}) in groups
    assert table.english_phrases() >= {"Taro Kawanami", "Kawanami", "Taro", "Hanako"}


def test_description_lines_hide_names_the_label_rule_kept_opaque() -> None:
    # 1줄 화자 표시는 규칙을 못 지나 불투명 표지다 — 그 이름이 소리 설명에 남으면 표지로 바꾼다. 표시도 아니고
    # 이름표에도 없는 인물 이름은 「誰か」로, 이름표에 있는 이름은 그대로 둔다.
    lines = ["タロウ 来い", "（ハナコ）待って", "（ハナコの荒い息）", "（ミナの声）", "（タロウの声）"]
    lines += _filler(20)
    universe, bodies, _, table = _table(CAST, {1: lines}, 1)
    speakers = universe.decide_labels(bodies[0], table)

    masks = universe.description_masks(bodies[0], table, speakers)

    assert speakers == {"ハナコ": "Voice 1"}
    assert mask_description("（ハナコの荒い息）", masks) == "(Voice 1の荒い息)"
    assert mask_description("（ミナの声）", masks) == "(誰かの声)"
    assert mask_description("（タロウの声）", masks) == "(タロウの声)"


SAKAMOTO = _Cast("c:taro-s", "Tarou Sakamoto", "坂本太郎", name_first="Tarou", name_last="Sakamoto")
AOI = _Cast("c:aoi", "Aoi Sakamoto", "坂本葵", name_first="Aoi", name_last="Sakamoto")
HANA = _Cast("c:hana", "Hana Sakamoto", "坂本花", name_first="Hana", name_last="Sakamoto")


def test_a_one_letter_given_name_enters_when_addressed_and_its_family_name_is_shared() -> None:
    # 「坂本」을 세 사람이 함께 써서 끝 글자가 이름이다. 호칭이 붙은 자리만 부름이고, 보통 낱말 속 같은
    # 글자(「葵の花が」·「花火」)는 부름이 아니다.
    episodes = {1: ["葵さん 来て", "葵の花が咲いた", "花火を見よう", *_filler(20)]}

    _, _, _, table = _table([SAKAMOTO, AOI, HANA], episodes, 1)

    assert _forms(table) == {("Aoi", "葵", 1, KIND_GIVEN)}


def test_a_one_letter_name_needs_a_shared_family_name_and_is_never_a_being_noun() -> None:
    # 성을 혼자 쓰는 인물의 끝 글자(「悟」)는 구조 근거가 없다. 성을 함께 써도 사람을 뜻하는 보통 낱말
    # (「人」)은 이름으로 받지 않는다.
    gojo = _Cast("c:gojo", "Satoru Gojou", "五条悟", name_first="Satoru", name_last="Gojou")
    folk = _Cast("c:folk", "Jin Chitei", "地底人", name_first="Jin", name_last="Chitei")
    king = _Cast("c:king", "Ou Chitei", "地底王", name_first="Ou", name_last="Chitei")

    _, _, _, table = _table([gojo, folk, king], {1: ["悟!", "人さまに迷惑だ", *_filler(20)]}, 1)

    assert table.forms == ()


def test_a_bare_one_letter_vocative_counts_only_at_the_line_start_or_after_an_opening_bracket() -> None:
    # 공백 뒤 끝에 놓인 글자는 도치문의 보통 낱말일 수 있다(「きれいだね 海」) — 줄 첫머리나 여는 괄호
    # 뒤의 부름만 받는다.
    episodes = {1: ["きれいだね 花", *_filler(20)], 2: ["「花!」", *_filler(20)]}

    _, _, _, table = _table([SAKAMOTO, AOI, HANA], episodes, 2)

    assert _forms(table) == {("Hana", "花", 2, KIND_GIVEN)}


def test_a_one_letter_name_that_is_a_spoiler_token_or_another_persons_name_stays_out() -> None:
    kirino = _Cast("c:kirino", "Kirino Kousaka", "高坂桐乃", name_first="Kirino", name_last="Kousaka")
    kyou = _Cast(
        "c:kyou", "Kyou Kousaka", "高坂京", name_first="Kyou", name_last="Kousaka",
        alt_spoiler_names=("Kyou (京)",),
    )
    flower = _Cast("c:flower", "Hana", "花")

    _, _, _, spoiler_table = _table([kirino, kyou], {1: ["京さん 待って", *_filler(20)]}, 1)
    _, _, _, held_table = _table([SAKAMOTO, HANA, flower], {1: ["花ちゃん おはよう", *_filler(20)]}, 1)

    assert spoiler_table.forms == ()
    assert "c:hana" not in {form.entity_ref for form in held_table.forms}


def test_a_one_letter_name_inside_another_persons_name_or_before_a_kanji_compound_stays_out() -> None:
    # 「花ちゃん」은 山田花子·花垣의 애칭일 수 있다. 성의 첫 글자와 같은 끝 글자(「新田新」의 「新」)는 성을
    # 부른 것과 가를 수 없다. 한자 호칭 뒤에 한자가 이어지면(「明君主」) 호칭이 아니라 한 낱말이다.
    hanako = _Cast("c:hanako", "Hanako Yamada", "山田花子", name_first="Hanako", name_last="Yamada")
    akari = _Cast("c:akari", "Akari Nitta", "新田明", name_first="Akari", name_last="Nitta")
    arata = _Cast("c:arata", "Arata Nitta", "新田新", name_first="Arata", name_last="Nitta")

    _, _, _, nickname = _table([SAKAMOTO, HANA, hanako], {1: ["花ちゃん 遊ぼう", *_filler(20)]}, 1)
    _, _, _, family = _table([akari, arata], {1: ["新!", *_filler(20)]}, 1)
    _, _, _, compound = _table([akari, arata], {1: ["明君主として", *_filler(20)]}, 1)
    _, _, _, called = _table([akari, arata], {1: ["明君は?", *_filler(20)]}, 1)

    assert nickname.forms == ()
    assert family.forms == ()
    assert compound.forms == ()
    assert _forms(called) == {("Akari", "明", 1, KIND_GIVEN)}


def test_a_role_entry_that_points_at_the_person_does_not_take_their_one_letter_name() -> None:
    # 「恵の母」는 역할명 항목이라 「恵」를 나눠 가진 다른 인물이 아니다.
    megumi = _Cast("c:megumi", "Megumi Fushiguro", "伏黒恵", name_first="Megumi", name_last="Fushiguro")
    touji = _Cast("c:touji", "Touji Fushiguro", "伏黒甚爾", name_first="Touji", name_last="Fushiguro")
    mother = _Cast("c:mother", "Megumi no Haha", "恵の母", role="BACKGROUND")

    _, _, _, table = _table([megumi, touji, mother], {1: ["恵!", *_filler(20)]}, 1)

    assert _forms(table) == {("Megumi", "恵", 1, KIND_GIVEN)}


def test_a_three_letter_kanji_name_written_with_a_space_is_the_full_name_of_one_person() -> None:
    light = _Cast("c:light", "Light Yagami", "夜神月", name_first="Light", name_last="Yagami", role="MAIN")
    father = _Cast("c:father", "Souichirou Yagami", "夜神総一郎", name_first="Souichirou", name_last="Yagami")
    twin = _Cast("c:twin", "Light Yagami", "夜神月", name_first="Light", name_last="Yagami")

    _, _, _, table = _table([light, father], {1: ["夜神 月だ", *_filler(20)]}, 1)
    _, _, _, wide = _table([light, father], {1: ["夜神　月だ", *_filler(20)]}, 1)
    _, _, _, doubled = _table([light, twin, father], {1: ["夜神 月だ", *_filler(20)]}, 1)

    assert _forms(table) == {("Light Yagami", "夜神月", 1, KIND_FULL)}
    assert _forms(wide) == _forms(table)  # NFKC가 전각 공백을 반각으로 접는다
    assert doubled.forms == ()  # 같은 원어명이 두 행이면 누구를 부른 것인지 모른다


def test_a_non_japanese_katakana_name_keeps_its_native_word_order() -> None:
    # AniList 전체명은 이름·성 순서라 중국 이름(「ルー・シャオタン」)이 뒤집힌다. 가타카나로 쓴 일본 이름은
    # 장음을 뗀 철자여도(Sato·Yu) 음역이 같아 영어 관례 그대로다.
    def full(native: str, first: str, last: str, **kwargs) -> str:
        person = _Cast("c:p", f"{first} {last}", native, name_first=first, name_last=last)
        _, _, _, table = _table([person], {1: [f"{native}だ", *_filler(20)]}, 1, **kwargs)
        return next(form.english for form in table.forms if form.kind == KIND_FULL)

    assert full("ルー・シャオタン", "Shaotang", "Lu") == "Lu Shaotang"
    assert full("キャロライナ・リーパー", "Carolina", "Reaper") == "Carolina Reaper"
    assert full("サトウ・カズマ", "Kazuma", "Sato") == "Kazuma Sato"
    assert full("オオトリ・ユウ", "Yu", "Ootori") == "Yu Ootori"
    assert full("ナツキ・スバル", "Subaru", "Natsuki") == "Subaru Natsuki"
    # 헵번식 m·훈령식 철자로 실린 가타카나 일본 이름도 음역이 같다.
    assert full("ナンブ・ジュンペイ", "Junpei", "Nambu") == "Junpei Nambu"
    assert full("ホンマ・タケシ", "Takeshi", "Homma") == "Takeshi Homma"
    assert full("ツチヤ・ミホ", "Miho", "Tuchiya") == "Miho Tuchiya"
    # 등록 철자가 있으면 등록 철자가 이긴다.
    registered = [RegisteredName("Shaotang Lu", 1)]
    assert full("ルー・シャオタン", "Shaotang", "Lu", registered=registered) == "Shaotang Lu"


def test_a_registered_spelling_that_differs_only_by_romanisation_is_used_for_one_matching_person() -> None:
    # 위키 회차가 「Leno Ichikawa」로 민팅한 인물을 자막 회차가 AniList 철자 「Reno」로 갈라 세우지 않는다.
    reno = _Cast("c:reno", "Reno Ichikawa", "市川レノ", name_first="Reno", name_last="Ichikawa")
    lines = ["市川レノです", "レノ 来い", *_filler(20)]

    def spelled(cast, registered) -> set[str]:
        _, _, _, table = _table(cast, {1: lines}, 1, registered=registered)
        return {form.english for form in table.forms if form.entity_ref == "c:reno"}

    assert spelled([reno], [RegisteredName("Leno Ichikawa", 1)]) == {"Leno Ichikawa", "Leno", "Ichikawa"}
    # N화 뒤에 공개되는 등록 철자·가면에 연결된 이름은 쓰지 않는다.
    assert spelled([reno], [RegisteredName("Leno Ichikawa", 2)]) == {"Reno Ichikawa", "Reno", "Ichikawa"}
    masked = [RegisteredName("Leno Ichikawa", 1, masked=True)]
    assert spelled([reno], masked) == {"Reno Ichikawa", "Reno", "Ichikawa"}
    # 로마자 흔들림으로 두 사람에게 맞으면 누구의 철자인지 모른다 — AniList 철자를 둔다.
    rival = _Cast("c:rival", "Leno Ichikawa", "市川レーノ", name_first="Leno", name_last="Ichikawa")
    ambiguous = [RegisteredName("Lenno Ichikawa", 1)]
    assert spelled([reno, rival], ambiguous) == {"Reno Ichikawa", "Reno"}  # 「市川」은 둘이 함께 가진 성


KIKORU = _Cast(
    "c:kikoru", "Kikoru Shinomiya", "四ノ宮キコル", role="MAIN", name_first="Kikoru", name_last="Shinomiya"
)
ISAO = _Cast("c:isao", "Isao Shinomiya", "四ノ宮功", name_first="Isao", name_last="Shinomiya")
AOI_K = _Cast("c:aoi-k", "Aoi Kaguragi", "神楽木葵", name_first="Aoi", name_last="Kaguragi")


def test_a_full_name_with_a_reading_in_brackets_is_the_full_name_of_one_person() -> None:
    # 자막은 처음 나온 이름 뒤에 읽기를 단다(「四ノ宮(しのみや)キコル」) — 전체 이름으로 받는다.
    _, _, _, table = _table([KIKORU, ISAO], {1: ["四ノ宮(しのみや)キコル よ", *_filler(20)]}, 1)
    _, _, _, wide = _table([KIKORU, ISAO], {1: ["四ノ宮（しのみや）キコル よ", *_filler(20)]}, 1)

    assert ("Kikoru Shinomiya", "四ノ宮キコル", 1, KIND_FULL) in _forms(table)
    assert _forms(wide) == _forms(table)  # NFKC가 전각 괄호를 반각으로 접는다


def test_a_spaced_kanji_name_with_or_without_readings_is_the_full_name() -> None:
    # 한자 네 글자 이름도 성과 이름 사이를 띄어 쓰면 전체 이름이다. 읽기 괄호는 양쪽 낱말 뒤에 붙을 수 있다.
    plain = _table([AOI_K, KIKORU], {1: ["神楽木 葵です", *_filler(20)]}, 1)[3]
    read = _table([AOI_K, KIKORU], {1: ["神楽木(かぐらぎ) 葵(あおい)です", *_filler(20)]}, 1)[3]

    assert ("Aoi Kaguragi", "神楽木葵", 1, KIND_FULL) in _forms(plain)
    assert ("Aoi Kaguragi", "神楽木葵", 1, KIND_FULL) in _forms(read)


def test_a_split_full_name_needs_one_owner_and_a_clean_boundary() -> None:
    # 같은 원어명이 두 행이면 누구인지 모른다. 앞이 한자라 다른 낱말에 붙은 자리(「大神楽木 葵」)는 이름이
    # 아니다(가나 뒤는 조사·어미 다음이라 경계다).
    twin = _Cast("c:twin", "Aoi Kaguragi", "神楽木葵", name_first="Aoi", name_last="Kaguragi")

    doubled = _table([AOI_K, twin], {1: ["神楽木 葵です", *_filler(20)]}, 1)[3]
    glued = _table([AOI_K], {1: ["大神楽木 葵だろ", *_filler(20)]}, 1)[3]
    particle = _table([AOI_K], {1: ["お前ら神楽木 葵だろ", *_filler(20)]}, 1)[3]

    assert all(form.kind != KIND_FULL for form in doubled.forms)
    assert all(form.kind != KIND_FULL for form in glued.forms)
    assert ("Aoi Kaguragi", "神楽木葵", 1, KIND_FULL) in _forms(particle)


def test_a_no_between_kanji_is_part_of_the_kanji_name_not_kana() -> None:
    # 「四ノ宮功」의 ノ는 한자 이름 안의 글자다 — 전체 이름이 불리면 성만이 아니라 전체 이름이다. 조각
    # 「四ノ宮」은 일본어 어순대로 성이다.
    _, _, _, table = _table([ISAO, KIKORU], {1: ["四ノ宮功 長官だ", *_filler(20)]}, 1)

    assert ("Isao Shinomiya", "四ノ宮功", 1, KIND_FULL) in _forms(table)
    assert all(
        form.kind != KIND_FAMILY or form.japanese == "四ノ宮"
        for form in table.forms
        if form.entity_ref == "c:isao"
    )


JIN = _Cast("c:jin", "Jin Kagemori", "影森ジン", name_first="Jin", name_last="Kagemori")
ASA = _Cast("c:asa", "Asa Kagemori", "影森アサ", name_first="Asa", name_last="Kagemori")
DERA = _Cast(
    "c:dera", "Ryuu Tadera", "田寺竜", alt_names=("Dera (デラ)",), name_first="Ryuu", name_last="Tadera"
)
ROUEI = _Cast("c:rouei", "Rouei Tadera", "田寺朗英", name_first="Rouei", name_last="Tadera")


def test_a_shared_family_name_spoken_enters_as_its_own_row_tied_to_no_one() -> None:
    # 「影森」은 두 인물이 함께 가진 성이다 — 불리면 어느 인물에도 잇지 않은 한 줄로 들어오고, 누구의
    # 이름인지 알려 주는 화자 표시 렌더(known)에서는 빠진다.
    _, _, _, table = _table([JIN, ASA], {1: ["影森の家に行く", *_filler(20)]}, 1)

    assert _forms(table) == {("Kagemori", "影森", 1, KIND_FAMILY)}
    assert ("Kagemori", "影森") in table.shared
    assert [entry.entity_ref for entry in table.entries()] == [None]
    assert "影森" not in table.known()
    assert [row.shared for row in table.prompt_rows()] == [True]


def test_a_guessed_shared_kanji_family_name_needs_an_honorific() -> None:
    # 한자 이름을 2|나머지로 추정한 조각은 호칭 앞에서만 부름이다(「田寺さん」). 「田寺は」는 받지 않는다.
    plain = _table([DERA, ROUEI], {1: ["田寺は来ない", *_filler(20)]}, 1)[3]
    called = _table([DERA, ROUEI], {1: ["田寺さん 待って", *_filler(20)]}, 1)[3]

    assert plain.forms == ()
    assert _forms(called) == {("Tadera", "田寺", 1, KIND_FAMILY)}


def test_a_shared_fragment_whose_owners_spell_it_differently_or_hold_it_mid_name_stays_out() -> None:
    # 철자 키가 둘로 갈리면 누구 철자를 쓸지 모른다. 원어명 가운데 낀 표기는 성인지 이름인지 모른다.
    odd = _Cast("c:odd", "Yoru Kagemura", "影森ヨル", name_first="Yoru", name_last="Kagemura")

    _, _, _, table = _table([JIN, odd], {1: ["影森の家に行く", *_filler(20)]}, 1)

    assert table.forms == ()


def test_a_single_owner_fragment_and_speaker_reveals_are_unchanged_by_shared_rows() -> None:
    # 한 사람만 가진 조각(「ジン」)은 그대로 그 인물 줄이다. 공용 성은 화자 표시로는 열리지 않는다.
    lines = ["(影森)行くぞ", "(影森)急げ", "ジン 来い", *_filler(20)]
    universe, bodies, scans, table = _table([JIN, ASA], {1: lines}, 1)

    assert ("Jin", "ジン", 1, KIND_GIVEN) in _forms(table)
    assert scans[0].labels == ()
    assert set(universe.decide_labels(bodies[0], table).values()) == {"Voice 1"}


SATOKO = _Cast(
    "c:satoko", "Satoko Kirigaya", "桐ケ谷紗都子", role="MAIN", name_first="Satoko", name_last="Kirigaya"
)
MIWAKO = _Cast("c:miwako", "Miwako Kirigaya", "桐ヶ谷美和子", name_first="Miwako", name_last="Kirigaya")


def test_a_family_split_given_name_and_a_ke_variant_full_name_enter_the_table_for_that_person() -> None:
    # 읽기 괄호도 화자 표기도 없는 트랙(CC)이 「紗都子」만 부르면 이름표에 이름이 들어와야 한다 — 같은
    # 라틴 성 「Kirigaya」를 가진 인물들의 공통 앞머리가 성이다. 전체 이름은 자막이 작은 「ヶ」로 적어도 출연
    # 목록 표기(「桐ケ谷紗都子」)로 들어온다.
    episodes = {1: ["紗都子さま おはようございます", *_filler(20)], 2: ["桐ヶ谷紗都子です", *_filler(20)]}

    _, _, _, table = _table([SATOKO, MIWAKO, HANAKO], episodes, 2)

    assert _forms(table) == {
        ("Satoko", "紗都子", 1, KIND_GIVEN),
        ("Satoko Kirigaya", "桐ケ谷紗都子", 2, KIND_FULL),
    }
    assert {entry.entity_ref for entry in table.entries()} == {"c:satoko"}


def test_a_family_only_native_with_a_kanji_link_still_opens_only_the_family_name() -> None:
    # 「一ノ瀬」·「金ケ崎」는 이음 글자를 빼면 한자 두 글자 — 성만 담은 원어명이라 불려도 성만 연다.
    for native, first, last in (("一ノ瀬", "Kaede", "Ichinose"), ("金ケ崎", "Rin", "Kanegasaki")):
        person = _Cast("c:p", f"{first} {last}", native, name_first=first, name_last=last)
        _, _, _, table = _table([person, HANAKO], {1: [f"{native} 来い", *_filler(20)]}, 1)

        assert _forms(table) == {(last, native, 1, KIND_FAMILY)}


def test_a_spaced_full_name_with_a_kana_given_name_needs_the_name_to_end_there() -> None:
    # 뒤 낱말이 가나면 그 뒤가 줄 끝·공백·문장부호·호칭일 때만 전체 이름이다 — 「鷲見 ゆきが降ってる」의
    # ゆき는 눈, 「影森 アサを頼む」는 부름 뒤에 다른 사람이 온 것일 수 있다. 읽기를 단 꼴은 받는다.
    yuki = _Cast("c:yuki", "Yuki Sumi", "鷲見ゆき", name_first="Yuki", name_last="Sumi")
    wataru = _Cast("c:wataru", "Wataru Miyamoto", "宮本わたる", name_first="Wataru", name_last="Miyamoto")

    def full(cast, line):
        _, _, _, table = _table(cast, {1: [line, *_filler(20)]}, 1)
        return {form.english for form in table.forms if form.kind == KIND_FULL}

    assert full([yuki, HANAKO], "鷲見 ゆきが降ってる") == set()
    assert full([wataru, HANAKO], "宮本 わたるか") == set()
    assert full([JIN, ASA], "影森 アサを頼む") == set()
    assert full([JIN, ASA], "影森 アサ!") == {"Asa Kagemori"}
    assert full([yuki, HANAKO], "鷲見 ゆきさん") == {"Yuki Sumi"}
    assert full([yuki, HANAKO], "鷲見 ゆき(ゆき)が来た") == {"Yuki Sumi"}


def test_a_shared_fragment_of_a_separator_native_is_not_split_by_position() -> None:
    # 구분자를 넣은 원어명은 서양 어순일 수 있다(「リン・スミス」 = Lin Smith) — 앞뒤로 성·이름을 정하지
    # 않는다.
    lin = _Cast("c:a", "Lin Smith", "リン・スミス", name_first="Lin", name_last="Smith")
    rin = _Cast("c:b", "Rin Smith", "リン・スミス", name_first="Rin", name_last="Smith")

    _, _, _, table = _table([lin, rin], {1: ["スミス 来い", *_filler(20)]}, 1)

    assert table.forms == ()
