"""작품 선택 — 한 위키에 여러 작품이 같은 회차 번호를 쓸 때 등록 작품의 문서만 고른다(순수 판정).

끼어드는 조건(서로 다른 `series` 값이 한 번호를 다툼)·고르는 규칙(AniList 회차 수 합·첫 방영일과 정확히 한
묶음이 맞음)·멈춤(안 맞음·둘 이상·AniList 결손)을 고정한다. 데이터는 전부 합성(실 소스 0).
"""

from __future__ import annotations

import json
import pathlib
from datetime import date, timedelta

import pytest
from adapters.anilist import AniListSeasonMedia
from pipeline.collect import axis as axis_mod
from pipeline.collect import series_select as ss
from pipeline.collect.types import DISCOVERY_INLINE, DISCOVERY_TITLE_REDIRECT, DiscoveredPage

BROTHERHOOD = "fullmetal alchemist: brotherhood"
FMA_2003 = "fullmetal alchemist (2003 anime)"
START_2009 = date(2009, 4, 5)
START_2003 = date(2003, 10, 4)


def _page(
    title: str,
    number: str | None,
    series: str | None,
    air: date | None = None,
    *,
    discovery: str = DISCOVERY_INLINE,
) -> DiscoveredPage:
    return DiscoveredPage(
        title=title,
        raw_number=number,
        season=None,
        revision="r1",
        discovery=discovery,
        air_date=air.isoformat() if air is not None else None,
        series=series,
    )


def _run(series: str | None, length: int, start: date, label: str) -> list[DiscoveredPage]:
    return [
        _page(f"Episode {n} ({label})", str(n), series, start + timedelta(days=7 * (n - 1)))
        for n in range(1, length + 1)
    ]


def _fma_wiki() -> list[DiscoveredPage]:
    """2003판 5화 + 2009판 6화 + 동음이의 문서 5장(series 없음) — 번호 1~5를 세 문서가 다툰다."""
    disambiguation = [_page(f"Episode {n}", str(n), None) for n in range(1, 6)]
    return [
        *disambiguation,
        *_run(FMA_2003, 5, START_2003, "2003 Anime"),
        *_run(BROTHERHOOD, 6, START_2009, "2009"),
    ]


def _media(
    episodes: int | None, start: date | None, season: int = 1, media_id: int = 5114
) -> AniListSeasonMedia:
    return AniListSeasonMedia(
        season=season,
        media_id=media_id,
        episodes=episodes,
        start_date=start.isoformat() if start is not None else None,
    )


# ── 끼어드는 조건 ─────────────────────────────────────────────────────
def test_needs_selection_when_two_series_claim_the_same_number() -> None:
    assert ss.needs_selection(_fma_wiki()) is True


def test_needs_selection_is_false_without_any_series_field() -> None:
    """운영 위키 형태 — series 칸이 없으면 번호 다툼(부속 문서 /Gallery)이 있어도 끼어들지 않는다."""
    pages = [
        _page("Episode 1", "1", None),
        _page("Episode 1/Gallery", "1", None),
        _page("Episode 2", "2", None),
    ]
    assert ss.needs_selection(pages) is False


def test_needs_selection_is_false_when_contestants_share_one_series() -> None:
    pages = [
        _page("Episode 1", "1", "show"),
        _page("Episode 1/Transcript", "1", None),
        _page("Ep 1", "1", "show"),
    ]
    assert ss.needs_selection(pages) is False


def test_needs_selection_ignores_a_season_renumbered_redirect_to_a_page_with_its_own_number() -> None:
    """「Episode 1 (Season 2)」 → 「Episode 29」는 같은 문서의 별칭이다(프리렌 실측) — 작품 다툼이 아니다."""
    pages = [
        _page("Episode 1", "1", "season one"),
        _page("Episode 29", "29", "season two"),
        _page("Episode 29", "1", "season two", discovery=DISCOVERY_TITLE_REDIRECT),
    ]
    assert ss.needs_selection(pages) is False


