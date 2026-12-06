"""collect 노드의 방영 중 경로 — 등록 열거 축·방영 중 꼬리·규칙 표지·종전 경로 보존(픽스처 트랜스포트).

종전 경로가 그대로여야 하는 작품(저장된 표지 없는 축·처음 온보딩이지만 신호가 없는 위키)에서 이 경로가
끼어들지 않는다는 것, 끼어들지 않는 작품에서 새 질의가 0이라는 것까지 여기서 고정한다.
"""

from __future__ import annotations

import uuid
from dataclasses import replace
from datetime import date, timedelta

import pytest
from adapters.anilist import AniListAdapter
from adapters.fandom import FandomAdapter
from adapters.http_fandom import FandomTransport
from observability.trace import CollectingAlertSink, RunObserver
from orchestration.block_prereq import MUSIC_SOURCE_EPISODE_INFOBOX
from orchestration.job import EpisodeRange, JobSpec, JobType
from orchestration.nodes import NodeContext
from pipeline.collect.node import CollectAdapters, CollectNode
from pipeline.collect.plot_basis import PLOT_BASIS_SUBTITLE
from pipeline.collect.settings import CollectSettings
from pipeline.collect.store import CollectionStatus, InMemoryCollectStore

from tests.support.builders import config_snapshot
from tests.support.multipart_wiki import (
    PAGES,
    PART1_EP1_PLOT,
    SBR_PLOT,
    SBR_THIRD_PAGE,
    SBR_THIRD_TITLE,
    SBR_TITLE,
    MultipartWikiClient,
    _episode,
    multipart_wiki_session,
)
from tests.support.wiki_fixtures import FakeTransport, no_sleep

ANIME = 21
_LONG_PLOT = " ".join(f"Johnny and Gyro ride through stage {k} of the race." for k in range(40))


def _job(seed: int = 1) -> JobSpec:
    return JobSpec(
        job_id=uuid.UUID(int=seed),
        job_type=JobType.ONBOARDING,
        anime_id=ANIME,
        episode_range=EpisodeRange(),
    )


def _ctx(job: JobSpec) -> NodeContext:
    return NodeContext(
        job=job, config=config_snapshot(), observer=RunObserver.for_job(job.job_id, CollectingAlertSink())
    )


def _run_all(node: CollectNode, job: JobSpec) -> None:
    ctx = _ctx(job)
    for unit in node.plan(job, ctx.config):
        node.run(unit, ctx)


def _anilist(*media: dict[str, object]) -> tuple[AniListAdapter, FakeTransport]:
    transport = FakeTransport(responses={"anilist_season_media": {"media": list(media)}})
    return AniListAdapter(transport, backoff=no_sleep()), transport


def _weekly(start: str, count: int) -> list[list[object]]:
    """1화 `start`부터 주 1회 방영 일정([[회차, 날짜], …])."""
    first = date.fromisoformat(start)
    return [[n, (first + timedelta(weeks=n - 1)).isoformat()] for n in range(1, count + 1)]


def _sbr_media(aired: int = 4, *, main_season: int = 1) -> tuple[dict[str, object], ...]:
    """스틸 볼 런 등록 형태 — 1화 특별 편성 항목 + 본편 항목(방영 중)."""
    return (
        {
            "season": 1,
            "media_id": 190327,
            "episodes": 1,
            "start_date": "2026-03-19",
            "status": "FINISHED",
            "aired": [[1, "2026-03-19"]],
        },
        {
            "season": main_season,
            "media_id": 210482,
            "episodes": 11,
            "start_date": "2026-03-26",
            "status": "RELEASING",
            "next_airing_episode": aired + 1,
            "aired": _weekly("2026-03-26", aired),
        },
    )


def _multipart_node(
    store: InMemoryCollectStore,
    client: MultipartWikiClient,
    anilist: AniListAdapter | None,
    *,
    use_subtitle: bool = True,
    registered: tuple[int, ...] = (1, 1),
) -> CollectNode:
    fandom = FandomAdapter(
        FandomTransport(session=multipart_wiki_session(client), wiki_host="jojo.test"), backoff=no_sleep()
    )
    return CollectNode(
        adapters=CollectAdapters(fandom=fandom, anilist=anilist),
        store=store,
        settings=CollectSettings(
            thin_plot_skip_chars=0,
            use_subtitle=use_subtitle,
            subtitle_synopsis_stage=True,
            registered_seasons=registered,
        ),
    )


# ── 등록 열거 축(한 위키에 여러 부) ─────────────────────────────────
def test_fresh_multipart_wiki_numbers_the_registered_part_from_one() -> None:
    """위키가 1부부터 세는 새 부 — 등록 순서로 1화부터, 위키 문서가 없는 방영분은 문서 없는 행으로."""
    store = InMemoryCollectStore()
    anilist, _ = _anilist(*_sbr_media())
    node = _multipart_node(store, MultipartWikiClient(), anilist)
    job = _job()

    _run_all(node, job)
    verdict = node.verdict(job)

    axis = store.get_axis(ANIME)
    assert [(e.ordinal, e.season, e.in_season_no, e.title, e.axis_rule) for e in axis] == [
        (1, 1, 1, SBR_TITLE, "enumerated"),
        *[(n, 1, n, "", "enumerated") for n in range(2, 6)],
    ]
    first = store.get_source_chunk(ANIME, 1)
    assert first is not None
    assert SBR_PLOT in first.sanitized_text and PART1_EP1_PLOT not in first.sanitized_text
    states = {s.episode_ordinal: s.status for s in store.get_states(ANIME)}
    for ordinal in range(2, 6):
        assert store.get_source_chunk(ANIME, ordinal) is None
        assert states[ordinal] is CollectionStatus.EMPTY_PLOT
        basis = store.get_plot_basis(ANIME, ordinal)
        assert basis is not None and basis.basis == PLOT_BASIS_SUBTITLE
    assert verdict.satisfied is True
    assert verdict.detail["airing"]["rule"] == "enumerated"
    assert verdict.detail["airing"]["docless"] == [2, 3, 4, 5]


def test_enumerated_axis_follows_its_marker_and_grows_with_the_aired_episodes() -> None:
    """두 번째 잡은 처음 온보딩이 아니다 — 표지로 같은 규칙을 타고 새 방영분이 뒤에 붙는다."""
    store = InMemoryCollectStore()
    first, _ = _anilist(*_sbr_media(aired=4))
    _run_all(_multipart_node(store, MultipartWikiClient(), first), _job(1))

    later, _ = _anilist(*_sbr_media(aired=5))
    node = _multipart_node(store, MultipartWikiClient(), later)
    job = _job(2)
    _run_all(node, job)

    assert [(e.ordinal, e.in_season_no, e.axis_rule) for e in store.get_axis(ANIME)] == [
        (n, n, "enumerated") for n in range(1, 7)
    ]
    assert node.verdict(job).satisfied is True


def test_docless_units_count_as_done_once_their_plot_basis_is_recorded() -> None:
    """문서 없는 회차는 청크가 없다 — 판정이 남으면 끝난 단위다(다시 돌거나 드리프트로 울리지 않는다)."""
    store = InMemoryCollectStore()
    anilist, _ = _anilist(*_sbr_media())
    node = _multipart_node(store, MultipartWikiClient(), anilist)
    job = _job()
    units = {int(u.coords["n"]): u for u in node.plan(job, config_snapshot())}

    assert node.exists(units[2]) is False and node.artifact_missing(units[2]) is True
    node.run(units[2], _ctx(job))
    assert node.exists(units[2]) is True and node.artifact_missing(units[2]) is False


