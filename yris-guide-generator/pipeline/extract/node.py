"""추출 노드 — 순수 추출을 러너 노드 인터페이스로 감싼다. **DB 영속·마커는 노드 몫**.

러너는 이 노드를 `orchestration.nodes.Node`로만 안다(러너 코드 경로에 llm 의존 0). 노드가:
  - `plan`: (회차×선택 블록) 단위 산출 — **추출 순서 불변식**(character-graph가 ability/battle보다
    먼저 — 인물 노드가 있어야 소유자 바인딩). 순서는 코드+테스트로 강제(문서 관례 금지).
  - `run`: 순수 `extract_block` 호출 → delta 버전 append(델타는 추가 전용·과거 불변)·신규 엔티티 등록(모든
  fold 키는 레지스트리 경유)·격리 마커·경보
    (빈 delta '성공' 금지)·quality_review 판정 영속(하네스 루프 종료 시 — 계약).
  - `exists`: content-addressed 존재(활성 delta 버전 유무 — 2단 검증 ②).
  - `verdict`: 격리-진행형 — (회차×블록) 커버리지·격리율(러너가 임계로 집행).

**사건 없음 선언은 격리가 아니다**: 모델이 "이번 회차엔 이 블록이 담을 사실이 없다"고 선언하면
빈 버전을 append해 그 단위를 정상 종료시키고 기록에 그 사실을 남긴다. 선언 없는 0건은 종전대로
barren → 재호출 → 격리다. 둘을 나누지 않으면 사건이 없던 회차와 사실을 놓친 회차가 같은 격리로
남아, 격리율만으로는 진짜 누락을 찾을 수 없다(실측).

모델은 잡 설정 주입값(ctx.config.models['generation'], 코드 기본값 금지). 회차 스탬프·레인은
코드가 찍는다(회차 좌표는 코드 스탬프). 상류 산출(source_chunk·episode_axis·레지스트리 스냅샷)은 주입.
"""

from __future__ import annotations

from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING, Any, Protocol, runtime_checkable

from gates.name_exposure import present_surfaces
from observability.trace import MarkerKind
from orchestration.hashing import input_hash, unit_key
from orchestration.nodes import RunResult, TerminationCharacter, Unit, Verdict
from registry.entity import EntityName, display_name_key
from registry.identity import EMPTY_IDENTITY, IdentityMap

from pipeline.extract.block_payload import has_topic_field, summary_body_missing, topic_word
from pipeline.extract.grounding import name_vocabulary
from pipeline.extract.pure import KnownEntry, KnownTopic, OpenThread, extract_block
from pipeline.extract.repair import QualityReviewRecord
from pipeline.extract.vocab import (
    CONTINUING_BLOCKS,
    ORDER_DEPENDENT_BLOCKS,
    Block,
    DeltaKind,
    Lane,
    uses_topic_key,
)

if TYPE_CHECKING:
    from collections.abc import Callable, Sequence

    from llm.client_extract import StructuredExtractionClient
    from orchestration.job import JobSpec
    from orchestration.nodes import NodeContext
    from registry.snapshot import RegistrySnapshot
    from registry.store import RegistryStore

    from pipeline.extract.grounding import GroundingOutcome
    from pipeline.extract.repair import DeltaLayerScorer, QualityReviewRecorder
    from pipeline.extract.store import DeltaStore

NODE_ID = "extract"

# 추출 콜에 싣는 기존 주제 후보의 상한. 종전에는 이 값이 200이었고 넘치면 **등장 회차 수가 많은
# 순**으로 남겼다 — 작품 축 전량을 빈도로 자르는 방식이라 회차가 쌓일수록 옛 주제가 밀려났다.
# 지금은 아래 세 몫으로 뽑는다. ①② 관련분이 먼저 자리를 잡고 ③ 열린 주제가 남은 자리를 채우므로,
# 상한은 관련분을 자르는 값이 아니라 **열린 주제를 어디까지 실을지**의 예산이다.
KNOWN_TOPICS_LIMIT = 120

# 후보 ① 최근 창 — 직전 k화가 낸 주제는 전부 후보로 올린다. 줄거리가 대상을 이름이 아니라
# 대명사·지시어로 받는 회차가 있어(실측: 2화 줄거리가 앞 회차 인물을 표면으로 쓰지 않았다)
# 언급 스캔만으로는 이어짐을 놓친다. 싸고 적중률이 높은 몫이다.
#
# ② 언급분(이번 회차 줄거리가 표면을 쓴 주제)과 ③ 열린 주제(아직 소멸되지 않은 주제)는
# `_known_topics`가 만든다. ③이 따로 있는 이유는 강화와 소멸이 후보에 요구하는 것이 다르기
# 때문이다 — 아래 그 함수의 설명 참조.
KNOWN_TOPICS_RECENT_WINDOW = 3

