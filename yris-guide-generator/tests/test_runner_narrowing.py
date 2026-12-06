"""러너의 구간 좁힘 — 수집이 요청 구간 뒤쪽을 이번 잡에서 빼면 하류 노드 전부가 좁힌 구간을 본다.

대상: `orchestration.runner.DagRunner` + 선택 계약 `nodes.RangeNarrowing`. 하류 노드는 전부
`job.episode_range`로 계획하므로, 러너가 수집 완료 직후 명세의 구간을 갈아 끼우는 것이 곧 전파다.
안내문은 잡 메시지 칸(`failure_reason` — 어드민이 읽는 유일한 잡 메시지)과 관측 마커에 남는다.
"""

from __future__ import annotations

from dataclasses import dataclass

from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.dag import COLLECT, EXTRACT, MATERIALIZE, RECONCILE
from orchestration.increment import BLOCK_REGEN
from orchestration.job import EpisodeRange, JobSpec, JobStatus, JobType
from orchestration.nodes import RangeNarrowing, TerminationCharacter, Verdict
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
    mark_digester,
    passing_verdict,
    place_running_job,
    review_command,
)

_NOTICE = "Fandom 내용이 부실해 3~4화를 건너뛰었다"


@dataclass
class _NarrowingCollect(FixtureNode):
    narrowing: RangeNarrowing | None = None

    def narrowed_range(self, job: JobSpec) -> RangeNarrowing | None:
        return self.narrowing


def _recording(nodes: dict[str, FixtureNode], seen: dict[str, list[EpisodeRange]]) -> None:
    """하류 노드마다 계획 시점에 받은 구간을 적는다(단위는 그 구간이 덮는 회차만)."""
    for node_id, node in nodes.items():
        if node_id == COLLECT:
            continue

        def plan(job, _config, *, _node_id=node_id):
            seen.setdefault(_node_id, []).append(job.episode_range)
            return episode_units(_node_id, [n for n in (1, 2, 3, 4) if job.episode_range.covers(n)])

        node.units = plan


def _run(nodes, spec, *, store: InMemoryJobStore | None = None, digesters=None):
    store = store if store is not None else InMemoryJobStore()
    clock = MutableClock()
    place_running_job(store, spec, clock)
    sink = CollectingAlertSink()
    runner = DagRunner(store=store, nodes=nodes, digesters=digesters or {}, clock=clock)
    outcome = runner.run(spec, config_snapshot(), RunObserver.for_job(spec.job_id, sink))
    return outcome, store.get_job(spec.job_id), sink


def _ran(node: FixtureNode, n: int) -> bool:
    return any(unit.endswith(f"n={n}") for unit in node.run_calls)


def _collect(outputs: OutputStore, episodes: list[int], narrowing: RangeNarrowing | None):
    return _NarrowingCollect(
        node_id=COLLECT,
        units=episode_units(COLLECT, episodes),
        verdict_value=passing_verdict(TerminationCharacter.BLOCKING),
        outputs=outputs,
        narrowing=narrowing,
    )


def test_every_downstream_node_plans_with_the_range_collect_narrowed() -> None:
    outputs = OutputStore()
    narrowing = RangeNarrowing(episode_range=EpisodeRange(start=1, end=2), notice=_NOTICE)
    nodes = full_registry(
        episodes=[1, 2], outputs=outputs, overrides={COLLECT: _collect(outputs, [1, 2], narrowing)}
    )
    seen: dict[str, list[EpisodeRange]] = {}
    _recording(nodes, seen)

    outcome, job, sink = _run(nodes, make_spec(episode_range=EpisodeRange(start=1, end=4)))

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert set(seen) == set(nodes) - {COLLECT}
    assert all(ranges == [EpisodeRange(start=1, end=2)] for ranges in seen.values())
    assert all(
        not any(unit.endswith(("n=3", "n=4")) for unit in node.run_calls) for node in nodes.values()
    )
    assert job.effective_range == EpisodeRange(start=1, end=2)
    assert job.spec.episode_range == EpisodeRange(start=1, end=4)  # 요청 구간 기록은 그대로다
    assert job.failure_reason == _NOTICE
    assert outcome.reason == _NOTICE
    assert [m.detail for m in sink.of_kind(MarkerKind.RANGE_NARROWED)] == [_NOTICE]


def test_an_emptied_range_still_runs_every_downstream_node_with_no_new_episode() -> None:
    """첫 회차부터 부실해 남은 회차가 없어도 하류는 신규 회차 0 경로로 돈다(수집 뒤에서 끝내지 않는다)."""
    outputs = OutputStore()
    narrowing = RangeNarrowing(episode_range=EpisodeRange.empty(), notice=_NOTICE)
    nodes = full_registry(
        episodes=[], outputs=outputs, overrides={COLLECT: _collect(outputs, [], narrowing)}
    )
    seen: dict[str, list[EpisodeRange]] = {}
    _recording(nodes, seen)

    outcome, job, _sink = _run(nodes, make_spec(episode_range=EpisodeRange(start=3, end=4)))

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert [trace.node for trace in outcome.traces] == list(nodes)  # 위상 순서 전 노드
    assert all(ranges == [EpisodeRange.empty()] for ranges in seen.values())
    assert all(node.run_calls == [] for node in nodes.values())
    assert job.effective_range is not None and job.effective_range.is_empty
    assert job.failure_reason == _NOTICE
    assert outcome.reason == _NOTICE


