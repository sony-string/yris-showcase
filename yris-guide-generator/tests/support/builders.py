"""픽스처 노드 + 빌더 — 결정적 러너 테스트 기판(테스트 스텁).

픽스처 노드는 `orchestration.nodes.Node`를 구현하되 LLM·외부 API 0이다. 산출물은 in-memory
`OutputStore`에 content-addressed로 기록해 존재(2단 검증 ②)·멱등(이중 산출 0)을 재현한다.
시계·id는 주입(결정적)한다.
"""

from __future__ import annotations

import uuid
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta
from typing import TYPE_CHECKING, Any

from orchestration.config import JobConfigSnapshot
from orchestration.dag import DAG
from orchestration.hashing import input_hash, unit_key
from orchestration.job import EpisodeRange, JobRecord, JobSpec, JobStatus, JobType
from orchestration.nodes import (
    NodeContext,
    RunResult,
    TerminationCharacter,
    Unit,
    Verdict,
)
from orchestration.store import OnboardingConfig, ReviewCommand, SeasonMediaId
from orchestration.store_memory import InMemoryJobStore

if TYPE_CHECKING:
    from collections.abc import Iterable, Mapping, Sequence

    from orchestration.increment import CommandDigester

_EPOCH = datetime(2026, 7, 22, 12, 0, 0, tzinfo=UTC)


# ── 시계·id 주입 ─────────────────────────────────────────────────────
class MutableClock:
    """주입 시계 — stale 판정용 시간 제어. now는 항상 현재 값을 반환."""

    def __init__(self, start: datetime = _EPOCH) -> None:
        self._now = start

    def __call__(self) -> datetime:
        return self._now

    def advance(self, seconds: float) -> None:
        self._now = self._now + timedelta(seconds=seconds)

    def set(self, value: datetime) -> None:
        self._now = value


def seq_id_gen(start: int = 1) -> Callable[[], uuid.UUID]:
    """결정적 UUID 발급기(테스트 재현성)."""
    counter = {"n": start}

    def _next() -> uuid.UUID:
        value = counter["n"]
        counter["n"] += 1
        return uuid.UUID(int=value)

    return _next


# ── 산출물 스토어(content-addressed 존재·멱등) ──────────────────────
@dataclass
class OutputStore:
    """노드 산출물 존재 추적 — content-addressed 키 집합(이중 산출 = 집합 무증가)."""

    keys: dict[str, set[str]] = field(default_factory=dict)
    missing: set[str] = field(default_factory=set)  # 드리프트: 기록 있어도 존재 False로 강제
    # 낡음: 산출물은 **있는데** 지금 입력으로 만든 것이 아니다(정상 재생성 — 드리프트가 아니다).
    stale: set[str] = field(default_factory=set)

    def write(self, node: str, key: str) -> None:
        self.keys.setdefault(node, set()).add(key)

    def has(self, node: str, key: str) -> bool:
        if key in self.missing or key in self.stale:
            return False
        return key in self.keys.get(node, set())

    def present(self, node: str, key: str) -> bool:
        """행이 있기는 한가 — 낡은 산출물은 있는 것이다(드리프트 판정 축)."""
        return key not in self.missing and key in self.keys.get(node, set())

    def count(self, node: str) -> int:
        return len(self.keys.get(node, set()))


# ── 픽스처 노드 ──────────────────────────────────────────────────────
@dataclass
class FixtureNode:
    """결정적 Node 구현. plan/verdict는 값 또는 콜러블, run은 산출물 기록 + 호출 추적."""

    node_id: str
    units: Sequence[Unit] | Callable[[JobSpec, JobConfigSnapshot], Sequence[Unit]]
    verdict_value: Verdict | Callable[[JobSpec], Verdict]
    outputs: OutputStore
    isolated_keys: frozenset[str] = frozenset()
    on_run: Callable[[Unit, NodeContext], None] | None = None
    run_calls: list[str] = field(default_factory=list)
    run_detail: dict[str, Any] = field(default_factory=dict)  # RunResult.detail 픽스처(진단 영속 축)

    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> Sequence[Unit]:
        if callable(self.units):
            return self.units(job, config)
        return self.units

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        self.run_calls.append(unit.key)
        if self.on_run is not None:
            self.on_run(unit, ctx)
        self.outputs.write(unit.node, unit.key)  # 산출물 먼저(노드) — content-addressed.
        oh = input_hash({"node": unit.node, "unit": unit.key})
        return RunResult(
            output_hash=oh, isolated=unit.key in self.isolated_keys, detail=dict(self.run_detail)
        )

    def exists(self, unit: Unit) -> bool:
        return self.outputs.has(unit.node, unit.key)

    def artifact_missing(self, unit: Unit) -> bool:
        """산출물이 아예 없는가 — 러너 드리프트 판정(낡음은 드리프트가 아니다)."""
        return not self.outputs.present(unit.node, unit.key)

    def verdict(self, job: JobSpec) -> Verdict:
        if callable(self.verdict_value):
            return self.verdict_value(job)
        return self.verdict_value


