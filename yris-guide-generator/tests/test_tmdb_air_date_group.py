"""TMDB 회차 제목 매핑 — 방영일 중복 그룹 오결합 금지.

`by_air_date`가 `{방영일: 회차}` dict라 같은 날 방영된 회차 그룹에서 **마지막 회차만** 남았다.
실측 원피스(통산 1~1173 전수 조회)는 그런 그룹이 21개·43회차고 1999-12-29에 6·7·8화가 함께 나갔다 —
그룹당 1회차만 살아남아 **결합을 잃은 회차가 22건**이고, TMDB 6화가 통산 8화에 결합돼 **8화에 6화
제목이 게시**됐다(오결합에는 마커조차 없다).

여기서 고정하는 계약:
  ① 다중 후보 그룹은 방영일 축으로 결합하지 않는다(순서·위치 배정 금지 — 기각된 축).
  ② 제목 축으로 가려지면 그 건만 결합한다(승자 발명이 아니라 결정적 판정).
  ③ 제목으로도 못 가리면 미해소 큐 — 사유가 「후보 0」과 **구분**돼야 어드민이 할 일을 안다.
"""

from __future__ import annotations

from adapters.base import Provenance
from adapters.tmdb import TmdbEpisode
from pipeline.collect.assets import (
    MARKER_AIR_DATE_AMBIGUOUS,
    MARKER_UNRESOLVED,
    map_tmdb_titles,
)
from pipeline.collect.types import AxisEntry

from tests.support.wiki_fixtures import (
    ONEPIECE_EARLY_AIR_DATES,
    ONEPIECE_EARLY_TITLES,
    ONEPIECE_EARLY_TMDB_TITLES,
)


def _axis(ordinals: tuple[int, ...]) -> list[AxisEntry]:
    return [
        AxisEntry(
            ordinal=n,
            season=1,
            in_season_no=n,
            title=f"Episode {n}",  # 위키 페이지 제목(TMDB 원제와 영구 불일치)
            provenance=Provenance(source="fandom", revision=f"op-r{n}"),
            air_date=ONEPIECE_EARLY_AIR_DATES[n],
            episode_title=ONEPIECE_EARLY_TITLES[n],  # 회차 원제(제목 축)
        )
        for n in ordinals
    ]


def _tmdb(ordinals: tuple[int, ...]) -> list[TmdbEpisode]:
    return [
        TmdbEpisode(
            title_ko=f"{n}화",
            title_en=ONEPIECE_EARLY_TMDB_TITLES[n],
            air_date=ONEPIECE_EARLY_AIR_DATES[n],
            tmdb_season=1,
            tmdb_number=n,
            revision=f"tmdb-r{n}",
        )
        for n in ordinals
    ]


def test_same_air_date_group_never_binds_a_title_to_the_wrong_ordinal() -> None:
    """오결합 0 — 결합된 제목은 전부 그 회차의 제목이어야 한다(이번 사고의 직접 재현)."""
    result = map_tmdb_titles(_axis(tuple(range(1, 9))), _tmdb(tuple(range(1, 9))))
    bound = {t.ordinal: t.title_en for t in result.titles}
    for ordinal, title in bound.items():
        assert title == ONEPIECE_EARLY_TMDB_TITLES[ordinal]
    # 종전 결함의 지문: 통산 8에 6화 제목이 실렸다.
    assert bound.get(8) != ONEPIECE_EARLY_TMDB_TITLES[6]


def test_same_air_date_group_falls_back_to_the_title_axis_only() -> None:
    """그룹 안에서 제목이 정확히 맞는 건만 결합한다 — 나머지는 결합 없이 큐로 간다."""
    result = map_tmdb_titles(_axis(tuple(range(1, 9))), _tmdb(tuple(range(1, 9))))
    bound = sorted(t.ordinal for t in result.titles)
    # 1~5는 방영일 단독 후보라 그대로 결합. 6은 원제가 일치해 제목 축이 건진다. 7·8은 어휘가 갈린다.
    assert bound == [1, 2, 3, 4, 5, 6]
    assert sorted(u.episode.tmdb_number for u in result.unmapped) == [7, 8]


def test_unresolved_air_date_group_is_queued_with_its_own_reason() -> None:
    """사유 구분 — 「방영일 중복으로 판정 불가」가 「후보 0」과 같은 값이면 큐가 무엇을
    확정해야 하는지를 잃는다."""
    axis = _axis(tuple(range(1, 9)))
    orphan = TmdbEpisode("없는 회차", "Totally Unrelated", None, 0, 99, "tmdb-r99")
    result = map_tmdb_titles(axis, [*_tmdb((7, 8)), orphan])
    reasons = {u.episode.tmdb_number: u.marker for u in result.unmapped}
    assert reasons == {
        7: MARKER_AIR_DATE_AMBIGUOUS,
        8: MARKER_AIR_DATE_AMBIGUOUS,
        99: MARKER_UNRESOLVED,
    }


