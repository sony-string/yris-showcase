"""Fandom 회차 인포박스 파싱 — 위키마다 다른 틀 이름·번호 표기·방영일 칸·제목 자리를 흡수한다.

실측(2026-09-16, 인기·최신작 51개 위키 전수): 축이 안 서거나 TMDB 결합이 0이던 위키의 원인은 전부
인포박스 읽기 쪽이었다 — 블리치는 틀 이름이 `Bleach Wiki:Episode Template`이라 인포박스로 안 보였고,
체인소맨·마슐은 title 노드가 문서명 「Episode 1」을 되풀이해 진짜 제목이 위키텍스트 `ep title`·본문 첫
굵은 글씨에만 있었으며, 불꽃소방대는 방영일 키가 `japan`이었다. 나루토는 번호가 「Naruto #116」 형태인데
같은 칸을 질풍전·보루토가 각자 번호로 쓰므로 읽지 않는다(세 축이 한 좌표를 다툰다).

여기서 고정하는 계약:
  ① 틀 이름에 「episode」가 단어로 들어가면 마지막 순위로 인포박스다.
  ② 번호는 선행 숫자 → 기호로 시작하는 `#N` → (둘 다 어느 키에도 없을 때만) 「Episode N」 순으로 읽고,
     이름이 앞에 붙은 번호·숫자 없는 값은 번호가 아니다. 시즌은 렌더 값 전체가 「Season N」이어도 읽는다.
  ③ 방영일 별칭은 **날짜로 읽히는 첫 값**이다 — 이름만 맞는 다른 축의 값은 건너뛴다. 연도가 앞에 오는
     표기는 다른 형식이 다 실패할 때만 읽는다. 번호 뒤 특별편 접미(23β·25-OVA)는 토큰에 붙여 넘긴다.
  ④ 렌더 값의 블록 닫힘은 줄 경계다(다중 방영일이 붙어 첫 날짜를 잃지 않는다).
  ⑤ 제목은 렌더 title 노드(문서명 되풀이 제외) → 원제 별칭(틀·날짜 거부) → 본문 첫 굵은 글씨.
"""

from __future__ import annotations

from adapters.http_fandom import (
    _air_date,
    _air_date_from_text,
    _clean_title,
    _episode_title,
    _infobox_number,
    _infobox_tier,
    _InfoboxFields,
    _lead_bold_title,
    _plain_text,
    _season,
    _series,
    _title_number,
)

_CHAINSAW_WIKITEXT = (
    "{{Episode Infobox\n|season number = 1\n|ep number = 1\n|ep title = Dog & Chainsaw\n"
    "|air date = October 11, 2022 <small>(Oct 12, at 00:00)</small>\nOctober 25, 2022 (English Dub)\n}}"
    "{{nihongo|'''Dog & Chainsaw'''|犬とチェンソー| Inu to Chensō}} is the first episode of the "
    "[[Chainsaw Man (Anime)|Chainsaw Man]] anime series.\n\n==Synopsis==\nDenji is a teenager."
)
_MASHLE_WIKITEXT = (
    "{{Episode\n|season=1\n|episode=1\n|airdate=April 7, 2023\nMay 26, 2023 (English Dub)\n}}\n"
    "'''Mash Burnedead and the Body of the Gods''' is the first episode of the [[Mashle (Anime)|Mashle]]"
    " anime.\n\n==Synopsis==\n'''Not this one''' appears after the heading."
)


# ── ① 틀 인식 ─────────────────────────────────────────────────────────
def test_a_template_named_with_the_word_episode_is_an_infobox_of_last_resort() -> None:
    assert _infobox_tier("template:bleach wiki:episode template") == 3
    assert _infobox_tier("episode header") == 3
    assert _infobox_tier("infobox/episode") == 0  # 종전 티어는 그대로 앞선다
    assert _infobox_tier("navigation/episodes") is None  # 「episodes」는 그 단어가 아니다
    assert _infobox_tier("nihongo") is None


