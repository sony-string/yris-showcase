"""러너 유닛 병렬 디스패치 — 독립 단위 2노드(score·materialize) 한정·결과 순서 무관·경계
드레인·fencing 유지. 추출은 레지스트리 공유(스냅샷 읽기→민팅 쓰기)로 단위가 비독립이라 대상이
아니다(`_PARALLEL_UNIT_NODES` 주석) — 순차 유지를 여기서 함께 단정한다.

대상: `orchestration.runner.DagRunner`의 단위 디스패치 경로. 검증 축은 "폭을 넓혀도 같은 결과"다 —
워커 1과 N이 같은 trace·같은 단계 행·같은 드리프트 목록을 내고, 취소·fencing의 종료 문자와 기록
의미가 순차 경로와 같다. 실제 동시성은 픽스처 노드가 배리어로 강제한다(스레드가 정말 겹치는지).
"""

from __future__ import annotations

import threading
import uuid

from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.dag import COLLECT, EXTRACT, MATERIALIZE, SCORE
from orchestration.job import JobStatus
from orchestration.runner import CancellationToken, DagRunner
from orchestration.store import StepStatus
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
    seed_completed_unit,
)

_EPISODES = [1, 2, 3, 4, 5, 6]


def _run(nodes, spec, cfg, *, store=None, clock=None, token=None):
    store = store or InMemoryJobStore()
    clock = clock or MutableClock()
    place_running_job(store, spec, clock, snapshot=cfg.as_snapshot())
    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)
    runner = DagRunner(store=store, nodes=nodes, digesters={}, clock=clock)
    outcome = runner.run(spec, cfg, observer, token)
    return outcome, store, sink


def _traces(outcome) -> dict[str, tuple[int, int, int, int]]:
    return {t.node: (t.planned, t.ran, t.skipped, t.isolated) for t in outcome.traces}


def _unit_statuses(store, spec, node: str) -> dict[str, StepStatus]:
    rows = {}
    for unit in episode_units(node, _EPISODES):
        row = store.get_step(spec.job_id, node, unit.key)
        if row is not None:
            rows[unit.key] = row.status
    return rows


def _fixture_verdict(node_id: str, outputs: OutputStore, episodes):
    return full_registry(episodes=episodes, outputs=outputs)[node_id].verdict_value


def test_unit_workers_above_one_produces_the_same_traces_and_step_rows_as_sequential() -> None:
    """워커 1 vs 6 — 노드 trace·단계 행 집합이 동일(결과가 스케줄링 순서에 무관)."""
    results = []
    for workers in (1, 6):
        outputs = OutputStore()
        nodes = full_registry(episodes=_EPISODES, outputs=outputs)
        spec = make_spec(job_id=uuid.UUID(int=700 + workers))
        outcome, store, _sink = _run(nodes, spec, config_snapshot(unit_workers=workers))
        results.append(
            (
                outcome.final_status,
                _traces(outcome),
                _unit_statuses(store, spec, SCORE),
                outputs.count(SCORE),
            )
        )

    sequential, parallel = results
    assert sequential[0] is JobStatus.SUCCEEDED
    assert parallel[0] is sequential[0]
    assert parallel[1] == sequential[1]
    assert parallel[2] == sequential[2]
    assert parallel[3] == len(_EPISODES)


def test_parallel_node_units_actually_overlap_while_sequential_nodes_do_not() -> None:
    """채점 단위는 동시에 돌고(배리어 통과), 수집·추출 단위는 겹치지 않는다(적용 노드 한정)."""
    outputs = OutputStore()
    barrier = threading.Barrier(3, timeout=5)
    overlapped: list[str] = []

    def _wait_for_peers(unit, _ctx) -> None:
        barrier.wait()  # 3개가 동시에 돌지 않으면 BrokenBarrier로 실패한다.
        overlapped.append(unit.key)

    score = FixtureNode(
        node_id=SCORE,
        units=episode_units(SCORE, [1, 2, 3]),
        verdict_value=_fixture_verdict(SCORE, outputs, [1, 2, 3]),
        outputs=outputs,
        on_run=_wait_for_peers,
    )
    serial_probe: dict[str, list[int]] = {COLLECT: [], EXTRACT: []}
    live = threading.Semaphore(1)

    def _reject_overlap(node_id: str):
        def _on_run(_unit, _ctx) -> None:
            acquired = live.acquire(blocking=False)
            serial_probe[node_id].append(int(acquired))
            if acquired:
                live.release()

        return _on_run

    overrides: dict = {SCORE: score}
    for node_id in (COLLECT, EXTRACT):
        overrides[node_id] = FixtureNode(
            node_id=node_id,
            units=episode_units(node_id, [1, 2, 3]),
            verdict_value=_fixture_verdict(node_id, outputs, [1, 2, 3]),
            outputs=outputs,
            on_run=_reject_overlap(node_id),
        )
    nodes = full_registry(episodes=[1, 2, 3], outputs=outputs, overrides=overrides)
    outcome, _store, _sink = _run(
        nodes, make_spec(job_id=uuid.UUID(int=711)), config_snapshot(unit_workers=3)
    )

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert len(overlapped) == 3  # 배리어를 3개가 함께 통과했다 = 실제 동시 실행
    # 수집(비대상)·추출(레지스트리 공유 — 대상 제외)은 순차 그대로(세마포어 경합 0).
    assert serial_probe == {COLLECT: [1, 1, 1], EXTRACT: [1, 1, 1]}


