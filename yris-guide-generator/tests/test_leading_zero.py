"""위키 0화를 AniList가 1화로 센 등록 항목 — 그 한 화를 빼는 조건(네 방영일의 한 칸 밀린 대응)과 빼지 않는
경우(원천이 갈리지 않음·근거 부족·애매함)를 고정한다. 데이터는 전부 합성(실 소스 0).
"""

from __future__ import annotations

from datetime import date, timedelta

import pytest
from adapters.anilist import AniListSeasonMedia
from pipeline.collect import leading_zero as lz
from pipeline.collect import series_select as ss
from pipeline.collect.types import DISCOVERY_INLINE, DISCOVERY_TITLE_REDIRECT, DiscoveredPage

WEEK = timedelta(days=7)
ZERO = date(2015, 1, 8)  # 위키 0화(해외 표기일)
FIRST = date(2015, 1, 15)  # 위키 1화
ANILIST_START = date(2015, 1, 9)  # AniList 1화(= 위키 0화, 일본 방영일)
FLAT_ZERO = date(2017, 4, 6)


def _page(
    title: str, number: str | None, air: date | None, *, discovery: str = DISCOVERY_INLINE
) -> DiscoveredPage:
    return DiscoveredPage(
        title=title,
        raw_number=number,
        season=None,
        revision="r1",
        discovery=discovery,
        air_date=air.isoformat() if air is not None else None,
    )


def _work(prefix: str, zero: date | None, first: date, length: int) -> list[DiscoveredPage]:
    pages = [_page(f"{prefix} Episode 0", "0", zero)] if zero is not None else []
    episodes = [_page(f"{prefix} Episode {n}", str(n), first + WEEK * (n - 1)) for n in range(1, length + 1)]
    return pages + episodes


def _saekano_wiki() -> list[DiscoveredPage]:
    """사에카노 위키를 줄인 꼴 — 1기(0화 + 1~4화)와 ♭(0화 + 1~3화)가 한 위키에서 1~3화를 다툰다."""
    return [
        *_work("Saenai Heroine no Sodatekata", ZERO, FIRST, 4),
        *_work("Saenai Heroine no Sodatekata Flat", FLAT_ZERO, FLAT_ZERO + timedelta(days=8), 3),
    ]


def _media(
    episodes: int | None = 5,
    start: date | None = ANILIST_START,
    dates: tuple[date | None, ...] | None = None,
    *,
    aired: int | None = None,
) -> AniListSeasonMedia:
    if dates is None:
        dates = tuple(ANILIST_START + WEEK * i for i in range(episodes or 0))
    return AniListSeasonMedia(
        season=1,
        media_id=20657,
        episodes=episodes,
        start_date=start.isoformat() if start is not None else None,
        status="FINISHED",
        aired_episodes=aired if aired is not None else episodes,
        aired_dates=tuple(d.isoformat() if d is not None else None for d in dates),
    )


def test_discount_drops_the_anilist_episode_that_is_the_wiki_episode_zero() -> None:
    """AniList 1화(01-09)가 위키 0화(01-08), AniList 2화(01-16)가 위키 1화(01-15)다 — 한 화를 빼고 시작일·
    방영일 목록을 2화부터로 옮긴다."""
    adjusted, hits = lz.discount([_media()], _saekano_wiki())

    (item,) = adjusted
    assert (item.episodes, item.aired_episodes, item.start_date) == (4, 4, "2015-01-16")
    assert item.aired_dates == ("2015-01-16", "2015-01-23", "2015-01-30", "2015-02-06")
    assert [hit.as_detail() for hit in hits] == [
        {
            "season": 1,
            "media_id": 20657,
            "page": "Saenai Heroine no Sodatekata Episode 0",
            "episodes": [5, 4],
            "start_date": ["2015-01-09", "2015-01-16"],
        }
    ]