def test_enumerated_axis_is_not_rebuilt_over_stored_coordinates() -> None:
    """등록이 바뀌어 저장된 회차의 시즌 좌표가 움직이면 축을 세우지 않는다 — 저장된 축은 그대로."""
    store = InMemoryCollectStore()
    first, _ = _anilist(*_sbr_media())
    _run_all(_multipart_node(store, MultipartWikiClient(), first), _job(1))
    stored = store.get_axis(ANIME)

    moved, _ = _anilist(*_sbr_media(main_season=2))
    node = _multipart_node(store, MultipartWikiClient(), moved, registered=(1, 2))
    job = _job(2)
    _run_all(node, job)
    verdict = node.verdict(job)

    assert store.get_axis(ANIME) == stored
    assert verdict.satisfied is False
    assert verdict.detail["airing"]["status"] == "blocked"
    assert verdict.detail["airing"]["reason"] == "stored_rows_moved"


def test_enumerated_axis_reuses_its_stored_rows_when_anilist_cannot_count_the_aired_episodes() -> None:
    """열거 표지 작품인데 AniList 방영분을 모른다 — 멈추지 않고 저장된 축으로 간다(새 회차만 안 붙는다)."""
    store = InMemoryCollectStore()
    first, _ = _anilist(*_sbr_media())
    _run_all(_multipart_node(store, MultipartWikiClient(), first), _job(1))
    stored = store.get_axis(ANIME)

    unknown = [{**media, "status": None} for media in _sbr_media()]
    later, _ = _anilist(*unknown)
    node = _multipart_node(store, MultipartWikiClient(), later)
    job = _job(2)
    _run_all(node, job)
    verdict = node.verdict(job)

    assert store.get_axis(ANIME) == stored
    first_chunk = store.get_source_chunk(ANIME, 1)
    assert first_chunk is not None and SBR_PLOT in first_chunk.sanitized_text
    assert verdict.satisfied is True
    assert (verdict.detail["airing"]["status"], verdict.detail["airing"]["reason"]) == (
        "skipped",
        "anilist_aired_unknown",
    )
    assert verdict.detail["axis_frozen_reason"] == "anilist_aired_unknown"


def test_enumerated_axis_with_subtitles_turned_off_keeps_its_stored_docless_gap() -> None:
    """1화(위키)·2화(문서 없음)·3화(위키)로 선 열거 축 — 자막 사용을 끈 잡이 2화에서 끊겨 3화를 잃지 않는다.
    """
    store = InMemoryCollectStore()
    with_third = {**PAGES, SBR_THIRD_TITLE: SBR_THIRD_PAGE}
    first, _ = _anilist(*_sbr_media())
    _run_all(_multipart_node(store, MultipartWikiClient(pages=with_third), first), _job(1))
    stored = store.get_axis(ANIME)
    assert [(e.ordinal, e.title) for e in stored][:3] == [(1, SBR_TITLE), (2, ""), (3, SBR_THIRD_TITLE)]

    later, _ = _anilist(*_sbr_media())
    node = _multipart_node(store, MultipartWikiClient(pages=with_third), later, use_subtitle=False)
    job = _job(2)
    _run_all(node, job)
    verdict = node.verdict(job)

    assert store.get_axis(ANIME) == stored
    assert verdict.detail["axis_dropped_stored_ordinals"] == []
    assert verdict.satisfied is True


def test_a_stored_unmarked_axis_stays_on_the_wiki_path() -> None:
    """표지 없는 저장 축(운영 작품 전부) — 신호가 있어도 종전 경로이고, 새 질의도 하지 않는다."""
    store = InMemoryCollectStore()
    _run_all(_multipart_node(store, MultipartWikiClient(), None), _job(1))
    stored = store.get_axis(ANIME)
    assert stored and {e.axis_rule for e in stored} == {None}

    client = MultipartWikiClient()
    anilist, transport = _anilist(*_sbr_media())
    node = _multipart_node(store, client, anilist)
    job = _job(2)
    _run_all(node, job)

    assert store.get_axis(ANIME) == stored
    assert client.embeddedin_requests() == []
    assert "anilist_season_media" not in [kind for kind, _ in transport.calls]
    assert "airing" not in node.verdict(job).detail


# ── 처음 온보딩의 경계(종전 경로 그대로) ──────────────────────────────
def _dated_wiki(
    first_air: str = "2020-10-03", *, seasons: tuple[int, ...] = (1, 1, 1, 2, 2, 2)
) -> tuple[FandomAdapter, FakeTransport]:
    """시즌을 준 한 작품 위키 — 1화 방영일만 바꿔 끼운다(나머지는 주 1회)."""
    dates = _weekly(first_air, len(seasons))
    pages = [
        {
            "title": f"Episode {n}",
            "raw_number": n,
            "season": season,
            "is_redirect": False,
            "revision": f"r{n}",
            "air_date": dates[n - 1][1],
        }
        for n, season in enumerate(seasons, start=1)
    ]
    transport = FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "profile": {"headings": []},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
            "infobox_template_pages": {"pages": []},
        },
        plots={n: (_LONG_PLOT, f"r{n}") for n in range(1, len(seasons) + 1)},
    )
    return FandomAdapter(transport, backoff=no_sleep()), transport


def _finished(season: int, media_id: int, episodes: int, start: str) -> dict[str, object]:
    return {
        "season": season,
        "media_id": media_id,
        "episodes": episodes,
        "start_date": start,
        "status": "FINISHED",
    }


def _wiki_axis_without_anilist(fandom: FandomAdapter) -> list[tuple[int, int | None, int | None, str]]:
    store = InMemoryCollectStore()
    node = CollectNode(
        adapters=CollectAdapters(fandom=fandom), store=store, settings=CollectSettings(thin_plot_skip_chars=0)
    )
    _run_all(node, _job())
    return [(e.ordinal, e.season, e.in_season_no, e.title) for e in store.get_axis(ANIME)]


def test_fresh_finished_single_series_wiki_keeps_the_wiki_path_without_new_calls() -> None:
    """처음 온보딩 + 방영 끝난 한 작품 위키(등록 시즌 = 위키 시즌) — 종전 축 그대로, AniList·틀 질의 0."""
    fandom, wiki = _dated_wiki()
    anilist, transport = _anilist(_finished(1, 101, 3, "2020-10-03"), _finished(2, 202, 3, "2021-10-03"))
    store = InMemoryCollectStore()
    node = CollectNode(
        adapters=CollectAdapters(fandom=fandom, anilist=anilist),
        store=store,
        settings=CollectSettings(thin_plot_skip_chars=0, registered_seasons=(1, 2)),
    )
    job = _job()

    _run_all(node, job)

    assert [(e.ordinal, e.season, e.in_season_no, e.title) for e in store.get_axis(ANIME)] == (
        _wiki_axis_without_anilist(_dated_wiki()[0])
    )
    assert {e.axis_rule for e in store.get_axis(ANIME)} == {None}
    assert "anilist_season_media" not in [kind for kind, _ in transport.calls]
    assert "infobox_template_pages" not in [kind for kind, _ in wiki.calls]
    assert "airing" not in node.verdict(job).detail


def test_fresh_finished_wiki_with_subtitles_asks_the_status_once_and_keeps_the_wiki_path() -> None:
    """자막 사용 작품은 방영 중인지 알아야 해서 AniList를 한 번 묻는다 — 방영 중이 아니면 종전 경로 그대로."""
    fandom, wiki = _dated_wiki()
    anilist, transport = _anilist(_finished(1, 101, 3, "2020-10-03"), _finished(2, 202, 3, "2021-10-03"))
    store = InMemoryCollectStore()
    node = CollectNode(
        adapters=CollectAdapters(fandom=fandom, anilist=anilist),
        store=store,
        settings=CollectSettings(
            thin_plot_skip_chars=0, registered_seasons=(1, 2), use_subtitle=True, subtitle_synopsis_stage=True
        ),
    )
    job = _job()

    _run_all(node, job)

    assert [kind for kind, _ in transport.calls].count("anilist_season_media") == 1
    assert "infobox_template_pages" not in [kind for kind, _ in wiki.calls]
    assert {e.axis_rule for e in store.get_axis(ANIME)} == {None}
    assert "airing" not in node.verdict(job).detail


