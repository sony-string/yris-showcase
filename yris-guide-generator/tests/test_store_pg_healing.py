"""PostgresJobStore 자기 치유 — 실 psycopg 회귀 고정.

실측 사고: psycopg는 uuid 컬럼을 **이미 UUID 객체로** 돌려주는데, 치유 경로 두 곳이
문자열을 가정한 `UUID(...)` 재포장으로 즉사했다 — 좀비 running 행을 치유하려던 제출이
`AttributeError: 'UUID' object has no attribute 'replace'`로 죽어 고착이 풀리지 않았다.
InMemory 스토어는 UUID를 그대로 돌려줘 결정적 스위트가 이 부정합을 볼 수 없다 —
그래서 실 PG 위에서만 도는 이 파일이 회귀선이다.
"""

from __future__ import annotations

import os
from datetime import UTC, datetime, timedelta
from uuid import UUID, uuid4

import pytest

pytestmark = pytest.mark.pg

_ADMIN_DSN = os.environ.get("YRIS_TEST_PG_DSN")


@pytest.fixture()
def pg_dsn():
    """스크래치 DB 생성 → yoyo로 스키마 전량 적용 → 반납 시 파기."""
    if not _ADMIN_DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 치유 회귀 skip")
    psycopg = pytest.importorskip("psycopg")
    pytest.importorskip("yoyo")
    from orchestration.migrate import apply_migrations

    db_name = f"healing_{uuid4().hex[:12]}"
    with psycopg.connect(_ADMIN_DSN, autocommit=True) as conn:
        conn.execute(f'CREATE DATABASE "{db_name}"')
    scratch = _ADMIN_DSN.rsplit("/", 1)[0] + f"/{db_name}"
    try:
        with psycopg.connect(scratch, autocommit=True) as conn:
            conn.execute("CREATE EXTENSION IF NOT EXISTS vector")
        apply_migrations(scratch)
        yield scratch
    finally:
        with psycopg.connect(_ADMIN_DSN, autocommit=True) as conn:
            conn.execute(f'DROP DATABASE IF EXISTS "{db_name}" WITH (FORCE)')


def _queued(store, *, anime_id: int, at: datetime) -> UUID:
    from orchestration.job import EpisodeRange, JobRecord, JobSpec, JobStatus, JobType

    job_id = uuid4()
    store.create_queued(
        JobRecord(
            spec=JobSpec(
                job_id=job_id,
                job_type=JobType.ONBOARDING,
                anime_id=anime_id,
                episode_range=EpisodeRange(start=1, end=2, is_empty=False),
            ),
            status=JobStatus.QUEUED,
            created_at=at,
            updated_at=at,
        )
    )
    return job_id


def test_start_running_heals_stale_rows_returning_real_uuids(pg_dsn):
    """고아 queued + stale running 둘 다 치유되고, healed id는 UUID로 돌아온다."""
    from orchestration.store_pg import PostgresJobStore

    store = PostgresJobStore(pg_dsn)
    now = datetime.now(UTC)
    two_hours_ago = now - timedelta(hours=2)
    stale_before = now - timedelta(hours=1)

    # A: 2시간 전 시작된 running — stale 창(1시간)을 넘겨 치유 대상.
    stale_running = _queued(store, anime_id=7, at=two_hours_ago)
    assert store.start_running(
        stale_running,
        anime_id=7,
        stale_before=two_hours_ago - timedelta(hours=1),
        at=two_hours_ago,
        trace_id="t-old",
        config_snapshot={},
    ).started

    # B: 2시간 전 생성만 되고 시작 못 한 고아 queued.
    orphan_queued = _queued(store, anime_id=7, at=two_hours_ago)

    # C: 새 제출 — 치유 후 running 전환까지 한 번에.
    fresh = _queued(store, anime_id=7, at=now)
    result = store.start_running(
        fresh, anime_id=7, stale_before=stale_before, at=now, trace_id="t-new", config_snapshot={}
    )

    assert result.started
    assert set(result.healed_job_ids) == {stale_running, orphan_queued}
    assert all(isinstance(h, UUID) for h in result.healed_job_ids)
    assert store.get_job(stale_running).status.value == "failed"
    assert store.get_job(orphan_queued).status.value == "failed"
    assert store.get_job(fresh).status.value == "running"


def test_step_detail_round_trips_and_a_detailless_upsert_preserves_it(pg_dsn):
    """단위 진단(JSONB)의 실 PG 왕복 — detail=None(스킵 재기록)이 기존 값을 유지하는 CASE 분기까지.

    인메모리와 같은 의미론이어야 한다(포트 계약) — SQL 쪽은 CASE 식이라 여기서만 실물로 걸린다.
    """
    from orchestration.job import JobStatus
    from orchestration.store import StepStatus
    from orchestration.store_pg import PostgresJobStore

    store = PostgresJobStore(dsn=pg_dsn)
    at = datetime(2026, 8, 25, 12, 0, tzinfo=UTC)
    job_id = _queued(store, anime_id=42, at=at)
    store.transition_job(job_id, expected=JobStatus.QUEUED, to=JobStatus.RUNNING, at=at)
    common = {"job_id": job_id, "anime_id": 42, "node": "score", "unit_key": "score:delta:d1"}

    store.upsert_step(**common, status=StepStatus.DONE, at=at, detail={"truncated": 5})
    assert store.get_step(job_id, "score", "score:delta:d1").detail == {"truncated": 5}

    store.upsert_step(**common, status=StepStatus.DONE, at=at)  # 스킵 재기록 — 진단 유지.
    assert store.get_step(job_id, "score", "score:delta:d1").detail == {"truncated": 5}

    store.upsert_step(**common, status=StepStatus.DONE, at=at, detail={"truncated": 0})
    assert store.get_step(job_id, "score", "score:delta:d1").detail == {"truncated": 0}
