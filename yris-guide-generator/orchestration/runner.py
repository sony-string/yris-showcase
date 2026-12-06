"""DAG 러너 코어 — 노드 순서·병렬·종료 조건 집행·`pipeline_step_state` 영속·멱등 재개·fencing.

결정론 슬라이스: 엣지(순서·분기·종료 판정)에 LLM 호출 0(제어 흐름에 LLM 판단 금지 — 이 모듈은 `llm/`을
import하지
않는다). 러너 수준 자동 재시도 0. 노드는 인터페이스로만 안다.

집행 규칙:
  - 순서: DAG 선행 준수(② 추출·②′ derive는 ① 이후 병렬 가능, ③ 정합은 ②·②′ 완료 후).
  - 단위 병렬: `_PARALLEL_UNIT_NODES`의 단위는 bounded 워커로 동시 디스패치한다. 대상 노드의
    단위는 서로 독립(delta / 뷰)이라 순서에 의미가 없고, 결과 집계·판정은 계획 순서로 되돌린다 —
    스케줄링 순서가 결과를 바꾸지 않는다. 단위가 공유 상태를 읽고-쓰는 노드는 대상이 아니다
    (`_PARALLEL_UNIT_NODES` 주석).
  - 멱등 재개(2단 검증): ① 작품 `pipeline_step_state`에 완료 기록 ② 산출물 content-addressed
    존재 — 둘 다 참일 때만 스킵(LLM 재지출 0). 기록만 있고 산출물 부재 = 드리프트 → 재실행 + 관측 마커.
  - 산출물 먼저·기록 나중: 노드가 산출물을 쓴 뒤 러너가 완료 기록(원자 트랜잭션 불요 — 멱등 흡수).
  - 차단형 미달 → 런 정지·잡 failed·경보(후속 노드 실행 0).
  - 격리-진행형: 격리분 진행. 격리율 > 전환 임계 → 차단 전환(런 정지·잡 failed·stage_states
    status=failed 승격·isolated_count 유지·경보).
  - fencing: 단위 디스패치 경계마다 자기 잡 행이 여전히 running인지 재확인 — 아니면 즉시 중단
    (치유된 구 프로세스가 이중 기록자가 되는 것 차단). step 기록도 잡 상태 가드 조건부 쓰기.
  - 취소: 단위 경계에서 취소 토큰 + 잡 행의 취소 요청 확인 → canceled 마킹·정리 종료(graceful).
    발동원은 둘(프로세스 SIGTERM · 어드민이 잡 행에 남긴 요청)이고 그 뒤 경로는 하나다.
  - 구간 좁힘: 수집이 요청 구간 뒤쪽을 이번 잡에서 빼면(`nodes.RangeNarrowing`) 하류 노드에 좁힌
    명세를 건네고 안내문을 잡 메시지 칸에 남긴다. 남은 대상이 없어도 하류는 신규 회차 0 경로로 돈다.
"""

from __future__ import annotations

from concurrent.futures import ALL_COMPLETED, FIRST_COMPLETED, Future, ThreadPoolExecutor, wait
from dataclasses import dataclass, field, replace
from enum import Enum, auto
from typing import TYPE_CHECKING, Any

from observability.trace import MarkerKind, set_current_unit

from orchestration.dag import (
    COLLECT,
    DAG,
    MAPPING_VALIDATE,
    MATERIALIZE,
    SCORE,
    TRANSLATE,
    stages_for,
    topological_order,
)
from orchestration.increment import (
    ABORT_CANCELED,
    ABORT_NOT_RUNNING,
    DELTA_CORRECT,
    PRE_VALIDATE_COMMAND_TYPES,
    DeferredFulfillment,
    admit_command_episodes,
    digest_commands,
    effective_range_from_units,
    execute_run_modes,
    finalize_deferred,
    is_source_fact_command,
)
from orchestration.job import JobStatus, JobType
from orchestration.nodes import NodeContext, TerminationCharacter
from orchestration.store import STAGE_VERDICT_UNIT_KEY, StepStatus

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping, Sequence
    from datetime import datetime

    from observability.trace import RunObserver

    from orchestration.config import JobConfigSnapshot
    from orchestration.increment import CommandDigester, RunModeTask
    from orchestration.job import JobSpec
    from orchestration.nodes import Node, RangeNarrowing, Unit, Verdict
    from orchestration.store import JobStore


# 취소 발동원별 종단 사유(문자는 같고 출처만 다르다 — RunOutcome 진단 문자열).
SIGNAL_CANCEL_REASON = "SIGTERM graceful 취소"
REQUEST_CANCEL_REASON = "취소 요청 graceful 취소(잡 행 폴링)"


class CancellationToken:
    """협조적 취소 신호. 러너가 단위 경계에서 확인한다.

    발동원은 둘이다: 프로세스 신호(SIGTERM 핸들러가 직접 트립)와 잡 행의 취소 요청(러너가 경계에서
    폴링해 트립). 둘을 **한 토큰으로 접는** 이유는 그 뒤가 완전히 같아야 하기 때문이다 — 신규 제출
    중단·제출분 드레인·canceled 종단은 발동원을 묻지 않는다. 접어 두면 폴링에서 본 취소가 그 자리에서
    한 번만 확인되고(이후 경계는 토큰만 본다) 드레인 판정도 신호 경로와 같은 값을 읽는다.
    """

    def __init__(self) -> None:
        self._canceled = False
        self._reason = SIGNAL_CANCEL_REASON

    def cancel(self, reason: str = SIGNAL_CANCEL_REASON) -> None:
        if self._canceled:
            return  # 최초 발동원을 유지한다 — 나중 신호가 앞선 취소의 출처를 덮어쓰지 않는다.
        self._canceled = True
        self._reason = reason

    @property
    def is_canceled(self) -> bool:
        return self._canceled

    @property
    def reason(self) -> str:
        """취소 종단 사유(발동원 표시 — 취소되지 않았으면 기본 신호 문구)."""
        return self._reason


