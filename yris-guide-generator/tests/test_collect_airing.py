"""방영 중 경로(`pipeline.collect.airing`) — 등록 열거·열거 축·방영 중 꼬리·좌표 가드(순수 함수).

AniList 방영분 셈(`adapters.anilist`)도 여기서 고정한다 — 열거 축의 번호가 그 셈에서 나온다.
"""

from __future__ import annotations

from dataclasses import replace
from datetime import date, timedelta

import pytest
from adapters.anilist import AniListAdapter, AniListSeasonMedia
from adapters.base import Provenance
from pipeline.collect import airing
from pipeline.collect.types import AxisEntry, AxisResult, DiscoveredPage

from tests.support.wiki_fixtures import FakeTransport, no_sleep

SBR_START = date(2026, 3, 19)


def _media(
    season: int,
    media_id: int,
    aired: int | None,
    dates: tuple[str | None, ...] = (),
    *,
    status: str = "FINISHED",
    episodes: int | None = None,
    start: str | None = "2026-03-19",
) -> AniListSeasonMedia:
    return AniListSeasonMedia(
        season=season,
        media_id=media_id,
        episodes=episodes if episodes is not None else aired,
        start_date=start,
        status=status,
        aired_episodes=aired,
        aired_dates=dates,
    )


def _sbr_media() -> list[AniListSeasonMedia]:
    """스틸 볼 런 등록 형태 — 1화 특별 편성 항목 + 본편 항목(방영 중, 4화까지 방영)."""
    return [
        _media(1, 190327, 1, ("2026-03-19",)),
        _media(
            1,
            210482,
            4,
            ("2026-03-26", "2026-04-02", "2026-04-09", "2026-04-16"),
            status="RELEASING",
            episodes=11,
            start="2026-03-26",
        ),
    ]


def _page(title: str, number: str | None, season: int | None, air: str | None) -> DiscoveredPage:
    return DiscoveredPage(title=title, raw_number=number, season=season, revision="r1", air_date=air)


def _entry(ordinal: int, season: int | None, in_season: int | None, *, air: str | None = None) -> AxisEntry:
    return AxisEntry(
        ordinal=ordinal,
        season=season,
        in_season_no=in_season,
        title=f"Episode {ordinal}",
        provenance=Provenance(source="fandom", revision="r1"),
        air_date=air,
    )


# ── AniList 방영분 셈 ────────────────────────────────────────────────
@pytest.mark.parametrize(
    ("row", "aired"),
    [
        ({"status": "FINISHED", "episodes": 12}, 12),
        ({"status": "RELEASING", "episodes": 11, "next_airing_episode": 5}, 4),
        ({"status": "RELEASING", "episodes": None, "aired": [[1, "2026-03-26"], [2, "2026-04-02"]]}, 2),
        ({"status": "HIATUS", "episodes": 24, "next_airing_episode": 9}, 8),
        ({"status": "NOT_YET_RELEASED", "episodes": 12}, 0),
        ({"status": None, "episodes": 12}, None),
        ({"status": "RELEASING", "episodes": 12}, None),
        # 중단된 항목의 회차 수는 계획 수다 — 방영된 일정으로만 센다.
        ({"status": "CANCELLED", "episodes": 12, "aired": [[1, "2026-03-26"], [2, "2026-04-02"]]}, 2),
        ({"status": "CANCELLED", "episodes": 12}, None),
    ],
    ids=[
        "finished",
        "releasing_next",
        "releasing_schedule",
        "hiatus",
        "not_yet",
        "status_unknown",
        "no_basis",
        "cancelled_schedule",
        "cancelled_without_schedule",
    ],
)
def test_anilist_season_media_counts_aired_episodes_by_status(
    row: dict[str, object], aired: int | None
) -> None:
    """방영분은 상태마다 근거가 다르고, 근거가 없으면 모른다(None) — 회차를 지어내지 않는다."""
    transport = FakeTransport(
        responses={
            "anilist_season_media": {
                "media": [{"season": 1, "media_id": 7, "start_date": "2026-03-26", **row}]
            }
        }
    )
    [media] = AniListAdapter(transport, backoff=no_sleep()).fetch_season_media()
    assert media.aired_episodes == aired