# ── ② 번호 ────────────────────────────────────────────────────────────
def test_number_reads_a_hash_prefixed_value_and_the_wider_parameter_names() -> None:
    assert _infobox_number({"episode": "#116"}) == "116"
    assert _infobox_number({"episodenumber": "104"}) == "104"
    assert _infobox_number({"ep number": "1"}) == "1"


def test_number_rejects_values_without_a_number_or_with_a_series_name_in_front() -> None:
    assert _infobox_number({"episode": "No"}) is None  # 나루토 위키의 질풍전·보루토 문서
    assert _infobox_number({"episode": "Season 2, Episode 5"}) is None  # 어느 숫자인지 못 가린다
    # 이름이 앞에 붙은 번호는 그 작품의 축이지 이 위키의 단일 축이 아니다(나루토·질풍전·보루토 혼재).
    assert _infobox_number({"episode": "Naruto  #116   ( Watch Online )"}) is None
    assert _infobox_number({"episode": "Boruto #1 (Watch Online)"}) is None


def test_number_reads_the_worded_form_only_when_no_bare_number_exists() -> None:
    """렌더가 맨 숫자를 「Episode 1」로 바꿔 싣는 위키(엣지러너) — 맨 숫자·#N이 없을 때만 읽는다."""
    assert _infobox_number({"episode": "Episode 1"}) == "1"
    assert _infobox_number({"ep": "Ep. 7"}) == "7"
    # 다른 키에 맨 숫자가 있으면 그쪽이 이긴다(종전 위키의 값은 그대로).
    assert _infobox_number({"episode": "Episode 5", "no": "30"}) == "30"
    assert _infobox_number({"episode": "Season 2, Episode 5"}) is None  # 단어 꼴도 값 머리에서만


def test_number_keeps_a_special_suffix_attached_so_the_axis_can_exclude_it() -> None:
    """「23β」·「25-OVA」·「24-SP」 — 앞 숫자만 떼면 특별편이 정규 회차 자리를 다툰다(슈타인즈 게이트)."""
    assert _infobox_number({"episodenumber": "23β\n(23 alternative)"}) == "23β"
    assert _infobox_number({"episodenumber": "25-OVA"}) == "25-OVA"
    assert _infobox_number({"episodenumber": "24-SP<br><small>(13.5)</small>"}) == "24-SP"
    assert _title_number("Episode 23β: Upon the Interface of the Missing Link") == "23β"
    assert _title_number("Episode 25-SP: Egoistic Poriomania") == "25-SP"
    # 접미가 아닌 꼴은 종전 읽기 그대로 — 영문 한 글자·하이픈 + 숫자·공백 뒤 괄호.
    assert _infobox_number({"episode": "12a"}) == "12"
    assert _infobox_number({"episode": "1-2"}) == "1"
    assert _infobox_number({"episode": "5 (Season 2)"}) == "5"
    assert _title_number("Episode 12") == "12"


def test_title_number_trailing_apostrophe_or_prime_kept_attached_as_special_token() -> None:
    """에반게리온 「Episode 25'」(극장판 대체 회차) — 따옴표까지 한 토큰으로 넘겨 축이 특별편으로 뺀다."""
    assert _title_number("Episode 25'") == "25'"
    assert _title_number("Episode 26\u2032") == "26\u2032"
    assert _infobox_number({"episode": "25'"}) == "25'"
    # 따옴표 뒤에 글자가 바로 이어지면(소유격) 접미가 아니다 — 종전 읽기 그대로.
    assert _title_number("Episode 5's Special") == "5"
    assert _title_number("Episode 25") == "25"


def test_series_reads_the_render_value_or_the_wikitext_link_target() -> None:
    """작품 칸 — 렌더 source 값 우선, 없으면 위키텍스트 첫 링크 대상. 대소문자·공백은 접는다."""
    assert _series(_InfoboxFields(by_source={"series": "Fullmetal Alchemist: Brotherhood"})) == (
        "fullmetal alchemist: brotherhood"
    )
    linked = _InfoboxFields(
        wikitext={"series": "''[[Fullmetal Alchemist (2003 Anime)|Fullmetal Alchemist]]''"}
    )
    assert _series(linked) == "fullmetal alchemist (2003 anime)"
    assert _series(_InfoboxFields(wikitext={"series": "Steins;Gate"})) == "steins;gate"
    assert _series(_InfoboxFields(wikitext={"title": "x"})) is None  # 칸 없는 위키(운영 작품 전부)