# 단위를 병렬 디스패치하는 노드 — LLM-bound이면서 **단위가 진짜로 독립**인 셋이다(채점 = delta,
# 물질화 = 원어 뷰, 번역 = 번역 뷰). 물질화·번역 단위가 독립인 근거는 EN-first 위상이다: 압축
# 카드는 원어 조립만 생산하므로(같은 잡의 원어 단위끼리는 (작품×N×블록)이 겹치지 않는다) 행 경합이
# 없고, 번역 단위는 자기 잡에서 이미 확정된 원어 판을 읽기만 한다 — 노드 경계(materialize →
# translate)가 그 순서를 보장한다. 추출은 LLM-bound(실측 6분/47분)여도 대상이 아니다: 레지스트리를 공유한다
# (진입 시 스냅샷 읽기 → 종료 시 민팅 쓰기·upsert가 무조건 덮어쓰기). 병렬이면 두 회차가 같은 이름을
# 동시에 신규 민팅해 reveal_episode가 "마지막에 커밋한 워커의 회차"로 굳고(게이팅 축 오염) 교차-레인
# 충돌 판정이 통째로 유실된다 — 스냅샷이 프롬프트 컨텍스트로도 실려 민팅 직렬화만으로는 안
# 풀린다(추출 병렬화는 별도 설계 라운드). 나머지 노드는 순차 그대로 둔다: 수집·정합은 소스
# 레이트리밋·순서 있는 상태 전이가 실체라 폭을 늘려도 얻는 것이 없다.
#
# 선택을 노드 계약 속성이 아니라 러너 상수로 둔 이유: 병렬 폭은 러너의 자원 결정(모델 쿼터·DB
# 세션)이지 노드의 성질이 아니다. 노드에 플래그를 두면 8개 슬라이스가 각자 자기 노드를 병렬로
# 선언할 수 있게 되는데, 그 총합을 아는 자리는 여기뿐이다.
_PARALLEL_UNIT_NODES: frozenset[str] = frozenset({SCORE, MATERIALIZE, TRANSLATE})

# 노드 진입 전 명령 소화 구간의 경계 이름(fencing 마커 진단용 — DAG 노드가 아니다).
_DIGEST_BOUNDARY = "command_digest"
# 실행 모드(due 링크 재검증 등) 구간의 경계 이름 — 같은 이유로 DAG 노드가 아니다.
_RUN_MODE_BOUNDARY = "run_mode"


class _NodeOutcome(Enum):
    COMPLETED = auto()
    BLOCKED = auto()  # 차단형 미달·격리율 전환 → 런 정지
    CANCELED = auto()  # 협조적 취소(프로세스 신호 · 잡 행의 취소 요청)
    FENCED = auto()  # 자기 잡 행이 더는 running 아님


@dataclass
class NodeTrace:
    """노드 실행 요약(테스트 단정용)."""

    node: str
    planned: int = 0
    ran: int = 0  # node.run 호출 수
    skipped: int = 0  # 2단 스킵
    isolated: int = 0
    stage_status: StepStatus = StepStatus.PENDING
    verdict_satisfied: bool = True


@dataclass
class RunOutcome:
    """러너 실행 결과."""

    final_status: JobStatus
    traces: list[NodeTrace] = field(default_factory=list)
    reason: str | None = None
    blocked_node: str | None = None
    drift_units: list[str] = field(default_factory=list)
    digested_commands: list[str] = field(default_factory=list)
    run_modes: list[str] = field(default_factory=list)  # 실행된 증분 실행 모드 이름(케이스 35)


@dataclass
class _NodeRun:
    outcome: _NodeOutcome
    trace: NodeTrace
    reason: str | None = None


@dataclass
class _Prelude:
    """노드 루프 앞 명령 소화의 결과 — 편입 회차가 반영된 명세·문맥과 끊긴 경계(있으면)."""

    spec: JobSpec
    ctx: NodeContext
    admitted: tuple[int, ...] = ()
    boundary: _NodeOutcome | None = None


class _UnitPool:
    """런 1회의 유닛 워커 풀 — 첫 병렬 노드에서 열고 런 종료에 닫는다.

    노드마다 풀을 새로 만들면 워커 스레드가 매번 갈리는데, 스레드-로컬 PG 커넥션(`store_pg`)이
    죽은 스레드 몫만큼 남아 세션이 노드 수배로 쌓인다. 런 단위로 하나만 두면 세션 상한이
    워커 + 1(메인)로 유지되고 스레드 생성 비용도 한 번이다.
    """

    def __init__(self, workers: int) -> None:
        self._workers = workers
        self._pool: ThreadPoolExecutor | None = None

    def executor(self) -> ThreadPoolExecutor:
        if self._pool is None:
            self._pool = ThreadPoolExecutor(max_workers=self._workers, thread_name_prefix="unit")
        return self._pool

    def shutdown(self) -> None:
        """제출분을 끝까지 기다린 뒤 닫는다(런 종료 경로 전부가 이 하나를 지난다)."""
        if self._pool is not None:
            self._pool.shutdown(wait=True)
            self._pool = None


def _range_narrowing(node: Node, spec: JobSpec) -> RangeNarrowing | None:
    """노드가 좁힌 처리 구간(선택 계약 — `nodes.RangeNarrowing`). 계약을 안 가진 노드는 None."""
    probe = getattr(node, "narrowed_range", None)
    return None if probe is None else probe(spec)


def _artifact_missing(node: Node, unit: Unit) -> bool:
    """기록된 산출물이 **아예 없는가** — 드리프트(이중 상태) 판정의 축.

    `exists`와는 다른 물음이다. `exists`는 「**지금 입력으로** 만든 산출물이 있는가」(스킵 판정)라,
    상류가 정당하게 바뀌어 재생성이 필요한 자리에서도 거짓이 된다 — 그것을 드리프트로 읽으면
    정상 재생성마다 경보가 뜬다(실측: 증분 잡 하나가 39건. 새 회차의 용어가 글로서리에 붙어 과거
    경계 뷰의 입력 해시가 움직인 것이 전부였다). 경보 채널이 상시 울리면 **진짜 이중 상태가 그
    소음에 묻힌다** — 드리프트 마커의 값어치는 드물다는 데 있다.

    노드가 이 물음에 답할 수 있으면 그 답을 쓰고, 아니면 종전대로 `exists` 거짓을 드리프트로 본다
    (모르면 알리는 쪽 — 관측은 놓치는 것보다 시끄러운 편이 낫다).
    """
    probe = getattr(node, "artifact_missing", None)
    return True if probe is None else bool(probe(unit))


# 마커 detail에 실을 판정값 상한(로그 한 줄이 판정 dict 전량으로 부풀지 않게).
_DETAIL_KEYS_IN_MARKER = 6
_DETAIL_VALUE_CHARS = 60


