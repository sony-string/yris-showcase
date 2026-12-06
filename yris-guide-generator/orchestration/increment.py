"""증분 실행 모드 — 시작점 산출·실효 구간·회차 편입·명령 소화 디스패치(증분 절).

- **시작점 산출**: 그 작품 `succeeded` 잡들의 실효 구간 끝 최댓값 + 1. succeeded
  이력 0이면 명시 거부(온보딩 미완). 실패 잡의 미완 구간은 새 구간에 자연 포섭되고 완료분은
  멱등 스킵이 이중 작업을 막는다(케이스 17).
- **실효 구간**: 잡이 실제 처리한 **신규 회차** 범위(min~max 통산 회차). 신규 회차 0(명령 소화
  전용)은 공집합으로 기록해 시작점 산출 모수에서 제외한다(케이스 18). 명령이 끌어온 편입 회차는
  신규 회차가 아니므로 이 산출에서 뺀다(`admit_command_episodes` 참조).
- **회차 편입**: 재생성 명령이 가리키는 경계가 이번 잡의 실효 구간 밖이면 그 회차를 실행 대상에
  편입한다 — 뷰만 다시 접어서는 복원되지 않는 「재료(delta) 소실」을 같은 잡 안에서 되살린다.
- **명령 소화 디스패치**: `review_command`를 유형별 소화기로 디스패치·소화 마킹. 부분 실패는
  실패 명령만 미소화 잔존(다음 증분 잡 재시도) + 관측 마커 — 전체 잡 실패로 승격하지 않는다(비차단).
- **실행 모드 디스패치**: 증분 잡 매 실행에 포함되는 작업(due 링크 재검증).
  별도 파라미터 채널이 없으므로 **신규 회차 0·명령 0 잡도 빈 잡이 아니다**(케이스 35). 러너는
  배선만 하고 내용은 소유 슬라이스가 구현한다(명령 소화기와 같은 주입 관계).

명령의 **내용 소화 로직**(glossary_correct→표기 갱신 등)은 각 노드 소유 SPEC 몫이라 소화기를
주입으로 받는다(러너는 디스패치 배선만). `mapping_correct` 선행 소화는 runner가 ②′ 진입 전에
잡 유형 불문 별도 호출한다.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Protocol
from uuid import UUID

from observability.trace import MarkerKind

from orchestration.errors import JobRejected
from orchestration.job import EpisodeRange

if TYPE_CHECKING:
    from collections.abc import Callable, Collection, Iterable, Mapping, Sequence
    from datetime import datetime

    from observability.trace import RunObserver

    from orchestration.job import JobSpec
    from orchestration.nodes import NodeContext, Unit
    from orchestration.store import JobStore, ReviewCommand

# review_command 유형 중 이 슬라이스가 배선상 특수 취급하는 것 — 자막 매핑 검증 앞에서 선행 소화한다.
# 둘 다 「그 회차 자막을 어떻게 할지」의 어드민 확정이라, 검증이 돌기 전에 읽히지 않으면 정지된 잡을
# 재제출해도 같은 자리에서 다시 선다.
MAPPING_CORRECT = "mapping_correct"
SUBTITLE_ABSENCE_CONFIRM = "subtitle_absence_confirm"
PRE_VALIDATE_COMMAND_TYPES: tuple[str, ...] = (MAPPING_CORRECT, SUBTITLE_ABSENCE_CONFIRM)

# 실효 구간 밖 회차를 이번 잡에 편입시키는 명령 유형과, 그 명령이 회차를 싣는 좌표 키.
# 블록 재생성 하나다: 재번역은 반경이 뷰층(번역 캐시)이라 회차를 다시 태울 이유가 없고, delta 교정은
# 입력 자체를 바꿔 재물질화 트리거가 이미 서며, 나머지 유형은 대상 좌표에 경계 회차가 없다.
BLOCK_REGEN = "block_regen"
EPISODE_ADMITTING_TYPES: tuple[str, ...] = (BLOCK_REGEN,)
COMMAND_BOUNDARY_KEY = "boundary_n"  # 명령 장부의 뷰 4튜플 어휘(경계 회차)

# ── 소화 완료 마킹 시점("그 명령의 파급 작업이 그 잡 안에서 완결된 뒤") ──
# 유형 3분류의 배선: **즉시 마킹**은 소화기가 돌아온 시점에 파급이 이미 끝난 유형이고, 나머지는
# 재물질화(또는 재물질화 대상 0 판별)가 걸려 있어 **물질화 단계 통과 뒤**로 미룬다.
#   mapping_correct — 선행 소화. 매핑 기록 영속(provenance=manual)이 곧 파급 완결(3분류 ③).
#   soft_hide       — 뷰 전이는 쓰기 계약 ①이 이미 수행했고 명령은 반려 라우팅 기록이다(파급 없음).
#   enrich_reject   — 후보 `rejected` 전이 + 신뢰도 축 라벨 수확으로 끝난다(케이스 22).
# 이 분류가 없으면 잡 후반 실패 시 **파급이 안 난 명령까지 fulfilled로 소멸**해 교정이 영영 뷰에
# 닿지 않는다(재시도 근거까지 사라진다 — 소화 마킹이 곧 감사 이력이다).
#   subtitle_absence_confirm — 선행 소화. 부재 확정 기록이 곧 파급 완결(그 회차가 폴백으로 진행).
#   soft_hide_release — 내림의 반대 방향. 억제 해제도 쓰기 계약이 명령과 함께 커밋해 파급이 없다.
IMMEDIATE_FULFILLMENT_TYPES: frozenset[str] = frozenset(
    {MAPPING_CORRECT, SUBTITLE_ABSENCE_CONFIRM, "soft_hide", "soft_hide_release", "enrich_reject"}
)

# 소화기가 예외 없이 거짓을 돌려준 소화 실패의 기록 종류(예외는 예외 이름으로 남는다).
DIGEST_RETURNED_FALSE = "digest_returned_false"

# 잡 유효성 확인기가 내는 중단 사유. 좀비(이중 기록자)와 정상 취소는 마커 종류가 달라야 한다 —
# 취소는 graceful 종료지 fencing 사고가 아니라서 경보 채널을 오염시키면 안 된다.
ABORT_NOT_RUNNING = "잡 비유효"
ABORT_CANCELED = "취소"


class CommandDigester(Protocol):
    """review_command 소화기(타 슬라이스 소유 구현). 반환 True=소화 완료, False=실패(비차단 잔존).

    ⚠️ **예외로 실패를 알리지 않는다** — 실패는 False다(비차단). 소유 슬라이스가 스펙 미확정 지점을
    명시 실패로 끊는 경우를 대비해 `digest_commands`가 백스톱으로 같은 계약(미소화 잔존 + 관측 마커)에
    가두지만, 그건 최후 방어지 소화기 계약의 일부가 아니다.
    """

    def __call__(self, command: ReviewCommand, ctx: NodeContext) -> bool: ...


class RunModeTask(Protocol):
    """증분 잡 실행 모드 작업(타 슬라이스 소유 구현 — 예: due 링크 재검증).

    반환은 **진단 요약 문자열**(빈 문자열 = 특기 없음)이고 러너는 이를 관측에만 쓴다. 작업 자체가
    비차단이어야 하지만(격리-진행), 예외로 끊는 구현을 대비해 `execute_run_modes`가 백스톱으로
    같은 계약(그 작업만 미실행 + 관측 마커)에 가둔다 — 러너 관통은 잡 고착이라 허용되지 않는다.
    """

    def __call__(self, ctx: NodeContext) -> str: ...


def execute_run_modes(
    tasks: Mapping[str, RunModeTask],
    ctx: NodeContext,
    observer: RunObserver,
    *,
    live: Callable[[], str | None] | None = None,
) -> list[str]:
    """실행 모드 작업을 이름 순으로 디스패치한다(증분 잡 — "매 실행마다 포함").

    명령 소화와 **같은 경계 규율**을 쓴다: 작업 하나하나가 디스패치 경계이므로 직전에 잡 유효성을
    확인하고(취소·좀비 잡이 외부 API를 두드리는 경로 차단), 유효성을 잃으면 남은 작업은 미실행으로
    남긴다(다음 잡이 다시 대상으로 잡는다 — due 판정은 상태가 아니라 시각 기준이라 유실이 없다).
    """
    executed: list[str] = []
    for name, task in sorted(tasks.items()):
        reason = live() if live is not None else None
        if reason is not None:
            observer.mark(
                MarkerKind.FENCING_ABORT if reason == ABORT_NOT_RUNNING else MarkerKind.ISOLATION,
                subject=f"run_mode:{name}",
                detail=f"{reason} — 실행 모드 미실행(다음 잡 재시도)",
            )
            break
        try:
            task(ctx)
        except Exception as exc:
            # 실행 모드는 격리-진행이다 — 외부 API 실패가 잡을 죽이면 재검증이 곧 가용성 리스크가
            # 된다(예외 메시지 대신 종류만 남긴다).
            observer.mark(
                MarkerKind.ISOLATION,
                subject=f"run_mode:{name}",
                detail=f"실행 모드 예외(비차단): {type(exc).__name__}",
            )
            continue
        executed.append(name)
    return executed


@dataclass
class DeferredFulfillment:
    """파급 완결 대기 명령 장부(소화 마킹 시점 · 파급 완결 규약의 유형별 일반화).

    소화는 끝났으나 **파급(재물질화·대상 0 판별)이 잡 안에서 아직 안 끝난** 명령을 담는다. 러너가
    물질화까지 통과한 뒤 `finalize_deferred`로 한 번에 마킹하고, 그 전에 잡이 끊기면 이 명령들은
    **미소화 잔존**이라 다음 증분 잡이 다시 소화한다(소화기는 멱등이라 이중 작업이 아니다).

    ⚠️ 진단 목록 아님 — 이 장부에 안 담기면 그 명령은 이미 마킹됐다는 뜻이다.
    """

    pending: list[tuple[UUID, str]] = field(default_factory=list)  # (command_id, command_type)

    def defer(self, command_id: UUID, command_type: str) -> None:
        self.pending.append((command_id, command_type))

    @property
    def command_ids(self) -> tuple[UUID, ...]:
        return tuple(cid for cid, _ in self.pending)


def finalize_deferred(
    store: JobStore,
    deferred: DeferredFulfillment,
    at: datetime,
    observer: RunObserver,
    *,
    live: Callable[[], str | None] | None = None,
) -> list[UUID]:
    """파급 완결분을 소화 마킹한다(물질화 통과 뒤). 반환 = 마킹된 command_id.

    마킹 직전에도 잡 유효성을 확인한다(소화 경로와 같은 규율 — 좀비 런이 `fulfilled`를 커밋하는
    경로 차단). 유효성을 잃으면 남은 명령은 미소화 잔존이다.
    """
    marked: list[UUID] = []
    settled: set[UUID] = set()  # 장부에서 뺄 것(마킹분 + 취소로 마킹이 거부된 분)
    for command_id, command_type in deferred.pending:
        reason = live() if live is not None else None
        if reason is not None:
            observer.mark(
                MarkerKind.FENCING_ABORT if reason == ABORT_NOT_RUNNING else MarkerKind.COMMAND_DIGEST_FAILED,
                subject=str(command_id),
                detail=f"{reason} — 파급 완결 마킹 보류: {command_type}(미소화 잔존)",
            )
            break
        settled.add(command_id)
        if not store.mark_command_fulfilled(command_id, at):
            # 파급이 도는 사이 어드민이 그 명령을 취소했다. 마킹은 거부되지만 파급은 이미 났다 —
            # 조용히 넘어가면 그 사실이 어디에도 안 남는다(취소의 명시 판정). 재시도 대상도 아니라
            # 장부에서는 뺀다.
            observer.mark(
                MarkerKind.COMMAND_DIGEST_FAILED,
                subject=str(command_id),
                detail=f"취소된 명령 — 파급 완결 마킹 거부: {command_type}",
            )
            continue
        marked.append(command_id)
    deferred.pending = [p for p in deferred.pending if p[0] not in settled]
    return marked


def compute_increment_start(store: JobStore, anime_id: int) -> int:
    """증분 시작점 = succeeded 실효 구간 끝 최댓값 + 1. succeeded 이력 없으면 거부(온보딩 미완)."""
    ranges = store.succeeded_effective_ranges(anime_id)
    ends = [r.end for r in ranges if r.end is not None and not r.is_empty]
    if not ends:
        raise JobRejected("온보딩 미완 — 온보딩 잡 (재)제출로 재개")
    return max(ends) + 1


def effective_range_from_units(
    units: Iterable[Unit], *, exclude: Collection[int] = ()
) -> EpisodeRange:
    """디스패치된 단위들의 회차 좌표(coords['n'] int)로 실효 구간을 산출. 회차 0건 = 공집합.

    ⚠️ `coords['n']` 은 회차 스코프 단위의 **계약**이다(nodes.Unit docstring). 이 키가 없으면
    공집합이 되고 증분 시작점이 무증상 파손된다 — 명령 소화 전용 공집합(케이스 18)과 구별 불가라
    fail-loud도 불가하므로, 생산측(collect)이 계약을 지켜야 한다.

    `exclude`는 명령이 끌어온 편입 회차다. 실효 구간의 뜻이 「이 잡이 처리한 **신규** 회차」라서
    편입분은 빠져야 한다 — 넣으면 명령 소화 전용 잡(공집합이 계약인 케이스 18)이 편입 회차 하나로
    비어 있지 않은 구간을 기록하고, 신규 회차가 있는 잡도 옛 회차까지 덮은 것처럼 보고된다.
    """
    episodes = [
        int(u.coords["n"])
        for u in units
        if "n" in u.coords and isinstance(u.coords["n"], int) and u.coords["n"] not in exclude
    ]
    if not episodes:
        return EpisodeRange.empty()  # 신규 회차 0(명령 소화 전용) — 공집합 기록.
    return EpisodeRange(start=min(episodes), end=max(episodes))


def admit_command_episodes(
    store: JobStore, spec: JobSpec, observer: RunObserver
) -> tuple[int, ...]:
    """재생성 명령이 가리키는 **실효 구간 밖 경계 회차**를 이번 잡의 실행 대상으로 편입한다.

    블록 재생성의 반경 규율은 「뷰층만 다시 접는다」다(재추출로 내려가면 그 회차 이상 전 경계의
    delta가 갈려 어드민이 지목한 반경을 크게 넘는다). 그 규율이 성립하려면 뷰의 재료인 delta가
    있어야 하는데, 추출 격리로 **애초에 저장되지 않은 회차**에서는 뷰만 다시 접어 봐야 같은 빈 뷰가
    나온다 — 실측 사고가 그 형태다: 1화 delta가 없는 상태로 적재된 재생성 명령을 2화·3화 증분 잡이
    소화해 뷰 판만 올렸고, 1화는 실효 구간 밖이라 추출이 돌지 않아 빈 뷰가 반복 산출됐다. 어드민이
    같은 구간의 멱등 잡을 손으로 다시 돌려야 복원되던 그 우회를 여기서 자동화한다.

    편입은 **그 회차를 이번 잡의 계획에 넣는 것까지**다. 다시 뽑을지는 러너의 2단 검증이 가른다 —
    delta가 살아 있는 회차의 추출 단위는 산출물 존재로 스킵되므로(LLM 재지출 0), 비용은 소실분
    재실행에 수렴한다. 반대로 기록만 있고 산출물이 없는 회차(격리로 delta가 안 남은 그 형태)는
    드리프트로 갈려 실제로 다시 돈다.

    읽는 모수는 소화 디스패치와 **같은 질의**다(그 잡의 command_scope · 미소화 · 취소 제외). 소화
    성공 여부를 기다리지 않고 소화 앞에서 세우는 이유는 계획이 명세를 읽기 때문이다 — 편입 근거는
    「어드민이 그 경계를 다시 뽑으라고 했다」는 사실이고, 소화가 실패하면 명령이 미소화로 남아
    다음 잡이 같은 근거로 다시 편입한다.
    """
    pulled: dict[int, list[str]] = {}
    for command in store.unfulfilled_commands(
        spec.anime_id, scope=spec.command_scope, types=EPISODE_ADMITTING_TYPES
    ):
        boundary = _target_boundary(command)
        if boundary is None or spec.episode_range.covers(boundary):
            continue
        pulled.setdefault(boundary, []).append(f"{command.command_type}:{command.command_id}")
    if not pulled:
        return ()
    detail = " · ".join(f"{n}화←{'/'.join(sorted(ids))}" for n, ids in sorted(pulled.items()))
    # 편입은 잡의 실행 반경이 요청 구간을 넘은 사건이라 정상 소화 흔적과 달리 집계 채널에 남긴다 —
    # 「왜 이 잡이 옛 회차를 다시 돌았나」의 답이 여기 말고는 없다(사유 = 어느 명령이 어느 회차를).
    observer.mark(
        MarkerKind.COMMAND_EPISODE_ADMITTED,
        subject=str(spec.job_id),
        detail=f"실효 구간 밖 회차 편입: {detail}",
    )
    return tuple(sorted(pulled))


def _target_boundary(command: ReviewCommand) -> int | None:
    """명령 대상의 경계 회차(통산 정수). 좌표가 없거나 형태가 어긋나면 None = 편입 없음.

    형태 위반을 여기서 거부하지 않는 이유는 그 판정이 소화기 소유이기 때문이다 — 소화기가 곧
    같은 명령을 읽고 명시 거부(미소화 잔존 + 관측 마커)를 낸다. 여기서 한 번 더 끊으면 같은 사실이
    두 자리에서 다른 어휘로 보고된다.
    """
    value = (command.target_key or {}).get(COMMAND_BOUNDARY_KEY)
    if isinstance(value, bool) or not isinstance(value, (int, str)):
        return None
    try:
        boundary = int(value)
    except ValueError:
        return None
    return boundary if boundary > 0 else None


# 원천 사실(delta 판)을 바꾸는 명령 — 새 delta id가 생겨 임베딩이 다시 필요하다. 사실 단위 값 교정·카드
# 삭제(접기 키를 지목한 delta_correct)와 보강 수동 승격이다. 뷰 직접 교정(view_path)·재생성·재번역은
# 뷰층만 바꾼다.
_SOURCE_FACT_KEY = "fold_key"


DELTA_CORRECT = "delta_correct"


def changes_source_facts(command: ReviewCommand) -> bool:
    """이 명령이 원천 사실(delta 판)을 바꾸는가 — 임베딩을 미루는 잡이 함께 미루는 기준."""
    if command.command_type == "enrich_promote":
        return True
    return is_source_fact_command(command)


def is_source_fact_command(command: ReviewCommand) -> bool:
    """원천 사실 고치기·지우기 명령인가 — 사실만 반영 잡이 소화하는 유일한 명령.

    보강 수동 승격은 원천 사실을 바꾸지만 여기 들지 않는다: 보강·정합을 건너뛰는 잡이 후보를 승격하면 그
    후보가 가리키는 회차의 다른 보강 판정이 다음 증분 잡까지 어긋난 채 남는다.
    """
    return command.command_type == DELTA_CORRECT and _SOURCE_FACT_KEY in (command.correction or {})


def _defers_embedding(ctx: NodeContext) -> bool:
    return bool(getattr(ctx.config, "defer_embedding", False))


def digest_commands(
    store: JobStore,
    ctx: NodeContext,
    digesters: Mapping[str, CommandDigester],
    observer: RunObserver,
    at: datetime,
    *,
    scope: tuple[UUID, ...] | None,
    types: Sequence[str] | None = None,
    live: Callable[[], str | None] | None = None,
    deferred: DeferredFulfillment | None = None,
    failed: list[UUID] | None = None,
    select: Callable[[ReviewCommand], bool] | None = None,
) -> list[UUID]:
    """미소화 명령을 유형별 소화기로 디스패치·마킹한다. 부분 실패는 비차단(관측 마커).

    반환 = **소화 마킹까지 끝난** command_id 목록(파급 완결 대기분은 `deferred` 장부에 담기고 여기
    안 담긴다 — 러너가 물질화 뒤 마킹하며 그 결과를 이어 붙인다). scope 미지정 = 작품 미소화
    전부.

    `deferred`를 주면 마킹 시점이 유형별로 갈린다(파급 완결 마킹): `IMMEDIATE_FULFILLMENT_TYPES`는
    여기서 바로 마킹하고, 나머지(재물질화 유발·대상 0 판별)는 장부에 담아 러너가 물질화 통과 뒤
    `finalize_deferred`로 마킹한다. 미주입(None)이면 전부 즉시 마킹이다 — 선행 소화처럼 파급이
    이미 끝난 호출부의 형태다.

    `live`는 **잡 유효성 확인**(중단 사유 문자열 또는 유효 시 None)이다. 명령 하나하나가 디스패치
    경계이므로 소화 직전에 확인하고, 소화 완료 마킹도 이 가드 조건부로 쓴다 — 취소된 잡·치유로
    `failed` 전환된 좀비 런이 명령을 소비하고 `fulfilled`까지 커밋하는 경로를 막는다. 유효성을
    잃으면 남은 명령은 **미소화 잔존**이라 다음 잡이 재시도한다. 마킹 직전에 잃은 경우도 미소화로
    남기는데, 소화기가 멱등 계약(dedup)을 지므로 재소화가 이중 작업이 되지 않는다.

    `failed`를 주면 소화기가 거짓을 돌려주거나 예외를 던진 명령만 담는다(중단·미등록 소화기·취소된 명령의
    마킹 거부는 소화 실패가 아니다 — 명령 내용이 아니라 잡·배선 사정이다). `select`는 가져온 명령을 거르는
    술어다 — 고르지 않은 명령은 소화 시도도 실패 건수도 아니다.
    """

    def _abort(reason: str, command: ReviewCommand, what: str) -> None:
        observer.mark(
            MarkerKind.FENCING_ABORT if reason == ABORT_NOT_RUNNING else MarkerKind.COMMAND_DIGEST_FAILED,
            subject=str(command.command_id),
            detail=f"{reason} — {what}(미소화 잔존)",
        )

    commands = store.unfulfilled_commands(
        ctx.job.anime_id,
        scope=scope,
        types=tuple(types) if types is not None else None,
    )
    if select is not None:
        commands = [c for c in commands if select(c)]
    commands = order_source_fact_commands(commands)
    fulfilled: list[UUID] = []
    for command in commands:
        reason = live() if live is not None else None
        if reason is not None:
            _abort(reason, command, "명령 소화 중단")
            break
        if _defers_embedding(ctx) and changes_source_facts(command):
            # 임베딩을 미루는 잡은 원천 사실을 바꾸는 명령도 미룬다 — 새 delta에 임베딩을 못 붙여, 고친 사실이
            # 이후 회차 뷰의 관련도 선별에서 빠진 채 뷰가 다시 만들어진다. 미소화로 남겨 임베딩을 미루지 않는
            # 다음 잡이 소화한다. 미룬 사실이 잊히지 않게 다른 미소화 잔존과 같이 경보로 흘린다.
            observer.mark(
                MarkerKind.COMMAND_DIGEST_FAILED,
                subject=str(command.command_id),
                detail=(
                    "임베딩 미룸 잡 — 원천 사실 명령은 다음 잡으로 미룸(미소화 잔존): "
                    f"{command.command_type}"
                ),
            )
            continue
        digester = digesters.get(command.command_type)
        if digester is None:
            # 소화기 미등록(타 슬라이스 미구현) — 비차단 잔존 + 관측 마커.
            observer.mark(
                MarkerKind.COMMAND_DIGEST_FAILED,
                subject=str(command.command_id),
                detail=f"소화기 미등록: {command.command_type}",
            )
            continue
        try:
            digested = digester(command, ctx)
        except Exception as exc:
            # 소화기 계약(bool) 위반 백스톱 — 예외가 러너 밖으로 관통하면 계약의 비차단이 깨진다:
            # 잡이 `running`에 고착(failure_reason None·마커 0)하고, 작품당 활성 잡 1 부분 유니크
            # 때문에 stale-heal 창까지 후속 잡이 전부 거부된다. 소화기 소유 슬라이스가 스펙 미확정
            # 지점을 명시 실패로 끊는 것은 정상이므로, 그 실패를 **이 명령 하나의 미소화 잔존**으로
            # 가둔다(원문 금지 — 예외 종류만 남긴다).
            observer.mark(
                MarkerKind.COMMAND_DIGEST_FAILED,
                subject=str(command.command_id),
                detail=f"소화기 예외(비차단): {command.command_type}/{type(exc).__name__}",
            )
            store.record_digest_failure(command.command_id, type(exc).__name__, at)
            if failed is not None:
                failed.append(command.command_id)
            continue
        if digested:
            # 완료 보류·즉시 완료 갈림보다 앞 — 보류분도 소화는 성공했으니 지난 실패 기록은 낡았다.
            if command.last_digest_failure is not None:
                store.clear_digest_failure(command.command_id)
            if deferred is not None and command.command_type not in IMMEDIATE_FULFILLMENT_TYPES:
                # 파급(재물질화·대상 0 판별)이 아직 안 끝났다 — 마킹은 물질화 통과 뒤. 반환에
                # 담지 않는 이유: 이 목록의 의미가 "마킹된 명령"이라 여기 담으면 잡이 물질화 전에
                # 죽어도 소화된 것처럼 보고된다(미소화 잔존과 어긋나는 진단).
                deferred.defer(command.command_id, command.command_type)
                continue
            reason = live() if live is not None else None
            if reason is not None:
                _abort(reason, command, "소화 완료 마킹 보류")
                break
            if not store.mark_command_fulfilled(command.command_id, at):
                # 소화가 도는 사이 취소가 커밋됐다 — 마킹은 거부되고 파급은 이미 났다. 어느 쪽이든
                # 조용히 지나가지 않는다(취소 계약의 경쟁 규칙).
                observer.mark(
                    MarkerKind.COMMAND_DIGEST_FAILED,
                    subject=str(command.command_id),
                    detail=f"취소된 명령 — 소화 마킹 거부: {command.command_type}",
                )
                continue
            fulfilled.append(command.command_id)
        else:
            observer.mark(
                MarkerKind.COMMAND_DIGEST_FAILED,
                subject=str(command.command_id),
                detail=f"소화 실패(비차단): {command.command_type}",
            )
            store.record_digest_failure(command.command_id, DIGEST_RETURNED_FALSE, at)
            if failed is not None:
                failed.append(command.command_id)
    return fulfilled


def order_source_fact_commands(commands: Sequence[ReviewCommand]) -> list[ReviewCommand]:
    """같은 사실(작품·회차·블록·접기 키)의 원천 사실 명령은 고치기 → 삭제, 얕은 경로 → 깊은 경로 순으로.

    가져온 순서(적재 순)는 그대로 두고 같은 사실 명령이 차지한 자리 안에서만 바꾼다. 삭제를 먼저 소화하면
    같은 사실을 고치는 명령이 지워진 원소를 찾지 못하고, 자식 항목을 먼저 고치면 부모의 지문이 바뀐다.
    """
    slots: dict[tuple, list[int]] = {}
    for index, command in enumerate(commands):
        key = _source_fact_of(command)
        if key is not None:
            slots.setdefault(key, []).append(index)
    out = list(commands)
    for positions in slots.values():
        if len(positions) < 2:
            continue
        ordered = sorted(positions, key=lambda i: (*_digest_rank(commands[i]), i))
        for position, source in zip(positions, ordered, strict=True):
            out[position] = commands[source]
    return out


def _source_fact_of(command: ReviewCommand) -> tuple | None:
    if not is_source_fact_command(command):
        return None
    correction = command.correction or {}
    return (
        command.anime_id,
        correction.get("episode_ordinal"),
        (command.target_key or {}).get("block_type"),
        correction.get(_SOURCE_FACT_KEY),
    )


def _digest_rank(command: ReviewCommand) -> tuple[int, int]:
    correction = command.correction or {}
    path = correction.get("fact_path") or ""
    depth = len([part for part in str(path).split(".") if part])
    return (1 if correction.get("remove") is True else 0, depth)
