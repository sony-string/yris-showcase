"""케이스 2·3·4·5·7·24·25·27 — 잡 제출·검증·동시성·전이 가드·멱등 재개.

대상: `orchestration.lifecycle.submit_and_run` + 잡 상태 전이 가드. 실패 기록 형태(anime_id
유효성)·거부 채널·재개를 결정적으로 단정한다.
"""

from __future__ import annotations

from dataclasses import replace

import pytest
from observability.trace import CollectingAlertSink, MarkerKind
from orchestration.dag import COLLECT
from orchestration.job import JobRecord, JobStatus
from orchestration.lifecycle import submit_and_run
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import (
    MutableClock,
    OutputStore,
    full_registry,
    make_deps,
    make_spec,
    onboarding_config,
    place_running_job,
    seed_completed_unit,
    seq_id_gen,
    write_config,
)


def _deps(store, tmp_path, *, clock=None, sink=None, nodes=None, id_gen=None):
    return make_deps(
        store,
        write_config(tmp_path),
        nodes=nodes if nodes is not None else full_registry(episodes=[1, 2], outputs=OutputStore()),
        alert_sink=sink or CollectingAlertSink(),
        clock=clock or MutableClock(),
        id_gen=id_gen or seq_id_gen(),
    )


def test_valid_anime_with_invalid_episode_range_records_failed_row_without_running(tmp_path) -> None:
    # 케이스 2 — 필수 파라미터 위반(유효 anime_id, episode_range 역순) → failed 행+사유, 실행 0.
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    result = submit_and_run(
        _deps(store, tmp_path),
        ["--job-type", "onboarding", "--anime-id", "42", "--episode-range", "5-3"],
        {},
    )
    assert result.exit_code != 0
    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED
    assert job.failure_reason is not None
    assert store.last_step_update(job.job_id) is None  # 실행 0 — step 기록 없음


@pytest.mark.parametrize(
    "argv",
    [
        pytest.param(["--anime-id", "42"], id="job-type-missing"),
        pytest.param(["--job-type", "bogus", "--anime-id", "42"], id="job-type-invalid"),
    ],
)
def test_valid_anime_with_missing_or_invalid_job_type_records_failed_row_with_null_job_type(
    tmp_path, argv
) -> None:
    # 케이스 2(job_type 축) — 유효 anime_id + job_type 누락/무효 → failed 행(job_type NULL) 기록,
    # 실행 0(케이스 18 "job_type 누락(유효 anime_id) = failed 행"). 이전엔 행 없이 경보만이라
    # v_job_status에서 제출 실패가 사라졌던 버그를 노출·회귀 방지한다.
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    result = submit_and_run(_deps(store, tmp_path), argv, {})
    assert result.exit_code != 0
    job = store.get_job(result.job_id)
    assert job is not None  # 행 없이 사라지지 않는다
    assert job.status is JobStatus.FAILED
    assert job.anime_id == 42
    assert job.job_type is None  # job_type 미상 → NULL 기록
    assert job.failure_reason is not None
    assert store.last_step_update(job.job_id) is None  # 실행 0


def test_invalid_anime_id_records_no_row_and_alerts_with_nonzero_exit(tmp_path) -> None:
    # 케이스 3 — anime_id 무효(비정수) → 행 없음, 관측 경보 + 비0 종료.
    store = InMemoryJobStore()
    sink = CollectingAlertSink()
    result = submit_and_run(
        _deps(store, tmp_path, sink=sink),
        ["--job-type", "onboarding", "--anime-id", "not-a-number"],
        {},
    )
    assert result.exit_code != 0
    assert result.status is None
    assert result.job_id is None
    assert store.jobs_for_anime(42) == []  # 행 없음
    assert [m.kind for m in sink.markers] == [MarkerKind.EMPTY_RUN_REJECTED]


def test_incremental_on_unonboarded_anime_is_rejected_with_failed_row(tmp_path) -> None:
    # 케이스 4 — 증분인데 미온보딩(config 부재) → 거부(failed 행 — "온보딩 안 된 작품").
    store = InMemoryJobStore()  # onboarding_config 미주입
    result = submit_and_run(
        _deps(store, tmp_path),
        ["--job-type", "incremental", "--anime-id", "42"],
        {},
    )
    assert result.exit_code != 0
    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED
    assert "온보딩 안 된" in job.failure_reason


