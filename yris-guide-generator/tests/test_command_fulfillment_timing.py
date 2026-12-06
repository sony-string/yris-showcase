"""소화 완료 마킹 시점 — 파급 완결 뒤(파급 완결 규약의 유형별 일반화).

세 분류의 배선을 본다: **재물질화 유발**(그 재물질화 완료 뒤) · **재물질화 대상 0 판별**(파급 판별
완료 뒤 — 물질화 단계 통과가 그 판별이다) · **선행 소화 매핑 교정**(매핑 기록 영속 뒤).
잡 후반 실패 시 파급 완결분은 마킹 유지(재소화 0 — 감사 이력 단일), 미완결분만 미소화 잔존한다.

이 시점 규율이 승계의 **사람 명령 축**을 떠받친다: 마킹된 명령은 그 잡 안에서 파급이 끝났다는 뜻이라,
재물질화 뷰의 변경 원인을 "소화된 사람 명령"으로 귀속시키는 판정(케이스 31)이 참이 된다.
"""

from __future__ import annotations

import uuid

from observability.trace import CollectingAlertSink, RunObserver
from orchestration.dag import MATERIALIZE
from orchestration.job import JobStatus, JobType
from orchestration.nodes import TerminationCharacter, Verdict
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
    review_command,
)


def _incremental(job_id: int, *command_types: str, materialize_fails: bool = False):
    """증분 잡(running) + 미소화 명령 n건. `materialize_fails`면 물질화 노드가 잡을 끊는다."""
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(job_id=uuid.UUID(int=job_id), job_type=JobType.INCREMENTAL)
    outputs = OutputStore()
    overrides = {}
    if materialize_fails:
        # 물질화 종료 조건 미달(차단형) → 런 정지·잡 failed. 파급이 안 난 상태를 만드는 축이다.
        overrides[MATERIALIZE] = FixtureNode(
            node_id=MATERIALIZE,
            units=episode_units(MATERIALIZE, [1]),
            verdict_value=Verdict(character=TerminationCharacter.BLOCKING, satisfied=False),
            outputs=outputs,
        )
    nodes = full_registry(episodes=[1], outputs=outputs, overrides=overrides)
    commands = []
    for command_type in command_types:
        command = review_command(spec.anime_id, command_type, target={"n": 1})
        store.put_command(command)
        commands.append(command)
    place_running_job(store, spec, clock, snapshot=config_snapshot().as_snapshot())
    return store, clock, spec, nodes, commands


def _run(store, clock, spec, nodes, types):
    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)
    digesters = {t: (lambda _cmd, _ctx: True) for t in types}
    outcome = DagRunner(store=store, nodes=nodes, digesters=digesters, clock=clock).run(
        spec, config_snapshot(), observer
    )
    return outcome, sink


def test_rematerializing_command_is_marked_only_after_the_run_reaches_the_end() -> None:
    """재물질화 유발 명령(`block_regen`)은 물질화 통과 뒤에 마킹된다 — 성공 런에선 결국 마킹."""
    store, clock, spec, nodes, commands = _incremental(11, "block_regen")

    outcome, _ = _run(store, clock, spec, nodes, ["block_regen"])

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert outcome.digested_commands == [str(commands[0].command_id)]
    assert store.unfulfilled_commands(spec.anime_id) == []


def test_rematerializing_command_stays_unfulfilled_when_the_job_dies_before_materialize() -> None:
    """파급 미완결 = 미소화 잔존(다음 잡 재시도). 마킹이 먼저면 교정이 뷰에 영영 못 닿는다."""
    store, clock, spec, nodes, commands = _incremental(12, "block_regen", materialize_fails=True)

    outcome, _ = _run(store, clock, spec, nodes, ["block_regen"])

    assert outcome.final_status is JobStatus.FAILED
    assert outcome.digested_commands == []
    assert [c.command_id for c in store.unfulfilled_commands(spec.anime_id)] == [
        commands[0].command_id
    ]


def test_immediate_types_keep_their_marking_when_the_job_fails_later() -> None:
    """파급이 소화 시점에 끝난 유형(`enrich_reject`)은 잡 후반 실패에도 마킹을 유지한다(재소화 0).

    `block_regen`(재물질화 유발)은 같은 런에서 미소화로 남아, 두 분류가 실제로 갈리는지가 보인다.
    """
    store, clock, spec, nodes, commands = _incremental(
        13, "enrich_reject", "block_regen", materialize_fails=True
    )
    immediate, deferred = commands

    outcome, _ = _run(store, clock, spec, nodes, ["enrich_reject", "block_regen"])

    assert outcome.final_status is JobStatus.FAILED
    assert outcome.digested_commands == [str(immediate.command_id)]
    assert [c.command_id for c in store.unfulfilled_commands(spec.anime_id)] == [
        deferred.command_id
    ]


def test_mapping_correct_prior_digest_marks_at_persistence_not_at_materialize() -> None:
    """선행 소화(`mapping_correct`)는 매핑 기록 영속이 곧 파급 완결이다 — 물질화를 기다리지 않는다.

    기다리게 하면 매핑 차단으로 정지한 **온보딩** 런(물질화까지 못 가는 잡)이 교정을 영영 마킹하지
    못하고 같은 차단을 반복한다(케이스 21의 목적이 무효화된다).
    """
    store, clock, spec, nodes, commands = _incremental(14, "mapping_correct", materialize_fails=True)

    outcome, _ = _run(store, clock, spec, nodes, ["mapping_correct"])

    assert outcome.final_status is JobStatus.FAILED
    assert outcome.digested_commands == [str(commands[0].command_id)]
    assert store.unfulfilled_commands(spec.anime_id) == []
