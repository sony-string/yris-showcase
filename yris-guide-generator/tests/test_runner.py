"""케이스 1·12·13·14 — DAG 러너 코어: 디스패치 순서·차단형 정지·격리율 전환·②′ 매핑 차단 배선.

대상: `orchestration.runner.DagRunner`. 픽스처 노드로 순서 준수·종료 조건 집행을 결정적으로 단정한다.
"""

from __future__ import annotations

from dataclasses import dataclass, field

from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.dag import (
    COLLECT,
    ENRICH,
    EXTRACT,
    MAPPING_VALIDATE,
    MATERIALIZE,
    PROCESS,
    RECONCILE,
    SCORE,
    SUBTITLE_DERIVE,
)
from orchestration.job import JobStatus
from orchestration.nodes import TerminationCharacter, Verdict
from orchestration.runner import DagRunner
from orchestration.store import STAGE_VERDICT_UNIT_KEY, StepStatus
from orchestration.store_memory import InMemoryJobStore

from tests.support.asserts import assert_all_stages_done, assert_order_before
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


def _run(store, nodes, spec, cfg, *, clock=None):
    clock = clock or MutableClock()
    place_running_job(store, spec, clock, snapshot=cfg.as_snapshot())
    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)
    runner = DagRunner(store=store, nodes=nodes, digesters={}, clock=clock)
    outcome = runner.run(spec, cfg, observer)
    return outcome, sink


def test_onboarding_run_dispatches_nodes_in_dag_order_and_persists_every_verdict() -> None:
    # 케이스 1 — ①→(②′∥②)→③→③′→③″→④→⑤ 선행 준수·각 노드 판정 영속.
    store = InMemoryJobStore()
    outputs = OutputStore()
    nodes = full_registry(episodes=[1, 2, 3], outputs=outputs)
    spec = make_spec()
    outcome, _sink = _run(store, nodes, spec, config_snapshot())

    assert outcome.final_status is JobStatus.SUCCEEDED
    order = [t.node for t in outcome.traces]
    # 차단형·병렬 선행 관계(②′∥② 는 순서 미지정, 선행만 검사).
    assert_order_before(order, COLLECT, MAPPING_VALIDATE)
    assert_order_before(order, MAPPING_VALIDATE, SUBTITLE_DERIVE)
    assert_order_before(order, COLLECT, EXTRACT)
    assert_order_before(order, SUBTITLE_DERIVE, RECONCILE)
    assert_order_before(order, EXTRACT, RECONCILE)
    assert_order_before(order, RECONCILE, SCORE)
    assert_order_before(order, SCORE, ENRICH)
    assert_order_before(order, ENRICH, PROCESS)
    assert_order_before(order, PROCESS, MATERIALIZE)
    # 각 노드 판정 영속(stage 행 전부 done).
    assert_all_stages_done(store.stage_states(spec.job_id), list(nodes.keys()))
    assert all(node.run_calls for node in nodes.values())


def test_blocking_gap_stops_run_and_fails_job_with_no_downstream_execution() -> None:
    # 케이스 12 — 차단형(① 수집 갭) 미달 → 런 정지·잡 failed·경보(후속 노드 실행 0).
    store = InMemoryJobStore()
    outputs = OutputStore()
    failing_collect = FixtureNode(
        node_id=COLLECT,
        units=episode_units(COLLECT, [1, 2]),
        verdict_value=Verdict(character=TerminationCharacter.BLOCKING, satisfied=False),
        outputs=outputs,
    )
    nodes = full_registry(episodes=[1, 2], outputs=outputs, overrides={COLLECT: failing_collect})
    spec = make_spec()
    outcome, sink = _run(store, nodes, spec, config_snapshot())

    assert outcome.final_status is JobStatus.FAILED
    assert outcome.blocked_node == COLLECT
    # 후속 노드 실행 0.
    assert nodes[EXTRACT].run_calls == []
    assert nodes[MATERIALIZE].run_calls == []
    assert [m.kind for m in sink.markers] == [MarkerKind.BLOCKING_STOP]
    assert store.stage_states(spec.job_id)[COLLECT].status is StepStatus.FAILED