def test_season_reads_the_worded_render_value_but_not_other_axes() -> None:
    page: dict[str, object] = {"pageprops": {}}
    assert _season(page, _InfoboxFields(by_source={"season": "Season 1"})) == 1
    assert _season(page, _InfoboxFields(by_source={"season": "2"})) == 2
    assert _season(page, _InfoboxFields(by_source={"season": "Season 3 Part 2"})) is None
    # 위키텍스트는 시즌 소싱에서 계속 배제한다(렌더 source 축만).
    assert _season(page, _InfoboxFields(wikitext={"season": "Season 1"})) is None


# ── ③ 방영일 ──────────────────────────────────────────────────────────
def test_air_date_skips_an_alias_whose_value_is_not_a_date() -> None:
    fields = _InfoboxFields(
        by_source={"japan": "森羅 日下部、入隊"},  # 이름만 방영일 별칭인 제목 칸
        wikitext={"japan": "July 6, 2019"},
    )
    assert _air_date(fields) == "2019-07-06"


def test_air_date_reads_a_year_first_value_only_after_the_other_forms() -> None:
    """「2009 April 5」(강철의 연금술사) — 앞 세 형식이 다 실패할 때만 읽는다."""
    assert _air_date_from_text("2009 April 5 ") == "2009-04-05"
    assert _air_date(_InfoboxFields(wikitext={"japan airdate": "2009 April 26"})) == "2009-04-26"
    # 종전 형식이 읽히는 값은 그 형식 그대로(연도 앞 꼴이 끼어들지 않는다).
    assert _air_date_from_text("April 5, 2011") == "2011-04-05"
    assert _air_date_from_text("5 April 2011") == "2011-04-05"


def test_air_date_reads_the_bleach_and_naruto_parameter_names() -> None:
    assert _air_date(_InfoboxFields(wikitext={"japair": "November 22, 2006"})) == "2006-11-22"
    assert _air_date(_InfoboxFields(by_source={"japanese airdate": "January 05, 2005"})) == "2005-01-05"


# ── ④ 렌더 값의 줄 경계 ───────────────────────────────────────────────
def test_block_closers_separate_multiple_air_dates_so_the_first_one_is_read() -> None:
    rendered = "<div>April 7, 2023</div><div>May 26, 2023 (English Dub)</div>"
    assert _plain_text(rendered) == "April 7, 2023\nMay 26, 2023 (English Dub)"
    assert _air_date_from_text(_plain_text(rendered)) == "2023-04-07"


def test_air_date_all_annotated_skips_premiere_and_screening_for_the_broadcast_date() -> None:
    """리제로 51화(3기 첫 회) — 시사회·선행 상영 날짜가 앞에 있어도 정규 방송일을 고른다.

    첫 날짜(2024-07-05)를 고르면 시즌 첫 회차 방영일이 AniList 시작일(2024-10-02)과 석 달 어긋나 시즌
    채움이 멈추고 축 전체가 시즌을 잃는다.
    """
    rendered = (
        "<small>July 5, 2024 (Premiere) (Anime Expo)</small><br><small>August 30, 2024 "
        "(Japan early screening)</small><br>October 2, 2024 (Broadcast)"
    )
    assert _air_date_from_text(_plain_text(rendered)) == "2024-10-02"
    assert _air_date(_InfoboxFields(wikitext={"air date": _plain_text(rendered)})) == "2024-10-02"


def test_air_date_all_annotated_tv_premiere_is_a_broadcast_not_a_pre_air_event() -> None:
    """「(TV Premiere)」는 방송 첫 회 표기다 — 앞선 행사 상영을 건너뛰고 그 날짜를 고른다."""
    assert _air_date_from_text("March 1, 2020 (Festival screening)\nApril 4, 2020 (TV Premiere)") == (
        "2020-04-04"
    )