# 엔티티 키 카드 블록의 「이미 적은 항목」 표면 — (배열 키, 이름 필드, 요지 필드). 능력표만 싣는
# 이유는 `_known_entries` 설명 참조(전투·인물은 각자 다른 권위가 있다).
_KNOWN_ENTRY_SURFACE: dict[Block, tuple[str, str, str]] = {
    Block.ABILITY_TABLE: ("rows", "ability", "description"),
}

# 이미 적은 항목 목록의 상한 — 장편 백스톱. 넘치면 최근 회차에 나온 쪽을 남긴다.
KNOWN_ENTRIES_LIMIT = 60

# 블록 정렬 키 — character-graph(0) → 기타(1) → ability/battle(2). character-graph 우선 불변식.
_ORDER_LAST = frozenset(b.value for b in ORDER_DEPENDENT_BLOCKS)


def _block_order(block: Block) -> int:
    if block is Block.CHARACTER_GRAPH:
        return 0
    if block.value in _ORDER_LAST:
        return 2
    return 1


@dataclass(frozen=True)
class EpisodeAxis:
    """회차축 스탬프(episode_axis 주입 — 레인). 회차 식별·레인만(원문 없음)."""

    episode_ordinal: int
    lane: Lane
    filler_arc_id: str | None = None


@runtime_checkable
class SourceProvider(Protocol):
    """살균된 줄거리 줄 공급(collect source_chunk — 픽스처 주입). 라인 = 그라운딩 앵커."""

    def lines(self, anime_id: int, episode_ordinal: int) -> Sequence[str]: ...


@runtime_checkable
class PlotInputProvider(Protocol):
    """줄 + 그 줄을 읽은 원천 판을 함께 주는 공급(운영 해석기). 없으면 줄만 읽고 원천 판은 기록하지 않는다."""

    def read(self, anime_id: int, episode_ordinal: int) -> Any: ...


@runtime_checkable
class AxisProvider(Protocol):
    """회차축 공급(episode_axis — 생성 구간 회차·레인 스탬프)."""

    def episodes(self, job: JobSpec) -> Sequence[EpisodeAxis]: ...


@runtime_checkable
class SourceGate(Protocol):
    """추출 원천 관문 — 그 회차를 추출할 원천이 없으면 사유를, 있으면 None을 돌려준다.

    줄거리 원천이 회차마다 갈린다(위키·자막). 자막 원천 회차인데 읽을 서술이 없으면 원천 공급은
    수집이 남긴 위키 글(예고문·빈 문자열)을 그대로 준다 — 그걸 추출하면 모델이 그럴듯한 delta나
    「사건 없음」을 내고 그 회차가 정상 산출로 남는다. 관문은 그 자리를 격리로 바꾼다.
    """

    def unavailable_reason(self, anime_id: int, episode_ordinal: int) -> str | None: ...


@runtime_checkable
class HarnessBinder(Protocol):
    """(작품×회차)에 바인딩된 delta층 채점기·안전 검사 공급자(통합 배선 주입 표면).

    안전 검사는 **작품·경계 회차**를 재료로 받아야 판정한다(4계약 ③·이름 union). 그런데 이
    슬라이스의 로컬 Protocol(`DeltaLayerScorer.score(outcome)` · `safety_check(outcome)`)은 그 재료를
    인자로 못 싣는다 — 그래서 노드가 **단위마다** 이 바인더로 컨텍스트를 주입한 쌍을 받는다.
    미주입(=None) 시 기존 `scorer`/`safety_check` 필드가 그대로 쓰인다(픽스처 경로 하위호환).

    반환값은 `.scorer`(DeltaLayerScorer)·`.safety_check`(Callable) 속성을 갖는 객체다
    (구현 정본 = `pipeline.scoring_bridge.HarnessBinding`).
    """

    def bind(self, anime_id: int, episode_ordinal: int) -> Any: ...