def test_isolation_ratio_over_threshold_transitions_stage_to_failed_keeping_isolated_count() -> None:
    # 케이스 13 — 격리율 > 임계 → 차단 전환: 런 정지·잡 failed·stage failed 승격·isolated_count 유지·경보.
    store = InMemoryJobStore()
    outputs = OutputStore()
    over = FixtureNode(
        node_id=EXTRACT,
        units=episode_units(EXTRACT, [1, 2, 3, 4]),
        verdict_value=Verdict(
            character=TerminationCharacter.ISOLATE_PROCEED,
            isolated_count=3,
            isolation_denominator=4,  # 0.75 > default 0.2
        ),
        outputs=outputs,
        isolated_keys=frozenset(u.key for u in episode_units(EXTRACT, [1, 2, 3])),
    )
    nodes = full_registry(episodes=[1, 2, 3, 4], outputs=outputs, overrides={EXTRACT: over})
    spec = make_spec()
    outcome, sink = _run(store, nodes, spec, config_snapshot())

    assert outcome.final_status is JobStatus.FAILED
    assert outcome.blocked_node == EXTRACT
    extract_stage = store.stage_states(spec.job_id)[EXTRACT]
    assert extract_stage.status is StepStatus.FAILED  # status=failed 승격
    assert extract_stage.isolated_count == 3  # isolated_count 유지
    assert nodes[RECONCILE].run_calls == []  # 후속 노드 실행 0
    assert MarkerKind.ISOLATION_TRANSITION in [m.kind for m in sink.markers]


def test_mapping_validation_block_stops_before_subtitle_derive_entry() -> None:
    # 케이스 14 — ②′ 진입 전 매핑 검증(차단형) 실패 → subtitle_derive 미진입(LLM 선지출 0).
    store = InMemoryJobStore()
    outputs = OutputStore()
    blocked_mapping = FixtureNode(
        node_id=MAPPING_VALIDATE,
        units=episode_units(MAPPING_VALIDATE, [1]),  # 생성 구간 회차만(버퍼 무차단 — 노드 스코프)
        verdict_value=Verdict(character=TerminationCharacter.BLOCKING, satisfied=False),
        outputs=outputs,
    )
    nodes = full_registry(
        episodes=[1, 2], outputs=outputs, overrides={MAPPING_VALIDATE: blocked_mapping}
    )
    spec = make_spec()
    outcome, sink = _run(store, nodes, spec, config_snapshot())

    assert outcome.final_status is JobStatus.FAILED
    assert outcome.blocked_node == MAPPING_VALIDATE
    assert nodes[SUBTITLE_DERIVE].run_calls == []  # ②′ 진입 전 정지 — LLM 선지출 0
    assert MarkerKind.BLOCKING_STOP in [m.kind for m in sink.markers]


def test_node_run_exception_records_unit_failed_and_promotes_via_verdict() -> None:
    # — 격리-진행형 노드 run의 unhandled 예외 → 그 단위 실패 기록 + 관측 마커 + verdict 승격
    # (예외를 삼키고 진행하는 경로 없음, 프로세스 사망 없음). 여기선 격리율 미달이라 진행한다.
    store = InMemoryJobStore()
    outputs = OutputStore()

    def _raise_on_n2(unit, _ctx):
        if unit.coords.get("n") == 2:
            raise KeyError("모사 노드 실패")  # 러너는 타입명만 마커에 남긴다(메시지 유입 금지)

    throwing = FixtureNode(
        node_id=EXTRACT,
        units=episode_units(EXTRACT, [1, 2, 3, 4]),
        verdict_value=Verdict(
            character=TerminationCharacter.ISOLATE_PROCEED,
            isolated_count=1,
            isolation_denominator=10,  # 0.1 < default 0.2 → 진행
        ),
        outputs=outputs,
        on_run=_raise_on_n2,
    )
    nodes = full_registry(episodes=[1, 2, 3, 4], outputs=outputs, overrides={EXTRACT: throwing})
    spec = make_spec()
    outcome, sink = _run(store, nodes, spec, config_snapshot())

    assert outcome.final_status is JobStatus.SUCCEEDED  # 격리-진행(프로세스 사망 없음)
    failed_step = store.get_step(spec.job_id, EXTRACT, "extract:episode:n=2")
    assert failed_step is not None and failed_step.status is StepStatus.FAILED  # 단위 실패 기록
    assert any(m.kind is MarkerKind.NODE_EXCEPTION for m in sink.markers)  # 예외 삼키기 없음(조용한 성공
    # 금지)
    assert nodes[RECONCILE].run_calls  # 후속 노드 진행(격리-진행)