@pytest.mark.parametrize("job_type", ["onboarding", "incremental"], ids=["onboarding", "incremental"])
def test_job_on_a_withdrawn_anime_is_rejected_with_its_own_reason(tmp_path, job_type: str) -> None:
    """철회는 결손과 다른 사유로 끊는다 — 뭉뚱그리면 설정을 채워 주는 순간 철회가 조용히 풀린다."""
    store = InMemoryJobStore()
    store.put_onboarding_config(replace(onboarding_config(42), withdrawn=True))
    result = submit_and_run(
        _deps(store, tmp_path),
        ["--job-type", job_type, "--anime-id", "42"],
        {},
    )
    assert result.exit_code != 0
    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED
    assert "철회" in job.failure_reason
    assert store.last_step_update(job.job_id) is None  # 실행 0 — 빈 실행 금지


def test_a_reregistered_anime_runs_again(tmp_path) -> None:
    """철회는 표시라 재등록이 곧 복원이다 — 별도 해제 절차 없이 다음 잡이 그대로 돈다."""
    store = InMemoryJobStore()
    store.put_onboarding_config(replace(onboarding_config(42), withdrawn=True))
    store.put_onboarding_config(onboarding_config(42))  # 재등록(전체 덮어쓰기)

    result = submit_and_run(
        _deps(store, tmp_path),
        ["--job-type", "onboarding", "--anime-id", "42", "--episode-range", "1-2"],
        {},
    )

    assert result.exit_code == 0


def test_submit_rejected_when_living_running_job_exists(tmp_path) -> None:
    # 케이스 5 — 활성 잡 중복(living running 존재) → 명시 거부(부분 유니크), 거부 기록.
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    clock = MutableClock()
    place_running_job(store, make_spec(job_id=_uuid(1)), clock)  # 방금 시작 = living
    result = submit_and_run(
        _deps(store, tmp_path, clock=clock, id_gen=seq_id_gen(start=100)),
        ["--job-type", "onboarding", "--anime-id", "42"],
        {},
    )
    assert result.exit_code != 0
    assert store.get_job(result.job_id).status is JobStatus.FAILED
    assert "활성 잡" in store.get_job(result.job_id).failure_reason
    assert store.get_job(_uuid(1)).status is JobStatus.RUNNING  # 기존 잡 유지(치유 미발동)


def test_long_running_job_with_recent_heartbeat_is_not_misjudged_stale(tmp_path) -> None:
    # 케이스 7 — 갱신 지속 running(오래된 started_at + 최근 step heartbeat) → 거부 유지·치유 미발동.
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    clock = MutableClock()
    place_running_job(store, make_spec(job_id=_uuid(1)), clock)  # started_at = epoch
    clock.advance(5000)  # started_at은 이제 stale해 보이지만…
    store.upsert_step(  # …최근 step heartbeat(기준시각 = max(step, started))
        job_id=_uuid(1), anime_id=42, node=COLLECT, unit_key="collect:episode:n=1",
        status=_done(), at=clock(),
    )
    clock.advance(100)
    sink = CollectingAlertSink()
    result = submit_and_run(
        _deps(store, tmp_path, clock=clock, sink=sink, id_gen=seq_id_gen(start=100)),
        ["--job-type", "onboarding", "--anime-id", "42"],
        {},
    )
    assert result.exit_code != 0  # 거부 유지
    assert store.get_job(_uuid(1)).status is JobStatus.RUNNING  # 치유 미발동
    assert [m for m in sink.markers if m.kind is MarkerKind.STALE_HEAL] == []


@pytest.mark.parametrize(
    ("frm", "to"),
    [
        pytest.param(JobStatus.SUCCEEDED, JobStatus.RUNNING, id="succeeded-to-running"),
        pytest.param(JobStatus.FAILED, JobStatus.RUNNING, id="failed-to-running"),
        pytest.param(JobStatus.CANCELED, JobStatus.SUCCEEDED, id="canceled-to-succeeded"),
        pytest.param(JobStatus.SUCCEEDED, JobStatus.FAILED, id="succeeded-to-failed"),
    ],
)
def test_illegal_job_transition_is_rejected_by_guard(frm, to) -> None:
    # 케이스 24 — 불법 전이(succeeded→running 등)는 전이 가드가 0행 거부.
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(job_id=_uuid(1))
    store.create_queued(JobRecord(spec=spec, status=frm, created_at=clock(), updated_at=clock()))
    ok = store.transition_job(spec.job_id, expected=frm, to=to, at=clock())
    assert ok is False
    assert store.get_job(spec.job_id).status is frm  # 상태 불변