def test_needs_selection_when_the_other_series_has_no_series_field_but_aired_years_apart() -> None:
    """한쪽 작품 문서에만 series 칸이 있는 위키 — 칸 없는 제로 문서도 방영일이 7년 떨어져 다른 작품이다."""
    pages = [
        *_run("steins;gate", 3, date(2011, 4, 5), "SG"),
        *_run(None, 2, date(2018, 4, 12), "SG0"),
    ]
    assert ss.needs_selection(pages) is True
    assert ss.contested_ordinals(pages) == (1, 2)


def test_needs_selection_when_pages_without_any_series_field_aired_apart() -> None:
    """series 칸이 아예 없어도 같은 번호를 몇 년 떨어져 방영한 두 문서는 같은 회차가 아니다."""
    pages = [*_run(None, 2, date(2022, 9, 13), "S1"), *_run(None, 2, date(2026, 10, 20), "S2")]
    assert ss.needs_selection(pages) is True


def test_needs_selection_is_false_for_pages_that_aired_within_the_tolerance() -> None:
    """같은 회차를 가리키는 두 문서(실측 원펀맨 「Animated Media」 리다이렉트 — 하루 차이)는 다툼이 아니다."""
    pages = [
        _page("Episode 1", "1", None, date(2015, 10, 5)),
        _page("Animated Media", "1", None, date(2015, 10, 4), discovery=DISCOVERY_TITLE_REDIRECT),
        _page("Episode 1/Image Gallery", "1", None),
    ]
    assert ss.needs_selection(pages) is False


# ── 고름 ────────────────────────────────────────────────────────────
def test_select_series_picks_the_group_matching_anilist_count_and_first_air_date() -> None:
    pages = _fma_wiki()

    selection = ss.select_series(pages, [_media(6, START_2009)])

    assert selection.status == ss.STATUS_APPLIED
    assert selection.series == BROTHERHOOD
    assert selection.basis == ss.BASIS_SERIES
    assert [p.title for p in selection.pages] == [f"Episode {n} (2009)" for n in range(1, 7)]
    assert selection.as_detail()["groups"] == {BROTHERHOOD: 6, FMA_2003: 5}


def test_select_series_keeps_the_chosen_series_specials_for_the_axis_to_exclude() -> None:
    """고른 작품의 특별편(「2β」)·리다이렉트 중복도 그대로 넘긴다 — 제외 목록은 축 정규화가 남긴다."""
    pages = [
        *_run("steins;gate", 3, date(2011, 4, 5), "SG"),
        _page("Ep.02β", "2β", "steins;gate", date(2015, 12, 2)),
        _page("Episode 1 (SG)", "1", "steins;gate", date(2011, 4, 5), discovery=DISCOVERY_TITLE_REDIRECT),
        *_run("steins;gate 0", 2, date(2018, 4, 12), "SG0"),
    ]

    selection = ss.select_series(pages, [_media(3, date(2011, 4, 6), media_id=9253)])

    assert selection.series == "steins;gate"
    assert "Ep.02β" in [p.title for p in selection.pages]
    assert len(selection.pages) == 5


def test_select_series_drops_a_misnumbered_redirect_so_first_found_cannot_misbind() -> None:
    """번호를 잘못 단 리다이렉트(「Episode 14 …」 → 12화 문서)가 먼저 나와도 14화 자리는 진짜 문서다.

    실측 강연금: 그 별칭은 목록 순서 덕에 졌을 뿐이다 — 축 정규화는 같은 번호의 첫 발견 문서를 고른다.
    """
    run = _run(BROTHERHOOD, 14, START_2009, "2009")
    alias = _page("Episode 12 (2009)", "14", BROTHERHOOD, START_2009, discovery=DISCOVERY_TITLE_REDIRECT)
    pages = [alias, *run]

    selection = ss.select_series(pages, [_media(14, START_2009)])
    result = axis_mod.normalize_axis(list(selection.pages))

    assert selection.status == ss.STATUS_APPLIED
    assert alias not in selection.pages
    assert {e.ordinal: e.title for e in result.entries}[14] == "Episode 14 (2009)"