def test_node_verdict_exception_promotes_to_blocking_stop() -> None:
    # — verdict 판정 자체가 던지면 fail-loud 차단(판정 불능은 차단형 정지로 승격).
    store = InMemoryJobStore()
    outputs = OutputStore()

    def _verdict_boom(_job):
        raise ValueError("판정 불능 모사")

    broken = FixtureNode(
        node_id=EXTRACT,
        units=episode_units(EXTRACT, [1, 2]),
        verdict_value=_verdict_boom,
        outputs=outputs,
    )
    nodes = full_registry(episodes=[1, 2], outputs=outputs, overrides={EXTRACT: broken})
    spec = make_spec()
    outcome, sink = _run(store, nodes, spec, config_snapshot())

    assert outcome.final_status is JobStatus.FAILED
    assert outcome.blocked_node == EXTRACT
    assert store.stage_states(spec.job_id)[EXTRACT].status is StepStatus.FAILED
    assert nodes[RECONCILE].run_calls == []  # 후속 노드 실행 0
    assert any(m.kind is MarkerKind.NODE_EXCEPTION for m in sink.markers)


def test_dag_runner_construction_does_not_touch_the_run_modes_mapping() -> None:
    """생성자가 매핑을 건드리면(진리값 검사 포함) 지연 조립이 착지점 밖에서 점화된다.

    실측 사고의 회귀 고정: `run_modes or {}`의 __len__ 호출이 프로덕션 조립을 lifecycle의
    try 밖에서 점화시켜, 조립 결손이 잡 행을 running에 고착시킨 채 프로세스를 즉사시켰다.
    """

    class _Detonating(dict):
        def __len__(self):
            raise AssertionError("생성자가 run_modes를 건드렸다")

        def __bool__(self):
            raise AssertionError("생성자가 run_modes를 건드렸다")

    DagRunner(
        store=InMemoryJobStore(),
        nodes={},
        digesters={},
        clock=lambda: None,  # 생성자는 시계를 호출하지 않는다 — 저장만
        run_modes=_Detonating(),
    )


def test_a_blocking_verdict_records_why_it_failed_not_just_that_it_failed() -> None:
    """차단 기록에 판정값 상세가 남는다 — 노드는 이미 산출하는데 러너가 버리고 있었다.

    실측: 진격의 거인 수집이 차단됐을 때 기록에 「미달」만 남고 무엇이 미달인지가 없어, 원인을
    알아내려면 축 테이블을 직접 뒤져야 했다. 준비 단계는 관측 마커를 올릴 통로가 없어 판정이 유일한
    보고 채널인데 그 채널이 비어 있었다.
    """
    store = InMemoryJobStore()
    outputs = OutputStore()
    detail = {"gaps": [36, 37, 38], "empty_plot_ratio": 0.0}
    failing_collect = FixtureNode(
        node_id=COLLECT,
        units=episode_units(COLLECT, [1, 2]),
        verdict_value=Verdict(
            character=TerminationCharacter.BLOCKING, satisfied=False, detail=detail
        ),
        outputs=outputs,
    )
    nodes = full_registry(episodes=[1, 2], outputs=outputs, overrides={COLLECT: failing_collect})
    spec = make_spec()
    _run(store, nodes, spec, config_snapshot())

    row = store.get_step(spec.job_id, COLLECT, STAGE_VERDICT_UNIT_KEY)
    assert row is not None and row.verdict_json is not None
    assert row.verdict_json["detail"] == detail