def test_anilist_season_media_fills_the_first_air_date_from_the_start_date_only() -> None:
    """일정에 없는 회차의 방영일은 비운다 — 1화만 시작일로 메운다(시작일이 곧 1화 방영일)."""
    transport = FakeTransport(
        responses={
            "anilist_season_media": {
                "media": [
                    {
                        "season": 1,
                        "media_id": 7,
                        "episodes": 3,
                        "start_date": "2026-03-26",
                        "status": "FINISHED",
                        "aired": [[3, "2026-04-09"]],
                    }
                ]
            }
        }
    )
    [media] = AniListAdapter(transport, backoff=no_sleep()).fetch_season_media()
    assert media.aired_dates == ("2026-03-26", None, "2026-04-09")


# ── 등록 열거 ────────────────────────────────────────────────────────
def test_enumerate_aired_numbers_registered_media_in_order_from_one() -> None:
    enumeration = airing.enumerate_aired(_sbr_media())

    assert not enumeration.refused
    assert [(e.ordinal, e.season, e.in_season_no, e.air_date, e.media_id) for e in enumeration.episodes] == [
        (1, 1, 1, "2026-03-19", 190327),
        (2, 1, 2, "2026-03-26", 210482),
        (3, 1, 3, "2026-04-02", 210482),
        (4, 1, 4, "2026-04-09", 210482),
        (5, 1, 5, "2026-04-16", 210482),
    ]


def test_enumerate_aired_restarts_in_season_numbers_per_registered_season() -> None:
    enumeration = airing.enumerate_aired([_media(1, 1, 2), _media(2, 2, 2, start="2026-07-01")])
    assert [(e.ordinal, e.season, e.in_season_no) for e in enumeration.episodes] == [
        (1, 1, 1),
        (2, 1, 2),
        (3, 2, 1),
        (4, 2, 2),
    ]


@pytest.mark.parametrize(
    ("media", "reason"),
    [
        ([], airing.REASON_NO_REGISTERED_MEDIA),
        ([_media(1, 1, None, status="RELEASING")], airing.REASON_AIRED_UNKNOWN),
        (
            [_media(1, 1, 3, status="RELEASING", episodes=12), _media(2, 2, 1)],
            airing.REASON_EARLIER_MEDIA_AIRING,
        ),
        ([_media(1, 1, 3, episodes=12), _media(2, 2, 1)], airing.REASON_EARLIER_MEDIA_AIRING),
    ],
    ids=["no_media", "aired_unknown", "earlier_releasing", "earlier_short"],
)
def test_enumerate_aired_refuses_when_the_numbering_cannot_be_known(
    media: list[AniListSeasonMedia], reason: str
) -> None:
    """앞 항목이 덜 방영됐으면 뒤 항목 회차의 번호를 정할 수 없다 — 세지 않는다."""
    enumeration = airing.enumerate_aired(media)
    assert enumeration.refused
    assert enumeration.reason == reason
    assert enumeration.episodes == ()


@pytest.mark.parametrize(
    "later",
    [
        _media(2, 2, 0, status="NOT_YET_RELEASED", episodes=12, start=None),
        _media(2, 2, 0, status="NOT_YET_RELEASED", episodes=None, start=None),
    ],
    ids=["planned_count", "unknown_count"],
)
def test_enumerate_aired_counts_an_airing_cour_ahead_of_a_preregistered_sequel(
    later: AniListSeasonMedia,
) -> None:
    """다음 쿨을 방영 전에 미리 등록해도(방영분 0) 방영 중인 앞 쿨은 그대로 센다 — 번호가 다툴 일이 없다."""
    media = [_media(1, 1, 3, status="RELEASING", episodes=12), later]

    enumeration = airing.enumerate_aired(media)

    assert not enumeration.refused
    numbered = [(e.ordinal, e.season, e.in_season_no) for e in enumeration.episodes]
    assert numbered == [(1, 1, 1), (2, 1, 2), (3, 1, 3)]
    # 시작일 모르는 방영 전 항목은 창을 정하지 않는다.
    assert airing.earliest_start(media) == date(2026, 3, 19)


