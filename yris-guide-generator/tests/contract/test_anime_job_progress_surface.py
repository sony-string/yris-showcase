"""작품 단위 실행 진행 요약(0125 v_anime_job_progress) — 어드민 렌더 표면(응답 DTO 성격).

존재 이유: 작품 카드·대시보드의 요청 구간 합성, 상세 히어로의 진행 총합, 증분 발주 프리필,
최신 잡 상태가 전부 잡 목록의 클라이언트 집계였다 — 화면마다 산식이 중복되면 갈리는 순간
화면끼리 다른 숫자를 말한다. 여기서 보는 것: ① 프리필 의미론이 파이프라인 산출
(compute_increment_start)과 동형이다 — 성공 실효 이력이 없으면 NULL(1을 지어내지 않음)
② 신규 회차 0 잡이 구간 합성에서 빠진다 ③ 최신 잡 선정이 결정적이다 ④ 실 PG 동형.
"""

from __future__ import annotations

import os
import pathlib
import re
import uuid
from datetime import UTC, datetime

import pytest
from contracts.views import anime_job_progress
from orchestration.job import EpisodeRange, JobStatus, JobType
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import MutableClock, make_spec, place_running_job

_AT = datetime(2026, 8, 5, 9, 0, 0, tzinfo=UTC)
_ANIME = 42

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_DDL = (_MIGRATIONS / "0125_orchestration_anime_job_progress.sql").read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", _DDL)


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_the_prefill_mirrors_the_pipeline_derivation_instead_of_inventing_one() -> None:
    """증분 시작 = 성공 잡 비공집합 실효 끝 최댓값+1 — compute_increment_start와 같은 술어여야
    화면 프리필과 파이프라인 자동 산출이 같은 숫자를 말한다."""
    assert _FLAT.count("pj.status = 'succeeded' AND NOT COALESCE(pj.effective_is_empty, false)") == 2
    assert "+ 1 AS next_incremental_start" in _FLAT
    # 구간 합성은 신규 회차 0 잡(구간을 말하지 않는 잡)을 뺀다.
    assert "FILTER (WHERE NOT pj.requested_is_empty)" in _FLAT


def test_the_view_is_a_read_only_aggregate_with_a_deterministic_latest_pick() -> None:
    assert _FLAT.count("CREATE OR REPLACE VIEW") == 1
    assert "ALTER TABLE" not in _FLAT
    assert "CREATE OR REPLACE FUNCTION" not in _FLAT
    # 최신 잡 선정 — 발주 시각 최신·동시각이면 job_id 역순(동률도 결정적).
    assert "ORDER BY j2.created_at DESC, j2.job_id DESC" in _DDL
    assert "COALESCE(j2.job_type, 'invalid')" in _DDL  # degenerate 행 센티넬(0106 동형)


# ── 인메모리 쌍둥이(contracts.views.anime_job_progress) ───────────────
def _finish(jobs: InMemoryJobStore, job_id: uuid.UUID, effective: EpisodeRange) -> None:
    assert jobs.transition_job(
        job_id,
        expected=JobStatus.RUNNING,
        to=JobStatus.SUCCEEDED,
        at=_AT,
        effective_range=effective,
        finished=True,
    )


def test_progress_aggregates_ranges_prefill_and_latest_across_the_job_history() -> None:
    jobs = InMemoryJobStore()
    clock = MutableClock()
    onboarding = make_spec(job_id=uuid.UUID(int=2500), episode_range=EpisodeRange(start=1, end=3))
    place_running_job(jobs, onboarding, clock)
    _finish(jobs, onboarding.job_id, EpisodeRange(start=1, end=3))
    clock.advance(60)
    # 명령 소화 전용 잡(신규 회차 0) — 구간 합성·진행 총합 어느 쪽에도 끼면 안 된다.
    command_only = make_spec(job_id=uuid.UUID(int=2501), episode_range=EpisodeRange.empty())
    place_running_job(jobs, command_only, clock)
    _finish(jobs, command_only.job_id, EpisodeRange.empty())
    clock.advance(60)
    increment = make_spec(
        job_id=uuid.UUID(int=2502),
        job_type=JobType.INCREMENTAL,
        episode_range=EpisodeRange(start=4, end=6),
    )
    place_running_job(jobs, increment, clock)  # running 유지 — 실효 미기록

    row = anime_job_progress(jobs, _ANIME)

    assert (row.job_count, row.active_job_count) == (3, 1)
    assert (row.requested_start_min, row.requested_end_max) == (1, 6)
    assert (row.progressed_through, row.next_incremental_start) == (3, 4)
    assert row.latest_job_id == str(increment.job_id)  # 발주 시각 최신
    assert (row.latest_status, row.latest_job_type) == ("running", "incremental")
    assert row.latest_queued_at is not None