def test_onboarding_resubmit_with_config_resumes_instead_of_rejecting(tmp_path) -> None:
    # 케이스 25 — config 기존 + onboarding 재제출 → 거부 아닌 재개(완료 단위 스킵).
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    outputs = OutputStore()
    nodes = full_registry(episodes=[1, 2], outputs=outputs)
    # 과거 잡이 collect 단위를 완료했고 산출물이 존재(2단 검증 통과 → 스킵 대상).
    for n in (1, 2):
        key = f"collect:episode:n={n}"
        seed_completed_unit(store, job_id=_uuid(9), anime_id=42, node=COLLECT, key=key)
        outputs.write(COLLECT, key)
    result = submit_and_run(
        _deps(store, tmp_path, nodes=nodes, id_gen=seq_id_gen(start=100)),
        ["--job-type", "onboarding", "--anime-id", "42"],
        {},
    )
    assert result.status is JobStatus.SUCCEEDED  # 거부 아닌 재개
    assert nodes[COLLECT].run_calls == []  # 완료 단위 스킵(LLM 재지출 0)


@pytest.mark.parametrize(
    "config",
    [
        pytest.param(None, id="config-absent"),
        pytest.param("incomplete", id="config-incomplete"),
    ],
)
def test_onboarding_rejects_when_config_missing_or_incomplete(tmp_path, config) -> None:
    # 케이스 27 — onboarding + config 부재/필수 재료 결손 → 명시 거부(failed 행+사유)·실행 0.
    store = InMemoryJobStore()
    if config == "incomplete":
        store.put_onboarding_config(onboarding_config(42, complete=False))
    result = submit_and_run(
        _deps(store, tmp_path),
        ["--job-type", "onboarding", "--anime-id", "42"],
        {},
    )
    assert result.exit_code != 0
    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED
    assert "config 결손" in job.failure_reason
    assert store.last_step_update(job.job_id) is None  # 실행 0


def _uuid(n):
    import uuid

    return uuid.UUID(int=n)


def _done():
    from orchestration.store import StepStatus

    return StepStatus.DONE


def test_run_trace_channel_is_set_to_the_job_trace(tmp_path) -> None:
    """런 트레이스 채널 = 잡 행 trace_id — 관측 export가 같은 id로 트레이스를 만든다(어드민 딥링크 전제)."""
    from observability.trace import current_run_trace, set_current_run_trace, trace_id_for

    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    set_current_run_trace(None)
    try:
        result = submit_and_run(
            _deps(store, tmp_path),
            ["--job-type", "onboarding", "--anime-id", "42", "--episode-range", "1-2"],
            {},
        )
        assert result.exit_code == 0
        assert current_run_trace() == trace_id_for(result.job_id)
    finally:
        set_current_run_trace(None)


# ── 조립된 실행에서만 터지는 결함의 착지 ────────────────────────────────
def test_an_exception_escaping_the_runner_lands_the_job_as_failed(tmp_path) -> None:
    """러너를 빠져나온 예외가 잡을 running에 남기면 「작품당 활성 잡 1」이 그 작품을 통째로 멈춘다.

    조립 결손은 레지스트리가 지연이라 러너 **안에서** 처음 터진다 — 이 자리가 그 계열의 착지점이다.
    """

    class _Exploding(dict):
        def __getitem__(self, key):
            raise RuntimeError("조립 결손")

    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    result = submit_and_run(
        _deps(store, tmp_path, nodes=_Exploding()),
        ["--job-type", "onboarding", "--anime-id", "42", "--episode-range", "1-2"],
        {},
    )
    assert result.exit_code != 0
    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED  # running 고착이 아니다.
    assert job.failure_reason is not None
    # 원문 비저장 — 예외 메시지가 아니라 예외 타입명만 남는다.
    assert job.failure_reason.startswith("실행 중단: ")
    assert "조립 결손" not in job.failure_reason


def test_a_job_whose_work_axis_disagrees_with_the_assembly_env_is_rejected(tmp_path) -> None:
    """잡의 작품과 조립이 읽는 작품이 갈리면 다른 작품의 등록 설정으로 돈다 — 시작 전에 끊는다."""
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    result = submit_and_run(
        _deps(store, tmp_path),
        ["--job-type", "onboarding", "--anime-id", "42", "--episode-range", "1-2"],
        {"YRIS_ANIME_ID": "99"},
    )
    assert result.exit_code != 0
    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED
    assert "작품 축 불일치" in (job.failure_reason or "")
    assert store.last_step_update(job.job_id) is None  # 실행 0


def test_the_same_work_axis_on_both_channels_runs_normally(tmp_path) -> None:
    """같은 값이면 통과한다 — env 폴백은 정상 호출 형태다(argv 우선은 그대로)."""
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    result = submit_and_run(
        _deps(store, tmp_path),
        ["--job-type", "onboarding", "--anime-id", "42", "--episode-range", "1-2"],
        {"YRIS_ANIME_ID": "42"},
    )
    assert store.get_job(result.job_id).status is JobStatus.SUCCEEDED