def test_parallel_dispatch_skips_completed_units_with_the_same_two_stage_verdict() -> None:
    """2단 검증 스킵은 병렬에서도 그대로 — 완료 기록 + 산출물 존재면 run 0회."""
    outputs = OutputStore()
    nodes = full_registry(episodes=_EPISODES, outputs=outputs)
    spec = make_spec(job_id=uuid.UUID(int=712))
    store = InMemoryJobStore()
    for unit in episode_units(SCORE, [1, 2, 3]):
        outputs.write(SCORE, unit.key)
        seed_completed_unit(
            store, job_id=uuid.UUID(int=9), anime_id=spec.anime_id, node=SCORE, key=unit.key
        )

    outcome, _store, _sink = _run(nodes, spec, config_snapshot(unit_workers=6), store=store)

    assert _traces(outcome)[SCORE] == (len(_EPISODES), 3, 3, 0)  # planned·ran·skipped·isolated
    assert sorted(nodes[SCORE].run_calls) == sorted(
        u.key for u in episode_units(SCORE, [4, 5, 6])
    )


def test_cancellation_stops_new_submissions_and_drains_the_ones_already_dispatched() -> None:
    """취소 경계 — 신규 제출 중단 + 제출분 완주. 종료 문자는 순차와 같은 canceled."""
    outputs = OutputStore()
    token = CancellationToken()
    started = threading.Event()

    def _cancel_on_first(_unit, _ctx) -> None:
        started.set()
        token.cancel()  # 첫 단위 실행 중 SIGTERM 모사

    score = FixtureNode(
        node_id=SCORE,
        units=episode_units(SCORE, _EPISODES),
        verdict_value=_fixture_verdict(SCORE, outputs, _EPISODES),
        outputs=outputs,
        on_run=_cancel_on_first,
    )
    nodes = full_registry(episodes=_EPISODES, outputs=outputs, overrides={SCORE: score})
    spec = make_spec(job_id=uuid.UUID(int=713))
    outcome, store, _sink = _run(nodes, spec, config_snapshot(unit_workers=2), token=token)

    assert outcome.final_status is JobStatus.CANCELED
    assert started.is_set()
    assert 0 < len(score.run_calls) < len(_EPISODES)  # 제출분만 돌고 신규 제출은 멈췄다
    # 드레인 = 제출분은 자기 단계 행을 남긴다(다음 잡이 그만큼 스킵한다).
    statuses = _unit_statuses(store, spec, SCORE)
    assert {key: StepStatus.DONE for key in score.run_calls} == statuses


def test_fencing_during_parallel_dispatch_returns_failed_and_marks_the_rejected_unit() -> None:
    """워커 스레드의 조건부 쓰기 거부 = fencing — 종료 문자·마커가 순차 경로와 같다."""
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(job_id=uuid.UUID(int=714))
    outputs = OutputStore()

    def _heal_externally(unit, _ctx) -> None:
        if unit.coords.get("n") == 1:
            store.transition_job(
                spec.job_id,
                expected=JobStatus.RUNNING,
                to=JobStatus.FAILED,
                at=clock(),
                failure_reason="외부 stale 치유(다른 제출)",
                finished=True,
            )

    score = FixtureNode(
        node_id=SCORE,
        units=episode_units(SCORE, _EPISODES),
        verdict_value=_fixture_verdict(SCORE, outputs, _EPISODES),
        outputs=outputs,
        on_run=_heal_externally,
    )
    nodes = full_registry(episodes=_EPISODES, outputs=outputs, overrides={SCORE: score})
    outcome, _store, sink = _run(
        nodes, spec, config_snapshot(unit_workers=3), store=store, clock=clock
    )

    assert outcome.final_status is JobStatus.FAILED
    assert outcome.reason == "fencing 중단(이중 기록자 차단)"
    assert sink.of_kind(MarkerKind.FENCING_ABORT)
    assert not nodes[MATERIALIZE].run_calls  # 후속 노드 실행 0


