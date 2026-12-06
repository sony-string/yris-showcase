"""케이스 28·32 — fencing: stale 치유로 failed 전환된 잡의 원 프로세스가 재개하면 다음 단위 경계에서
잡 상태를 재확인해 즉시 중단하고 후속 완료 기록을 남기지 않는다(이중 기록자 차단). 명령 소화도 같은
유효성 확인 뒤에만 하고, 소화 완료 마킹은 잡 상태 가드 조건부로 쓴다(좀비·취소 잡의 명령 소비 차단).

대상: 러너의 단위 경계 잡 상태 재확인 + step/명령 마킹 조건부 쓰기 가드. 원 프로세스 run 중 외부(다른
제출)가 잡을 failed로 전환한 상황을 모사한다.
"""

from __future__ import annotations

import uuid

from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.dag import COLLECT, MATERIALIZE
from orchestration.job import JobStatus, JobType
from orchestration.runner import CancellationToken, DagRunner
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
    review_command,
)


def test_fenced_old_process_aborts_at_unit_boundary_and_records_nothing_further() -> None:
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(job_id=uuid.UUID(int=1))
    outputs = OutputStore()

    def _heal_externally(unit, _ctx):
        # 두 번째 회차 처리 중, 다른 제출의 stale 치유가 이 잡을 failed로 전환한 상황 모사.
        if unit.coords.get("n") == 2:
            store.transition_job(
                spec.job_id, expected=JobStatus.RUNNING, to=JobStatus.FAILED,
                at=clock(), failure_reason="외부 stale 치유(다른 제출)", finished=True,
            )

    collect = FixtureNode(
        node_id=COLLECT,
        units=episode_units(COLLECT, [1, 2, 3]),
        verdict_value=full_registry(episodes=[1], outputs=outputs)[COLLECT].verdict_value,
        outputs=outputs,
        on_run=_heal_externally,
    )
    nodes = full_registry(episodes=[1, 2, 3], outputs=outputs, overrides={COLLECT: collect})
    place_running_job(store, spec, clock, snapshot=config_snapshot().as_snapshot())
    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)

    outcome = DagRunner(store=store, nodes=nodes, digesters={}, clock=clock).run(
        spec, config_snapshot(), observer
    )

    # 잡은 외부 치유가 failed로 결정 — 러너는 이중 기록자가 되지 않고 중단만.
    assert store.get_job(spec.job_id).status is JobStatus.FAILED
    assert any(m.kind is MarkerKind.FENCING_ABORT for m in sink.markers)
    # 치유 시점(n=2) 이후 완료 기록 0 — 조건부 쓰기가 거부.
    assert store.get_step(spec.job_id, COLLECT, "collect:episode:n=1").status is not None
    assert store.get_step(spec.job_id, COLLECT, "collect:episode:n=2") is None
    assert store.get_step(spec.job_id, COLLECT, "collect:episode:n=3") is None
    assert nodes[MATERIALIZE].run_calls == []  # 후속 노드 미실행
    assert outcome.final_status is JobStatus.FAILED


def test_fenced_at_boundary_when_job_already_not_running_before_dispatch() -> None:
    # 케이스 28(경계 재확인 축) — 구 프로세스가 슬립에서 깨어나 다음 단위 경계에 닿았을 때 이미
    # 치유로 failed 전환됐으면, 단위 디스패치 **전** 잡 상태 재확인이 즉시 중단시킨다(node.run 0).
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(job_id=uuid.UUID(int=2))
    outputs = OutputStore()
    nodes = full_registry(episodes=[1, 2], outputs=outputs)
    place_running_job(store, spec, clock, snapshot=config_snapshot().as_snapshot())
    # 슬립 중 다른 제출의 stale 치유가 이 잡을 failed로 전환(러너 시작 전).
    store.transition_job(
        spec.job_id, expected=JobStatus.RUNNING, to=JobStatus.FAILED,
        at=clock(), failure_reason="외부 stale 치유", finished=True,
    )
    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)

    outcome = DagRunner(store=store, nodes=nodes, digesters={}, clock=clock).run(
        spec, config_snapshot(), observer
    )

    assert outcome.final_status is JobStatus.FAILED
    assert any(m.kind is MarkerKind.FENCING_ABORT for m in sink.markers)  # 경계 재확인이 잡음
    assert nodes[COLLECT].run_calls == []  # 디스패치 전 중단 — node.run 0(LLM 재지출 0)
    assert store.get_step(spec.job_id, COLLECT, "collect:episode:n=1") is None


# ── 케이스 32 — 명령 소화 시점 가드 ─────────────────────────────────
def _incremental_with_command(job_id: int, *, command_type: str = "block_regen"):
    """증분 잡(running) + 미소화 명령 1건 픽스처."""
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(job_id=uuid.UUID(int=job_id), job_type=JobType.INCREMENTAL)
    nodes = full_registry(episodes=[1], outputs=OutputStore())
    command = review_command(spec.anime_id, command_type, target={"n": 1})
    store.put_command(command)
    place_running_job(store, spec, clock, snapshot=config_snapshot().as_snapshot())
    return store, clock, spec, nodes, command