@pytest.mark.parametrize(
    ("registration_start", "enumerated"),
    [
        ("2020-10-02", False),  # 위키 1화가 등록일보다 하루 늦다 — 방향이 반대
        ("2020-10-06", False),  # 위키가 정확히 허용 오차(3일)만큼 이르다
        ("2020-10-07", True),  # 4일 이르다 — 위키가 앞 부를 담고 있다는 신호
    ],
    ids=["wiki_one_day_late", "wiki_three_days_early", "wiki_four_days_early"],
)
def test_fresh_wiki_tries_the_enumerated_axis_only_when_its_first_episode_is_clearly_earlier(
    registration_start: str, enumerated: bool
) -> None:
    """위키 시즌 2가 등록에 없어 시작일을 묻는다 — 위키 1화가 오차를 넘게 이를 때만 열거 축을 시도한다.

    위키에 등록에 없는 시즌이 있으니 열거가 멈추면(등록 창에 문서 없음) 종전 경로로 돌아가지 않고 멈춘다 —
    앞 부까지 센 위키 축이 온보딩되면 그 뒤로는 표지가 없어 고칠 길이 없다.
    """
    fandom, wiki = _dated_wiki()
    anilist, _ = _anilist(_finished(1, 101, 3, registration_start))
    store = InMemoryCollectStore()
    node = CollectNode(
        adapters=CollectAdapters(fandom=fandom, anilist=anilist),
        store=store,
        settings=CollectSettings(thin_plot_skip_chars=0, registered_seasons=(1,)),
    )
    job = _job()

    _run_all(node, job)
    detail = node.verdict(job).detail

    assert ("infobox_template_pages" in [kind for kind, _ in wiki.calls]) is enumerated
    if enumerated:
        assert (detail["airing"]["status"], detail["airing"]["reason"]) == (
            "blocked",
            "no_pages_in_registered_window",
        )
        assert store.get_axis(ANIME) == []
        assert node.verdict(job).satisfied is False
        return
    assert "airing" not in detail
    assert [(e.ordinal, e.season, e.in_season_no, e.title) for e in store.get_axis(ANIME)] == (
        _wiki_axis_without_anilist(_dated_wiki()[0])
    )
    assert node.verdict(job).satisfied is True


def test_fresh_seasonless_wiki_returns_to_the_wiki_path_when_only_the_date_signal_fired() -> None:
    """시즌 없는 위키(시즌 채움이 어차피 AniList를 묻는다)에서 날짜 신호만으로 열거를 시도했다가 멈췄다.

    위키에 등록에 없는 시즌이 없으니(선행 상영 날짜 같은 위키 쪽 오류일 수 있다) 종전 경로 결과로 돌아간다.
    """
    fandom, wiki = _dated_wiki(seasons=(None,) * 6)
    anilist, _ = _anilist(_finished(1, 101, 6, "2020-10-07"))
    store = InMemoryCollectStore()
    node = CollectNode(
        adapters=CollectAdapters(fandom=fandom, anilist=anilist),
        store=store,
        settings=CollectSettings(thin_plot_skip_chars=0, registered_seasons=(1,)),
    )
    job = _job()

    _run_all(node, job)
    detail = node.verdict(job).detail

    assert "infobox_template_pages" in [kind for kind, _ in wiki.calls]
    assert (detail["airing"]["status"], detail["airing"]["reason"]) == (
        "skipped",
        "no_pages_in_registered_window",
    )
    without_anilist = _wiki_axis_without_anilist(_dated_wiki(seasons=(None,) * 6)[0])
    assert [(e.ordinal, e.title) for e in store.get_axis(ANIME)] == [
        (n, title) for n, _season, _in_season, title in without_anilist
    ]
    assert {e.axis_rule for e in store.get_axis(ANIME)} == {None}


def test_fresh_enumerated_axis_needs_a_single_wiki_season_in_the_registered_window() -> None:
    """처음 온보딩 — 등록 창의 위키 문서가 두 위키 시즌에 걸치면(대응이 서더라도) 이 경로로 가지 않는다."""
    pages = [
        {"title": "OVA Episode 1", "raw_number": 1, "season": 1, "revision": "o1", "air_date": "1993-11-19"},
        {"title": "Dio the Invader", "raw_number": 1, "season": 1, "revision": "d", "air_date": "2012-10-06"},
    ]
    template_pages = [
        {"title": "A1", "raw_in_season_number": "1", "season": 6, "revision": "a1", "air_date": "2026-03-19"},
        {"title": "B1", "raw_in_season_number": "1", "season": 7, "revision": "b1", "air_date": "2026-03-26"},
    ]
    transport = FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "infobox_template_pages": {"pages": template_pages},
        },
    )
    two_seasons = [{**_sbr_media()[0]}, {**_sbr_media()[1], "season": 2}]
    anilist, _ = _anilist(*two_seasons)
    store = InMemoryCollectStore()
    node = CollectNode(
        adapters=CollectAdapters(fandom=FandomAdapter(transport, backoff=no_sleep()), anilist=anilist),
        store=store,
        settings=CollectSettings(thin_plot_skip_chars=0, use_subtitle=True, registered_seasons=(1, 2)),
    )
    job = _job()

    _run_all(node, job)
    verdict = node.verdict(job)

    assert store.get_axis(ANIME) == []
    assert verdict.detail["airing"]["reason"] == "pages_span_several_wiki_seasons"
    assert verdict.satisfied is False


def test_fresh_wiki_blocked_on_series_selection_turns_to_the_enumerated_axis() -> None:
    """같은 번호를 몇 년 떨어진 두 문서가 series 칸 없이 다툰다 — 종전 경로는 멈추고 열거 축이 선다."""
    pages = [
        {"title": "OVA Episode 1", "raw_number": 1, "season": 1, "revision": "o1", "air_date": "1993-11-19"},
        {"title": "Dio the Invader", "raw_number": 1, "season": 1, "revision": "d", "air_date": "2012-10-06"},
    ]
    template_pages = [
        *pages,
        {
            "title": SBR_TITLE,
            "raw_in_season_number": "1",
            "season": 6,
            "revision": "s1",
            "air_date": "2026-03-19",
        },
    ]
    transport = FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "profile": {"headings": []},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
            "infobox_template_pages": {"pages": template_pages},
        },
        plots={1: (SBR_PLOT, "s1")},
    )
    anilist, _ = _anilist(*_sbr_media())
    store = InMemoryCollectStore()
    node = CollectNode(
        adapters=CollectAdapters(fandom=FandomAdapter(transport, backoff=no_sleep()), anilist=anilist),
        store=store,
        settings=CollectSettings(
            thin_plot_skip_chars=0, use_subtitle=True, subtitle_synopsis_stage=True, registered_seasons=(1, 1)
        ),
    )
    job = _job()

    _run_all(node, job)
    verdict = node.verdict(job)

    assert [(e.ordinal, e.title) for e in store.get_axis(ANIME)][:2] == [(1, SBR_TITLE), (2, "")]
    assert ("assign_episodes", {"pages": [(SBR_TITLE, "1")]}) in transport.calls
    assert verdict.detail["series_select"]["status"] == "blocked"
    assert verdict.satisfied is True


# ── 방영 중 꼬리(종전 위키 축 + 문서 없는 회차) ──────────────────────
def _airing_wiki(count: int) -> tuple[FandomAdapter, FakeTransport]:
    pages = [
        {
            "title": f"Episode {n}",
            "raw_number": n,
            "season": 1,
            "is_redirect": False,
            "revision": f"r{n}",
            "air_date": aired_on,
        }
        for n, aired_on in _weekly("2026-10-01", count)
    ]
    transport = FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "profile": {"headings": []},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        plots={n: (_LONG_PLOT, f"r{n}") for n in range(1, count + 1)},
    )
    return FandomAdapter(transport, backoff=no_sleep()), transport


def _releasing(aired: int, *, season: int = 1, first: str = "2026-10-01") -> dict[str, object]:
    return {
        "season": season,
        "media_id": 301,
        "episodes": 12,
        "start_date": first,
        "status": "RELEASING",
        "next_airing_episode": aired + 1,
        "aired": _weekly(first, aired),
    }