def test_select_series_sums_every_registered_entry_and_takes_the_earliest_start() -> None:
    pages = _fma_wiki()
    media = [_media(3, START_2009), _media(3, START_2009 + timedelta(days=21), season=2, media_id=2)]
    assert ss.select_series(pages, media).series == BROTHERHOOD


def test_select_series_picks_the_registered_series_when_the_other_has_no_series_field() -> None:
    """칸 없는 쪽은 어느 묶음에도 들지 않는다 — 등록과 맞는 묶음(본편)만 남고 제로 문서는 빠진다."""
    pages = [
        *_run(None, 2, date(2018, 4, 12), "SG0"),
        *_run("steins;gate", 3, date(2011, 4, 5), "SG"),
    ]

    selection = ss.select_series(pages, [_media(3, date(2011, 4, 6), media_id=9253)])

    assert selection.status == ss.STATUS_APPLIED
    assert [p.title for p in selection.pages] == [f"Episode {n} (SG)" for n in range(1, 4)]


# ── 멈춤 ────────────────────────────────────────────────────────────
@pytest.mark.parametrize(
    ("media", "reason"),
    [
        ([], ss.REASON_NO_REGISTERED_MEDIA),
        # 항목이 여럿인데 일부 회차 수를 모르면 합을 못 낸다(항목 하나의 미정은 아래 장편 규칙)
        (
            [_media(None, START_2009), _media(4, START_2009 + timedelta(days=70), season=2)],
            ss.REASON_EPISODES_UNKNOWN,
        ),
        ([_media(6, None)], ss.REASON_START_UNKNOWN),
        ([_media(64, START_2009)], ss.REASON_NO_MATCH),  # 회차 수가 어느 묶음과도 다르다
        ([_media(6, START_2009 + timedelta(days=7))], ss.REASON_NO_MATCH),  # 1화 방영일이 한 주 어긋남
    ],
    ids=["no_media", "episodes_unknown", "start_unknown", "count_off", "first_air_off"],
)
def test_select_series_blocks_instead_of_guessing(media: list[AniListSeasonMedia], reason: str) -> None:
    selection = ss.select_series(_fma_wiki(), media)

    assert selection.status == ss.STATUS_BLOCKED
    assert selection.blocked is True
    assert selection.reason == reason
    assert selection.pages == ()


def test_select_series_blocks_when_two_groups_match() -> None:
    """두 작품이 회차 수·첫 방영일까지 같으면 기계가 가를 근거가 없다 — 고르지 않는다."""
    pages = _run("cut a", 4, START_2009, "A") + _run("cut b", 4, START_2009, "B")

    selection = ss.select_series(pages, [_media(4, START_2009)])

    assert selection.reason == ss.REASON_AMBIGUOUS
    assert "cut a" in selection.detail and "cut b" in selection.detail


def test_select_series_rejects_a_group_with_two_pages_on_one_number() -> None:
    """고른 작품 안에서도 한 번호에 문서가 둘이면 어느 쪽이 그 회차인지 모른다."""
    pages = [*_run(BROTHERHOOD, 6, START_2009, "2009"), _page("Episode 3 (2009) recap", "3", BROTHERHOOD)]

    selection = ss.select_series(pages, [_media(6, START_2009)])

    assert selection.reason == ss.REASON_NO_MATCH
    assert selection.groups[0].contested == (3,)


def test_select_series_rejects_a_group_with_numbers_beyond_the_registered_count() -> None:
    """특별편이 정수 번호를 달고 있으면(25화가 OVA) 묶음이 1..N보다 넓어 맞지 않는다 — 조용히 넣지 않는다."""
    pages = _run("steins;gate", 25, date(2011, 4, 5), "SG")
    selection = ss.select_series(pages, [_media(24, date(2011, 4, 6), media_id=9253)])
    assert selection.reason == ss.REASON_NO_MATCH


