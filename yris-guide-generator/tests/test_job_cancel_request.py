"""잡 행의 취소 요청 — 러너가 단위 경계에서 폴링하는 두 번째 취소 발동원.

취소를 넣는 통로가 프로세스 신호뿐이면 어드민 서버는 도는 잡을 멈출 수 없다(DB만 보기 때문). 요청을
잡 행에 적고 러너가 경계에서 읽으면 그 통로가 선다.

여기서 보는 것: 요청이 **다음 단위 경계에서** 잡히고(도는 단위를 중간에 끊지 않는다), 그 뒤 경로가
신호 경로와 **완전히 같으며**(신규 제출 중단·제출분 드레인·canceled 종단·정리 종료), 확인된 뒤에는
폴링이 더 나가지 않는다. 신호 경로 자체는 이 변경으로 흔들리지 않아야 한다.
"""

from __future__ import annotations

import threading
import uuid
from datetime import UTC, datetime

from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.dag import COLLECT, MATERIALIZE, SCORE, SUBTITLE_DERIVE
from orchestration.job import JobStatus, JobType
from orchestration.lifecycle import submit_and_run
from orchestration.runner import (
    REQUEST_CANCEL_REASON,
    SIGNAL_CANCEL_REASON,
    CancellationToken,
    DagRunner,
)
from orchestration.store import CancelRequest, StepStatus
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
    mark_digester,
    onboarding_config,
    place_running_job,
    review_command,
    write_config,
)

_AT = datetime(2026, 8, 4, 9, 0, 0, tzinfo=UTC)
_ANIME = 42
_ACTOR = "김어드민"
_EPISODES = [1, 2, 3, 4, 5, 6]


class _PollCountingStore(InMemoryJobStore):
    """취소 요청 폴링 횟수를 세는 대역 — 「확인 뒤에는 더 묻지 않는다」를 값으로 단정한다."""

    def __init__(self) -> None:
        super().__init__()
        self.cancel_polls = 0

    def cancel_request(self, job_id: uuid.UUID) -> CancelRequest | None:
        self.cancel_polls += 1
        return super().cancel_request(job_id)


def _request(store: InMemoryJobStore, job_id: uuid.UUID, *, reason: str | None = None) -> bool:
    """어드민 쓰기 계약이 잡 행에 남기는 스탬프(계약 표면 단정은 contract 스위트 몫)."""
    return store.request_cancel(
        job_id, CancelRequest(requested_at=_AT, requested_by=_ACTOR, reason=reason)
    )


def _run(nodes, spec, cfg, *, store=None, clock=None, token=None):
    store = store or InMemoryJobStore()
    clock = clock or MutableClock()
    place_running_job(store, spec, clock, snapshot=cfg.as_snapshot())
    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)
    outcome = DagRunner(store=store, nodes=nodes, digesters={}, clock=clock).run(
        spec, cfg, observer, token
    )
    return outcome, store, sink


# ── 경계에서의 발동 ──────────────────────────────────────────────────
def test_cancel_request_during_a_unit_ends_the_job_canceled_at_the_next_boundary() -> None:
    """도는 단위는 끝까지 돌고(산출물·기록 정합), 그 다음 경계에서 멎는다."""
    store = InMemoryJobStore()
    outputs = OutputStore()
    spec = make_spec(job_id=uuid.UUID(int=1101))

    def _admin_requests_cancel(unit, _ctx) -> None:
        if unit.coords.get("n") == 2:
            _request(store, spec.job_id)

    collect = FixtureNode(
        node_id=COLLECT,
        units=episode_units(COLLECT, [1, 2, 3]),
        verdict_value=full_registry(episodes=[1], outputs=outputs)[COLLECT].verdict_value,
        outputs=outputs,
        on_run=_admin_requests_cancel,
    )
    nodes = full_registry(episodes=[1, 2, 3], outputs=outputs, overrides={COLLECT: collect})

    outcome, store, _sink = _run(nodes, spec, config_snapshot(), store=store)

    assert outcome.final_status is JobStatus.CANCELED
    assert outcome.reason == REQUEST_CANCEL_REASON  # 종단 사유가 발동원을 남긴다
    assert collect.run_calls == ["collect:episode:n=1", "collect:episode:n=2"]  # 3회차 미제출
    assert nodes[SUBTITLE_DERIVE].run_calls == []  # 후속 노드 미실행
    assert store.get_job(spec.job_id).status is JobStatus.CANCELED
    # 이미 돈 단위는 자기 기록을 남긴다(재제출 시 그만큼 스킵된다 — 드레인 규율).
    assert store.get_step(spec.job_id, COLLECT, "collect:episode:n=2").status is StepStatus.DONE