def test_enumerate_aired_continues_after_a_cancelled_item() -> None:
    """중단된 항목은 방영된 데까지가 전부다 — 계획 회차 수가 더 커도 뒤 항목 번호를 이어 센다."""
    media = [
        _media(1, 1, 3, status="CANCELLED", episodes=12),
        _media(2, 2, 2, status="RELEASING", episodes=12),
    ]

    enumeration = airing.enumerate_aired(media)

    assert [(e.ordinal, e.season, e.in_season_no) for e in enumeration.episodes] == [
        (1, 1, 1),
        (2, 1, 2),
        (3, 1, 3),
        (4, 2, 1),
        (5, 2, 2),
    ]


# ── 처음 온보딩의 신호 ──────────────────────────────────────────────
@pytest.mark.parametrize(
    ("seasons", "registered", "expected"),
    [
        ((1, 2), (), False),
        ((1, 2), (1, 2), False),
        ((1, 2, 6), (1, 1), True),
        ((1, None), (1,), False),
    ],
    ids=["not_injected", "all_registered", "extra_seasons", "unknown_season"],
)
def test_wiki_has_unregistered_seasons_only_on_a_season_outside_the_registration(
    seasons: tuple[int | None, ...], registered: tuple[int, ...], expected: bool
) -> None:
    entries = [_entry(n, season, 1) for n, season in enumerate(seasons, start=1)]
    assert airing.wiki_has_unregistered_seasons(entries, registered) is expected


@pytest.mark.parametrize(
    ("first_air", "expected"),
    [
        ("2026-03-15", True),  # 4일 이르다
        ("2026-03-16", False),  # 정확히 허용 오차
        ("2026-03-20", False),  # 하루 늦다 — 방향이 반대
        (None, False),
    ],
    ids=["four_days_early", "three_days_early", "one_day_late", "no_date"],
)
def test_wiki_starts_early_only_beyond_the_tolerance_in_the_early_direction(
    first_air: str | None, expected: bool
) -> None:
    entries = [_entry(2, 1, 2, air="2026-03-27"), _entry(1, 1, 1, air=first_air)]
    assert airing.wiki_starts_early(entries, SBR_START) is expected


# ── 열거 축 ──────────────────────────────────────────────────────────
def _sbr_pages(*extra: DiscoveredPage) -> list[DiscoveredPage]:
    return [
        _page("Dio the Invader", "1", 1, "2012-10-06"),
        _page("The Man from America", "1", 2, "2013-10-05"),
        _page("Steel Ball Run (episode)", "1", 6, "2026-03-19"),
        *extra,
    ]


def _enumerated(
    pages: list[DiscoveredPage],
    media: list[AniListSeasonMedia] | None = None,
    *,
    allow_docless: bool = True,
    stored: tuple[AxisEntry, ...] = (),
) -> airing.AiringAxis:
    aired = airing.enumerate_aired(media or _sbr_media()).episodes
    candidates, unattached = airing.enumerated_candidates(pages, aired, start=SBR_START, stored=stored)
    return airing.place(
        "enumerated",
        aired,
        candidates,
        strict_dates=True,
        allow_docless=allow_docless,
        stored=stored,
        unattached=unattached,
    )


def _reasons(plan: airing.AiringAxis) -> list[tuple[str, int | None, str]]:
    return [(u.title, u.ordinal, u.reason) for u in plan.unattached]


def test_enumerated_axis_renumbers_the_registered_part_and_adds_docless_rows() -> None:
    plan = _enumerated(_sbr_pages())

    assert plan.applied
    assert plan.result is not None
    rows = [
        (e.ordinal, e.season, e.in_season_no, e.title, e.provenance.source, e.season_source, e.axis_rule)
        for e in plan.result.entries
    ]
    assert rows[0] == (1, 1, 1, "Steel Ball Run (episode)", "fandom", "anilist", "enumerated")
    assert rows[1:] == [(n, 1, n, "", "anilist", "anilist", "enumerated") for n in range(2, 6)]
    assert plan.docless == (2, 3, 4, 5)
    assert [(p.title, p.raw_number) for p in plan.assigned] == [("Steel Ball Run (episode)", "1")]
    assert plan.unattached == ()  # 앞 부 문서는 등록 창 밖이라 후보도 아니다


