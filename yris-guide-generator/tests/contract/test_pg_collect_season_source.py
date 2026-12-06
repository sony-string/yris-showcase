"""`-m pg` 적합성 — 회차 축 시즌 라벨 출처(0183)의 실 PostgreSQL 왕복.

시즌 없는 위키에 AniList 회차 수로 채운 시즌은 출처가 축에 남아야 한다(경계가 틀렸을 때 원인을 따라갈
유일한 흔적). 인메모리 기판은 레코드를 그대로 들고 있어 이 열이 PG에서 빠져도 결정적 스위트가 모른다.

YRIS_TEST_PG_DSN 미설정 시 전량 skip.
"""

from __future__ import annotations

import os

import pytest
from adapters.base import Provenance
from pipeline.collect.store_pg import PostgresCollectStore
from pipeline.collect.types import SEASON_SOURCE_ANILIST, SEASON_SOURCE_FANDOM, AxisEntry
from pipeline.store_pg_base import PgDatabase

from tests.support.pg_store_fixtures import (
    create_store_database,
    drop_store_database,
    live_precondition,
    truncate_all,
)

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
ANIME = 101


@pytest.fixture(scope="module")
def store_dsn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    pytest.importorskip("psycopg")
    reason = live_precondition(_DSN)
    if reason:
        pytest.skip(reason)
    dsn = create_store_database(_DSN)
    yield dsn
    drop_store_database(_DSN)


@pytest.fixture
def db(store_dsn):
    truncate_all(store_dsn)
    database = PgDatabase(dsn=store_dsn)
    yield database
    database.close()


def _axis(ordinal: int, season: int | None, source: str | None) -> AxisEntry:
    return AxisEntry(
        ordinal=ordinal,
        season=season,
        in_season_no=ordinal if season is not None else None,
        title=f"Episode {ordinal}",
        provenance=Provenance(source="fandom", revision="r1"),
        season_source=source,
    )


def test_collect_axis_season_source_round_trips_and_follows_the_latest_write(db) -> None:
    store = PostgresCollectStore(db)
    store.put_axis(ANIME, (_axis(1, None, None), _axis(2, 1, SEASON_SOURCE_FANDOM)))
    # 다음 수집이 AniList 채움으로 시즌을 세우면 출처도 함께 바뀐다(upsert가 열을 덮는다).
    store.put_axis(ANIME, (_axis(1, 1, SEASON_SOURCE_ANILIST),))

    by_ordinal = {e.ordinal: e for e in store.get_axis(ANIME)}
    assert (by_ordinal[1].season, by_ordinal[1].season_source) == (1, SEASON_SOURCE_ANILIST)
    assert by_ordinal[2].season_source == SEASON_SOURCE_FANDOM


def test_collect_axis_rejects_a_season_source_outside_the_vocabulary(db) -> None:
    store = PostgresCollectStore(db)
    with pytest.raises(Exception, match="episode_axis_season_source_check"):
        store.put_axis(ANIME, (_axis(1, 1, "tmdb"),))