def test_select_series_blocks_when_no_page_names_its_series() -> None:
    """series 칸이 어디에도 없고 문서명 묶음(「Episode 1 (S1)」·「Episode 1 (S2)」)도 등록(두 시즌 합 4화)과
    맞지 않으면 가를 근거가 없다 — 번호·방영일을 남기고 멈춘다."""
    pages = [*_run(None, 2, date(2022, 9, 13), "S1"), *_run(None, 2, date(2026, 10, 20), "S2")]

    selection = ss.select_series(pages, [_media(4, date(2022, 9, 13))])

    assert (selection.status, selection.reason) == (ss.STATUS_BLOCKED, ss.REASON_NO_SERIES_FIELD)
    assert "Episode 1 (S1)(2022-09-13)" in selection.detail
    assert "Episode 1 (S2)(2026-10-20)" in selection.detail
    assert selection.pages == ()
    # AniList 값이 비어 있어도 사유는 같다 — 묶을 근거가 없다는 것이 먼저다.
    assert ss.select_series(pages, [_media(None, None)]).reason == ss.REASON_NO_SERIES_FIELD


# ── 회차 수를 모르는 장편(등록 항목 하나) ───────────────────────────────
ONE_PIECE = date(1999, 10, 20)
SPECIAL_EDIT = date(2024, 11, 3)


def _one_piece_wiki() -> list[DiscoveredPage]:
    """원피스 위키를 줄인 꼴 — 본편 8화(1999년 시작)와 특별 편집판 3화(2024년 시작)가 1~3화를 다투고, 어느
    문서에도 작품 칸이 없다. 극장판 문서(번호 토큰 없음)가 섞인다."""
    week = timedelta(days=7)
    main = [_page(f"Episode {n}", str(n), None, ONE_PIECE + week * (n - 1)) for n in range(1, 9)]
    edited = [
        _page(f"Episode {n} (Special Edited Version)", str(n), None, SPECIAL_EDIT + week * (n - 1))
        for n in range(1, 4)
    ]
    return [*main, *edited, _page("One Piece Film: Strong World", None, None)]


def test_select_series_with_open_ended_media_picks_the_contiguous_group_matching_the_first_air_date() -> None:
    """AniList가 회차 수를 비운 장편(원피스) — 1화부터 이어지고 1화 방영일이 시작일과 맞는 본편 묶음만
    고른다."""
    pages = _one_piece_wiki()

    selection = ss.select_series(pages, [_media(None, ONE_PIECE, media_id=21)])

    assert ss.needs_selection(pages) is True
    assert selection.status == ss.STATUS_APPLIED
    assert (selection.basis, selection.series) == (ss.BASIS_TITLE_PREFIX, "")
    assert [p.title for p in selection.pages] == [f"Episode {n}" for n in range(1, 9)]
    assert selection.as_detail()["groups"] == {"": 8, "special edited version": 3}
    assert "회차 수 미정" in selection.detail


def test_select_series_with_open_ended_media_blocks_when_two_groups_share_the_first_air_date() -> None:
    """첫 방영일이 같은 묶음이 둘이면 회차 수 없이는 가를 근거가 없다 — 고르지 않는다."""
    week = timedelta(days=7)
    pages = [
        *[_page(f"Cut A - Episode {n}", str(n), None, ONE_PIECE + week * (n - 1)) for n in (1, 2, 3)],
        *[_page(f"Cut B - Episode {n}", str(n), None, ONE_PIECE + week * (n - 1)) for n in (1, 2)],
    ]

    selection = ss.select_series(pages, [_media(None, ONE_PIECE, media_id=21)])

    assert (selection.status, selection.reason) == (ss.STATUS_BLOCKED, ss.REASON_NO_SERIES_FIELD)
    assert "첫 방영일이 맞는 묶음이 둘 이상이다" in selection.detail
    assert selection.pages == ()


