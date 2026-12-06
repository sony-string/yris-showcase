"""사실만 반영 잡(`fact_apply`) — 단계 고르기·소화 범위·진행 회차 불변·거부·부분 실패.

대상: `orchestration.lifecycle.submit_and_run` + `orchestration.runner.DagRunner`의 fact_apply 갈래와
`orchestration.increment.digest_commands`의 고르기·실패 건수. 노드는 픽스처(LLM 0)라 단계·명령·잡 행만 본다 —
가공·기록 단위의 실제 내용은 `test_fact_apply_assembly.py`가 조립 기판으로 본다.
"""

from __future__ import annotations

import uuid

import pytest
from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.dag import (
    COLLECT,
    MAPPING_VALIDATE,
    MATERIALIZE,
    PROCESS,
    SCORE,
    stage_sequence,
)
from orchestration.increment import (
    ABORT_CANCELED,
    compute_increment_start,
    digest_commands,
)
from orchestration.job import JobStatus, JobType
from orchestration.lifecycle import submit_and_run
from orchestration.nodes import NodeContext, TerminationCharacter, Verdict
from orchestration.store import STAGE_VERDICT_UNIT_KEY, ReviewCommand, StepStatus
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
    seq_id_gen,
    write_config,
)

_ANIME = 42


def _source_fact(fold_key: str = "42:character:eren", **extra) -> ReviewCommand:
    return ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=_ANIME,
        command_type="delta_correct",
        target_key={"anime_id": _ANIME, "boundary_n": 7, "lang": "en", "block_type": "character-graph"},
        correction={"fold_key": fold_key, "corrected_fields": {"description": "x"}, **extra},
    )


def _other(command_type: str, *, target: dict | None = None, correction: dict | None = None):
    return ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=_ANIME,
        command_type=command_type,
        target_key=target or {},
        correction=correction,
    )


def _onboarded(tmp_path, *, outputs: OutputStore | None = None) -> InMemoryJobStore:
    """1~2화 온보딩을 끝낸 저장소(성공 이력이 있는 작품)."""
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(_ANIME))
    (tmp_path / "base").mkdir(exist_ok=True)
    done = submit_and_run(
        make_deps(
            store,
            write_config(tmp_path / "base"),
            nodes=full_registry(episodes=[1, 2], outputs=outputs or OutputStore()),
        ),
        ["--job-type", "onboarding", "--anime-id", str(_ANIME), "--episode-range", "1-2"],
        {},
    )
    assert done.exit_code == 0
    return store


def _fact_apply_deps(store, tmp_path, *, nodes=None, digesters=None, sink=None, **config_kw):
    (tmp_path / "fa").mkdir(exist_ok=True)
    return make_deps(
        store,
        write_config(tmp_path / "fa", **config_kw),
        nodes=nodes if nodes is not None else full_registry(episodes=[1, 2], outputs=OutputStore()),
        digesters=digesters or {},
        alert_sink=sink or CollectingAlertSink(),
        clock=MutableClock(),
        id_gen=seq_id_gen(start=900),
    )


_FACT_APPLY_ARGV = ["--job-type", "fact_apply", "--anime-id", str(_ANIME)]


def _recording(record: list, *, outcome=True):
    def _digest(command: ReviewCommand, _ctx: NodeContext):
        record.append(command.command_id)
        if isinstance(outcome, Exception):
            raise outcome
        return outcome(command) if callable(outcome) else outcome

    return _digest


