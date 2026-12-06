"""잡 상태 무판정 스칼라 노출(0123) — 구간·발주 시각·트레이스·토글이 계약 표면에 실린다.

존재 이유: 어드민 화면의 구간 재료(증분 프리필·요청 대 실제·요청 구간 합성·정렬·트레이스 링크·
어댑터 표시)가 저장층에만 있고 계약에 없었다 — 실검수 스냅샷 덤프가 raw JOIN으로 우회하던 목록
그대로다. 여기서 보는 것: ① 뷰 전문 교체가 기존 컬럼의 이름·순서를 지키고 새 컬럼을 끝에만
붙인다 ② 인메모리 쌍둥이(contracts.views)가 같은 값을 낸다(요청 구간·공집합 표식·실효 구간·
토글·트레이스·발주 시각) ③ 실 PG에서 뷰가 저장값을 그대로 낸다.
"""

from __future__ import annotations

import os
import pathlib
import re
import uuid
from dataclasses import replace
from datetime import UTC, datetime

import pytest
from contracts.views import job_status
from orchestration.job import EpisodeRange, JobStatus
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import MutableClock, make_spec, place_running_job

_AT = datetime(2026, 8, 5, 9, 0, 0, tzinfo=UTC)

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_DDL = (_MIGRATIONS / "0123_orchestration_job_status_scalar_exposure.sql").read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", _DDL)


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_the_replacement_keeps_original_columns_and_appends_scalars_at_the_end() -> None:
    """CREATE OR REPLACE는 기존 컬럼의 이름·순서 변경을 거부한다 — 새 컬럼은 끝에만 붙는다."""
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
            "pj.cancel_requested_by,",
            # ── 0123 추가분 — 반드시 종전 컬럼 전부의 뒤 ──
            "pj.requested_start,",
            "pj.requested_end,",
            "pj.requested_is_empty,",
            "pj.effective_start,",
            "pj.effective_end,",
            "pj.effective_is_empty,",
            "pj.source_toggles,",
            "pj.trace_id,",
            "pj.created_at AS queued_at",
        )
    ]
    assert positions == sorted(positions)


def test_the_replacement_keeps_the_judgment_aggregation_unchanged() -> None:
    """무판정 스칼라 노출이 목적이다 — 단계 판정 집계(0106 동형)가 그대로 실려 있어야 한다."""
    for marker in (
        "WHEN bool_or(u.status = 'running') THEN 'running'",
        "WHEN bool_or(u.status = 'failed') THEN 'failed'",
        "COALESCE(sv.isolated_count, count(*) FILTER (WHERE u.isolated))::int",
        "jsonb_object_agg(",
    ):
        assert marker in _DDL
    # 뷰 전문 교체 하나뿐 — 테이블·함수 변경이 섞이면 무판정 노출이라는 전제가 깨진다.
    assert _FLAT.count("CREATE OR REPLACE VIEW") == 1
    assert "ALTER TABLE" not in _FLAT
    assert "CREATE OR REPLACE FUNCTION" not in _FLAT


# ── 인메모리 쌍둥이(contracts.views.job_status) ───────────────────────
def test_a_running_job_exposes_requested_range_toggles_trace_and_queued_at() -> None:
    jobs = InMemoryJobStore()
    spec = replace(
        make_spec(job_id=uuid.UUID(int=2300), episode_range=EpisodeRange(start=4, end=6)),
        source_toggles={"subs": True, "anilist_image": False},
    )
    place_running_job(jobs, spec, MutableClock())

    row = job_status(jobs, spec.job_id)

    assert (row.requested_start, row.requested_end, row.requested_is_empty) == (4, 6, False)
    assert (row.effective_start, row.effective_end, row.effective_is_empty) == (None, None, None)
    assert row.source_toggles == {"subs": True, "anilist_image": False}
    assert row.trace_id == f"run-{spec.job_id}"
    assert row.queued_at is not None  # 발주(수립) 시각 — 실행 이력 정렬 축


def test_an_empty_range_job_is_marked_empty_instead_of_faking_a_range() -> None:
    """신규 회차 0(명령 소화 전용)은 구간 없음과 다른 값이다 — 프리필 모수에서 제외할 근거."""
    jobs = InMemoryJobStore()
    spec = make_spec(job_id=uuid.UUID(int=2301), episode_range=EpisodeRange.empty())
    place_running_job(jobs, spec, MutableClock())

    row = job_status(jobs, spec.job_id)

    assert (row.requested_start, row.requested_end) == (None, None)
    assert row.requested_is_empty is True


def test_a_finished_job_exposes_the_effective_range_the_increment_prefill_reads() -> None:
    jobs = InMemoryJobStore()
    spec = make_spec(job_id=uuid.UUID(int=2302), episode_range=EpisodeRange(start=1, end=3))
    place_running_job(jobs, spec, MutableClock())
    assert jobs.transition_job(
        spec.job_id,
        expected=JobStatus.RUNNING,
        to=JobStatus.SUCCEEDED,
        at=_AT,
        effective_range=EpisodeRange(start=1, end=2),
        finished=True,
    )

    row = job_status(jobs, spec.job_id)

    assert (row.effective_start, row.effective_end, row.effective_is_empty) == (1, 2, False)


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


@pytest.mark.pg
def test_sql_view_exposes_the_stored_scalars_verbatim(pg_conn) -> None:
    job_id = str(uuid.uuid4())
    with pg_conn.cursor() as cur:
        cur.execute(
            """
            INSERT INTO pipeline_job(
                job_id, anime_id, job_type, status,
                requested_start, requested_end, requested_is_empty,
                effective_start, effective_end, effective_is_empty,
                source_toggles, trace_id, created_at, updated_at)
            VALUES (%s, 42, 'incremental', 'succeeded', 4, 6, false, 4, 5, false,
                    '{"subs": true}'::jsonb, 'trace-42', now(), now());
            """,
            (job_id,),
        )
        cur.execute(
            "SELECT requested_start, requested_end, requested_is_empty,"
            "       effective_start, effective_end, effective_is_empty,"
            "       source_toggles, trace_id, queued_at IS NOT NULL"
            "  FROM contract.v_job_status WHERE job_id = %s;",
            (job_id,),
        )
        row = cur.fetchone()
    assert row == (4, 6, False, 4, 5, False, {"subs": True}, "trace-42", True)