def test_select_series_with_open_ended_media_rejects_a_group_with_a_missing_number() -> None:
    """회차 수를 모르면 「1화부터 빈 번호 없이」가 대조의 전부다 — 중간 번호가 빈 묶음은 고르지 않는다."""
    pages = [page for page in _one_piece_wiki() if page.title != "Episode 5"]

    selection = ss.select_series(pages, [_media(None, ONE_PIECE, media_id=21)])

    assert (selection.status, selection.reason) == (ss.STATUS_BLOCKED, ss.REASON_NO_SERIES_FIELD)
    assert "첫 방영일이 맞는 묶음이 없다" in selection.detail
    assert selection.pages == ()


def test_select_series_with_open_ended_media_uses_the_series_field_when_present() -> None:
    """작품 칸이 있는 위키도 같은 규칙 — 회차 수 없이 2009판(1~6화, 2009년 시작)만 1화 방영일이 맞는다."""
    selection = ss.select_series(_fma_wiki(), [_media(None, START_2009)])

    assert (selection.status, selection.basis, selection.series) == (
        ss.STATUS_APPLIED,
        ss.BASIS_SERIES,
        BROTHERHOOD,
    )
    assert [p.title for p in selection.pages] == [f"Episode {n} (2009)" for n in range(1, 7)]


def test_unwired_selection_blocks_with_its_own_reason() -> None:
    selection = ss.unwired()
    assert (selection.status, selection.reason) == (ss.STATUS_BLOCKED, ss.REASON_ANILIST_UNWIRED)


# ── 문서명 앞부분 묶음(series 칸이 아무 문서에도 없는 위키) ─────────────────
EMINENCE_S1 = date(2022, 10, 5)
EMINENCE_S2 = date(2023, 10, 4)
CHIBI_START = date(2022, 10, 26)


def _eminence_wiki(*, chibi_series: str | None = None) -> list[DiscoveredPage]:
    """어둠의 실력자 위키를 줄인 꼴 — 본편 5화(1기 3화·2기 2화, 통산으로 이어 센다)와 꼬마 단편 4화가 1~4화를
    다투고, 어느 문서에도 작품 칸이 없다. 갤러리 부속 문서·시즌 재번호 리다이렉트·틀 문서·극장판이 섞인다."""
    main = [_page(f"Episode {n}", str(n), None, EMINENCE_S1 + timedelta(days=7 * (n - 1))) for n in (1, 2, 3)]
    main += [_page(f"Episode {n}", str(n), None, EMINENCE_S2 + timedelta(days=7 * (n - 4))) for n in (4, 5)]
    chibi = [
        _page(f"Kagejitsu - Episode {n}", str(n), chibi_series, CHIBI_START + timedelta(days=7 * (n - 1)))
        for n in range(1, 5)
    ]
    return [
        _page("Episode 1/Gallery", "1", None),
        *chibi[:2],
        *main,
        *chibi[2:],
        # 「Episode 1 (Season 2)」 → 「Episode 4」(같은 문서의 다른 번호 별칭)
        _page("Episode 4", "1", None, EMINENCE_S2, discovery=DISCOVERY_TITLE_REDIRECT),
        _page("Template:Infobox episode", None, None),
        _page("The Eminence in Shadow Movie: Lost Echoes", None, None),
    ]


EMINENCE_MEDIA = [
    _media(3, EMINENCE_S1, season=1, media_id=130298),
    _media(2, EMINENCE_S2, season=2, media_id=161964),
]


@pytest.mark.parametrize(
    ("title", "prefix"),
    [
        ("Episode 1", ""),
        ("Kagejitsu - Episode 12", "kagejitsu"),
        ("KAGEJITSU:  episode 3", "kagejitsu"),
        ("Shadow Garden – Kagejitsu! Episode 2", "shadow garden kagejitsu"),
        ("That Day (Episode 57)", "that day"),
        ("Episode 01 (Magia Record)", "magia record"),
        ("Episode 20.5 (Magia Record)", "magia record"),
        ("Episode 23β", ""),
        ("Episode 1/Gallery", None),
        ("Episode 1 (2003 Anime)/Transcript", None),
        ("The Eminence in Shadow Movie: Lost Echoes", None),
        ("Template:Infobox episode", None),
        ("S;G (anime) - Ep.01", None),
    ],
    ids=[
        "bare_episode",
        "dash_prefix",
        "colon_case_spaces",
        "inner_punctuation",
        "number_in_parentheses",
        "work_in_trailing_parentheses",
        "recap_number_in_trailing_parentheses",
        "special_suffix_stays_with_main",
        "gallery_subpage",
        "transcript_subpage",
        "movie_without_token",
        "template_without_number",
        "abbreviated_token",
    ],
)
def test_title_prefix_folds_separators_and_case_and_skips_pages_without_an_episode_token(
    title: str, prefix: str | None
) -> None:
    assert ss.title_prefix(title) == prefix