def test_cancel_request_before_any_unit_runs_no_node_at_all() -> None:
    """첫 경계에서 이미 요청이 서 있으면 단위 0건 — 신호 경로의 같은 경계값과 대칭."""
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(job_id=uuid.UUID(int=1102))
    outputs = OutputStore()
    nodes = full_registry(episodes=[1, 2], outputs=outputs)
    place_running_job(store, spec, clock, snapshot=config_snapshot().as_snapshot())
    assert _request(store, spec.job_id) is True
    observer = RunObserver.for_job(spec.job_id, CollectingAlertSink())

    outcome = DagRunner(store=store, nodes=nodes, digesters={}, clock=clock).run(
        spec, config_snapshot(), observer
    )

    assert outcome.final_status is JobStatus.CANCELED
    assert nodes[COLLECT].run_calls == []
    assert outcome.traces == []  # 노드 진입 자체가 없다


def test_cancel_request_stops_new_submissions_and_drains_the_dispatched_units() -> None:
    """병렬 노드에서도 종료 문자는 canceled — 제출분은 완주하고 신규 제출만 멎는다."""
    store = InMemoryJobStore()
    outputs = OutputStore()
    spec = make_spec(job_id=uuid.UUID(int=1103))
    started = threading.Event()

    def _admin_requests_cancel(_unit, _ctx) -> None:
        started.set()
        _request(store, spec.job_id)

    score = FixtureNode(
        node_id=SCORE,
        units=episode_units(SCORE, _EPISODES),
        verdict_value=full_registry(episodes=_EPISODES, outputs=outputs)[SCORE].verdict_value,
        outputs=outputs,
        on_run=_admin_requests_cancel,
    )
    nodes = full_registry(episodes=_EPISODES, outputs=outputs, overrides={SCORE: score})

    outcome, store, _sink = _run(
        nodes, spec, config_snapshot(unit_workers=2), store=store
    )

    assert outcome.final_status is JobStatus.CANCELED
    assert started.is_set()
    assert 0 < len(score.run_calls) < len(_EPISODES)  # 신규 제출 중단
    drained = {
        key: store.get_step(spec.job_id, SCORE, key).status for key in score.run_calls
    }
    assert drained == {key: StepStatus.DONE for key in score.run_calls}  # 제출분 완주·기록
    assert nodes[MATERIALIZE].run_calls == []


def test_cancel_request_is_reported_once_with_the_requester_on_the_marker() -> None:
    """런이 중간에 멎은 이유가 로그에 없으면 조용한 정지가 된다 — 확인 순간에 한 번 남는다."""
    store = InMemoryJobStore()
    outputs = OutputStore()
    spec = make_spec(job_id=uuid.UUID(int=1104))

    def _admin_requests_cancel(unit, _ctx) -> None:
        if unit.coords.get("n") == 1:
            _request(store, spec.job_id, reason="오발주")

    collect = FixtureNode(
        node_id=COLLECT,
        units=episode_units(COLLECT, [1, 2, 3]),
        verdict_value=full_registry(episodes=[1], outputs=outputs)[COLLECT].verdict_value,
        outputs=outputs,
        on_run=_admin_requests_cancel,
    )
    nodes = full_registry(episodes=[1, 2, 3], outputs=outputs, overrides={COLLECT: collect})

    _outcome, _store, sink = _run(nodes, spec, config_snapshot(), store=store)

    marks = sink.of_kind(MarkerKind.CANCEL_REQUESTED)
    assert len(marks) == 1
    assert marks[0].subject == str(spec.job_id)
    assert _ACTOR in marks[0].detail
    assert "오발주" not in marks[0].detail  # 자유 서식 사유는 경보 payload에 싣지 않는다