def test_enumerated_axis_stops_at_the_first_episode_without_a_page_when_subtitles_are_off() -> None:
    plan = _enumerated(_sbr_pages(), allow_docless=False)
    assert plan.result is not None
    assert [e.ordinal for e in plan.result.entries] == [1]
    assert plan.docless == ()
    assert plan.reason == airing.REASON_SUBTITLE_OFF


def test_enumerated_axis_fills_a_gap_left_by_a_later_wiki_page() -> None:
    third = _page("Steel Ball Run 3 (episode)", "3", 6, "2026-04-02")
    plan = _enumerated(_sbr_pages(third))
    assert plan.result is not None
    assert [(e.ordinal, e.title) for e in plan.result.entries] == [
        (1, "Steel Ball Run (episode)"),
        (2, ""),
        (3, "Steel Ball Run 3 (episode)"),
        (4, ""),
        (5, ""),
    ]


@pytest.mark.parametrize(
    ("extra", "expected"),
    [
        # 방영일이 AniList 2화(03-26)와 일주일 어긋난다 — 그 회차는 문서 없는 행
        (_page("Ep 2", "2", 6, "2026-04-02"), ("Ep 2", 2, airing.UNATTACHED_DATE_MISMATCH)),
        # 방영일이 없어 등록 창을 가를 수 없다
        (_page("Ep 2 (stub)", "2", 6, None), ("Ep 2 (stub)", 2, airing.UNATTACHED_UNDATED)),
        # 같은 번호를 단 문서가 둘
        (
            _page("Steel Ball Run copy", "1", 6, "2026-03-19"),
            ("Steel Ball Run copy", 1, airing.UNATTACHED_DUPLICATE),
        ),
        # 방영분(5화)보다 뒤 번호 — 방영 전이거나 등록에 없는 다음 시즌 문서
        (_page("Ep 6", "6", 6, "2026-04-23"), ("Ep 6", None, airing.UNATTACHED_BEYOND)),
        # 방영분보다 뒤 번호인데 방영일은 이미 지났다 — 두 원천이 다르게 센다
        (_page("Ep 6 early", "6", 6, "2026-04-16"), ("Ep 6 early", None, airing.UNATTACHED_AHEAD)),
        # 등록 시즌에 대응하지 않는 위키 시즌(창 안이지만 방영일이 맞는 번호가 없다)
        (_page("Other part", "1", 7, "2026-05-01"), ("Other part", None, airing.UNATTACHED_OTHER_SEASON)),
    ],
    ids=["date_mismatch", "undated", "duplicate", "beyond", "ahead", "other_wiki_season"],
)
def test_enumerated_axis_leaves_a_page_that_does_not_line_up_unattached(
    extra: DiscoveredPage, expected: tuple[str, int | None, str]
) -> None:
    """위키 쪽 이상은 축을 멈추지 않는다 — 그 문서만 붙이지 않고 이름·사유를 남긴다(회차는 그대로 선다)."""
    plan = _enumerated(_sbr_pages(extra))

    assert plan.applied
    assert plan.result is not None
    assert [e.ordinal for e in plan.result.entries] == [1, 2, 3, 4, 5]
    assert expected in _reasons(plan)


def test_enumerated_axis_does_not_attach_a_page_where_anilist_has_no_air_date() -> None:
    """열거 축은 위키 번호를 다시 매기는 경로다 — AniList 방영일이 없는 회차에는 번호만으로 붙이지 않는다."""
    media = [_media(1, 190327, 1, ("2026-03-19",)), _media(1, 210482, 2, (None, None), start="2026-03-26")]
    second = _page("Ep 2", "2", 6, "2026-03-26")
    plan = _enumerated(_sbr_pages(second), media)
    assert plan.result is not None
    assert plan.result.entries[1].title == ""
    assert ("Ep 2", 2, airing.UNATTACHED_NO_ANILIST_DATE) in _reasons(plan)