def test_drift_units_keep_plan_order_regardless_of_completion_order() -> None:
    """드리프트 목록은 계획 순서 — 완료 순서가 산출물 목록을 흔들지 않는다."""
    outputs = OutputStore()
    nodes = full_registry(episodes=_EPISODES, outputs=outputs)
    spec = make_spec(job_id=uuid.UUID(int=715))
    store = InMemoryJobStore()
    drifted = episode_units(SCORE, [2, 4, 6])
    for unit in drifted:
        seed_completed_unit(
            store, job_id=uuid.UUID(int=9), anime_id=spec.anime_id, node=SCORE, key=unit.key
        )
        outputs.missing.add(unit.key)  # 기록 done·산출물 부재 = 드리프트

    outcome, _store, _sink = _run(nodes, spec, config_snapshot(unit_workers=6), store=store)

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert outcome.drift_units == [unit.key for unit in drifted]


def test_worker_threads_are_reused_across_parallel_nodes_of_one_run() -> None:
    """워커 풀은 런 수명 — 노드마다 스레드를 새로 만들면 스레드-로컬 PG 세션이 노드 수배로 쌓인다."""
    outputs = OutputStore()
    seen: set[str] = set()
    lock = threading.Lock()

    def _record_thread(_unit, _ctx) -> None:
        with lock:
            seen.add(threading.current_thread().name)

    overrides = {
        node_id: FixtureNode(
            node_id=node_id,
            units=episode_units(node_id, _EPISODES),
            verdict_value=_fixture_verdict(node_id, outputs, _EPISODES),
            outputs=outputs,
            on_run=_record_thread,
        )
        for node_id in (SCORE, MATERIALIZE)
    }
    nodes = full_registry(episodes=_EPISODES, outputs=outputs, overrides=overrides)
    outcome, _store, _sink = _run(
        nodes, make_spec(job_id=uuid.UUID(int=716)), config_snapshot(unit_workers=3)
    )

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert len(seen) <= 3  # 노드 2개 × 워커 3이면 6이 나온다(풀이 런 단위가 아닐 때)


def test_a_stale_output_is_rerun_without_being_reported_as_drift() -> None:
    """드리프트는 「기록과 산출물이 어긋났다」는 경보다 — 상류가 바뀌어 재생성이 필요한 것은 그게 아니다.

    실측: 증분 잡 하나가 드리프트 마커 39건을 냈는데 전부 정상 재물질화였다(새 회차의 용어가
    글로서리에 붙어 과거 경계 뷰의 입력 해시가 움직였다). 경보 채널이 상시 울리면 진짜 이중 상태가
    그 소음에 묻힌다 — 이 마커의 값어치는 드물다는 데 있다.
    """
    outputs = OutputStore()
    nodes = full_registry(episodes=_EPISODES, outputs=outputs)
    spec = make_spec(job_id=uuid.UUID(int=716))
    store = InMemoryJobStore()
    stale = episode_units(SCORE, [2, 4])
    for unit in stale:
        seed_completed_unit(
            store, job_id=uuid.UUID(int=9), anime_id=spec.anime_id, node=SCORE, key=unit.key
        )
        outputs.write(SCORE, unit.key)  # 행은 있다
        outputs.stale.add(unit.key)  # 다만 지금 입력으로 만든 것이 아니다

    outcome, _store, _sink = _run(nodes, spec, config_snapshot(unit_workers=4), store=store)

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert outcome.drift_units == []


def test_a_node_that_cannot_tell_keeps_reporting_every_miss_as_drift() -> None:
    """모르면 알리는 쪽이다 — 관측은 놓치는 것보다 시끄러운 편이 낫다(좁히기는 답할 수 있는 노드만)."""
    from orchestration.runner import _artifact_missing

    class _Mute:
        pass

    assert _artifact_missing(_Mute(), episode_units(SCORE, [1])[0]) is True