def test_no_further_polling_once_the_cancel_request_has_been_observed() -> None:
    """확인 뒤 경계는 토큰만 본다 — 폴링이 남은 경계 수만큼 더 나가면 그게 곧 부하다."""
    store = _PollCountingStore()
    outputs = OutputStore()
    spec = make_spec(job_id=uuid.UUID(int=1105))

    def _admin_requests_cancel(unit, _ctx) -> None:
        if unit.coords.get("n") == 1:
            _request(store, spec.job_id)

    collect = FixtureNode(
        node_id=COLLECT,
        units=episode_units(COLLECT, [1, 2, 3]),
        verdict_value=full_registry(episodes=[1], outputs=outputs)[COLLECT].verdict_value,
        outputs=outputs,
        on_run=_admin_requests_cancel,
    )
    nodes = full_registry(episodes=[1, 2, 3], outputs=outputs, overrides={COLLECT: collect})

    outcome, store, _sink = _run(nodes, spec, config_snapshot(), store=store)
    polls_at_cancel = store.cancel_polls
    store.cancel_request(spec.job_id)  # 계수기 자체가 도는지 대조(0 고정이면 단정이 공허하다)

    assert outcome.final_status is JobStatus.CANCELED
    assert polls_at_cancel == 3  # collect 진입 + 단위 2건 경계 = 확인까지 3회, 그 뒤 0회
    assert store.cancel_polls == polls_at_cancel + 1


# ── 신호 경로 불변(회귀) ──────────────────────────────────────────────
def test_sigterm_cancellation_keeps_its_own_reason_and_never_polls_the_store() -> None:
    """신호는 토큰을 직접 트립한다 — 그 경로가 잡 행 조회에 의존하게 되면 안 된다."""
    store = _PollCountingStore()
    outputs = OutputStore()
    spec = make_spec(job_id=uuid.UUID(int=1106))
    token = CancellationToken()
    token.cancel()  # SIGTERM 도착 모사

    nodes = full_registry(episodes=[1, 2], outputs=outputs)
    outcome, store, sink = _run(nodes, spec, config_snapshot(), store=store, token=token)

    assert outcome.final_status is JobStatus.CANCELED
    assert outcome.reason == SIGNAL_CANCEL_REASON
    assert store.cancel_polls == 0  # 토큰이 먼저 서면 폴링 자체가 없다
    assert sink.of_kind(MarkerKind.CANCEL_REQUESTED) == []
    assert nodes[COLLECT].run_calls == []


def test_a_later_signal_does_not_overwrite_the_source_of_the_first_cancel() -> None:
    """발동원 표시가 마지막 신호로 덮이면 「무엇이 이 잡을 멈췄나」가 뒤바뀐다."""
    token = CancellationToken()
    token.cancel(REQUEST_CANCEL_REASON)
    token.cancel()

    assert token.is_canceled is True
    assert token.reason == REQUEST_CANCEL_REASON