def test_enumerated_axis_does_not_match_a_later_cour_to_another_wiki_season_by_dates_alone() -> None:
    """앞 등록 시즌이 위키 시즌을 골랐으면, 그 시즌을 이어 세지 않는 다음 쿨은 날짜만으로 다른 위키 시즌에
    붙이지 않는다(같은 주 방영한 다른 작품을 집을 수 있다) — 문서 없는 행(자막)으로 가고 상세에 남는다."""
    media = [
        _media(1, 1, 2, ("2026-03-19", "2026-03-26")),
        _media(2, 2, 2, ("2026-07-02", "2026-07-09"), start="2026-07-02"),
    ]
    pages = [
        _page("A1", "1", 6, "2026-03-19"),
        _page("A2", "2", 6, "2026-03-26"),
        _page("B1", "1", 7, "2026-07-02"),
        _page("B2", "2", 7, "2026-07-09"),
    ]
    plan = _enumerated(pages, media)
    assert plan.result is not None
    assert [(e.ordinal, e.season, e.in_season_no, e.title) for e in plan.result.entries] == [
        (1, 1, 1, "A1"),
        (2, 1, 2, "A2"),
        (3, 2, 1, ""),
        (4, 2, 2, ""),
    ]
    reasons = {u.title: u.reason for u in plan.unattached}
    assert reasons == {"B1": "other_wiki_season", "B2": "other_wiki_season"}


def test_enumerated_axis_keeps_stored_docless_rows_without_subtitles() -> None:
    """자막 사용을 끈 잡 — 지난 잡이 같은 좌표로 세운 문서 없는 2화는 다시 세워 3화가 빠지지 않는다."""
    aired = airing.enumerate_aired(_sbr_media()).episodes
    stored = (airing.docless_entry(aired[1], "enumerated"),)
    third = _page("Steel Ball Run 3 (episode)", "3", 6, "2026-04-02")

    plan = _enumerated(_sbr_pages(third), allow_docless=False, stored=stored)

    assert plan.result is not None
    assert [(e.ordinal, e.title) for e in plan.result.entries] == [
        (1, "Steel Ball Run (episode)"),
        (2, ""),
        (3, "Steel Ball Run 3 (episode)"),
    ]


def test_enumerated_axis_keeps_an_attached_page_whose_air_date_later_drifts() -> None:
    """지난 잡이 붙인 문서가 이번에 날짜가 어긋나게 바뀌었다 — 같은 문서명이면 붙인 채 두고 상세에 남긴다."""
    first = _enumerated(_sbr_pages())
    assert first.result is not None
    drifted = _page("Steel Ball Run (episode)", "1", 6, "2026-03-12")  # 일주일 앞당겨 고쳐졌다

    plan = _enumerated([drifted], stored=first.result.entries)

    assert plan.result is not None
    assert plan.result.entries[0].title == "Steel Ball Run (episode)"
    assert plan.drifted == ("Steel Ball Run (episode)",)


def test_enumerated_axis_stops_when_the_registration_shifts_attached_episodes() -> None:
    """위키 방영일은 그대로인데 등록이 바뀌어 회차가 한 칸씩 밀렸다 — 붙인 문서를 옛 번호에 둔 채 통과하지
    않고 멈춘다(모든 회차 줄거리가 한 화씩 어긋난다)."""
    pages = _sbr_pages(
        _page("Steel Ball Run 2 (episode)", "2", 6, "2026-03-26"),
        _page("Steel Ball Run 3 (episode)", "3", 6, "2026-04-02"),
    )
    first = _enumerated(pages)
    assert first.result is not None
    main_only = [_sbr_media()[1]]  # 1화 특별 편성 항목을 등록에서 뺐다 — 열거 1화가 본편 1화(3/26)가 된다

    plan = _enumerated(pages, main_only, stored=first.result.entries)

    assert plan.blocked
    assert plan.reason == airing.REASON_STORED_MOVED


def test_enumerated_axis_ignores_attached_pages_of_a_season_dropped_from_the_registration() -> None:
    """붙은 문서의 등록 시즌이 이번 등록에 없으면(다시 라벨링·삭제) 고르는 근거가 아니다 — 오류 없이 돈다."""
    pages = _sbr_pages(_page("Steel Ball Run 2 (episode)", "2", 6, "2026-03-26"))
    first = _enumerated(pages)
    assert first.result is not None
    relabelled = [replace(entry, season=2) for entry in first.result.entries]

    plan = _enumerated(pages, stored=tuple(relabelled))

    assert plan.result is not None


