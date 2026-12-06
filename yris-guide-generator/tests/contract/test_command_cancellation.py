"""검토 명령 적재 취소 — 미소화 한정·소화와의 경쟁은 명시 판정.

명령 표에는 소화 여부 축뿐이라, 잘못 적재한 교정(오값·오대상)을 다음 잡이 소화하기 전에 물릴 방법이
0이었다. 잘못된 교정은 소화되는 순간 생성물에 반영되므로 사전 회수가 사후 역교정보다 싸고 안전하다.

여기서 보는 것: 취소가 **미소화 명령에만** 서고(소화분 회수는 역방향 명령의 몫이라 여기서 거부),
취소분이 소화 모수에서 빠지며, 잡이 명령을 읽은 뒤 취소가 끼는 창에서 **어느 쪽도 조용히 지나가지
않는다**(마킹이 거부되고 그 사실이 관측에 남는다).
"""

from __future__ import annotations

import os
import pathlib
import re
import uuid
from datetime import UTC, datetime

import pytest
from contracts import enums
from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.increment import digest_commands

from tests.support.publish_fixtures import make_contract_store, node_context

_AT = datetime(2026, 8, 3, 12, 0, 0, tzinfo=UTC)
_LATER = datetime(2026, 8, 3, 18, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_OTHER_ACTOR = "박검수"
_ANIME = 42
_TARGET = {"anime_id": _ANIME, "boundary_n": 1, "lang": "ko", "block_type": "episode-summary"}

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_DDL = (_MIGRATIONS / "0089_publish_review_command_cancel.sql").read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", _DDL)


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_cancel_columns_are_added_idempotently_over_the_immutable_ledger() -> None:
    for column in ("canceled_at TIMESTAMPTZ", "canceled_by BIGINT", "cancel_reason TEXT"):
        assert f"ADD COLUMN IF NOT EXISTS {column}" in _FLAT


def test_cancellation_is_a_stamp_not_a_delete() -> None:
    """행을 지우면 「그 명령이 있었다」는 사실째 사라져 오적재가 감사에서 없던 일이 된다."""
    assert "DELETE FROM review_command" not in _DDL


def test_cancel_stamp_keeps_time_and_actor_together() -> None:
    assert "CHECK ((canceled_at IS NULL) = (canceled_by IS NULL))" in _FLAT


def test_schema_forbids_a_row_that_is_both_fulfilled_and_canceled() -> None:
    """계약 함수·소화 마킹이 각각 조건부로 집행하는 규칙의 스키마측 이중 방어."""
    assert "CHECK (canceled_at IS NULL OR NOT fulfilled)" in _FLAT


def test_the_open_command_index_uses_the_same_predicate_as_the_query() -> None:
    """0022의 부분 인덱스는 취소 축을 모른다 — 조회가 실제로 쓰는 술어로 새 인덱스를 세운다."""
    assert "CREATE INDEX IF NOT EXISTS review_command_open" in _FLAT
    assert "WHERE fulfilled = false AND canceled_at IS NULL" in _FLAT


def test_cancel_contract_is_security_definer_with_pinned_search_path() -> None:
    assert "CREATE OR REPLACE FUNCTION contract.cancel_review_command(" in _DDL
    assert (
        "LANGUAGE plpgsql\nSECURITY DEFINER\nSET search_path = public, contract, pg_temp" in _DDL
    )


# ── 파이썬 계약(SQL 함수와 같은 거부 규칙) ────────────────────────────
def _enqueued():
    """적재된 명령 하나 — 취소 시나리오의 공통 선행."""
    store, jobs = make_contract_store()
    command_id = store.enqueue_review_command(
        "retranslate", _TARGET, None, "오역", actor_name=_ACTOR, at=_AT
    )
    return store, jobs, command_id


def test_canceling_an_unfulfilled_command_drops_it_from_the_digest_pool() -> None:
    """취소는 「이 명령을 소화하지 말라」는 판정이라 모수에서 빠지는 것이 그 실효다."""
    store, jobs, command_id = _enqueued()

    assert store.cancel_review_command(command_id, "오적재", actor_name=_OTHER_ACTOR, at=_LATER)

    assert jobs.unfulfilled_commands(_ANIME) == []
    assert jobs.get_command(command_id).canceled is True
    assert jobs.get_command(command_id).fulfilled is False  # 취소는 소화가 아니다


def test_cancellation_records_who_pulled_it_and_why() -> None:
    store, _jobs, command_id = _enqueued()

    store.cancel_review_command(command_id, "대상 오지정", actor_name=_OTHER_ACTOR, at=_LATER)

    audit = store.cancel_audit(command_id)
    assert (audit["actor_name"], audit["reason"], audit["canceled_at"]) == (
        _OTHER_ACTOR,
        "대상 오지정",
        _LATER,
    )


def test_canceling_a_fulfilled_command_is_refused_with_its_own_reason() -> None:
    """이미 반영된 것의 회수는 별개 의미론이다 — 섞으면 취소가 롤백으로 오독된다."""
    store, jobs, command_id = _enqueued()
    jobs.mark_command_fulfilled(command_id, _AT)

    with pytest.raises(enums.ContractEnumError, match="역방향 명령"):
        store.cancel_review_command(command_id, actor_name=_ACTOR, at=_LATER)

    assert jobs.get_command(command_id).canceled is False


def test_canceling_a_command_that_does_not_exist_is_refused() -> None:
    """대상 부재와 소화분을 한 사유로 뭉치면 「번호를 잘못 적었나, 늦었나」를 구분할 수 없다."""
    store, _jobs, _command_id = _enqueued()
    with pytest.raises(enums.ContractEnumError, match="없다"):
        store.cancel_review_command(uuid.UUID(int=9999), actor_name=_ACTOR, at=_LATER)


def test_canceling_twice_is_a_success_that_keeps_the_first_stamp() -> None:
    store, _jobs, command_id = _enqueued()
    store.cancel_review_command(command_id, "첫 사유", actor_name=_ACTOR, at=_AT)

    assert store.cancel_review_command(command_id, "둘째 사유", actor_name=_OTHER_ACTOR, at=_LATER)

    audit = store.cancel_audit(command_id)
    assert (audit["actor_name"], audit["reason"]) == (_ACTOR, "첫 사유")


def test_a_missing_actor_is_refused_like_every_other_write_contract() -> None:
    store, _jobs, command_id = _enqueued()
    with pytest.raises(enums.ContractEnumError):
        store.cancel_review_command(command_id, actor_name=None, at=_LATER)


def test_cancellation_without_a_command_surface_is_refused() -> None:
    from contracts.store_memory import InMemoryContractStore

    with pytest.raises(enums.ContractEnumError):
        InMemoryContractStore().cancel_review_command(
            uuid.UUID(int=1), actor_name=_ACTOR, at=_LATER
        )


# ── 소화와의 경쟁(잡이 읽은 뒤 취소가 끼는 창) ─────────────────────────
def test_a_command_canceled_mid_digestion_is_refused_the_fulfilment_mark() -> None:
    """마킹이 조용히 성공하면 취소가 무효가 된다 — 0행 판정으로 끊고 관측에 남긴다."""
    store, jobs, command_id = _enqueued()
    sink = CollectingAlertSink()
    observer = RunObserver(trace_id="run-cancel-race", sink=sink)

    def _digester_that_races_with_a_cancel(command, _ctx) -> bool:
        # 잡이 명령을 읽어 파급을 낸 사이 어드민이 그것을 물렸다.
        store.cancel_review_command(command.command_id, actor_name=_OTHER_ACTOR, at=_LATER)
        return True

    fulfilled = digest_commands(
        jobs,
        node_context(_ANIME),
        {"retranslate": _digester_that_races_with_a_cancel},
        observer,
        _LATER,
        scope=None,
    )

    assert fulfilled == []  # 마킹되지 않았다
    assert jobs.get_command(command_id).fulfilled is False
    assert [m.kind for m in sink.markers] == [MarkerKind.COMMAND_DIGEST_FAILED]
    assert "취소" in sink.markers[0].detail


def test_marking_a_live_command_still_succeeds() -> None:
    """가드가 취소분만 잡는지 대조 — 정상 경로가 함께 막히면 소화가 통째로 멎는다."""
    store, jobs, command_id = _enqueued()
    assert store is not None

    marked = jobs.mark_command_fulfilled(command_id, _LATER)

    assert marked is True
    assert jobs.get_command(command_id).fulfilled is True


# ── `-m pg` 라이브 왕복(DSN 미설정 시 skip) ────────────────────────────
_DSN = os.environ.get("YRIS_TEST_PG_DSN")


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


def _sql_enqueue(cur) -> str:
    import json

    cur.execute(
        "SELECT contract.enqueue_review_command('retranslate', %s::jsonb, NULL, '오역', %s);",
        (json.dumps(_TARGET), _ACTOR),
    )
    return cur.fetchone()[0]


@pytest.mark.pg
def test_sql_cancel_stamps_the_row_and_keeps_it_unfulfilled(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        command_id = _sql_enqueue(cur)
        cur.execute("SELECT contract.cancel_review_command(%s, %s, %s);",
                    (command_id, "오적재", _OTHER_ACTOR))
        cur.execute(
            "SELECT fulfilled, canceled_at IS NOT NULL, canceled_by, cancel_reason"
            " FROM review_command WHERE command_id = %s",
            (command_id,),
        )
        row = cur.fetchone()
    assert row == (False, True, _OTHER_ACTOR, "오적재")


@pytest.mark.pg
def test_sql_cancel_rejects_a_fulfilled_or_missing_command(pg_conn) -> None:
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        command_id = _sql_enqueue(cur)
        cur.execute("UPDATE review_command SET fulfilled = true WHERE command_id = %s;",
                    (command_id,))
        with pytest.raises(psycopg.errors.RaiseException):
            cur.execute("SELECT contract.cancel_review_command(%s, NULL, %s);",
                        (command_id, _ACTOR))
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        cur.execute(
            "SELECT contract.cancel_review_command(%s, NULL, %s);",
            ("00000000-0000-0000-0000-0000000000ff", _ACTOR),
        )


@pytest.mark.pg
def test_sql_schema_blocks_a_fulfilment_written_around_the_contract(pg_conn) -> None:
    """취소된 명령에 소화 표시를 직접 붙이는 경로도 막힌다(코드 검증의 스키마측 이중 방어)."""
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        command_id = _sql_enqueue(cur)
        cur.execute("SELECT contract.cancel_review_command(%s, NULL, %s);", (command_id, _ACTOR))
        with pytest.raises(psycopg.errors.CheckViolation):
            cur.execute("UPDATE review_command SET fulfilled = true WHERE command_id = %s;",
                        (command_id,))


@pytest.mark.pg
def test_pg_adapters_agree_on_the_pool_and_the_refused_mark(pg_conn) -> None:
    """프로덕션 어댑터 왕복 — 취소분이 모수에서 빠지고 그 명령의 소화 마킹이 0행으로 떨어진다."""
    from contracts.store_pg import PostgresContractStore
    from orchestration.store_pg import PostgresJobStore
    from pipeline.store_pg_base import PgDatabase

    dsn = _DSN
    with pg_conn.cursor() as cur:
        kept = _sql_enqueue(cur)
        pulled = _sql_enqueue(cur)
    database = PgDatabase(dsn=dsn)
    jobs = PostgresJobStore(dsn)
    try:
        store = PostgresContractStore(database)
        assert store.cancel_review_command(
            uuid.UUID(str(pulled)), "오적재", actor_name=_OTHER_ACTOR, at=_LATER
        )
        open_ids = [str(c.command_id) for c in jobs.unfulfilled_commands(_ANIME)]
        assert open_ids == [str(kept)]
        assert jobs.mark_command_fulfilled(uuid.UUID(str(pulled)), _LATER) is False
        assert jobs.mark_command_fulfilled(uuid.UUID(str(kept)), _LATER) is True
        with pytest.raises(enums.ContractEnumError, match="역방향 명령"):
            store.cancel_review_command(uuid.UUID(str(kept)), actor_name=_ACTOR, at=_LATER)
    finally:
        database.close()
