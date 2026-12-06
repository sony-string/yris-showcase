"""InMemoryJobStore — 불변식을 파이썬에서 충실히 강제하는 결정적 테스트 기판.

프로덕션 PG의 SQL 강제(부분 유니크·조건부 UPDATE·단일 트랜잭션)를 in-process로 재현한다:
  - 작품당 활성 잡 1(부분 유니크)         → start_running/transition 임계 구역에서 강제.
  - 조건부 전이(expected 가드)            → transition_job이 현재 상태를 확인 후에만 전이.
  - stale 치유 + 새 잡 running = 단일 트랜잭션 → RLock 임계 구역(동시 제출 레이스가 락으로 직렬화,
    정확히 1건만 running 진입 — 케이스 26).
  - fencing(잡 running일 때만 step 기록)   → upsert_step의 require_running 가드.

외부 의존 0. `onboarding_config`·`review_command` 행은 테스트가 주입한다(타 슬라이스 소유).
"""

from __future__ import annotations

import threading
from dataclasses import replace
from typing import TYPE_CHECKING, Any
from uuid import UUID

from orchestration.job import (
    ALLOWED_JOB_TRANSITIONS,
    EpisodeRange,
    JobRecord,
    JobStatus,
    is_terminal,
)
from orchestration.store import (
    STAGE_VERDICT_UNIT_KEY,
    CancelRequest,
    OnboardingConfig,
    ReviewCommand,
    StageState,
    StartResult,
    StepRow,
    StepStatus,
)

if TYPE_CHECKING:
    from datetime import datetime

    from orchestration.dag import DagNode