def _airing_node(
    fandom: FandomAdapter,
    anilist: AniListAdapter,
    store: InMemoryCollectStore,
    *,
    use_subtitle: bool = True,
    music_source: str = "",
) -> CollectNode:
    return CollectNode(
        adapters=CollectAdapters(fandom=fandom, anilist=anilist),
        store=store,
        settings=CollectSettings(
            thin_plot_skip_chars=0,
            use_subtitle=use_subtitle,
            subtitle_synopsis_stage=True,
            registered_seasons=(1,),
            music_source=music_source,
        ),
    )


def test_fresh_airing_series_gets_docless_rows_for_aired_episodes_without_wiki_pages() -> None:
    fandom, wiki = _airing_wiki(3)
    anilist, _ = _anilist(_releasing(5))
    store = InMemoryCollectStore()
    node = _airing_node(fandom, anilist, store)
    job = _job()

    _run_all(node, job)
    verdict = node.verdict(job)

    axis = store.get_axis(ANIME)
    assert [(e.ordinal, e.title, e.provenance.source, e.axis_rule) for e in axis] == [
        (1, "Episode 1", "fandom", "airing"),
        (2, "Episode 2", "fandom", "airing"),
        (3, "Episode 3", "fandom", "airing"),
        (4, "", "anilist", "airing"),
        (5, "", "anilist", "airing"),
    ]
    fetched = [int(params["ordinal"]) for kind, params in wiki.calls if kind == "plot"]
    assert 4 not in fetched and 5 not in fetched  # 문서 없는 회차는 위키에 묻지 않는다
    assert store.get_plot_basis(ANIME, 5).basis == PLOT_BASIS_SUBTITLE
    assert verdict.satisfied is True
    assert verdict.detail["airing"]["docless"] == [4, 5]


def test_airing_marker_keeps_the_tail_and_a_new_wiki_page_replaces_its_docless_row() -> None:
    """위키에 4화 문서가 생기면 그 행이 문서 행으로 바뀐다 — 줄거리 원천 판정은 처음 정한 그대로다."""
    store = InMemoryCollectStore()
    first, _ = _anilist(_releasing(5))
    _run_all(_airing_node(_airing_wiki(3)[0], first, store), _job(1))

    later, _ = _anilist(_releasing(6))
    node = _airing_node(_airing_wiki(4)[0], later, store)
    job = _job(2)
    _run_all(node, job)

    axis = {e.ordinal: e for e in store.get_axis(ANIME)}
    assert sorted(axis) == [1, 2, 3, 4, 5, 6]
    assert (axis[4].title, axis[4].provenance.revision) == ("Episode 4", "r4")
    assert {e.axis_rule for e in axis.values()} == {"airing"}
    assert store.get_plot_basis(ANIME, 4).basis == PLOT_BASIS_SUBTITLE
    assert node.verdict(job).satisfied is True


@pytest.mark.parametrize(
    ("use_subtitle", "media", "reason"),
    [
        (False, _releasing(6), "subtitle_off"),
        (True, {**_releasing(6), "status": None}, "anilist_aired_unknown"),
    ],
    ids=["subtitle_off", "aired_unknown"],
)
def test_airing_marker_keeps_stored_docless_rows_when_the_tail_cannot_grow(
    use_subtitle: bool, media: dict[str, object], reason: str
) -> None:
    """꼬리를 못 늘리는 잡 — 지난 잡이 세운 문서 없는 행은 그대로 두고 수집은 통과한다(새 꼬리만 없다)."""
    store = InMemoryCollectStore()
    first, _ = _anilist(_releasing(5))
    _run_all(_airing_node(_airing_wiki(3)[0], first, store), _job(1))
    stored = store.get_axis(ANIME)

    later, _ = _anilist(media)
    node = _airing_node(_airing_wiki(3)[0], later, store, use_subtitle=use_subtitle)
    job = _job(2)
    _run_all(node, job)
    verdict = node.verdict(job)

    assert store.get_axis(ANIME) == stored
    assert verdict.detail["axis_dropped_stored_ordinals"] == []
    assert verdict.detail["airing"]["reason"] == reason
    assert verdict.satisfied is True
    # 자막만 꺼진 잡은 열거로 좌표를 매긴 정상 잡이고, 나머지는 저장된 좌표로 간 잡이다(관측 키로 드러난다).
    assert ("axis_frozen_reason" in verdict.detail) is (reason != "subtitle_off")


def _set_pages(transport: FakeTransport, **fields_by_number: dict[str, object]) -> None:
    """위키 문서 칸 바꾸기 — `{"n3": {...}}` 꼴로 번호별 칸을 덮어쓴다(발견 두 채널 모두)."""
    for key in ("episodes_category", "allpages"):
        for page in transport.responses[key]["pages"]:
            page.update(fields_by_number.get(f"n{page['raw_number']}", {}))


def _seasonless_wiki(count: int) -> tuple[FandomAdapter, FakeTransport]:
    fandom, transport = _airing_wiki(count)
    _set_pages(transport, **{f"n{n}": {"season": None} for n in range(1, count + 1)})
    return fandom, transport


def test_airing_marker_on_a_seasonless_wiki_does_not_go_through_the_season_fill() -> None:
    """시즌 없는 위키의 방영 중 작품 — 좌표는 매 잡 등록 열거에서 오고 종전 시즌 채움을 타지 않는다.

    시즌 채움(저장 시즌 보존 대조)을 타면 2잡부터 「앞서 AniList로 채운 시즌이 사라진다」로 매번 멈췄다.
    """
    store = InMemoryCollectStore()
    first, _ = _anilist(_releasing(5))
    job1 = _job(1)
    node1 = _airing_node(_seasonless_wiki(3)[0], first, store)
    _run_all(node1, job1)
    assert node1.verdict(job1).satisfied is True

    later, _ = _anilist(_releasing(6))
    node2 = _airing_node(_seasonless_wiki(4)[0], later, store)
    job2 = _job(2)
    _run_all(node2, job2)
    verdict = node2.verdict(job2)

    assert [(e.ordinal, e.season, e.in_season_no, e.title) for e in store.get_axis(ANIME)] == [
        (1, 1, 1, "Episode 1"),
        (2, 1, 2, "Episode 2"),
        (3, 1, 3, "Episode 3"),
        (4, 1, 4, "Episode 4"),
        (5, 1, 5, ""),
        (6, 1, 6, ""),
    ]
    assert "season_fill" not in verdict.detail
    assert verdict.satisfied is True


def test_fresh_two_season_airing_series_on_a_seasonless_wiki_takes_seasons_from_the_enumeration() -> None:
    """1기 끝·2기 방영 중 등록 + 시즌 없는 위키 — 꼬리가 좌표를 다 줘서 시즌 채움(회차 수 대조)이 없다."""
    season_one = {
        "season": 1,
        "media_id": 300,
        "episodes": 12,
        "start_date": "2026-07-01",
        "status": "FINISHED",
        "aired": _weekly("2026-07-01", 12),
    }
    fandom, transport = _airing_wiki(15)
    dates = dict(_weekly("2026-07-01", 15))
    _set_pages(transport, **{f"n{n}": {"season": None, "air_date": dates[n]} for n in range(1, 16)})
    anilist, _ = _anilist(season_one, {**_releasing(3, season=2, first="2026-09-23"), "media_id": 301})
    store = InMemoryCollectStore()
    node = CollectNode(
        adapters=CollectAdapters(fandom=fandom, anilist=anilist),
        store=store,
        settings=CollectSettings(
            thin_plot_skip_chars=0, use_subtitle=True, subtitle_synopsis_stage=True, registered_seasons=(1, 2)
        ),
    )
    job = _job()

    _run_all(node, job)
    verdict = node.verdict(job)

    assert [(e.ordinal, e.season, e.in_season_no) for e in store.get_axis(ANIME)] == [
        *[(n, 1, n) for n in range(1, 13)],
        (13, 2, 1),
        (14, 2, 2),
        (15, 2, 3),
    ]
    assert "season_fill" not in verdict.detail
    assert verdict.satisfied is True


