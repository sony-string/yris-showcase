"""케이스 8 — SIGTERM graceful: 진행 단위 중단·canceled 마킹·정리 종료(코드 0).

대상: 러너의 협조적 취소(단위 경계 확인). 픽스처 노드의 run 중 취소 토큰을 트립해 SIGTERM 도착을
모사한다(실제 신호 없이 결정적).
"""

from __future__ import annotations

import uuid

from observability.trace import CollectingAlertSink, RunObserver
from orchestration.dag import COLLECT, MATERIALIZE, SUBTITLE_DERIVE
from orchestration.job import JobStatus
from orchestration.lifecycle import submit_and_run
from orchestration.runner import CancellationToken, DagRunner
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import (
    FixtureNode,
    MutableClock,
    OutputStore,
    config_snapshot,
    episode_units,
    full_registry,
    make_deps,
    make_spec,
    onboarding_config,
    place_running_job,
    write_config,
)


def test_sigterm_mid_run_cancels_gracefully_with_exit_zero(tmp_path) -> None:
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    token = CancellationToken()
    outputs = OutputStore()

    def _cancel_on_second_episode(unit, _ctx):
        if unit.coords.get("n") == 2:  # 두 번째 회차 처리 중 SIGTERM 도착 모사
            token.cancel()

    collect = FixtureNode(
        node_id=COLLECT,
        units=episode_units(COLLECT, [1, 2, 3]),
        verdict_value=full_registry(episodes=[1], outputs=outputs)[COLLECT].verdict_value,
        outputs=outputs,
        on_run=_cancel_on_second_episode,
    )
    nodes = full_registry(episodes=[1, 2, 3], outputs=outputs, overrides={COLLECT: collect})

    result = submit_and_run(
        make_deps(
            store, write_config(tmp_path), nodes=nodes,
            clock=MutableClock(), id_gen=lambda: uuid.UUID(int=1000),
        ),
        ["--job-type", "onboarding", "--anime-id", "42"],
        {},
        cancel_token=token,
    )

    assert result.status is JobStatus.CANCELED
    assert result.exit_code == 0  # 정리 종료(의도된 종료)
    assert collect.run_calls == ["collect:episode:n=1", "collect:episode:n=2"]  # 진행 단위 중단
    assert nodes[SUBTITLE_DERIVE].run_calls == []  # 후속 노드 미실행
    assert nodes[MATERIALIZE].run_calls == []


def test_cancel_before_any_unit_marks_canceled_without_running_nodes() -> None:
    # 경계값 — 첫 경계에서 이미 취소면 어떤 단위도 실행하지 않고 canceled.
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec()
    outputs = OutputStore()
    nodes = full_registry(episodes=[1, 2], outputs=outputs)
    place_running_job(store, spec, clock, snapshot=config_snapshot().as_snapshot())
    token = CancellationToken()
    token.cancel()
    observer = RunObserver.for_job(spec.job_id, CollectingAlertSink())
    outcome = DagRunner(store=store, nodes=nodes, digesters={}, clock=clock).run(
        spec, config_snapshot(), observer, token
    )
    assert outcome.final_status is JobStatus.CANCELED
    assert nodes[COLLECT].run_calls == []