class InMemoryJobStore:
    """JobStore 포트의 in-memory 충실 구현(결정적)."""

    def __init__(self, *, dag: dict[str, DagNode] | None = None) -> None:
        self._lock = threading.RLock()
        self._jobs: dict[UUID, JobRecord] = {}
        # (job_id, node, unit_key) → StepRow
        self._steps: dict[tuple[UUID, str, str], StepRow] = {}
        self._onboarding: dict[int, OnboardingConfig] = {}
        self._commands: dict[UUID, ReviewCommand] = {}
        # 잡 취소 요청 스탬프(`pipeline_job`의 취소 3열 동형) — 잡 행과 나란히 사는 값이라
        # 조회는 job_id 하나로 끝난다.
        self._cancel_requests: dict[UUID, CancelRequest] = {}
        # stage_states 집계용 DAG(주입 없으면 지연 로드).
        self._dag = dag

    # ── 테스트 주입 표면(타 슬라이스 소유 행) ─────────────────────────
    def put_onboarding_config(self, config: OnboardingConfig) -> None:
        with self._lock:
            self._onboarding[config.anime_id] = config

    def put_command(self, command: ReviewCommand) -> None:
        with self._lock:
            self._commands[command.command_id] = command

    def get_command(self, command_id: UUID) -> ReviewCommand | None:
        """명령 1건 조회 — 취소 계약이 대상 상태(소화·취소)를 판정할 때 읽는다."""
        with self._lock:
            return self._commands.get(command_id)

    # ── 잡 라이프사이클 ──────────────────────────────────────────────
    def create_queued(self, record: JobRecord) -> None:
        with self._lock:
            if record.job_id in self._jobs:
                msg = f"중복 job_id 삽입: {record.job_id}"
                raise ValueError(msg)
            self._jobs[record.job_id] = record

    def get_job(self, job_id: UUID) -> JobRecord | None:
        with self._lock:
            return self._jobs.get(job_id)

    def jobs_for_anime(self, anime_id: int) -> list[JobRecord]:
        with self._lock:
            return [j for j in self._jobs.values() if j.anime_id == anime_id]

    def transition_job(
        self,
        job_id: UUID,
        *,
        expected: JobStatus,
        to: JobStatus,
        at: datetime,
        failure_reason: str | None = None,
        effective_range: EpisodeRange | None = None,
        finished: bool = False,
    ) -> bool:
        with self._lock:
            return self._transition_locked(
                job_id,
                expected=expected,
                to=to,
                at=at,
                failure_reason=failure_reason,
                effective_range=effective_range,
                finished=finished,
            )

    def _transition_locked(
        self,
        job_id: UUID,
        *,
        expected: JobStatus,
        to: JobStatus,
        at: datetime,
        failure_reason: str | None = None,
        effective_range: EpisodeRange | None = None,
        finished: bool = False,
    ) -> bool:
        job = self._jobs.get(job_id)
        if job is None or job.status != expected:
            return False  # 가드 불일치(상태 상이·레이스 패배) — 0행
        if to not in ALLOWED_JOB_TRANSITIONS[expected]:
            return False  # 불법 전이(전이 + 치유 전이만 허용) — 0행
        # 부분 유니크: running 진입 시 작품에 다른 running이 있으면 거부.
        if to == JobStatus.RUNNING and self._has_other_running(job.anime_id, job_id):
            return False
        job.status = to
        job.updated_at = at
        if to == JobStatus.RUNNING and job.started_at is None:
            job.started_at = at
        if failure_reason is not None:
            job.failure_reason = failure_reason
        if effective_range is not None:
            job.effective_range = effective_range
        if finished or is_terminal(to):
            job.finished_at = at
        return True

    def _has_other_running(self, anime_id: int, exclude: UUID) -> bool:
        return any(
            j.anime_id == anime_id and j.job_id != exclude and j.status == JobStatus.RUNNING
            for j in self._jobs.values()
        )

    def start_running(
        self,
        job_id: UUID,
        *,
        anime_id: int,
        stale_before: datetime,
        at: datetime,
        trace_id: str,
        config_snapshot: dict[str, Any],
    ) -> StartResult:
        # 단일 트랜잭션(임계 구역): 고아 queued·stale running 치유 → 새 잡 running 전환.
        with self._lock:
            healed: list[UUID] = []

            # (1) 고아 queued 치유 — 기준시각 = 잡 생성 시각(유령 잡 잔존 방지).
            for other in self._jobs.values():
                if (
                    other.anime_id == anime_id
                    and other.job_id != job_id
                    and other.status == JobStatus.QUEUED
                    and other.created_at <= stale_before
                ):
                    self._transition_locked(
                        other.job_id,
                        expected=JobStatus.QUEUED,
                        to=JobStatus.FAILED,
                        at=at,
                        failure_reason="stale 고아 queued 자기 치유",
                    )
                    healed.append(other.job_id)

            # (2) 기존 running 판정 — 기준시각 = max(마지막 step 갱신, started_at).
            existing = self._running_for_anime_locked(anime_id, exclude=job_id)
            if existing is not None:
                basis = self._stale_basis_locked(existing)
                if basis > stale_before:
                    # living(정상 장기 실행) — 거부 유지(오판 방지).
                    return StartResult(
                        started=False,
                        healed_job_ids=tuple(healed),
                        reject_reason="작품당 활성 잡 1 — 기존 running 잡 진행 중",
                    )
                # stale → 치유(running→failed).
                self._transition_locked(
                    existing.job_id,
                    expected=JobStatus.RUNNING,
                    to=JobStatus.FAILED,
                    at=at,
                    failure_reason="stale running 자기 치유",
                )
                healed.append(existing.job_id)

            # (3) 새 잡 running 전환(부분 유니크 — 위 치유로 running 0인 상태에서만 통과).
            job = self._jobs.get(job_id)
            if job is None or job.status != JobStatus.QUEUED:
                return StartResult(
                    started=False, healed_job_ids=tuple(healed), reject_reason="잡 행 부재/비queued"
                )
            job.trace_id = trace_id
            job.config_snapshot = config_snapshot
            ok = self._transition_locked(
                job_id, expected=JobStatus.QUEUED, to=JobStatus.RUNNING, at=at
            )
            if not ok:
                return StartResult(
                    started=False, healed_job_ids=tuple(healed), reject_reason="부분 유니크 충돌"
                )
            return StartResult(started=True, healed_job_ids=tuple(healed))

    def _running_for_anime_locked(self, anime_id: int, *, exclude: UUID) -> JobRecord | None:
        for j in self._jobs.values():
            if j.anime_id == anime_id and j.job_id != exclude and j.status == JobStatus.RUNNING:
                return j
        return None

    def _stale_basis_locked(self, job: JobRecord) -> datetime:
        last = self._last_step_update_locked(job.job_id)
        started = job.started_at
        if last is None:
            # 단계 기록 0건인 초기 사망 창 — started_at 기준.
            return started if started is not None else job.created_at
        if started is None:
            return last
        return max(last, started)

    # ── 취소 요청(잡 행의 취소 3열 — 쓰기 주체는 어드민 쓰기 계약) ──────
    def request_cancel(self, job_id: UUID, request: CancelRequest) -> bool:
        """취소 요청 조건부 스탬프 — 비종단 잡의 **첫 요청만** 적힌다(SQL 조건부 UPDATE 동형).

        반환 False = 0행(잡 부재·종단 잡·이미 요청됨). 거부 갈래를 사유별로 갈라 던지는 것은 계약
        표면의 몫이고, 여기는 그 판정이 늦었을 때 최후로 남는 갱신 조건이다 — 조회와 갱신 사이에
        러너의 종단 전이가 끼는 창이 실재한다.
        """
        with self._lock:
            job = self._jobs.get(job_id)
            if job is None or is_terminal(job.status):
                return False
            if job_id in self._cancel_requests:
                return False  # 최초 스탬프 유지(멱등 — 재요청은 성공이되 값은 안 바뀐다).
            self._cancel_requests[job_id] = request
            return True

    def cancel_request(self, job_id: UUID) -> CancelRequest | None:
        with self._lock:
            return self._cancel_requests.get(job_id)

    # ── 단계 상태 ───────────────────────────────────────────────────
    def upsert_step(
        self,
        *,
        job_id: UUID,
        anime_id: int,
        node: str,
        unit_key: str,
        status: StepStatus,
        at: datetime,
        output_hash: str | None = None,
        isolated: bool = False,
        verdict_json: dict[str, Any] | None = None,
        isolated_count: int = 0,
        detail: dict[str, Any] | None = None,
        require_running: bool = True,
    ) -> bool:
        with self._lock:
            job = self._jobs.get(job_id)
            if require_running and (job is None or job.status != JobStatus.RUNNING):
                return False  # fencing — 잡이 running이 아니면 기록하지 않는다.
            key = (job_id, node, unit_key)
            previous = self._steps.get(key)
            self._steps[key] = StepRow(
                job_id=job_id,
                anime_id=anime_id,
                node=node,
                unit_key=unit_key,
                status=status,
                updated_at=at,
                output_hash=output_hash,
                isolated=isolated,
                verdict_json=verdict_json,
                isolated_count=isolated_count,
                # None = 기존 행 값 유지(포트 계약 — PG의 CASE 분기와 동형).
                detail=(
                    dict(detail)
                    if detail is not None
                    else (dict(previous.detail) if previous is not None else {})
                ),
            )
            return True

    def get_step(self, job_id: UUID, node: str, unit_key: str) -> StepRow | None:
        with self._lock:
            return self._steps.get((job_id, node, unit_key))

    def latest_completed_unit(self, anime_id: int, node: str, unit_key: str) -> StepRow | None:
        with self._lock:
            candidates = [
                row
                for row in self._steps.values()
                if row.anime_id == anime_id
                and row.node == node
                and row.unit_key == unit_key
                and row.status == StepStatus.DONE
            ]
            if not candidates:
                return None
            return max(candidates, key=lambda r: r.updated_at)

    def last_step_update(self, job_id: UUID) -> datetime | None:
        with self._lock:
            return self._last_step_update_locked(job_id)

    def _last_step_update_locked(self, job_id: UUID) -> datetime | None:
        times = [row.updated_at for row in self._steps.values() if row.job_id == job_id]
        return max(times) if times else None

    def stage_states(self, job_id: UUID) -> dict[str, StageState]:
        from orchestration.dag import DAG  # 지연 import — 순환 방지.

        dag = self._dag or DAG
        with self._lock:
            result: dict[str, StageState] = {}
            for node in dag:
                stage_row = self._steps.get((job_id, node, STAGE_VERDICT_UNIT_KEY))
                unit_rows = [
                    r
                    for (jid, n, uk), r in self._steps.items()
                    if jid == job_id and n == node and uk != STAGE_VERDICT_UNIT_KEY
                ]
                # 단위 수는 판정 행 유무와 무관하게 단위 행에서만 센다(판정 행은 단계 축 스냅샷).
                unit_count = len(unit_rows)
                succeeded = sum(1 for r in unit_rows if r.status == StepStatus.DONE)
                if stage_row is not None:
                    # 단계 판정 확정 — 승격/전환 결과 반영(격리율>임계면 status=failed·count 유지).
                    result[node] = StageState(
                        status=stage_row.status,
                        isolated_count=stage_row.isolated_count,
                        unit_count=unit_count,
                        succeeded_count=succeeded,
                    )
                elif unit_rows:
                    isolated = sum(1 for r in unit_rows if r.isolated)
                    if any(r.status == StepStatus.RUNNING for r in unit_rows):
                        status = StepStatus.RUNNING
                    elif any(r.status == StepStatus.FAILED for r in unit_rows):
                        status = StepStatus.FAILED
                    elif all(r.status == StepStatus.DONE for r in unit_rows):
                        status = StepStatus.RUNNING  # 단위 완료·단계 판정 전 = 진행 중
                    else:
                        status = StepStatus.PENDING
                    result[node] = StageState(
                        status=status,
                        isolated_count=isolated,
                        unit_count=unit_count,
                        succeeded_count=succeeded,
                    )
                else:
                    result[node] = StageState(status=StepStatus.PENDING, isolated_count=0)
            return result

    # ── 읽기 표면 ───────────────────────────────────────────────────
    def onboarding_config(self, anime_id: int) -> OnboardingConfig | None:
        with self._lock:
            return self._onboarding.get(anime_id)

    def succeeded_effective_ranges(self, anime_id: int) -> list[EpisodeRange]:
        with self._lock:
            out: list[EpisodeRange] = []
            for j in self._jobs.values():
                if (
                    j.anime_id == anime_id
                    and j.status == JobStatus.SUCCEEDED
                    and j.effective_range is not None
                    and not j.effective_range.is_empty  # 공집합(신규 회차 0) 제외
                ):
                    out.append(j.effective_range)
            return out

    def unfulfilled_commands(
        self,
        anime_id: int,
        *,
        scope: tuple[UUID, ...] | None = None,
        types: tuple[str, ...] | None = None,
    ) -> list[ReviewCommand]:
        with self._lock:
            rows = [
                c
                for c in self._commands.values()
                if c.anime_id == anime_id and not c.fulfilled and not c.canceled
            ]
            if scope is not None:
                scope_set = set(scope)
                rows = [c for c in rows if c.command_id in scope_set]
            if types is not None:
                type_set = set(types)
                rows = [c for c in rows if c.command_type in type_set]
            # 적재 순서(같은 시각은 command_id 문자열) — PG `ORDER BY created_at, command_id`와 같다.
            return sorted(rows, key=_load_order)

    def record_digest_failure(self, command_id: UUID, kind: str, at: datetime) -> None:
        with self._lock:
            cmd = self._commands.get(command_id)
            if cmd is not None:
                self._commands[command_id] = replace(
                    cmd, last_digest_failure=kind, last_digest_failed_at=at
                )

    def clear_digest_failure(self, command_id: UUID) -> None:
        with self._lock:
            cmd = self._commands.get(command_id)
            if cmd is not None and cmd.last_digest_failure is not None:
                self._commands[command_id] = replace(
                    cmd, last_digest_failure=None, last_digest_failed_at=None
                )

    def mark_command_fulfilled(self, command_id: UUID, at: datetime) -> bool:
        with self._lock:
            cmd = self._commands.get(command_id)
            if cmd is None or cmd.canceled:
                # 취소된 명령은 마킹하지 않는다(SQL 조건부 UPDATE의 0행과 같은 판정) — 잡이 읽은 뒤
                # 어드민이 취소한 창이다. 거짓을 돌려 호출자가 관측으로 올리게 한다.
                return False
            # 필드를 하나씩 옮겨 적지 않는다 — 새 축(취소·지침·소화 시각)이 늘 때마다 여기서
            # 조용히 떨어져 나가고, 그 소실은 소화 마킹 뒤에야 드러난다.
            self._commands[command_id] = replace(cmd, fulfilled=True, fulfilled_at=at)
            return True


def _load_order(command: ReviewCommand) -> tuple[float, str]:
    """적재 시각 → command_id. 시각이 없는 명령(옛 픽스처)은 맨 앞이다."""
    at = command.created_at
    return (at.timestamp() if at is not None else float("-inf"), str(command.command_id))