# ── 케이스 1 — 단계 ─────────────────────────────────────────────────
def test_fact_apply_runs_only_score_process_materialize_and_marks_the_rest_done(tmp_path) -> None:
    store = _onboarded(tmp_path)
    store.put_command(_source_fact())
    nodes = full_registry(episodes=[1, 2], outputs=OutputStore())

    result = submit_and_run(
        _fact_apply_deps(store, tmp_path, nodes=nodes, digesters={"delta_correct": _recording([])}),
        _FACT_APPLY_ARGV,
        {},
    )

    assert result.exit_code == 0
    ran = {node_id for node_id, node in nodes.items() if node.run_calls}
    assert ran == {SCORE, PROCESS, MATERIALIZE}
    states = store.stage_states(result.job_id)
    assert all(state.status is StepStatus.DONE for state in states.values())
    for node_id in set(stage_sequence()) - {SCORE, PROCESS, MATERIALIZE}:
        row = store.get_step(result.job_id, node_id, STAGE_VERDICT_UNIT_KEY)
        assert row.verdict_json == {"skipped_by_job_type": "fact_apply"}
        assert states[node_id].unit_count == 0  # 실행 없음 — 단위 행 0


def test_fact_apply_current_stage_tracks_the_running_stage_not_collect(tmp_path) -> None:
    """건너뛴 단계가 완료 행이라 실패한 잡의 현재 단계가 collect가 아니라 막힌 단계다."""
    store = _onboarded(tmp_path)
    outputs = OutputStore()
    blocked = FixtureNode(
        node_id=PROCESS,
        units=episode_units(PROCESS, [1]),
        verdict_value=Verdict(
            character=TerminationCharacter.BLOCKING, satisfied=False, isolated_count=1,
            isolation_denominator=1,
        ),
        outputs=outputs,
    )
    nodes = full_registry(episodes=[1, 2], outputs=outputs, overrides={PROCESS: blocked})

    result = submit_and_run(_fact_apply_deps(store, tmp_path, nodes=nodes), _FACT_APPLY_ARGV, {})

    assert result.status is JobStatus.FAILED
    states = store.stage_states(result.job_id)
    current = next(n for n in stage_sequence() if states[n].status is not StepStatus.DONE)
    assert current == PROCESS


# ── 케이스 2 — 소화 범위 ─────────────────────────────────────────────
def test_fact_apply_digests_only_fold_key_delta_correct_and_leaves_the_rest(tmp_path) -> None:
    store = _onboarded(tmp_path)
    fact = _source_fact()
    view_patch = _other(
        "delta_correct",
        target={"anime_id": _ANIME, "boundary_n": 2, "lang": "en", "block_type": "character-graph"},
        correction={"view_path": "characters.0", "corrected_fields": {"description": "y"}},
    )
    regen = _other(
        "block_regen",
        target={"anime_id": _ANIME, "boundary_n": 9, "lang": "en", "block_type": "character-graph"},
    )
    glossary = _other("glossary_correct", target={"entity_id": "e", "lang": "ko"})
    enrich = _other("enrich_promote", target={"candidate_id": str(uuid.uuid4())})
    mapping = _other("mapping_correct", target={"source": "subs", "entry": "1", "file": "a"})
    for command in (fact, view_patch, regen, glossary, enrich, mapping):
        store.put_command(command)
    seen: list = []
    digester = _recording(seen)
    sink = CollectingAlertSink()

    result = submit_and_run(
        _fact_apply_deps(
            store,
            tmp_path,
            sink=sink,
            digesters={
                t: digester
                for t in ("delta_correct", "block_regen", "glossary_correct", "enrich_promote",
                          "mapping_correct")
            },
        ),
        _FACT_APPLY_ARGV,
        {},
    )

    assert result.exit_code == 0
    assert seen == [fact.command_id]  # 매핑 선행 소화도 없다
    remaining = {c.command_id for c in store.unfulfilled_commands(_ANIME)}
    assert remaining == {c.command_id for c in (view_patch, regen, glossary, enrich, mapping)}
    assert store.get_command(fact.command_id).fulfilled is True
    job = store.get_job(result.job_id)
    assert job.spec.episode_range.is_empty is True
    assert job.spec.episode_range.admitted == ()  # 회차 끌어들이기 없음
    assert not [m for m in sink.markers if m.kind is MarkerKind.COMMAND_EPISODE_ADMITTED]
    assert job.failure_reason is None