def test_airing_marker_does_not_attach_a_misdated_wiki_page_to_a_docless_row() -> None:
    """위키 3·4화 문서가 한 주씩 밀린 날짜로 생겼다 — 붙이지 않고 문서 없는 행 그대로(이름·사유는 상세에)."""
    store = InMemoryCollectStore()
    first, _ = _anilist(_releasing(4))
    _run_all(_airing_node(_airing_wiki(2)[0], first, store), _job(1))
    stored = store.get_axis(ANIME)

    fandom, transport = _airing_wiki(4)
    _set_pages(transport, n3={"air_date": "2026-10-22"}, n4={"air_date": "2026-10-29"})
    later, _ = _anilist(_releasing(4))
    node = _airing_node(fandom, later, store)
    job = _job(2)
    _run_all(node, job)
    verdict = node.verdict(job)

    assert store.get_axis(ANIME) == stored
    assert [(p["title"], p["reason"]) for p in verdict.detail["airing"]["unattached_pages"]] == [
        ("Episode 3", "air_date_mismatch"),
        ("Episode 4", "air_date_mismatch"),
    ]
    assert "axis_frozen_reason" not in verdict.detail
    assert verdict.satisfied is True


def test_airing_marker_is_not_held_back_by_an_undated_next_episode_stub() -> None:
    """위키가 다음 화 빈 문서(방영일 없음)를 미리 만들었다 — 그 문서만 빼고 날짜까지 맞는 5·6화는 붙는다."""
    store = InMemoryCollectStore()
    first, _ = _anilist(_releasing(4))
    _run_all(_airing_node(_airing_wiki(3)[0], first, store), _job(1))

    fandom, transport = _airing_wiki(7)
    _set_pages(transport, n7={"air_date": None})
    later, _ = _anilist(_releasing(6))
    node = _airing_node(fandom, later, store)
    job = _job(2)
    _run_all(node, job)
    verdict = node.verdict(job)

    assert [(e.ordinal, e.title) for e in store.get_axis(ANIME)] == [(n, f"Episode {n}") for n in range(1, 7)]
    assert [(p["title"], p["reason"]) for p in verdict.detail["airing"]["unattached_pages"]] == [
        ("Episode 7", "beyond_registered_episodes")
    ]
    assert verdict.satisfied is True


def test_airing_marker_stops_when_the_registration_moves_stored_coordinates() -> None:
    """좌표가 실제로 부딪힐 때만 멈춘다 — 등록 시즌이 바뀌면 저장된 (시즌 1, N화)가 (시즌 2, N화)가 된다."""
    store = InMemoryCollectStore()
    first, _ = _anilist(_releasing(5))
    _run_all(_airing_node(_airing_wiki(3)[0], first, store), _job(1))
    stored = store.get_axis(ANIME)

    later, _ = _anilist(_releasing(6, season=2))
    node = _airing_node(_airing_wiki(4)[0], later, store)
    job = _job(2)
    _run_all(node, job)
    verdict = node.verdict(job)

    assert store.get_axis(ANIME) == stored
    assert verdict.satisfied is False
    assert verdict.detail["airing"]["reason"] == "stored_rows_moved"


def _drop_pages(transport: FakeTransport, *numbers: int) -> None:
    for key in ("episodes_category", "allpages"):
        pages = transport.responses[key]["pages"]
        transport.responses[key]["pages"] = [page for page in pages if page["raw_number"] not in numbers]


@pytest.mark.parametrize(
    ("wiki_pages", "missing", "aired"),
    [
        (5, (4,), 6),  # 4화보다 5화 문서가 먼저 — 종전 정규화는 5화를 (1, 4)로 매긴다
        (7, (4, 5, 6), 7),  # 저장된 꼬리 너머 7화 문서만 — 종전 정규화는 7화를 (1, 4)로 매긴다
    ],
    ids=["later_page_inside_tail", "later_page_beyond_tail"],
)
def test_airing_marker_places_a_later_wiki_page_by_its_ordinal_not_its_wiki_rank(
    wiki_pages: int, missing: tuple[int, ...], aired: int
) -> None:
    """위키가 뒤 회차 문서를 먼저 만든다 — 실제 정규화를 거쳐도 그 문서는 통산 번호의 열거 좌표에 앉고,
    같은 좌표가 둘이 되지 않으며, 빈자리는 문서 없는 행으로 남는다."""
    store = InMemoryCollectStore()
    first, _ = _anilist(_releasing(5))
    _run_all(_airing_node(_airing_wiki(3)[0], first, store), _job(1))

    fandom, transport = _airing_wiki(wiki_pages)
    _drop_pages(transport, *missing)
    later, _ = _anilist(_releasing(aired))
    node = _airing_node(fandom, later, store)
    job = _job(2)
    _run_all(node, job)
    verdict = node.verdict(job)

    axis = store.get_axis(ANIME)
    assert [(e.ordinal, e.season, e.in_season_no) for e in axis] == [(n, 1, n) for n in range(1, aired + 1)]
    assert [e.ordinal for e in axis if e.title] == [1, 2, 3, wiki_pages]
    assert verdict.satisfied is True


def test_fresh_airing_series_fills_a_gap_left_by_a_later_wiki_page() -> None:
    fandom, transport = _airing_wiki(4)
    _drop_pages(transport, 3)
    anilist, _ = _anilist(_releasing(5))
    store = InMemoryCollectStore()
    node = _airing_node(fandom, anilist, store)
    job = _job()

    _run_all(node, job)

    axis = store.get_axis(ANIME)
    assert [(e.ordinal, e.in_season_no, e.title, e.axis_rule) for e in axis] == [
        (1, 1, "Episode 1", "airing"),
        (2, 2, "Episode 2", "airing"),
        (3, 3, "", "airing"),
        (4, 4, "Episode 4", "airing"),
        (5, 5, "", "airing"),
    ]
    assert node.verdict(job).satisfied is True


def test_airing_marker_surfaces_a_stored_docless_row_the_enumeration_no_longer_holds() -> None:
    """AniList 방영분이 정정돼 줄었다 — 열거를 쓴 잡이라 범위 밖 저장 행을 남기지 않는다(덮지 못한 좌표)."""
    store = InMemoryCollectStore()
    first, _ = _anilist(_releasing(5))
    _run_all(_airing_node(_airing_wiki(3)[0], first, store), _job(1))

    corrected, _ = _anilist(_releasing(4))
    node = _airing_node(_airing_wiki(3)[0], corrected, store)
    job = _job(2)
    _run_all(node, job)
    verdict = node.verdict(job)

    assert verdict.detail["axis_dropped_stored_ordinals"] == [5]
    assert verdict.satisfied is False


def test_airing_marker_refuses_an_axis_holding_one_coordinate_twice() -> None:
    """좌표 불변식 — 저장분을 남긴 결과라도 한 축에 같은 (시즌, 시즌 안 번호)가 둘이면 적재하지 않는다."""
    store = InMemoryCollectStore()
    first, _ = _anilist(_releasing(5))
    _run_all(_airing_node(_airing_wiki(3)[0], first, store), _job(1))
    # 앞선 결함이 남긴 형태 — 7화 문서 행이 저장된 문서 없는 4화와 같은 (1, 4)에 앉아 있다.
    store.put_axis(ANIME, (replace(store.get_axis(ANIME)[2], ordinal=7, title="Episode 7", in_season_no=4),))
    stored = store.get_axis(ANIME)

    fandom, transport = _airing_wiki(7)
    _drop_pages(transport, 4, 5, 6)
    unknown, _ = _anilist({**_releasing(7), "status": None})  # 방영분을 몰라 저장된 좌표를 그대로 쓴다
    node = _airing_node(fandom, unknown, store)
    job = _job(2)
    _run_all(node, job)
    verdict = node.verdict(job)

    assert store.get_axis(ANIME) == stored
    assert verdict.satisfied is False
    assert verdict.detail["airing"]["reason"] == "duplicate_season_coordinates"


