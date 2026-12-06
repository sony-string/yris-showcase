"""run-level trace_id 발급 + 관측 마커/경보 헬퍼.

trace_id: 잡 시작 시 발급, **job_id 유래·결정적**(같은 job_id → 같은 trace_id). 전 노드·
`llm_call_log`·Langfuse 이중 기록의 run-level 키(1 런 = 1 트레이스, 계약 ⓒ).
이 슬라이스는 **발급·전파 책임만** — 마스킹은 `llm/` 미들웨어 소관(NFR-5).

조용한 성공 금지("관측 3종 세트"): 폴백·강등·차단 지점마다
① 상태 마커 영속(각 테이블 상태 컬럼 — 러너가 pipeline_job/pipeline_step_state에 기록)
② 재계산 경로(재제출 멱등 재개·명령 소화)
③ 집계 경보(observability가 마커 집계 → Datadog 알람).
이 모듈은 ③의 경보 채널과 마커 발행 헬퍼(관측 반출 단일 지점)를 제공한다.

⚠️ 원문 비저장: 마커·경보 payload에 원문(자막 등) 유입 금지 — 진단 문자열만. 러너는 결정론 슬라이스라
원문을 만질 일 자체가 없다(전역 확정).
"""

from __future__ import annotations

import threading
import uuid
from dataclasses import dataclass, field
from enum import Enum
from typing import Protocol, runtime_checkable

# job_id → trace_id 파생용 고정 네임스페이스(결정적·안정). 값 자체는 임의 상수.
_TRACE_NAMESPACE = uuid.UUID("f0f0f0f0-9e34-5e19-0546-4d41ceafd888")


def trace_id_for(job_id: uuid.UUID) -> str:
    """job_id에서 결정적으로 run-level trace_id를 파생한다(같은 입력 → 같은 출력)."""
    return f"run-{uuid.uuid5(_TRACE_NAMESPACE, str(job_id))}"


# ── 런 트레이스 채널(프로세스 전역) ─────────────────────────────────
# run-job은 프로세스당 잡 1이라 전역 1칸이면 런과 1:1이다. 라이프사이클이 잡 시작 시 세팅하고
# 관측 export(Langfuse)가 트레이스 id로 소비한다 — LLM 경계에 콜사이트 관통 채널이 생기기 전까지의
# 브리지(그 배선이 생기면 이 채널은 그쪽으로 접힌다). 잡 행 `pipeline_job.trace_id`와 같은 값이라
# DB에서 관측 스토어로의 역참조(어드민 딥링크)가 성립한다.
_CURRENT_RUN_TRACE_ID: str | None = None


def set_current_run_trace(trace_id: str | None) -> None:
    """현재 프로세스의 런 트레이스 id를 세팅한다(None = 해제 — 테스트 정리용)."""
    global _CURRENT_RUN_TRACE_ID  # noqa: PLW0603 - 프로세스당 잡 1의 런 채널(위 주석)
    _CURRENT_RUN_TRACE_ID = trace_id


def current_run_trace() -> str | None:
    """세팅된 런 트레이스 id(없으면 None — 소비자가 자체 발급으로 폴백)."""
    return _CURRENT_RUN_TRACE_ID


# ── 유닛·루프 채널(관측 좌표 — 스레드-로컬) ──────────────────────────
# 런 채널(위)이 "어느 잡인가"라면 이 채널은 "어느 유닛의 몇 라운드인가"다 — 러너가 유닛 실행을
# 감싸며 세팅하고, 하네스 루프(델타 수리·뷰 심판)가 라운드를 얹는다. LLM 콜 레코드 생산
# (`llm.observation.build_call_record`)이 읽어 관측에 싣는다(비원문 식별자 — 원문 비저장 무저촉).
# 병렬 유닛 디스패치에서 유닛 하나가 워커 스레드 하나에서 통째로 돌므로 **스레드-로컬**이 정확하다
# (전역이면 워커들이 서로의 좌표를 덮는다).
_UNIT_SCOPE = threading.local()


def set_current_unit(unit_key: str | None) -> None:
    """현재 스레드의 실행 중 유닛 키를 세팅한다(None = 해제). 라운드는 함께 초기화된다."""
    _UNIT_SCOPE.unit_key = unit_key
    _UNIT_SCOPE.loop_round = None


