"""케이스 35 — 증분 잡 실행 모드: due 링크 재검증 진입 채널.

"매 실행마다 그 작품의 due 링크 재검증을 실행 모드로 포함한다 — 별도 파라미터 채널 없음, 신규 회차
0·명령 0 잡(운영 스케줄 제출분)도 빈 잡이 아니다"의 배선 검증이다. 실행 모드 **내용**은 소유
슬라이스가 구현하므로 여기서는 픽스처 작업으로 디스패치 계약만 고정한다:

  - 증분 잡에서만 실행 · 명령 소화 **뒤** · 잡 유효성(fencing·취소) 확인 뒤
  - 예외는 러너를 관통하지 않는다(그 작업만 미실행 + 관측 마커 — 외부 API 사정이 잡을 죽이지 않는다)
"""

from __future__ import annotations

import uuid

from observability.trace import CollectingAlertSink, MarkerKind
from orchestration.job import EpisodeRange, JobRecord, JobStatus, JobType
from orchestration.lifecycle import submit_and_run
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import (
    MutableClock,
    OutputStore,
    full_registry,
    make_deps,
    make_spec,
    onboarding_config,
    review_command,
    seq_id_gen,
    write_config,
)

ANIME = 42
RUN_MODE = "song_link_revalidate"


def _seed_onboarded(store: InMemoryJobStore) -> None:
    store.put_onboarding_config(onboarding_config(ANIME))
    spec = make_spec(job_id=uuid.UUID(int=5), job_type=JobType.INCREMENTAL, anime_id=ANIME)
    now = MutableClock()()
    store.create_queued(
        JobRecord(
            spec=spec,
            status=JobStatus.SUCCEEDED,
            created_at=now,
            updated_at=now,
            effective_range=EpisodeRange(1, 120),
        )
    )


def _run(tmp_path, *, job_type: str, run_modes, digesters=None, sink=None, store=None):
    store = store or InMemoryJobStore()
    if store.onboarding_config(ANIME) is None:
        _seed_onboarded(store)
    nodes = full_registry(episodes=[], outputs=OutputStore())
    deps = make_deps(
        store,
        write_config(tmp_path),
        nodes=nodes,
        digesters=digesters or {},
        run_modes=run_modes,
        alert_sink=sink,
        clock=MutableClock(),
        id_gen=seq_id_gen(start=100),
    )
    return store, submit_and_run(deps, ["--job-type", job_type, "--anime-id", str(ANIME)], {})


def test_schedule_only_incremental_job_still_runs_the_revalidation_mode(tmp_path) -> None:
    """케이스 35 — 신규 회차 0·명령 0 잡도 빈 잡이 아니다(due 재검증이 그 잡의 실체다)."""
    seen: list[int] = []
    _store, result = _run(
        tmp_path, job_type="incremental", run_modes={RUN_MODE: lambda ctx: seen.append(ctx.job.anime_id)}
    )
    assert result.status is JobStatus.SUCCEEDED
    assert seen == [ANIME]  # 작품 스코프가 실행 모드에 전달된다
    assert result.run.run_modes == [RUN_MODE]


def test_onboarding_job_does_not_enter_the_revalidation_mode(tmp_path) -> None:
    """실행 모드는 증분 잡의 것이다(온보딩은 수집 대상 자체가 아직 없다)."""
    seen: list[int] = []
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(ANIME))
    _store, result = _run(
        tmp_path,
        job_type="onboarding",
        run_modes={RUN_MODE: lambda ctx: seen.append(ctx.job.anime_id)},
        store=store,
    )
    assert result.status is JobStatus.SUCCEEDED
    assert seen == []
    assert result.run.run_modes == []


def test_run_mode_executes_after_command_digestion(tmp_path) -> None:
    """수기 입력·승인 명령이 만든 링크(검증 이력 없음 = due)가 같은 잡에서 생존 확인을 받는다."""
    order: list[str] = []
    store = InMemoryJobStore()
    _seed_onboarded(store)
    store.put_command(review_command(ANIME, "song_link_confirm", target={"link_id": "x"}))

    def _digest(command, _ctx) -> bool:
        order.append(f"digest:{command.command_type}")
        return True

    _store, result = _run(
        tmp_path,
        job_type="incremental",
        run_modes={RUN_MODE: lambda _ctx: order.append("run_mode")},
        digesters={"song_link_confirm": _digest},
        store=store,
    )
    assert result.status is JobStatus.SUCCEEDED
    assert order == ["digest:song_link_confirm", "run_mode"]


def test_failing_run_mode_is_nonblocking_and_leaves_a_marker(tmp_path) -> None:
    """외부 API 실패가 잡을 죽이면 재검증이 곧 가용성 리스크가 된다 — 격리-진행 + 관측 마커."""
    sink = CollectingAlertSink()

    def _boom(_ctx):
        raise RuntimeError("youtube down")

    _store, result = _run(
        tmp_path, job_type="incremental", run_modes={RUN_MODE: _boom}, sink=sink
    )
    assert result.status is JobStatus.SUCCEEDED
    assert result.run.run_modes == []
    details = [m.detail for m in sink.of_kind(MarkerKind.ISOLATION)]
    assert any("실행 모드 예외(비차단): RuntimeError" in detail for detail in details)


def test_canceled_job_skips_the_run_mode(tmp_path) -> None:
    """취소된 잡이 외부 API를 두드리지 않는다 — 명령 소화와 같은 경계 규율."""
    from orchestration.runner import CancellationToken

    seen: list[int] = []
    store = InMemoryJobStore()
    _seed_onboarded(store)
    token = CancellationToken()

    def _digest(_command, _ctx) -> bool:
        token.cancel()  # 소화 도중 SIGTERM 도착
        return True

    store.put_command(review_command(ANIME, "block_regen"))
    nodes = full_registry(episodes=[], outputs=OutputStore())
    deps = make_deps(
        store,
        write_config(tmp_path),
        nodes=nodes,
        digesters={"block_regen": _digest},
        run_modes={RUN_MODE: lambda ctx: seen.append(ctx.job.anime_id)},
        clock=MutableClock(),
        id_gen=seq_id_gen(start=100),
    )
    result = submit_and_run(
        deps, ["--job-type", "incremental", "--anime-id", str(ANIME)], {}, cancel_token=token
    )
    assert result.status is JobStatus.CANCELED
    assert seen == []


def test_unwired_run_modes_leave_the_incremental_path_unchanged(tmp_path) -> None:
    """실행 모드 미배선(빈 매핑) = 종전 동작 — 링크 트랙이 없어도 증분 잡은 그대로 돈다."""
    _store, result = _run(tmp_path, job_type="incremental", run_modes={})
    assert result.status is JobStatus.SUCCEEDED
    assert result.run.run_modes == []