def test_fresh_airing_series_with_a_wiki_page_ahead_of_anilist_stays_unmarked() -> None:
    """위키가 AniList 방영분보다 앞선 회차 문서를 가졌다(방영 전 문서도 아니다) — 꼬리도 표지도 없다."""
    fandom, _ = _airing_wiki(3)
    anilist, _ = _anilist(_releasing(2, first="2026-10-08"))
    store = InMemoryCollectStore()
    node = _airing_node(fandom, anilist, store)
    job = _job()

    _run_all(node, job)

    assert {e.axis_rule for e in store.get_axis(ANIME)} == {None}
    assert node.verdict(job).detail["airing"]["reason"] == "wiki_ahead_of_anilist"


def test_fresh_airing_series_leaves_out_a_wiki_page_made_before_its_episode_aired() -> None:
    """방영 전에 미리 만든 3화 문서는 이번 축에 들지 않는다 — 1·2화만 표지를 달고 선다."""
    fandom, _ = _airing_wiki(3)
    anilist, _ = _anilist(_releasing(2))
    store = InMemoryCollectStore()
    node = _airing_node(fandom, anilist, store)
    job = _job()

    _run_all(node, job)

    assert [(e.ordinal, e.axis_rule) for e in store.get_axis(ANIME)] == [(1, "airing"), (2, "airing")]
    assert node.verdict(job).satisfied is True


def test_fresh_airing_series_caught_up_by_the_wiki_still_gets_the_marker() -> None:
    """처음 온보딩 때 위키가 방영분을 다 따라잡았어도 표지를 단다 — 다음 주 위키가 늦어도 꼬리를 세운다."""
    store = InMemoryCollectStore()
    first, _ = _anilist(_releasing(3))
    _run_all(_airing_node(_airing_wiki(3)[0], first, store), _job(1))
    assert {e.axis_rule for e in store.get_axis(ANIME)} == {"airing"}

    later, _ = _anilist(_releasing(4))
    _run_all(_airing_node(_airing_wiki(3)[0], later, store), _job(2))

    assert [(e.ordinal, e.title) for e in store.get_axis(ANIME)][-1] == (4, "")


def test_fresh_airing_series_without_subtitles_keeps_the_wiki_path_without_asking_anilist() -> None:
    fandom, _ = _airing_wiki(3)
    anilist, transport = _anilist(_releasing(5))
    store = InMemoryCollectStore()
    node = _airing_node(fandom, anilist, store, use_subtitle=False)

    _run_all(node, _job())

    assert [(e.ordinal, e.axis_rule) for e in store.get_axis(ANIME)] == [(1, None), (2, None), (3, None)]
    assert "anilist_season_media" not in [kind for kind, _ in transport.calls]


def test_fresh_airing_series_whose_air_dates_disagree_keeps_the_wiki_path_unmarked() -> None:
    """위키 방영일과 AniList 일정이 2주 어긋난다 — 꼬리 번호를 믿을 수 없어 잇지도 표지를 붙이지도 않는다."""
    fandom, _ = _airing_wiki(3)
    anilist, _ = _anilist(_releasing(5, first="2026-10-15"))
    store = InMemoryCollectStore()
    node = _airing_node(fandom, anilist, store)
    job = _job()

    _run_all(node, job)
    detail = node.verdict(job).detail

    assert [(e.ordinal, e.axis_rule) for e in store.get_axis(ANIME)] == [(1, None), (2, None), (3, None)]
    assert detail["airing"]["status"] == "skipped"
    assert detail["airing"]["reason"] == "tail_misaligned"


def test_fresh_airing_series_takes_the_registered_season_label() -> None:
    """방영일이 맞으면 좌표는 등록 열거에서 온다 — 위키가 시즌 1이라 해도 등록이 시즌 2면 (시즌 2, N화)다."""
    fandom, _ = _airing_wiki(3)
    anilist, _ = _anilist(_releasing(4, season=2))
    store = InMemoryCollectStore()
    _run_all(_airing_node(fandom, anilist, store), _job())

    assert [(e.ordinal, e.season, e.in_season_no, e.season_source) for e in store.get_axis(ANIME)] == [
        (n, 2, n, "anilist") for n in range(1, 5)
    ]


def test_episode_songs_are_not_read_for_docless_episodes() -> None:
    fandom, wiki = _airing_wiki(3)
    anilist, _ = _anilist(_releasing(5))
    node = _airing_node(fandom, anilist, InMemoryCollectStore(), music_source=MUSIC_SOURCE_EPISODE_INFOBOX)

    node.prepare(_job())

    asked = [int(params["ordinal"]) for kind, params in wiki.calls if kind == "episode_songs"]
    assert asked == [1, 2, 3]


def test_docless_rows_keep_the_season_axis_contract_fields() -> None:
    """문서 없는 행도 시즌·시즌 안 번호·방영일을 갖는다 — 자막 시즌 환산과 시즌 구성 표면의 재료다."""
    fandom, _ = _airing_wiki(3)
    anilist, _ = _anilist(_releasing(4))
    store = InMemoryCollectStore()
    _airing_node(fandom, anilist, store).prepare(_job())

    docless = store.get_axis(ANIME)[3]
    assert (docless.season, docless.in_season_no, docless.air_date, docless.season_source) == (
        1,
        4,
        "2026-10-22",
        "anilist",
    )


# ── 검증 라운드 회귀: 선행 상영·일정 쪽 실패·다음 쿨·작품 선택 막힘·부분 시즌 편집 ──────────


def _prescreen_node(
    store: InMemoryCollectStore, *, use_subtitle: bool, season: int | None
) -> tuple[CollectNode, FakeTransport]:
    """1화만 선행 상영(TV 첫 방송보다 14일 이름)이고 나머지는 TV 방영일인 한 작품 위키 — 처음 온보딩."""
    tv = [aired_on for _n, aired_on in _weekly("2020-10-03", 6)]
    dates = ["2020-09-19", *tv[1:]]
    pages = [
        {
            "title": f"Episode {n}",
            "raw_number": n,
            "season": season,
            "is_redirect": False,
            "revision": f"r{n}",
            "air_date": dates[n - 1],
        }
        for n in range(1, 7)
    ]
    template = [{**page, "raw_in_season_number": str(page["raw_number"])} for page in pages]
    wiki = FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "profile": {"headings": []},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
            "infobox_template_pages": {"pages": template},
        },
        plots={n: (_LONG_PLOT, f"r{n}") for n in range(1, 7)},
    )
    media = _finished(1, 101, 6, "2020-10-03")
    media["aired"] = _weekly("2020-10-03", 6)
    anilist, _ = _anilist(media)
    node = CollectNode(
        adapters=CollectAdapters(fandom=FandomAdapter(wiki, backoff=no_sleep()), anilist=anilist),
        store=store,
        settings=CollectSettings(
            thin_plot_skip_chars=0,
            use_subtitle=use_subtitle,
            subtitle_synopsis_stage=use_subtitle,
            registered_seasons=(1,),
        ),
    )
    return node, wiki


@pytest.mark.parametrize("season", [None, 1], ids=["seasonless_wiki", "season_1_wiki"])
def test_fresh_subtitle_work_whose_episode_one_premiered_early_keeps_the_wiki_path(
    season: int | None,
) -> None:
    """선행 상영 날짜로 열거 축에 들어가도, 창보다 이른 같은 위키 시즌 1화 문서가 있으면 종전 경로로 돌아간다.

    자막 사용 작품에서 그 1화 문서를 말없이 빼고 문서 없는 1화로 열거 축을 세우면 위키 1화 줄거리를 잃는다.
    """
    store = InMemoryCollectStore()
    node, _ = _prescreen_node(store, use_subtitle=True, season=season)
    job = _job()

    _run_all(node, job)
    detail = node.verdict(job).detail

    assert [(e.ordinal, e.title, e.axis_rule) for e in store.get_axis(ANIME)] == [
        (n, f"Episode {n}", None) for n in range(1, 7)
    ]
    assert store.get_source_chunk(ANIME, 1) is not None
    assert detail["airing"]["status"] == "skipped"
    assert {"title": "Episode 1", "ordinal": 1, "reason": "before_registered_window"} in detail["airing"][
        "unattached_pages"
    ]