def test_select_series_without_series_field_picks_the_title_prefix_group_matching_anilist() -> None:
    """작품 칸이 없는 위키 — 본편(빈 앞부분, 1~5화)이 등록 합 5화·1화 방영일과 맞고 단편(「kagejitsu」
    1~4화)은 안 맞는다. 부속 문서·별칭 리다이렉트·번호 없는 문서는 넘기지 않는다."""
    pages = _eminence_wiki()

    selection = ss.select_series(pages, EMINENCE_MEDIA)
    result = axis_mod.normalize_axis(list(selection.pages))

    assert ss.needs_selection(pages) is True
    assert selection.status == ss.STATUS_APPLIED
    assert (selection.basis, selection.series) == (ss.BASIS_TITLE_PREFIX, "")
    assert [p.title for p in selection.pages] == [f"Episode {n}" for n in range(1, 6)]
    assert [(e.ordinal, e.title) for e in result.entries] == [(n, f"Episode {n}") for n in range(1, 6)]
    assert selection.as_detail()["groups"] == {"": 5, "kagejitsu": 4}
    assert selection.as_detail()["basis"] == "title_prefix"


def test_select_series_without_series_field_picks_the_group_apart_from_a_parenthesized_work() -> None:
    """번호 뒤 괄호로 작품을 가르는 위키(마도카 위키 「Episode 01 (Magia Record)」) — 괄호가 묶음을 나눠
    본편만 고른다. 괄호를 안 보면 두 작품이 빈 키 한 묶음이 되어 번호 다툼으로 멈춘다."""
    week = timedelta(days=7)
    main_start, side_start = date(2011, 1, 7), date(2020, 1, 4)
    main = [_page(f"Episode {n:02d}", f"{n:02d}", None, main_start + week * (n - 1)) for n in range(1, 4)]
    side = [
        _page(f"Episode {n:02d} (Magia Record)", f"{n:02d}", None, side_start + week * (n - 1))
        for n in range(1, 6)
    ]

    selection = ss.select_series([*main, *side], [_media(3, main_start)])

    assert selection.status == ss.STATUS_APPLIED
    assert (selection.basis, selection.series) == (ss.BASIS_TITLE_PREFIX, "")
    assert [p.title for p in selection.pages] == ["Episode 01", "Episode 02", "Episode 03"]
    assert selection.as_detail()["groups"] == {"": 3, "magia record": 5}


def test_select_series_without_series_field_blocks_when_two_title_prefixes_match() -> None:
    """앞부분만 다른 두 묶음이 회차 수·첫 방영일까지 같으면 고르지 않는다 — 사유는 작품 칸 없음 그대로."""
    week = timedelta(days=7)
    late = START_2009 + timedelta(days=1)  # 하루 늦게 방영한 판 — 허용 오차 안이라 1화 방영일도 등록과 맞는다
    pages = [
        *[_page(f"Cut A - Episode {n}", str(n), None, START_2009 + week * (n - 1)) for n in (1, 2)],
        *[_page(f"Cut B - Episode {n}", str(n), None, late + week * (n - 1)) for n in (1, 2)],
    ]

    selection = ss.select_series(pages, [_media(2, START_2009)])

    assert (selection.status, selection.reason) == (ss.STATUS_BLOCKED, ss.REASON_NO_SERIES_FIELD)
    assert selection.basis == ss.BASIS_TITLE_PREFIX
    assert "둘 이상" in selection.detail
    assert "'cut a'" in selection.detail and "'cut b'" in selection.detail
    assert selection.pages == ()