def test_both_cancel_sources_land_on_the_same_terminal_character(tmp_path) -> None:
    """종료 문자·종료 코드·실행 단위가 발동원에 따라 갈리면 안 된다(요청 경로의 존재 이유)."""
    results = []
    for index, by_request in enumerate((False, True)):
        store = InMemoryJobStore()
        store.put_onboarding_config(onboarding_config(_ANIME))
        outputs = OutputStore()
        token = CancellationToken()
        job_id = uuid.UUID(int=1110 + index)
        config_dir = tmp_path / f"cfg{index}"
        config_dir.mkdir()

        def _cancel_on_second(
            unit, _ctx, *, store=store, job_id=job_id, by_request=by_request, token=token
        ):
            if unit.coords.get("n") != 2:
                return
            if by_request:
                _request(store, job_id)
            else:
                token.cancel()

        collect = FixtureNode(
            node_id=COLLECT,
            units=episode_units(COLLECT, [1, 2, 3]),
            verdict_value=full_registry(episodes=[1], outputs=outputs)[COLLECT].verdict_value,
            outputs=outputs,
            on_run=_cancel_on_second,
        )
        nodes = full_registry(episodes=[1, 2, 3], outputs=outputs, overrides={COLLECT: collect})

        result = submit_and_run(
            make_deps(
                store,
                write_config(config_dir),
                nodes=nodes,
                clock=MutableClock(),
                id_gen=lambda job_id=job_id: job_id,
            ),
            ["--job-type", "onboarding", "--anime-id", str(_ANIME)],
            {},
            cancel_token=token,
        )
        results.append((result.status, result.exit_code, tuple(collect.run_calls)))

    assert results[0] == results[1]
    assert results[0][0] is JobStatus.CANCELED
    assert results[0][1] == 0  # 의도된 종료(정리 종료)


# ── 명령 소화 구간(노드 경계 이전) ────────────────────────────────────
def test_cancel_request_stops_command_digestion_and_leaves_the_command_unfulfilled() -> None:
    """소화 중단은 런 종단이 아니라 그 명령의 미소화 잔존이다 — 다음 잡이 재소화한다(멱등)."""
    store = InMemoryJobStore()
    clock = MutableClock()
    outputs = OutputStore()
    spec = make_spec(job_id=uuid.UUID(int=1120), job_type=JobType.INCREMENTAL)
    command = review_command(_ANIME, "block_regen")
    store.put_command(command)
    place_running_job(store, spec, clock, snapshot=config_snapshot().as_snapshot())
    assert _request(store, spec.job_id) is True
    digested: list[str] = []
    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)

    outcome = DagRunner(
        store=store,
        nodes=full_registry(episodes=[1], outputs=outputs),
        digesters={"block_regen": mark_digester(digested)},
        clock=clock,
    ).run(spec, config_snapshot(), observer)

    assert outcome.final_status is JobStatus.CANCELED
    assert digested == []
    assert store.get_command(command.command_id).fulfilled is False
    # 취소는 graceful 종료지 fencing 사고가 아니다 — 경보 채널을 오염시키지 않는다.
    assert sink.of_kind(MarkerKind.FENCING_ABORT) == []


# ── 스탬프 자체의 조건(계약이 늦었을 때의 최후 갱신 조건) ──────────────
def test_a_cancel_request_on_a_terminal_job_is_refused_by_the_store_guard() -> None:
    """끝난 잡에 요청이 붙으면 아무도 읽지 않는 스탬프가 남는다(화면엔 요청 중으로 뜬 채)."""
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(job_id=uuid.UUID(int=1130))
    place_running_job(store, spec, clock, snapshot={})
    store.transition_job(
        spec.job_id, expected=JobStatus.RUNNING, to=JobStatus.SUCCEEDED, at=clock(), finished=True
    )

    assert _request(store, spec.job_id) is False
    assert store.cancel_request(spec.job_id) is None


def test_a_repeated_cancel_request_keeps_the_first_stamp() -> None:
    """재요청이 스탬프를 덮으면 「언제 누가 처음 멈추려 했나」가 사라진다."""
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(job_id=uuid.UUID(int=1131))
    place_running_job(store, spec, clock, snapshot={})

    assert _request(store, spec.job_id, reason="첫 사유") is True
    assert (
        store.request_cancel(
            spec.job_id,
            CancelRequest(requested_at=_AT, requested_by="박어드민", reason="둘째 사유"),
        )
        is False
    )

    stamp = store.cancel_request(spec.job_id)
    assert (stamp.requested_by, stamp.reason) == (_ACTOR, "첫 사유")
