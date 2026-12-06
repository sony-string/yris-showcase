"""TMDB 회차 제목 매핑 — 방영일 하루 차이는 정확 일치·제목 일치 다음의 마지막 순위로만 수용한다.

실측(2026-09-16): 심야 방송의 방영일을 위키와 TMDB가 다른 달력 날로 적는다 — 체인소맨(위키 10-11 ·
TMDB 10-12), 불꽃소방대(07-06 · 07-05), 마슐(04-07 · 04-08). 방향이 위키마다 달라 보정값을 둘 수 없고,
제목까지 못 맞으면(위키 제목이 「Episode 1」 자리표시) 회차 전부가 큐로 갔다.

여기서 고정하는 계약:
  ① 정확 일치도 제목 일치도 없을 때, 하루 차이 회차가 **하나뿐이면** 결합한다(관측 건수에 남긴다).
  ② 하루 차이 회차가 양쪽에 있으면(매일 방송) 결합하지 않는다.
  ③ 그 이웃의 방영일을 소스의 다른 항목이 정확히 쓰면 결합하지 않는다(이웃은 남의 회차).
  ④ 방영일 다중 후보 그룹은 이 규칙을 타지 않는다 · 제목 일치가 있으면 그쪽이 먼저다.
  ⑤ 정규 시즌 항목만 — 시즌 0 스페셜은 이웃 규칙을 타지 않는다.
  ⑥ 2차 패스 — 소스 목록 앞쪽 항목이 이웃 규칙으로 회차를 차지해, 뒤 항목의 제목 일치를 밀어내지 않는다.
"""

from __future__ import annotations

from adapters.base import Provenance
from adapters.tmdb import TmdbEpisode
from pipeline.collect.assets import MARKER_AIR_DATE_AMBIGUOUS, MARKER_UNRESOLVED, map_tmdb_titles
from pipeline.collect.types import AxisEntry


def _entry(ordinal: int, air_date: str | None, title: str | None = None) -> AxisEntry:
    return AxisEntry(
        ordinal=ordinal,
        season=1,
        in_season_no=ordinal,
        title=f"Episode {ordinal}",  # 문서명 자리표시 — 제목 축이 죽은 위키
        provenance=Provenance(source="fandom", revision=f"r{ordinal}"),
        air_date=air_date,
        episode_title=title or f"Episode {ordinal}",
    )


def _tmdb(number: int, title: str, air_date: str, *, season: int = 1) -> TmdbEpisode:
    return TmdbEpisode(f"{title} KO", title, air_date, season, number, f"tmdb-r{season}-{number}")


def _bound(result) -> dict[int, str | None]:
    return {t.ordinal: t.title_en for t in result.titles}


def test_a_lone_neighbouring_day_binds_when_nothing_else_matches() -> None:
    """① — 체인소맨: 위키는 10-11·10-18·10-25, TMDB는 하루 뒤. 제목은 자리표시라 못 맞는다."""
    axis = [_entry(1, "2022-10-11"), _entry(2, "2022-10-18"), _entry(3, "2022-10-25")]
    tmdb = [
        _tmdb(1, "Dog & Chainsaw", "2022-10-12"),
        _tmdb(2, "Arrival in Tokyo", "2022-10-19"),
        _tmdb(3, "Meowy's Whereabouts", "2022-10-26"),
    ]
    result = map_tmdb_titles(axis, tmdb)
    assert _bound(result) == {1: "Dog & Chainsaw", 2: "Arrival in Tokyo", 3: "Meowy's Whereabouts"}
    assert result.unmapped == ()
    assert result.air_date_adjacent == (("s1e1", 1), ("s1e2", 2), ("s1e3", 3))


def test_the_direction_of_the_one_day_offset_does_not_matter() -> None:
    """① — 불꽃소방대는 위키가 하루 뒤(07-06 vs TMDB 07-05)."""
    result = map_tmdb_titles([_entry(1, "2019-07-06")], [_tmdb(1, "Shinra Kusakabe Enlists", "2019-07-05")])
    assert _bound(result) == {1: "Shinra Kusakabe Enlists"}


def test_neighbours_on_both_sides_are_never_chosen() -> None:
    """② — 매일 방송: 하루 앞뒤에 회차가 하나씩이면 어느 쪽인지 못 가린다."""
    axis = [_entry(1, "2022-10-11"), _entry(2, "2022-10-13")]
    result = map_tmdb_titles(axis, [_tmdb(9, "Something Else", "2022-10-12")])
    assert result.titles == ()
    assert [u.marker for u in result.unmapped] == [MARKER_UNRESOLVED]
    assert result.air_date_adjacent == ()