def test_stored_enumerated_axis_reuses_the_stored_rows_and_assigns_their_pages() -> None:
    plan = _enumerated(_sbr_pages())
    assert plan.result is not None

    reused = airing.stored_enumerated_axis(plan.result.entries, reason="anilist_aired_unknown", detail="모름")

    assert reused.status == airing.STATUS_SKIPPED
    assert reused.frozen and reused.as_detail()["frozen"] is True
    assert reused.result is not None and reused.result.entries == plan.result.entries
    assert [(p.title, p.raw_number) for p in reused.assigned] == [("Steel Ball Run (episode)", "1")]
    assert reused.docless == (2, 3, 4, 5)


def test_refusal_reports_the_first_unattached_reason_that_keeps_a_fresh_work_off_the_path() -> None:
    plan = _enumerated(_sbr_pages(_page("Other part", "1", 7, "2026-05-01")))
    assert plan.refusal(airing.FRESH_ENUMERATED_REFUSALS) == airing.REASON_SEVERAL_SEASONS
    assert _enumerated(_sbr_pages()).refusal(airing.FRESH_ENUMERATED_REFUSALS) is None


# ── 방영 중 꼬리 ─────────────────────────────────────────────────────
def _wiki_axis(*entries: AxisEntry) -> AxisResult:
    return AxisResult(entries=tuple(entries), ordinals_by_season={1: tuple(e.ordinal for e in entries)})


def _weekly_media(aired: int, first: str = "2026-10-01", *, season: int = 1) -> AniListSeasonMedia:
    start = date.fromisoformat(first)
    dates = tuple((start + timedelta(weeks=n)).isoformat() for n in range(aired))
    return _media(season, 1, aired, dates, status="RELEASING", episodes=12, start=first)


def _wiki_row(ordinal: int, in_season: int, first: str = "2026-10-01") -> AxisEntry:
    """종전 정규화가 낸 위키 행 — 시즌 안 번호는 그 시즌 안 문서 순위다(빈자리가 있으면 통산과 갈린다)."""
    air = (date.fromisoformat(first) + timedelta(weeks=ordinal - 1)).isoformat()
    return _entry(ordinal, 1, in_season, air=air)


def _tail(
    result: AxisResult,
    media: AniListSeasonMedia,
    *,
    allow_docless: bool = True,
    stored: tuple[AxisEntry, ...] = (),
) -> airing.AiringAxis:
    aired = airing.enumerate_aired([media]).episodes
    return airing.place(
        "airing",
        aired,
        airing.tail_candidates(result),
        strict_dates=False,
        allow_docless=allow_docless,
        stored=stored,
    )


def test_tail_adds_aired_episodes_after_the_last_wiki_episode() -> None:
    tail = _tail(_wiki_axis(_wiki_row(1, 1), _wiki_row(2, 2), _wiki_row(3, 3)), _weekly_media(5))

    assert tail.result is not None
    assert [(e.ordinal, e.title, e.season_source, e.axis_rule) for e in tail.result.entries] == [
        (1, "Episode 1", "anilist", "airing"),
        (2, "Episode 2", "anilist", "airing"),
        (3, "Episode 3", "anilist", "airing"),
        (4, "", "anilist", "airing"),
        (5, "", "anilist", "airing"),
    ]
    assert tail.docless == (4, 5)
    assert tail.result.entries[3].air_date == "2026-10-22"


def test_tail_takes_coordinates_from_the_enumeration_not_the_wiki_rank() -> None:
    """위키가 4~6화보다 7화 문서를 먼저 만들었다 — 종전 정규화의 (1, 4)가 아니라 열거 좌표 (1, 7)이다."""
    result = _wiki_axis(_wiki_row(1, 1), _wiki_row(2, 2), _wiki_row(3, 3), _wiki_row(7, 4))

    tail = _tail(result, _weekly_media(7))

    assert tail.result is not None
    assert [(e.ordinal, e.season, e.in_season_no, e.title) for e in tail.result.entries] == [
        (1, 1, 1, "Episode 1"),
        (2, 1, 2, "Episode 2"),
        (3, 1, 3, "Episode 3"),
        (4, 1, 4, ""),
        (5, 1, 5, ""),
        (6, 1, 6, ""),
        (7, 1, 7, "Episode 7"),
    ]
    assert airing.duplicate_coordinates(tail.result.entries) == []


