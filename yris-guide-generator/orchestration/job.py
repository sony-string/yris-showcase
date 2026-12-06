"""잡 도메인 모델 — 타입·상태·회차 구간·잡 명세/레코드.

파라미터 계약(파싱 후 의미 타입)의 실행부 자료형. enum류는 TEXT+CHECK 관행이나
코드 레이어 검증을 병행한다(전역 확정 — 공통 타입 규약).
"""

from __future__ import annotations

from dataclasses import dataclass, field, replace
from datetime import datetime
from enum import Enum
from typing import TYPE_CHECKING, Any
from uuid import UUID

if TYPE_CHECKING:
    from collections.abc import Iterable, Mapping


class JobType(str, Enum):
    """잡 타입 3종."""

    ONBOARDING = "onboarding"  # 작품 최초 — 전 노드
    INCREMENTAL = "incremental"  # 기존 작품 이어붙이기·명령 소화(신규 회차 0이어도 유효)
    # 사실만 반영 — 원천 사실 명령 소화 → 채점 → 임베딩 → 다시 만들어질 뷰 기록. 회차 구간이 없고 뷰를
    # 쓰지 않는다(진행 회차·다음 증분 시작점 불변).
    FACT_APPLY = "fact_apply"


class JobStatus(str, Enum):
    """잡 상태(전이 정본)."""

    QUEUED = "queued"
    RUNNING = "running"
    SUCCEEDED = "succeeded"
    FAILED = "failed"
    CANCELED = "canceled"


# 잡 상태 전이 허용표(치유 전이). 이외 전이는 IllegalTransition.
#   queued → running | failed(치유: 고아 정리)
#   running → succeeded | failed | canceled | failed(치유: stale)
# succeeded/failed/canceled는 종단(재개는 새 잡 재제출 — 기존 행을 되살리지 않는다).
ALLOWED_JOB_TRANSITIONS: dict[JobStatus, frozenset[JobStatus]] = {
    JobStatus.QUEUED: frozenset({JobStatus.RUNNING, JobStatus.FAILED}),
    JobStatus.RUNNING: frozenset({JobStatus.SUCCEEDED, JobStatus.FAILED, JobStatus.CANCELED}),
    JobStatus.SUCCEEDED: frozenset(),
    JobStatus.FAILED: frozenset(),
    JobStatus.CANCELED: frozenset(),
}


def is_terminal(status: JobStatus) -> bool:
    return status in (JobStatus.SUCCEEDED, JobStatus.FAILED, JobStatus.CANCELED)


@dataclass(frozen=True)
class EpisodeRange:
    """회차 구간 `시작-끝`(통산화 정수, 양끝 포함). 형식 검증만 러너 몫 — 실측 절단·갭은 ①.

    빈 구간(신규 회차 0 — 명령 소화 전용 잡)은 `EpisodeRange.empty`로 표현한다(공집합 —
    증분 시작점 산출 모수에서 제외).

    `admitted`는 **구간 밖인데 이번 잡이 처리 대상으로 삼는 회차**다(어드민 재생성 명령이 끌어온
    회차 — 산출은 `increment.admit_command_episodes`). 구간을 뒤로 넓히지 않고 낱개로 싣는 이유가
    둘이다: ① 구간을 넓히면 사이 회차 전량이 수집·추출 계획에 들어와 요청 구간 계약을 넘어선다.
    ② 자막 스코프처럼 **구간 산술**로 도는 축까지 넓어져, 이미 통과한 옛 회차가 차단형 매핑 검증의
    대상으로 되돌아온다(재생성 한 건이 무관한 회차의 정지 사유가 된다). 낱개로 실으면 회차 축과
    교집합을 취하는 `covers` 소비처(수집·추출)만 그 회차를 계획에 넣는다.

    수명은 그 잡 1회이고 영속하지 않는다 — 재생성 예약과 같은 규율이다. 잡이 중간에 끊기면 명령이
    미소화로 남고, 다음 잡이 같은 근거로 다시 편입한다.
    """

    start: int | None = None  # None = 자동 산출(증분) 또는 전체 시작(온보딩)
    end: int | None = None  # None = 소스 최신/전체 끝
    is_empty: bool = False  # 신규 회차 0(공집합)
    admitted: tuple[int, ...] = ()  # 명령이 끌어온 편입 회차(구간 밖 — 비영속)

    @classmethod
    def empty(cls) -> EpisodeRange:
        return cls(start=None, end=None, is_empty=True)

    def covers(self, n: int) -> bool:
        if n in self.admitted:
            # 편입 회차는 공집합 잡에서도 참이다 — 편입의 실체가 「구간 밖인데 이번에 돈다」라서
            # 구간 판정에 걸리면 편입이 아무것도 하지 못한다(명령 소화 전용 잡이 바로 그 형태다).
            return True
        if self.is_empty:
            return False
        lo = self.start if self.start is not None else n
        hi = self.end if self.end is not None else n
        return lo <= n <= hi

    def admitting(self, episodes: Iterable[int]) -> EpisodeRange:
        """편입 회차를 얹은 사본. 이미 구간에 든 회차는 무시하고, 편입분이 없으면 자기 자신이다."""
        extra = {int(n) for n in episodes if not self.covers(n)}
        if not extra:
            return self
        return replace(self, admitted=tuple(sorted({*self.admitted, *extra})))


