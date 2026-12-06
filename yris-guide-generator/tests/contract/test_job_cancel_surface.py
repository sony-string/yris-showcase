"""잡 취소 요청 계약 표면 — 요청 함수·잡 행 스탬프·잡 상태 뷰 노출.

발주는 계약으로 하는데 회수는 컨테이너 접근(프로세스 신호)으로 해야 하는 비대칭이 있었다. 요청을 잡
행에 적는 표면이 서면 어드민 화면에서 도는 잡을 멈출 수 있고, 러너가 단위 경계에서 그것을 읽는다.

여기서 보는 것: 요청이 **상태 전이가 아니라 스탬프**이고(상태의 주체는 러너 하나다), 대상 부재·종단
잡은 사유별로 거부되며, 재요청이 최초 스탬프를 지키고, 접수 사실이 잡 상태 표면에 실린다(화면이
그것을 못 보면 어드민은 요청이 유실됐다고 판단해 같은 요청을 반복한다).
"""

from __future__ import annotations

import os
import pathlib
import re
import uuid
from datetime import UTC, datetime

import pytest
from contracts import enums
from contracts.views import job_status
from observability.trace import CollectingAlertSink, RunObserver
from orchestration.dag import COLLECT
from orchestration.job import JobStatus
from orchestration.runner import DagRunner
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import (
    MutableClock,
    OutputStore,
    config_snapshot,
    full_registry,
    make_spec,
    place_running_job,
)
from tests.support.publish_fixtures import make_contract_store

_AT = datetime(2026, 8, 4, 9, 0, 0, tzinfo=UTC)
_LATER = datetime(2026, 8, 4, 15, 0, 0, tzinfo=UTC)
_ACTOR = "김어드민"
_OTHER_ACTOR = "박어드민"
_ANIME = 42

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_DDL = (_MIGRATIONS / "0106_orchestration_job_cancel_request.sql").read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", _DDL)


def _running_job(store: InMemoryJobStore, *, job_id: int = 2100):
    spec = make_spec(job_id=uuid.UUID(int=job_id), anime_id=_ANIME)
    place_running_job(store, spec, MutableClock(), snapshot={})
    return spec


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_cancel_request_columns_are_added_idempotently_over_the_immutable_ledger() -> None:
    for column in (
        "cancel_requested_at TIMESTAMPTZ",
        "cancel_requested_by TEXT",
        "cancel_reason TEXT",
    ):
        assert f"ADD COLUMN IF NOT EXISTS {column}" in _FLAT


def test_the_request_stamp_keeps_time_and_actor_together() -> None:
    """둘 중 하나만 있는 행은 감사에서 읽을 수 없다(행위자 열 공통 규율)."""
    assert "CHECK ((cancel_requested_at IS NULL) = (cancel_requested_by IS NULL))" in _FLAT
    assert "CHECK (cancel_requested_by IS NULL OR btrim(cancel_requested_by) <> '')" in _FLAT


def test_the_request_function_is_security_definer_with_pinned_search_path() -> None:
    """admin-api는 raw `pipeline_job` GRANT가 없다(부패 방지 계층) — 주입 방어도 함께."""
    assert "CREATE OR REPLACE FUNCTION contract.request_job_cancel(" in _DDL
    attr_block = "LANGUAGE plpgsql\nSECURITY DEFINER\nSET search_path = public, contract, pg_temp"
    assert _DDL.count(attr_block) == 1
    assert "contract.request_job_cancel(UUID, TEXT, TEXT) TO yris_admin_api" in _DDL


def test_the_request_is_a_stamp_and_never_moves_the_job_status() -> None:
    """요청자가 status를 옮기면 도는 러너가 자기 잡 행을 잃고 fencing(failed)으로 떨어진다."""
    start = _DDL.index("FUNCTION contract.request_job_cancel(")
    body = _DDL[start : _DDL.index("$$;", start)]
    assert "SET status" not in body
    assert "status = " not in body
    assert "SET cancel_requested_at = now_ts" in body


def test_the_request_function_refuses_a_missing_actor_and_a_terminal_job() -> None:
    assert "행위자 이름은 필수다(취소 요청자 감사)" in _DDL
    assert "취소 요청 대상 잡이 없다" in _DDL
    assert "종단 잡은 취소 대상이 아니다" in _FLAT
    # 갱신 조건 자체가 종단 잡을 배제한다 — 판정과 갱신 사이의 창에서 최후 방어선이 된다.
    assert "AND pj.status NOT IN ('succeeded', 'failed', 'canceled')" in _FLAT


def test_a_repeated_request_returns_success_without_touching_the_first_stamp() -> None:
    assert "IF already_at IS NOT NULL THEN RETURN true;" in _FLAT
    assert "AND pj.cancel_requested_at IS NULL" in _FLAT