def episode_units(node: str, episodes: Iterable[int]) -> list[Unit]:
    """회차별 단위(coords['n'] 보유 — 실효 구간 산출 축)."""
    return [Unit(node=node, key=unit_key(node, "episode", n=n), coords={"n": n}) for n in episodes]


def passing_verdict(character: TerminationCharacter, *, denominator: int = 0) -> Verdict:
    return Verdict(
        character=character,
        satisfied=True,
        isolated_count=0,
        isolation_denominator=denominator,
    )


def full_registry(
    *,
    episodes: Sequence[int],
    outputs: OutputStore,
    overrides: Mapping[str, FixtureNode] | None = None,
) -> dict[str, FixtureNode]:
    """DAG 노드 전부 통과하는 기본 레지스트리. 특정 노드만 overrides로 교체."""
    overrides = overrides or {}
    registry: dict[str, FixtureNode] = {}
    for node_id, node in DAG.items():
        if node_id in overrides:
            registry[node_id] = overrides[node_id]
            continue
        registry[node_id] = FixtureNode(
            node_id=node_id,
            units=episode_units(node_id, episodes),
            verdict_value=passing_verdict(node.character, denominator=len(episodes)),
            outputs=outputs,
        )
    return registry


# ── config·onboarding·command 빌더 ─────────────────────────────────
def config_snapshot(
    *,
    stale_seconds: int = 3600,
    enrich_t: float = 0.85,
    ratios: Mapping[str, float] | None = None,
    unit_workers: int = 1,
    review_only: bool = False,
    defer_embedding: bool = False,
) -> JobConfigSnapshot:
    # `unit_workers` 기본 1 = 유닛 순차 — 병렬 폭을 보는 스위트만 명시로 올린다(그래야 나머지
    # 스위트의 마커·기록 순서가 스케줄링에 흔들리지 않는다).
    return JobConfigSnapshot(
        profile="test",
        models={
            "generation": "gemini-3.5-flash",
            "scoring": "gemini-3.1-pro",
            "subtitle_derive": "gemini-3.1-pro",
            "embedding": "gemini-embedding-001",
        },
        providers={
            "generation": "google",
            "scoring": "google",
            "subtitle_derive": "google",
            "embedding": "google",
        },
        stale_seconds=stale_seconds,
        enrich_threshold_t=enrich_t,
        isolation_transition_ratio=dict(ratios or {"default": 0.2}),
        unit_workers=unit_workers,
        review_only=review_only,
        defer_embedding=defer_embedding,
    )


CONFIG_TOML = """\
[profiles.{profile}.models]
generation = "gemini-3.5-flash"
scoring = "gemini-3.1-pro"
subtitle_derive = "gemini-3.1-pro"
embedding = "gemini-embedding-001"

[profiles.{profile}.providers]
generation = "google"
scoring = "google"
subtitle_derive = "google"
embedding = "google"

[profiles.{profile}.runner]
unit_workers = {unit_workers}
{runner_extra}
[profiles.{profile}.thresholds]
stale_seconds = {stale}
enrich_threshold_t = {t}

[profiles.{profile}.thresholds.isolation_transition_ratio]
default = {default_ratio}
"""


def write_config(
    directory: Any,
    *,
    profile: str = "default",
    stale_seconds: int = 3600,
    t: float = 0.85,
    default_ratio: float = 0.2,
    unit_workers: int = 1,
    review_only: bool | None = None,
    defer_embedding: bool | None = None,
) -> str:
    """임시 디렉토리에 유효한 config TOML을 쓰고 경로를 반환(lifecycle 테스트용).

    `review_only`·`defer_embedding`을 주면 runner 절에 그 값을 적는다(생략 = 키 없음 — 로더 기본 거짓).
    """
    runner_extra = "".join(
        f"{key} = {str(value).lower()}\n"
        for key, value in (("review_only", review_only), ("defer_embedding", defer_embedding))
        if value is not None
    )
    path = directory / "pipeline.toml"
    path.write_text(
        CONFIG_TOML.format(
            profile=profile,
            stale=stale_seconds,
            t=t,
            default_ratio=default_ratio,
            unit_workers=unit_workers,
            runner_extra=runner_extra,
        ),
        encoding="utf-8",
    )
    return str(path)


