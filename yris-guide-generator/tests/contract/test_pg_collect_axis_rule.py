"""`-m pg` 적합성 — 회차 축 규칙 표지(0204)의 실 PostgreSQL 왕복.

방영 중 경로로 선 축은 두 번째 잡부터 이 표지를 보고 같은 규칙을 탄다. 인메모리 기판은 레코드를 그대로 들고
있어 이 열이 PG에서 빠져도 결정적 스위트가 모른다 — 빠지면 두 번째 잡이 위키 축으로 돌아간다.

YRIS_TEST_PG_DSN 미설정 시 전량 skip.
"""

from __future__ import annotations

import os

import pytest
from adapters.base import Provenance
from pipeline.collect.airing import AXIS_RULE_AIRING, AXIS_RULE_ENUMERATED, DOCLESS_REVISION, DOCLESS_SOURCE
from pipeline.collect.store_pg import PostgresCollectStore
from pipeline.collect.types import AxisEntry
from pipeline.store_pg_base import PgDatabase

from tests.support.pg_store_fixtures import (
    MIGRATIONS_DIR,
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


def _axis(ordinal: int, rule: str | None, *, docless: bool = False) -> AxisEntry:
    return AxisEntry(
        ordinal=ordinal,
        season=1,
        in_season_no=ordinal,
        title="" if docless else f"Episode {ordinal}",
        provenance=(
            Provenance(source=DOCLESS_SOURCE, revision=DOCLESS_REVISION)
            if docless
            else Provenance(source="fandom", revision="r1")
        ),
        season_source="anilist",
        axis_rule=rule,
    )


def test_collect_axis_rule_round_trips_with_docless_rows(db) -> None:
    """문서 없는 행(빈 제목)도 축 조회에 실린다 — 제목 NULL 행만 빠지는 조회 조건과 갈리지 않는다."""
    store = PostgresCollectStore(db)
    store.put_axis(ANIME, (_axis(1, AXIS_RULE_ENUMERATED), _axis(2, AXIS_RULE_ENUMERATED, docless=True)))

    rows = store.get_axis(ANIME)

    assert [(e.ordinal, e.title, e.axis_rule, e.provenance.revision) for e in rows] == [
        (1, "Episode 1", AXIS_RULE_ENUMERATED, "r1"),
        (2, "", AXIS_RULE_ENUMERATED, DOCLESS_REVISION),
    ]


def test_collect_axis_rule_follows_the_latest_write(db) -> None:
    store = PostgresCollectStore(db)
    store.put_axis(ANIME, (_axis(1, None),))
    store.put_axis(ANIME, (_axis(1, AXIS_RULE_AIRING),))
    assert [e.axis_rule for e in store.get_axis(ANIME)] == [AXIS_RULE_AIRING]


def test_collect_axis_rejects_a_rule_outside_the_vocabulary(db) -> None:
    store = PostgresCollectStore(db)
    with pytest.raises(Exception, match="episode_axis_axis_rule_check"):
        store.put_axis(ANIME, (_axis(1, "tmdb"),))


def test_axis_rule_migration_reapplies_without_touching_marked_rows(db, store_dsn) -> None:
    import psycopg

    store = PostgresCollectStore(db)
    store.put_axis(ANIME, (_axis(1, AXIS_RULE_ENUMERATED),))

    ddl = (MIGRATIONS_DIR / "0204_collect_episode_axis_axis_rule.sql").read_text(encoding="utf-8")
    with psycopg.connect(store_dsn, autocommit=True) as conn, conn.cursor() as cur:
        cur.execute(ddl)  # 여러 문장 — 인자 없이 보내야 한 번에 실린다

    assert [e.axis_rule for e in store.get_axis(ANIME)] == [AXIS_RULE_ENUMERATED]
