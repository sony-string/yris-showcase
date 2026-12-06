"""잡 라이프사이클 — 파싱·검증·구성 → 동시성·생존성 → DAG 실행 → 종료 마킹.

CLI 단일 엔트리의 실행부. 흐름:
  1. 파라미터 파싱·형식 검증(params).
  2. 의미 검증(자기 DB 근거): 온보딩 config 존재·필수 재료 / 증분 시작점 산출·온보딩 미완 거부.
  3. 잡 설정 로드(활성 프로파일 — 코드 기본값 금지, 결손 거부).
  4. `pipeline_job`(queued) 구성.
  5. 동시성·생존성: 고아 queued·stale running 자기 치유 + 새 잡 running 전환(단일 트랜잭션·
     작품당 활성 잡 1 부분 유니크). living running이면 명시 거부.
  6. DAG 러너 실행(fencing·취소·종료 조건 집행).

실패 기록 형태: anime_id 유효 → `pipeline_job` failed 행+사유 / anime_id 무효·누락 →
행 없이 관측 경보+비0 종료. 종료 코드: 0 = succeeded·canceled / 비0 = failed·거부·검증 실패.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import timedelta
from typing import TYPE_CHECKING
from uuid import UUID

from observability.trace import MarkerKind, RunObserver, set_current_run_trace, trace_id_for

from orchestration.block_prereq import unwired_blocks
from orchestration.config import load_active_profile
from orchestration.errors import JobRejected, ParameterInvalid
from orchestration.increment import compute_increment_start
from orchestration.job import EpisodeRange, JobRecord, JobSpec, JobStatus, JobType
from orchestration.params import ANIME_ID_ENV, parse_request
from orchestration.runner import DagRunner, RunOutcome

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping, Sequence
    from datetime import datetime
    from pathlib import Path

    from observability.trace import AlertSink

    from orchestration.config import JobConfigSnapshot
    from orchestration.increment import CommandDigester, RunModeTask
    from orchestration.nodes import Node
    from orchestration.params import ParsedRequest
    from orchestration.runner import CancellationToken
    from orchestration.store import JobStore, OnboardingConfig


@dataclass(frozen=True)
class OrchestrationDeps:
    """러너 조립 의존 — 저장소·노드·소화기·실행 모드·경보 sink·시계·id 발급·config 위치."""

    store: JobStore
    nodes: Mapping[str, Node]
    digesters: Mapping[str, CommandDigester]
    alert_sink: AlertSink
    clock: Callable[[], datetime]
    id_gen: Callable[[], UUID]
    config_path: str | Path
    profile: str
    # 증분 잡 실행 모드(due 링크 재검증). 소화기와 같은 주입 관계로,
    # 미배선이면 빈 매핑이다(실행 모드 없음 = 증분 잡이 명령 소화·노드만 도는 종전 동작).
    run_modes: Mapping[str, RunModeTask] = field(default_factory=dict)


@dataclass
class ExitOutcome:
    """제출·실행 결과. `exit_code`가 CLI 종료 코드."""

    exit_code: int  # 0 = succeeded·canceled / 비0 = failed·거부·검증 실패
    status: JobStatus | None = None  # None = 행 없음(anime_id 무효)
    job_id: UUID | None = None
    reason: str | None = None
    run: RunOutcome | None = None
    healed_job_ids: list[UUID] = field(default_factory=list)


def submit_and_run(
    deps: OrchestrationDeps,
    argv: Sequence[str],
    env: Mapping[str, str],
    *,
    cancel_token: CancellationToken | None = None,
) -> ExitOutcome:
    """단일 엔트리 실행부 — 제출부터 종료 마킹까지."""
    # 1. 파라미터 파싱·형식 검증.
    try:
        request = parse_request(argv, env)
    except ParameterInvalid as exc:
        return _handle_param_invalid(deps, exc)

    # 2~3. 의미 검증 + config 로드(둘 다 valid anime_id 전제 → 실패 시 failed 행).
    try:
        _reject_anime_id_split(request, env)
        resolved_range = _resolve_range(deps, request)
        config = load_active_profile(deps.config_path, deps.profile)
        resolved_range = _review_scope(deps, request, config, resolved_range)
        _reject_fact_apply_deferring_embedding(request, config)
    except JobRejected as exc:
        return _record_failed(
            deps,
            request.job_type,
            request.anime_id,
            request.episode_range,
            exc.reason,
            requested_by=request.requested_by,
        )

    # 4. queued 행 구성.
    now = deps.clock()
    job_id = deps.id_gen()
    spec = JobSpec(
        job_id=job_id,
        job_type=request.job_type,
        anime_id=request.anime_id,
        episode_range=resolved_range,
        source_toggles=_effective_toggles(deps, request),
        command_scope=request.command_scope,
        requested_by=request.requested_by,
    )
    deps.store.create_queued(
        JobRecord(spec=spec, status=JobStatus.QUEUED, created_at=now, updated_at=now)
    )

    # 5. 동시성·생존성 — 자기 치유 + running 전환(단일 트랜잭션·부분 유니크).
    trace_id = trace_id_for(job_id)
    # 런 트레이스 채널 세팅 — 관측 export가 같은 id로 트레이스를 만든다(잡 행 trace_id와 1:1,
    # 어드민 딥링크의 전제). 프로세스당 잡 1 전제의 브리지(observability.trace 주석 참조).
    set_current_run_trace(trace_id)
    stale_before = deps.clock() - timedelta(seconds=config.stale_seconds)
    start = deps.store.start_running(
        job_id,
        anime_id=request.anime_id,
        stale_before=stale_before,
        at=deps.clock(),
        trace_id=trace_id,
        config_snapshot=config.as_snapshot(),
    )
    observer = RunObserver(trace_id=trace_id, sink=deps.alert_sink)
    for healed in start.healed_job_ids:
        observer.mark(
            MarkerKind.STALE_HEAL, subject=str(healed), detail="stale/고아 잡 자기 치유 → failed"
        )
    if not start.started:
        # living running 존재 — 명시 거부(거부 기록: failed 행 + 사유).
        deps.store.transition_job(
            job_id,
            expected=JobStatus.QUEUED,
            to=JobStatus.FAILED,
            at=deps.clock(),
            failure_reason=start.reject_reason,
            finished=True,
        )
        return ExitOutcome(
            exit_code=1,
            status=JobStatus.FAILED,
            job_id=job_id,
            reason=start.reject_reason,
            healed_job_ids=list(start.healed_job_ids),
        )

    # 6. DAG 러너 실행 — **생성자부터** try 안이다: 지연 레지스트리는 매핑을 건드리는 순간
    # 점화될 수 있어, 생성을 밖에 두면 조립 결손이 착지점을 비껴가 잡 행을 running에 고착시킨다.
    try:
        runner = DagRunner(
            store=deps.store,
            nodes=deps.nodes,
            digesters=deps.digesters,
            clock=deps.clock,
            run_modes=deps.run_modes,
        )
        # 미배선 축 경보는 **조립 점화 뒤**여야 한다 — 지연 레지스트리라 잡 시작 시점의
        # production.HANDLES는 항상 None이고, 그때 읽으면 마커가 영구 침묵한다(반증 확인).
        # 점화 예외는 러너 경계 착지점(아래 except)이 받도록 try 안에서 부른다.
        _mark_unwired_axes(observer, deps.nodes)
        outcome = runner.run(spec, config, observer, cancel_token)
    except Exception as exc:
        # 러너를 빠져나온 예외는 **잡 행을 running에 고착**시킨다. 그러면 「작품당 활성 잡 1」이
        # 그 작품의 후속 제출을 stale 창(수십 분) 동안 전부 거부해, 한 번의 조립 결손이 그 작품의
        # 운영을 통째로 멈춘다. 조립 결손(env·등록 설정 결손)은 지연 레지스트리 탓에 러너 경계에서
        # 처음 터지므로 이 자리가 그 계열의 유일한 착지점이다.
        # 원문 비저장 — 예외 메시지에 원문이 실릴 수 있어 타입명만 남긴다(단위 실패 기록과 같은 규율).
        reason = f"실행 중단: {type(exc).__name__}"
        observer.mark(MarkerKind.NODE_EXCEPTION, subject="run", detail=reason)
        deps.store.transition_job(
            job_id,
            expected=JobStatus.RUNNING,
            to=JobStatus.FAILED,
            at=deps.clock(),
            failure_reason=reason,
            finished=True,
        )
        return ExitOutcome(
            exit_code=1,
            status=JobStatus.FAILED,
            job_id=job_id,
            reason=reason,
            healed_job_ids=list(start.healed_job_ids),
        )
    exit_code = 0 if outcome.final_status in (JobStatus.SUCCEEDED, JobStatus.CANCELED) else 1
    return ExitOutcome(
        exit_code=exit_code,
        status=outcome.final_status,
        job_id=job_id,
        reason=outcome.reason,
        run=outcome,
        healed_job_ids=list(start.healed_job_ids),
    )


def _effective_toggles(deps: OrchestrationDeps, request: ParsedRequest) -> dict[str, bool]:
    """소스 토글 = 작품 `onboarding_config` **스냅샷**(잡 단위 덮어쓰기 폐지 — 등록 설정이 정본).

    RunTask 덮어쓰기 축은 파라미터 층이 명시 거부한다(`params._parse_source_toggles`) — 조립은
    등록 설정을 직접 읽는데 덮어쓰기는 노드 런타임에만 닿아, 같은 토글이 두 자리에서 다른 값을
    보게 되는 축이었다(이미지 스토어 선택 가드 우회).

    잡 구성 시점에 한 번 접어 `JobSpec.source_toggles`에 굳힌다 — 노드가 config를 다시 읽으면 실행
    중 설정 변경이 단계마다 다르게 반영된다("실행 중 잡은 시작 시점 config 사용").
    """
    config = deps.store.onboarding_config(request.anime_id)
    return dict(config.source_toggles) if config is not None else {}


def _reject_if_withdrawn(config: OnboardingConfig | None) -> None:
    """등록이 철회된 작품의 잡 시작을 명시 거부한다.

    결손 거부와 **다른 사유**로 끊는다: 철회는 「더 이상 만들지 않기로 했다」는 판정이라, 결손으로
    뭉뚱그리면 다음 사람이 설정을 채워 주는 순간 철회가 조용히 풀린다(빈 실행 금지 관례와 같은
    자리 — 거부는 사유와 함께 남는다).
    """
    if config is not None and config.withdrawn:
        raise JobRejected(
            "등록이 철회된 작품 — 재등록 후 실행한다(철회는 표시라 재등록이 곧 복원이다)"
        )


def _reject_anime_id_split(request: ParsedRequest, env: Mapping[str, str]) -> None:
    """잡의 작품과 조립이 읽는 작품이 갈리면 거부한다.

    작품은 두 채널로 들어온다 — 잡은 `--anime-id`(argv 우선)로 정해지는데, 파이프라인 어댑터
    조립은 같은 이름의 env 하나만 읽는다(위키 호스트·블록 선택·소스 토글·외부 식별자 전부가
    거기서 온다). 둘이 어긋나면 **다른 작품의 등록 설정으로 이 작품을 뽑는다** — 잡 행·산출물은
    이 작품 것으로 남아 사후에 알아볼 단서가 없다. 조용히 도는 것보다 시작 전에 끊는 편이 낫다.

    env가 아예 없는 경우는 여기서 막지 않는다 — 조립이 필수 재료 결손으로 명시 거부한다.
    """
    declared = (env.get(ANIME_ID_ENV) or "").strip()
    if not declared or declared == str(request.anime_id):
        return
    raise JobRejected(
        f"작품 축 불일치 — 잡은 {request.anime_id}인데 {ANIME_ID_ENV}는 {declared}다"
        "(조립이 다른 작품의 등록 설정을 읽는다)"
    )


def _resolve_range(deps: OrchestrationDeps, request: ParsedRequest) -> EpisodeRange:
    """의미 검증 + 회차 구간 확정(자기 DB 근거 — 경계)."""
    if request.job_type == JobType.ONBOARDING:
        config = deps.store.onboarding_config(request.anime_id)
        _reject_if_withdrawn(config)
        if config is None or not config.is_complete():
            raise JobRejected("온보딩 config 결손 — 위키 진입점·블록 선택 필수(온보딩 계약 소관)")
        unwired = unwired_blocks(config.block_selection, config.music_source)
        if unwired:
            # 원천 없는 블록 선택 = 결손. 통과시키면 그 블록만 빈 채로 잡이 성공하거나
            # 전량 격리돼 격리율이 오염된다 — 어느 쪽이든 조용한 0이다(조용한 성공 금지).
            raise JobRejected(
                f"원천 미배선 블록 선택: {list(unwired)} — 그 블록의 수집 축이 이 작품에 배선·설정되지"
                " 않았다(블록 선택에서 제외하거나 원천 구성을 먼저 등록한다)"
            )
        # config 갖춰진 재제출 = 멱등 재개(완료 단위 스킵). 범위 = 요청 or 전체.
        return request.episode_range or EpisodeRange(start=None, end=None)

    if request.job_type == JobType.FACT_APPLY:
        return _fact_apply_range(deps, request)

    # incremental — 기존 작품 이어붙이기 의미론.
    config = deps.store.onboarding_config(request.anime_id)
    if config is None:
        raise JobRejected("온보딩 안 된 작품 — incremental 불가")
    _reject_if_withdrawn(config)
    # succeeded 이력 필수(증분 = 이어붙이기). 없으면 온보딩 미완 거부(명시 range 여부 불문).
    auto_start = compute_increment_start(deps.store, request.anime_id)
    if request.episode_range is not None:
        return request.episode_range
    return EpisodeRange(start=auto_start, end=None)  # 끝점 기본 = 소스 최신(collect가 절단)


def _fact_apply_range(deps: OrchestrationDeps, request: ParsedRequest) -> EpisodeRange:
    """사실만 반영 잡 — 회차 구간 없이 이미 만든 사실만 다시 채점·임베딩한다(빈 구간 고정).

    구간을 받지 않는 이유는 이 잡이 새 회차를 수집·추출하지 않기 때문이다 — 구간이 실려 오면 발주자가 회차
    처리를 기대한 것인데 아무 회차도 돌지 않는다. 명령 범위도 받지 않는다: 소화 대상이 「어디서 걸었든 원천
    사실 명령 전부」라 일부만 고르면 같은 종류의 명령이 발주에 따라 다르게 처리된다. 성공 이력이 없는 작품은
    고칠 사실도 없다(증분과 같은 거부).
    """
    if request.episode_range is not None:
        raise JobRejected("fact_apply는 회차 구간을 받지 않는다 — 이미 만든 사실만 다시 반영한다")
    if request.command_scope is not None:
        raise JobRejected("fact_apply는 명령 범위를 받지 않는다 — 대기 중인 원천 사실 명령 전부를 소화한다")
    config = deps.store.onboarding_config(request.anime_id)
    if config is None:
        raise JobRejected("온보딩 안 된 작품 — fact_apply 불가")
    _reject_if_withdrawn(config)
    compute_increment_start(deps.store, request.anime_id)
    return EpisodeRange.empty()


def _reject_fact_apply_deferring_embedding(request: ParsedRequest, config: JobConfigSnapshot) -> None:
    """임베딩을 미루는 프로파일에서는 사실만 반영 잡을 거부한다.

    그 프로파일은 원천 사실 명령을 다음 잡으로 미루므로(새 묶음에 임베딩을 못 붙인다) 이 잡이 소화할 명령이
    하나도 남지 않는다 — 돌려도 아무것도 반영하지 않은 채 성공으로 끝난다.
    """
    if request.job_type == JobType.FACT_APPLY and config.defer_embedding:
        raise JobRejected(
            f"임베딩을 미루는 프로파일 {config.profile!r} — fact_apply 불가(원천 사실 명령이 전부 미뤄진다)"
        )


def _review_scope(
    deps: OrchestrationDeps, request: ParsedRequest, config: JobConfigSnapshot, resolved: EpisodeRange
) -> EpisodeRange:
    """검수 전용 프로파일은 이미 만든 회차만 다시 접는다 — 온보딩·새 회차를 거부한다.

    새 회차는 자막 derive·줄거리·임베딩 같은 새 작품용 재료가 필요한데, 검수 전용 프로파일(OpenAI 대체)은
    그 재료를 보장하지 않는다. 구간을 생략한 증분(새 회차까지 처리하는 모양)은 **명령 소화 전용**(빈 구간)으로
    바꾼다 — 어드민이 명령만 골라 띄우는 발주가 이 모양이다. 어드민 반영 실행(1~진행 회차 명시)은 그대로 돈다.
    """
    if not config.review_only:
        return resolved
    label = f"검수 전용 프로파일 {config.profile!r}"
    if request.job_type == JobType.ONBOARDING:
        raise JobRejected(f"{label} — 온보딩 불가(새 작품은 기본 프로파일로 발주)")
    if request.episode_range is None:
        return EpisodeRange.empty()
    made_through = compute_increment_start(deps.store, request.anime_id) - 1
    rng = request.episode_range
    if rng.end is None or rng.end > made_through:
        raise JobRejected(
            f"{label} — 구간 끝 {rng.end}화가 이미 만든 {made_through}화를 넘는다(새 회차 불가)"
        )
    return resolved


def _handle_param_invalid(deps: OrchestrationDeps, exc: ParameterInvalid) -> ExitOutcome:
    """파라미터 검증 실패 처리 — 실패 기록 형태를 anime_id 유효성으로 가른다(케이스 18)."""
    if not exc.anime_id_valid:
        # anime_id 무효·누락 → 행 없이 관측 경보 + 비0(v_job_status.anime_id NOT NULL 정합).
        _submission_alert(deps, subject="<no-anime>", detail=exc.reason)
        return ExitOutcome(exit_code=1, status=None, reason=exc.reason)
    # anime_id 유효 → failed 행 + 사유(빈 실행 금지). job_type을 알면 기록, 모르면(job_type 자체
    # 누락/무효) NULL 로 기록한다 — pipeline_job.job_type nullable(migration 0001, 케이스 18).
    job_type = exc.job_type if isinstance(exc.job_type, JobType) else None
    return _record_failed(
        deps, job_type, exc.anime_id, None, exc.reason, requested_by=exc.requested_by
    )


def _record_failed(
    deps: OrchestrationDeps,
    job_type: JobType | None,
    anime_id: int,
    requested_range: EpisodeRange | None,
    reason: str,
    *,
    requested_by: str | None = None,
) -> ExitOutcome:
    """valid anime_id 검증 실패 — `pipeline_job` failed 행 기록(v_job_status 가시, 빈 실행 금지).

    `job_type=None`은 job_type 자체 누락/무효로 거부된 잡(NULL 기록 — 케이스 18).
    """
    now = deps.clock()
    job_id = deps.id_gen()
    spec = JobSpec(
        job_id=job_id,
        job_type=job_type,
        anime_id=anime_id,
        episode_range=requested_range or EpisodeRange(),
        requested_by=requested_by,
    )
    deps.store.create_queued(
        JobRecord(spec=spec, status=JobStatus.QUEUED, created_at=now, updated_at=now)
    )
    deps.store.transition_job(
        job_id,
        expected=JobStatus.QUEUED,
        to=JobStatus.FAILED,
        at=deps.clock(),
        failure_reason=reason,
        finished=True,
    )
    RunObserver.for_job(job_id, deps.alert_sink).mark(
        MarkerKind.EMPTY_RUN_REJECTED, subject=str(job_id), detail=reason
    )
    return ExitOutcome(exit_code=1, status=JobStatus.FAILED, job_id=job_id, reason=reason)


def _mark_unwired_axes(observer: RunObserver, nodes) -> None:
    """조립이 결손으로 끄고 시작한 축을 잡 실행 직전 경보로 — 이 잡이 무엇 없이 도는지가 남는다.

    조립 핸들의 `unwired`는 스모크 러너가 읽기로 했던 자리인데 그 러너가 레포에 없어 어디에도
    실리지 않았다 — 선택 소스·이미지·관측 축이 꺼진 채 돈 잡이 「정상 완주」로만 보였다. 잡 행의
    토글 스냅샷은 켜고 껐음만 말하고, 여기는 **켜려 했는데 결손으로 꺼진** 사유가 실린다.
    `len(nodes)`가 지연 레지스트리를 점화한다(첫 접근) — 점화 없이 읽으면 HANDLES가 항상 None
    이라 영구 침묵이다. 픽스처 레지스트리(dict)에는 무해하고, 조립 결손 예외는 호출자(러너
    경계 try)가 받는다.
    """
    len(nodes)  # 지연 레지스트리 점화 — 조립이 HANDLES를 세운 뒤에 읽는다.
    try:
        from pipeline import production
    except ImportError:
        return
    handles = production.HANDLES
    if handles is not None and handles.unwired:
        observer.mark(
            MarkerKind.ASSEMBLY_UNWIRED,
            subject="assembly",
            detail=", ".join(handles.unwired),
            alerting=True,
        )


def _submission_alert(deps: OrchestrationDeps, *, subject: str, detail: str) -> None:
    """행 없는 제출 거부 경보(잡 트레이스 이전 — 관측 집계 채널)."""
    RunObserver(trace_id="submission-reject", sink=deps.alert_sink).mark(
        MarkerKind.EMPTY_RUN_REJECTED, subject=subject, detail=detail
    )
