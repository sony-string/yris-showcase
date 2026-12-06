"""잡 계약 뷰 파생 — v_job_status(케이스 17) + v_anime_job_progress(작품 진행 요약, 0125).

v_job_status는 소유 뷰지만 백킹은 소유 테이블(pipeline_job·pipeline_step_state)이라
JobStore 포트로 읽어 조립한다(집계 산출 가능성은 생산측 의무). 잡이 죽어도
이력·단계·실패 사유를 조회할 수 있다(사후 조회 — 케이스 17).

**degenerate 행 처리(오케스트레이터 확정 — 계약 컬럼 의미 결정)**: job_type 누락/무효 + 유효
anime_id 제출은 `pipeline_job`에 `job_type=NULL`인 `failed` 행을 남긴다(케이스 18). 계약상
v_job_status.job_type은 NOT NULL·enum이므로 read-side 센티넬 `'invalid'`로 COALESCE 노출한다
(write 경로 불변 — enum 확장은 read 전용). 같은 원칙으로 다른 NOT NULL 컬럼도 최소오독 값 처리:
  - `current_stage`: 단계 무진입 잡은 stage_states 전부 pending → 파생값 `collect`(첫 단계 —
    별도 센티넬 불요, status='failed'가 실패를 이미 서술). NULL 아님.
  - `stage_states`: 전부 pending 맵(비어 있지 않은 JSONB) — NULL 아님. 원소의 단위 수 2종도
    무진입 잡에선 0이지 NULL이 아니다.
따라서 실제 NULL 충돌은 job_type 하나뿐이고 거기에만 센티넬을 적용한다.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING, Any

from orchestration.dag import stage_sequence
from orchestration.store import StepStatus

from contracts import enums

if TYPE_CHECKING:
    from datetime import datetime

    from orchestration.store import JobStore


@dataclass(frozen=True)
class JobStatusRow:
    """v_job_status 행(컬럼·타입·null 여부 계약 고정 — 소비)."""

    job_id: str  # UUID N
    anime_id: int  # BIGINT N
    job_type: str  # N — onboarding|incremental|invalid(read-side 센티넬)
    current_stage: str  # N — collect..materialize|done
    # N — {stage: {status, isolated_count, unit_count, succeeded_count}}. 뒤 두 키는 단위 실행
    # 기록 수와 그중 성공분(격리 건수의 분모 — 없으면 화면이 진행을 서술하지 못한다).
    stage_states: dict[str, dict[str, Any]]
    status: str  # N — queued|running|succeeded|failed|canceled
    failure_reason: str | None  # Y — 실패 사유(원문 마스킹)
    started_at: datetime | None  # Y — 시작(queued면 null)
    finished_at: datetime | None  # Y — 종료(진행 중 null)
    # Y — 발주자(어드민 이름). null = 미지정 발주(이관 전 명령줄 실행). 신원 해석 조인이 필요 없다:
    # 행위자 축이 이름이라 화면이 이 값을 그대로 렌더한다.
    requested_by: str | None = None
    # Y — 취소 요청 접수 시각·요청자. null = 요청 없음. 상태(`status`)와 **다른 축**이다: 요청은
    # 접수됐고 잡은 아직 도는 구간이 실재하며(러너가 다음 단위 경계에서 읽는다), 그 구간을 화면이
    # 못 보면 어드민은 요청이 유실됐다고 판단해 같은 요청을 반복한다.
    cancel_requested_at: datetime | None = None
    cancel_requested_by: str | None = None
    # ── 0123 추가분(무판정 스칼라 — 화면 재료: 프리필·요청 대 실제·정렬·트레이스·토글) ──
    requested_start: int | None = None  # Y — 요청 구간(발주 파라미터). null = 자동 산출 발주
    requested_end: int | None = None
    requested_is_empty: bool = False  # N — 신규 회차 0(명령 소화 전용) — null 구간과 다른 의미
    effective_start: int | None = None  # Y — 실효 구간(잡 종료 시 기록). null = 미종료
    effective_end: int | None = None
    effective_is_empty: bool | None = None  # Y — 실효도 공집합(증분 시작점 산출 모수 제외). null = 미종료
    source_toggles: dict[str, bool] | None = None  # Y — 이번 실행 어댑터 on/off(발주 시점 스냅샷)
    trace_id: str | None = None  # Y — run-level 트레이스(관측 링크). null = 실행 진입 전
    queued_at: datetime | None = None  # N(SQL) — 발주(수립) 시각. 실행 이력 정렬 축


def _derive_current_stage(stage_states: dict[str, dict[str, Any]]) -> str:
    """current_stage 파생 — 위상 순서에서 첫 non-done 단계, 전부 done이면 done.

    단계 무진입 잡(전부 pending) → 첫 단계 `collect`(최소오독 — status가 실패/queued를 서술).
    """
    for stage in stage_sequence():  # collect..materialize(done 미포함)
        state = stage_states.get(stage)
        if state is None or state.get("status") != StepStatus.DONE.value:
            return stage
    return enums.STAGE_DONE


def _stage_states_json(job_store: JobStore, job_id: Any) -> dict[str, dict[str, Any]]:
    """stage_states 집계 → JSONB 표현 {stage: {status, isolated_count, unit_count, succeeded_count}}."""
    raw = job_store.stage_states(job_id)
    return {
        stage: {
            "status": state.status.value,
            "isolated_count": state.isolated_count,
            "unit_count": state.unit_count,
            "succeeded_count": state.succeeded_count,
        }
        for stage, state in raw.items()
    }


def _to_row(job_store: JobStore, record: Any) -> JobStatusRow:
    stage_states = _stage_states_json(job_store, record.job_id)
    # job_type read-side 센티넬(degenerate 행 — NULL이면 'invalid').
    jt = record.job_type
    job_type = jt.value if jt is not None else enums.JOB_TYPE_INVALID_SENTINEL
    cancel = job_store.cancel_request(record.job_id)
    requested = record.spec.episode_range
    effective = record.effective_range
    return JobStatusRow(
        job_id=str(record.job_id),
        anime_id=record.anime_id,
        job_type=job_type,
        current_stage=_derive_current_stage(stage_states),
        stage_states=stage_states,
        status=record.status.value,
        failure_reason=record.failure_reason,
        started_at=record.started_at,
        finished_at=record.finished_at,
        requested_by=record.spec.requested_by,
        cancel_requested_at=cancel.requested_at if cancel is not None else None,
        cancel_requested_by=cancel.requested_by if cancel is not None else None,
        requested_start=requested.start,
        requested_end=requested.end,
        requested_is_empty=requested.is_empty,
        effective_start=effective.start if effective is not None else None,
        effective_end=effective.end if effective is not None else None,
        effective_is_empty=effective.is_empty if effective is not None else None,
        source_toggles=dict(record.spec.source_toggles),
        trace_id=record.trace_id,
        queued_at=record.created_at,
    )


def job_status(job_store: JobStore, job_id: Any) -> JobStatusRow | None:
    """단일 잡의 v_job_status 행(사후 포함 — 잡이 죽어도 조회 가능, 케이스 17)."""
    record = job_store.get_job(job_id)
    if record is None:
        return None
    return _to_row(job_store, record)


@dataclass(frozen=True)
class AnimeJobProgressRow:
    """v_anime_job_progress 행(작품 단위 실행 진행 요약 — 어드민 렌더 표면, 0125).

    작품 카드·대시보드의 요청 구간 합성, 상세 히어로의 진행 총합, 증분 발주 프리필, 최신 잡
    상태를 한 행으로 담는다(응답 DTO 성격). 화면마다 같은 집계를 중복 구현하면 산식이 갈리는
    순간 화면끼리 다른 숫자를 말한다 — 집계는 이 표면 한 곳이다.
    """

    anime_id: int  # BIGINT N
    job_count: int  # N — 실행 이력 건수
    active_job_count: int  # N — queued|running(발주 화면 경고 재료)
    # Y — 요청 구간 합성(min~max). 「등록 범위」가 아니라 요청 이력의 합성(구간 = 잡 파라미터).
    # 신규 회차 0 잡 제외. null = 구간 있는 요청 이력 없음.
    requested_start_min: int | None
    requested_end_max: int | None
    # Y — 진행 회차 총합(성공 잡 비공집합 실효 끝 최댓값). null = 성공 실효 이력 없음.
    progressed_through: int | None
    # Y — 증분 시작 프리필 = 진행 총합+1(compute_increment_start 동형). null = 온보딩 미완 —
    # 파이프라인이 증분 자동 발주를 거부하는 상태라 1 같은 값을 지어내면 거짓 프리필이 된다.
    next_incremental_start: int | None
    latest_job_id: str  # UUID N — 최신 잡(발주 시각 최신·동률 job_id 역순)
    latest_job_type: str  # N — onboarding|incremental|invalid(센티넬 — 0106 동형)
    latest_status: str  # N
    latest_queued_at: datetime  # N — 최신 잡 발주 시각


def anime_job_progress(job_store: JobStore, anime_id: int) -> AnimeJobProgressRow | None:
    """작품의 v_anime_job_progress 행. 잡 행이 없는 작품 = None(표시할 실행 이력 없음)."""
    records = list(job_store.jobs_for_anime(anime_id))
    if not records:
        return None
    latest = max(records, key=lambda r: (r.created_at, str(r.job_id)))
    ranged = [r.spec.episode_range for r in records if not r.spec.episode_range.is_empty]
    starts = [er.start for er in ranged if er.start is not None]
    ends = [er.end for er in ranged if er.end is not None]
    progressed = [
        r.effective_range.end
        for r in records
        if r.status.value == "succeeded"
        and r.effective_range is not None
        and not r.effective_range.is_empty
        and r.effective_range.end is not None
    ]
    through = max(progressed) if progressed else None
    latest_jt = latest.spec.job_type
    return AnimeJobProgressRow(
        anime_id=anime_id,
        job_count=len(records),
        active_job_count=sum(1 for r in records if r.status.value in ("queued", "running")),
        requested_start_min=min(starts) if starts else None,
        requested_end_max=max(ends) if ends else None,
        progressed_through=through,
        next_incremental_start=through + 1 if through is not None else None,
        latest_job_id=str(latest.job_id),
        latest_job_type=latest_jt.value if latest_jt is not None else enums.JOB_TYPE_INVALID_SENTINEL,
        latest_status=latest.status.value,
        latest_queued_at=latest.created_at,
    )


def job_status_rows(
    job_store: JobStore, anime_id: int, *, status: str | None = None
) -> list[JobStatusRow]:
    """작품의 v_job_status 이력(필터: anime_id·status / — 소비).

    anime_id NOT NULL 계약이라 anime_id 무효 잡은 애초에 pipeline_job 행이 없다(케이스 18 — 행 없이
    경보). job_type=NULL인 degenerate failed 행은 여기서 'invalid' 센티넬로 노출된다.
    """
    rows = [_to_row(job_store, r) for r in job_store.jobs_for_anime(anime_id)]
    if status is not None:
        rows = [r for r in rows if r.status == status]
    return sorted(rows, key=lambda r: r.job_id)
