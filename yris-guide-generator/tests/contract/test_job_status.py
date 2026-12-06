"""v_job_status 이력 조회 — 잡 사후 포함(케이스 17) + degenerate 행 센티넬 처리.

잡이 죽어도(failed) 이력·단계·실패 사유를 조회할 수 있다. degenerate 행(job_type=NULL failed —
케이스 18)은 계약상 NOT NULL·enum인 job_type을 read-side 센티넬 'invalid'로 노출한다(오케스트레이터
확정). current_stage·stage_states는 무진입 잡에서도 파생값이라 NULL 아님(같은 원칙 최소오독).
"""

from __future__ import annotations

import uuid
from datetime import UTC, datetime

from contracts import enums
from contracts.views import job_status, job_status_rows
from orchestration.job import EpisodeRange, JobRecord, JobSpec, JobStatus
from orchestration.store import StepStatus
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import MutableClock, make_spec, place_running_job

_AT = datetime(2026, 7, 22, 20, 0, 0, tzinfo=UTC)
_ANIME = 42


def test_job_status_lists_history_with_stage_and_failure_reason_even_after_job_dies() -> None:
    # 케이스 17: 완료·실패한 잡 → v_job_status로 이력·단계·실패 사유 조회 가능(잡 죽어도).
    job_store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(anime_id=_ANIME)  # job_type=onboarding
    place_running_job(job_store, spec, clock)
    job_store.upsert_step(
        job_id=spec.job_id, anime_id=_ANIME, node="collect",
        unit_key="collect:episode:n=1", status=StepStatus.DONE, at=clock(),
    )
    job_store.transition_job(
        spec.job_id, expected=JobStatus.RUNNING, to=JobStatus.FAILED, at=clock(),
        failure_reason="collect 회차 갭", finished=True,
    )

    rows = job_status_rows(job_store, _ANIME)

    assert len(rows) == 1
    row = rows[0]
    assert row.status == "failed"
    assert row.failure_reason == "collect 회차 갭"  # 죽어도 사유 조회 가능.
    assert row.job_type == "onboarding"
    assert set(row.stage_states) == set(enums.STAGES)  # 단계 어휘 전량 집계.
    assert row.current_stage in row.stage_states or row.current_stage == "done"


def test_job_status_exposes_degenerate_null_job_type_as_invalid_sentinel() -> None:
    # degenerate 행(job_type=NULL failed — 케이스 18 원천): read-side 센티넬 'invalid'로 노출.
    job_store = InMemoryJobStore()
    spec = JobSpec(job_id=uuid.UUID(int=500), job_type=None, anime_id=_ANIME, episode_range=EpisodeRange())
    job_store.create_queued(JobRecord(spec=spec, status=JobStatus.QUEUED, created_at=_AT, updated_at=_AT))
    job_store.transition_job(
        spec.job_id, expected=JobStatus.QUEUED, to=JobStatus.FAILED, at=_AT,
        failure_reason="job_type 무효", finished=True,
    )

    row = job_status(job_store, spec.job_id)

    assert row is not None
    assert row.job_type == "invalid"  # NOT NULL 계약 유지(센티넬) — write 경로엔 없는 값.
    assert row.status == "failed"
    assert row.current_stage == "collect"  # 무진입 → 첫 단계(최소오독, NULL 아님).
    assert row.stage_states["collect"] == {
        "status": "pending",
        "isolated_count": 0,
        "unit_count": 0,  # 무진입 잡의 단위 수도 0이지 결손이 아니다.
        "succeeded_count": 0,
    }


def test_job_status_filters_history_by_status() -> None:
    # 필터(anime_id·status) — 사후 조회에서 상태로 좁히기.
    job_store = InMemoryJobStore()
    clock = MutableClock()
    ok_spec = make_spec(job_id=uuid.UUID(int=610), anime_id=_ANIME)
    place_running_job(job_store, ok_spec, clock)
    job_store.transition_job(
        ok_spec.job_id, expected=JobStatus.RUNNING, to=JobStatus.SUCCEEDED, at=clock(), finished=True
    )

    succeeded = job_status_rows(job_store, _ANIME, status="succeeded")
    failed = job_status_rows(job_store, _ANIME, status="failed")

    assert [r.status for r in succeeded] == ["succeeded"]
    assert failed == []