def current_unit() -> str | None:
    return getattr(_UNIT_SCOPE, "unit_key", None)


def set_current_loop_round(round_no: int | None) -> None:
    """현재 스레드의 하네스 루프 라운드를 세팅한다(0 = 첫 생성, None = 루프 밖)."""
    _UNIT_SCOPE.loop_round = round_no


def current_loop_round() -> int | None:
    return getattr(_UNIT_SCOPE, "loop_round", None)


class MarkerKind(str, Enum):
    """관측 마커 종류 — 폴백·강등·차단·치유 지점."""

    STALE_HEAL = "stale_heal"  # 좀비 잡 자기 치유(running/queued → failed)
    ISOLATION = "isolation"  # 격리-진행형 단계의 격리 발생
    ISOLATION_TRANSITION = "isolation_transition"  # 격리율 > 임계 → 차단 전환
    BLOCKING_STOP = "blocking_stop"  # 차단형 종료 조건 미달 정지(fail-loud)
    DRIFT = "drift"  # 기록 done·산출물 부재(2단 검증 드리프트) → 재실행
    NODE_EXCEPTION = "node_exception"  # 노드 run unhandled 예외 → 단위 실패 기록(예외 삼키기 금지)
    EMPTY_RUN_REJECTED = "empty_run_rejected"  # 빈 실행 금지 거부(config/param 결손)
    FENCING_ABORT = "fencing_abort"  # 치유된 구 프로세스가 단위 경계에서 중단
    CANCEL_REQUESTED = "cancel_requested"  # 잡 행의 취소 요청을 단위 경계에서 확인 → graceful 취소
    COMMAND_DIGEST_FAILED = "command_digest_failed"  # 명령 소화 일부 실패(비차단)
    # 재생성 명령이 실효 구간 밖 회차를 이번 잡 실행 대상으로 끌어들임(잡 반경이 요청 구간을 넘은 사건).
    COMMAND_EPISODE_ADMITTED = "command_episode_admitted"
    # 노드가 이번 잡의 처리 구간을 요청 구간보다 좁힘(수집이 위키 줄거리 부실 회차부터 끝까지를 뺐다).
    RANGE_NARROWED = "range_narrowed"
    # 조립이 결손으로 끄고 시작한 축(선택 소스·이미지·관측) — 이 잡이 무엇 없이 도는지의 잡 시작 경보.
    ASSEMBLY_UNWIRED = "assembly_unwired"


@dataclass(frozen=True)
class Marker:
    """관측 상태 마커 — 진단 문자열만(원문 유입 금지)."""

    kind: MarkerKind
    trace_id: str
    subject: str  # 대상 식별자(잡 id·노드·단위 키 등 — 원문 아님)
    detail: str = ""  # 사유 요약(마스킹된 진단만)
    alerting: bool = True  # 집계 경보(③) 대상 여부


@runtime_checkable
class AlertSink(Protocol):
    """관측 집계 경보 채널(③). 프로덕션은 Datadog 배선, 테스트는 수집 sink."""

    def emit(self, marker: Marker) -> None: ...


@dataclass
class CollectingAlertSink:
    """테스트·로컬용 수집 sink — 발행된 마커를 순서대로 보관한다."""

    markers: list[Marker] = field(default_factory=list)

    def emit(self, marker: Marker) -> None:
        self.markers.append(marker)

    def of_kind(self, kind: MarkerKind) -> list[Marker]:
        return [m for m in self.markers if m.kind == kind]


@dataclass
class RunObserver:
    """한 런의 관측 컨텍스트 — trace_id 보유 + 관측 마커 발행 단일 지점."""

    trace_id: str
    sink: AlertSink

    @classmethod
    def for_job(cls, job_id: uuid.UUID, sink: AlertSink) -> RunObserver:
        return cls(trace_id=trace_id_for(job_id), sink=sink)

    def mark(
        self,
        kind: MarkerKind,
        subject: str,
        detail: str = "",
        *,
        alerting: bool = True,
    ) -> Marker:
        """관측 마커를 발행한다 — ③ 집계 경보 채널로 흘린다(alerting=True일 때)."""
        marker = Marker(
            kind=kind, trace_id=self.trace_id, subject=subject, detail=detail, alerting=alerting
        )
        if alerting:
            self.sink.emit(marker)
        return marker
