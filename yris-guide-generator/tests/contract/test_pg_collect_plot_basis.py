"""`-m pg` 적합성 — 회차 줄거리 원천 판정 장부(0189)의 실 PostgreSQL 왕복.

인메모리 기판은 「없을 때만 쓴다」를 dict 조회로 흉내 낼 뿐이라, PG 쪽 ON CONFLICT DO NOTHING·재조회·CHECK·
소급 정리가 어긋나도 결정적 스위트는 모른다. 판정이 한 번 앉으면 바뀌지 않는다는 것이 이 장부의 전부다.

YRIS_TEST_PG_DSN 미설정 시 전량 skip.
"""

from __future__ import annotations

import os
from dataclasses import replace

import pytest
from pipeline.collect.plot_basis import (
    PLOT_BASIS_SUBTITLE,
    PLOT_BASIS_WIKI,
    REASON_FORCED_SUBTITLE,
    REASON_THIN_WIKI_PLOT,
    REASON_WIKI_PLOT_SUFFICIENT,
    THIN_WIKI_PLOT_CHARS,
    PlotBasisDecision,
)
from pipeline.collect.store_pg import PostgresCollectStore
from pipeline.store_pg_base import PgDatabase

from tests.support.pg_store_fixtures import (
    create_store_database,
    drop_store_database,
    live_precondition,
    truncate_all,
)

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
ANIME = 153288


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


def _decision(ordinal: int, basis: str = PLOT_BASIS_SUBTITLE, chars: int = 120) -> PlotBasisDecision:
    reason = REASON_THIN_WIKI_PLOT if basis == PLOT_BASIS_SUBTITLE else REASON_WIKI_PLOT_SUFFICIENT
    return PlotBasisDecision(
        anime_id=ANIME,
        episode_ordinal=ordinal,
        basis=basis,
        reason=reason,
        wiki_english_chars=chars,
        threshold_chars=THIN_WIKI_PLOT_CHARS,
        source_revision="r9",
        decided_job_id="job-1",
    )


def test_collect_plot_basis_round_trips_with_its_stamp(db) -> None:
    store = PostgresCollectStore(db)
    stored = store.record_plot_basis(_decision(6))

    assert stored.basis == PLOT_BASIS_SUBTITLE
    assert (stored.wiki_english_chars, stored.source_revision, stored.decided_job_id) == (120, "r9", "job-1")
    assert stored.decided_at is not None  # 서버 now가 찍는다
    assert store.get_plot_basis(ANIME, 6) == stored
    assert store.plot_basis_decisions(ANIME) == [stored]


def test_collect_plot_basis_keeps_the_first_decision_against_a_later_one(db) -> None:
    """재수집이 위키가 채워진 걸 보고 다시 판정해도 앉지 않는다 — 돌아오는 것은 첫 판정이다."""
    store = PostgresCollectStore(db)
    first = store.record_plot_basis(_decision(7))
    again = store.record_plot_basis(_decision(7, basis=PLOT_BASIS_WIKI, chars=4200))

    assert again == first
    assert store.plot_basis(ANIME) == {7: PLOT_BASIS_SUBTITLE}


def test_collect_plot_basis_schema_rejects_a_subtitle_row_without_the_thin_reason(db) -> None:
    """판정 규칙 밖에서 쓴 행(원천·사유 짝 위반)은 스키마가 막는다 — 코드 검증의 이중 방어."""
    with pytest.raises(Exception, match="episode_plot_basis_pair_ck"):
        db.execute(
            "INSERT INTO episode_plot_basis (anime_id, episode_ordinal, basis, reason,"
            " wiki_english_chars, threshold_chars) VALUES (%s, 1, 'subtitle', 'already_extracted', 0, 1500)",
            (ANIME,),
        )


def test_collect_plot_basis_takes_a_forced_subtitle_row_but_not_a_forced_wiki_row(db) -> None:
    """0193 — 강제 자막 원천 사유는 자막 원천과만 짝이다(위키 원천에 강제 사유를 적은 행은 스키마가
    막는다)."""
    store = PostgresCollectStore(db)
    forced = store.record_plot_basis(replace(_decision(8, chars=4200), reason=REASON_FORCED_SUBTITLE))
    assert (forced.basis, forced.reason) == (PLOT_BASIS_SUBTITLE, REASON_FORCED_SUBTITLE)
    with pytest.raises(Exception, match="episode_plot_basis_pair_ck"):
        db.execute(
            "INSERT INTO episode_plot_basis (anime_id, episode_ordinal, basis, reason,"
            " wiki_english_chars, threshold_chars) VALUES (%s, 9, 'wiki', 'forced_subtitle', 0, 1500)",
            (ANIME,),
        )


def test_collect_plot_basis_is_purged_with_the_episode(db) -> None:
    store = PostgresCollectStore(db)
    store.record_plot_basis(_decision(0))
    store.record_plot_basis(_decision(1))

    store.purge_episode(ANIME, 0)

    assert store.get_plot_basis(ANIME, 0) is None
    assert set(store.plot_basis(ANIME)) == {1}