def test_no_succeeded_history_yields_a_null_prefill_not_a_fabricated_one() -> None:
    """온보딩 미완이면 파이프라인이 증분 자동 발주를 거부한다 — 프리필도 없어야 정합."""
    jobs = InMemoryJobStore()
    spec = make_spec(job_id=uuid.UUID(int=2503), episode_range=EpisodeRange(start=1, end=3))
    place_running_job(jobs, spec, MutableClock())  # running — 성공 이력 없음

    row = anime_job_progress(jobs, _ANIME)

    assert (row.progressed_through, row.next_incremental_start) == (None, None)
    assert (row.requested_start_min, row.requested_end_max) == (1, 3)


def test_an_anime_without_jobs_has_no_row() -> None:
    assert anime_job_progress(InMemoryJobStore(), _ANIME) is None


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
def test_sql_progress_row_matches_the_python_twin_semantics(pg_conn) -> None:
    latest_id = str(uuid.uuid4())
    with pg_conn.cursor() as cur:
        cur.execute(
            """
            INSERT INTO pipeline_job(
                job_id, anime_id, job_type, status,
                requested_start, requested_end, requested_is_empty,
                effective_start, effective_end, effective_is_empty, created_at, updated_at)
            VALUES
              (%s, 42, 'onboarding', 'succeeded', 1, 3, false, 1, 3, false,
               now() - interval '2 min', now()),
              (%s, 42, 'incremental', 'succeeded', NULL, NULL, true, NULL, NULL, true,
               now() - interval '1 min', now()),
              (%s, 42, 'incremental', 'running', 4, 6, false, NULL, NULL, NULL, now(), now());
            """,
            (str(uuid.uuid4()), str(uuid.uuid4()), latest_id),
        )
        cur.execute(
            "SELECT job_count, active_job_count, requested_start_min, requested_end_max,"
            "       progressed_through, next_incremental_start, latest_job_id::text, latest_status"
            "  FROM contract.v_anime_job_progress WHERE anime_id = 42;"
        )
        row = cur.fetchone()
    assert row == (3, 1, 1, 6, 3, 4, latest_id, "running")


@pytest.mark.pg
def test_sql_fact_apply_job_leaves_progress_and_request_bounds_unchanged(pg_conn) -> None:
    """사실만 반영 잡은 빈 구간이라 진행 회차·다음 시작·요청 최소/최대를 움직이지 않는다(유형만 최신)."""
    latest_id = str(uuid.uuid4())
    with pg_conn.cursor() as cur:
        cur.execute(
            """
            INSERT INTO pipeline_job(
                job_id, anime_id, job_type, status,
                requested_start, requested_end, requested_is_empty,
                effective_start, effective_end, effective_is_empty, created_at, updated_at)
            VALUES
              (%s, 42, 'onboarding', 'succeeded', 1, 3, false, 1, 3, false,
               now() - interval '2 min', now()),
              (%s, 42, 'fact_apply', 'succeeded', NULL, NULL, true, NULL, NULL, true, now(), now());
            """,
            (str(uuid.uuid4()), latest_id),
        )
        cur.execute(
            "SELECT requested_start_min, requested_end_max, progressed_through, next_incremental_start,"
            "       latest_job_id::text, latest_job_type"
            "  FROM contract.v_anime_job_progress WHERE anime_id = 42;"
        )
        row = cur.fetchone()
    assert row == (1, 3, 3, 4, latest_id, "fact_apply")


@pytest.mark.pg
def test_sql_job_type_check_accepts_fact_apply_and_rejects_unknown_types(pg_conn) -> None:
    psycopg = pytest.importorskip("psycopg")
    insert = (
        "INSERT INTO pipeline_job(job_id, anime_id, job_type, status, created_at, updated_at)"
        " VALUES (%s, 42, %s, 'queued', now(), now());"
    )
    with pg_conn.cursor() as cur:
        cur.execute(insert, (str(uuid.uuid4()), "fact_apply"))
        cur.execute(insert, (str(uuid.uuid4()), None))
        with pytest.raises(psycopg.errors.CheckViolation):
            cur.execute(insert, (str(uuid.uuid4()), "view_only"))
        cur.execute(
            "SELECT count(*) FROM pg_constraint WHERE conrelid = 'pipeline_job'::regclass"
            " AND contype = 'c' AND pg_get_constraintdef(oid) LIKE '%job_type%';"
        )
        assert cur.fetchone() == (1,)  # 옛 두 값 CHECK가 남지 않았다


@pytest.mark.pg
def test_sql_job_type_migration_reapplies_without_change(pg_conn) -> None:
    sql = (_MIGRATIONS / "0198_orchestration_pipeline_job_fact_apply.sql").read_text(encoding="utf-8")
    with pg_conn.cursor() as cur:
        cur.execute(sql)
        cur.execute(
            "SELECT conname, pg_get_constraintdef(oid) FROM pg_constraint"
            " WHERE conrelid = 'pipeline_job'::regclass AND contype = 'c'"
            " AND pg_get_constraintdef(oid) LIKE '%job_type%';"
        )
        rows = cur.fetchall()
    assert [name for name, _ in rows] == ["pipeline_job_job_type_ck"]
    assert "fact_apply" in rows[0][1]