def _render_detail(detail: Mapping[str, Any]) -> str:
    """판정값 상세를 마커 한 줄로 — 빈 상세면 빈 문자열(문면이 늘지 않는다).

    값이 긴 목록(갭 수백 개)이면 잘라 싣고 잘렸음을 남긴다. 원문은 애초에 판정에 들어오지 않는다
    (판정값 상세의 계약이 「진단 — 원문 금지」다).
    """
    if not detail:
        return ""
    parts: list[str] = []
    for key, value in list(detail.items())[:_DETAIL_KEYS_IN_MARKER]:
        text = str(value)
        if len(text) > _DETAIL_VALUE_CHARS:
            text = f"{text[:_DETAIL_VALUE_CHARS]}…({len(text)}자)"
        parts.append(f"{key}={text}")
    return " — " + " · ".join(parts)


def _tally(trace: NodeTrace, dispatched: tuple[bool, bool]) -> None:
    """단위 1건 결과를 노드 trace에 합산한다(ran/skipped/isolated — 순서 무관 집계)."""
    ran, isolated = dispatched
    trace.ran += int(ran)
    trace.skipped += int(not ran)
    trace.isolated += int(isolated)


def _reap(
    pending: dict[Future, int], results: dict[int, tuple[bool, bool] | None], *, drain: bool
) -> None:
    """완료된 단위 future를 결과 표로 옮긴다. `drain`이면 제출분 전량을 기다린다.

    단위 예외는 그대로 올린다(예외 삼키기 금지) — 남은 제출분은 런 종료의 풀 shutdown이 기다린다.
    단위 자체의 실패는 여기 오지 않는다(`_dispatch_unit`이 격리로 기록한다).
    """
    if not pending:
        return
    done, _ = wait(list(pending), return_when=ALL_COMPLETED if drain else FIRST_COMPLETED)
    for future in done:
        results[pending.pop(future)] = future.result()