def test_single_candidate_air_date_still_binds_by_air_date() -> None:
    """1:1 방영일은 종전대로 방영일 축이 결합한다(제목 축으로 강등하지 않는다)."""
    axis = _axis((1, 2))
    # 제목을 통째로 바꿔 제목 축을 죽여도 방영일 단독 후보면 결합해야 한다.
    episodes = [
        TmdbEpisode("1화", "완전히 다른 제목", ONEPIECE_EARLY_AIR_DATES[1], 1, 1, "tmdb-r1")
    ]
    result = map_tmdb_titles(axis, episodes)
    assert [(t.ordinal, t.title_en) for t in result.titles] == [(1, "완전히 다른 제목")]
    assert result.unmapped == ()


def test_air_date_group_is_grouped_per_date_not_globally() -> None:
    """모호성은 **그 날짜 그룹에만** 걸린다 — 한 그룹이 모호하다고 다른 날짜가 강등되면 안 된다."""
    result = map_tmdb_titles(_axis((5, 6, 7, 8)), _tmdb((5, 7)))
    assert [t.ordinal for t in result.titles] == [5]  # 5는 단독 방영일 → 결합
    assert [(u.episode.tmdb_number, u.marker) for u in result.unmapped] == [
        (7, MARKER_AIR_DATE_AMBIGUOUS)
    ]


def test_group_membership_counts_episodes_outside_the_job_range() -> None:
    """모호성은 **축의 사실**이지 잡 범위의 사실이 아니다 — 그룹이 잡 경계에 걸리면 범위 안 구성원
    하나만 남아 다시 단독 후보로 보이고, 방영일 축이 그 회차에 남의 제목을 붙인다(사고 재발).
    """
    result = map_tmdb_titles(
        _axis((1, 2, 3, 4, 5, 6)),  # 범위 = 1~6, 같은 날 방영 그룹은 6·7·8
        _tmdb((1, 2, 3, 4, 5, 7)),  # TMDB 6화 부재(부분 커버리지) — 7화가 6화 자리를 노린다
        out_of_scope_axis=_axis((7, 8)),
    )
    assert 6 not in {t.ordinal for t in result.titles}
    assert [(u.episode.tmdb_number, u.marker) for u in result.unmapped] == [
        (7, MARKER_AIR_DATE_AMBIGUOUS)
    ]


def test_group_entirely_outside_the_range_is_dropped_not_queued() -> None:
    """구성원이 전부 범위 밖인 그룹은 이 잡이 결합할 대상이 없다 — 큐가 아니라 드롭이다."""
    result = map_tmdb_titles(
        _axis((1, 2, 3, 4, 5)),
        _tmdb((6, 7, 8)),
        out_of_scope_axis=_axis((6, 7, 8)),
    )
    assert result.unmapped == ()
    assert sorted(e.tmdb_number for e in result.out_of_scope) == [6, 7, 8]


def test_boundary_group_uses_titles_only_to_decide_the_range() -> None:
    """경계 그룹의 방영일은 범위 안 구성원과 같은 값이라 범위 판별 근거가 못 된다 — 제목만 쓴다.

    쓰면 범위 안 회차의 항목까지 「범위 밖」으로 조용히 버린다.
    """
    result = map_tmdb_titles(
        _axis((6, 7)),
        _tmdb((6, 7)),
        out_of_scope_axis=_axis((8,)),
    )
    assert result.out_of_scope == ()  # 8화와 같은 날짜지만 버리지 않는다
    assert [t.ordinal for t in result.titles] == [6]  # 원제 일치분만 결합
    assert [u.episode.tmdb_number for u in result.unmapped] == [7]


def test_contested_ordinals_are_the_in_range_members_of_a_group_that_actually_failed() -> None:
    """이미 적재된 제목을 결측으로 되돌려도 되는 좌표 = **이번 런이 실제로 다투다 못 가린** 그룹뿐."""
    result = map_tmdb_titles(
        _axis((1, 2, 3, 4, 5, 6, 7)),
        _tmdb((1, 2, 3, 6, 7)),  # 6·7이 같은 날짜로 들어와 다툰다(6은 원제 일치로 결합)
        out_of_scope_axis=_axis((8,)),
    )
    assert [u.episode.tmdb_number for u in result.unmapped] == [7]
    assert result.contested_ordinals == frozenset({6, 7})


def test_contested_is_empty_when_the_source_said_nothing_about_that_day() -> None:
    """소스가 그 날짜에 **아무 항목도 안 돌려준** 런은 판정한 것이 없다 — 지울 근거도 없다.

    축의 그룹 구성만으로 소거하면 응답이 짧은 런 하나가(부분 커버리지·쿼터 절단) 이미 확정된
    제목을 지운다 — 고치려던 것보다 큰 사고 방향이다.
    """
    result = map_tmdb_titles(
        _axis((1, 2, 3, 4, 5, 6, 7)),
        _tmdb((1, 2, 3)),  # 1999-12-29 항목이 하나도 없다
        out_of_scope_axis=_axis((8,)),
    )
    assert result.contested_ordinals == frozenset()


def test_contested_is_empty_when_no_air_date_group_exists() -> None:
    """단독 방영일만 있는 작품에서는 권위적 결측이 아예 발동하지 않는다(비파괴 규칙 유지)."""
    result = map_tmdb_titles(_axis((1, 2, 3)), _tmdb((1, 2, 3)))
    assert result.contested_ordinals == frozenset()