# ── 케이스 3 — 진행 회차 불변 ────────────────────────────────────────
def test_fact_apply_success_keeps_progress_and_next_increment_start(tmp_path) -> None:
    store = _onboarded(tmp_path)
    store.put_command(_source_fact())
    before = compute_increment_start(store, _ANIME)

    result = submit_and_run(
        _fact_apply_deps(store, tmp_path, digesters={"delta_correct": _recording([])}),
        _FACT_APPLY_ARGV,
        {},
    )

    job = store.get_job(result.job_id)
    assert job.status is JobStatus.SUCCEEDED
    assert job.job_type is JobType.FACT_APPLY
    assert job.spec.episode_range.is_empty is True
    assert job.effective_range is not None and job.effective_range.is_empty is True
    assert compute_increment_start(store, _ANIME) == before
    assert store.jobs_for_anime(_ANIME)[-1].job_type is JobType.FACT_APPLY


# ── 케이스 4 — 거부 ─────────────────────────────────────────────────
@pytest.mark.parametrize(
    ("extra_argv", "reason"),
    [
        (["--episode-range", "1-2"], "회차 구간"),
        (["--command-scope", str(uuid.UUID(int=7))], "명령 범위"),
    ],
    ids=["episode-range", "command-scope"],
)
def test_fact_apply_rejects_range_and_command_scope(tmp_path, extra_argv, reason) -> None:
    store = _onboarded(tmp_path)

    result = submit_and_run(_fact_apply_deps(store, tmp_path), [*_FACT_APPLY_ARGV, *extra_argv], {})

    job = store.get_job(result.job_id)
    assert result.exit_code != 0
    assert job.status is JobStatus.FAILED and reason in job.failure_reason
    assert store.last_step_update(job.job_id) is None  # 실행 0


def test_fact_apply_rejects_an_anime_without_succeeded_history(tmp_path) -> None:
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(_ANIME))

    result = submit_and_run(_fact_apply_deps(store, tmp_path), _FACT_APPLY_ARGV, {})

    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED and "온보딩 미완" in job.failure_reason


def test_fact_apply_rejects_a_withdrawn_anime(tmp_path) -> None:
    store = _onboarded(tmp_path)
    config = store.onboarding_config(_ANIME)
    from dataclasses import replace

    store.put_onboarding_config(replace(config, withdrawn=True))

    result = submit_and_run(_fact_apply_deps(store, tmp_path), _FACT_APPLY_ARGV, {})

    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED and "철회" in job.failure_reason


def test_fact_apply_rejects_a_profile_that_defers_embedding_after_loading_it(tmp_path) -> None:
    store = _onboarded(tmp_path)
    store.put_command(_source_fact())

    result = submit_and_run(
        _fact_apply_deps(store, tmp_path, review_only=True, defer_embedding=True),
        _FACT_APPLY_ARGV,
        {},
    )

    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED and "임베딩을 미루는" in job.failure_reason
    assert store.last_step_update(job.job_id) is None
    assert store.unfulfilled_commands(_ANIME)  # 소화 0


# ── 케이스 5 — 검수 전용 프로파일 ─────────────────────────────────────
def test_fact_apply_runs_on_a_review_only_profile_with_that_profile(tmp_path) -> None:
    store = _onboarded(tmp_path)
    store.put_command(_source_fact())
    seen_profiles: list = []
    outputs = OutputStore()
    score = FixtureNode(
        node_id=SCORE,
        units=lambda job, config: seen_profiles.append(config.review_only) or [],
        verdict_value=Verdict(TerminationCharacter.ISOLATE_PROCEED, True, 0, 0),
        outputs=outputs,
    )

    result = submit_and_run(
        _fact_apply_deps(
            store,
            tmp_path,
            nodes=full_registry(episodes=[1, 2], outputs=outputs, overrides={SCORE: score}),
            digesters={"delta_correct": _recording([])},
            review_only=True,
        ),
        _FACT_APPLY_ARGV,
        {},
    )

    assert result.exit_code == 0
    assert seen_profiles == [True]  # 채점이 그 프로파일 설정으로 계획됐다
    assert store.get_job(result.job_id).config_snapshot["review_only"] is True