def test_enumerated_axis_follows_a_wiki_that_counts_the_next_cour_in_the_same_season() -> None:
    """다음 쿨을 새 등록 시즌으로 붙여도 위키가 같은 시즌에서 4·5·6화로 이어 세면 그 문서를 붙인다.

    날짜만 ±3일로 맞는 다른 작품의 위키 시즌을 점수로 고르면 남의 줄거리가 붙는다.
    """
    pages = {k: v for k, v in PAGES.items() if k != SBR_TITLE}
    first = {
        f"SBR {n}": (_episode(f"{n} ({190 + n})", d, f"SBR plot {n}."), 6)
        for n, d in [(1, "March 19, 2026"), (2, "March 26, 2026"), (3, "April 2, 2026")]
    }
    second = {
        f"SBR {n}": (_episode(f"{n} ({190 + n})", d, f"SBR plot {n}."), 6)
        for n, d in [(4, "October 1, 2026"), (5, "October 8, 2026"), (6, "October 15, 2026")]
    }
    other = {
        f"Other {n}": (_episode(str(n), d, f"OTHER SHOW plot {n}."), 9)
        for n, d in [(1, "October 4, 2026"), (2, "October 11, 2026"), (3, "October 18, 2026")]
    }
    cour1 = _finished(1, 501, 3, "2026-03-19")
    cour1["aired"] = _weekly("2026-03-19", 3)
    cour2 = {**_releasing(3, season=2, first="2026-10-01"), "media_id": 502}
    store = InMemoryCollectStore()
    anilist, _ = _anilist(cour1)
    _run_all(
        _multipart_node(store, MultipartWikiClient(pages={**pages, **first}), anilist, registered=(1,)),
        _job(1),
    )
    anilist, _ = _anilist(cour1, cour2)
    node = _multipart_node(
        store,
        MultipartWikiClient(pages={**pages, **first, **second, **other}),
        anilist,
        registered=(1, 2),
    )
    job = _job(2)

    _run_all(node, job)

    assert [(e.ordinal, e.season, e.in_season_no, e.title) for e in store.get_axis(ANIME)][3:] == [
        (4, 2, 1, "SBR 4"),
        (5, 2, 2, "SBR 5"),
        (6, 2, 3, "SBR 6"),
    ]
    reasons = {u["title"]: u["reason"] for u in node.verdict(job).detail["airing"]["unattached_pages"]}
    assert reasons == {f"Other {n}": "other_wiki_season" for n in (1, 2, 3)}


def test_tail_marked_work_holds_its_axis_when_series_selection_blocks() -> None:
    """꼬리 표지 작품에서 작품 선택이 막힌 잡은 아무것도 쓰지 않고 멈춘다(저장된 문서 행을 덮지 않는다)."""
    store = InMemoryCollectStore()
    _run_all(_airing_node(_airing_wiki(4)[0], _anilist(_releasing(5))[0], store), _job(1))
    before = [(e.ordinal, e.title, e.axis_rule, e.provenance.revision) for e in store.get_axis(ANIME)]
    fandom, transport = _airing_wiki(4)
    ova = {
        "title": "OVA Episode 1",
        "raw_number": 1,
        "season": 1,
        "is_redirect": False,
        "revision": "ova",
        "air_date": "2015-01-01",
    }
    for key in ("episodes_category", "allpages"):
        transport.responses[key]["pages"].append(dict(ova))
    node = _airing_node(fandom, _anilist(_releasing(6))[0], store)
    job = _job(2)

    _run_all(node, job)
    verdict = node.verdict(job)

    assert [(e.ordinal, e.title, e.axis_rule, e.provenance.revision) for e in store.get_axis(ANIME)] == before
    assert verdict.satisfied is False
    assert verdict.detail["series_select"]["status"] == "blocked"


@pytest.mark.parametrize("fresh", [True, False], ids=["fresh", "marked"])
def test_tail_keeps_growing_when_the_next_cour_is_registered_before_it_airs(fresh: bool) -> None:
    """다음 쿨을 방영 전에 미리 등록해도(방영분 0) 앞 쿨의 꼬리는 매주 늘고, 처음 온보딩도 표지를 단다."""
    sequel = {
        "season": 2,
        "media_id": 302,
        "episodes": 12,
        "start_date": None,
        "status": "NOT_YET_RELEASED",
        "aired": [],
    }
    store = InMemoryCollectStore()
    if not fresh:
        _run_all(_airing_node(_airing_wiki(3)[0], _anilist(_releasing(5))[0], store), _job(1))
    node = _airing_node(_airing_wiki(4)[0], _anilist(_releasing(6), sequel)[0], store)
    job = _job(2)

    _run_all(node, job)

    assert [(e.ordinal, e.axis_rule) for e in store.get_axis(ANIME)] == [(n, "airing") for n in range(1, 7)]
    assert node.verdict(job).satisfied is True


@pytest.mark.parametrize("use_subtitle", [True, False], ids=["subtitle", "no_subtitle"])
@pytest.mark.parametrize("order", [(1, 2, 3), (2, 3, 1)], ids=["in_order", "shuffled"])
def test_enumerated_axis_keeps_attached_pages_when_the_wiki_moves_some_of_them_to_another_season(
    use_subtitle: bool, order: tuple[int, ...]
) -> None:
    """붙은 문서 일부만 위키 시즌 칸이 바뀌어도 붙은 문서는 모두 그 회차에 남는다(문서 순서와 무관)."""

    def wiki(seasons: dict[int, int | None]) -> MultipartWikiClient:
        pages = {k: v for k, v in PAGES.items() if k != SBR_TITLE}
        for n in order:
            aired_on = (date(2026, 3, 19) + timedelta(weeks=n - 1)).strftime("%B %-d, %Y")
            title = SBR_TITLE if n == 1 else f"SBR {n} (episode)"
            pages[title] = (_episode(f"{n} ({190 + n})", aired_on, f"SBR plot {n}."), seasons[n])
        return MultipartWikiClient(pages=pages)

    store = InMemoryCollectStore()
    _run_all(
        _multipart_node(store, wiki({1: None, 2: None, 3: None}), _anilist(*_sbr_media(2))[0],
                        registered=(1, 1), use_subtitle=use_subtitle),
        _job(1),
    )
    titles = [e.title for e in store.get_axis(ANIME)]
    node = _multipart_node(store, wiki({1: 6, 2: None, 3: None}), _anilist(*_sbr_media(2))[0],
                           registered=(1, 1), use_subtitle=use_subtitle)
    job = _job(2)

    _run_all(node, job)

    assert [e.title for e in store.get_axis(ANIME)] == titles
    assert node.verdict(job).satisfied is True


def _sbr_page(n: int, aired_on: str, season: int | None = 6) -> tuple[str, tuple[str, int | None]]:
    return f"SBR {n}", (_episode(f"{n} ({190 + n})", aired_on, f"SBR plot {n}."), season)