def test_air_date_all_annotated_without_pre_air_event_keeps_the_first_date() -> None:
    """방송 전 사건이 아닌 주석끼리는 종전대로 앞선 날짜 — 일본 방영일 다음 영어 더빙이면 일본 쪽."""
    assert _air_date_from_text("January 1, 2020 (Japan)\nMarch 1, 2020 (English dub)") == "2020-01-01"


def test_air_date_all_pre_air_events_falls_back_to_the_first_date() -> None:
    """전부 방송 전 사건이면 더 고를 근거가 없다 — 첫 날짜(종전 거동)."""
    assert _air_date_from_text("July 5, 2024 (Premiere)\nAugust 30, 2024 (Early screening)") == "2024-07-05"


def test_air_date_unannotated_segment_still_wins_over_any_annotated_one() -> None:
    """주석 없는 구간이 있으면 그것이 정규 방영일이다 — 주석의 성격과 무관(주술회전 실측 그대로)."""
    assert _air_date_from_text("September 19, 2020 (Early Screening)\nOctober 3, 2020") == "2020-10-03"
    assert _air_date_from_text("October 2, 2020 (Broadcast)\nOctober 3, 2020") == "2020-10-03"


# ── ⑤ 제목 ────────────────────────────────────────────────────────────
def test_a_render_title_that_repeats_the_page_name_falls_through_to_the_wikitext_alias() -> None:
    fields = _InfoboxFields(title="Episode 1", wikitext={"ep title": "Dog & Chainsaw"})
    assert _episode_title(fields, _CHAINSAW_WIKITEXT) == "Dog & Chainsaw"


def test_the_lead_bold_phrase_is_the_last_resort_title() -> None:
    fields = _InfoboxFields(title="Episode 1")  # 별칭 없음 — 본문 도입부만 남는다
    assert _episode_title(fields, _MASHLE_WIKITEXT) == "Mash Burnedead and the Body of the Gods"


def test_the_lead_bold_phrase_ignores_the_infobox_and_stops_at_the_first_heading() -> None:
    assert _lead_bold_title(_MASHLE_WIKITEXT) == "Mash Burnedead and the Body of the Gods"
    assert _lead_bold_title("{{Episode\n|x='''inside'''\n}}\n\n==Plot==\n'''after''' heading") is None


def test_a_real_render_title_is_kept_and_cleaned_of_quotes_and_edit_links() -> None:
    assert _clean_title('"Enter: Naruto Uzumaki!"edit') == "Enter: Naruto Uzumaki!"
    fields = _InfoboxFields(title="Endings and Beginnings", wikitext={"name of episode": "Other"})
    assert _episode_title(fields, "") == "Endings and Beginnings"


def test_alias_values_that_are_templates_or_dates_are_not_titles() -> None:
    fields = _InfoboxFields(
        title=None, by_label={"name": "November 24, 2007"}, wikitext={"title": "{{PAGENAME}}"}
    )
    assert _episode_title(fields, "'''{{PAGENAME}}''' is the fifth episode.\n==Summary==\n") is None


def test_a_placeholder_render_title_survives_when_nothing_better_exists() -> None:
    assert _episode_title(_InfoboxFields(title="Episode 7"), "") == "Episode 7"


def test_quotes_are_stripped_only_when_they_wrap_the_whole_title() -> None:
    assert _clean_title('"Lonely Rolling Bocchi"') == "Lonely Rolling Bocchi"
    assert _clean_title("\u201cReborn\u201d") == "Reborn"
    assert _clean_title("The Legendary Family! 'Liar Noland'") == "The Legendary Family! 'Liar Noland'"
    inner_quotes = 'A New Crewmate! - The Musician "Humming Brook"'
    assert _clean_title(inner_quotes) == inner_quotes  # 끝 따옴표만 있어도 짝이 아니면 제목의 일부다
