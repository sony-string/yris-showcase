"""케이스 22 — trace_id 관통: 온보딩 잡 실행 시 전 노드가 동일 run trace_id를 본다(1 런 = 1 트레이스).

대상: `observability.trace.trace_id_for`(job_id 유래·결정적) + 러너의 관통. llm_call_log·Langfuse
반출 자체는 타 슬라이스지만, 러너는 노드 ctx에 단일 trace_id를 전파할 책임을 진다.
"""

from __future__ import annotations

import uuid

from observability.trace import CollectingAlertSink, RunObserver, trace_id_for
from orchestration.dag import COLLECT, MATERIALIZE
from orchestration.job import JobStatus
from orchestration.runner import DagRunner
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import (
    FixtureNode,
    MutableClock,
    OutputStore,
    config_snapshot,
    episode_units,
    full_registry,
    make_spec,
    place_running_job,
)


def test_trace_id_is_deterministic_from_job_id() -> None:
    job_id = uuid.UUID(int=7)
    assert trace_id_for(job_id) == trace_id_for(job_id)  # 결정적(같은 입력 → 같은 출력)
    assert trace_id_for(job_id) != trace_id_for(uuid.UUID(int=8))  # 다른 잡 → 다른 트레이스


def test_all_nodes_observe_the_same_run_trace_id() -> None:
    store = InMemoryJobStore()
    outputs = OutputStore()
    seen: list[str] = []

    def _capture(_unit, ctx):
        seen.append(ctx.observer.trace_id)

    nodes = full_registry(episodes=[1, 2], outputs=outputs)
    for node_id in (COLLECT, MATERIALIZE):
        base = nodes[node_id]
        nodes[node_id] = FixtureNode(
            node_id=node_id,
            units=episode_units(node_id, [1, 2]),
            verdict_value=base.verdict_value,
            outputs=outputs,
            on_run=_capture,
        )

    spec = make_spec(job_id=uuid.UUID(int=7))
    clock = MutableClock()
    place_running_job(store, spec, clock, snapshot=config_snapshot().as_snapshot())
    observer = RunObserver.for_job(spec.job_id, CollectingAlertSink())
    outcome = DagRunner(store=store, nodes=nodes, digesters={}, clock=clock).run(
        spec, config_snapshot(), observer
    )

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert set(seen) == {trace_id_for(spec.job_id)}  # 전 노드 동일 run trace_id
    assert len(seen) == 4  # collect(2) + materialize(2) 단위 전부 관통