@pytest.mark.parametrize(
    ("row", "reason"),
    [
        (_entry(3, 1, 3, air="2026-10-22"), airing.UNATTACHED_DATE_MISMATCH),  # AniList 3화는 10-15
        (_entry(3, 1, 3), airing.UNATTACHED_UNDATED),
    ],
    ids=["date_mismatch", "undated"],
)
def test_tail_leaves_a_page_that_does_not_line_up_unattached_and_keeps_the_episode(
    row: AxisEntry, reason: str
) -> None:
    """날짜가 어긋나거나 없는 위키 문서는 붙이지 않는다 — 그 회차는 문서 없는 행이고 뒤 회차도 그대로 선다."""
    tail = _tail(_wiki_axis(_wiki_row(1, 1), _wiki_row(2, 2), row, _wiki_row(4, 4)), _weekly_media(5))

    assert tail.result is not None
    assert [(e.ordinal, e.title) for e in tail.result.entries] == [
        (1, "Episode 1"),
        (2, "Episode 2"),
        (3, ""),
        (4, "Episode 4"),
        (5, ""),
    ]
    assert ("Episode 3", 3, reason) in [(u.title, u.ordinal, u.reason) for u in tail.unattached]


@pytest.mark.parametrize(
    ("air", "reason"),
    [
        ("2026-10-22", airing.UNATTACHED_BEYOND),  # 마지막 방영일(10-15)보다 뒤 — 방영 전·다음 시즌 문서
        (None, airing.UNATTACHED_BEYOND),  # 방영일 없는 다음 화 빈 문서
        ("2026-10-15", airing.UNATTACHED_AHEAD),  # 방영분 밖 번호인데 이미 방영된 날짜
    ],
    ids=["after_last_air_date", "undated_stub", "already_aired"],
)
def test_tail_leaves_a_page_beyond_the_aired_episodes_out_of_the_axis(air: str | None, reason: str) -> None:
    """방영분보다 뒤 번호의 문서는 이번 축에 들지 않는다 — 그 때문에 방영분 회차를 거르지 않는다."""
    result = _wiki_axis(_wiki_row(1, 1), _wiki_row(2, 2), _entry(4, 1, 3, air=air))

    tail = _tail(result, _weekly_media(3))

    assert tail.result is not None
    assert [(e.ordinal, e.title) for e in tail.result.entries] == [
        (1, "Episode 1"),
        (2, "Episode 2"),
        (3, ""),
    ]
    assert ("Episode 4", None, reason) in [(u.title, u.ordinal, u.reason) for u in tail.unattached]


def test_tail_attaches_by_wiki_number_where_anilist_has_no_schedule() -> None:
    """AniList 일정이 없는 앞 회차(긴 작품) — 꼬리는 위키 번호와 위키 방영일만으로 붙인다(종전 축 그대로)."""
    media = _media(1, 1, 3, ("2026-10-01", None, None), status="RELEASING", episodes=12, start="2026-10-01")

    tail = _tail(_wiki_axis(_wiki_row(1, 1), _wiki_row(2, 2), _wiki_row(3, 3)), media)

    assert tail.result is not None
    assert [e.title for e in tail.result.entries] == ["Episode 1", "Episode 2", "Episode 3"]
    assert tail.unattached == ()


def test_tail_without_subtitles_stops_at_the_first_episode_without_a_page() -> None:
    result = _wiki_axis(_wiki_row(1, 1), _wiki_row(2, 2), _wiki_row(4, 3))

    tail = _tail(result, _weekly_media(5), allow_docless=False)

    assert tail.result is not None
    assert [e.ordinal for e in tail.result.entries] == [1, 2]
    notes = [(u.title, u.ordinal, u.reason) for u in tail.unattached]
    assert ("Episode 4", 4, airing.UNATTACHED_CUT) in notes