def test_the_job_status_view_replacement_keeps_the_original_columns_in_place() -> None:
    """CREATE OR REPLACE는 기존 컬럼의 이름·순서를 바꾸면 거부된다 — 새 컬럼은 끝에만 붙는다."""
    body = _DDL[_DDL.index("CREATE OR REPLACE VIEW contract.v_job_status") :]
    positions = [
        body.index(column)
        for column in (
            "pj.job_id,",
            "pj.anime_id,",
            "AS job_type,",
            "AS current_stage,",
            "AS stage_states,",
            "pj.status,",
            "pj.failure_reason,",
            "pj.started_at,",
            "pj.finished_at,",
            "pj.requested_by,",
            "pj.cancel_requested_at,",
            "pj.cancel_requested_by",
        )
    ]
    assert positions == sorted(positions)


# ── 파이썬 계약(SQL 함수와 같은 거부 규칙) ────────────────────────────
def test_requesting_a_cancel_stamps_the_running_job_without_changing_its_status() -> None:
    store, jobs = make_contract_store()
    spec = _running_job(jobs)

    assert store.request_job_cancel(spec.job_id, "오발주", actor_name=_ACTOR, at=_AT) is True

    stamp = jobs.cancel_request(spec.job_id)
    assert (stamp.requested_by, stamp.reason, stamp.requested_at) == (_ACTOR, "오발주", _AT)
    assert jobs.get_job(spec.job_id).status is JobStatus.RUNNING  # 멈추는 것은 러너의 몫


def test_requesting_a_cancel_on_a_terminal_job_is_refused_with_its_own_reason() -> None:
    """늦었다는 사실은 그 자리에서 말해 줘야 다음 행동(결과를 되돌린다)이 안내된다."""
    store, jobs = make_contract_store()
    spec = _running_job(jobs)
    jobs.transition_job(
        spec.job_id, expected=JobStatus.RUNNING, to=JobStatus.SUCCEEDED, at=_AT, finished=True
    )

    with pytest.raises(enums.ContractEnumError, match="종단 잡"):
        store.request_job_cancel(spec.job_id, actor_name=_ACTOR, at=_LATER)

    assert jobs.cancel_request(spec.job_id) is None


def test_requesting_a_cancel_for_a_job_that_does_not_exist_is_refused() -> None:
    """대상 부재와 종단 잡을 한 사유로 뭉치면 「번호를 잘못 적었나, 늦었나」를 구분할 수 없다."""
    store, _jobs = make_contract_store()
    with pytest.raises(enums.ContractEnumError, match="없다"):
        store.request_job_cancel(uuid.UUID(int=9999), actor_name=_ACTOR, at=_AT)


def test_requesting_twice_is_a_success_that_keeps_the_first_stamp() -> None:
    store, jobs = make_contract_store()
    spec = _running_job(jobs)
    store.request_job_cancel(spec.job_id, "첫 사유", actor_name=_ACTOR, at=_AT)

    assert store.request_job_cancel(spec.job_id, "둘째 사유", actor_name=_OTHER_ACTOR, at=_LATER)

    stamp = jobs.cancel_request(spec.job_id)
    assert (stamp.requested_by, stamp.reason, stamp.requested_at) == (_ACTOR, "첫 사유", _AT)


def test_a_missing_actor_is_refused_like_every_other_write_contract() -> None:
    store, jobs = make_contract_store()
    spec = _running_job(jobs)
    for actor in (None, "   ", 7):
        with pytest.raises(enums.ContractEnumError):
            store.request_job_cancel(spec.job_id, actor_name=actor, at=_AT)
    assert jobs.cancel_request(spec.job_id) is None


def test_a_cancel_request_without_a_job_surface_is_refused() -> None:
    from contracts.store_memory import InMemoryContractStore

    with pytest.raises(enums.ContractEnumError):
        InMemoryContractStore().request_job_cancel(uuid.UUID(int=1), actor_name=_ACTOR, at=_AT)


def test_the_admin_request_actually_stops_a_running_job(tmp_path) -> None:
    """표면이 러너에 닿는지 — 요청 뒤 첫 단위 경계에서 canceled로 종단한다."""
    store, jobs = make_contract_store()
    spec = _running_job(jobs, job_id=2200)
    outputs = OutputStore()
    nodes = full_registry(episodes=[1, 2], outputs=outputs)
    assert store.request_job_cancel(spec.job_id, actor_name=_ACTOR, at=_AT) is True

    outcome = DagRunner(store=jobs, nodes=nodes, digesters={}, clock=MutableClock()).run(
        spec, config_snapshot(), RunObserver.for_job(spec.job_id, CollectingAlertSink())
    )

    assert outcome.final_status is JobStatus.CANCELED
    assert nodes[COLLECT].run_calls == []


# ── v_job_status 노출 ────────────────────────────────────────────────
def test_the_job_status_row_carries_the_cancel_request_while_the_job_still_runs() -> None:
    """접수와 반영 사이의 구간이 화면에 보여야 어드민이 같은 요청을 반복하지 않는다."""
    store, jobs = make_contract_store()
    spec = _running_job(jobs)
    store.request_job_cancel(spec.job_id, "오발주", actor_name=_ACTOR, at=_AT)

    row = job_status(jobs, spec.job_id)

    assert row.status == "running"  # 아직 도는 중 — 요청은 상태와 다른 축이다
    assert (row.cancel_requested_at, row.cancel_requested_by) == (_AT, _ACTOR)