def test_select_series_without_series_field_blocks_when_no_title_prefix_group_matches() -> None:
    """등록 회차 수가 어느 앞부분 묶음과도 다르면 멈춘다 — 묶음 요약을 상세에 남긴다."""
    selection = ss.select_series(_eminence_wiki(), [_media(20, EMINENCE_S1, media_id=130298)])

    assert (selection.status, selection.reason) == (ss.STATUS_BLOCKED, ss.REASON_NO_SERIES_FIELD)
    assert selection.basis == ss.BASIS_TITLE_PREFIX
    assert {g.series: len(g.ordinals) for g in selection.groups} == {"": 5, "kagejitsu": 4}
    assert "Kagejitsu - Episode 1(2022-10-26)" in selection.detail
    assert selection.pages == ()


@pytest.mark.parametrize(
    "media",
    [[], [_media(None, EMINENCE_S1), _media(2, EMINENCE_S2, season=2, media_id=161964)], [_media(5, None)]],
    ids=["no_media", "episodes_unknown", "start_unknown"],
)
def test_select_series_without_series_field_keeps_its_reason_when_anilist_cannot_be_matched(
    media: list[AniListSeasonMedia],
) -> None:
    """앞부분 묶음이 있어도 대조할 AniList 값이 없으면 멈춘다 — 사유는 종전 그대로(상세에 AniList 결손)."""
    selection = ss.select_series(_eminence_wiki(), media)

    assert (selection.status, selection.reason) == (ss.STATUS_BLOCKED, ss.REASON_NO_SERIES_FIELD)
    assert "AniList" in selection.detail
    assert selection.pages == ()


def test_select_series_uses_the_series_field_and_not_title_prefixes_when_any_page_has_one() -> None:
    """한 문서라도 series 칸이 있으면 그 칸으로만 묶는다 — 앞부분 묶음이면 본편을 골랐을 위키도 칸 묶음이
    맞지 않으면 멈춘다(칸이 먼저다)."""
    selection = ss.select_series(_eminence_wiki(chibi_series="kagejitsu"), EMINENCE_MEDIA)

    assert (selection.status, selection.reason) == (ss.STATUS_BLOCKED, ss.REASON_NO_MATCH)
    assert selection.basis == ss.BASIS_SERIES
    assert {g.series for g in selection.groups} == {"kagejitsu"}


# ── 운영 작품 회귀(발견 엔트리 실측 스냅샷) ─────────────────────────────
_PROD_SNAPSHOT = json.loads(
    (pathlib.Path(__file__).parent / "support" / "prod_discovery_snapshot.json").read_text(encoding="utf-8")
)
_PROD_WORKS = tuple(key for key in _PROD_SNAPSHOT if not key.startswith("__"))


@pytest.mark.parametrize("work", _PROD_WORKS, ids=list(_PROD_WORKS))
def test_production_wiki_discovery_never_triggers_selection_and_keeps_its_axis(work: str) -> None:
    """운영 6작품의 실제 발견 엔트리(진격거·체인소 맨·단다단·프리렌·최애·주술) — 작품 선택이 끼어들지
    않고, 축·제외 목록이 수정 전 산출과 같다. 프리렌의 시즌 재번호 리다이렉트처럼 번호 다툼은 있어도
    series 칸이 없어 종전 첫 발견 우선 그대로여야 한다."""
    row = _PROD_SNAPSHOT[work]
    pages = [
        DiscoveredPage(
            title=title, raw_number=number, season=season, revision="r", discovery=discovery, air_date=air
        )
        for title, number, season, discovery, air in row["pages"]
    ]

    result = axis_mod.normalize_axis(pages)

    assert ss.needs_selection(pages) is False
    assert [[e.ordinal, e.season, e.in_season_no, e.title] for e in result.entries] == row["expected_axis"]
    assert [[x.title, x.reason, x.raw_number, x.ordinal] for x in result.excluded] == row["expected_excluded"]