def test_a_long_verdict_value_is_truncated_in_the_marker_line() -> None:
    """갭 수백 개짜리 판정이 로그 한 줄을 통째로 먹지 않는다(잘렸다는 사실은 남긴다)."""
    store = InMemoryJobStore()
    outputs = OutputStore()
    failing_collect = FixtureNode(
        node_id=COLLECT,
        units=episode_units(COLLECT, [1, 2]),
        verdict_value=Verdict(
            character=TerminationCharacter.BLOCKING,
            satisfied=False,
            detail={"gaps": list(range(200))},
        ),
        outputs=outputs,
    )
    nodes = full_registry(episodes=[1, 2], outputs=outputs, overrides={COLLECT: failing_collect})
    _, sink = _run(store, nodes, make_spec(), config_snapshot())

    marker = next(m for m in sink.markers if m.kind is MarkerKind.BLOCKING_STOP)
    assert "gaps=" in marker.detail
    assert "…" in marker.detail and len(marker.detail) < 200


def test_unit_diagnostics_persist_on_the_step_row() -> None:
    """RunResult.detail이 스텝 행에 영속된다 — 종전에는 포트에 실을 자리가 없어 노드 15곳의
    진단(절단 수·드롭 수·격리 사유)이 잡 종료와 함께 전량 소실됐다."""
    store = InMemoryJobStore()
    outputs = OutputStore()
    nodes = full_registry(episodes=[1], outputs=outputs)
    nodes[SCORE].run_detail = {"future_evidence_truncated": 3}
    spec = make_spec()
    outcome, _sink = _run(store, nodes, spec, config_snapshot())

    assert outcome.final_status is JobStatus.SUCCEEDED
    unit_key = nodes[SCORE].run_calls[0]
    step = store.get_step(spec.job_id, SCORE, unit_key)
    assert step is not None
    assert step.detail == {"future_evidence_truncated": 3}


def test_a_detailless_upsert_preserves_the_previous_diagnostics() -> None:
    """detail=None(스킵 재기록)은 기존 진단을 유지하고, dict는 교체한다 — upsert가 전 열을 덮는
    구조라 이 구분이 없으면 산출물 참조만 남기는 경로가 과거 진단을 지운다."""
    from tests.support.builders import place_running_job

    store = InMemoryJobStore()
    spec = make_spec()
    clock = MutableClock()
    place_running_job(store, spec, clock, snapshot=config_snapshot().as_snapshot())
    common = {
        "job_id": spec.job_id,
        "anime_id": spec.anime_id,
        "node": SCORE,
        "unit_key": "score:delta:d1",
    }
    store.upsert_step(
        **common, status=StepStatus.DONE, at=clock(), detail={"truncated": 5}
    )
    store.upsert_step(**common, status=StepStatus.DONE, at=clock())  # 스킵 재기록(detail 없음)
    assert store.get_step(spec.job_id, SCORE, "score:delta:d1").detail == {"truncated": 5}
    store.upsert_step(**common, status=StepStatus.DONE, at=clock(), detail={"truncated": 0})
    assert store.get_step(spec.job_id, SCORE, "score:delta:d1").detail == {"truncated": 0}


def test_a_run_aborting_exception_stops_the_job_instead_of_isolating_the_unit() -> None:
    """런 전체의 가정이 깨진 예외는 단위 격리로 흡수하지 않는다 — 흡수하면 사유가 위장된다.

    실측: 콜 예산이 바닥나자 그 뒤의 번역이 전부 거부됐는데, 러너가 그것을 단위 예외로 격리해
    「번역 실패 168건」으로 보였다. 무엇 때문에 멈췄는지가 사라지고 격리율 차단으로만 나타났다.
    """

    class _BudgetGone(RuntimeError):
        aborts_run = True

    store = InMemoryJobStore()
    outputs = OutputStore()

    class _Exploding(FixtureNode):
        def run(self, unit, ctx):
            raise _BudgetGone("LLM 런 콜 상한 초과: 3000/3000콜")

    exploding = _Exploding(
        node_id=COLLECT,
        units=episode_units(COLLECT, [1, 2]),
        verdict_value=Verdict(character=TerminationCharacter.BLOCKING, satisfied=True),
        outputs=outputs,
    )
    nodes = full_registry(episodes=[1, 2], outputs=outputs, overrides={COLLECT: exploding})
    spec = make_spec()

    outcome, sink = _run(store, nodes, spec, config_snapshot())

    assert outcome.final_status is JobStatus.FAILED
    assert "_BudgetGone" in (outcome.reason or "")  # 사유가 실패 기록에 남는다
    assert nodes[EXTRACT].run_calls == []  # 후속 노드 실행 0
    assert any(m.kind is MarkerKind.NODE_EXCEPTION for m in sink.markers)


