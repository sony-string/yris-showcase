"""작품↔자막 소스 엔트리 대응 영속 + 부재 확인 큐의 소스 진입 링크.

엔트리 해소는 잡을 돌릴 때마다 소스 검색으로 다시 일어나고 잡이 끝나면 사라진다. 그런데 부재 확인은
소스를 눈으로 봐야 끝나는 판단이라, 대응이 남지 않으면 어드민은 확정할 때마다 작품 이름으로 소스를
다시 뒤진다. 여기 테스트는 발견 시점의 대응이 남고, 재발견이 그것을 갱신하고, 회차마다 **열어야 할
엔트리**가 큐 표면까지 도달하는지를 본다.

엔트리는 시즌 단위 폴더라 회차마다 볼 곳이 갈린다 — 특정되지 않으면 링크를 비운다(엉뚱한 시즌
폴더로 보내는 링크는 없는 것만 못하다).
"""

from __future__ import annotations

from adapters.subs import SubsAdapter
from orchestration.job import EpisodeRange
from pipeline.subtitle.mapping import MappingValidateNode
from pipeline.subtitle.records import AbsenceIssue, SourceEntry
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.builders import config_snapshot, make_spec
from tests.support.publish_fixtures import make_contract_store
from tests.support.subtitle_support import (
    FakeEpisodeAxis,
    FakeSubsFetcher,
    entry_file,
    run_node_units,
    subtitle_config,
)

_ANIME = 104
_SOURCE = "subs"
# 1기 = 통산 1~12화 · 2기 = 통산 13~24화.
_TWO_SEASON_AXIS = {
    **{n: (1, n) for n in range(1, 13)},
    **{n: (2, n - 12) for n in range(13, 25)},
}


def _node(store, fetcher, axis, *, buffer_k: int = 0):
    return MappingValidateNode(
        store=store,
        adapter=SubsAdapter(fetcher),
        axis=axis,
        subtitle_config=subtitle_config(buffer_k=buffer_k),
    )


def _two_season_source():
    return FakeSubsFetcher(
        [
            entry_file("Show", "Show S01E01.ass", season=1),
            entry_file("Show 2nd Season", "Show S02E01.ass", season=2),
        ]
    )


# ── 대응 영속 ────────────────────────────────────────────────────────
def test_source_discovery_persists_the_entry_correspondence() -> None:
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=sorted(_TWO_SEASON_AXIS), seasons=_TWO_SEASON_AXIS)
    node = _node(store, _two_season_source(), axis)
    spec = make_spec(episode_range=EpisodeRange(13, 13))

    run_node_units(node, spec, config_snapshot())

    entries = store.source_entries(spec.anime_id)
    assert [(e.entry, e.season, e.file_count) for e in entries] == [
        ("Show", 1, 1),
        ("Show 2nd Season", 2, 1),
    ]
    assert all(e.source == _SOURCE for e in entries)
    assert all(e.entry_url.startswith("https://") for e in entries)