@dataclass
class ExtractNode:
    """delta 추출 DAG 노드. 순수 추출 + 영속·마커·판정 기록(러너↔노드 계약)."""

    client: StructuredExtractionClient
    retries: int
    source: SourceProvider
    axis: AxisProvider
    delta_store: DeltaStore
    registry: RegistryStore
    selected_blocks: Callable[[JobSpec], Sequence[Block]]
    scorer: DeltaLayerScorer | None = None
    safety_check: Callable[[GroundingOutcome], bool] | None = None
    recorder: QualityReviewRecorder | None = None
    # 통합 배선(컴포지션 루트)이 주입 — 단위마다 (작품×회차) 컨텍스트를 실은 채점기·안전 검사 쌍.
    harness_binder: HarnessBinder | None = None
    # 추출 원천 관문(선택). 미주입 = 전 회차가 원천 공급 그대로(픽스처 경로·자막 원천 없는 조립).
    source_gate: SourceGate | None = None
    # 최근 사건 목록 창(회차 수) — 조립이 물질화 설정 `battle_open_window_episodes`를 주입한다(fold의
    # 자동 종료 창과 같은 값이어야 「목록에서 빠짐 = 카드 종료」가 맞물린다). 픽스처 경로 기본값.
    battle_open_window: int = 4
    node_id: str = NODE_ID
    # 이름 어휘 검사를 켤지 — 켜면 (회차 ≤ N)의 살균 줄거리 전부 + 레지스트리 이름 + 기존 항목의
    # 낱말이 어휘가 된다. 끄면 그라운딩이 이름 슬롯을 검사하지 않는다. 기본은 끔이고 **컴포지션
    # 루트가 켠다**(`assembly.py`) — 픽스처 경로(줄거리와 무관한 이름의 픽스처 delta)를 그대로 두기
    # 위해서다. 프로덕션에서 꺼지는 경로는 없다.
    name_grounding: bool = False
    # 작품별 회차 어휘 캐시 — {anime_id: {episode: words}}. 회차 원문은 불변이라 프로세스 안에서
    # 한 번 읽으면 된다(단위마다 앞선 회차 전부를 다시 읽으면 장편에서 회차 수의 제곱으로 는다).
    _vocab_cache: dict[int, dict[int, frozenset[str]]] = field(default_factory=dict, repr=False)

    # ── 계약 ───────────────────────────────────────────────────────
    def plan(self, job: JobSpec, config) -> Sequence[Unit]:
        return self._planned_units(job)

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        n = unit.coords["n"]
        block = Block(unit.coords["block"])
        lane = Lane(unit.coords["lane"])
        arc = unit.coords.get("filler_arc_id")
        model = ctx.config.models["generation"]  # 잡 설정 주입(코드 기본값 금지).
        anime_id = ctx.job.anime_id
        unavailable = (
            self.source_gate.unavailable_reason(anime_id, n) if self.source_gate is not None else None
        )
        if unavailable is not None:
            # 원천 없는 회차 — 콜 없이 이 (회차×블록)만 격리한다. 관문을 하네스 바인딩·주제어 후보보다
            # 앞에 두는 이유: 둘 다 그 회차의 원천 글을 읽는다(없는 원천을 읽으면 예고문이 후보가 된다).
            ctx.observer.mark(MarkerKind.ISOLATION, subject=unit.key, detail=unavailable)
            return RunResult(
                output_hash=input_hash({"isolated": unit.key, "reason": unavailable}),
                isolated=True,
                detail={"reason": unavailable},
            )
        # 하네스 바인딩 — 안전 검사가 (작품×회차)를 재료로 받아야 판정하므로 단위마다 바인딩한다
        # (미주입 시 생성자 필드 그대로 — 픽스처 경로 하위호환).
        scorer, safety_check = self.scorer, self.safety_check
        if self.harness_binder is not None:
            binding = self.harness_binder.bind(anime_id, n)
            scorer, safety_check = binding.scorer, binding.safety_check

        known_topics = self._known_topics(anime_id, block, n)
        snapshot = self._snapshot(anime_id, known_topics, n)
        lines, source_ref = self._read_source(anime_id, n)
        result = extract_block(
            client=self.client,
            model=model,
            retries=self.retries,
            block=block,
            lines=lines,
            episode_ordinal=n,
            anime_id=anime_id,
            lane=lane,
            filler_arc_id=arc,
            snapshot=snapshot,
            scorer=scorer,
            safety_check=safety_check,
            open_threads=self._open_threads(anime_id, block, n, ctx.job),
            known_topics=known_topics,
            known_entries=self._known_entries(anime_id, block, n),
            name_vocabulary=(
                self._name_vocabulary(anime_id, n, ctx.job, snapshot) if self.name_grounding else None
            ),
        )
        if result.isolated:
            # 격리-진행형: 이 (회차×블록)만 격리 + 마커·경보(빈 delta '성공' 금지).
            ctx.observer.mark(
                MarkerKind.ISOLATION, subject=unit.key, detail=result.isolation_reason or "isolated"
            )
            return RunResult(
                output_hash=input_hash({"isolated": unit.key}),
                isolated=True,
                detail={"reason": result.isolation_reason},
            )

        version = self.delta_store.append_version(
            anime_id=anime_id,
            episode_ordinal=n,
            block=block,
            lane=lane,
            filler_arc_id=arc,
            facts=result.facts,
            reasoning_citations=result.reasoning_citations,
            source_ref=source_ref,
        )
        # 이번 회차 사용 보고(새 사실 없는 기존 능력) — 그 (회차×블록)의 기록을 통째로 교체한다(재추출이
        # 옛 보고를 남기지 않게). 보고 0건도 기록 0건으로 교체다.
        self.delta_store.record_usage_marks(anime_id, n, block, result.used_keys)
        for record in result.new_entities:
            self.registry.upsert_entity(record)  # 레지스트리 경유 — 다음 회차 스냅샷에 반영.
        for nm in result.new_names:
            # boundary-versioned 표시명 등록(extract 쓰기, reveal = 첫 등장 회차 as-of-N). 이미 있는 이름은
            # 건드리지 않는다 — 덮으면 뒤 회차 재등록이 정합이 내린 공개 회차·본명 표시를 되돌린다.
            self.registry.insert_name_if_absent(
                EntityName(
                    entity_id=nm.entity_id,
                    display_name=nm.display_name,
                    reveal_episode=nm.reveal_episode,
                )
            )
        if result.language_drift_count:
            # 출력 언어 고정 위반 격리 — 조용히 빠지면 en 뷰 오염이 커버리지 뒤에 숨는다(조용한 성공 금지).
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=unit.key,
                detail=f"language drift x{result.language_drift_count}(출력 언어 고정 위반)",
            )
        if result.unsupported_name_count:
            # 이름·주제어 어휘 밖 고유명 격리 — 수리 콜 뒤에도 남은 것. 사전지식이 이름 슬롯으로
            # 들어온 자리라 그 항목은 저장되지 않았다(사실은 원문에 있어도 이름이 없으면 키를 못 만든다).
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=unit.key,
                detail=f"unsupported name x{result.unsupported_name_count}(이름·주제어 어휘 밖 고유명)",
            )
        if result.cross_lane_count:
            # 교차-레인 충돌(캐논 회차에 필러 표면 동명 등) — 필러 분류 오류 의심 관측(비차단).
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=unit.key,
                detail=f"cross-lane collision x{result.cross_lane_count}(필러 분류 오류 의심)",
            )
        self._record_quality(anime_id, n, block, result)

        output_hash = input_hash(
            {"unit": unit.key, "facts": [(f.fold_key, f.kind.value) for f in version.facts]}
        )
        # 「이 회차엔 이 블록 사건이 없음」은 격리가 아니라 정상 0건이다. 단위 기록에 그 사실을
        # 남겨야 격리율에서 빠진 0건이 '누락을 놓친 것'과 구분된다(격리 지표 오염 차단).
        detail = {"absent": True} if result.absence_declared else {}
        return RunResult(output_hash=output_hash, isolated=False, detail=detail)

    def _read_source(self, anime_id: int, n: int) -> tuple[Sequence[str], Any]:
        """추출 입력 줄과 원천 판 — 원천 판을 모르는 공급(픽스처)은 판 없음으로."""
        if isinstance(self.source, PlotInputProvider):
            plot = self.source.read(anime_id, n)
            return plot.lines, plot.ref
        return self.source.lines(anime_id, n), None

    def exists(self, unit: Unit) -> bool:
        n = unit.coords["n"]
        block = Block(unit.coords["block"])
        anime_id = unit.coords["anime_id"]
        version = self.delta_store.active_version(anime_id, n, block)
        # 본문 하한 전에 빈 채로 저장된 회차 요약은 산출물이 없는 것으로 본다 — 활성 판이 있으면 어느 잡도
        # 그 회차를 다시 뽑지 않아 뷰가 영영 비었다(실측 — 작품 17 47화 v1). 러너가 그 단위만 다시 돌린다.
        return version is not None and not any(
            summary_body_missing(block, fact.payload) for fact in version.facts
        )

    def verdict(self, job: JobSpec) -> Verdict:
        # 격리-진행형: 커버리지 = 활성 버전 존재 단위. 격리 = 미존재(K 재호출 후 격리분).
        planned = self._planned_units(job)
        missing = sum(1 for u in planned if not self.exists(u))
        return Verdict(
            character=TerminationCharacter.ISOLATE_PROCEED,
            satisfied=True,  # 격리-진행형은 격리율로 판정(러너가 임계 집행).
            isolated_count=missing,
            isolation_denominator=len(planned),
            detail={"coverage_total": len(planned)},
        )

    # ── 내부 ───────────────────────────────────────────────────────
    def _planned_units(self, job: JobSpec) -> list[Unit]:
        blocks = sorted(self.selected_blocks(job), key=_block_order)  # 추출 순서 불변식.
        units: list[Unit] = []
        for axis in self.axis.episodes(job):
            for block in blocks:
                units.append(
                    Unit(
                        node=self.node_id,
                        key=unit_key(
                            self.node_id, "delta", n=axis.episode_ordinal, block=block.value
                        ),
                        coords={
                            "n": axis.episode_ordinal,
                            "block": block.value,
                            "lane": axis.lane.value,
                            "filler_arc_id": axis.filler_arc_id,
                            "anime_id": job.anime_id,
                        },
                    )
                )
        return units

    def _open_threads(self, anime_id: int, block: Block, n: int, job: JobSpec) -> tuple[OpenThread, ...]:
        """최근 사건(전투) 목록 — 이전 회차 활성 버전에서 결정적으로 낸다.

        모수는 **마지막 delta가 최근 창(`battle_open_window`) 안에 있는 키**다. 종료로 기록된 사건도
        창 안이면 싣고 그 사실을 표기한다 — 회차 끝 시점 판단이 이르게 「끝남」으로 찍힌 전투를 다음
        회차가 같은 이름으로 잇는 자리가 이 목록뿐이라, 종료됐다고 빼면 같은 전투가 새 카드로 갈린다.
        반대로 끝나지 않았어도 창 밖으로 나간 사건은 싣지 않는다 — 전 회차를 다 실으면 1화 원정에
        7화·17화의 다른 원정이 강화로 붙었다(실측). fold도 같은 창으로 자동 종료하므로 두 판단이 맞물린다.

        시작 회차는 그 키가 처음 나온 회차, 마지막 교전 회차는 `fought`가 거짓이 아닌 마지막 delta의
        회차다(옛 delta는 필드가 없어 교전으로 본다). 표시명은 레지스트리의 **이번 회차까지 노출된
        이름** 중 가장 이른 것 — 아직 밝혀지지 않은 이름을 프롬프트에 실으면 산출로 되돌아 나온다.
        """
        if block not in CONTINUING_BLOCKS:
            return ()
        # 병합된 사건은 대표 키 하나로 묶는다 — 갈린 키마다 한 줄씩 실으면 같은 전투가 두 이름으로 보인다.
        identity = self.registry.identity(anime_id)
        started: dict[str, int] = {}
        last_touched: dict[str, int] = {}
        last_fought: dict[str, int] = {}
        ended: dict[str, bool] = {}
        priors = sorted({a.episode_ordinal for a in self.axis.episodes(job) if a.episode_ordinal < n})
        for ordinal in priors:
            version = self.delta_store.active_version(anime_id, ordinal, block)
            if version is None:
                continue
            for fact in version.facts:
                key = identity.canonical(fact.fold_key)
                started.setdefault(key, ordinal)
                last_touched[key] = ordinal
                items = fact.payload.get("battle")
                rows = [item for item in items if isinstance(item, dict)] if isinstance(items, list) else []
                if any(item.get("fought", True) is not False for item in rows) or not rows:
                    last_fought[key] = ordinal
                ended[key] = fact.kind is DeltaKind.DISSIPATE or (
                    bool(rows) and all(item.get("concluded") is True for item in rows)
                )
        return tuple(
            OpenThread(
                fold_key=key,
                name=name,
                start_episode=start,
                last_fought_episode=last_fought.get(key, start),
                ended=ended.get(key, False),
            )
            for key, start in sorted(started.items())
            if n - last_touched[key] <= self.battle_open_window
            and (name := self._thread_name(key, n, identity)) is not None
        )

    def _name_vocabulary(
        self, anime_id: int, n: int, job: JobSpec, snapshot: RegistrySnapshot
    ) -> frozenset[str]:
        """이름 슬롯 어휘 — (회차 ≤ N) 살균 줄거리 전부 + 레지스트리 표시명 + 이미 쓰인 주제어.

        레지스트리 표시명은 프롬프트에 실린 것과 **같은 스냅샷**의 부를 수 있는 이름이다. 저장소 스냅샷은
        이름을 싣지 않아 이 몫이 늘 비어 있었고, 프롬프트에 보인 기존 이름을 옮겨 적은 주체가 원문에 그
        토큰이 없다는 이유로 이름 검사에서 격리됐다 — 「기존 항목을 이어받으라」는 지시와 거꾸로다.

        회차 축은 **N 이하**로 닫는다(스포일러 경계): 뒤 회차 원문의 지명이 앞 회차 이름에 실리면
        그것이 곧 전방 누출이다. 앞선 회차 모수는 이 잡의 축 ∪ 저장소의 활성 회차(온보딩·증분 어느
        잡 유형이든 같은 어휘를 보게) — 원문이 없는 회차는 건너뛴다. 줄 단위 어휘는 회차별로 캐시된다.
        """
        cache = self._vocab_cache.setdefault(anime_id, {})
        episodes: set[int] = {n}
        episodes |= {e.episode_ordinal for e in self.axis.episodes(job) if e.episode_ordinal <= n}
        for block in Block:
            episodes |= {e for e in self.delta_store.active_episodes(anime_id, block) if e <= n}
        words: set[str] = set()
        for episode in sorted(episodes):
            if episode not in cache:
                try:
                    lines = self.source.lines(anime_id, episode)
                except LookupError:
                    continue  # 원문이 없는 회차(미수집·범위 밖) — 어휘에 기여할 것이 없다.
                cache[episode] = name_vocabulary(*lines)
            words |= cache[episode]
        words |= name_vocabulary(*(name for names in snapshot.visible_names.values() for name in names))
        for block in Block:
            if uses_topic_key(block) and has_topic_field(block):
                words |= name_vocabulary(*(t.topic for t in self._known_topics(anime_id, block, n)))
        return frozenset(words)

    def _known_topics(self, anime_id: int, block: Block, n: int) -> tuple[KnownTopic, ...]:
        """이전 회차들이 이미 다룬 주제어 목록 — 이전 회차 활성 버전에서 결정적으로 낸다.

        주제 키는 주제어 슬러그에서 나오므로, 모델이 같은 대상을 다른 표현으로 부르면 그 자리에서
        별개 카드로 갈라진다. 갈라진 뒤에는 fold가 키 단위라 어느 단계도 둘을 다시 붙이지 못한다 —
        재사용은 추출 콜에서 한 번 성립하거나 영영 성립하지 않는다. 그래서 지속 사건 목록과 같은
        방식으로 기존 주제어를 콜에 실어, 같은 대상 판단이 가능한 자리에 재료를 둔다.

        모수는 **작품 축**(저장소의 활성 회차 전부)이다 — 잡 회차 범위로 세면 증분 잡이 앞선
        회차의 주제를 통째로 못 봐, 온보딩에서 접히던 주제가 증분에서 새 키로 갈라진다(잡 유형에
        따라 결과가 갈리는 재현 갭). 지속 사건 목록(_open_threads)은 여전히 잡 축이다 — 그쪽
        모수 전환은 별도 판단 대기라 여기서 건드리지 않는다.

        키별 **첫 등장 회차**와 그때의 주제어를 쓴다: 나중 회차가 표현을 바꿔도 같은 키면 처음 쓴
        표현이 그 키의 이름이고, 그 표현이 곧 응답 스키마의 지목 라벨이다.

        소멸된 항목도 뺀 채로 두지 않는다 — 목록의 목적이 '무엇을 이미 다뤘나'라, 철회된 항목을
        감추면 모델이 같은 대상을 새 제목으로 다시 낸다(철회가 도로 풀린다).

        **후보를 뽑는 축이 빈도에서 관련도로 바뀌었다.** 종전에는 작품 축 전량을 등장 회차 수로
        잘랐는데, 그러면 회차가 쌓일수록 옛 주제가 상한 밖으로 밀려나 이어받을 길이 사라진다
        (장편에서 구조적으로 발생한다). 지금은 두 몫으로 뽑는다 — ① 직전 k화가 낸 주제 전부
        ② **이번 회차 줄거리가 실제로 표면을 쓴** 기존 주제. ②가 회차 수와 무관하게 옛 주제를
        끌어오고, ①이 줄거리가 이름 대신 대명사로 받는 경우를 받는다. 결과 목록 크기가 작품
        길이가 아니라 「이 회차가 실제로 건드리는 것」에 비례한다.

        ②의 표면 판정은 게이트의 **치환 축**을 그대로 쓴다(새 매칭 축 발명 금지). 그 축은 "원문이
        이 표면을 실제로 썼는가"에 답하도록 좁게 잡혀 있어, 넓은 검출 축을 쓸 때 생기는 오탐이
        후보 목록을 오염시키지 않는다. 여기서 오탐의 손해는 누출이 아니라 후보 잡음이지만, 잡음이
        많으면 지목 열거가 커지고 모델이 엉뚱한 대상을 지목할 여지가 는다.
        """
        if not uses_topic_key(block) or not has_topic_field(block):
            return ()
        first: dict[str, tuple[int, str]] = {}
        last_episode: dict[str, int] = {}
        last_kind: dict[str, DeltaKind] = {}
        priors = [
            episode
            for episode in self.delta_store.active_episodes(anime_id, block)
            if episode < n
        ]
        for ordinal in priors:
            version = self.delta_store.active_version(anime_id, ordinal, block)
            if version is None:
                continue
            for fact in version.facts:
                topic = topic_word(block, fact.payload)
                if topic is not None:
                    first.setdefault(fact.fold_key, (ordinal, topic))
                    last_episode[fact.fold_key] = ordinal
                    last_kind[fact.fold_key] = fact.kind
        if not first:
            return ()

        recent_floor = n - KNOWN_TOPICS_RECENT_WINDOW
        plot = "\n".join(self.source.lines(anime_id, n))
        mentioned = set(
            present_surfaces(plot, [topic for _, topic in first.values()], strict=True)
        )
        # ①② 이번 회차와 관련 있는 것 — 최근 창 + 줄거리가 표면을 쓴 주제. 강화가 겨냥하는 몫이다.
        related = {
            key
            for key, (_, topic) in first.items()
            if last_episode.get(key, 0) >= recent_floor or topic in mentioned
        }
        # ③ 아직 소멸되지 않은 주제 — **소멸이 겨냥하는 몫**이라 관련도로 좁히면 안 된다.
        #
        # 강화와 소멸은 후보에 요구하는 것이 다르다. 강화는 「이번 회차와 관련 있는 것」이면 되지만,
        # 소멸(철회·종결)의 대상은 「아직 열려 있는 것」 전부다 — 20화에서 해소되는 2화 단서의 제목이
        # 20화 줄거리에 문구 그대로 재등장할 이유가 없고(카드 제목은 모델이 지은 문장형이다) 최근
        # 창에도 없다. 그 둘로만 후보를 좁히면 그 단서를 종결시킬 **문법 자체가 사라져** 해소된
        # 떡밥이 영영 보드에 남는다. 지속 사건 블록이 진행 중 사건 목록을 따로 싣는 것과 같은 축이다.
        open_topics = {
            key for key in first if last_kind.get(key) is not DeltaKind.DISSIPATE
        } - related
        selected = set(related)
        room = KNOWN_TOPICS_LIMIT - len(selected)
        if room > 0 and open_topics:
            # 관련분을 먼저 채우고 남은 자리를 열린 주제로 — 넘치면 최근에 다뤄진 쪽을 남긴다
            # (동률은 첫 등장이 이른 쪽, 그다음 키 순 — 결정적).
            selected |= set(
                sorted(open_topics, key=lambda key: (-last_episode[key], first[key][0], key))[:room]
            )
        elif len(selected) > KNOWN_TOPICS_LIMIT:
            selected = set(
                sorted(selected, key=lambda key: (-last_episode[key], first[key][0], key))[
                    :KNOWN_TOPICS_LIMIT
                ]
            )
        return tuple(
            KnownTopic(fold_key=key, topic=topic, first_episode=ordinal)
            for key, (ordinal, topic) in sorted(first.items())
            if key in selected
        )

    def _known_entries(self, anime_id: int, block: Block, n: int) -> tuple[KnownEntry, ...]:
        """엔티티 키 카드 블록의 「이미 적은 항목」 — 이전 회차 활성 버전에서 이름과 요지를 낸다.

        엔티티 키 블록은 지목 채널이 없고 재사용 수단이 이름 재민팅뿐인데, 레지스트리 렌더는 이름만
        실어 「같은 대상의 다른 표현인가」를 판별할 재료가 없다(실측 — 능력표가 1화 능력의 다른
        측면을 2화에서 새 이름으로 세워 같은 내용이 카드 두 장으로 갈렸다). 요지를 병기하면 그
        판별이 성립하고, 같은 이름을 쓰면 민팅이 같은 키로 접는다.

        이름은 그 키의 **첫 표기**(민팅 원천 — 주제어 목록과 같은 규율), 요지는 **가장 최근** 서술
        (누적된 현재 상태에 가장 가깝다)이다. 모수는 작품 축(활성 회차 전부 < n) — 주제어 목록과
        같은 이유로 잡 축이 아니다. 대상 블록은 이명 중복이 실측된 능력표뿐이다 — 전투는 종료·재개
        의미론이 따로 있어 이 목록과 지침이 충돌하고, 인물은 출연 대조 게이트가 별도 권위다.
        """
        surface = _KNOWN_ENTRY_SURFACE.get(block)
        if surface is None:
            return ()
        array_key, name_field, summary_field = surface
        names: dict[str, str] = {}
        summaries: dict[str, str] = {}
        last_touched: dict[str, int] = {}
        order: list[str] = []
        priors = [
            episode
            for episode in self.delta_store.active_episodes(anime_id, block)
            if episode < n
        ]
        identity = self.registry.identity(anime_id)
        for ordinal in priors:
            version = self.delta_store.active_version(anime_id, ordinal, block)
            if version is None:
                continue
            for fact in version.facts:
                key = identity.canonical(fact.fold_key)
                rows = fact.payload.get(array_key)
                if not isinstance(rows, list):
                    continue
                for row in rows:
                    if not isinstance(row, dict):
                        continue
                    name = str(row.get(name_field) or "").strip()
                    if not name:
                        continue
                    if key not in names:
                        names[key] = name
                        order.append(key)
                    last_touched[key] = ordinal
                    summary = str(row.get(summary_field) or "").strip()
                    if summary:
                        summaries[key] = summary
        if len(order) > KNOWN_ENTRIES_LIMIT:  # 상한 초과는 최근순으로 남긴다(주제어 목록과 같은 백스톱).
            keep = set(
                sorted(order, key=lambda key: (-last_touched[key], key))[:KNOWN_ENTRIES_LIMIT]
            )
            order = [key for key in order if key in keep]
        return tuple(
            KnownEntry(name=names[key], summary=summaries.get(key, ""), fold_key=key)
            for key in order
        )

    def _snapshot(
        self, anime_id: int, known_topics: Sequence[KnownTopic], n: int
    ) -> RegistrySnapshot:
        """레지스트리 스냅샷 + 이미 쓰인 주제 키 + **부를 수 있는 이름** — 민팅이 경유하는 상태 전량.

        엔티티 저장소는 `entity` 테이블만 알아서 주제 키를 담지 못한다(주제 키는 엔티티 행을 만들지
        않는다). 그래서 이미 쓰인 주제 키 집합은 delta 체인에서 오고, 그 합류를 노드가 한다 — 저장소
        경계를 넘지 않으면서 「모든 fold 키는 레지스트리 스냅샷 경유」가 주제 키에도 성립한다.

        표시명 합류도 같은 자리다. 진행 중 사건 목록은 이미 이름만 싣고 키는 안 싣는데(`_thread_name`)
        스냅샷 채널만 그 규율 밖이었다 — 모델이 지목할 이름이 없으니 키를 이름 자리에 적었고, 같은
        인물이 회차마다 갈렸다. 대표 표시명은 두 채널이 같은 산식(reveal ≤ N 중 가장 이른 것)이고,
        스냅샷은 그 밖의 부를 수 있는 이름도 함께 싣는다 — 프롬프트는 이름마다 한 줄, 민팅은 어느
        이름으로 불려도 같은 엔티티로 접는다.
        """
        snapshot = self.registry.snapshot(anime_id)
        identity = snapshot.identity
        # 이 회차에 걸린 회차 기준 나누기(FDH-355) — 나눌 엔티티의 이름은 이 회차부터 새 인물의 이름이다(새
        # 인물이 복사본을 가진다). 대표 밑으로 모으면 이름 조회가 그 이름을 대표에게 돌려준다.
        reader = getattr(self.registry, "splits", None)
        splits = {
            source: target
            for source, (from_episode, target) in (reader(anime_id) if reader is not None else {}).items()
            if n >= from_episode
        }
        # 부를 수 있는 이름을 **대표 id 밑으로** 모은다 — 병합된 원천의 이름도 대표의 이름이고, 같은
        # 이름(정규 키)은 가장 이른 공개 회차 하나로 접는다. 원천을 따로 실으면 같은 사람이 두 줄로
        # 보이고, 이름 조회가 주인 둘로 갈려 슬러그 경로로 떨어진다.
        earliest: dict[str, dict[str, tuple[int, str]]] = {}
        for nm in self.registry.all_names(anime_id):
            if nm.reveal_episode > n or nm.entity_id in splits:
                continue
            root = identity.canonical(nm.entity_id)
            if root not in snapshot.entities:
                continue
            key = display_name_key(nm.display_name)
            seen = earliest.setdefault(root, {}).get(key)
            candidate = (nm.reveal_episode, nm.display_name)
            if seen is None or candidate < seen:
                earliest[root][key] = candidate
        visible: dict[str, tuple[str, ...]] = {
            root: tuple(name for _reveal, name in sorted(by_key.values()))
            for root, by_key in earliest.items()
        }
        topics = (
            frozenset(t.fold_key for t in known_topics) if known_topics else snapshot.topic_keys
        )
        return replace(
            snapshot,
            topic_keys=topics,
            display_names={eid: names[0] for eid, names in visible.items()},
            visible_names=visible,
            splits=splits,
        )

    def _thread_name(self, entity_id: str, n: int, identity: IdentityMap = EMPTY_IDENTITY) -> str | None:
        """그 키의 표시명(reveal ≤ N 중 가장 이른 것). 이름이 없으면 목록에서 뺀다 — 키만 남은
        항목은 모델이 무엇을 가리키는지 알 수 없고, 키 문자열은 프롬프트에 싣지 않는다. 병합된 키는
        대표와 구성원의 이름을 함께 본다."""
        root = identity.canonical(entity_id)
        names = [
            nm
            for member in identity.members(root)
            for nm in self.registry.names_of(member)
            if nm.reveal_episode <= n
        ]
        if not names:
            return None
        return min(names, key=lambda nm: (nm.reveal_episode, nm.display_name)).display_name

    def _record_quality(self, anime_id: int, n: int, block: Block, result) -> None:
        if self.recorder is None or result.harness_decision is None:
            return
        # 하네스 루프 종료 시 판정·정지 사유 영속(기록 주체 = 지휘자, 테이블 = — 통합 시 치환).
        self.recorder.record(
            QualityReviewRecord(
                anime_id=anime_id,
                episode_ordinal=n,
                block=block.value,
                layer="delta",
                decision=result.harness_decision,
                stop_reason=result.harness_stop_reason,
                confidence=result.harness_confidence if result.harness_confidence is not None else 0.0,
                rounds=result.harness_rounds,
                findings=result.harness_findings,
                # 무판정 정지에서 「왜 판정이 없나」를 말하는 값. 기록 헬퍼가 사유 문구를 지을 때
                # 이 목록을 그대로 싣는다 — 운영에서 서버 로그를 볼 수 없어도 원인이 행에 남는다.
                judge_failures=result.harness_judge_failures,
            )
        )
