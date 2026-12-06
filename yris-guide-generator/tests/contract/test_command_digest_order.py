"""미소화 명령의 적재 순서와 소화 실패 기록 — 인메모리·PG 어댑터가 같은 순서·같은 기록을 낸다.

대상: `orchestration.store_memory.InMemoryJobStore`·`orchestration.store_pg.PostgresJobStore`의
`unfulfilled_commands`(적재 시각 → command_id)·`record_digest_failure`·`clear_digest_failure`, 계약
메모리 저장소의 적재 시각 채움, `contract.v_admin_activity` 말미 두 열(`-m pg`).
"""

from __future__ import annotations

import json
import os
import pathlib
import uuid
from datetime import UTC, datetime, timedelta

import pytest
from orchestration.increment import order_source_fact_commands

from tests.support.publish_fixtures import make_contract_store

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_ANIME = 42
_AT = datetime(2026, 10, 20, 9, 0, tzinfo=UTC)
_ACTOR = "김검수"
_TARGET = {"anime_id": _ANIME, "boundary_n": 7, "lang": "en", "block_type": "character-graph"}

# 적재 순서대로 — 같은 사실의 삭제가 고치기보다 먼저 적재됐다.
_CORRECTIONS = [
    {"fold_key": "42:character:eren", "remove": True, "episode_ordinal": 7},
    {"view_path": "", "corrected_fields": {"description": "뷰만"}},
    {"fold_key": "42:character:eren", "episode_ordinal": 7, "fact_path": "characters.0",
     "corrected_fields": {"description": "x"}},
]


def _memory_order() -> list[int]:
    store, jobs = make_contract_store()
    ids = [
        store.enqueue_review_command(
            "delta_correct", _TARGET, correction, actor_name=_ACTOR, at=_AT + timedelta(seconds=i)
        )
        for i, correction in enumerate(_CORRECTIONS)
    ]
    ordered = order_source_fact_commands(jobs.unfulfilled_commands(_ANIME))
    return [ids.index(c.command_id) for c in ordered]


def test_memory_contract_store_stamps_the_load_time_and_the_order_puts_the_fix_first() -> None:
    store, jobs = make_contract_store()
    command_id = store.enqueue_review_command("delta_correct", _TARGET, _CORRECTIONS[1], actor_name=_ACTOR,
                                              at=_AT)

    assert jobs.get_command(command_id).created_at == _AT
    assert _memory_order() == [2, 1, 0]


def test_memory_activity_rows_carry_the_digest_failure() -> None:
    store, jobs = make_contract_store()
    command_id = store.enqueue_review_command("delta_correct", _TARGET, _CORRECTIONS[0], actor_name=_ACTOR,
                                              at=_AT)

    jobs.record_digest_failure(command_id, "CorrectionItemStale", _AT)
    row = store.admin_activity(_ANIME)[0]
    assert (row.last_digest_failure, row.last_digest_failed_at) == ("CorrectionItemStale", _AT)
    jobs.clear_digest_failure(command_id)
    assert store.admin_activity(_ANIME)[0].last_digest_failure is None


# ── `-m pg` ─────────────────────────────────────────────────────────
@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    from tests.support.pg_fixtures import DROP_TABLES, MIGRATION_FILES

    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        cur.execute("DROP SCHEMA IF EXISTS contract CASCADE;")
        cur.execute(f"DROP TABLE IF EXISTS {', '.join(DROP_TABLES)} CASCADE;")
        for name in MIGRATION_FILES:
            cur.execute((_MIGRATIONS / name).read_text(encoding="utf-8"))
    yield conn
    conn.close()


def _sql_enqueue(cur, correction: dict, at: datetime) -> str:
    cur.execute(
        "SELECT contract.enqueue_review_command('delta_correct', %s::jsonb, %s::jsonb, NULL, %s)",
        (json.dumps(_TARGET), json.dumps(correction), _ACTOR),
    )
    command_id = cur.fetchone()[0]
    # 적재 함수는 now()를 찍는다 — 한 트랜잭션 밖이라도 같은 마이크로초가 날 수 있어 시각을 고정한다.
    cur.execute("UPDATE review_command SET created_at = %s WHERE command_id = %s", (at, command_id))
    return str(command_id)


@pytest.mark.pg
def test_pg_and_memory_digest_in_the_same_order(pg_conn) -> None:
    from orchestration.store_pg import PostgresJobStore

    with pg_conn.cursor() as cur:
        ids = [_sql_enqueue(cur, c, _AT + timedelta(seconds=i)) for i, c in enumerate(_CORRECTIONS)]
    jobs = PostgresJobStore(_DSN)

    ordered = order_source_fact_commands(jobs.unfulfilled_commands(_ANIME))

    assert [ids.index(str(c.command_id)) for c in ordered] == _memory_order() == [2, 1, 0]
    assert all(c.created_at is not None for c in ordered)


@pytest.mark.pg
def test_pg_records_and_clears_the_digest_failure_and_the_activity_view_shows_it(pg_conn) -> None:
    from orchestration.store_pg import PostgresJobStore

    with pg_conn.cursor() as cur:
        command_id = uuid.UUID(_sql_enqueue(cur, _CORRECTIONS[0], _AT))
    jobs = PostgresJobStore(_DSN)

    jobs.record_digest_failure(command_id, "CorrectionItemStale", _AT)
    pending = jobs.unfulfilled_commands(_ANIME)[0]
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT last_digest_failure, last_digest_failed_at, activity_state"
            " FROM contract.v_admin_activity WHERE command_id = %s",
            (str(command_id),),
        )
        failed_row = cur.fetchone()
    jobs.clear_digest_failure(command_id)
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT last_digest_failure, last_digest_failed_at FROM contract.v_admin_activity"
            " WHERE command_id = %s",
            (str(command_id),),
        )
        cleared_row = cur.fetchone()

    assert (pending.last_digest_failure, pending.last_digest_failed_at) == ("CorrectionItemStale", _AT)
    assert failed_row == ("CorrectionItemStale", _AT, "open")
    assert cleared_row == (None, None)


@pytest.mark.pg
def test_pg_activity_view_keeps_every_earlier_column_in_order(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT column_name FROM information_schema.columns"
            " WHERE table_schema = 'contract' AND table_name = 'v_admin_activity' ORDER BY ordinal_position"
        )
        columns = [r[0] for r in cur.fetchall()]

    assert columns[-3:] == ["activity_state", "last_digest_failure", "last_digest_failed_at"]
    assert columns[:3] == ["command_id", "anime_id", "command_type"]