def test_rediscovery_updates_the_correspondence_without_dropping_it() -> None:
    """엔트리가 늘거나 파일 수가 바뀌는 것이 반영돼야 링크가 낡지 않는다.

    목록에서 사라진 엔트리의 행은 지우지 않는다 — 소스가 잠깐 덜 주는 것과 없어진 것은 여기서
    구별되지 않고, 지우면 그 사이의 확인이 링크를 잃는다.
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=sorted(_TWO_SEASON_AXIS), seasons=_TWO_SEASON_AXIS)
    spec = make_spec(episode_range=EpisodeRange(13, 13))

    run_node_units(_node(store, _two_season_source(), axis), spec, config_snapshot())

    grown = FakeSubsFetcher(
        [
            entry_file("Show 2nd Season", "Show S02E01.ass", season=2),
            entry_file("Show 2nd Season", "Show S02E02.ass", season=2),
        ]
    )
    run_node_units(_node(store, grown, axis), spec, config_snapshot())

    by_entry = {e.entry: e for e in store.source_entries(spec.anime_id)}
    assert by_entry["Show 2nd Season"].file_count == 2  # 재발견분이 갱신한다
    assert by_entry["Show"].file_count == 1  # 이번 목록에 없던 엔트리도 남는다


# ── 회차별 진입 엔트리 ───────────────────────────────────────────────
def test_absence_candidate_carries_the_entry_of_its_own_season() -> None:
    """3기 회차의 부재를 확인하려면 3기 폴더를 열어야 한다 — 회차마다 볼 곳이 갈린다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=sorted(_TWO_SEASON_AXIS), seasons=_TWO_SEASON_AXIS)
    # 2기 엔트리에 통산 13화(2기 1화)를 주장하는 파일이 없다 → 부재 후보.
    fetcher = FakeSubsFetcher(
        [
            entry_file("Show", "Show S01E01.ass", season=1),
            entry_file("Show 2nd Season", "Show S02E02.ass", season=2),
        ]
    )
    node = _node(store, fetcher, axis)
    spec = make_spec(episode_range=EpisodeRange(13, 13))

    run_node_units(node, spec, config_snapshot())

    issue = store.absence_issue(spec.anime_id, _SOURCE, 13)
    assert issue.entry == "Show 2nd Season"


def test_a_single_entry_serves_every_episode() -> None:
    """전 시즌을 한 폴더에 담는 작품 — 회차의 시즌과 무관하게 열 곳은 하나다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=sorted(_TWO_SEASON_AXIS), seasons=_TWO_SEASON_AXIS)
    fetcher = FakeSubsFetcher([entry_file("Show", "Show 13.5 OVA.srt", season=1)])
    node = _node(store, fetcher, axis)
    spec = make_spec(episode_range=EpisodeRange(13, 13))

    run_node_units(node, spec, config_snapshot())

    assert store.absence_issue(spec.anime_id, _SOURCE, 13).entry == "Show"


def test_an_undetermined_entry_leaves_the_link_empty() -> None:
    """시즌을 모르는 엔트리가 여럿이면 고르지 않는다 — 부재 후보 자체는 그대로 올라간다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2], seasons={})
    fetcher = FakeSubsFetcher(
        [entry_file("a", "a 13.5 OVA.srt"), entry_file("b", "b 13.5 OVA.srt")]
    )
    node = _node(store, fetcher, axis)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.satisfied is False
    assert store.absence_issue(spec.anime_id, _SOURCE, 1).entry == ""


# ── 계약 표면 ────────────────────────────────────────────────────────
def test_absence_queue_exposes_the_source_entry_link() -> None:
    subtitle = InMemorySubtitleStore()
    subtitle.put_source_entry(
        SourceEntry(
            anime_id=_ANIME,
            source=_SOURCE,
            entry="Show 2nd Season",
            entry_url="https://subs.example/entry/Show 2nd Season",
            season=2,
            file_count=11,
        )
    )
    subtitle.put_absence_issue(
        AbsenceIssue(
            anime_id=_ANIME, episode_ordinal=13, source=_SOURCE, entry="Show 2nd Season"
        )
    )
    store, _ = make_contract_store(subtitle_status_source=subtitle)

    row = store.subtitle_absence_queue(_ANIME)[0]

    assert row.source_entry == "Show 2nd Season"
    assert row.source_entry_url == "https://subs.example/entry/Show 2nd Season"


def test_absence_row_survives_a_missing_entry_correspondence() -> None:
    """진입 링크가 없다고 확인 대기분이 사라지면 잡이 영영 안 풀린다 — 링크만 빈다."""
    subtitle = InMemorySubtitleStore()
    subtitle.put_absence_issue(AbsenceIssue(anime_id=_ANIME, episode_ordinal=13, source=_SOURCE))
    store, _ = make_contract_store(subtitle_status_source=subtitle)

    row = store.subtitle_absence_queue(_ANIME)[0]

    assert row.episode_ordinal == 13
    assert row.source_entry == ""
    assert row.source_entry_url == ""