def test_a_job_without_a_cancel_request_exposes_no_stamp() -> None:
    """요청 없음을 빈 값으로 지어내지 않는다(없음과 모름을 값으로 가르지 않는 규율의 반대편)."""
    jobs = InMemoryJobStore()
    spec = _running_job(jobs)

    row = job_status(jobs, spec.job_id)

    assert (row.cancel_requested_at, row.cancel_requested_by) == (None, None)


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


def _sql_place_job(cur, status: str = "running") -> str:
    job_id = str(uuid.uuid4())
    cur.execute(
        "INSERT INTO pipeline_job(job_id, anime_id, job_type, status, created_at, updated_at)"
        " VALUES (%s, 42, 'onboarding', %s, now(), now());",
        (job_id, status),
    )
    return job_id


@pytest.mark.pg
def test_sql_request_stamps_the_row_and_leaves_the_status_alone(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        job_id = _sql_place_job(cur)
        cur.execute(
            "SELECT contract.request_job_cancel(%s, %s, %s);", (job_id, _ACTOR, "오발주")
        )
        cur.execute(
            "SELECT status, cancel_requested_at IS NOT NULL, cancel_requested_by, cancel_reason"
            " FROM pipeline_job WHERE job_id = %s",
            (job_id,),
        )
        row = cur.fetchone()
    assert row == ("running", True, _ACTOR, "오발주")


@pytest.mark.pg
def test_sql_request_rejects_a_terminal_or_missing_job_and_a_blank_actor(pg_conn) -> None:
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        done_job = _sql_place_job(cur, status="succeeded")
        with pytest.raises(psycopg.errors.RaiseException):
            cur.execute("SELECT contract.request_job_cancel(%s, %s);", (done_job, _ACTOR))
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        cur.execute(
            "SELECT contract.request_job_cancel(%s, %s);",
            ("00000000-0000-0000-0000-0000000000ff", _ACTOR),
        )
    with pg_conn.cursor() as cur:
        live_job = _sql_place_job(cur)
        with pytest.raises(psycopg.errors.RaiseException):
            cur.execute("SELECT contract.request_job_cancel(%s, %s);", (live_job, "   "))


@pytest.mark.pg
def test_sql_request_is_idempotent_and_keeps_the_first_requester(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        job_id = _sql_place_job(cur)
        cur.execute("SELECT contract.request_job_cancel(%s, %s, %s);", (job_id, _ACTOR, "첫 사유"))
        cur.execute(
            "SELECT contract.request_job_cancel(%s, %s, %s);",
            (job_id, _OTHER_ACTOR, "둘째 사유"),
        )
        assert cur.fetchone()[0] is True
        cur.execute(
            "SELECT cancel_requested_by, cancel_reason FROM pipeline_job WHERE job_id = %s",
            (job_id,),
        )
        assert cur.fetchone() == (_ACTOR, "첫 사유")


@pytest.mark.pg
def test_sql_job_status_exposes_the_cancel_request(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        job_id = _sql_place_job(cur)
        cur.execute("SELECT contract.request_job_cancel(%s, %s);", (job_id, _ACTOR))
        cur.execute(
            "SELECT status, cancel_requested_at IS NOT NULL, cancel_requested_by"
            " FROM contract.v_job_status WHERE job_id = %s;",
            (job_id,),
        )
        assert cur.fetchone() == ("running", True, _ACTOR)


@pytest.mark.pg
def test_pg_adapters_agree_on_the_stamp_the_runner_polls(pg_conn) -> None:
    """프로덕션 어댑터 왕복 — 계약이 적은 스탬프를 러너 저장소가 그대로 읽는다."""
    from contracts.store_pg import PostgresContractStore
    from orchestration.store_pg import PostgresJobStore
    from pipeline.store_pg_base import PgDatabase

    with pg_conn.cursor() as cur:
        job_id = _sql_place_job(cur)
        done_job = _sql_place_job(cur, status="canceled")
    database = PgDatabase(dsn=_DSN)
    jobs = PostgresJobStore(_DSN)
    try:
        store = PostgresContractStore(database)
        assert jobs.cancel_request(uuid.UUID(job_id)) is None
        assert store.request_job_cancel(
            uuid.UUID(job_id), "오발주", actor_name=_ACTOR, at=_LATER
        )
        stamp = jobs.cancel_request(uuid.UUID(job_id))
        assert (stamp.requested_by, stamp.reason) == (_ACTOR, "오발주")
        with pytest.raises(enums.ContractEnumError, match="종단 잡"):
            store.request_job_cancel(uuid.UUID(done_job), actor_name=_ACTOR, at=_LATER)
    finally:
        database.close()