def test_tail_refusal_keeps_a_fresh_work_with_a_misdated_page_off_the_path() -> None:
    tail = _tail(_wiki_axis(_wiki_row(1, 1), _entry(2, 1, 2, air="2026-11-30")), _weekly_media(3))
    assert tail.refusal(airing.FRESH_TAIL_REFUSALS) == airing.REASON_TAIL_MISALIGNED
    clean = _tail(_wiki_axis(_wiki_row(1, 1), _wiki_row(2, 2), _entry(4, 1, 3)), _weekly_media(2))
    assert clean.refusal(airing.FRESH_TAIL_REFUSALS) is None  # 방영분 밖 빈 문서는 막지 않는다


def test_frozen_tail_uses_stored_coordinates_and_leaves_out_new_wiki_episodes() -> None:
    """AniList 방영분을 모르는 잡 — 위키 행은 저장된 같은 번호의 좌표를 쓰고, 저장에 없는 회차는 안 붙인다."""
    stored = [replace(_wiki_row(n, n), season_source="anilist", axis_rule="airing") for n in (1, 2, 3)]
    result = _wiki_axis(_wiki_row(1, 1), _wiki_row(2, 2), _wiki_row(3, 3), _wiki_row(5, 4))

    frozen = airing.frozen_tail(result, stored, reason="anilist_aired_unknown", detail="모름")

    assert frozen.frozen
    assert frozen.result is not None
    assert [(e.ordinal, e.in_season_no, e.season_source) for e in frozen.result.entries] == [
        (1, 1, "anilist"),
        (2, 2, "anilist"),
        (3, 3, "anilist"),
    ]
    assert ("Episode 5", 5, airing.UNATTACHED_UNKNOWN_EPISODE) in [
        (u.title, u.ordinal, u.reason) for u in frozen.unattached
    ]


def test_frozen_tail_attaches_a_new_page_to_a_stored_docless_row_only_when_dates_match() -> None:
    episodes = airing.enumerate_aired([_weekly_media(4)]).episodes
    stored = [
        replace(_wiki_row(1, 1), season_source="anilist", axis_rule="airing"),
        airing.docless_entry(episodes[1], "airing"),
        airing.docless_entry(episodes[2], "airing"),
    ]
    result = _wiki_axis(_wiki_row(1, 1), _wiki_row(2, 2), _entry(3, 1, 3, air="2026-10-29"))

    frozen = airing.frozen_tail(result, stored, reason="anilist_aired_unknown", detail="모름")

    assert frozen.result is not None
    assert [(e.ordinal, e.title) for e in frozen.result.entries] == [
        (1, "Episode 1"),
        (2, "Episode 2"),  # 방영일이 저장된 행(지난 잡의 AniList 일정)과 맞다
        (3, ""),  # 2주 어긋난다 — 붙이지 않는다
    ]


def test_duplicate_coordinates_names_each_coordinate_held_twice() -> None:
    unseasoned = [_entry(8, None, None), _entry(9, None, None)]  # 좌표 없는 행은 겹침으로 세지 않는다
    entries = [_entry(1, 1, 1), _entry(4, 1, 4), _entry(7, 1, 4), *unseasoned]
    assert airing.duplicate_coordinates(entries) == [(1, 4)]


# ── 표지·좌표 가드 ───────────────────────────────────────────────────
def test_stored_rule_prefers_the_enumerated_marker_and_ignores_unmarked_rows() -> None:
    plain = _entry(1, 1, 1)
    assert airing.stored_rule([plain]) is None
    assert airing.stored_rule([plain, replace(plain, axis_rule="airing")]) == "airing"
    marked = [replace(plain, axis_rule=rule) for rule in ("airing", "enumerated")]
    assert airing.stored_rule(marked) == "enumerated"


def test_moved_rows_lists_stored_rows_whose_season_coordinates_change() -> None:
    stored = [_entry(1, 1, 1), _entry(2, 1, 2), _entry(3, None, None)]
    built = [_entry(1, 1, 1), _entry(2, 2, 1), _entry(3, 1, 3), _entry(4, 1, 4)]
    assert airing.moved_rows(stored, built) == [2]