# ── 케이스 7·10 — 차단형 단계 실패 ────────────────────────────────────
@pytest.mark.parametrize("blocked_node", [PROCESS, MATERIALIZE], ids=["embedding", "record"])
def test_fact_apply_blocked_stage_fails_the_job_and_leaves_commands_pending(tmp_path, blocked_node) -> None:
    store = _onboarded(tmp_path)
    commands = [_source_fact("42:character:a"), _source_fact("42:character:b")]
    for command in commands:
        store.put_command(command)
    outputs = OutputStore()
    blocked = FixtureNode(
        node_id=blocked_node,
        units=episode_units(blocked_node, [1]),
        verdict_value=Verdict(TerminationCharacter.BLOCKING, False, 1, 1),
        outputs=outputs,
    )
    nodes = full_registry(episodes=[1, 2], outputs=outputs, overrides={blocked_node: blocked})

    result = submit_and_run(
        _fact_apply_deps(store, tmp_path, nodes=nodes, digesters={"delta_correct": _recording([])}),
        _FACT_APPLY_ARGV,
        {},
    )

    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED
    assert blocked_node in job.failure_reason
    # 완료 표시는 기록 단위 뒤라 둘 다 미완료로 남는다(다시 발주하면 재소화).
    assert {c.command_id for c in store.unfulfilled_commands(_ANIME)} == {c.command_id for c in commands}
    assert store.stage_states(job.job_id)[blocked_node].status is StepStatus.FAILED


# ── 케이스 8 — 부분 소화 실패 ────────────────────────────────────────
def test_fact_apply_partial_digest_failure_applies_the_rest_then_fails_with_the_count(tmp_path) -> None:
    store = _onboarded(tmp_path)
    good = [_source_fact("42:character:a"), _source_fact("42:character:b")]
    bad = _source_fact("42:character:bad")
    for command in (*good, bad):
        store.put_command(command)
    nodes = full_registry(episodes=[1, 2], outputs=OutputStore())

    result = submit_and_run(
        _fact_apply_deps(
            store,
            tmp_path,
            nodes=nodes,
            digesters={"delta_correct": _recording([], outcome=lambda c: c.command_id != bad.command_id)},
        ),
        _FACT_APPLY_ARGV,
        {},
    )

    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED
    assert job.failure_reason == "원천 사실 명령 소화 실패 1건"
    assert all(store.get_command(c.command_id).fulfilled for c in good)
    assert [c.command_id for c in store.unfulfilled_commands(_ANIME)] == [bad.command_id]
    assert store.get_command(bad.command_id).last_digest_failure == "digest_returned_false"
    assert store.get_command(bad.command_id).last_digest_failed_at is not None
    assert nodes[MATERIALIZE].run_calls  # 기록 단위는 돌았다
    assert all(state.status is StepStatus.DONE for state in store.stage_states(job.job_id).values())


def test_fact_apply_digester_exception_counts_as_a_digest_failure(tmp_path) -> None:
    store = _onboarded(tmp_path)
    store.put_command(_source_fact())

    result = submit_and_run(
        _fact_apply_deps(store, tmp_path, digesters={"delta_correct": _recording([], outcome=ValueError())}),
        _FACT_APPLY_ARGV,
        {},
    )

    assert store.get_job(result.job_id).failure_reason == "원천 사실 명령 소화 실패 1건"
    assert store.unfulfilled_commands(_ANIME)[0].last_digest_failure == "ValueError"


# ── 케이스 9 — 실패 건수 범위 ────────────────────────────────────────
def _ctx(store: InMemoryJobStore, *, job_type: JobType = JobType.FACT_APPLY):
    spec = make_spec(job_type=job_type, anime_id=_ANIME)
    return NodeContext(
        job=spec,
        config=config_snapshot(),
        observer=RunObserver.for_job(spec.job_id, CollectingAlertSink()),
    )