class DagRunner:
    """잡이 이미 `running`인 상태에서 DAG를 집행하고 종단(succeeded|failed|canceled)으로 전이."""

    def __init__(
        self,
        *,
        store: JobStore,
        nodes: Mapping[str, Node],
        digesters: Mapping[str, CommandDigester],
        clock: Callable[[], datetime],
        dag: Mapping[str, object] = DAG,
        run_modes: Mapping[str, RunModeTask] | None = None,
    ) -> None:
        self._store = store
        self._nodes = nodes
        self._digesters = digesters
        self._clock = clock
        self._dag = dag
        # 증분 잡 실행 모드(due 링크 재검증). 미주입 = 배선 없음(빈 매핑).
        # 진리값 검사(`or`)는 지연 조립 매핑의 __len__을 생성 시점에 점화시킨다 — 생성자는
        # 재료를 건드리지 않아야 조립 결손이 실행 착지점(lifecycle의 try) 안에서 터진다.
        self._run_modes: Mapping[str, RunModeTask] = run_modes if run_modes is not None else {}

    def run(
        self,
        spec: JobSpec,
        config: JobConfigSnapshot,
        observer: RunObserver,
        cancel_token: CancellationToken | None = None,
    ) -> RunOutcome:
        """DAG 집행 1회. 유닛 워커 풀은 **런 수명**이라 어느 종료 경로로 나가도 여기서 닫힌다."""
        pool = _UnitPool(config.unit_workers)
        self._entered: list[str] = []
        try:
            return self._run_dag(spec, config, observer, cancel_token, pool)
        finally:
            pool.shutdown()
            self._end_job(spec, observer)

    def _end_job(self, spec: JobSpec, observer: RunObserver) -> None:
        """잡 마감 훅 — 이번 잡에서 계획에 들어간 노드가 `on_job_end`를 가지면 부른다(성공·실패·취소·예외
        모두).

        노드가 잡 수명으로 연 것을 잡이 어느 경로로 끝나든 닫게 하는 자리다 — 물질화는 잡 정책 스냅숏을 여기서
        대조하며 닫는다(번역 판정까지 못 간 잡도 그 사이 저장이 옮긴 공개 회차를 기록한다). 훅의 실패는 경보
        표지로만 남기고, 이미 정해진 종단·사유는 바꾸지 않는다.
        """
        for node_id in self._entered:
            hook = getattr(self._nodes[node_id], "on_job_end", None)
            if hook is None:
                continue
            try:
                hook(spec)
            except Exception as exc:
                observer.mark(
                    MarkerKind.NODE_EXCEPTION, subject=node_id, detail=f"job_end:{type(exc).__name__}"
                )

    def _run_dag(
        self,
        spec: JobSpec,
        config: JobConfigSnapshot,
        observer: RunObserver,
        cancel_token: CancellationToken | None,
        pool: _UnitPool,
    ) -> RunOutcome:
        token = cancel_token or CancellationToken()
        ctx = NodeContext(job=spec, config=config, observer=observer)
        traces: list[NodeTrace] = []
        drift_units: list[str] = []
        digested: list[str] = []
        run_modes: list[str] = []
        collect_units: Sequence[Unit] = ()

        live = self._live_check(spec, token, observer)
        # 파급 완결 마킹 장부 — 재물질화 유발·대상 0 판별 명령은 물질화 통과 뒤에 마킹한다.
        # 잡이 그 전에 끊기면 담긴 명령은 미소화 잔존이라 다음 증분 잡이 재소화한다(멱등).
        deferred = DeferredFulfillment()

        digest_failed: list = []  # 사실만 반영 잡의 소화 실패 명령(나머지를 반영한 뒤 잡을 실패로 닫는다)
        prelude = self._digest_before_nodes(
            spec, config, ctx, token, observer, live, deferred, digested, run_modes, digest_failed
        )
        # 명령이 끌어온 편입 회차(`admitted`) — 실효 구간 기록에서 뺀다(신규 회차가 아니다).
        spec, ctx, admitted = prelude.spec, prelude.ctx, prelude.admitted
        if prelude.boundary is not None:
            return self._terminate(
                spec, observer, token, traces, prelude.boundary, drift_units, digested, run_modes
            )

        # 노드가 좁힌 처리 구간의 안내문(수집이 위키 줄거리 부실 회차를 뺐을 때) — 잡 메시지 칸에 실린다.
        notice: str | None = None
        for node_id in topological_order():
            # 단위 디스패치 경계 — 취소·fencing 재확인.
            boundary = self._boundary(spec, token, observer, node_id)
            if boundary is not None:
                return self._terminate(
                    spec, observer, token, traces, boundary, drift_units, digested, run_modes,
                    notice=notice,
                )

            # 건너뛰는 단계는 매핑 명령 선행 소화보다 앞에서 끊는다 — 그 소화는 곧바로 완료 마킹이라, 매핑
            # 검증을 돌지 않는 잡이 소화하면 확정이 어느 검증에도 실리지 않은 채 명령만 닫힌다.
            if self._skip_stage(spec, node_id, traces):
                continue

            # ②′ 진입 전 자막 확정 명령 선행 소화(잡 유형 불문 — 매핑 교정·부재 확정 2종).
            if node_id == MAPPING_VALIDATE:
                digested += [
                    str(cid)
                    for cid in digest_commands(
                        self._store,
                        ctx,
                        self._digesters,
                        observer,
                        self._clock(),
                        scope=None,
                        types=list(PRE_VALIDATE_COMMAND_TYPES),
                        live=live,
                    )
                ]

            node = self._nodes[node_id]
            self._entered.append(node_id)
            # 계획 산출도 판정과 같은 백스톱을 둔다 — 여기서 예외가 새면 러너를 통째로 빠져나가
            # 잡이 running에 고착하고, 「작품당 활성 잡 1」이 그 작품의 후속 제출을 stale 창 동안
            # 전부 거부한다. 계획은 저장소·설정을 읽는 자리라 결손·드리프트로 던질 수 있다.
            try:
                planned = list(node.plan(spec, config))
            except Exception as exc:
                observer.mark(
                    MarkerKind.NODE_EXCEPTION, subject=node_id, detail=f"plan:{type(exc).__name__}"
                )
                self._record_stage(spec, node_id, StepStatus.FAILED, {"plan_error": True}, 0)
                return self._terminate(
                    spec,
                    observer,
                    token,
                    traces,
                    _NodeOutcome.BLOCKED,
                    drift_units,
                    digested,
                    run_modes,
                    reason=f"계획 예외 차단: {node_id}",
                    blocked_node=node_id,
                    notice=notice,
                )
            if node_id == COLLECT:
                collect_units = planned

            result = self._run_node(
                node, node_id, planned, ctx, spec, config, token, drift_units, pool
            )
            traces.append(result.trace)
            if result.outcome is not _NodeOutcome.COMPLETED:
                return self._terminate(
                    spec, observer, token, traces, result.outcome, drift_units, digested, run_modes,
                    reason=result.reason, blocked_node=node_id, notice=notice,
                )
            if node_id != COLLECT:
                continue
            narrowing = _range_narrowing(node, spec)
            if narrowing is None:
                continue
            # 수집이 요청 구간 뒤쪽을 뺐다 — 하류 노드는 전부 명세의 구간으로 계획하므로 명세를 갈아
            # 끼우는 것이 곧 전파다(명령 편입과 같은 자리·같은 방식). 안내문은 잡이 어느 종단으로 가든
            # 잡 메시지 칸에 남는다 — 요청보다 적게 만든 잡이 말없이 끝나면 사람은 그 이유를 볼 곳이 없다.
            # 좁힌 구간이 공집합이어도 하류를 그대로 돌린다: 신규 회차 0인 명령 소화 전용 잡과 같은
            # 경로라 추출·자막은 0단위로 지나가고 물질화는 소화된 명령이 건드린 뷰만 다시 만든다. 여기서
            # 끝내면 물질화를 기다리는 명령(재번역·delta 교정)이 앞 절반만 실행된 채 미소화로 남고, 위키가
            # 채워질 때까지 매 잡이 같은 자리에서 끝나 그 명령은 영영 뷰에 닿지 않는다.
            notice = narrowing.notice
            observer.mark(MarkerKind.RANGE_NARROWED, subject=str(spec.job_id), detail=notice)
            spec = replace(spec, episode_range=narrowing.episode_range)
            if spec.job_type == JobType.INCREMENTAL:
                # 재생성 명령이 가리킨 회차가 좁힘으로 구간 밖이 됐으면 다시 편입한다 — 편입은 요청 구간
                # 밖 대상만 끌어오므로, 요청 구간 안이던 대상은 위의 편입을 지나쳤다. 안 하면 그 명령은
                # 대상 회차를 하나도 처리하지 않은 채 물질화 통과로 소화 완료가 된다.
                spec = replace(
                    spec,
                    episode_range=spec.episode_range.admitting(
                        admit_command_episodes(self._store, spec, observer)
                    ),
                )
            # 실효 구간 기록에서 뺄 회차 = 명령 편입 + 수집이 남긴 이미 추출된 회차(좁힌 구간 밖 낱개).
            admitted = tuple(sorted({*admitted, *spec.episode_range.admitted}))
            ctx = NodeContext(job=spec, config=config, observer=observer)

        # 전 노드 완료(물질화 포함) → 파급 완결분 소화 마킹("파급 작업이 그 잡 안에서 완결된 뒤").
        # 여기까지 오지 못한 잡은 이 명령들을 미소화로 남긴다(다음 잡 재시도 — 감사 이력 단일).
        digested += [
            str(cid)
            for cid in finalize_deferred(self._store, deferred, self._clock(), observer, live=live)
        ]
        if digest_failed:
            # 나머지 명령은 다 반영하고 완료까지 표시한 뒤 잡만 실패로 닫는다 — 성공으로 닫으면 소화 실패가
            # 마커 속에 묻혀, 승인을 막고 있는 대기 명령을 어드민이 잡 결과에서 볼 수 없다.
            reason = f"원천 사실 명령 소화 실패 {len(digest_failed)}건"
            return self._terminate(
                spec, observer, token, traces, _NodeOutcome.BLOCKED, drift_units, digested, run_modes,
                reason=reason, notice=notice,
            )
        return self._succeed(
            spec, traces, collect_units, admitted, drift_units, digested, run_modes, notice=notice
        )

    def _digest_before_nodes(
        self,
        spec: JobSpec,
        config: JobConfigSnapshot,
        ctx: NodeContext,
        token: CancellationToken,
        observer: RunObserver,
        live: Callable[[], str | None],
        deferred: DeferredFulfillment,
        digested: list[str],
        run_modes: list[str],
        digest_failed: list,
    ) -> _Prelude:
        """노드 루프 앞의 명령 소화(증분 잡·사실만 반영 잡). 경계에서 끊기면 그 outcome을 싣는다."""
        # 증분 잡: command_scope 명령 유형별 소화 디스패치(증분 실행 모드).
        # 소화는 **잡 유효성 확인 뒤에만** 시작한다 — 이 검사가 없으면 취소된 잡·치유로 failed 전환된
        # 좀비 런이 첫 노드 경계에 닿기도 전에 명령을 소비하고 fulfilled까지 커밋한다.
        if spec.job_type == JobType.INCREMENTAL:
            boundary = self._boundary(spec, token, observer, _DIGEST_BOUNDARY)
            if boundary is not None:
                return _Prelude(spec, ctx, boundary=boundary)
            # 회차 편입은 **소화·계획보다 앞**이다: 노드 plan이 명세의 구간을 읽으므로, 명세가 굳은
            # 뒤에 편입하면 그 잡에서는 아무 일도 일어나지 않는다(재료 소실이 다음 잡으로 밀린다).
            admitted = admit_command_episodes(self._store, spec, observer)
            if admitted:
                spec = replace(spec, episode_range=spec.episode_range.admitting(admitted))
                # 소화기·노드가 **같은 명세**를 본다 — 소화기가 보는 잡과 실제로 도는 잡이 갈리면
                # 편입 회차가 소화 판정의 시야 밖에 남는다.
                ctx = NodeContext(job=spec, config=config, observer=observer)
            digested += [
                str(cid)
                for cid in digest_commands(
                    self._store,
                    ctx,
                    self._digesters,
                    observer,
                    self._clock(),
                    scope=spec.command_scope,
                    types=None,
                    live=live,
                    deferred=deferred,
                )
            ]
            # 실행 모드(due 링크 재검증 — "매 실행마다 포함"). 명령 소화 **뒤**에
            # 두는 이유: 이번 잡에서 수기 입력·승인된 링크(검증 이력 없음 = due)가 같은 잡에서 곧바로
            # 생존 확인을 받는다. 신규 회차 0·명령 0인 스케줄 재검증 잡(케이스 35)의 실체가 이 구간이다.
            boundary = self._boundary(spec, token, observer, _RUN_MODE_BOUNDARY)
            if boundary is not None:
                return _Prelude(spec, ctx, admitted, boundary)
            run_modes += execute_run_modes(self._run_modes, ctx, observer, live=live)
            return _Prelude(spec, ctx, admitted)
        if spec.job_type == JobType.FACT_APPLY:
            boundary = self._digest_source_facts(
                spec, ctx, token, observer, live, deferred, digested, digest_failed
            )
            return _Prelude(spec, ctx, boundary=boundary)
        return _Prelude(spec, ctx)

    def _digest_source_facts(
        self,
        spec: JobSpec,
        ctx: NodeContext,
        token: CancellationToken,
        observer: RunObserver,
        live: Callable[[], str | None],
        deferred: DeferredFulfillment,
        digested: list[str],
        failed: list,
    ) -> _NodeOutcome | None:
        """사실만 반영 잡의 명령 소화 — 원천 사실 명령만(어느 화면에서 걸었든). 중단이면 그 outcome.

        회차를 끌어들이지 않는다: 이 잡은 수집·추출을 돌지 않아 끌어온 회차를 처리할 단계가 없다. 실행 모드도
        돌지 않는다(외부 링크 재검증은 사실 반영과 무관하다). 고르지 않은 명령은 건드리지 않고 다음 증분 잡이
        소화한다.
        """
        boundary = self._boundary(spec, token, observer, _DIGEST_BOUNDARY)
        if boundary is not None:
            return boundary
        digested += [
            str(cid)
            for cid in digest_commands(
                self._store,
                ctx,
                self._digesters,
                observer,
                self._clock(),
                scope=None,
                types=(DELTA_CORRECT,),
                live=live,
                deferred=deferred,
                failed=failed,
                select=is_source_fact_command,
            )
        ]
        return None

    def _skip_stage(self, spec: JobSpec, node_id: str, traces: list[NodeTrace]) -> bool:
        """잡 유형이 돌지 않는 단계면 실행 없이 완료 행만 남기고 참을 돌려준다.

        행을 남기는 이유: 없으면 잡 상태 뷰가 그 단계를 미완으로 읽어 도는 잡의 현재 단계를 collect로
        가리킨다.
        """
        allowed = stages_for(spec.job_type)
        if allowed is None or node_id in allowed:
            return False
        skipped = {"skipped_by_job_type": getattr(spec.job_type, "value", spec.job_type)}
        self._record_stage(spec, node_id, StepStatus.DONE, skipped, 0)
        traces.append(NodeTrace(node=node_id, stage_status=StepStatus.DONE))
        return True

    def _succeed(
        self,
        spec: JobSpec,
        traces: list[NodeTrace],
        collect_units: Sequence[Unit],
        admitted: tuple[int, ...],
        drift_units: list[str],
        digested: list[str],
        run_modes: list[str],
        *,
        notice: str | None,
    ) -> RunOutcome:
        """succeeded 종단. 실효 구간 = collect 신규 회차(부분 재물질화·명령 편입 제외).

        안내문은 잡 행의 `failure_reason`에 싣는다 — 어드민이 잡 메시지로 읽는 칸이 그것 하나다(칸
        이름과 달리 이 경로의 값은 실패가 아니라 「요청보다 적게 처리했다」는 안내다).
        """
        effective = effective_range_from_units(collect_units, exclude=admitted)
        self._store.transition_job(
            spec.job_id,
            expected=JobStatus.RUNNING,
            to=JobStatus.SUCCEEDED,
            at=self._clock(),
            failure_reason=notice,
            effective_range=effective,
            finished=True,
        )
        return RunOutcome(
            final_status=JobStatus.SUCCEEDED,
            traces=traces,
            reason=notice,
            drift_units=drift_units,
            digested_commands=digested,
            run_modes=run_modes,
        )

    # ── 노드 실행 ───────────────────────────────────────────────────
    def _run_node(
        self,
        node: Node,
        node_id: str,
        planned: Sequence[Unit],
        ctx: NodeContext,
        spec: JobSpec,
        config: JobConfigSnapshot,
        token: CancellationToken,
        drift_units: list[str],
        pool: _UnitPool,
    ) -> _NodeRun:
        trace = NodeTrace(node=node_id, planned=len(planned))
        workers = config.unit_workers if node_id in _PARALLEL_UNIT_NODES else 1
        try:
            if workers > 1 and len(planned) > 1:
                aborted = self._dispatch_parallel(
                    node, node_id, planned, ctx, spec, token, drift_units, trace, pool, workers
                )
            else:
                aborted = self._dispatch_serial(
                    node, node_id, planned, ctx, spec, token, drift_units, trace
                )
        except Exception as exc:
            if not getattr(exc, "aborts_run", False):
                raise
            # 런 중단 사유를 그대로 실어 잡을 세운다 — 사유가 실패 기록에 남아야 다음 사람이
            # 「예산이 모자랐다」와 「산출이 나빴다」를 구별한다.
            self._record_stage(spec, node_id, StepStatus.FAILED, {"aborted": type(exc).__name__}, 0)
            trace.stage_status = StepStatus.FAILED
            return _NodeRun(
                _NodeOutcome.BLOCKED, trace, reason=f"런 중단({type(exc).__name__}): {node_id}"
            )
        if aborted is not None:
            return _NodeRun(aborted, trace)

        # 종료 조건 판정·집행. verdict 자체가 던지면 fail-loud 차단(예외 삼키기 금지).
        try:
            verdict = node.verdict(spec)
        except Exception as exc:
            ctx.observer.mark(
                MarkerKind.NODE_EXCEPTION, subject=node_id, detail=f"verdict:{type(exc).__name__}"
            )
            self._record_stage(spec, node_id, StepStatus.FAILED, {"verdict_error": True}, 0)
            trace.stage_status = StepStatus.FAILED
            return _NodeRun(_NodeOutcome.BLOCKED, trace, reason=f"판정 예외 차단: {node_id}")
        return self._enforce_verdict(node_id, verdict, trace, spec, config, ctx)

    def _dispatch_serial(
        self,
        node: Node,
        node_id: str,
        planned: Sequence[Unit],
        ctx: NodeContext,
        spec: JobSpec,
        token: CancellationToken,
        drift_units: list[str],
        trace: NodeTrace,
    ) -> _NodeOutcome | None:
        """단위 순차 디스패치 — 경계 확인 → 1건 실행 → 집계. 중단 사유가 있으면 그 outcome."""
        for unit in planned:
            boundary = self._boundary(spec, token, ctx.observer, node_id)
            if boundary is not None:
                return boundary
            dispatched = self._dispatch_unit(node, unit, ctx, spec, drift_units)
            if dispatched is None:
                return self._mark_fenced(ctx, unit.key)
            _tally(trace, dispatched)
        return None

    def _dispatch_parallel(
        self,
        node: Node,
        node_id: str,
        planned: Sequence[Unit],
        ctx: NodeContext,
        spec: JobSpec,
        token: CancellationToken,
        drift_units: list[str],
        trace: NodeTrace,
        pool: _UnitPool,
        workers: int,
    ) -> _NodeOutcome | None:
        """단위 bounded 병렬 디스패치 — 제출 전 경계 확인 + 제출분 드레인.

        경계(취소·fencing)는 **제출 전에만** 본다: 이미 워커에 넘어간 단위를 도중에 끊으면 산출물은
        쓰였는데 단계 기록이 없는 상태(드리프트)를 우리가 만드는 셈이라, 신규 제출만 멈추고 제출분은
        끝까지 기다린다(드레인). 그래서 중단 시에도 종료 문자는 순차 경로와 같다 — 취소는 canceled,
        fencing은 failed, 그 사이 완료분은 자기 단계 행을 남긴다(재제출 시 그만큼 스킵된다).

        집계는 **계획 순서**로 되돌린다: trace 카운터는 합이라 순서 무관이지만 드리프트 목록은
        순서가 보이는 산출물이고, 완료 순서를 그대로 실으면 같은 입력이 잡마다 다른 목록을 낸다.
        """
        results: dict[int, tuple[bool, bool] | None] = {}
        drifts: dict[int, list[str]] = {}
        boundary: _NodeOutcome | None = None
        executor = pool.executor()
        pending: dict[Future, int] = {}
        for index, unit in enumerate(planned):
            boundary = self._boundary(spec, token, ctx.observer, node_id)
            if boundary is not None:
                break
            drifts[index] = []
            future = executor.submit(self._dispatch_unit, node, unit, ctx, spec, drifts[index])
            pending[future] = index
            if len(pending) >= workers:
                _reap(pending, results, drain=False)
        _reap(pending, results, drain=True)

        fenced: str | None = None
        for index in sorted(results):
            drift_units.extend(drifts[index])
            dispatched = results[index]
            if dispatched is None:
                fenced = fenced or planned[index].key
                continue
            _tally(trace, dispatched)
        if fenced is not None:
            # fencing이 경계 판정보다 앞선다 — 조건부 쓰기 거부는 "이 잡은 더는 내 것이 아니다"의
            # 확증이고, 취소·비running 경계는 같은 사실의 사후 관측이다.
            return self._mark_fenced(ctx, fenced)
        return boundary

    def _mark_fenced(self, ctx: NodeContext, unit_key: str) -> _NodeOutcome:
        # fencing — 조건부 쓰기 실패(잡이 더는 running 아님).
        ctx.observer.mark(
            MarkerKind.FENCING_ABORT, subject=unit_key, detail="step 조건부 쓰기 거부"
        )
        return _NodeOutcome.FENCED

    def _dispatch_unit(
        self,
        node: Node,
        unit: Unit,
        ctx: NodeContext,
        spec: JobSpec,
        drift_units: list[str],
    ) -> tuple[bool, bool] | None:
        """단위 1건 디스패치. 반환 (ran, isolated) 또는 None(fencing 조건부 쓰기 실패).

        2단 검증: ① 작품 완료 기록 ② 산출물 존재. 둘 다 참 → 스킵(LLM 재지출 0).
        """
        completed = self._store.latest_completed_unit(spec.anime_id, unit.node, unit.key)
        # 산출물 존재 검사도 예외를 낼 수 있다(저장소 접속·표시명 결손 등). 새어 나가면 러너를
        # 빠져나가 잡이 running에 고착하므로, 모르면 **없는 것으로 보고 재실행**한다 — 재실행은
        # content-addressed 멱등이라 손해가 재지출뿐이고, 고착은 그 작품의 운영을 멈춘다.
        try:
            output_exists = node.exists(unit)
        except Exception as exc:
            ctx.observer.mark(
                MarkerKind.DRIFT, subject=unit.key, detail=f"exists:{type(exc).__name__}"
            )
            output_exists = False
        if completed is not None and output_exists:
            # 스킵 — 이 잡의 완료 기록만 남긴다(기존 산출물 참조, 멱등). 진단도 함께 승계한다 —
            # 행 키에 job_id가 들어 스킵은 항상 새 행이라, 안 실으면 증분·재개 잡(스킵이 지배적인
            # 정상 경로)의 진단이 전량 공백이 된다(반증 확인).
            ok = self._store.upsert_step(
                job_id=spec.job_id,
                anime_id=spec.anime_id,
                node=unit.node,
                unit_key=unit.key,
                status=StepStatus.DONE,
                at=self._clock(),
                output_hash=completed.output_hash,
                isolated=completed.isolated,
                detail=dict(completed.detail),
            )
            return (False, completed.isolated) if ok else None

        if completed is not None and not output_exists and _artifact_missing(node, unit):
            # 드리프트(기록 done·산출물 부재) → 재실행 + 관측 마커(이중 상태 금지).
            drift_units.append(unit.key)
            ctx.observer.mark(MarkerKind.DRIFT, subject=unit.key, detail="기록 done·산출물 부재")

        # 실행 — 산출물 먼저(노드), 완료 기록 나중(러너). 재실행이어도 content-addressed 멱등이 흡수.
        # 유닛 채널(스레드-로컬) — 이 실행에서 나가는 LLM 콜 레코드가 유닛 좌표를 실어(관측 루프
        # 컨테이너의 축), 병렬 디스패치에서 교차 나열된 트레이스를 유닛 단위로 되접는다.
        set_current_unit(unit.key)
        try:
            result = node.run(unit, ctx)
        except Exception as exc:
            if getattr(exc, "aborts_run", False):
                # **런 전체의 가정이 깨진 예외**(콜 예산 소진 등)는 단위 격리로 흡수하지 않는다.
                # 흡수하면 그 사유가 「그 단위가 실패했다」로 위장되고, 남은 단위가 같은 이유로 줄줄이
                # 실패해 격리율 차단으로 나타난다 — 무엇 때문에 멈췄는지가 사라진다(실측: 예산 소진이
                # 「번역 실패」 168건으로 보였다). 여기서 올려 보내면 노드가 중단 사유와 함께 세운다.
                ctx.observer.mark(
                    MarkerKind.NODE_EXCEPTION, subject=unit.key, detail=f"abort:{type(exc).__name__}"
                )
                raise
            # 그 단위를 실패·격리로 기록하고(조건부 쓰기 가드 유지), 이후 노드 verdict가 승격 판정
            # (격리-진행/차단)한다. 원문 비저장: 예외 메시지(원문 유입 가능)는 넣지 않고 타입명만 남긴다.
            recorded = self._store.upsert_step(
                job_id=spec.job_id,
                anime_id=spec.anime_id,
                node=unit.node,
                unit_key=unit.key,
                status=StepStatus.FAILED,
                at=self._clock(),
                isolated=True,
                detail={"error": type(exc).__name__},  # 원문 비저장 — 타입명만(마커와 같은 규율).
            )
            ctx.observer.mark(
                MarkerKind.NODE_EXCEPTION, subject=unit.key, detail=f"run:{type(exc).__name__}"
            )
            return (True, True) if recorded else None
        finally:
            set_current_unit(None)  # 워커 스레드 재사용 — 다음 유닛에 좌표가 새지 않게.
        ok = self._store.upsert_step(
            job_id=spec.job_id,
            anime_id=spec.anime_id,
            node=unit.node,
            unit_key=unit.key,
            status=StepStatus.DONE,
            at=self._clock(),
            output_hash=result.output_hash,
            isolated=result.isolated,
            # 노드 진단의 유일한 영속 지점 — 종전에는 여기서 버려져 15곳의 detail이 전량 소실됐다.
            # 스킵 경로는 detail을 안 넘긴다(None = 기존 값 유지 — 과거 진단을 지우지 않는다).
            detail=dict(result.detail),
        )
        return (True, result.isolated) if ok else None

    def _enforce_verdict(
        self,
        node_id: str,
        verdict: Verdict,
        trace: NodeTrace,
        spec: JobSpec,
        config: JobConfigSnapshot,
        ctx: NodeContext,
    ) -> _NodeRun:
        trace.verdict_satisfied = verdict.satisfied
        verdict_json = {
            "character": verdict.character.value,
            "satisfied": verdict.satisfied,
            "isolated_count": verdict.isolated_count,
            "isolation_denominator": verdict.isolation_denominator,
            "isolation_ratio": verdict.isolation_ratio,
            # 판정값 상세를 함께 남긴다. 노드는 이미 이걸 산출하는데 러너가 버리고 있었다 — 그래서
            # 차단 기록에 「미달」만 남고 **무엇이 미달인지**가 어디에도 없었다(실측: 진격의 거인
            # 수집 차단의 원인을 알아내는 데 DB의 축 테이블을 직접 뒤져야 했다). 준비 단계는 관측
            # 마커를 올릴 통로가 없어 판정이 유일한 보고 채널인데, 그 채널이 비어 있던 셈이다.
            **({"detail": dict(verdict.detail)} if verdict.detail else {}),
        }

        if verdict.character is TerminationCharacter.BLOCKING and not verdict.satisfied:
            self._record_stage(spec, node_id, StepStatus.FAILED, verdict_json, verdict.isolated_count)
            trace.stage_status = StepStatus.FAILED
            ctx.observer.mark(
                MarkerKind.BLOCKING_STOP,
                subject=node_id,
                detail=f"차단형 종료 조건 미달{_render_detail(verdict.detail)}",
            )
            return _NodeRun(_NodeOutcome.BLOCKED, trace, reason=f"차단형 미달: {node_id}")

        if verdict.character is TerminationCharacter.ISOLATE_PROCEED:
            threshold = config.transition_ratio_for(node_id)
            if verdict.isolation_ratio > threshold:
                # 차단 전환 — status=failed 승격·isolated_count 유지(정합).
                self._record_stage(
                    spec, node_id, StepStatus.FAILED, verdict_json, verdict.isolated_count
                )
                trace.stage_status = StepStatus.FAILED
                ctx.observer.mark(
                    MarkerKind.ISOLATION_TRANSITION,
                    subject=node_id,
                    detail=f"격리율 {verdict.isolation_ratio:.3f} > 임계 {threshold:.3f}",
                )
                return _NodeRun(
                    _NodeOutcome.BLOCKED, trace, reason=f"격리율 전환 차단: {node_id}"
                )
            if verdict.isolated_count > 0:
                ctx.observer.mark(
                    MarkerKind.ISOLATION,
                    subject=node_id,
                    detail=f"격리 {verdict.isolated_count}건(비차단)",
                )

        # done — 격리해도 상태는 done(격리는 상태가 아님, stage_states 정의).
        self._record_stage(spec, node_id, StepStatus.DONE, verdict_json, verdict.isolated_count)
        trace.stage_status = StepStatus.DONE
        return _NodeRun(_NodeOutcome.COMPLETED, trace)

    def _record_stage(
        self,
        spec: JobSpec,
        node_id: str,
        status: StepStatus,
        verdict_json: dict,
        isolated_count: int,
    ) -> None:
        self._store.upsert_step(
            job_id=spec.job_id,
            anime_id=spec.anime_id,
            node=node_id,
            unit_key=STAGE_VERDICT_UNIT_KEY,
            status=status,
            at=self._clock(),
            verdict_json=verdict_json,
            isolated_count=isolated_count,
        )

    # ── 경계 가드·종단 처리 ─────────────────────────────────────────
    def _live_check(
        self, spec: JobSpec, token: CancellationToken, observer: RunObserver
    ) -> Callable[[], str | None]:
        """잡 유효성 확인기(취소 검사 + 잡 행 running 재확인) — 명령 소화가 경계마다 호출한다.

        `_boundary`와 같은 판정을 쓰되 종단 outcome 대신 중단 사유만 낸다(유효하면 None): 소화 중단은
        런 종단이 아니라 **그 명령의 미소화 잔존**이고(비차단), 런 종단은 곧이어 오는 노드 경계
        검사가 결정한다. 사유를 구분해 넘기는 건 취소(graceful)를 fencing 경보로 오분류하지 않기
        위해서다.
        """

        def _live() -> str | None:
            if self._canceled(spec, token, observer):
                return ABORT_CANCELED
            job = self._store.get_job(spec.job_id)
            if job is None or job.status != JobStatus.RUNNING:
                return ABORT_NOT_RUNNING
            return None

        return _live

    def _canceled(
        self, spec: JobSpec, token: CancellationToken, observer: RunObserver
    ) -> bool:
        """취소 확인 — 프로세스 신호(토큰)와 잡 행의 취소 요청을 한자리에서 본다.

        요청을 보면 **토큰을 트립한다**: 그 뒤의 경계·드레인 판정이 신호 경로와 같은 한 축을 읽게
        되고, 확인된 다음부터는 폴링이 더 나가지 않는다(경계당 조회 1회, 확인 후 0회). 관측 마커는
        그 한 번에만 실린다 — 런이 중간에 멎은 이유가 로그에 없으면 조용한 정지가 된다.
        """
        if token.is_canceled:
            return True
        request = self._store.cancel_request(spec.job_id)
        if request is None:
            return False
        token.cancel(REQUEST_CANCEL_REASON)
        requester = request.requested_by or "미지정"
        observer.mark(
            MarkerKind.CANCEL_REQUESTED,
            subject=str(spec.job_id),
            detail=f"단위 경계에서 취소 요청 확인 — 요청자 {requester}",
        )
        return True

    def _boundary(
        self,
        spec: JobSpec,
        token: CancellationToken,
        observer: RunObserver,
        node_id: str,
    ) -> _NodeOutcome | None:
        """단위/노드 경계 가드. 취소·fencing이면 종단 outcome, 정상이면 None."""
        if self._canceled(spec, token, observer):
            return _NodeOutcome.CANCELED
        job = self._store.get_job(spec.job_id)
        if job is None or job.status != JobStatus.RUNNING:
            observer.mark(
                MarkerKind.FENCING_ABORT,
                subject=str(spec.job_id),
                detail=f"단위 경계 재확인 실패({node_id}) — 잡 비running",
            )
            return _NodeOutcome.FENCED
        return None

    def _terminate(
        self,
        spec: JobSpec,
        observer: RunObserver,
        token: CancellationToken,
        traces: list[NodeTrace],
        outcome: _NodeOutcome,
        drift_units: list[str],
        digested: list[str],
        run_modes: list[str],
        *,
        reason: str | None = None,
        blocked_node: str | None = None,
        notice: str | None = None,
    ) -> RunOutcome:
        if outcome is _NodeOutcome.CANCELED:
            self._store.transition_job(
                spec.job_id,
                expected=JobStatus.RUNNING,
                to=JobStatus.CANCELED,
                at=self._clock(),
                finished=True,
            )
            return RunOutcome(
                final_status=JobStatus.CANCELED,
                traces=traces,
                # 발동원만 다르고 종단은 하나다 — 사유 문자열이 그 출처를 남긴다(신호 / 요청).
                reason=token.reason,
                drift_units=drift_units,
                digested_commands=digested,
                run_modes=run_modes,
            )
        if outcome is _NodeOutcome.FENCED:
            # fencing: 잡 상태는 이미 타자(자기 치유·취소)가 결정 — 여기서 전이하지 않는다.
            return RunOutcome(
                final_status=JobStatus.FAILED,
                traces=traces,
                reason="fencing 중단(이중 기록자 차단)",
                drift_units=drift_units,
                digested_commands=digested,
                run_modes=run_modes,
            )
        # BLOCKED — 잡 failed 마킹(후속 노드 실행 0). 스테이지 실패는 _enforce_verdict가 기록.
        # 수집이 구간을 좁힌 뒤 하류에서 멈췄으면 그 안내문을 사유 뒤에 붙인다(같은 칸이 유일한 잡 메시지다).
        if notice:
            reason = f"{reason} · {notice}" if reason else notice
        self._store.transition_job(
            spec.job_id,
            expected=JobStatus.RUNNING,
            to=JobStatus.FAILED,
            at=self._clock(),
            failure_reason=reason,
            finished=True,
        )
        return RunOutcome(
            final_status=JobStatus.FAILED,
            traces=traces,
            reason=reason,
            blocked_node=blocked_node,
            drift_units=drift_units,
            digested_commands=digested,
            run_modes=run_modes,
        )