def test_discount_lets_series_selection_pick_the_work_and_the_axis_keep_episode_zero_out() -> None:
    """뺀 항목으로는 1기 묶음(1~4화·1화 01-15)이 맞는다 — 빼기 전에는 맞는 묶음이 없어 멈춘다."""
    pages = _saekano_wiki()

    before = ss.select_series(pages, [_media()])
    adjusted, _ = lz.discount([_media()], pages)
    after = ss.select_series(pages, adjusted)

    assert before.blocked is True
    assert after.status == ss.STATUS_APPLIED
    assert after.series == "saenai heroine no sodatekata"
    assert after.pages[0].title == "Saenai Heroine no Sodatekata Episode 0"


@pytest.mark.parametrize(
    ("pages", "media"),
    [
        # 극장 특전·총집편 0화 — 방영일이 시작일과 멀다(②).
        (_work("Show", ANILIST_START - timedelta(days=200), ANILIST_START, 4), _media(4)),
        # AniList가 0화를 세지 않는다 — 위키 1화가 시작일과 맞는다(③). 0화는 이틀 앞선 선행 특집.
        (_work("Show", ANILIST_START - timedelta(days=2), ANILIST_START, 4), _media(4)),
        # 0화·1화를 같은 날 냈다 — 어느 쪽이 AniList 1화인지 모른다(③).
        (_work("Show", ANILIST_START, ANILIST_START, 4), _media(5)),
        # AniList 2화 방영일을 모른다(①).
        (_saekano_wiki(), _media(5, dates=(ANILIST_START, None, None, None, None))),
        # AniList 2화가 위키 1화와 안 맞는다 — 2주 휴방 뒤 2화(④).
        (_saekano_wiki(), _media(5, dates=tuple(ANILIST_START + WEEK * (i + 1) for i in range(5)))),
        # 회차 수를 모르는 장편(①).
        (_work("Show", ANILIST_START, FIRST, 4), _media(None, dates=(ANILIST_START, FIRST))),
        # 시작일을 모른다(①).
        (_saekano_wiki(), _media(5, start=None)),
        # 0화가 없다.
        (_work("Show", None, FIRST, 4), _media(5)),
    ],
    ids=[
        "special_far_from_start",
        "anilist_starts_at_wiki_episode_one",
        "zero_and_one_same_day",
        "anilist_second_date_unknown",
        "anilist_second_date_disagrees",
        "open_ended_media",
        "anilist_start_unknown",
        "no_episode_zero",
    ],
)
def test_discount_keeps_the_media_unless_both_sources_shift_by_one_episode(
    pages: list[DiscoveredPage], media: AniListSeasonMedia
) -> None:
    adjusted, hits = lz.discount([media], pages)

    assert adjusted == [media]
    assert hits == ()


def test_discount_keeps_the_media_when_two_episode_zero_pages_qualify() -> None:
    """같은 날 0화가 두 묶음에 있다 — 어느 쪽이 등록 작품인지 가를 근거가 없다(⑤)."""
    pages = [*_work("Cut A", ZERO, FIRST, 4), *_work("Cut B", ZERO, FIRST, 4)]

    adjusted, hits = lz.discount([_media()], pages)

    assert adjusted == [_media()]
    assert hits == ()


def test_discount_ignores_episode_numbers_reached_through_a_redirect() -> None:
    """리다이렉트로 들어온 번호 0(다른 문서의 별칭)은 0화 문서로 세지 않는다."""
    pages = [
        _page("Recap Special", "0", ZERO, discovery=DISCOVERY_TITLE_REDIRECT),
        *_work("Show", None, FIRST, 4),
    ]

    adjusted, hits = lz.discount([_media()], pages)

    assert adjusted == [_media()]
    assert hits == ()


def test_discount_checks_each_registered_entry_on_its_own() -> None:
    """등록 항목이 여럿이면 0화와 맞는 항목만 뺀다 — 다른 시즌 항목은 그대로."""
    later = AniListSeasonMedia(
        season=2,
        media_id=21000,
        episodes=3,
        start_date="2016-01-08",
        status="FINISHED",
        aired_episodes=3,
        aired_dates=("2016-01-08", "2016-01-15", "2016-01-22"),
    )

    adjusted, hits = lz.discount([_media(), later], _saekano_wiki())

    assert [(m.season, m.episodes) for m in adjusted] == [(1, 4), (2, 3)]
    assert adjusted[1] is later
    assert [hit.media_id for hit in hits] == [20657]