def test_digest_failure_count_excludes_aborts_unregistered_and_cancel_refusals() -> None:
    store = InMemoryJobStore()
    unregistered = _other("glossary_correct")
    canceled = _source_fact("42:character:canceled")
    store.put_command(unregistered)
    store.put_command(canceled)
    ctx = _ctx(store)
    failed: list = []

    def _cancel_then_digest(command: ReviewCommand, _ctx: NodeContext) -> bool:
        from dataclasses import replace

        store.put_command(replace(store.get_command(command.command_id), canceled=True))
        return True

    digest_commands(
        store,
        ctx,
        {"delta_correct": _cancel_then_digest},
        ctx.observer,
        MutableClock()(),
        scope=None,
        failed=failed,
    )

    assert failed == []  # 미등록 소화기·취소된 명령의 마킹 거부는 소화 실패가 아니다


def test_digest_failure_count_excludes_commands_left_by_a_live_abort() -> None:
    store = InMemoryJobStore()
    store.put_command(_source_fact())
    ctx = _ctx(store)
    failed: list = []

    digest_commands(
        store,
        ctx,
        {"delta_correct": _recording([], outcome=False)},
        ctx.observer,
        MutableClock()(),
        scope=None,
        live=lambda: ABORT_CANCELED,
        failed=failed,
    )

    assert failed == []


def test_digest_select_leaves_unselected_commands_untouched() -> None:
    store = InMemoryJobStore()
    picked, skipped = _source_fact(), _other("delta_correct", correction={"view_path": ""})
    store.put_command(picked)
    store.put_command(skipped)
    ctx = _ctx(store)
    seen: list = []
    failed: list = []

    digest_commands(
        store,
        ctx,
        {"delta_correct": _recording(seen, outcome=False)},
        ctx.observer,
        MutableClock()(),
        scope=None,
        failed=failed,
        select=lambda c: "fold_key" in (c.correction or {}),
    )

    assert seen == [picked.command_id]
    assert failed == [picked.command_id]


def test_fact_apply_never_runs_the_mapping_pre_digest(tmp_path) -> None:
    """건너뛰는 매핑 검증 단계 앞의 선행 소화가 돌면 확정이 검증 없이 닫힌다."""
    store = _onboarded(tmp_path)
    mapping = _other("mapping_correct", target={"source": "subs", "entry": "1", "file": "a"})
    store.put_command(mapping)

    result = submit_and_run(
        _fact_apply_deps(store, tmp_path, digesters={"mapping_correct": _recording([])}),
        _FACT_APPLY_ARGV,
        {},
    )

    assert result.exit_code == 0
    assert store.get_command(mapping.command_id).fulfilled is False
    assert store.get_step(result.job_id, MAPPING_VALIDATE, STAGE_VERDICT_UNIT_KEY).verdict_json == {
        "skipped_by_job_type": "fact_apply"
    }
    assert store.get_step(result.job_id, COLLECT, STAGE_VERDICT_UNIT_KEY) is not None


def test_fact_apply_with_zero_pending_commands_still_runs_its_stages(tmp_path) -> None:
    store = _onboarded(tmp_path)
    nodes = full_registry(episodes=[1, 2], outputs=OutputStore())

    result = submit_and_run(_fact_apply_deps(store, tmp_path, nodes=nodes), _FACT_APPLY_ARGV, {})

    assert result.exit_code == 0
    assert nodes[MATERIALIZE].run_calls


def test_fact_apply_is_rejected_while_another_job_of_the_anime_is_running(tmp_path) -> None:
    from tests.support.builders import place_running_job

    store = _onboarded(tmp_path)
    place_running_job(
        store,
        make_spec(job_id=uuid.UUID(int=77), job_type=JobType.INCREMENTAL, anime_id=_ANIME),
        MutableClock(),
    )

    result = submit_and_run(_fact_apply_deps(store, tmp_path), _FACT_APPLY_ARGV, {})

    assert result.status is JobStatus.FAILED
    assert store.last_step_update(result.job_id) is None