def test_a_neighbour_whose_date_another_source_episode_owns_is_not_taken() -> None:
    """③ — 이웃 회차(10-11)의 방영일을 s1e1이 정확히 쓴다. s1e2는 그 이웃에 붙지 않는다."""
    # 10-12 문서는 위키에 아직 없다. 3화는 결합 안 된 채 남아 큐 적재 관문(미확보 회차 존재)을 연다.
    axis = [_entry(1, "2022-10-11"), _entry(3, "2022-10-25")]
    tmdb = [_tmdb(1, "Dog & Chainsaw", "2022-10-11"), _tmdb(2, "Arrival in Tokyo", "2022-10-12")]
    result = map_tmdb_titles(axis, tmdb)
    assert _bound(result) == {1: "Dog & Chainsaw"}
    assert [(u.episode.tmdb_number, u.marker) for u in result.unmapped] == [(2, MARKER_UNRESOLVED)]


def test_an_ambiguous_exact_date_group_does_not_fall_back_to_a_neighbour() -> None:
    """④ — 같은 날 두 회차가 있으면 제목 축으로만 판정하고, 하루 차이 이웃을 끌어오지 않는다."""
    axis = [_entry(1, "2022-10-11"), _entry(2, "2022-10-12"), _entry(3, "2022-10-12")]
    result = map_tmdb_titles(axis, [_tmdb(5, "Unknown", "2022-10-12")])
    assert result.titles == ()
    assert [u.marker for u in result.unmapped] == [MARKER_AIR_DATE_AMBIGUOUS]


def test_an_exact_title_match_still_comes_before_the_neighbouring_day() -> None:
    """④ — 제목이 다른 회차와 정확히 맞으면 하루 차이 이웃이 아니라 그 회차다."""
    axis = [_entry(1, "2022-10-11"), _entry(3, "2022-10-25", title="Meowy's Whereabouts")]
    result = map_tmdb_titles(axis, [_tmdb(3, "Meowy's Whereabouts", "2022-10-12")])
    assert _bound(result) == {3: "Meowy's Whereabouts"}
    assert result.air_date_adjacent == ()


def test_a_neighbour_outside_the_job_range_is_not_bound() -> None:
    """이웃이 범위 밖 회차면 이 잡의 결합 대상이 아니다(종전대로 큐·범위 밖 판별로 간다)."""
    outside = [_entry(1, "2022-10-11")]
    result = map_tmdb_titles(
        [_entry(2, "2022-10-18")], [_tmdb(1, "Dog & Chainsaw", "2022-10-12")], out_of_scope_axis=outside
    )
    assert result.titles == ()
    assert result.air_date_adjacent == ()


def test_a_special_listed_first_cannot_take_an_episode_that_a_regular_entry_matches_by_title() -> None:
    """⑤⑥ — 원피스 803: 시즌 0 스페셜이 803의 전날 방영일로 목록 앞에 있고, 진짜 803은 제목으로 맞는다."""
    axis = [_entry(803, "2017-08-20", title="The Past that He Let Go of! Vinsmoke Sanji!")]
    tmdb = [
        _tmdb(9, "Episode of East Blue", "2017-08-19", season=0),
        _tmdb(803, "The Past that He Let Go of! Vinsmoke Sanji!", "2017-08-27"),
    ]
    result = map_tmdb_titles(axis, tmdb)
    assert _bound(result) == {803: "The Past that He Let Go of! Vinsmoke Sanji!"}
    assert result.air_date_adjacent == ()


def test_a_regular_entry_listed_first_still_leaves_the_episode_to_the_later_title_match() -> None:
    """⑥ — 정규 항목이라도 이웃 규칙은 2차 패스라, 뒤에 오는 제목 일치 항목이 먼저 회차를 얻는다."""
    axis = [_entry(5, "2022-10-11", title="Rescue"), _entry(6, "2022-10-18", title="Kill Denji")]
    tmdb = [_tmdb(99, "Unmatched", "2022-10-12"), _tmdb(5, "Rescue", "2022-11-30")]
    result = map_tmdb_titles(axis, tmdb)
    assert _bound(result) == {5: "Rescue"}
    assert [u.episode.tmdb_number for u in result.unmapped] == [99]


def test_specials_never_use_the_neighbouring_day() -> None:
    """⑤ — 시즌 0 항목은 하루 차이 회차가 하나뿐이어도 결합하지 않는다."""
    axis = [_entry(1, "2022-10-11"), _entry(2, "2022-10-18")]
    result = map_tmdb_titles(axis, [_tmdb(1, "Recap Special", "2022-10-12", season=0)])
    assert result.titles == ()
    assert [u.marker for u in result.unmapped] == [MARKER_UNRESOLVED]
