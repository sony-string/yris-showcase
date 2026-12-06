"""케이스 6·26 — 좀비 자기 치유(전 변형) / 동시 제출 레이스.

대상: stale 자기 치유 + 단일 트랜잭션 running 전환(부분 유니크). 기준시각 = max(마지막 step,
started_at), 고아 queued는 생성 시각 기준. 동시 제출은 정확히 1건만 running 진입한다.
"""

from __future__ import annotations

import threading
import uuid
from datetime import timedelta

import pytest
from observability.trace import CollectingAlertSink, MarkerKind
from orchestration.dag import COLLECT
from orchestration.job import JobRecord, JobStatus
from orchestration.lifecycle import submit_and_run
from orchestration.store import StepStatus
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import (
    MutableClock,
    OutputStore,
    full_registry,
    make_deps,
    make_spec,
    onboarding_config,
    place_running_job,
    seq_id_gen,
    write_config,
)

_STALE = 3600


def _uuid(n: int) -> uuid.UUID:
    return uuid.UUID(int=n)


@pytest.mark.parametrize(
    "variant",
    [
        pytest.param("running-no-steps", id="running-initial-death-window"),
        pytest.param("running-old-step", id="running-stale-heartbeat"),
        pytest.param("orphan-queued", id="orphan-queued-before-running"),
    ],
)
def test_stale_predecessor_is_healed_then_new_job_proceeds(tmp_path, variant) -> None:
    # 케이스 6 — stale 좀비(3변형) → 기존 잡 failed 전환+사유+경보 → 새 잡 진행.
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    clock = MutableClock()

    if variant == "orphan-queued":
        spec = make_spec(job_id=_uuid(1))
        store.create_queued(
            JobRecord(spec=spec, status=JobStatus.QUEUED, created_at=clock(), updated_at=clock())
        )
    else:
        place_running_job(store, make_spec(job_id=_uuid(1)), clock)  # started_at = epoch
        if variant == "running-old-step":
            store.upsert_step(
                job_id=_uuid(1), anime_id=42, node=COLLECT, unit_key="collect:episode:n=1",
                status=StepStatus.DONE, at=clock(),
            )
    clock.advance(_STALE + 400)  # 무갱신 > 임계

    sink = CollectingAlertSink()
    result = submit_and_run(
        make_deps(
            store,
            write_config(tmp_path),
            nodes=full_registry(episodes=[1, 2], outputs=OutputStore()),
            alert_sink=sink,
            clock=clock,
            id_gen=seq_id_gen(start=100),
        ),
        ["--job-type", "onboarding", "--anime-id", "42"],
        {},
    )

    assert store.get_job(_uuid(1)).status is JobStatus.FAILED  # 기존 잡 failed 전환
    assert store.get_job(_uuid(1)).failure_reason is not None  # 사유
    assert any(m.kind is MarkerKind.STALE_HEAL for m in sink.markers)  # 경보
    assert result.status is JobStatus.SUCCEEDED  # 새 잡 진행


def test_concurrent_submits_over_stale_predecessor_admit_exactly_one_running() -> None:
    # 케이스 26 — stale running + 동시 제출 2건 → 정확히 1건만 running 진입, 나머지 명시 거부.
    store = InMemoryJobStore()
    clock = MutableClock()
    place_running_job(store, make_spec(job_id=_uuid(1)), clock)  # stale 예정 predecessor
    clock.advance(_STALE + 400)
    now = clock()
    stale_before = now - timedelta(seconds=_STALE)

    # 두 신규 잡을 queued로 배치(작품 42 동일).
    for jid in (_uuid(10), _uuid(11)):
        spec = make_spec(job_id=jid)
        store.create_queued(
            JobRecord(spec=spec, status=JobStatus.QUEUED, created_at=now, updated_at=now)
        )

    barrier = threading.Barrier(2)
    results: dict[uuid.UUID, bool] = {}

    def _attempt(jid: uuid.UUID) -> None:
        barrier.wait()  # 동시 진입 최대화
        outcome = store.start_running(
            jid, anime_id=42, stale_before=stale_before, at=now,
            trace_id=f"run-{jid}", config_snapshot={},
        )
        results[jid] = outcome.started

    threads = [threading.Thread(target=_attempt, args=(jid,)) for jid in (_uuid(10), _uuid(11))]
    for t in threads:
        t.start()
    for t in threads:
        t.join()

    assert sum(results.values()) == 1  # 정확히 1건만 running 진입(부분 유니크)
    running = [j for j in store.jobs_for_anime(42) if j.status is JobStatus.RUNNING]
    assert len(running) == 1
    assert store.get_job(_uuid(1)).status is JobStatus.FAILED  # stale predecessor 치유