@dataclass(frozen=True)
class JobSpec:
    """검증된 잡 명세(파싱·검증 후 identity+파라미터). 노드 ctx로 전달된다.

    `job_id`는 잡 구성 시 발급(결정적 trace_id 유래). `episode_range`는 **요청 구간**이며,
    실효 구간은 잡 종료 시 산출·기록한다(JobRecord.effective_range).
    """

    job_id: UUID
    # 실행 진입 잡은 항상 유효 JobType. None은 job_type 누락/무효 + 유효 anime_id로 **거부되어
    # 종단된** failed 행에만 나타난다(케이스 18 — 러너·노드는 이런 잡을 절대 실행하지 않는다).
    job_type: JobType | None
    anime_id: int
    episode_range: EpisodeRange
    # 소스 토글 — 잡 구성 시점의 등록 설정(onboarding_config) **스냅샷**이다. 잡 단위 덮어쓰기는
    # 폐지됐다(파라미터 층 명시 거부 — 등록이 정본). 노드가 config를 다시 읽지 않고 이 값을 읽어
    # 실행 중 설정 변경이 단계마다 다르게 반영되는 것을 막는다.
    source_toggles: Mapping[str, bool] = field(default_factory=dict)
    command_scope: tuple[UUID, ...] | None = None  # 증분 잡: 소화할 review_command id(None=전부)
    # 발주자(감사 — 어드민 이름). 어드민 쓰기 계약은 전부 행위자를 남기는데 잡 실행만 그 축이 없어
    # 「이 재생성은 누가 돌렸나」가 기록되지 않았다. 지금 원천은 발주 파라미터이고, 어드민 서버로
    # 이관되면 그 서버가 실 어드민 이름을 싣는다(열과 표면은 그대로·값의 출처만 바뀐다).
    # None = 미지정 발주(옛 행·요청자 없는 명령줄 실행) — 「없음」과 「모름」을 값으로 가르지 않는다.
    requested_by: str | None = None


@dataclass
class JobRecord:
    """영속되는 잡 상태(pipeline_job 행의 러너측 표현).

    상태·시각·실효 구간·설정 스냅샷·실패/전환 사유를 보유한다. `config_snapshot`은
    잡 시작 시 활성 프로파일에서 로드한 모델 배정·임계·T(감사).
    """

    spec: JobSpec
    status: JobStatus
    created_at: datetime
    updated_at: datetime
    trace_id: str | None = None
    config_snapshot: dict[str, Any] | None = None
    effective_range: EpisodeRange | None = None  # 잡 종료 시 기록(증분 시작점 산출 근거)
    started_at: datetime | None = None
    finished_at: datetime | None = None
    failure_reason: str | None = None  # 원문 마스킹(원문 비저장) — 진단 문자열만

    @property
    def job_id(self) -> UUID:
        return self.spec.job_id

    @property
    def anime_id(self) -> int:
        return self.spec.anime_id

    @property
    def job_type(self) -> JobType | None:
        return self.spec.job_type
