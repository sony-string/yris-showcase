"""정합 노드 — 결정적 정합을 러너 노드 인터페이스로 감싼다. **독립 실행 노드**.

정합은 추출 러너의 꼬리가 아니라 DAG 정식 노드다 — 정합만 재실행 가능. **선행 = 자막 derive(②′)
완료**(구조 변화 1). 종료 조건 = 정리→하향 순서 완료 + 의심 surface 큐 산출(**차단형**).

노드가: `reconcile`(순수) 호출 → 병합 간선·reveal 하향을 레지스트리에 반영 → 의심을 surface 큐에 낸다.
병합은 원천 행을 지우지 않는 간선이다(`entity.merged_into` — 읽는 쪽이 `registry.identity`로 푼다).
reveal 근거(자막 derive 사실)는 주입(상류 실행 결합 금지). LLM 무관여(결정적).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from dataclasses import replace as dc_replace
from typing import TYPE_CHECKING, Protocol, runtime_checkable

from observability.trace import MarkerKind
from orchestration.hashing import input_hash, unit_key
from orchestration.nodes import RunResult, TerminationCharacter, Unit, Verdict
from registry.identity import crosses_mask_link
from registry.name_class import NAME_CLASS_PERSON, NON_PERSON_CLASSES

from pipeline.cast import MATCH_ALIAS, CastIndex, build_cast_gate, is_confident_person_id
from pipeline.reconcile.classify import classify_entity
from pipeline.reconcile.join import cast_join_edges
from pipeline.reconcile.reconcile import MergeAction, Suspicion, reconcile

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping, Sequence

    from orchestration.job import JobSpec
    from orchestration.nodes import NodeContext
    from registry.entity import EntityName
    from registry.store import RegistryStore

    from pipeline.cast import CastMember
    from pipeline.reconcile.reconcile import RevealEvidence, SurfaceLink

NODE_ID = "reconcile"

# 가면↔본명 대응 **후보**의 의심 사유 — 소스 정체 별칭(alternativeSpoiler)으로 대조된 엔티티를
# 어드민이 훑는 큐 신호. 레지스트리 스탬프(is_real_name·mask_of)는 하지 않는다: 하향 제외와의
# 순서·효력 범위(공개 본명까지 동결되는 과차단), 소비처 alias_of와의 방향 정본, 어드민 해제의
# 영속 축이 함께 정해져야 안전하다(적대 검증 발견 — 자동 스탬프는 첫 실행에서 하향보다 늦게
# 걸리고, 걸린 뒤에는 정당한 하향까지 영구히 막는다). 그전까지 대응은 관측으로만 흐른다.
MASK_LINK_CANDIDATE = "mask_link_candidate"


@runtime_checkable
class SuspicionSink(Protocol):
    """의심 surface 큐(가드 — 어드민 큐 신호, 회귀 가시화). 비차단.

    `replace`가 정본 표면이다: 정합은 **상태 수렴 연산**이라 매 실행이 그 작품의 의심 집합 전체를
    다시 낸다. 한 건씩 append하면 원인이 교정돼 더는 나오지 않는 의심이 큐에 영구히 남아, 어드민이
    보는 큐가 "지금 의심스러운 것"이 아니라 "한 번이라도 의심됐던 것"이 된다(회귀 가시화의 반대).
    """

    def replace(self, anime_id: int, suspicions: Sequence[Suspicion]) -> None: ...


@dataclass
class InMemorySuspicionSink:
    """테스트·로컬 수집 sink."""

    items: list = field(default_factory=list)

    def replace(self, anime_id: int, suspicions) -> None:
        # PG 어댑터와 같은 **교체** 의미론(단일 작품 기판 — 전량 교체). append로 두면 프로덕션에서
        # 다음 정합에 사라질 항목이 테스트에서만 살아남아, 큐 수명 차이가 초록 게이트에 가려진다.
        self.items = list(suspicions)

    def surface(self, suspicion) -> None:
        self.items.append(suspicion)

    def of_reason(self, reason: str) -> list:
        return [s for s in self.items if s.reason == reason]


@dataclass
class ReconcileNode:
    """정합 DAG 노드 — 보수 병합·reveal 하향 반영·의심 surface(독립 실행)."""

    registry: RegistryStore
    evidence: Callable[[JobSpec], Sequence[RevealEvidence]]
    suspicions: SuspicionSink
    # 교차 스크립트 연결(KO·JA 표면 ↔ 레지스트리 표시명) 공급 — 미주입이면 연결 없음(영어 표시명
    # 축만으로 하향). 상류 실행 결합을 만들지 않도록 근거와 같은 콜러블 주입 형태를 쓴다.
    links: Callable[[JobSpec], Sequence[SurfaceLink]] = lambda _job: ()
    # 출연 목록(정체 별칭 → 가면↔본명 링크 생산 재료) — 미주입이면 링크 생산 없음(종전 동작).
    cast: Callable[[JobSpec], Sequence[CastMember]] = lambda _job: ()
    # 관계도 (주체, 관계 대상) 쌍 — 자동 병합의 거부 근거(서로 관계로 이어진 두 엔티티는 다른 사람이다).
    relations: Callable[[JobSpec], Sequence[tuple[str, str]]] = lambda _job: ()
    node_id: str = NODE_ID

    def plan(self, job: JobSpec, config) -> Sequence[Unit]:
        # 작품 단위 정합 1단위(엔티티 전역 coref·reveal 교정). 재실행 가능(독립).
        return [
            Unit(
                node=self.node_id,
                key=unit_key(self.node_id, "reconcile", anime=job.anime_id),
                coords={"anime_id": job.anime_id},
            )
        ]

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        anime_id = ctx.job.anime_id
        identity = self.registry.identity(anime_id)
        names = self.registry.all_names(anime_id)
        members = list(self.cast(ctx.job))
        # 이름 분류가 병합보다 먼저다 — 집단·서술·가족 지칭은 사람 병합에 끼지 않는다(「Kenny's squad」가
        # 케니 무리로 접히면 조직의 사실이 한 사람 카드로 들어간다).
        classes = self._classify(anime_id, names, members)
        entities = self.registry.all_entities(anime_id)
        # 어드민이 되돌렸거나 직접 고정한 병합(잠금)은 정합이 다시 잇지 않는다 — 어느 쪽 방향으로도.
        locked = self.registry.locked_entities(anime_id)
        joins = [
            MergeAction(source=edge.source, target=edge.target, origin="reconcile_cast")
            for edge in cast_join_edges(
                names=names,
                identity=identity,
                members=members,
                related=self.relations(ctx.job),
                excluded={eid for eid, cls in classes.items() if cls != NAME_CLASS_PERSON}
                | locked,
                lanes={e.entity_id: e.origin_lane.value for e in entities},
            )
            # 가면↔본명 무리는 저장소가 거절한다 — 거절될 간선을 계산에 남기지 않는다.
            if not crosses_mask_link(names, identity, edge.source, edge.target)
        ]
        result = reconcile(
            entities=entities,
            names=names,
            reveal_evidence=self.evidence(ctx.job),
            surface_links=self.links(ctx.job),
            identity=identity,
            joins=joins,
            locked=locked,
        )
        # 1. 정리(병합 간선) 반영 → 2. reveal 하향 반영(순서는 reconcile이 이미 강제). 간선은 원천 행을
        # 지우지 않는다 — 잠긴 행(어드민이 되돌린 병합)·이미 간선이 있는 행은 저장소가 거절한다.
        applied = [
            merge
            for merge in result.merges
            if self.registry.set_redirect(merge.source, merge.target, origin=merge.origin)
        ]
        for merge in applied:
            if merge.origin == "reconcile_cast":
                ctx.observer.mark(
                    MarkerKind.ISOLATION,
                    subject=f"reconcile:join:{merge.source}",
                    detail=f"출연 목록 자동 병합 → {merge.target}(되돌리기: merged_into 비우고 잠금)",
                    alerting=False,
                )
        for down in result.reveal_downs:
            self._apply_reveal_down(down)
        reclassified = self._write_classes(anime_id, classes)
        # 3. 가면↔본명 대응 후보 관측(레지스트리 비변이 — 스탬프 유보 근거는 MASK_LINK_CANDIDATE).
        mask_candidates = self._mask_link_candidates(ctx.job, classes)
        # 의심 surface 큐(비차단) — **집합 교체**다. 이번 실행이 낸 것이 곧 지금의 의심이고,
        # 교정으로 사라진 의심은 여기서 큐를 떠난다(원인 교정 → 재정합이 해소 경로다).
        suspicions = [*result.suspicions, *mask_candidates]
        self.suspicions.replace(anime_id, suspicions)

        return RunResult(
            output_hash=input_hash(
                {
                    "edges": list(self.registry.identity(anime_id).edges_digest_items),
                    "classes": sorted(
                        (eid, cls) for eid, (cls, _o) in self.registry.name_classes(anime_id).items()
                    ),
                    "downs": [(d.entity_id, d.new_reveal) for d in result.reveal_downs],
                    "mask_candidates": [s.subject for s in mask_candidates],
                }
            ),
            isolated=False,
            detail={
                "suspicions": len(suspicions),
                "reveal_downs": len(result.reveal_downs),
                "mask_link_candidates": len(mask_candidates),
                "redirects": len(applied),
                "reclassified": reclassified,
            },
        )

    def _classify(
        self, anime_id: int, names: Sequence[EntityName], members: Sequence[CastMember]
    ) -> dict[str, str]:
        """인물 종류 엔티티마다 이름 분류(물리 id 단위 — 병합 거부 재료이자 기록 대상)."""
        index = CastIndex.build(members) if members else None
        surfaces: dict[str, list[str]] = {}
        for name in sorted(names, key=lambda n: (n.entity_id, n.reveal_episode, n.display_name)):
            if name.entity_id.split(":")[1:2] == ["character"]:
                surfaces.setdefault(name.entity_id, []).append(name.display_name)
        return {eid: classify_entity(found, index) for eid, found in surfaces.items()}

    def _write_classes(self, anime_id: int, classes: Mapping[str, str]) -> int:
        """분류를 레지스트리에 적는다(바뀐 것만, 어드민 값은 저장소가 거절) — 적은 수를 돌려준다."""
        stored = self.registry.name_classes(anime_id)
        written = 0
        for entity_id, name_class in sorted(classes.items()):
            value = None if name_class == NAME_CLASS_PERSON else name_class
            if stored.get(entity_id, (None, None))[0] == value:
                continue
            if self.registry.set_name_class(entity_id, value):
                written += 1
        return written

    def _mask_link_candidates(
        self, job: JobSpec, classes: Mapping[str, str] | None = None
    ) -> list[Suspicion]:
        """정체 별칭으로 대조된 엔티티의 **후보 보고** — 매 실행 현재 상태 전량(멱등).

        소스 정체 별칭(alternativeSpoiler)만 본다 — 통칭(alternative)은 표기 변형이지 정체 축이
        아니다. 「신규만 보고」는 금지다: 의심 큐는 집합 교체라 다음 실행의 replace가 이전 보고를
        지우므로, 신규만 내면 어드민이 두 잡 사이에 큐를 열지 않은 항목이 영영 사라진다. 전량
        재보고는 교체 의미론과 정합하고(같은 항목은 같은 행), 대응이 소스에서 사라지면 다음
        실행이 자연히 큐에서 내린다.
        """
        members = list(self.cast(job))
        if not members:
            return []
        identity = self.registry.identity(job.anime_id)
        surfaces: dict[str, list[str]] = {}
        for name in self.registry.all_names(job.anime_id):
            root = identity.canonical(name.entity_id)
            # 사람이 아닌 지칭은 대조 모수 밖이다(물질화·가공 게이트와 같은 표면).
            if (classes or {}).get(name.entity_id, NAME_CLASS_PERSON) in NON_PERSON_CLASSES:
                continue
            if is_confident_person_id(root):
                surfaces.setdefault(root, []).append(name.display_name)
        # 임계 0 — 후보 보고는 표출 게이트와 달리 대조율 fail-safe가 필요 없다(개별 양성 매칭은
        # 목록이 부실해도 그 자체로 근거다. 게이트를 끄는 이유는 「못 맞춘 인물」의 비용이지
        # 「맞춘 인물」의 비용이 아니다).
        # 사람이 정한 짝(FDH-355)이 있는 인물은 자동 대조를 건너뛴다 — 지정한 인물을 가면 후보로 다시
        # 보고하지 않는다.
        designations = getattr(self.registry, "cast_designations", None)
        gate = build_cast_gate(
            members,
            surfaces,
            min_match_ratio=0.0,
            designations=designations(job.anime_id) if designations is not None else None,
        )
        return [
            Suspicion(subject=entity_id, reason=MASK_LINK_CANDIDATE)
            for entity_id, match in sorted(gate.matched.items())
            if match.kind == MATCH_ALIAS and match.spoiler
        ]

    def exists(self, unit: Unit) -> bool:
        # 정합은 상태 수렴 연산이라 결정적 재실행 가능(멱등) — 러너 2단 검증이 스킵 판단.
        return False

    def verdict(self, job: JobSpec) -> Verdict:
        # 차단형 — 정리→하향 순서 완료 + 의심 surface 큐 산출이 종료 조건.
        return Verdict(character=TerminationCharacter.BLOCKING, satisfied=True)

    def _apply_reveal_down(self, down) -> None:
        for name in self.registry.names_of(down.entity_id):
            if name.display_name == down.display_name:
                self.registry.upsert_name(dc_replace(name, reveal_episode=down.new_reveal))