def onboarding_config(
    anime_id: int, *, complete: bool = True, source_toggles: dict[str, bool] | None = None
) -> OnboardingConfig:
    if complete:
        return OnboardingConfig(
            anime_id=anime_id,
            wiki_entrypoint="example.fandom.com",
            block_selection=("episode-summary", "character-graph"),
            source_toggles=source_toggles or {},
            anilist_media_ids=(SeasonMediaId(season=1, media_id=1000 + anime_id),),
        )
    return OnboardingConfig(anime_id=anime_id, wiki_entrypoint=None, block_selection=())


def review_command(anime_id: int, command_type: str, *, target: dict | None = None) -> ReviewCommand:
    return ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=anime_id,
        command_type=command_type,
        target_key=target or {},
    )


def mark_digester(record: list[str]) -> CommandDigester:
    """소화 성공 소화기 — 소화된 command_type을 record에 남긴다."""

    def _digest(command: ReviewCommand, _ctx: NodeContext) -> bool:
        record.append(command.command_type)
        return True

    return _digest


# ── 잡 배치(러너 직접 테스트용) ─────────────────────────────────────
def make_spec(
    *,
    job_id: uuid.UUID | None = None,
    job_type: JobType = JobType.ONBOARDING,
    anime_id: int = 42,
    episode_range: EpisodeRange | None = None,
    command_scope: tuple[uuid.UUID, ...] | None = None,
) -> JobSpec:
    return JobSpec(
        job_id=job_id or uuid.UUID(int=1000),
        job_type=job_type,
        anime_id=anime_id,
        episode_range=episode_range or EpisodeRange(start=1, end=3),
        command_scope=command_scope,
    )


def place_running_job(
    store: InMemoryJobStore,
    spec: JobSpec,
    clock: MutableClock,
    *,
    snapshot: dict | None = None,
) -> None:
    """queued 행 생성 + running 전환(러너를 직접 호출하기 위한 배치)."""
    now = clock()
    store.create_queued(
        JobRecord(spec=spec, status=JobStatus.QUEUED, created_at=now, updated_at=now)
    )
    result = store.start_running(
        spec.job_id,
        anime_id=spec.anime_id,
        stale_before=now - timedelta(seconds=3600),
        at=now,
        trace_id=f"run-{spec.job_id}",
        config_snapshot=snapshot or {},
    )
    if not result.started:  # 배치 실패는 테스트 설정 오류.
        msg = f"러너 테스트 배치 실패: {result.reject_reason}"
        raise AssertionError(msg)


def seed_completed_unit(
    store: InMemoryJobStore,
    *,
    job_id: uuid.UUID,
    anime_id: int,
    node: str,
    key: str,
    at: datetime = _EPOCH,
    output_hash: str = "seed-hash",
    isolated: bool = False,
) -> None:
    """과거 잡의 완료 단위 기록을 심는다(2단 검증 ① 재개 조회 대상)."""
    store.upsert_step(
        job_id=job_id,
        anime_id=anime_id,
        node=node,
        unit_key=key,
        status=store_done_status(),
        at=at,
        output_hash=output_hash,
        isolated=isolated,
        require_running=False,  # 과거 잡 시딩 — running 가드 우회.
    )


def store_done_status():
    from orchestration.store import StepStatus

    return StepStatus.DONE


# ── lifecycle 조립 ──────────────────────────────────────────────────
def make_deps(
    store: InMemoryJobStore,
    config_path: str,
    *,
    nodes: Mapping[str, Any] | None = None,
    digesters: Mapping[str, CommandDigester] | None = None,
    alert_sink: Any = None,
    clock: Callable[[], datetime] | None = None,
    id_gen: Callable[[], uuid.UUID] | None = None,
    profile: str = "default",
    run_modes: Mapping[str, Any] | None = None,
) -> Any:
    """OrchestrationDeps 조립(lifecycle 테스트). 테스트가 만든 store/clock/sink를 주입한다."""
    from observability.trace import CollectingAlertSink
    from orchestration.lifecycle import OrchestrationDeps

    return OrchestrationDeps(
        store=store,
        nodes=nodes or {},
        digesters=digesters or {},
        alert_sink=alert_sink or CollectingAlertSink(),
        clock=clock or MutableClock(),
        id_gen=id_gen or seq_id_gen(),
        config_path=config_path,
        profile=profile,
        run_modes=run_modes or {},
    )