def test_a_command_waiting_on_materialize_is_fulfilled_when_the_range_empties() -> None:
    """증분 잡의 다음 회차가 부실해 구간이 비어도, 물질화 뒤 소화 마킹을 기다리는 명령은 그 잡에서 끝난다."""
    outputs = OutputStore()
    narrowing = RangeNarrowing(episode_range=EpisodeRange.empty(), notice=_NOTICE)
    nodes = full_registry(
        episodes=[], outputs=outputs, overrides={COLLECT: _collect(outputs, [], narrowing)}
    )
    spec = make_spec(job_type=JobType.INCREMENTAL, episode_range=EpisodeRange(start=33, end=None))
    store = InMemoryJobStore()
    store.put_command(review_command(spec.anime_id, "retranslate", target={"boundary_n": 10}))
    digested: list[str] = []

    outcome, job, _sink = _run(
        nodes, spec, store=store, digesters={"retranslate": mark_digester(digested)}
    )

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert MATERIALIZE in [trace.node for trace in outcome.traces]
    assert digested == ["retranslate"]
    assert store.unfulfilled_commands(spec.anime_id) == []  # 물질화 통과 뒤 소화 완료
    assert job.failure_reason == _NOTICE


def test_kept_episodes_outside_the_narrowed_range_run_downstream_but_not_in_the_effective_range() -> None:
    """처음 부실한 회차 뒤의 이미 추출된 회차는 하류가 처리하지만 실효 구간(증분 시작점의 근거)엔 안 든다."""
    outputs = OutputStore()
    narrowing = RangeNarrowing(episode_range=EpisodeRange(start=1, end=2, admitted=(4,)), notice=_NOTICE)
    nodes = full_registry(
        episodes=[1, 2, 4], outputs=outputs, overrides={COLLECT: _collect(outputs, [1, 2, 4], narrowing)}
    )
    seen: dict[str, list[EpisodeRange]] = {}
    _recording(nodes, seen)

    outcome, job, _sink = _run(nodes, make_spec(episode_range=EpisodeRange(start=1, end=4)))

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert _ran(nodes[EXTRACT], 4)
    assert not _ran(nodes[EXTRACT], 3)
    assert job.effective_range == EpisodeRange(start=1, end=2)


def test_a_regeneration_target_the_narrowing_dropped_is_admitted_again() -> None:
    """요청 구간 안이라 편입되지 않았던 재생성 대상이 좁힘으로 빠지면, 하류가 그 회차를 다시 처리한다."""
    outputs = OutputStore()
    narrowing = RangeNarrowing(episode_range=EpisodeRange(start=1, end=2), notice=_NOTICE)
    nodes = full_registry(
        episodes=[1, 2], outputs=outputs, overrides={COLLECT: _collect(outputs, [1, 2], narrowing)}
    )
    seen: dict[str, list[EpisodeRange]] = {}
    _recording(nodes, seen)
    spec = make_spec(job_type=JobType.INCREMENTAL, episode_range=EpisodeRange(start=1, end=4))
    store = InMemoryJobStore()
    command = review_command(spec.anime_id, BLOCK_REGEN, target={"boundary_n": 3})
    store.put_command(command)

    outcome, job, sink = _run(nodes, spec, store=store, digesters={BLOCK_REGEN: mark_digester([])})

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert seen[EXTRACT] == [EpisodeRange(start=1, end=2, admitted=(3,))]
    assert _ran(nodes[EXTRACT], 3)
    assert job.effective_range == EpisodeRange(start=1, end=2)
    assert [m.detail for m in sink.of_kind(MarkerKind.COMMAND_EPISODE_ADMITTED)] == [
        f"실효 구간 밖 회차 편입: 3화←{BLOCK_REGEN}:{command.command_id}"
    ]


def test_a_downstream_block_keeps_the_notice_beside_the_failure_reason() -> None:
    outputs = OutputStore()
    narrowing = RangeNarrowing(episode_range=EpisodeRange(start=1, end=2), notice=_NOTICE)
    blocked = FixtureNode(
        node_id=RECONCILE,
        units=episode_units(RECONCILE, [1, 2]),
        verdict_value=Verdict(character=TerminationCharacter.BLOCKING, satisfied=False),
        outputs=outputs,
    )
    nodes = full_registry(
        episodes=[1, 2],
        outputs=outputs,
        overrides={COLLECT: _collect(outputs, [1, 2], narrowing), RECONCILE: blocked},
    )

    outcome, job, _sink = _run(nodes, make_spec(episode_range=EpisodeRange(start=1, end=4)))

    assert outcome.final_status is JobStatus.FAILED
    assert job.failure_reason == f"차단형 미달: {RECONCILE} · {_NOTICE}"


def test_a_collect_without_narrowing_leaves_the_range_and_the_message_alone() -> None:
    outputs = OutputStore()
    nodes = full_registry(
        episodes=[1, 2, 3, 4], outputs=outputs, overrides={COLLECT: _collect(outputs, [1, 2, 3, 4], None)}
    )
    seen: dict[str, list[EpisodeRange]] = {}
    _recording(nodes, seen)

    outcome, job, sink = _run(nodes, make_spec(episode_range=EpisodeRange(start=1, end=4)))

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert all(ranges == [EpisodeRange(start=1, end=4)] for ranges in seen.values())
    assert job.failure_reason is None
    assert outcome.reason is None
    assert sink.of_kind(MarkerKind.RANGE_NARROWED) == []