def test_an_exception_during_runner_construction_lands_the_job_as_failed(
    tmp_path, monkeypatch
) -> None:
    """생성자에서 터진 조립 결손도 같은 착지점이다 — running 고착 금지.

    실측 사고의 회귀 고정: 지연 조립 매핑이 DagRunner 생성 시점에 점화돼(진리값 검사)
    try 밖에서 죽었고, 잡 행이 running에 고착된 채 「작품당 활성 잡 1」이 그 작품의
    후속 발주를 stale 창 내내 거부했다.
    """

    class _DetonatingRunner:
        def __init__(self, **_kwargs):
            raise RuntimeError("조립 결손")

    import orchestration.lifecycle as lifecycle_mod

    monkeypatch.setattr(lifecycle_mod, "DagRunner", _DetonatingRunner)
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    result = submit_and_run(
        _deps(store, tmp_path),
        ["--job-type", "onboarding", "--anime-id", "42", "--episode-range", "1-2"],
        {},
    )
    assert result.exit_code != 0
    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED  # running 고착이 아니다.
    assert job.failure_reason is not None and job.failure_reason.startswith("실행 중단: ")
    assert "조립 결손" not in job.failure_reason  # 원문 비저장 — 타입명만


# ── 검수 전용 프로파일(OpenAI 대체) — 이미 만든 회차만 ─────────────────────
def _onboarded_through_two(tmp_path):
    """기본 프로파일로 1~2화 온보딩을 끝낸 저장소 — 검수 전용 잡의 「이미 만든 회차」 기준."""
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    done = submit_and_run(
        _deps(store, tmp_path / "base"),
        ["--job-type", "onboarding", "--anime-id", "42", "--episode-range", "1-2"],
        {},
    )
    assert done.exit_code == 0
    return store


def _review_only_deps(store, tmp_path):
    (tmp_path / "review").mkdir(exist_ok=True)
    return make_deps(
        store,
        write_config(tmp_path / "review", review_only=True),
        nodes=full_registry(episodes=[1, 2], outputs=OutputStore()),
        alert_sink=CollectingAlertSink(),
        clock=MutableClock(),
        id_gen=seq_id_gen(start=500),
    )


@pytest.mark.parametrize(
    ("argv", "reason"),
    [
        (["--job-type", "onboarding", "--anime-id", "42", "--episode-range", "1-2"], "온보딩"),
        (["--job-type", "incremental", "--anime-id", "42", "--episode-range", "1-3"], "넘는다"),
    ],
    ids=["onboarding", "incremental-new-episode"],
)
def test_review_only_profile_new_work_job_is_rejected_with_failed_row(tmp_path, argv, reason) -> None:
    (tmp_path / "base").mkdir()
    store = _onboarded_through_two(tmp_path)

    result = submit_and_run(_review_only_deps(store, tmp_path), argv, {})

    assert result.exit_code != 0
    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED
    assert "검수 전용" in job.failure_reason and reason in job.failure_reason
    assert store.last_step_update(job.job_id) is None  # 실행 0


def test_review_only_profile_reflection_over_made_episodes_runs(tmp_path) -> None:
    """어드민 반영 실행(1~진행 회차 명시)은 검수 전용 프로파일에서도 그대로 돈다."""
    (tmp_path / "base").mkdir()
    store = _onboarded_through_two(tmp_path)

    result = submit_and_run(
        _review_only_deps(store, tmp_path),
        ["--job-type", "incremental", "--anime-id", "42", "--episode-range", "1-2"],
        {},
    )

    assert result.exit_code == 0
    assert store.get_job(result.job_id).config_snapshot["review_only"] is True


def test_review_only_profile_open_range_incremental_runs_as_command_only(tmp_path) -> None:
    """구간을 생략한 증분(어드민이 명령만 골라 띄우는 모양)은 거부하지 않고 명령 소화 전용으로 돈다."""
    (tmp_path / "base").mkdir()
    store = _onboarded_through_two(tmp_path)

    result = submit_and_run(
        _review_only_deps(store, tmp_path), ["--job-type", "incremental", "--anime-id", "42"], {}
    )

    assert result.exit_code == 0
    # 실제 노드는 이 구간의 covers로 계획을 거른다 — 공집합이면 새 회차 0, 명령이 끌어온 회차만 돈다.
    assert store.get_job(result.job_id).spec.episode_range.is_empty is True
