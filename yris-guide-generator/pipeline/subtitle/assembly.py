"""자막 슬라이스 배선 헬퍼 — 4개 노드 + 3개 명령 소화기를 주입 의존으로 조립.

프로덕션 노드 레지스트리(`pipeline.assembly` 관례)는 **타 슬라이스 CodeGen 후 배선**(cross-slice
통합 단계)이라 이 슬라이스는 자기 노드·소화기 조립만 제공한다. 러너 레지스트리에 합류시키는 최종
배선은 통합 단계 몫이다.

# 통합 시: 실 어댑터 주입 — SubtitleStore=PostgresSubtitleStore · SubtitleSource= subs base ·
#   EpisodeAxisPort/DeltaPort/RegistryPort=각 소유 슬라이스 저장소 · DeltaScorer= harness ·
#   LlmClient=llm/ 마스킹 미들웨어 경계. 지금은 접점 로컬 Protocol(픽스처 주입)로 검증한다.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING

from orchestration.dag import ENRICH, MAPPING_VALIDATE, SCORE, SUBTITLE_DERIVE
from orchestration.increment import MAPPING_CORRECT, SUBTITLE_ABSENCE_CONFIRM

from pipeline.subtitle.derive import SubtitleDeriveNode
from pipeline.subtitle.enrich import (
    EnrichNode,
    make_enrich_promote_digester,
    make_enrich_reject_digester,
)
from pipeline.subtitle.mapping import (
    MappingValidateNode,
    make_absence_confirm_digester,
    make_mapping_correct_digester,
)
from pipeline.subtitle.score import ScoreNode

if TYPE_CHECKING:
    from collections.abc import Callable, Collection, Sequence

    from llm.client_extract import StructuredExtractionClient
    from llm.prompts_subtitle import SubtitlePromptStore
    from orchestration.nodes import Node

    from pipeline.subtitle.config import SubtitleConfig
    from pipeline.subtitle.ports import (
        DeltaPort,
        DeltaScorer,
        EpisodeAxisPort,
        NameSurfacePort,
        RegistryPort,
        SubtitleSource,
    )
    from pipeline.subtitle.store import SubtitleStore

# review_command 유형 중 이 슬라이스가 소화하는 것.
ENRICH_PROMOTE = "enrich_promote"
ENRICH_REJECT = "enrich_reject"


@dataclass(frozen=True)
class SubtitleDeps:
    """자막 노드·소화기 조립에 필요한 주입 의존(통합 시 실 어댑터로 치환)."""

    store: SubtitleStore
    adapter: SubtitleSource
    axis: EpisodeAxisPort
    delta_port: DeltaPort
    registry: RegistryPort
    scorer: DeltaScorer
    llm: StructuredExtractionClient  # structured 채널(derive·score·enrich 전부 responseSchema 강제)
    prompts: SubtitlePromptStore
    subtitle_config: SubtitleConfig
    # derive의 결정적 이름 스캔 입력. 미배선(None)이면 스캔 없이 모델 파생분만 노출 근거가 된다 —
    # 근거가 주는 방향이라 마스킹은 느슨해지지 않는다.
    names: NameSurfacePort | None = None
    # 작품 → 자막 원천 회차 집합 — enrich가 그 회차 delta의 coverage-gap을 보강하지 않는다(자막 줄거리에서
    # 나온 delta를 같은 자막의 파생 사실로 보강·확인하는 자기 확인 차단). None = 전 회차 위키 원천.
    subtitle_basis: Callable[[int], Collection[int]] | None = None
    # (작품, 회차) → 자막 원천 회차의 검증 통과 줄거리 문장 — 채점이 그 회차 근거로 싣고, 환각 지목도 다시
    # 본다. None(또는 위키 원천 회차에서 None을 답함) = 줄거리 없는 근거·재확인 없음(종전 그대로).
    synopsis_sentences: Callable[[int, int], Sequence[str] | None] | None = None


def build_subtitle_nodes(deps: SubtitleDeps) -> dict[str, Node]:
    """자막 슬라이스 소유 4개 DAG 노드 조립(러너 레지스트리 합류는 통합 단계)."""
    return {
        MAPPING_VALIDATE: MappingValidateNode(
            store=deps.store, adapter=deps.adapter, axis=deps.axis,
            subtitle_config=deps.subtitle_config,
        ),
        SUBTITLE_DERIVE: SubtitleDeriveNode(
            store=deps.store, adapter=deps.adapter, axis=deps.axis, llm=deps.llm,
            prompts=deps.prompts, subtitle_config=deps.subtitle_config, names=deps.names,
        ),
        SCORE: ScoreNode(
            store=deps.store, delta_port=deps.delta_port, axis=deps.axis, llm=deps.llm,
            prompts=deps.prompts, subtitle_config=deps.subtitle_config,
            # 검역 인용의 엔티티 대조 어휘(delta 엔티티 → 표시명) — enrich와 같은 포트.
            registry=deps.registry,
            synopsis=deps.synopsis_sentences,
        ),
        # enrich는 adapter를 받지 않는다 — 입력이 자막 전문이 아니라 store의 파생 사실 목록이라
        # 자막 재조회가 소멸했다(SubtitleDeps.adapter 자체는 mapping·derive가 계속 쓴다).
        ENRICH: EnrichNode(
            store=deps.store, delta_port=deps.delta_port, axis=deps.axis, registry=deps.registry,
            scorer=deps.scorer, llm=deps.llm, prompts=deps.prompts,
            subtitle_config=deps.subtitle_config, subtitle_basis=deps.subtitle_basis,
        ),
    }


def build_subtitle_digesters(deps: SubtitleDeps) -> dict[str, Callable]:
    """자막 슬라이스 소화기 4종 조립(매핑 교정·부재 확정은 러너가 ②′ 진입 전 선행 소화)."""
    return {
        MAPPING_CORRECT: make_mapping_correct_digester(deps.store, deps.axis, deps.adapter),
        SUBTITLE_ABSENCE_CONFIRM: make_absence_confirm_digester(deps.store),
        ENRICH_PROMOTE: make_enrich_promote_digester(deps.store, deps.delta_port),
        ENRICH_REJECT: make_enrich_reject_digester(deps.store),
    }
