"""`-m pg` 적합성 — 자막 줄거리 판·문장(0191)의 실 PostgreSQL 왕복.

인메모리 기판은 판 번호·활성 전환·트랜잭션을 dict로 흉내 낼 뿐이라, PG 쪽 판 번호 산출·부분 유일 색인·
CHECK·문장 외래 키가 어긋나도 결정적 스위트는 모른다. 같은 레코드 빌더로 같은 의미론을 잰다.

YRIS_TEST_PG_DSN 미설정 시 전량 skip.
"""

from __future__ import annotations

import os
from dataclasses import replace

import pytest
from pipeline.store_pg_base import PgDatabase
from pipeline.subtitle.synopsis.store_pg import PostgresSynopsisStore

from tests.support.pg_store_fixtures import (
    create_store_database,
    drop_store_database,
    live_precondition,
    truncate_all,
)
from tests.support.synopsis_records import ANIME, accepted_record, isolated_record

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")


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


def _comparable(record):
    """저장소가 정한 시각만 빼고 비교한다(PG는 서버 now)."""
    return replace(record, created_at=None)


def test_pg_round_trips_an_accepted_version_field_for_field(db) -> None:
    store = PostgresSynopsisStore(db)
    record = accepted_record()
    stored = store.put_accepted(record)
    assert (stored.version, stored.is_active, stored.attempt_count) == (1, True, 1)
    assert stored.created_at is not None
    expected = replace(record, version=1, is_active=True, attempt_count=1)
    assert _comparable(stored) == _comparable(expected)
    assert _comparable(store.active(ANIME, 3)) == _comparable(stored)


def test_pg_moves_the_active_pointer_and_keeps_old_versions(db) -> None:
    store = PostgresSynopsisStore(db)
    store.put_accepted(accepted_record())
    second = store.put_accepted(accepted_record(input_hash="h-2"))
    assert (second.version, second.is_active) == (2, True)
    assert store.active(ANIME, 3).input_hash == "h-2"
    rows = db.fetchall(
        "SELECT version, is_active FROM subtitle_synopsis WHERE anime_id = %s ORDER BY version", (ANIME,)
    )
    assert [(r["version"], r["is_active"]) for r in rows] == [(1, False), (2, True)]


def test_pg_isolated_versions_leave_the_active_one_alone_and_count_attempts(db) -> None:
    store = PostgresSynopsisStore(db)
    active = store.put_accepted(accepted_record())
    isolated = store.put_isolated(isolated_record())
    assert (isolated.version, isolated.is_active) == (2, False)
    assert store.active(ANIME, 3).version == active.version
    assert store.latest(ANIME, 3).version == 2
    assert store.bump_attempt(ANIME, 3, 2) == 2
    assert store.latest(ANIME, 3).attempt_count == 2
    with pytest.raises(LookupError):
        store.bump_attempt(ANIME, 3, 99)


def test_pg_actives_reads_a_whole_work_with_its_sentences(db) -> None:
    store = PostgresSynopsisStore(db)
    store.put_accepted(accepted_record(3))
    store.put_isolated(isolated_record(4))
    store.put_accepted(accepted_record(5))
    actives = store.actives(ANIME)
    assert sorted(actives) == [3, 5]
    assert len(actives[5].accepted_texts) == 5
    assert store.active(ANIME, 4) is None


def test_pg_deactivate_lowers_only_a_version_that_is_still_active(db) -> None:
    store = PostgresSynopsisStore(db)
    first = store.put_accepted(accepted_record())
    second = store.put_accepted(accepted_record(input_hash="h-2"))
    assert store.deactivate(ANIME, 3, first.version) is False
    assert store.active(ANIME, 3).version == second.version
    assert store.deactivate(ANIME, 3, second.version) is True
    assert store.active(ANIME, 3) is None
    assert store.actives(ANIME) == {}
    assert store.latest(ANIME, 3).version == second.version
    assert len(store.latest(ANIME, 3).accepted_texts) == 5  # 판·문장은 남는다
    assert store.deactivate(ANIME, 3, second.version) is False


def test_pg_schema_refuses_rows_the_records_would_refuse(db) -> None:
    """레코드 검증을 우회한 쓰기도 표가 막는다 — 사유 없는 격리·검증 안 된 accepted 문장·두 활성 판."""
    import psycopg

    store = PostgresSynopsisStore(db)
    store.put_accepted(accepted_record())
    with pytest.raises(psycopg.errors.CheckViolation):
        db.execute(
            "UPDATE subtitle_synopsis SET status = 'isolated' WHERE anime_id = %s AND version = 1", (ANIME,)
        )
    with pytest.raises(psycopg.errors.CheckViolation):
        db.execute(
            "UPDATE subtitle_synopsis_sentence SET verdict = NULL"
            " WHERE anime_id = %s AND version = 1 AND state = 'accepted'",
            (ANIME,),
        )
    store.put_isolated(isolated_record())
    with pytest.raises(psycopg.errors.CheckViolation):
        db.execute(
            "UPDATE subtitle_synopsis SET is_active = true WHERE anime_id = %s AND version = 2", (ANIME,)
        )
    with pytest.raises(psycopg.errors.UniqueViolation):
        db.execute(
            "INSERT INTO subtitle_synopsis (anime_id, episode_ordinal, version, status, is_active,"
            " input_hash, track, subtitle_digest, model, prompt_version, rewrite_prompt_version,"
            " verifier_model, verifier_prompt_version, rule_version)"
            " VALUES (%s, 3, 3, 'accepted', true, 'h', 'cc', 'd', 'm', 'p', 'r', 'v', 'vp', 'rule')",
            (ANIME,),
        )


def test_pg_deleting_a_version_takes_its_sentences(db) -> None:
    store = PostgresSynopsisStore(db)
    store.put_isolated(isolated_record())
    db.execute("DELETE FROM subtitle_synopsis WHERE anime_id = %s", (ANIME,))
    left = db.fetchone("SELECT count(*) AS n FROM subtitle_synopsis_sentence WHERE anime_id = %s", (ANIME,))
    assert left["n"] == 0
