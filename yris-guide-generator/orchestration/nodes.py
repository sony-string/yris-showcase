"""노드 인터페이스 — 러너↔노드 계약(러너가 아는 전부, 정본).

러너는 노드를 이 인터페이스로만 안다. 노드 **내부**에서 LLM·LangGraph를 쓰는지는 전적으로
노드 소관이며 러너는 무관여한다(러너 코드 경로에 `llm/` 의존 0). 이 계약을 구현하는
픽스처 노드로 결정적 테스트를 돌린다(실 LLM 0·실 노드 0·외부 API 0).

산출물 쓰기는 **노드**가, 완료 기록(`pipeline_step_state`)은 **러너**가 한다 —
산출물 먼저·기록 나중(멱등·재개). 러너는 재개 시 `plan`으로 전량 산출 후 2단 검증으로 거른다.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from typing import TYPE_CHECKING, Any, Protocol, runtime_checkable

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

    from observability.trace import RunObserver

    from orchestration.config import JobConfigSnapshot
    from orchestration.job import EpisodeRange, JobSpec


class TerminationCharacter(str, Enum):
    """종료 조건의 성격 — 러너의 집행 방식을 가른다."""

    BLOCKING = "blocking"  # 차단형: 미달 시 다음 단계 진입 거부(fail-loud, 런 정지)
    ISOLATE_PROCEED = "isolate_proceed"  # 격리-진행형: 격리+진행, 격리율>임계면 차단 전환


@dataclass(frozen=True)
class Unit:
    """실행 단위 — 노드×(회차|블록|뷰). content-addressed `key`가 멱등·재개의 축.

    `key`는 `hashing.unit_key(...)`로 산출한 결정적 문자열이다(노드가 자기 키를 안다).
    `coords`는 라우팅·진단 좌표(회차·언어·블록 등) — 원문 유입 금지(원문 비저장).

    ⚠️ **회차 스코프 단위의 `coords["n"]`(통산 회차, int)는 계약이다(진단용이 아님)**: 러너가
    collect 노드의 planned 단위 `coords["n"]`로 잡 실효 구간(→ 증분 시작점)을
    산출한다. collect가 이 키를 생략·개명(`episode` 등)하거나 문자열로 넘기면 실효 구간이 공집합이
    되어 이후 모든 증분 잡이 "온보딩 미완"으로 영구 거부된다(무증상 크로스 슬라이스 파손 — 러너는
    명령 소화 전용 정당한 공집합(케이스 18)과 구별 불가라 fail-loud도 못 한다). 회차 단위를 내는
    노드(특히 collect)는 반드시 `coords["n"] = <통산 회차 int>` 를 넣는다.
    """

    node: str
    key: str
    coords: Mapping[str, Any] = field(default_factory=dict)


@dataclass(frozen=True)
class Verdict:
    """종료 조건 판정 결과(`verdict(job)` 반환형) — 결정적 코드가 산출.

    러너는 `character`·`satisfied`·격리율(isolated_count/denominator)로 **집행만** 한다:
      - BLOCKING        : `satisfied=False`면 런 정지·잡 failed·경보(후속 노드 실행 0).
      - ISOLATE_PROCEED : 격리분 진행. `isolated_count/denominator > 전환 임계`면 차단 전환
                          (런 정지·잡 failed·`stage_states.status=failed` 승격·isolated_count 유지).
    """

    character: TerminationCharacter
    satisfied: bool = True  # 차단형 종료 조건 충족 여부(격리-진행형은 격리율로 판정하므로 기본 True)
    isolated_count: int = 0  # 격리 건수(게시 대상에서 빠져 검수 큐로 간 수)
    isolation_denominator: int = 0  # 격리율 모수(0이면 ratio=0 — ②′는 생성 구간 회차만·버퍼 제외)
    detail: Mapping[str, Any] = field(default_factory=dict)  # 판정값 상세(진단 — 원문 금지)

    @property
    def isolation_ratio(self) -> float:
        """격리율. 모수 0이면 0.0(0-division 방어)."""
        if self.isolation_denominator <= 0:
            return 0.0
        return self.isolated_count / self.isolation_denominator


@dataclass(frozen=True)
class RunResult:
    """`run(unit, ctx)` 반환 — 노드가 산출물을 쓴 뒤 러너에 넘기는 완료 신호.

    `output_hash`는 산출물의 content-addressed 식별자(드리프트 감지·2단 검증 ②의 재료).
    `isolated=True`면 이 단위가 격리됐음을 뜻한다(격리-진행형 — 게시 대상 제외·검수 큐).
    """

    output_hash: str
    isolated: bool = False
    detail: Mapping[str, Any] = field(default_factory=dict)  # 진단(원문 금지)


@dataclass(frozen=True)
class RangeNarrowing:
    """노드가 이번 잡의 처리 구간을 요청 구간보다 좁혔다는 통지 — 러너가 하류 노드에 그 구간을 건넨다.

    선택 계약이다: 노드가 `narrowed_range(job) -> RangeNarrowing | None`을 가지면 러너가 그 노드 완료
    직후 묻는다(지금은 수집만 — 실효 범위의 유일한 소유자다). 하류 노드는 전부 `job.episode_range`로
    계획하므로, 명세의 구간을 갈아 끼우는 것 하나로 추출·물질화·자막·가공이 같은 범위를 본다.

    `notice`는 사람이 읽는 안내문이다 — 잡 행의 메시지 칸에 실린다. 구간이 공집합이어도 러너는 하류를
    돌린다(신규 회차 0인 명령 소화 전용 잡과 같은 경로). 구간 밖 낱개(`admitted`)는 하류가 처리하되
    러너가 기록하는 실효 구간에는 들지 않는다 — 명령 편입 회차와 같은 취급이다.
    """

    episode_range: EpisodeRange  # 하류 노드가 볼 구간(명령 편입·이미 추출된 회차는 구간 밖 낱개)
    notice: str


@dataclass(frozen=True)
class NodeContext:
    """`run(unit, ctx)`에 주입되는 실행 컨텍스트.

    `config`는 잡 설정 스냅샷(모델 배정·임계·T — 코드 기본값 금지). 노드는 여기서 모델을
    읽어 `llm/` 클라이언트에 주입한다(러너는 llm을 import하지 않는다).
    `observer`는 관측 마커 발행 지점(trace_id 관통).
    """

    job: JobSpec
    config: JobConfigSnapshot
    observer: RunObserver


@runtime_checkable
class Node(Protocol):
    """DAG 노드(러너↔노드 계약). 픽스처 노드가 이 Protocol을 구현한다."""

    node_id: str

    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> Sequence[Unit]:
        """실행 단위 목록(결정적). 재개 시에도 전량 산출 — 스킵은 러너의 2단 검증이 거른다."""
        ...

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        """단위 실행. 산출물 쓰기는 노드가(완료 기록은 러너가 — 순서)."""
        ...

    def exists(self, unit: Unit) -> bool:
        """산출물 content-addressed 존재 검사(2단 검증의 ② — 노드가 자기 산출물 키를 안다)."""
        ...

    def verdict(self, job: JobSpec) -> Verdict:
        """종료 조건 판정(결정적). 판정 기준은·각 소유 SPEC."""
        ...
