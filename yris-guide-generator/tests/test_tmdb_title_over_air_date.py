"""TMDB 회차 제목 매핑 — 방영일 단독 후보와 제목 정확·유일 일치가 갈리면 제목이 이긴다.

실측(진격의 거인): TMDB s4e14 「Savagery」의 방영일이 한 주 뒤 회차(s4e15 「Sole Salvation」)와 같은
날로 적혀 있었다. 방영일 단독 후보 규칙이 먼저 도는 종전 순서에서는 통산 74에 73의 제목이 붙고, 74의
제목은 겹침으로 큐에 갔으며, 73은 결손이었다 — 제목이 73과 글자 단위로 같았는데도.

여기서 고정하는 계약:
  ① 방영일 후보와 제목 유일 일치가 서로 다른 회차면 제목이 결합한다(처리 순서 무관).
  ② 제목이 아무 회차와도 안 맞으면 종전대로 방영일이 결합한다.
  ③ 축에 동명 회차가 있거나 소스가 같은 제목을 둘에 달았으면 제목은 방영일을 이기지 못한다.
  ④ 이긴 제목의 회차가 이미 차 있으면 방영일 후보로 되돌아가지 않는다(겹침으로 큐).
"""

from __future__ import annotations

from adapters.base import Provenance
from adapters.tmdb import TmdbEpisode
from pipeline.collect.assets import MARKER_ORDINAL_TAKEN, map_tmdb_titles
from pipeline.collect.types import AxisEntry


def _entry(ordinal: int, title: str, air_date: str | None) -> AxisEntry:
    return AxisEntry(
        ordinal=ordinal,
        season=4,
        in_season_no=ordinal - 59,
        title=f"{title} (Episode)",
        provenance=Provenance(source="fandom", revision=f"r{ordinal}"),
        air_date=air_date,
        episode_title=title,
    )


def _tmdb(number: int, title: str, air_date: str, *, season: int = 4) -> TmdbEpisode:
    return TmdbEpisode(
        title_ko=f"{title} KO",
        title_en=title,
        air_date=air_date,
        tmdb_season=season,
        tmdb_number=number,
        revision=f"tmdb-r{number}",
    )


# 진격의 거인 실측 좌표 — 73 「Savagery」(03-15) · 74 「Sole Salvation」(03-22). TMDB는 s4e14의
# 방영일을 03-22로 잘못 갖고 있다.
_AXIS = [
    _entry(72, "Children of the Forest", "2021-03-08"),
    _entry(73, "Savagery", "2021-03-15"),
    _entry(74, "Sole Salvation", "2021-03-22"),
    _entry(75, "Above and Below", "2021-03-29"),
]
_S4E14_WRONG_DATE = _tmdb(14, "Savagery", "2021-03-22")
_S4E15 = _tmdb(15, "Sole Salvation", "2021-03-22")


def _bound(result) -> dict[int, str | None]:
    return {t.ordinal: t.title_en for t in result.titles}


def test_exact_unique_title_wins_when_the_air_date_points_at_another_episode() -> None:
    """① — s4e14는 방영일로는 74, 제목으로는 73. 제목이 이겨 73에 붙고 74는 s4e15가 차지한다."""
    result = map_tmdb_titles(_AXIS, [_S4E14_WRONG_DATE, _S4E15])
    assert _bound(result) == {73: "Savagery", 74: "Sole Salvation"}
    assert result.unmapped == ()
    assert result.marker is None
    assert result.title_over_air_date == (("s4e14", 73),)


def test_the_outcome_does_not_depend_on_the_source_order() -> None:
    """① — s4e15가 먼저 74를 차지해도 s4e14는 제목으로 73에 붙는다(순서 의존 금지)."""
    result = map_tmdb_titles(_AXIS, [_S4E15, _S4E14_WRONG_DATE])
    assert _bound(result) == {73: "Savagery", 74: "Sole Salvation"}
    assert result.unmapped == ()
    assert result.title_over_air_date == (("s4e14", 73),)


def test_air_date_still_binds_when_the_title_matches_no_episode() -> None:
    """② — 제목이 축 어디와도 안 맞으면(오타·다른 표기) 종전대로 방영일 단독 후보가 결합한다."""
    typo = _tmdb(15, "Sole Salvations", "2021-03-22")
    result = map_tmdb_titles(_AXIS, [typo])
    assert _bound(result) == {74: "Sole Salvations"}
    assert result.title_over_air_date == ()


def test_a_title_shared_by_two_axis_episodes_cannot_override_the_air_date() -> None:
    """③ — 축에 동명 회차가 둘이면 어느 쪽인지 못 가리므로 방영일이 그대로 결합한다."""
    axis = [
        _entry(73, "Reunion", "2021-03-15"),
        _entry(74, "Sole Salvation", "2021-03-22"),
        _entry(75, "Reunion", "2021-03-29"),
    ]
    result = map_tmdb_titles(axis, [_tmdb(14, "Reunion", "2021-03-22")])
    assert _bound(result) == {74: "Reunion"}
    assert result.title_over_air_date == ()


def test_a_title_repeated_on_the_source_side_cannot_override_the_air_date() -> None:
    """③ — 소스가 같은 제목을 두 회차에 달았으면 제목 축이 흔들린 것이라 방영일이 결합한다."""
    twice = [_tmdb(14, "Savagery", "2021-03-22"), _tmdb(13, "Savagery", "2021-03-08")]
    result = map_tmdb_titles(_AXIS, twice)
    assert _bound(result) == {74: "Savagery", 72: "Savagery"}
    assert result.title_over_air_date == ()


def test_a_taken_title_target_is_queued_instead_of_falling_back_to_the_air_date() -> None:
    """④ — 제목이 이긴 회차가 이미 차 있으면(어드민 확정) 방영일 후보로 되돌아가지 않고 겹침 큐."""
    special = _tmdb(9, "Savagery", "2021-03-22", season=0)
    result = map_tmdb_titles(
        _AXIS, [special, _S4E15], confirmed_ordinals={"s4e15": 73}
    )
    # 확정분이 73을 먼저 차지했다. special은 방영일로는 74지만 제목은 73 — 74로 가지 않는다.
    assert _bound(result) == {73: "Sole Salvation"}
    assert [(u.episode.tmdb_number, u.marker) for u in result.unmapped] == [
        (9, MARKER_ORDINAL_TAKEN)
    ]
    assert result.title_over_air_date == ()


def test_placeholder_source_titles_never_drive_the_title_rule() -> None:
    """약속의 네버랜드 2기 — 소스 제목이 「Episode 1」뿐이면 그 값은 제목이 아니라 방영일이 결합한다."""
    prov = Provenance(source="fandom", revision="r")
    first = AxisEntry(1, 1, 1, "Episode 1", prov, air_date="2019-01-11", episode_title="121045")
    s2_first = AxisEntry(13, 2, 1, "Episode 13", prov, air_date="2021-01-08", episode_title=None)
    axis = [first, s2_first]
    tmdb = [_tmdb(1, "121045", "2019-01-11", season=1), _tmdb(1, "Episode 1", "2021-01-08", season=2)]
    result = map_tmdb_titles(axis, tmdb)
    assert _bound(result) == {1: "121045", 13: "Episode 1"}
    assert result.unmapped == ()
    assert result.title_over_air_date == ()