def test_healed_incremental_job_digests_no_command_and_leaves_it_unfulfilled() -> None:
    # 케이스 32 — 치유로 failed 전환된 잡의 원 프로세스가 재개 → 소화 0·명령 잔존(좀비 소비 차단).
    store, clock, spec, nodes, command = _incremental_with_command(3)
    store.transition_job(
        spec.job_id, expected=JobStatus.RUNNING, to=JobStatus.FAILED,
        at=clock(), failure_reason="외부 stale 치유", finished=True,
    )
    dispatched: list[uuid.UUID] = []

    def _digest(cmd, _ctx):
        dispatched.append(cmd.command_id)
        return True

    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)

    outcome = DagRunner(
        store=store, nodes=nodes, digesters={"block_regen": _digest}, clock=clock
    ).run(spec, config_snapshot(), observer)

    assert dispatched == []  # 소화기 호출 0 — 유효성 확인이 소화보다 앞선다
    assert [c.command_id for c in store.unfulfilled_commands(spec.anime_id)] == [command.command_id]
    assert outcome.digested_commands == []
    assert any(m.kind is MarkerKind.FENCING_ABORT for m in sink.markers)
    # 소화 루프에 진입조차 하지 않았다는 증거 — 명령 단위 중단 마커가 없다("뒤에만 시작").
    assert all(m.subject != str(command.command_id) for m in sink.markers)
    assert outcome.final_status is JobStatus.FAILED


def test_canceled_incremental_job_digests_no_command_and_leaves_it_unfulfilled() -> None:
    # 케이스 32(취소 축) — 취소 토큰이 선 상태로 진입한 잡은 명령을 소비하지 않는다.
    store, clock, spec, nodes, command = _incremental_with_command(4)
    token = CancellationToken()
    token.cancel()
    dispatched: list[uuid.UUID] = []

    def _digest(cmd, _ctx):
        dispatched.append(cmd.command_id)
        return True

    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)

    outcome = DagRunner(
        store=store, nodes=nodes, digesters={"block_regen": _digest}, clock=clock
    ).run(spec, config_snapshot(), observer, token)

    assert dispatched == []
    assert [c.command_id for c in store.unfulfilled_commands(spec.anime_id)] == [command.command_id]
    assert outcome.digested_commands == []
    assert outcome.final_status is JobStatus.CANCELED


def test_job_death_during_failed_digest_stops_dispatching_remaining_commands() -> None:
    # 소화 루프는 **명령마다** 유효성을 재확인한다. 소화 실패(False)·예외 경로에는 마킹 가드가 없어서
    # 이 재확인이 없으면 좀비 런이 남은 명령의 파급까지 실행한다.
    store, clock, spec, nodes, first = _incremental_with_command(6)
    second = review_command(spec.anime_id, "block_regen", target={"n": 2})
    store.put_command(second)
    ordered = [c.command_id for c in store.unfulfilled_commands(spec.anime_id)]
    dispatched: list[uuid.UUID] = []

    def _digest(cmd, _ctx):
        dispatched.append(cmd.command_id)
        if cmd.command_id == ordered[0]:
            store.transition_job(
                spec.job_id, expected=JobStatus.RUNNING, to=JobStatus.FAILED,
                at=clock(), failure_reason="소화 중 외부 stale 치유", finished=True,
            )
            return False  # 비차단 소화 실패 — 마킹 가드를 타지 않는 경로
        return True

    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)

    DagRunner(store=store, nodes=nodes, digesters={"block_regen": _digest}, clock=clock).run(
        spec, config_snapshot(), observer
    )

    assert dispatched == [ordered[0]]  # 두 번째 명령은 디스패치 0
    assert {c.command_id for c in store.unfulfilled_commands(spec.anime_id)} == {
        first.command_id, second.command_id
    }


def test_job_death_during_digest_withholds_fulfilled_marking() -> None:
    # 소화 완료 마킹도 잡 상태 가드 조건부 — 파급 도중 치유되면 마킹 보류·미소화 잔존(다음 잡 재시도).
    store, clock, spec, nodes, command = _incremental_with_command(5)
    dispatched: list[uuid.UUID] = []

    def _digest(cmd, _ctx):
        dispatched.append(cmd.command_id)
        store.transition_job(
            spec.job_id, expected=JobStatus.RUNNING, to=JobStatus.FAILED,
            at=clock(), failure_reason="소화 중 외부 stale 치유", finished=True,
        )
        return True

    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)

    outcome = DagRunner(
        store=store, nodes=nodes, digesters={"block_regen": _digest}, clock=clock
    ).run(spec, config_snapshot(), observer)

    assert dispatched == [command.command_id]  # 진입 시점엔 유효했으므로 파급은 실행
    assert [c.command_id for c in store.unfulfilled_commands(spec.anime_id)] == [command.command_id]
    assert outcome.digested_commands == []  # 좀비가 fulfilled를 커밋하지 않는다
    assert outcome.final_status is JobStatus.FAILED