def test_an_ordinary_unit_exception_still_isolates_and_lets_the_run_continue() -> None:
    """보통 예외는 종전대로 그 단위만 격리한다 — 중단 표식이 멀쩡한 격리-진행까지 깨지 않는다."""
    store = InMemoryJobStore()
    outputs = OutputStore()

    class _OneBadUnit(FixtureNode):
        def run(self, unit, ctx):
            if unit.coords.get("n") == 1:
                msg = "그 회차만 실패"
                raise RuntimeError(msg)
            return super().run(unit, ctx)

    node = _OneBadUnit(
        node_id=EXTRACT,
        units=episode_units(EXTRACT, [1, 2]),
        verdict_value=Verdict(
            character=TerminationCharacter.ISOLATE_PROCEED, satisfied=True, isolated_count=1
        ),
        outputs=outputs,
    )
    nodes = full_registry(episodes=[1, 2], outputs=outputs, overrides={EXTRACT: node})
    spec = make_spec()

    _outcome, _sink = _run(store, nodes, spec, config_snapshot())

    assert store.stage_states(spec.job_id)[EXTRACT].isolated_count == 1  # 그 단위만 격리


@dataclass
class _ClosingNode(FixtureNode):
    """잡 마감 훅을 가진 노드 — 부른 잡을 적고, `fail`이면 훅이 예외를 낸다."""

    closed: list = field(default_factory=list)
    fail: bool = False

    def on_job_end(self, job) -> None:
        self.closed.append(job.job_id)
        if self.fail:
            raise RuntimeError("close failed")


def _closing(node_id, outputs, **kwargs) -> _ClosingNode:
    return _ClosingNode(
        node_id=node_id,
        units=episode_units(node_id, [1]),
        verdict_value=Verdict(character=TerminationCharacter.ISOLATE_PROCEED, satisfied=True),
        outputs=outputs,
        **kwargs,
    )


def test_the_job_end_hook_runs_for_entered_nodes_on_success_and_on_failure() -> None:
    """잡 마감 훅은 성공·실패 어느 종단이든 계획에 들어간 노드만 부른다(막힌 단계 뒤 노드는 부르지 않는다)."""
    outputs = OutputStore()
    materialize = _closing(MATERIALIZE, outputs)
    nodes = full_registry(episodes=[1], outputs=outputs, overrides={MATERIALIZE: materialize})
    spec = make_spec()

    outcome, _sink = _run(InMemoryJobStore(), nodes, spec, config_snapshot())

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert materialize.closed == [spec.job_id]

    blocked_collect = _closing(COLLECT, outputs)
    blocked_collect.verdict_value = Verdict(character=TerminationCharacter.BLOCKING, satisfied=False)
    late = _closing(MATERIALIZE, outputs)
    nodes = full_registry(
        episodes=[1], outputs=outputs, overrides={COLLECT: blocked_collect, MATERIALIZE: late}
    )
    spec = make_spec()

    outcome, _sink = _run(InMemoryJobStore(), nodes, spec, config_snapshot())

    assert outcome.final_status is JobStatus.FAILED
    assert (blocked_collect.closed, late.closed) == ([spec.job_id], [])


def test_a_failing_job_end_hook_leaves_the_outcome_and_raises_an_alert_marker() -> None:
    """훅의 실패는 경보 표지로만 남고, 이미 정해진 종단은 그대로다."""
    outputs = OutputStore()
    materialize = _closing(MATERIALIZE, outputs, fail=True)
    nodes = full_registry(episodes=[1], outputs=outputs, overrides={MATERIALIZE: materialize})

    outcome, sink = _run(InMemoryJobStore(), nodes, make_spec(), config_snapshot())

    assert outcome.final_status is JobStatus.SUCCEEDED
    (marker,) = [m for m in sink.markers if m.kind is MarkerKind.NODE_EXCEPTION]
    assert (marker.subject, marker.detail, marker.alerting) == (MATERIALIZE, "job_end:RuntimeError", True)