@pytest.mark.parametrize("use_subtitle", [True, False], ids=["subtitle", "no_subtitle"])
def test_enumerated_axis_keeps_the_continuation_shift_on_later_jobs(use_subtitle: bool) -> None:
    """이어 세는 다음 쿨이 한 번 붙은 뒤(3번째 잡)에도 밀기가 남아 위키 7화가 등록 시즌 2의 4화에 붙는다."""
    pages = {k: v for k, v in PAGES.items() if k != SBR_TITLE}
    first = dict(
        _sbr_page(n, d) for n, d in [(1, "March 19, 2026"), (2, "March 26, 2026"), (3, "April 2, 2026")]
    )
    second = dict(
        _sbr_page(n, d) for n, d in [(4, "October 1, 2026"), (5, "October 8, 2026"), (6, "October 15, 2026")]
    )
    third = dict([_sbr_page(7, "October 22, 2026")])
    cour1 = {**_finished(1, 501, 3, "2026-03-19"), "aired": _weekly("2026-03-19", 3)}
    store = InMemoryCollectStore()

    def run(seed: int, wiki: dict[str, tuple[str, int | None]], *media: dict[str, object]) -> None:
        registered = tuple(int(m["season"]) for m in media)  # type: ignore[call-overload]
        node = _multipart_node(
            store, MultipartWikiClient(pages=wiki), _anilist(*media)[0], registered=registered,
            use_subtitle=use_subtitle,
        )
        _run_all(node, _job(seed))

    run(1, {**pages, **first}, cour1)
    run(
        2,
        {**pages, **first, **second},
        cour1,
        {**_releasing(3, season=2, first="2026-10-01"), "media_id": 502},
    )
    run(
        3,
        {**pages, **first, **second, **third},
        cour1,
        {**_releasing(4, season=2, first="2026-10-01"), "media_id": 502},
    )

    assert [(e.ordinal, e.season, e.in_season_no, e.title) for e in store.get_axis(ANIME)][3:] == [
        (4, 2, 1, "SBR 4"),
        (5, 2, 2, "SBR 5"),
        (6, 2, 3, "SBR 6"),
        (7, 2, 4, "SBR 7"),
    ]


def test_enumerated_axis_does_not_continue_into_a_stray_special_of_the_previous_wiki_season() -> None:
    """앞 위키 시즌에 방영분보다 큰 번호의 특별편이 하나 있어도 날짜가 안 맞으면 이어 세지 않는다 — 다른 위키
    시즌을 날짜만으로 고르지도 않으니 다음 쿨은 문서 없는 행(자막)이다."""
    base = {k: v for k, v in PAGES.items() if k != SBR_TITLE}
    first = dict(
        _sbr_page(n, d) for n, d in [(1, "March 19, 2026"), (2, "March 26, 2026"), (3, "April 2, 2026")]
    )
    special = {"SBR Recap": (_episode("4 (194)", "June 1, 2026", "Recap special."), 6)}
    cour2_pages = {
        f"Part2 {n}": (_episode(f"{n} ({194 + n})", d, f"Cour2 plot {n}."), 7)
        for n, d in [(1, "October 1, 2026"), (2, "October 8, 2026"), (3, "October 15, 2026")]
    }
    cour1 = {**_finished(1, 501, 3, "2026-03-19"), "aired": _weekly("2026-03-19", 3)}
    store = InMemoryCollectStore()
    _run_all(
        _multipart_node(store, MultipartWikiClient(pages={**base, **first, **special}), _anilist(cour1)[0],
                        registered=(1,)),
        _job(1),
    )
    cour2 = {**_releasing(3, season=2, first="2026-10-01"), "media_id": 502}

    _run_all(
        _multipart_node(store, MultipartWikiClient(pages={**base, **first, **special, **cour2_pages}),
                        _anilist(cour1, cour2)[0], registered=(1, 2)),
        _job(2),
    )

    assert [(e.title, e.provenance.source) for e in store.get_axis(ANIME)][3:] == [("", "anilist")] * 3


@pytest.mark.parametrize("extra_parts", [0, 2, 23], ids=["same_length", "longer_by_2", "longer_by_23"])
def test_fresh_seasonless_multipart_wiki_still_enumerates_when_earlier_parts_are_longer(
    extra_parts: int,
) -> None:
    """시즌 칸 없는 여러 부 위키에서 앞 부(수년 전 방영)의 창 밖 번호를 선행 상영으로 오인하지 않는다."""
    pages = {k: (text, None) for k, (text, _s) in PAGES.items() if k != SBR_TITLE}
    for n in range(4, 4 + extra_parts):
        pages[f"Part 1 Episode {n}"] = (_episode(str(n), "January 1, 2013", f"Part one plot {n}."), None)
    pages[SBR_TITLE] = (PAGES[SBR_TITLE][0], None)
    store = InMemoryCollectStore()
    node = _multipart_node(store, MultipartWikiClient(pages=pages), _anilist(*_sbr_media())[0])
    job = _job()

    _run_all(node, job)

    axis = store.get_axis(ANIME)
    assert axis[0].title == SBR_TITLE
    assert {e.axis_rule for e in axis} == {"enumerated"}
    assert node.verdict(job).satisfied is True


def test_fresh_multipart_wiki_without_the_new_part_page_gets_a_docless_enumerated_axis() -> None:
    """위키 문서가 전부 등록 창보다 이르면(새 부 문서가 아직 없다) 문서 없는 열거 축을 세운다."""
    pages = {k: v for k, v in PAGES.items() if k != SBR_TITLE}
    store = InMemoryCollectStore()
    node = _multipart_node(store, MultipartWikiClient(pages=pages), _anilist(*_sbr_media())[0])
    job = _job()

    _run_all(node, job)

    assert [(e.ordinal, e.title, e.axis_rule) for e in store.get_axis(ANIME)] == [
        (n, "", "enumerated") for n in range(1, 6)
    ]
    assert node.verdict(job).satisfied is True


@pytest.mark.parametrize("extra_date", ["March 26, 2026", "July 1, 2026"], ids=["same_date", "other_date"])
def test_enumerated_axis_keeps_an_attached_page_when_a_same_numbered_page_appears(extra_date: str) -> None:
    """붙은 문서와 같은 번호의 새 문서가 생겨도 붙은 문서가 그 회차에 남는다(새 문서는 상세에만)."""

    def wiki(extra: dict[str, tuple[str, int | None]]) -> MultipartWikiClient:
        pages = {k: v for k, v in PAGES.items() if k != SBR_TITLE}
        for n in (1, 2, 3):
            aired_on = (date(2026, 3, 19) + timedelta(weeks=n - 1)).strftime("%B %-d, %Y")
            title = SBR_TITLE if n == 1 else f"SBR {n} (episode)"
            pages[title] = (_episode(f"{n} ({190 + n})", aired_on, f"SBR plot {n}."), 6)
        return MultipartWikiClient(pages={**pages, **extra})

    store = InMemoryCollectStore()
    _run_all(_multipart_node(store, wiki({}), _anilist(*_sbr_media(2))[0]), _job(1))
    extra = {"SBR 2 Extended (episode)": (_episode("2 (192)", extra_date, "Extended cut."), 6)}
    node = _multipart_node(store, wiki(extra), _anilist(*_sbr_media(2))[0])
    job = _job(2)

    _run_all(node, job)

    second = store.get_axis(ANIME)[1]
    assert (second.title, second.provenance.source) == ("SBR 2 (episode)", "fandom")
    assert {"title": "SBR 2 Extended (episode)", "ordinal": 2, "reason": "duplicate_number"} in node.verdict(
        job
    ).detail["airing"]["unattached_pages"]


def test_fresh_single_work_wiki_with_only_a_prescreened_first_episode_keeps_the_wiki_path() -> None:
    """위키에 선행 상영된 1화 문서 하나뿐이어도(TV 첫 방송보다 14일 이름) 「새 부 문서가 아직 없다」로 보지
    않는다 — 문서 없는 열거 축으로 1화 위키 줄거리를 버리지 않고 종전 경로로 간다."""
    fandom, transport = _airing_wiki(1)
    _set_pages(transport, n1={"air_date": "2026-09-17"})
    store = InMemoryCollectStore()
    node = _airing_node(fandom, _anilist(_releasing(3))[0], store)
    job = _job()

    _run_all(node, job)

    first = store.get_axis(ANIME)[0]
    assert (first.ordinal, first.title, first.axis_rule) == (1, "Episode 1", None)

