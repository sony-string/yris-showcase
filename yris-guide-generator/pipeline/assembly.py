"""프로덕션 컴포지션 루트 — DAG 노드 전량·명령 소화기·Eval 채점기 조립(`pipeline.assembly` 관례).

스캐폴드가 예약한 배선 지점의 실물이다. 두 소비자가 이 모듈을 이름으로 안다:

  - `orchestration.cli._assemble_nodes` → `NODE_REGISTRY` · `DIGESTERS` · `RUN_MODES`
  - `evalset.binding.production_registry` → `EVAL_SCORERS`

**설계 규율**
  - 노드·순수 함수는 건드리지 않는다 — 포트 뒤 배선만(크로스 슬라이스 접속은 `store_bridge`,
    채점 Protocol 환산은 `scoring_bridge`).
  - **주입 seam**: structured LLM 클라이언트·임베딩·소스 트랜스포트·
    저장 어댑터·잡 설정은 전부 `PipelineDeps`로 들어온다. 이 모듈은 실물 HTTP·실 LLM·PG 접속을
    스스로 만들지 않는다(Phase B 몫) — 여기서의 목표는 **조립 가능성과 계약 정합**이다.
  - **모델 배정은 잡 설정 주입**(코드 기본값 금지): 활성 프로파일 스냅샷을 로드한 쪽이
    `PipelineSettings.model_identity`·`localize_model`·`harness_model`로 넘긴다.

**프로덕션 provider seam**: `NODE_REGISTRY`/`DIGESTERS`는 지연 매핑이라 import는 항상 성공한다
(`evalset.binding`이 `EVAL_SCORERS`만 쓰려고 import해도 노드가 조립되지 않는다). 실제 접근 시점에
등록된 provider(`register_production_provider`)로 조립하며, 미등록이면 **명시 실패**한다 —
실 어댑터 부재를 빈 레지스트리로 위장하지 않는다(조용한 통과 0).
"""

from __future__ import annotations

import logging
import os
from collections.abc import Mapping as MappingABC
from dataclasses import dataclass, field, replace
from datetime import UTC, datetime
from typing import TYPE_CHECKING, Any

from adapters.base import AdapterError
from contracts.succession import COMMAND_CAUSE_PREFIX, ChangeCause
from gates.name_exposure import NameExposurePolicyTable
from harness.quality_review import InMemoryQualityReviewRecorder
from harness.slow_loop import detect_drift, holdout_rescore_required, stale_scorings
from harness.vocab import Layer, Mode
from llm import prompts_process
from llm.block_catalog import CATALOG_VERSION as BLOCK_CATALOG_VERSION
from llm.prompts_harness import HarnessPromptStore
from llm.prompts_materialize import (
    ABILITY_COMPRESS_PROMPT_VERSION,
    ABILITY_COMPRESS_SYSTEM,
    LOCALIZE_PROMPT_VERSION,
    REPAIR_REWRITE_SYSTEM,
    repair_rewrite_user,
)
from llm.prompts_subtitle import SubtitlePromptStore
from llm.prompts_synopsis import SynopsisPromptStore
from llm.prose_channel import prose_text as _prose_text
from observability.trace import MarkerKind
from orchestration.block_prereq import MUSIC_SOURCE_NONE, block_is_deterministic
from orchestration.dag import (
    COLLECT,
    ENRICH,
    EXTRACT,
    MAPPING_VALIDATE,
    MATERIALIZE,
    PROCESS,
    RECONCILE,
    SCORE,
    SUBTITLE_DERIVE,
    SUBTITLE_SYNOPSIS,
    TRANSLATE,
)
from orchestration.hashing import input_hash, unit_key
from orchestration.job import JobType
from orchestration.nodes import RunResult, TerminationCharacter, Unit, Verdict

from pipeline.cast import members_from_rows
from pipeline.collect.commands import (
    SOURCE_MAPPING_CORRECT,
    make_source_mapping_correct_digester,
)
from pipeline.collect.node import CollectAdapters, CollectNode
from pipeline.collect.plot_basis import PlotBasisSourceGate, subtitle_ordinals
from pipeline.collect.settings import CollectSettings
from pipeline.eval_binding import ScorerBindings
from pipeline.extract.block_payload import block_is_code_owned
from pipeline.extract.node import ExtractNode
from pipeline.extract.vocab import Block, Lane, is_valid_block
from pipeline.identity_commands import build_identity_digesters
from pipeline.materialize import models as mat_models
from pipeline.materialize.commands import (
    CORRECTED_PROVENANCE,
    CommandShapeRejected,
    build_view_command_digesters,
    is_view_patch,
)
from pipeline.materialize.input_hash import (
    CHANGE_EPISODE_TITLE,
    CHANGE_NAME_REVEAL,
    CHANGE_SONG_CATALOG,
    CHANGE_SUMMARY_UNIT,
    SUMMARY_KIND_BLOCK,
    SUMMARY_KIND_RECAP,
    SUMMARY_KIND_SEASON,
    ChangedDelta,
    DiscriminateResult,
    RematCandidate,
    SourceChange,
    candidate_views,
    discriminate,
    source_candidate_views,
)
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import (
    BLOCK_SEASON_SUMMARY,
    LANGS,
    NameRevealPendingRow,
    RebuildPendingRow,
    SummaryRow,
    ViewKey,
)
from pipeline.materialize.node import (
    SOURCE_LANG,
    BaselinePolicyRepo,
    MaterializeNode,
    PrefixPass1,
    RenderPrompts,
    baseline_repo,
    block_view_key,
    build_prefix,
    card_present,
    generation_behind,
    k_view_raised,
    prefix_hashes,
    prefix_pass1,
    prose_body,
    registry_digest,
    resolve_name_reveal_pending,
    resolve_rebuild_pending,
    reveal_rows_by_view,
    view_unit,
)
from pipeline.materialize.project import season_summary_row
from pipeline.materialize.recipe import RECIPE_RERUN
from pipeline.materialize.relevance import SHARED_RELEVANCE
from pipeline.materialize.review_reason import (
    BleedingDelta,
    InMemoryViewReviewReasonSink,
)
from pipeline.materialize.semantic import (
    SEMANTIC_VERSION,
    InMemorySemanticReviewSink,
    SemanticCandidate,
    review_key,
    run_semantic,
    select_semantic_batch,
)
from pipeline.materialize.signals import RiskSignals
from pipeline.materialize.translate_node import TranslateNode
from pipeline.materialize.view_repair import ViewRepairBinderImpl
from pipeline.plot_source import PlotSourceResolver, SynopsisSourceGate
from pipeline.process import models as proc_models
from pipeline.process.node import ProcessNode
from pipeline.process.song_matching import (
    SONG_LINK_CONFIRM,
    SONG_LINK_REJECT,
    SongLinkDeps,
    collect_song_links,
    has_pending_collection,
    make_song_link_confirm_digester,
    make_song_link_reject_digester,
    revalidate_song_links,
)
from pipeline.process.summary import block_summary_key
from pipeline.reconcile.join import related_pairs
from pipeline.reconcile.node import InMemorySuspicionSink, ReconcileNode
from pipeline.scoring_bridge import (
    build_delta_scorer,
    build_extract_harness_binder,
    build_view_judge,
    payload_text,
)
from pipeline.store_bridge import (
    CollectAxisProvider,
    CollectSubtitleAxis,
    CombinedNameSurfaces,
    CombinedRevealEvidence,
    EnrichedPayloadShapeUnmapped,
    ExtractDeltaPort,
    ExtractQualityReviewRecorder,
    FoldKeyCollision,
    FoldKeyUnresolved,
    GlossarySurfaceLinks,
    InMemoryViewStore,
    MaterializeRepositoryBridge,
    MusicDeltaAppender,
    ProcessRepositoryBridge,
    ProcessTables,
    RegistryExistencePort,
    SourceProseRevealEvidence,
    SubtitleRevealEvidence,
    SuccessionApplyingViewStore,
    SuccessionCauses,
    SynopsisNameSources,
    ViewQualityReviewSink,
    anime_display_title,
    contract_prior_source,
    enriched_block_value,
    iter_active_facts,
    view_store_prior_source,
)
from pipeline.subtitle.assembly import (
    ENRICH_PROMOTE,
    SubtitleDeps,
    build_subtitle_digesters,
    build_subtitle_nodes,
)
from pipeline.subtitle.synopsis.config import SYNOPSIS_MODEL_ROLES
from pipeline.subtitle.synopsis.node import InactiveSynopsisNode, SubtitleSynopsisNode

if TYPE_CHECKING:
    from collections.abc import Callable, Collection, Iterator, Mapping, Sequence

    from harness.safety import SafetyUnion
    from llm.client_extract import StructuredExtractionClient
    from orchestration.config import JobConfigSnapshot
    from orchestration.increment import CommandDigester
    from orchestration.job import JobSpec
    from orchestration.nodes import Node, NodeContext, RangeNarrowing
    from orchestration.store import ReviewCommand
    from registry.store import RegistryStore

    from pipeline.collect.assets import ImageStore
    from pipeline.collect.store import InMemoryCollectStore
    from pipeline.collect.store_pg import PostgresCollectStore
    from pipeline.extract.store import DeltaStore
    from pipeline.materialize.config import MaterializeConfig
    from pipeline.materialize.input_hash import RematCandidate
    from pipeline.materialize.localize import TranslationCacheStore
    from pipeline.materialize.ports import ViewStore
    from pipeline.process.config import ProcessConfig
    from pipeline.process.glossary import GlossaryLlm
    from pipeline.process.ports import (
        EmbeddingClient,
        RosterSource,
        SongCatalog,
        SongLinkStore,
        SpotifyLinkSource,
        YoutubeLinkSource,
    )
    from pipeline.process.song_config import SongLinkConfig
    from pipeline.process.store_pg import PostgresProcessTables
    from pipeline.process.summary import SummaryLlm
    from pipeline.subtitle.config import SubtitleConfig
    from pipeline.subtitle.ports import SubtitleSource
    from pipeline.subtitle.store import SubtitleStore
    from pipeline.subtitle.synopsis.config import SynopsisConfig
    from pipeline.subtitle.synopsis.store import SynopsisStore

# review_command 유형 중 이 루트가 배선하는 것(자막 3종은 subtitle assembly가 제공).
GLOSSARY_CORRECT = "glossary_correct"
# 게시 판단 2종 — 집행은 쓰기 계약이 명령 적재와 같은 트랜잭션에서 이미 마쳤다(아래 소화기 참조).
SOFT_HIDE = "soft_hide"
SOFT_HIDE_RELEASE = "soft_hide_release"

# 재물질화 full_sweep 사유(장부 키 — 성분 축조차 못 세우는 렌더 입력 변경).
# 작품 축 메타 교정(작품 타이틀 등)은 뷰를 가리는 축이 없어 전 뷰 sweep으로 떨어진다.
META_CORRECTION = "anime_meta_correction"

# 재물질화 full_sweep 사유 — **엔티티 축 성분**(글로서리 표기·이름 노출 정책)도 여기로 간다.
# 규칙표의 엔티티 반경(`RULE_ENTITY_FIRST_SEEN` — "해당 용어·엔티티 등장 delta 보유 뷰")은 delta가
# **어느 용어를 담는지**를 알아야 성립하는데, 현행 delta 읽기 표면의 `entity_ids`는 fold 키 하나뿐이라
# '등장'을 표현하지 못한다: A의 표기 교정이 B-키 delta의 프로즈에 실린 A 이름에는 닿지 않아, 그 뷰가
# 옛 표기로 남는다(QC-4). 색인이 용어 등장을 담기 전까지 이 두 축은 넓은 쪽을 유지한다.
GLOSSARY_CORRECTION = "glossary_correction"
NAME_POLICY_CHANGE = "name_policy_change"
CAST_CHANGE = "character_cast_change"

# 비-delta 원천 변경 종류는 규칙표 어휘(`input_hash.CHANGE_*`)를 그대로 쓴다 — 발행처가 자기
# 문자열을 지으면 규칙 없는 종류가 조용히 전면으로 떨어지고, 그 사실이 발행 자리에서 안 보인다.

# 승계 판정의 변경 원인 이름. 사람 해소분 어휘(`contracts.succession.HUMAN_RESOLVED_KINDS`)에
# 있는 것은 메타 수기 교정 하나뿐이고, 나머지 셋은 기계 산출이라 그 어휘 밖 이름을 쓴다 —
# 이름이 어휘에 들어 있느냐가 곧 자동 승인 여부라, 새 이름을 지을 때는 그 사실을 먼저 본다.
META_CORRECTION_CAUSE = "meta-correction"
NAME_POLICY_CAUSE = "name-policy-derived"
GLOSSARY_DERIVED_CAUSE = "glossary-derived"
CAST_DERIVED_CAUSE = "cast-derived"

SUMMARY_REGENERATED_CAUSE = "summary-regenerated"

_LOG = logging.getLogger(__name__)

# 증분 잡 실행 모드 이름(due 링크 재검증, 케이스 35).
SONG_LINK_REVALIDATE = "song_link_revalidate"
# 느린 루프 판정 실행 모드(루브릭 무효화 후보·블록 pass율 급변. LLM 콜 0).
HARNESS_SLOW_LOOP = "harness_slow_loop"

# process 노드에 얹는 삽입곡 링크 수집 단위의 종류 키(`ProcessNode`의 4 서브스테이지와 같은 축).
SONG_LINK_UNIT_KIND = "song_link"

# process 노드에 얹는 곡 해설 ko↔en 자동 번역 단위의 종류 키(작품 단위 1회 — 곡은 회차 축이 아니다).

# collect 노드에 얹는 곡 자산 → 06 결정론 delta 단위의 종류 키(작품 단위 1회).
MUSIC_SOURCE_UNIT_KIND = "music_source"

# 소화기 표면에서 **비차단 잔존**(False)으로 환산할 설계-미확정 실패(store_bridge 명시 실패 3종 +
# 블록 어휘 위반 ValueError). 그 외 예외는 `orchestration.increment` 백스톱이 받는다.
_DIGEST_DESIGN_GAPS: tuple[type[BaseException], ...] = (
    EnrichedPayloadShapeUnmapped,
    FoldKeyCollision,
    FoldKeyUnresolved,
    ValueError,
)


def _section_rewriter(client: Any, model: str):
    """프로즈 절 재작성기(충실성 수리) — 지적 사유·수리 노트를 그 절에만 반영해 고쳐 쓴다.

    실패는 None(수리 루프가 미배선으로 기록·정체 판정) — 예외를 삼키되 런 중단 사유는 승격한다.
    """
    from llm.prose_channel import PROSE_TEXT_SCHEMA

    def rewrite(section: str, text: str, finding: Any) -> str | None:
        notes = f"- {finding.reason}"
        if getattr(finding, "repair_hint", ""):
            notes += f"\n  수리 방향: {finding.repair_hint}"
        try:
            out = client.complete_structured(
                model=model,
                system=REPAIR_REWRITE_SYSTEM,
                user=repair_rewrite_user(section, text, notes),
                schema=PROSE_TEXT_SCHEMA,
                purpose="materialize:repair-rewrite",
            )
            return _prose_text(out)
        except Exception as exc:
            if getattr(exc, "aborts_run", False):
                raise
            return None

    return rewrite


def _ability_compressor(client: Any, model: str):
    """능력 설명 압축기 — 임계 초과 행 설명을 핵심 위주로 줄인다(실패 None = 원문 유지)."""
    from llm.prose_channel import PROSE_TEXT_SCHEMA

    def compress(text: str) -> str | None:
        try:
            out = client.complete_structured(
                model=model,
                system=ABILITY_COMPRESS_SYSTEM,
                user=f"[text]\n{text}",
                schema=PROSE_TEXT_SCHEMA,
                purpose="materialize:ability-compress",
            )
            return _prose_text(out)
        except Exception as exc:
            if getattr(exc, "aborts_run", False):
                raise
            return None

    return compress


class AssemblyIncomplete(RuntimeError):
    """프로덕션 provider 미등록 — 실 어댑터 없이 노드 레지스트리를 만들 수 없다(빈 위장 금지)."""


class RematerializeTriggerRejected(ValueError):
    """재물질화 트리거 블록이 닫힌 어휘(`extract.vocab.Block`) 밖 — **장부 적재 시점**에 끊는다.

    장부의 블록 값은 ①후보 산술이 그대로 뷰 키(`ViewKey.block_type`)로 옮기고, ②판별이
    `prefix_input_hash` → `BLOCK_POLICIES[block]`으로 소비한다. 어휘 밖 값이 한 번 들어가면 **그
    다음** `RematerializingMaterializeNode.plan`이 KeyError로 죽는데, 러너의 `plan` 호출은
    `_run_node`의 try 밖(`runner.py`)이라 예외가 러너를 관통한다 — 잡이 `running`에 고착하고
    (`failure_reason` None·마커 0) 작품당 활성 잡 1 부분 유니크 때문에 stale-heal 창까지 후속 잡이
    전부 거부된다. 정규화(`enriched_block_value`)만으로는 오타·미지 슬러그가 남으므로, 장부 표면에서
    한 번 더 닫는다.

    ⚠️ 소화기 표면의 계약은 그대로 **비차단**이다 — `nonblocking_digester`가 이 실패를 False(그 명령만
    미소화 잔존) + 관측 마커로 환산한다(ValueError 계열 = `_DIGEST_DESIGN_GAPS`).
    """


# ── 주입 의존 ────────────────────────────────────────────────────────
@dataclass(frozen=True)
class PipelineStores:
    """소유 저장소 묶음 — 인메모리(결정적 조립·E2E) / PG 어댑터(Phase B)로 치환되는 seam."""

    # 표면을 Protocol로 못 박지 않은 두 슬롯(collect·process)은 **두 어댑터의 합집합**으로 표기한다 —
    # 결정적 기판(인메모리)과 프로덕션(PG)이 같은 메서드 표면을 구현한다는 사실이 타입에도 남게.
    collect: InMemoryCollectStore | PostgresCollectStore
    delta: DeltaStore
    registry: RegistryStore
    subtitle: SubtitleStore
    process: ProcessTables | PostgresProcessTables
    image: ImageStore
    # 삽입곡 링크 테이블(FR-19). 미주입 = 링크 트랙 미배선(소화기·실행 모드 미등록) — 링크는
    # 게시를 막는 자산이 아니라서 나머지 파이프라인은 그대로 조립된다.
    song_link: SongLinkStore | None = None
    # 번역 캐시 — 뷰·레인·잡을 가로지르는 자산이라 저장소 묶음에 둔다. 미주입 = 조립마다
    # 새 캐시(전량 재번역)라 **실 번역 LLM 배선에서는 반드시 주입한다**.
    translation: TranslationCacheStore | None = None
    # `materialized_view` 저장 슬롯. 미주입 = 인메모리(프로세스 수명 — 결정적 조립·구조 E2E).
    # 프로덕션은 PG 어댑터를 주입한다: 인메모리로 돌면 잡 종료와 함께 뷰가 사라져 어드민 검수가
    # 볼 것이 0행이 된다(다른 슬롯이 이미 PG인데 뷰만 휘발하는 조합이 특히 조용하다).
    view: ViewStore | None = None
    # ── 판정·자문·의심 영속 슬롯 ────────────────────────────
    # 셋 다 미주입 = 인메모리(결정적 조립·구조 E2E). 프로덕션은 PG 어댑터를 주입한다 — 인메모리로
    # 돌면 "심판이 무엇을 지적했는지"·"어느 뷰가 누수 의심인지"·"어느 엔티티가 의심인지"가 프로세스
    # 종료와 함께 사라진다(재검수 실측의 원인 규명이 트레이스에만 남았던 이유가 이것이다).
    quality_review: Any | None = None  # harness.quality_review.QualityReviewRecorder
    semantic_review: Any | None = None  # materialize.ports.SemanticReviewSink(+ reviewed_keys)
    suspicion: Any | None = None  # reconcile.node.SuspicionSink
    # 자막 줄거리(자막 사용 작품의 자막 원천 회차만). 미주입 = 자막 줄거리 미배선 — 프로덕션은 PG를 주입한다.
    synopsis: SynopsisStore | None = None
    # 계약 표면(`contracts.store.ContractStore`) — 재물질화 뷰의 승인 승계를 적용하는 자리.
    # 미주입 = 승계 미배선: 재물질화가 뷰를 draft로 내려놓고 끝나 어드민이 전건 재승인한다
    # (승계 도입 전 동작). 프로덕션은 `PostgresContractStore`를 주입해 같은 `materialized_view`
    # 행에서 판정이 돌게 한다.
    contract: Any | None = None


@dataclass(frozen=True)
class PipelineClients:
    """LLM·임베딩 경계 묶음(무상태 단발 — 모델은 호출 시 잡 설정 주입).

    **산문 단발 슬롯이 없다.** 종전에는 요약·음차·localize·곡 해설 번역이 자유 서식 채널을 탔고,
    그 채널에서는 모델이 낸 문자열 전부가 곧 게시 본문이라 편집 라벨·숙고가 그대로 실렸다(실측
    2건). 그 콜들이 전부 구조화 채널로 옮겨 가면서 슬롯 자체를 없앤다 — 남겨 두면 그것이 다음
    산문 소비처의 자리가 되고, 배선 한 줄로 차단이 풀린다.
    """

    # structured output 채널(responseSchema 강제) — **게시 문자열을 내는 콜과 JSON을 파싱하는
    # 소비처 전부**가 이 경계 하나를 탄다: score·derive·enrich·하네스 심판·의미 누수 자문·추출·
    # 용어 번역·압축 카드 + 산문 위생 채널(localize·요약 3종·음차·곡 해설 번역).
    # 형식을 프롬프트 문면(정본 = ai/ 레포)에 맡기면 실 모델이 산문을 돌려주는 순간 각 소비처의
    # 재호출 예산이 전량 파싱 실패로 소진된다(스모크 실측 — score 격리율 1.00 차단 정지).
    extraction: StructuredExtractionClient
    embedding: EmbeddingClient
    glossary_llm: GlossaryLlm
    summary_llm: SummaryLlm


@dataclass(frozen=True)
class PipelineSources:
    """소스 어댑터 5종(마커 #1) — 실 HTTP/실 API는 각 어댑터의 트랜스포트·페처 seam 뒤에 둔다.

    fandom·tmdb·anilist는 `adapters.base.Transport` 포트를, subs·ko.wikipedia는 각자의 로컬
    페처 포트(`SubsFetcher`·`PageFetcher`)를 쓴다 — 후자는 "통합 시 base로 치환" 마커가
    남은 지점이라 이 루트는 **현행 포트 그대로** 조립한다(어댑터 계약 변경은 이 작업 범위 밖).
    """

    fandom: Any
    subtitle: SubtitleSource  # subs
    roster: RosterSource  # ko.wikipedia
    tmdb: Any = None
    anilist: Any = None
    # 링크 어댑터 2종(FR-19 — 공식 API만). 플랫폼별로 독립 토글이다: 한쪽이 없어도 다른 쪽은 돈다.
    youtube: YoutubeLinkSource | None = None
    spotify: SpotifyLinkSource | None = None
    # 삽입곡 목록(곡명·아티스트) 소스. **프로덕션 바인딩 미확정**(마커 #11): 06 블록 delta payload의
    # 곡명·아티스트 필드 키가 스펙에 없다(블록 필드 스키마 = ai/ 재량) — 키를 추측해 바인딩하면
    # 조용히 0곡이 되거나 엉뚱한 값으로 질의하므로, 카탈로그 확정 전까지 주입 seam으로 남긴다.
    song_catalog: SongCatalog | None = None


@dataclass(frozen=True)
class PipelineSettings:
    """잡 설정·운영 파라미터 스냅샷(전부 주입 — 코드 기본값 금지)."""

    blocks: tuple[Block, ...]
    subtitle: SubtitleConfig
    process: ProcessConfig
    materialize: MaterializeConfig
    model_identity: tuple[tuple[str, str], ...]  # (role, model) — 활성 프로파일 스냅샷 유래
    localize_model: str
    harness_model: str
    collect: CollectSettings = field(default_factory=CollectSettings)
    # 삽입곡 원천 선언(등록 설정 유래 — `none`이면 06은 선택 자체가 거부된다). 결정론 delta 경로가
    # 이 작품에서 도는지를 가른다.
    music_source: str = MUSIC_SOURCE_NONE
    langs: tuple[str, ...] = LANGS
    extraction_retries: int = 1
    # 이름·주제어 어휘 검사(추출) — 프로덕션 기본 켬. 픽스처 줄거리가 이름을 안 싣는 E2E만 끈다.
    extraction_name_grounding: bool = True
    harness_retry_k: int = 2
    # forward-vocab 판정 규칙·어휘 소스는 스펙 미정의(gates.name_exposure 주석) — 기본 공집합 유지.
    forward_vocab: tuple[str, ...] = ()
    # 링크 운영 파라미터(쿼터 버킷·재검증 임계·점수 가중치 — `[profiles.<p>.song_link]`).
    # None = 미설정이라 링크 트랙을 배선하지 않는다(코드 기본값으로 대신 돌지 않는다).
    song_link: SongLinkConfig | None = None
    # 자막 줄거리 운영 값(`[profiles.<p>.subtitle_synopsis]`). None = 미설정 — 자막 사용 작품은 프로덕션
    # 조립이 이 값과 두 모델 배정을 요구한다(`pipeline.production`).
    synopsis: SynopsisConfig | None = None


def _utcnow() -> datetime:
    return datetime.now(UTC)


@dataclass(frozen=True)
class PipelineDeps:
    """컴포지션 루트 입력 전량."""

    stores: PipelineStores
    clients: PipelineClients
    sources: PipelineSources
    settings: PipelineSettings
    # 시각 축(링크 재검증 due 판정·검증 시각 스탬프). 기본은 실 시계(프로덕션 fail-safe)이고,
    # 결정적 테스트는 고정 시계를 명시 주입한다(`Backoff.sleeper`와 같은 규율).
    clock: Callable[[], datetime] = _utcnow
    # 콜 예산 상향 훅(선택) — collect가 실효 회차 수를 확정하면 조립 루트의 예산 산식을 그 수로
    # 다시 세운다(단조 상향). 범위 미지정·열린 끝 발주의 예산이 기본값에 멈추는 결손의 해소다.
    rescale_call_budget: Callable[[int], None] | None = None


# ── 중앙 union 실시간 읽기 표면 ───────────────────────────────────────
@dataclass
class LiveNamePolicyUnion:
    """`harness.safety.SafetyUnion` — name_exposure_policy 행을 **조회 시점**에 읽는 중앙 union.

    정책 행은 런 중 process 노드가 갱신하므로 조립 시점 스냅샷을 고정하면 옛 정책으로 안전 판정이
    돌아간다(과소 마스킹 = 게이팅 회귀 방향). 그래서 매 조회에 행을 다시 읽어 union을 구성한다 — 행 수는
    수백 규모라 LLM 호출 대비 무시할 비용이고, 판정 정본은 언제나 `gates` 단일 소스다.

    forward-vocab는 **주입 어휘가 없으면 공집합**(판정 규칙 스펙 미정의 — 임의 어휘 하드코딩 금지).
    """

    tables: ProcessTables | PostgresProcessTables
    forward_vocab: tuple[str, ...] = ()
    # 정책 행이 아직 없는 엔티티의 노출 회차 원천. 보강(enrich)은 이름 정책(process)보다 앞에 돌아
    # **이번 잡이 민팅한** 엔티티는 조회 시점에 행이 없고, 없음을 「미확정 = 불안전」으로 읽으면 그
    # 참조를 실은 후보가 전부 첫 판정에서 멈춘다(실측: 대기 후보 97건 중 90건, 심판 0회). 정책의
    # 레지스트리 행은 이 값을 그대로 옮긴 것이라 폴백이 판정을 느슨하게 하지 않는다 — 행이 있으면
    # 행이 이긴다(수기 교정·sentinel 포함).
    registry: RegistryStore | None = None

    def __post_init__(self) -> None:
        # 어휘 판정만 담당하는 상수 테이블(행 무관) — 매 호출 재구성 방지.
        self._vocab_table = NameExposurePolicyTable.from_rows((), forward_vocab=self.forward_vocab)

    def reveal_episode(self, anime_id: int, entity_id: str) -> int | None:
        table = NameExposurePolicyTable.from_rows(
            self.tables.name_policy_rows(anime_id), forward_vocab=self.forward_vocab
        )
        if table.has_entity(anime_id, entity_id) or self.registry is None:
            return table.reveal_episode(anime_id, entity_id)
        names = list(self.registry.names_of(entity_id))
        if not names or any(name.reveal_episode is None for name in names):
            return None  # 미확정 이름이 하나라도 있으면 미확정(보수적 — 정책 행 부재 때의 종전 판정)
        # 가장 **늦은** 이름의 회차 — 이름이 여럿인 엔티티(가면 이름 3·본명 38)에서 이른 쪽을 쓰면 정책
        # 행이 생기기 전 한 잡 동안만 판정이 느슨해진다(다음 잡의 정책 행은 다른 이름의 회차를 싣는다).
        # 이 폴백은 판정을 조이는 방향으로만 틀릴 수 있어야 한다. 이름이 하나면 두 값은 같다.
        return max(name.reveal_episode for name in names)

    def is_forward_vocab(self, term: str) -> bool:
        return self._vocab_table.is_forward_vocab(term)


# ── 재물질화 트리거 장부(마커 #10) ────────────────────────────────────
@dataclass
class RematerializeLedger:
    """명령 소화가 남기는 재물질화 트리거 — ①단계 후보 산술의 입력(재물질화 2단계).

    - `changed`: 변경 delta(활성 버전 변경·채점 상태 변경) — 스탬프 산술 축이 있는 정상 경로.
    - `extracted`: **추출이 이 잡에서 append한 delta**. 반경은 `changed`와 같은 스탬프 산술이되
      후보 모수를 **이미 산출된 뷰**로 제한한다(아래 `RematerializingMaterializeNode._candidates`).
    - `changed_sources`: **delta 축이 없는 렌더 입력 변경**을 그 변경 종류의 반경 축과 함께 적재
      (글로서리 교정 = 엔티티 · 회차명 교정 = 회차 · 요약 재생성 = 유닛 시작 k). 후보 산출은
      `source_candidate_views`(원천 변경 종류별 규칙표)가 한다.
    - `full_sweep`: 성분 축조차 못 세우는 변경(작품 축 교정 등). 이미 산출된 전 뷰를 후보로 넣고
      ②(무LLM 프리픽스 해시 비교)가 거른다. **과포함 = 안전 방향**이고 ②가 비용을 흡수한다(
      요구: "렌더 영향 입력 변경, delta 불변 → 입력 해시에 포함돼 재물질화 트리거").
    - `causes`: 같은 변경들의 **원인**(사람 해소분인가). 재물질화 뷰의 승인 승계 판정 입력이다 —
      트리거를 남기는 자리가 곧 원인을 아는 자리라 장부가 둘을 함께 진다.
    - `view_causes`: **뷰 한 장에만** 붙는 원인(뷰 직접 교정). 잡 원인으로 넓히면 같은 잡에서 다른
      이유로 다시 만들어진 뷰까지 사람 해소분으로 읽혀, 사람이 본 적 없는 산출이 승인을 잇는다.
    """

    changed: list[ChangedDelta] = field(default_factory=list)
    extracted: list[ChangedDelta] = field(default_factory=list)
    changed_sources: list[SourceChange] = field(default_factory=list)
    full_sweep_reasons: list[str] = field(default_factory=list)
    causes: list[ChangeCause] = field(default_factory=list)
    full_reprocess_reasons: list[str] = field(default_factory=list)
    # 사람의 원천 사실 교정이 닿은 체인(`{작품}:{회차}:{블록}`) — 교정판을 쌓았거나, 무변화 재소화인데 활성
    # 판이 교정판인 체인. 다시 만들어질 뷰 기록이 뷰별 원인을 가르는 축이다(잡 단위 원인과 다른 축).
    corrected_chains: list[str] = field(default_factory=list)
    view_causes: dict[tuple[int, int, str, str], list[ChangeCause]] = field(default_factory=dict)
    # 이번 잡에 실제로 바뀐 가이드 요약(시즌 요약·블록요약) — 기계 원인은 그 요약을 싣는 뷰에만 붙는다.
    regenerated_summaries: list[RegeneratedSummary] = field(default_factory=list)
    # 요약 행 읽기(시즌 카드가 지금 싣는 판을 가른다) — 미주입·읽기 실패면 다시 만든 요약이 있는 작품의 뷰
    # 전부에 원인을 붙인다(닫는 쪽).
    summary_rows: Callable[[int], Sequence[SummaryRow]] | None = None
    _summary_rows_memo: dict[int, tuple[SummaryRow, ...]] = field(default_factory=dict, repr=False)

    @property
    def full_sweep(self) -> bool:
        return bool(self.full_sweep_reasons)

    def request_full_sweep(self, reason: str) -> None:
        if reason not in self.full_sweep_reasons:
            self.full_sweep_reasons.append(reason)

    # ── 승계 판정 입력(변경 원인) ─────────────────────────────────
    def record_cause(self, kind: str) -> None:
        """변경 원인 1건 적재(**멱등** — 같은 원인 종류는 한 번). 분류는 `ChangeCause`가 한다.

        원인 문자열을 여기서 사람/기계로 재분류하지 않는 것이 규율이다: 분류 어휘의 정본은 승계
        모듈 하나이고, 호출자가 자기 판단을 얹는 순간 무단 자동 승인 반경이 그만큼 넓어진다.
        """
        cause = ChangeCause.from_kind(kind)
        if cause not in self.causes:
            self.causes.append(cause)

    def record_view_cause(self, key: ViewKey, kind: str) -> None:
        """그 뷰에만 붙는 변경 원인 1건(**멱등**). 분류는 잡 원인과 같이 `ChangeCause`가 한다.

        잡 원인(`record_cause`)과 따로 두는 이유: 뷰 직접 교정은 그 판 하나만 바꾼다. 잡 원인에 넣으면 같은
        잡에서 초상·공개 회차처럼 원인이 남지 않는 변화로 다시 만들어진 다른 뷰들이 그 원인 하나로 「전부
        사람 해소분」이 되어 승인을 잇는다(실측 — 다른 뷰의 교정이 기계 산출 여러 장을 승인으로 올렸다).
        """
        cause = ChangeCause.from_kind(kind)
        held = self.view_causes.setdefault(
            (key.anime_id, key.boundary_n, key.lang, key.block_type), []
        )
        if cause not in held:
            held.append(cause)

    def view_causes_for(self, key: ViewKey) -> tuple[ChangeCause, ...]:
        held = tuple(self.view_causes.get((key.anime_id, key.boundary_n, key.lang, key.block_type), ()))
        regenerated = ChangeCause.from_kind(SUMMARY_REGENERATED_CAUSE)
        if regenerated not in held and self._serves_regenerated_summary(key):
            held = (*held, regenerated)
        return held

    def record_regenerated_summary(self, summary: Any) -> None:
        """가이드 뷰가 싣는 요약이 실제로 바뀌었다(**멱등**) — 원인은 그 요약을 싣는 뷰에만 붙는다."""
        kind = summary.kind.value if hasattr(summary.kind, "value") else str(summary.kind)
        regenerated = RegeneratedSummary(
            anime_id=summary.anime_id,
            kind=kind,
            unit_id=summary.unit_id,
            boundary_n=summary.boundary_n,
            summary_key=summary.summary_key,
        )
        if regenerated not in self.regenerated_summaries:
            self.regenerated_summaries.append(regenerated)

    def _serves_regenerated_summary(self, key: ViewKey) -> bool:
        """그 뷰가 이번 잡에 다시 만든 요약을 싣는가 — 판단이 안 서면 싣는 것으로 본다(닫는 쪽)."""
        regenerated = [s for s in self.regenerated_summaries if s.anime_id == key.anime_id]
        if not regenerated:
            return False
        if self.summary_rows is None:
            return True
        try:
            rows = self._summary_rows_memo.get(key.anime_id)
            if rows is None:
                rows = self._summary_rows_memo[key.anime_id] = tuple(self.summary_rows(key.anime_id))
            return any(serves_summary(key, summary, rows) for summary in regenerated)
        except Exception:
            _LOG.warning("요약 행을 읽지 못해 그 작품 뷰 전부에 요약 재생성 원인을 붙인다", exc_info=True)
            return True

    def request_full_reprocess(self, reason: str) -> None:
        """산출 세대·재수리 상한 상향 같은 전면 재물질화 선언(승계 불가 — 사람 미검토 원인)."""
        if reason not in self.full_reprocess_reasons:
            self.full_reprocess_reasons.append(reason)

    def succession_causes(self) -> SuccessionCauses:
        return SuccessionCauses(
            causes=tuple(self.causes), full_reprocess=bool(self.full_reprocess_reasons)
        )

    def record_source_change(self, change: SourceChange) -> None:
        """비-delta 원천 변경 트리거 기록(**멱등** — 같은 종류·같은 축은 같은 트리거).

        중복을 흡수하지 않으면 한 잡의 정책 upsert·요약 재생성이 후보 판별을 그 수만큼 반복시킨다
        (②의 프리픽스 재계산은 뷰당 비용이라 중복이 그대로 비용이다).
        """
        if change not in self.changed_sources:
            self.changed_sources.append(change)

    def record_changed(self, delta: ChangedDelta) -> None:
        """트리거 기록(**멱등** + 닫힌 블록 어휘 검증) — 같은 (delta, 블록, 경계)는 같은 트리거다.

        정상 promote는 포트 표면이, append를 건너뛴 재전달 promote는 소화기 백스톱이 남기므로 한
        승격을 둘 다 보는 경우가 있다 — 중복을 여기서 흡수한다(후보 부풀림·판별 비용 중복 방지).
        ⚠️ 멱등 키가 `(delta_id, block, source_episode)`라 **두 경로의 블록이 갈리는 순간 중복 흡수가
        무효**가 된다(정상 트리거와 오염 트리거가 동시 적재). 두 경로가 같은 정규화 원천
        (`enriched_block_value`)을 쓰는 것이 그 전제다.

        어휘 검증은 이 **단일 변이 지점**에서 건다 — 장부에 들어간 블록은 곧 다음 잡의 뷰 키이고,
        어휘 밖 값은 `plan`에서 러너를 관통해 잡을 `running`에 고착시킨다
        (`RematerializeTriggerRejected` 참조). 조용히 버리지 않는다(트리거 소실도 무증상 스테일).
        """
        if not is_valid_block(delta.block):
            msg = (
                f"재물질화 트리거 블록이 닫힌 어휘 밖: {delta.block!r}(delta={delta.delta_id!r}) — "
                "장부 블록은 그대로 뷰 키가 되고 ②판별이 BLOCK_POLICIES로 소비하므로, 적재를 허용하면 "
                "다음 잡 plan()이 KeyError로 러너를 관통한다."
            )
            raise RematerializeTriggerRejected(msg)
        marker = (delta.delta_id, delta.block, delta.source_episode)
        if any((c.delta_id, c.block, c.source_episode) == marker for c in self.changed):
            return
        self.changed.append(delta)
        self._record_song_catalog(delta)

    def record_extracted(self, delta: ChangedDelta) -> None:
        """추출 산출 delta 트리거 기록(**멱등** — 같은 체인은 같은 반경이다).

        `changed`와 나누는 이유는 **후보 모수**가 다르기 때문이다: 승격 delta는 사람이 그 회차 이후를
        보겠다고 한 것이라 경계축 전체가 모수지만, 추출은 자기 잡의 생성 구간을 도는 것이라 아직
        물질화한 적 없는 경계까지 새로 만들면 요청 구간 계약을 넘어선다(신규 뷰 산출은 base plan 몫).
        반경 규칙 자체는 스탬프 산술 그대로다 — 모수만 이미 산출된 뷰로 좁힌다.
        """
        if not is_valid_block(delta.block):
            msg = (
                f"추출 재물질화 트리거 블록이 닫힌 어휘 밖: {delta.block!r}"
                f"(delta={delta.delta_id!r}) — 장부 블록은 그대로 뷰 키가 된다."
            )
            raise RematerializeTriggerRejected(msg)
        marker = (delta.delta_id, delta.block, delta.source_episode)
        if any((c.delta_id, c.block, c.source_episode) == marker for c in self.extracted):
            return
        self.extracted.append(delta)
        self._record_song_catalog(delta)

    def _record_song_catalog(self, delta: ChangedDelta) -> None:
        """06 delta 변경 → **곡 카탈로그** 트리거를 함께 남긴다(스탬프 산술로는 안 닿는 반경).

        곡 카탈로그(제목·가수)의 원천이 활성 06 delta이고, 그 값은 승인 링크가 없는 곡의 **fallback
        검색 URL 문자열**로 게시본에 나간다(`projection_inputs` 성분). 스탬프 산술의 반경은 N ≥ 그
        delta의 회차인데, 뷰 곡 행과 카탈로그 행을 잇는 축은 **곡명**이라 이른 경계의 뷰가 뒤 회차
        카탈로그 행에 걸릴 수 있다(`SongLinkIndex`는 작품 전역 색인이고 곡명 충돌 시 fold 키 사전순
        첫 행을 남긴다). 그 경우 제목·가수 교정이 어느 후보에도 안 잡혀 옛 검색 URL이 남는다.

        반경을 06 블록 전 뷰로 두는 것이 정확한 값이다 — 어느 경계가 어느 행에 걸리는지는 후보 산출
        시점에 알 수 없고, 06 뷰는 경계 × 언어라 ②의 흡수 비용이 작다.
        """
        if delta.block == Block.MUSIC_RELEASES.value:
            self.record_source_change(
                SourceChange(kind=CHANGE_SONG_CATALOG, block=delta.block)
            )

    def record_corrected_chain(self, chain: str) -> None:
        if chain not in self.corrected_chains:
            self.corrected_chains.append(chain)

    def clear(self) -> None:
        self.changed.clear()
        self.extracted.clear()
        self.changed_sources.clear()
        self.full_sweep_reasons.clear()
        self.causes.clear()
        self.full_reprocess_reasons.clear()
        self.corrected_chains.clear()
        self.view_causes.clear()
        self.regenerated_summaries.clear()
        self._summary_rows_memo.clear()


class RematerializingMaterializeNode:
    """materialize 노드 래퍼 — 요청 구간 뷰 ∪ **재물질화 판별 통과 뷰**를 계획한다(마커 #10).

    러너는 `plan`이 낸 단위만 실행하므로, 명령 소화(digest)로 바뀐 렌더 입력이 뷰에 반영되려면
    그 경로가 여기서 단위로 승격돼야 한다. 판별은 2단계 그대로다 — ① 후보 산술(변경 delta ×
    경계 × 언어, 또는 delta 축 없는 변경의 전 뷰 sweep) ② 후보별 무LLM 프리픽스 해시 비교.

    신규 회차 0인 명령 소화 전용 증분 잡(케이스 18)에서 부분 재물질화가 성립하는 경로가 이것이다.
    """

    def __init__(
        self,
        base: MaterializeNode,
        *,
        repo: MaterializeRepositoryBridge,
        ledger: RematerializeLedger,
        config: MaterializeConfig,
        model_identity: tuple[tuple[str, str], ...],
        render_prompts: RenderPrompts,
        langs: Sequence[str],
        blocks: Sequence[str],
        semantic: SemanticAdvisor | None = None,
        clock: Callable[[], datetime] = _utcnow,
    ) -> None:
        self._base = base
        # 의미 누수 자문 — 뷰 산출 직후 비차단 기록. 미주입 = 자문 미배선.
        self._semantic = semantic
        self._repo = repo
        self._ledger = ledger
        self._config = config
        self._model_identity = model_identity
        self._render_prompts = render_prompts
        self._langs = tuple(langs)
        self._blocks = tuple(blocks)
        self._planned: tuple[JobSpec, list[ViewKey]] | None = None  # 마지막 계획(잡 명세, 뷰 키)
        self._clock = clock
        # 이번 잡이 읽은 다시 만들어질 뷰 기록(원어 행) — 후보 산출 때 읽고, 같다고 판정되거나 다시 쓰이면
        # 지운다.
        self._pending: dict[ViewKey, RebuildPendingRow] = {}
        # 이번 잡이 읽은 공개 회차 기록(원어 행, 뷰 → 이름별 행) — 같은 수명이다. 지울 때는 읽은 행만 지운다.
        self._reveal_pending: dict[ViewKey, tuple[NameRevealPendingRow, ...]] = {}
        # 승계 판정 재료(잡 수명) — 기준값 대리 저장소(같은 묶음은 같은 객체)와, 원어 뷰를 쓰기 전에 정한
        # 기록 원인(같은 자리 번역 뷰가 따른다).
        self._baseline_repos: dict[frozenset[tuple[str, int | None]], BaselinePolicyRepo] = {}
        self._reveal_verdicts: dict[ViewKey, tuple[str, ...]] = {}
        # 기준값 프리픽스가 압축 카드를 실었는가((뷰, 이름 → 기준값 묶음) → 참) — 기준값 지문과 같은 계산에서
        # 난다.
        self._baseline_cards: dict[tuple[ViewKey, frozenset[tuple[str, int | None]]], bool] = {}
        # 이번 잡 판별 ②가 계산한 조립 전 입력 지문(지금 정의) — 승계가 기록의 예상 지문과 맞대는 값.
        self._prefix_memo: dict[ViewKey, str] = {}
        # 사실만 반영 잡의 기록 단위가 쓴 잡(판정 근거) — (잡 id, 행 수).
        self._recorded: tuple[Any, int] | None = None

    node_id: str = MATERIALIZE

    # ── Node 계약 ──────────────────────────────────────────────────
    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> list[Unit]:
        # base.plan을 타지 않으므로 게이트 메모 무효화도 여기서 — 안 부르면 프로덕션 경계에서
        # 무효화가 한 번도 안 일어나 잡을 넘는 스테일 게이트가 된다(반증 확인).
        self._base.invalidate_gate_cache()
        self._prefix_memo = {}
        self._baseline_repos = {}
        self._reveal_verdicts = {}
        self._baseline_cards = {}
        if job.job_type is JobType.FACT_APPLY:
            # 사실만 반영 — 뷰를 쓰지 않고 다시 만들어질 뷰 기록 단위 하나만 돈다.
            self._planned = (job, [])
            self._recorded = None
            return [_rebuild_record_unit(job.anime_id)]
        # 잡 정책 스냅숏 — 이 잡의 조립·판별·번역이 이 시점 정책 하나만 쓴다(번역 노드 판정 끝에 대조하며
        # 닫는다).
        begin = getattr(self._repo, "begin_policy_snapshot", None)
        if begin is not None:
            begin(job.anime_id)
        keys = self.planned_keys(job)
        self._planned = (job, keys)  # verdict 분모는 이 계획 시점 집합이다(아래 verdict).
        return [view_unit(key) for key in keys]

    def planned_keys(self, job: JobSpec) -> list[ViewKey]:
        """요청 구간(축 교집합) ∪ 재물질화 판별 통과 뷰 — 계획 시점 산식.

        래퍼가 계획을 넓히므로 분모도 여기서 나와야 한다(base 계획만 쓰면 부분 재물질화 단위가
        분모에서 빠져 격리율이 실제보다 낮게 보고된다).
        """
        keys = self._on_axis(job.anime_id, self._base.planned_keys(self._with_resolved_range(job)))
        seen = set(keys)
        # base 계획이 이미 잡은 뷰는 판별 **앞에서** 뺀다. 뒤에서 걸러도 결과는 같지만, ②는 후보마다
        # fold+관련도를 다시 도는 비용이라 생성 구간 전량을 한 번 더 도는 셈이 된다(추출 트리거가
        # 붙으면 그 중복이 회차²로 자란다).
        for candidate in self._discriminated(job, exclude=seen):
            seen.add(candidate.key)
            keys.append(candidate.key)
        # 요청 구간 안이라 판별을 건너뛴 기록 뷰도 조립 **전** 지문을 지금 남긴다 — 압축 카드처럼 조립이
        # 입력을 새로 만드는 뷰는 쓰는 시점에 다시 계산하면 기록의 예상 지문과 달라져 승계 원인을 잃는다.
        for key in self._pending:
            if key in seen and key not in self._prefix_memo:
                self._prefix_hash(RematCandidate(key=key, trigger_delta_id=""))
        # 제조 축의 재실행 — 재수리 상한을 올렸으면 그 전 상한에 막혀 멈춘 판, 산출 세대를 올렸으면 그
        # 축을 쓰는 옛 세대 판. 상한은 입력 해시에 없어서 판별 ②가 못 보고, 세대는 해시에 있지만 트리거가
        # 없는 판(요청 구간 밖)에는 판별이 닿지 않는다. 둘 다 올리지 않았으면 빈 목록이다.
        reruns = self._recipe_reruns(job)
        if reruns:
            # 사람이 안 본 기계 산출이 섞인 재생성이다 — 이 잡의 승인 승계를 닫는다(재승인 대상). 판별이
            # 이미 잡은 판(세대가 해시에 있어 트리거가 닿은 판)이어도 같다 — 원인이 같은 제조 축이다.
            self._ledger.request_full_reprocess(RECIPE_RERUN)
        for key in reruns:
            if key not in seen:
                seen.add(key)
                keys.append(key)
        return keys

    def _recipe_reruns(self, job: JobSpec) -> list[ViewKey]:
        """이 작품의 이미 산출된 원어 판 중 재수리 상한 상향·산출 세대 상향으로 다시 태울 판."""
        out: list[ViewKey] = []
        for marker in sorted(self._repo.view_markers()):
            if marker[0] != job.anime_id or marker[2] not in self._langs:
                continue
            key = ViewKey(anime_id=marker[0], boundary_n=marker[1], lang=marker[2], block_type=marker[3])
            view = self._repo.get_view(key)
            if k_view_raised(view, self._config) or generation_behind(
                view, render_prompts=self._render_prompts, model_identity=self._model_identity
            ):
                out.append(key)
        return out

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        if _is_rebuild_record(unit):
            return self._run_rebuild_record(ctx)
        previous = self._semantic.published(unit) if self._semantic is not None else None
        result = self._base.run(unit, ctx)
        # 다시 계산한 지문으로 그 뷰를 썼다(새 판·제자리 갱신·격리·사람 수정본 위 판 쌓기 포함) — 이번 잡이
        # 읽은 공개 회차 기록을 정리한다. 쓴 **뒤**다: 승계가 쓰기 안에서 그 기록을 읽고, 정리는 쓴 뒤의 대표
        # 판을 본다.
        self._release_reveal(ViewKey(**unit.coords))
        if self._semantic is not None:
            # 비차단 — 산출·격리 판정에 들어가지 않는다.
            self._semantic.advise(unit, ctx, previous=previous)
        return result

    def on_job_end(self, job: JobSpec) -> None:
        """잡 마감(러너) — 아직 열린 잡 정책 스냅숏이 있으면 대조하며 닫는다.

        성공한 잡은 번역 판정 끝에서 이미 닫았다(여기선 할 일이 없다). 원어 물질화가 판을 몇 장 쓴 뒤
        실패·취소돼 번역 판정까지 못 간 잡만 여기서 닫힌다 — 그 사이 저장이 공개 회차를 옮겼으면, 그 잡이
        스냅숏 정책으로 쓴 판(저장 때 없던 새 경계 뷰 포함)을 다음 잡이 다시 보게 기록한다.
        """
        end = getattr(self._repo, "end_policy_snapshot", None)
        if end is not None:
            end(job.anime_id)

    def exists(self, unit: Unit) -> bool:
        if _is_rebuild_record(unit):
            return False  # 기록은 늘 지금 사실로 다시 계산한다(앞 잡 기록을 건너뛰지 않는다).
        present = self._base.exists(unit)
        if present:
            key = ViewKey(**unit.coords)
            if key in self._pending:
                # 요청 구간 안이라 판별을 거치지 않은 기록 뷰 — 지금 입력 그대로 산출돼 있으니 기록을 지운다.
                self._pending.pop(key)
                resolve_rebuild_pending(self._repo, key)
            self._release_reveal(key)
        return present

    def artifact_missing(self, unit: Unit) -> bool:
        """기록 단위는 산출물 표가 아니라 기록 교체라 「산출물 부재」가 없다(완료 기록이 있어도 드리프트가
        아니다).

        조립 단위는 종전 판정 그대로다 — 러너는 이 물음을 못 하는 노드를 「부재」로 읽어 왔다.
        """
        return not _is_rebuild_record(unit)

    def verdict(self, job: JobSpec) -> Verdict:
        if job.job_type is JobType.FACT_APPLY:
            return self._rebuild_record_verdict(job)
        """격리율 = 이 잡이 **계획한** 뷰 기준. 분모를 verdict 시점에 재판별하면 안 된다.

        ⚠️ 재물질화 후보는 **실행되는 순간 저장 입력 해시가 재계산 프리픽스 해시와 같아져** 판별에서
        빠진다. 러너는 plan → 전 단위 run → verdict 순으로 부르므로, 여기서 `planned_keys`를 다시
        돌리면 재물질화 단위가 분모·분자에서 통째로 증발한다 — 신규 회차 0 잡(명령 소화 전용 증분)은
        분모 전량이 재물질화 단위라 뷰 100% 격리에도 격리율 0.0·succeeded가 된다. 그래서 계획 시점
        집합을 그대로 쓴다. 계획 없이 호출되면(러너 밖 직접 호출) 그 시점 산식으로 되돌아간다.
        """
        if self._planned is not None and self._planned[0] == job:
            verdict = self._base.verdict_over(self._planned[1])
        else:
            verdict = self._base.verdict_over(self.planned_keys(job))
        # 출연 게이트 관측은 base.verdict가 아니라 여기서도 불러야 한다 — 프로덕션 노드는 이
        # 래퍼라 base.verdict를 타지 않는다(반증 확인 — 영속·전이 관측이 통째로 도달 불가였다).
        verdict.detail.update(self._base.record_cast_observation(job))
        return verdict

    # ── 요청 구간 해소 ─────────────────────────────────────────────
    def _with_resolved_range(self, job: JobSpec) -> JobSpec:
        """열린 끝점(= 전체)을 **실 데이터 경계**로 해소한 잡 명세. 공집합(케이스 18)은 그대로 둔다.

        `lifecycle._resolve_range`는 온보딩 미지정 = `(None, None)`(전체), 증분 미지정 =
        `(auto_start, None)`(시작점~소스 최신)을 만든다("생략 = 전체 · 온보딩 기본 = 전체").
        타 노드는 전부 데이터 기반 plan + `EpisodeRange.covers`(열린 구간 = 전체 True)라 정상인데
        materialize의 base plan만 순수 구간 산술이라, **범위 생략 호출**(CLAUDE.md 표준 호출)에서
        collect·extract·process가 다 돌아 delta·글로서리·정책·임베딩이 적재됐는데도 뷰가 0행인 채
        succeeded·exit 0으로 끝난다 — 실효 구간이 전진하므로 그 작품은 영원히 뷰 없이 '성공'만 쌓인다
        (적대 검토 confirmed).

        ⚠️ 공집합(`is_empty` — 신규 회차 0 명령 소화 전용 증분, 케이스 18)은 **해소하지 않는다**:
        그 잡의 단위는 재물질화 판별이 산출한다(2단계 — 경계 추정 금지). 회차 축 자체가 비어 있으면
        (데이터 0) 역시 그대로 둬 빈 목록이 되게 한다.
        """
        episode_range = job.episode_range
        if episode_range.is_empty:
            return job
        if episode_range.start is not None and episode_range.end is not None:
            return job
        ordinals = self._repo.ordinals(job.anime_id)
        if not ordinals:
            return job
        start = episode_range.start if episode_range.start is not None else min(ordinals)
        end = episode_range.end if episode_range.end is not None else max(ordinals)
        # 끝점만 갈아 끼운다 — 구간을 새로 지으면 명세에 실린 나머지 축(명령이 끌어온 편입 회차)이
        # 조용히 떨어진다. 이 노드는 구간 산술만 쓰지만, 떨어뜨린 축은 다음 소비처에서 드러난다.
        return replace(job, episode_range=replace(episode_range, start=start, end=end))

    def _on_axis(self, anime_id: int, keys: Sequence[ViewKey]) -> list[ViewKey]:
        """경계 N이 **실 회차 축**에 있는 단위만 — 구간 껍질이 아니라 축 집합과의 교집합이 단위다.

        요청 구간(및 위에서 해소한 열린 구간)은 `[start, end]` **껍질**이고 base plan은
        `range(start, end + 1)`로 전량을 단위화한다. 축에 결번이 있으면 실재하지 않는 회차의 뷰
        단위가 나오는데, 그 뷰는 `epNum`·`epTitle`을 실을 근거가 없어 FE view 계약에서
        `schema_reject`로 격리된다(허위 산출). 격리된 행도 `materialized_view`에 적재되므로 이후
        full_sweep 후보(`self._repo.view_markers`)에 영구히 남아 매 잡 해시 재계산과 검수 큐를 오염시킨다
        (적대 검토 confirmed). 같은 문제를 이미 푼 사내 정본(`pipeline.subtitle.ranges`)도 끝점을
        해소한 뒤 **축 집합과 교집합**을 취한다.

        ⚠️ 축을 못 읽으면(빈 축) 거르지 않는다 — 데이터 부재를 필터로 위장하지 않는다(조용한 0 금지).
        """
        ordinals = set(self._repo.ordinals(anime_id))
        if not ordinals:
            return list(keys)
        return [key for key in keys if key.boundary_n in ordinals]

    # ── 재물질화 판별 ──────────────────────────────────────────────
    def discriminated(self, job: JobSpec) -> list[RematCandidate]:
        """②단계 통과(= 입력 해시 변경) 후보만. 트리거 0이면 빈 목록(판별 비용 0)."""
        return self._discriminated(job, exclude=frozenset())

    def _discriminated(self, job: JobSpec, *, exclude: Collection[ViewKey]) -> list[RematCandidate]:
        candidates = [c for c in self._candidates(job) if c.key not in exclude]
        if not candidates:
            return []
        result = self._compare(job.anime_id, candidates)
        for candidate in result.skipped:
            if candidate.key in self._pending:
                # 기록 뷰인데 지금 입력 지문이 같다 — 다시 만들 것이 없다(앞 잡이 이미 다시 만들었거나
                # 되돌려졌다).
                self._pending.pop(candidate.key)
                resolve_rebuild_pending(self._repo, candidate.key)
            # 공개 회차 기록도 같다 — 그 이름이 이 판에 없거나 가림 상태가 그대로다.
            self._release_reveal(candidate.key)
        return list(result.regenerate)

    def _compare(self, anime_id: int, candidates: Sequence[RematCandidate]) -> DiscriminateResult:
        """판별 ②의 핵심 — 저장 지문 대 무LLM 프리픽스 재계산(LLM 0·뷰 쓰기 0)."""
        stored = {
            (c.key.anime_id, c.key.boundary_n, c.key.lang, c.key.block_type): self._repo.stored_input_hash(
                c.key
            )
            for c in candidates
        }
        return discriminate(
            candidates,
            stored_hashes={k: v for k, v in stored.items() if v is not None},
            recompute_prefix_hash=self._prefix_hash,
            stored_pass1=self._repo.view_pass1_digests(anime_id),
            recompute_pass1=self._pass1,
        )

    def _candidates(self, job: JobSpec) -> list[RematCandidate]:
        """① 후보 산출 = delta 축 스탬프 산술 ∪ 비-delta 성분 규칙 ∪ (축 없는 변경의) 전 뷰 sweep."""
        max_boundary = self._max_boundary(job.anime_id)
        if max_boundary is None:
            return []
        # 저장 뷰 키 목록은 세 축이 함께 쓴다 — 축마다 다시 읽으면 PG 슬롯에서 같은 전량 스캔이
        # 후보 산출 한 번에 세 번 돈다. **이 잡의 작품 + 원어 축만** 남긴다(EN-first) — 번역 뷰의
        # 후보 산출은 translate 노드가 원천 지문 스윕으로 따로 지고, 작품 대조가 빠지면 전환 스윕
        # (`_missing_snapshot`)이 남의 작품 활성 판을 이 잡의 계획·승계 판정으로 끌어온다
        # (요청 구간 계약 위반 + 사람 미검토분 게시 경로 — 적대 검증 confirmed).
        existing = [
            m for m in self._repo.view_markers() if m[0] == job.anime_id and m[2] in self._langs
        ]
        if self._ledger.full_sweep or self._registry_unapplied(job.anime_id):
            # 성분 축조차 못 세우는 변경(작품 축 교정)은 **이미 산출된 뷰**를 후보로 넣고 ②(무LLM
            # 해시 비교)가 거른다. 회차축 전체로 넓히면 아직 물질화한 적 없는 회차의 뷰를 신규
            # 생성해 요청 구간 계약을 넘어선다(적대 검토 confirmed) — 신규 뷰 산출은 base plan 몫.
            # 병합·이름 분류가 마지막으로 물질화를 끝까지 돈 시점과 다르면 같은 경로다 — 그 변경은
            # 장부 알림이 없거나(어드민 SQL) 끊긴 잡과 함께 사라진다(`_registry_unapplied`).
            sweep = [
                _candidate(*marker) for marker in sorted(existing) if marker[0] == job.anime_id
            ]
        else:
            sweep = []
        # 바뀐 delta(명령 소화·결정론 곡 append) — 반경은 스탬프 산술, 모수는 **이미 산출된 뷰**다(추출 축과
        # 같은 계약). 결정론 곡 append는 곡 자산 전량(등록 회차 끝까지의 OP·ED)을 delta로 올리므로, 모수를
        # 회차축 끝까지 두면 발주 범위 밖 경계마다 다른 블록 없이 삽입곡 뷰만 새로 생긴다(실측: 1~26화
        # 발주 작품에 27~63화 삽입곡 뷰). 신규 뷰 산출은 요청 구간 plan 몫이다.
        delta_axis = _existing_only(
            candidate_views(
                self._ledger.changed,
                anime_id=job.anime_id,
                max_boundary=max_boundary,
                langs=self._langs,
            ),
            existing=existing,
        )
        # 추출 산출 delta — 반경은 같은 스탬프 산술이고 모수만 **이미 산출된 뷰**다. 생성 구간 안의
        # 경계는 base plan이 어차피 다시 만들고, 여기서 걷어야 하는 것은 구간 **밖**에 남아 있는
        # 경계 뷰다(재추출·격리 회차 재시도처럼 구간이 기존 뷰보다 좁은 잡에서 스테일로 남는 자리).
        extract_axis = _existing_only(
            candidate_views(
                self._ledger.extracted,
                anime_id=job.anime_id,
                max_boundary=max_boundary,
                langs=self._langs,
            ),
            existing=existing,
        )
        source_axis = source_candidate_views(
            self._ledger.changed_sources,
            existing_views=existing,
            deltas_by_block=self._deltas_by_block(job.anime_id),
            anime_id=job.anime_id,
        )
        return _dedupe_candidates(
            delta_axis,
            extract_axis,
            source_axis,
            sweep,
            self._stale_compaction(job.anime_id),
            self._missing_snapshot(existing),
            self._pending_candidates(job.anime_id, existing),
        )

    def _pending_candidates(
        self, anime_id: int, existing: Sequence[tuple[int, int, str, str]]
    ) -> list[RematCandidate]:
        """다시 만들어질 뷰 기록(원어 행) — 앞 회차를 보지 않는 새 회차 잡도 그 뷰를 다시 만들게 후보로
        올린다.

        기록이 가리키던 뷰가 사라졌으면(축 정리) 그 행을 지운다. 후보로만 올리고 ②가 거른다.
        """
        markers = set(existing)
        self._pending = {}
        out: list[RematCandidate] = []
        for row in self._rebuild_pending(anime_id):
            key = row.key
            if key.lang not in self._langs or key.block_type not in self._blocks:
                continue
            if (key.anime_id, key.boundary_n, key.lang, key.block_type) not in markers:
                resolve_rebuild_pending(self._repo, key)
                continue
            self._pending[key] = row
            out.append(RematCandidate(key=key, trigger_delta_id=""))
        # 공개 회차 기록 — 어드민 저장이 고른 뷰다. 같은 규칙으로 후보에 올리고 ②가 거른다. 사람 확인 대기로
        # 붙든 행은 후보가 아니다(읽기에 나오지 않는다) — 붙든 대표 판이 더 이상 대표가 아니면 여기서 지운다.
        # 최선 노력이다: 낡은 붙듦은 판 번호 대조로 이미 꺼진 표시라 못 지워도 다음 잡이 다시 지운다.
        prune = getattr(self._repo, "prune_stale_name_reveal_holds", None)
        if prune is not None:
            try:
                prune(anime_id)
            except Exception:
                _LOG.warning("낡은 공개 회차 붙듦 정리 실패 — 다음 잡이 다시 정리한다", exc_info=True)
        self._reveal_pending = {}
        for key, rows in reveal_rows_by_view(self._name_reveal_pending(anime_id)).items():
            if key.lang not in self._langs or key.block_type not in self._blocks:
                continue
            if (key.anime_id, key.boundary_n, key.lang, key.block_type) not in markers:
                resolve_name_reveal_pending(self._repo, key, rows)
                continue
            self._reveal_pending[key] = rows
            out.append(RematCandidate(key=key, trigger_delta_id=""))
        return out

    def _name_reveal_pending(self, anime_id: int) -> list[NameRevealPendingRow]:
        """공개 회차 기록 행 — 기록 표면이 없는 저장소는 빈 목록(읽기 예외는 그대로 올린다)."""
        reader = getattr(self._repo, "name_reveal_pending", None)
        return list(reader(anime_id)) if reader is not None else []

    def _release_reveal(self, key: ViewKey) -> None:
        """이번 잡이 읽은 그 뷰의 공개 회차 기록을 정리한다(읽은 것이 없으면 아무 일도 없다).

        대표 판이 사람 수정본이고 글자 일치 행이면 저장소가 지우지 않고 붙든다(사람 확인 대기) — 잡은 그 판의
        이름을 고치지 못한다.
        """
        rows = self._reveal_pending.pop(key, ())
        resolve_name_reveal_pending(self._repo, key, rows)

    # ── 다시 만들어질 뷰(승계·사실만 반영 기록) ────────────────────────
    def _rebuild_pending(self, anime_id: int) -> list[RebuildPendingRow]:
        """기록 행 — 기록 표면이 없는 저장소는 빈 목록(읽기 예외는 그대로 올린다: 계획 실패가 맞다)."""
        reader = getattr(self._repo, "rebuild_pending", None)
        return list(reader(anime_id)) if reader is not None else []

    def pending_row(self, key: ViewKey) -> RebuildPendingRow | None:
        """이번 잡이 읽은 그 뷰의 기록 행(없으면 None)."""
        return self._pending.get(key)

    def reveal_rows(self, key: ViewKey) -> tuple[NameRevealPendingRow, ...]:
        """이번 잡이 읽은 그 뷰의 공개 회차 기록 행(없으면 빈 튜플)."""
        return self._reveal_pending.get(key, ())

    def baseline_hashes(self, key: ViewKey, rows: Sequence[NameRevealPendingRow]) -> frozenset[str]:
        """그 행 이름들의 공개 회차를 기준값으로 되돌린 정책으로 계산한 조립 전 지문(지금 정의·옛 정의)."""
        proxy = baseline_repo(self._baseline_repos, self._repo, rows)
        identity = dict(
            repo=proxy,
            config=self._config,
            model_identity=self._model_identity,
            render_prompts=self._render_prompts,
        )
        prefix = build_prefix(key, **identity)
        self._baseline_cards[(key, _baseline_marker(rows))] = card_present(prefix.compaction_ref)
        return frozenset(prefix_hashes(key, prefix=prefix, **identity))

    def baseline_had_card(self, key: ViewKey, rows: Sequence[NameRevealPendingRow]) -> bool:
        """기준값 정책의 프리픽스가 압축 카드를 실었는가 — 기준값 지문과 같은 계산의 산물이다."""
        marker = (key, _baseline_marker(rows))
        if marker not in self._baseline_cards:
            self.baseline_hashes(key, rows)
        return self._baseline_cards[marker]

    def remember_reveal_verdict(self, key: ViewKey, kinds: tuple[str, ...]) -> None:
        """원어 뷰를 쓰기 전에 정한 기록 원인을 잡 안에 둔다 — 같은 자리 번역 뷰가 따른다."""
        self._reveal_verdicts[key] = tuple(kinds)

    def reveal_verdict(self, key: ViewKey) -> tuple[str, ...] | None:
        """이번 잡이 그 원어 뷰에 정한 기록 원인(그 뷰를 쓰지 않았으면 None)."""
        return self._reveal_verdicts.get(key)

    def prefix_hash_for(self, key: ViewKey) -> str | None:
        """그 뷰의 조립 전 입력 지문 — 판별 ②가 이번 잡에 계산했으면 그 값, 아니면 한 번 계산한다."""
        memo = self._prefix_memo.get(key)
        if memo is not None:
            return memo
        return self._prefix_hash(RematCandidate(key=key, trigger_delta_id=""))[0]

    def _run_rebuild_record(self, ctx: NodeContext) -> RunResult:
        """사실만 반영 잡의 기록 단위 — 기존 원어 뷰 전부를 비교해 바뀐 뷰를 작품 단위로 원자 교체한다."""
        job = ctx.job
        rows = self.rebuild_rows(job)
        self._repo.replace_rebuild_pending(job.anime_id, rows, job_id=job.job_id, at=self._clock())
        self._recorded = (job.job_id, len(rows))
        corrected = sum(1 for row in rows if row.cause == CORRECTED_PROVENANCE)
        return RunResult(
            output_hash=input_hash(
                [[*row.key.as_dict().values(), row.cause, row.expected_input_hash] for row in rows]
            ),
            detail={"rebuild_pending": len(rows), "corrected": corrected},
        )

    def rebuild_rows(self, job: JobSpec) -> list[RebuildPendingRow]:
        """다시 만들어질 뷰 행 — 바뀐 원어 뷰(원인·예상 지문) + 같은 자리 기존 번역 뷰.

        원인은 이번 잡 장부의 교정 체인(같은 블록·체인 회차 ≤ 경계)에 닿는 원어 뷰만 `corrected`다 — 쓸어
        담기로만 잡힌 뷰(그 전부터 어긋나 있던 뷰)와 회차 요약 교정으로 바뀐 시즌 요약 뷰는 원인이 없다.
        앞 행의 원인은 이번 예상 지문이 앞 행 예상 지문과 같을 때만 이어받는다(재시도 잡은 장부가 비어 있어도
        원인을 잃지 않는다).
        """
        anime_id = job.anime_id
        markers = [m for m in self._repo.view_markers() if m[0] == anime_id]
        sources = sorted(m for m in markers if m[2] in self._langs and m[3] in self._blocks)
        translations: dict[tuple[int, str], list[ViewKey]] = {}
        for marker in sorted(markers):
            if marker[2] not in self._langs:
                translations.setdefault((marker[1], marker[3]), []).append(_candidate(*marker).key)
        candidates = [_candidate(*marker) for marker in sources]
        result = self._compare(anime_id, candidates) if candidates else DiscriminateResult()
        previous = {row.key: row for row in self._rebuild_pending(anime_id)}
        corrected = _corrected_chains(self._ledger, anime_id)
        rows: list[RebuildPendingRow] = []
        for candidate in result.regenerate:
            key = candidate.key
            expected = self.prefix_hash_for(key)
            cause: str | None = None
            if any(block == key.block_type and n <= key.boundary_n for block, n in corrected):
                cause = CORRECTED_PROVENANCE
            else:
                before = previous.get(key)
                if (
                    before is not None
                    and before.cause == CORRECTED_PROVENANCE
                    and before.expected_input_hash == expected
                ):
                    cause = CORRECTED_PROVENANCE
            rows.append(RebuildPendingRow(key=key, cause=cause, expected_input_hash=expected))
            rows.extend(
                RebuildPendingRow(key=translated)
                for translated in translations.get((key.boundary_n, key.block_type), ())
            )
        return rows

    def _rebuild_record_verdict(self, job: JobSpec) -> Verdict:
        """기록 단위 자신의 판정(차단형) — 이 잡이 기록을 썼는가(조립 판정은 빈 구간이라 늘 통과한다)."""
        written = self._recorded is not None and self._recorded[0] == job.job_id
        return Verdict(
            character=TerminationCharacter.BLOCKING,
            satisfied=written,
            isolated_count=0 if written else 1,
            isolation_denominator=1,
            detail={"rebuild_pending": self._recorded[1] if written else None},
        )

    def _registry_unapplied(self, anime_id: int) -> bool:
        """지금의 병합·이름 분류 지문이 마지막으로 물질화를 끝까지 돈 잡의 표식과 다른가."""
        outcome = self._repo.cast_gate_outcome(anime_id)
        stored = outcome.registry_digest if outcome is not None else None
        return registry_digest(self._repo, anime_id, self._config) != stored

    def _missing_snapshot(self, existing: Sequence[tuple[int, int, str, str]]) -> list[RematCandidate]:
        """원천 스냅샷이 없는 원어 활성 판 — 후보 승격(EN-first 전환·스냅샷 이전 구판의 자기 치유).

        스냅샷은 번역 노드의 유일한 원천이라, 없는 채로 두면 그 좌표의 번역 뷰가 영영
        source_unavailable 격리로 남는다. 후보로만 올리고 ②(해시 비교)가 거른다 — 성분 정의가
        스냅샷 합류로 이미 갈렸으므로 구판은 해시 불일치로 정확히 걸리고, 스냅샷이 서면 이 스윕은
        빈 목록이 된다.
        """
        out: list[RematCandidate] = []
        for marker in sorted(existing):
            view = self._repo.get_view(
                ViewKey(anime_id=marker[0], boundary_n=marker[1], lang=marker[2], block_type=marker[3])
            )
            if view is not None and not view.source_snapshot and not view.is_isolated:
                out.append(_candidate(*marker))
        return out

    def _stale_compaction(self, anime_id: int) -> list[RematCandidate]:
        """실은 카드 본문이 현재 카드 행과 어긋난 뷰 — 후보 승격.

        카드 생산이 앞선 단계로 나간 뒤로 정상 경로의 카드 변경은 그 단계가 트리거로 알린다
        (`_record_summary_change`). 여기 남는 몫은 **파이프라인 밖에서** 행이 바뀌거나 사라진 경우다 —
        그런 변경에는 알릴 자리가 없어서, 판에 남긴 지문과 지금 행을 맞대는 것이 유일한 관측이다.

        후보로만 올리고 재생성을 예약하지 않는다: 카드 참조가 실재 본문 지문까지 담게 되면서 판별 ②의
        해시 비교가 이 어긋남을 그대로 본다. 예약은 해시가 못 보던 시절의 보정이었고, 지금 두면 같은
        일을 두 경로가 하면서 「예약이 왜 걸렸는지」를 해시가 설명하지 못하는 상태로 되돌아간다.
        """
        return [
            RematCandidate(key=key, trigger_delta_id="")
            for key in self._repo.stale_compaction_views(anime_id)
            if key.lang in self._langs  # 카드 지문은 원어 판만 싣는다(번역 판은 빈 지문 — 대조 밖).
        ]

    def _deltas_by_block(self, anime_id: int) -> dict[str, list]:
        """변경 종류 규칙이 쓰는 블록별 활성 delta(엔티티·회차 축 판정 재료). 트리거 0이면 안 읽는다."""
        if not self._ledger.changed_sources:
            return {}
        return {block: self._repo.active_deltas(anime_id, block) for block in self._blocks}

    def _max_boundary(self, anime_id: int) -> int | None:
        ordinals = self._repo.ordinals(anime_id)
        return max(ordinals) if ordinals else None

    def _pass1(self, candidate: RematCandidate) -> PrefixPass1:
        return prefix_pass1(
            candidate.key,
            repo=self._repo,
            config=self._config,
            model_identity=self._model_identity,
            render_prompts=self._render_prompts,
        )

    def _prefix_hash(
        self, candidate: RematCandidate, pass1: PrefixPass1 | None = None
    ) -> tuple[str, ...]:
        # 받아들이는 해시는 지금 정의 값과 옛 정의(v1.2.0) 값이다 — 정의 교체만으로는 다시 만들지 않는다.
        hashes = prefix_hashes(
            candidate.key,
            repo=self._repo,
            config=self._config,
            model_identity=self._model_identity,
            render_prompts=self._render_prompts,
            pass1=pass1,
        )
        self._prefix_memo[candidate.key] = hashes[0]
        return hashes


REBUILD_RECORD_UNIT_KIND = "rebuild-record"


def _rebuild_record_unit(anime_id: int) -> Unit:
    return Unit(
        node=MATERIALIZE,
        key=unit_key(MATERIALIZE, REBUILD_RECORD_UNIT_KIND, anime=anime_id),
        coords={"kind": REBUILD_RECORD_UNIT_KIND, "anime": anime_id},
    )


def _is_rebuild_record(unit: Unit) -> bool:
    return unit.coords.get("kind") == REBUILD_RECORD_UNIT_KIND


def _corrected_chains(ledger: RematerializeLedger, anime_id: int) -> list[tuple[str, int]]:
    """장부의 교정 체인(`{작품}:{회차}:{블록}`) 중 그 작품의 (블록, 회차)."""
    out: list[tuple[str, int]] = []
    for chain in ledger.corrected_chains:
        anime, _, rest = chain.partition(":")
        ordinal, _, block = rest.partition(":")
        if anime == str(anime_id) and ordinal.isdigit():
            out.append((block, int(ordinal)))
    return out


def _candidate(anime_id: int, boundary_n: int, lang: str, block: str) -> RematCandidate:
    return RematCandidate(
        key=ViewKey(anime_id=anime_id, boundary_n=boundary_n, lang=lang, block_type=block),
        trigger_delta_id="",  # delta 축 없는 변경(sweep) — 트리거 delta 미상.
    )


def _existing_only(
    candidates: Sequence[RematCandidate], *, existing: Sequence[tuple[int, int, str, str]]
) -> list[RematCandidate]:
    """후보를 **이미 산출된 뷰**로 제한한다(신규 뷰 산출은 요청 구간 plan 몫)."""
    markers = set(existing)
    return [
        c
        for c in candidates
        if (c.key.anime_id, c.key.boundary_n, c.key.lang, c.key.block_type) in markers
    ]


def _baseline_marker(rows: Sequence[NameRevealPendingRow]) -> frozenset[tuple[str, int | None]]:
    return frozenset((row.name_key, row.baseline_reveal_start) for row in rows)


def _dedupe_candidates(*groups: Sequence[RematCandidate]) -> list[RematCandidate]:
    """축이 다른 후보 목록 합치기 — 같은 뷰 키는 한 번만(②의 프리픽스 재계산 중복 방지)."""
    seen: set[ViewKey] = set()
    merged: list[RematCandidate] = []
    for group in groups:
        for candidate in group:
            if candidate.key in seen:
                continue
            seen.add(candidate.key)
            merged.append(candidate)
    return merged


# ── 명령 소화기(루트 소유분) ──────────────────────────────────────────
def make_glossary_correct_digester(
    repository: ProcessRepositoryBridge, ledger: RematerializeLedger
) -> CommandDigester:
    """`glossary_correct` 소화 — 수기 사전 교정 반영 + 재물질화 트리거("입력 해시 변경").

    target_key `{entity_id, lang}` · correction `{display_ko}`(계약). 대상 엔트리가 없으면
    False(비차단 잔존 + 관측 마커 — 러너가 발행).

    반경은 **전 뷰 sweep**이다 — 엔티티 단위 반경을 쓰려면 delta가 어느 용어를 담는지 알아야 하는데
    현행 색인은 fold 키뿐이다(`GLOSSARY_CORRECTION` 주석). 좁히면 옛 표기가 남는 뷰가 생긴다.
    """

    def _digest(command: ReviewCommand, ctx: NodeContext) -> bool:
        target = command.target_key or {}
        correction = command.correction or {}
        entity_id = target.get("entity_id")
        lang = target.get("lang")
        if entity_id is None or lang is None:
            return False
        updated = repository.update_glossary_display_ko(
            ctx.job.anime_id, str(entity_id), str(lang), correction.get("display_ko")
        )
        if updated:
            ledger.request_full_sweep(GLOSSARY_CORRECTION)
        return updated

    return _digest


def _summary_source_change(summary, *, block: str = "") -> SourceChange:
    """요약 실 변경 → 원천 트리거(유닛 종류별 반경 축 — "요약 유닛 = 그 유닛을 소비하는 뷰").

    시즌요약은 유닛 안에서 회차 k가 무효화되면 k 이후 롤링 체인이 전부 새 값이라 축이 그 경계다
    ("재생성 반경 = 교정 회차 k 이후"). 블록요약은 그 뷰 자신, recap은 챗봇 유닛이라
    가이드 뷰 후보가 0이다.
    """
    kind = summary.kind.value if hasattr(summary.kind, "value") else str(summary.kind)
    return SourceChange(
        kind=CHANGE_SUMMARY_UNIT,
        episode=summary.boundary_n,
        summary_kind=kind,
        block=block,
    )


def _record_meta_correction(ledger: RematerializeLedger, correction) -> None:
    """메타 교정 트리거 — 회차 축은 회차 반경 성분, 작품 축은 전 뷰 sweep(축 부재)."""
    # 메타 수기 교정은 명령 행이 없는 사람 판정분이다(즉시 UPDATE + 교정 마커) — 승계 어휘가 그
    # 사실을 이미 담고 있으므로 원인도 같은 이름으로 남긴다.
    ledger.record_cause(META_CORRECTION_CAUSE)
    if correction.episode_ordinal is None:
        ledger.request_full_sweep(META_CORRECTION)
        return
    ledger.record_source_change(
        SourceChange(kind=CHANGE_EPISODE_TITLE, episode=int(correction.episode_ordinal))
    )


def _record_name_policy_change(
    ledger: RematerializeLedger,
    previous: proc_models.NamePolicyRow | None,
    row: proc_models.NamePolicyRow,
) -> None:
    """이름 정책 실 변경 → 반경 분류: **노출 하향뿐이면 회차 축**, 그 외 전면 sweep.

    결정적 이름 스캔(derive)이 새 회차에서 첫 근거를 찾을 때마다 정책 행의 reveal이 내려온다 —
    그때마다 전 뷰를 sweep하면 마스킹 결과가 그대로인 과거 경계까지 해시만 갈려 판 신설·승인
    강등·심판 콜이 번진다(증분 byte-불변 회귀). 하향(k)은 경계 N ≥ k에서만 마스킹을 해제하므로
    반경을 그 축으로 좁힌다. 조건은 보수적이다 — 표면 집합·자동 활성이 하나라도 바뀌었으면 종전
    그대로 전면이다(과포함 = 안전 방향). 출처는 로스터↔자막 사이 이동만 허용한다: 두 출처는
    짧은 CJK 표면의 프로즈/구조 분류가 같아 렌더 판정이 갈리지 않는다.
    """
    lowered = (
        previous is not None
        and row.reveal_start is not None
        and (previous.reveal_start is None or row.reveal_start <= previous.reveal_start)
        and previous.all_surfaces() == row.all_surfaces()
        and previous.auto_activated == row.auto_activated
        and {previous.source, row.source}
        <= {proc_models.NameSource.ROSTER, proc_models.NameSource.SUBTITLE}
    )
    if lowered:
        ledger.record_source_change(
            SourceChange(
                kind=CHANGE_NAME_REVEAL, entity_id=row.name_key, episode=row.reveal_start
            )
        )
        ledger.record_cause(NAME_POLICY_CAUSE)
        return
    _record_derived_change(ledger, NAME_POLICY_CHANGE, NAME_POLICY_CAUSE)


def _record_derived_change(ledger: RematerializeLedger, reason: str, cause: str) -> None:
    """파생 산출(정책 유도·글로서리 표기)의 전 뷰 sweep 트리거 + 기계 원인.

    같은 값을 사람이 명령으로 고친 경우에도 그 명령 소화가 별도로 사람 원인을 남기므로, 여기서
    사람 여부를 되짚지 않는다 — 파생 쓰기 자체는 기계 산출이고, 승계는 잡의 원인 전량이 사람일
    때만 성립하니 섞이면 재승인으로 떨어진다(과차단 방향).
    """
    ledger.request_full_sweep(reason)
    ledger.record_cause(cause)




def _materialize_node(
    deps: PipelineDeps,
    *,
    view_repository,
    render_prompts: RenderPrompts,
    view_judge,
    view_quality_sink,
    semantic_sink,
    ledger: RematerializeLedger,
    blocks,
):
    """물질화 노드(원어 확정 — EN-first) — 뷰 조립 본체 + 부분 재물질화 래퍼.

    래퍼가 계획을 넓히므로(요청 구간 ∪ 재물질화 판별 통과 뷰) 러너에 보이는 것은 항상 이 바깥쪽이다.
    언어 축은 원어 하나다 — 번역 뷰는 뒤따르는 translate 노드가 이 노드의 산출(원천 스냅샷)에서 만든다.
    """
    stores, clients, settings = deps.stores, deps.clients, deps.settings
    base = MaterializeNode(
        view_repository,
        settings.materialize,
        # 번역 채널 = structured(산문 위생) — 뷰 프로즈 전량이 지나는 콜이라 산문 채널로 두면
        # 모델이 본문에 덧붙인 것이 곧 게시분이다(실측).
        Localizer(
            clients.extraction,
            model=settings.localize_model,
            # 수리 재번역만 채점 티어 — 정체 반복 실측의 좁은 구간 승급(콜은 지적 문자열 수만큼).
            repair_model=settings.harness_model,
        ),
        blocks=blocks,
        model_identity=settings.model_identity,
        render_prompts=render_prompts,
        langs=(SOURCE_LANG,),
        # 압축 카드 생산 경계 — 원어 조립의 조건부 단계(카드가 그 버전으로 없으면 만든다).
        summary_llm=clients.summary_llm,
        ability_compressor=_ability_compressor(clients.extraction, settings.localize_model),
        judge=view_judge,
        # 뷰층 자기 도구 재수리 — 수리는 게이트 앞 core를 고치고 레인을 통째로 재실행한다
        # (gate①·localize·gate②·project 재통과가 구조적으로 보장된다). 심판이 pass로 종결한
        # 수리본만 게시본이 된다.
        repair_binder=ViewRepairBinderImpl(
            rewriter=_section_rewriter(clients.extraction, settings.localize_model)
        ),
        # 뷰층 판정 영속 — content_id = 프로즈 영향 해시(호출부가 싣는다).
        quality_sink=view_quality_sink,
        # 검수 사유 영속 — 켜진 신호가 「무엇 때문에」를 말하게 한다(비차단·기록만). 근거 판독은
        # 채점 기록 슬롯이 준다(전방 누출 인용 앵커).
        reason_sink=_view_reason_sink(stores.view),
        bleed_reader=_bleed_evidence_reader(stores.subtitle),
        # — 캐시 주입처가 여기다. 무효화 축(언어·번역 세대)은 네임스페이스가 진다.
        translation_cache=stores.translation,
    )
    node = RematerializingMaterializeNode(
        base,
        repo=view_repository,
        ledger=ledger,
        config=settings.materialize,
        model_identity=settings.model_identity,
        render_prompts=render_prompts,
        langs=(SOURCE_LANG,),
        blocks=blocks,
        semantic=SemanticAdvisor(
            repo=view_repository,
            sink=semantic_sink,
            # 자문 모델 = **상위 추론 티어**(심판과 같은 배정). 채널은 structured output이다 —
            # 판정을 파싱해 쓰므로 형식이 프롬프트 문면에 좌우되면 안 된다.
            llm=clients.extraction,
            model=settings.harness_model,
            config=settings.materialize,
        ),
        clock=deps.clock,
    )
    store = getattr(view_repository, "view_store", None)
    if isinstance(store, SuccessionApplyingViewStore):
        # 다시 만들어질 뷰 기록의 원인은 이 노드가 이번 잡에 읽은 행과 계산한 지문으로 판정한다.
        store.pending = node.pending_row
        store.prefix_hash = node.prefix_hash_for
        store.reveal_source = node
    # 요약 재생성 원인은 그 요약을 싣는 뷰에만 붙는다 — 시즌 카드가 지금 싣는 판은 요약 행으로 가른다.
    ledger.summary_rows = view_repository.summaries
    return node


def _translate_node(
    deps: PipelineDeps,
    *,
    view_repository,
    render_prompts: RenderPrompts,
    view_judge,
    view_quality_sink,
    semantic_sink,
    blocks,
    ledger: RematerializeLedger | None = None,
) -> TranslateNode:
    """번역 노드 — 원어 확정본(원천 스냅샷)의 번역 + 언어별 데이터 부착(EN-first ⑤′).

    materialize 뒤에 서므로 이 노드의 계획(기존 번역 뷰 해시 스윕)이 항상 이 잡이 확정한 원어
    판을 본다 — 원어 재생성의 번역 동반에 별도 트리거 배선이 필요 없는 이유다.
    """
    stores, clients, settings = deps.stores, deps.clients, deps.settings
    node = TranslateNode(
        view_repository,
        settings.materialize,
        Localizer(
            clients.extraction,
            model=settings.localize_model,
            # 수리 재번역만 채점 티어 — 정체 반복 실측의 좁은 구간 승급(콜은 지적 문자열 수만큼).
            repair_model=settings.harness_model,
        ),
        blocks=blocks,
        model_identity=settings.model_identity,
        render_prompts=render_prompts,
        langs=tuple(lang for lang in settings.langs if lang != SOURCE_LANG),
        judge=view_judge,
        repair_binder=ViewRepairBinderImpl(
            rewriter=_section_rewriter(clients.extraction, settings.localize_model)
        ),
        quality_sink=view_quality_sink,
        reason_sink=_view_reason_sink(stores.view),
        translation_cache=stores.translation,
        semantic=SemanticAdvisor(
            repo=view_repository,
            sink=semantic_sink,
            llm=clients.extraction,
            model=settings.harness_model,
            config=settings.materialize,
        ),
        # 번역 세대·재수리 상한을 올려 옛 판을 다시 옮기는 잡 — 사람이 안 본 기계 산출이라 승계를 닫는다.
        on_recipe_rerun=ledger.request_full_reprocess if ledger is not None else None,
    )
    store = getattr(view_repository, "view_store", None)
    if isinstance(store, SuccessionApplyingViewStore):
        # 번역 뷰의 공개 회차 기록 원인은 이 노드가 이번 잡에 읽은 한국어 행과 번역 지문으로 판정한다.
        store.reveal_translation = node
    return node


def _touched_block(ledger: RematerializeLedger, anime_id: int, block: Block) -> bool:
    """이번 잡이 그 작품의 그 블록 체인에 묶음을 쌓았거나 무변화 재소화로 닿았는가."""
    prefix = f"{anime_id}:"
    return any(c.block == block.value and c.delta_id.startswith(prefix) for c in ledger.extracted)


def _record_summary_change(ledger: RematerializeLedger, summary) -> None:
    """요약 실 변경 — 소비 뷰 반경 트리거 + 기계 원인(요약 재생성은 LLM 산출이다).

    기계 원인은 가이드 뷰가 소비하는 요약(시즌 요약·블록 요약)이 바뀔 때만, **그 요약을 싣는 뷰에만** 붙는다
    (`RematerializeLedger.view_causes_for`). 잡 원인으로 세우면 같은 잡에서 다른 이유로 다시 만든 뷰까지
    승인이 풀린다 — 이름 공개를 앞당겨 누출로 버려졌던 시즌 요약이 다시 만들어지면, 그 이름만 풀린 다른 블록
    뷰들이 함께 재승인으로 떨어졌다. 회고 요약(recap)은 챗봇 전용이라 어떤 가이드 뷰도 싣지 않는다.
    """
    ledger.record_source_change(_summary_source_change(summary))
    kind = summary.kind.value if hasattr(summary.kind, "value") else str(summary.kind)
    if kind != SUMMARY_KIND_RECAP:
        ledger.record_regenerated_summary(summary)


@dataclass(frozen=True)
class RegeneratedSummary:
    """이번 잡에 바뀐 가이드 요약 1건 — 그 요약을 싣는 뷰를 가르는 재료."""

    anime_id: int
    kind: str
    unit_id: str
    boundary_n: int
    summary_key: str


def serves_summary(key: ViewKey, summary: RegeneratedSummary, rows: Sequence[SummaryRow]) -> bool:
    """그 뷰가 그 요약을 싣는가 — 조립과 같은 규칙이다. 번역 뷰는 같은 자리 원어와 같다(원천 스냅샷으로 같은
    요약을 싣는다).

    - 블록요약: 그 뷰의 압축 카드 행 키(입력 지문의 압축 카드 성분 — `block_summary_key`)가 그 요약 키다.
    - 시즌 요약: 시즌 요약 뷰가 그 시즌 카드에 싣는 경계 이하 최신 판(`season_summary_row`)이 그 요약이다.
    - 그 밖 종류는 모른다 — 싣는 것으로 본다(닫는 쪽).
    """
    if summary.kind == SUMMARY_KIND_BLOCK:
        return summary.summary_key == block_summary_key(
            key.anime_id, key.block_type, block_view_key(key.boundary_n)
        )
    if summary.kind == SUMMARY_KIND_SEASON:
        if key.block_type != BLOCK_SEASON_SUMMARY:
            return False
        row = season_summary_row(rows, unit_id=summary.unit_id, boundary_n=key.boundary_n)
        return row is not None and row.summary_key == summary.summary_key
    return True


def cause_recording_digester(
    inner: CommandDigester, command_type: str, ledger: RematerializeLedger
) -> CommandDigester:
    """소화 **성공**분을 사람 명령 원인으로 장부에 남기는 래퍼(승계 (a) 축의 명령 성분).

    실패(비차단 잔존)는 남기지 않는다 — 소화되지 않은 명령은 이 잡의 산출을 바꾸지 않았고, 그것을
    원인으로 세우면 사람이 아직 해소하지 않은 항목이 승계를 여는 근거가 된다.

    뷰 직접 교정도 잡 원인으로 남기지 않는다. 그 원인은 소화기가 교정한 뷰 한 장에만 붙였고, 잡 원인에
    다시 얹으면 같은 잡의 다른 재물질화 뷰가 그 원인으로 승인을 잇는다.
    """

    def _digest(command: ReviewCommand, ctx: NodeContext) -> bool:
        ok = inner(command, ctx)
        if ok and not is_view_patch(command):
            ledger.record_cause(f"{COMMAND_CAUSE_PREFIX}{command_type}")
        return ok

    return _digest


def make_publish_decision_digester() -> CommandDigester:
    """게시 판단 명령(내림·억제 해제)의 소화기 — 확인하고 닫는다.

    이 두 유형은 쓰기 계약 ①이 명령 적재와 **같은 트랜잭션**에서 이미 집행했다: 내림은 뷰 전이와 억제
    장부 기록이 함께 커밋됐고, 해제는 장부의 해제 스탬프가 함께 커밋됐다. 명령은 그 판단의 기록이라
    파이프라인이 뒤늦게 다시 할 일이 없다(소화 시점 분류에서도 「파급 없음」 쪽이다).

    그래도 소화기를 두는 이유는 미등록이 곧 오보이기 때문이다. 등록이 없으면 명령이 영영 미소화로
    남아 그 작품의 잡마다 소화 실패 마커가 하나씩 쌓인다 — 실제로는 성공한 판단인데 실패 채널이
    그것을 계속 신고하고, 진짜 미소화 명령이 그 잡음에 묻힌다.
    """

    def _digest(_command: ReviewCommand, _ctx: NodeContext) -> bool:
        return True

    return _digest


def nonblocking_digester(inner: CommandDigester, command_type: str) -> CommandDigester:
    """소화기 표면에서 **bool 계약을 복원**하는 래퍼 — 설계-미확정 실패를 `False`(비차단 잔존)로.

    `CommandDigester`(orchestration.increment) 계약은 "True=소화 완료 / False=실패(비차단 잔존)"이고
    오케스트레이션 계약은 "명령 소화 중 일부 실패 → 실패 명령만 미소화 잔존(다음 증분 잡 재시도) + 관측 마커
    — 전체 잡 실패로 승격하지 않음"이다. 그런데 `enrich_promote`가 위임하는
    `ExtractDeltaPort.append_enriched_delta`는 스펙 문면이 없는 지점(스냅샷→블록 어휘 변환·fold 키 충돌·
    fold 키 미해소)을 **명시 실패(예외)**로 끊는다 — 그 예외가 러너 밖으로 관통하면 잡이 `running`에
    고착하고(`failure_reason` None·마커 0), 작품당 활성 잡 1 부분 유니크 때문에 stale-heal 창까지
    **후속 잡이 전부 거부**된다(적대 검토 confirmed).

    ⚠️ 예외를 삼키는 것이 아니다: False가 곧 `digest_commands`의 `COMMAND_DIGEST_FAILED` 마커 경로이고,
    여기서 **어느 설계 공백에 걸렸는지**(예외 종류)를 별도 마커로 한 번 더 남긴다. 그 외 예외는
    `digest_commands` 백스톱이 같은 계약으로 받는다(계층 분리 — 여기는 기지 공백, 거기는 미지 예외).
    """

    def _digest(command: ReviewCommand, ctx: NodeContext) -> bool:
        try:
            return inner(command, ctx)
        except _DIGEST_DESIGN_GAPS as exc:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=str(command.command_id),
                # 원문 금지(원문 비저장) — 예외 종류만(= 설계 공백 식별자).
                detail=f"{command_type} 소화 실패(비차단·미소화 잔존): {type(exc).__name__}",
            )
            if isinstance(exc, CommandShapeRejected):
                # 명령 형태·대상 거절은 다시 던진다 — 소화 디스패치가 예외 이름을 명령 행의 실패 기록으로
                # 남긴다(거짓으로 바꾸면 어드민이 무엇을 고쳐야 하는지가 사라진다). 비차단은 그대로다.
                raise
            return False

    return _digest


def track_promoted_delta(
    inner: CommandDigester, store: SubtitleStore, ledger: RematerializeLedger
) -> CommandDigester:
    """`enrich_promote` 소화 성공분의 승격 delta가 **반드시** 장부에 남게 하는 백스톱.

    정상 경로에서는 포트(`RematerializeTrackingDeltaPort`)가 append 시점에 트리거를 남긴다. 그런데
    소화기는 append를 **건너뛰고도** True를 돌려주는 경로가 있다 — 상태 가드 no-op(상태 머신:
    이미 promote된 후보에 명령이 재전달되면 멱등 no-op, enrich.py). at-least-once 소화의
    "append-후·마킹-전 크래시" 창(dedup_key가 명시 대비하는 바로 그 창)이 정확히 그 재전달을 만든다:
    잡 A가 delta를 넣고 후보를 manual_promoted로 옮긴 뒤 마킹 전에 죽으면, 잡 B는 no-op True로 명령을
    소화하고 **트리거 0**으로 끝난다 — 삽입된 delta가 경계 N∈[k, 다음 증분 시작점-1] 뷰에 영영
    반영되지 않고 명령은 fulfilled로 소멸해 재시도 근거까지 사라진다(적대 검토 confirmed).

    그래서 소화 성공 시 후보의 `promoted_delta_id`를 장부에 재확인한다. `record_changed`가 멱등이라
    포트가 이미 남긴 트리거와 겹쳐도 후보가 부풀지 않는다.

    ⚠️ 트리거 블록은 **적재·포트 경로와 같은 정규화 원천**(`enriched_block_value(delta_payload)`)에서
    낸다 — 후보 레코드 스냅샷(`candidate.block_type`)이 아니다. 그 필드는 ⓐ `_parse_enrich`가 받은
    **미정규화 LLM 선언값**(strip 없음)이고 ⓑ 수리 라운드 `_restructure`가 `delta_payload`만 갱신해
    **스테일로 남는다**. 스냅샷을 쓰면 둘 다 무증상 파손이다: 끝공백 값은 다음 잡 `plan`에서
    KeyError로 러너를 관통하고(잡 `running` 고착), 스테일 값은 실 승격 블록의 트리거를 0으로 만든다
    (재물질화 조용히 0). 멱등 키에 블록이 들어가므로 두 경로가 갈리면 중복 흡수도 함께 무효가 된다.
    """

    def _digest(command: ReviewCommand, ctx: NodeContext) -> bool:
        ok = inner(command, ctx)
        if not ok:
            return ok
        candidate = _promoted_candidate(store, command)
        if candidate is not None and candidate.promoted_delta_id:
            ledger.record_changed(
                ChangedDelta(
                    delta_id=candidate.promoted_delta_id,
                    block=enriched_block_value(candidate.delta_payload),
                    source_episode=candidate.episode_ordinal,
                )
            )
        return ok

    return _digest


def _promoted_candidate(store: SubtitleStore, command: ReviewCommand):
    """명령이 가리키는 후보 레코드(조회 실패는 None — 소화 판정은 이미 끝났다)."""
    raw = (command.target_key or {}).get("candidate_id")
    if raw is None:
        return None
    from uuid import UUID

    try:
        return store.get_candidate(raw if isinstance(raw, UUID) else UUID(str(raw)))
    except (ValueError, AttributeError):
        return None


@dataclass(frozen=True)
class RematerializeTrackingDeltaPort:
    """`DeltaPort` 래퍼 — **보강 delta append 전량**을 재물질화 트리거로 장부에 남긴다(마커 #10).

    promote 경로는 둘이다: enrich 노드의 자동 promote(`EnrichNode._auto_promote` — 수용 조건 5종 전부
    통과분)와 사람 명령 소화(`enrich_promote`). 소화기 쪽만 장부에 이으면 **자동 promote가 맨 포트를
    잡아 재물질화 장부를 우회**하는 비대칭이 남는다(삽입된 delta가 판별 입력에 안 잡혀 그 회차 이상
    뷰가 영영 옛 delta로 남는다 — 적대 검토 confirmed). 포트 표면에서 한 번에 받아 두 경로를 대칭으로
    만든다 — 소화기 자체(소유)는 delta append와 후속 트리거 **마커**까지가 몫이고, 그 마커를
    실제 판별 입력으로 잇는 것이 이 루트의 일이다.

    `block`·`source_episode`는 **실제로 append된 값**(payload 선언 블록·reveal 회차)을 쓴다 — 후보
    레코드 스냅샷이 아니라 append 인자라, 수리 라운드가 block_type을 바꿔도 어긋나지 않는다.
    """

    inner: ExtractDeltaPort
    ledger: RematerializeLedger

    def deltas(self, anime_id: int) -> Any:
        return self.inner.deltas(anime_id)

    def get_delta(self, anime_id: int, delta_id: str) -> Any:
        return self.inner.get_delta(anime_id, delta_id)

    def append_enriched_delta(
        self,
        anime_id: int,
        payload: dict,
        provenance: str,
        reveal_ordinal: int,
        dedup_key: str | None = None,
    ) -> str:
        delta_id = self.inner.append_enriched_delta(
            anime_id, payload, provenance, reveal_ordinal, dedup_key=dedup_key
        )
        self.ledger.record_changed(
            ChangedDelta(
                delta_id=delta_id,
                # 적재 블록과 **같은 정규화**(단일 정의) — 갈라지면 후보 뷰 키가 실제 뷰와 어긋나
                # 재물질화가 조용히 0이 된다.
                block=enriched_block_value(payload),
                source_episode=reveal_ordinal,
            )
        )
        # 변경 원인은 append가 들고 온 provenance 그대로다 — 수기 승격(enriched-manual)은 사람
        # 해소분이고 자동 승격(enriched-auto)은 아니다. 여기서 뭉개면 자동 승격분이 사람 판정을
        # 건너뛴 채 승계된다.
        self.ledger.record_cause(provenance)
        return delta_id


@dataclass(frozen=True)
class RematerializeTrackingDeltaStore:
    """`DeltaStore` 래퍼 — **추출이 append한 버전 전량**을 재물질화 트리거·변경 원인으로 남긴다.

    보강 append는 포트(`RematerializeTrackingDeltaPort`)가 이미 받고 있었는데 추출 본류는 받는
    곳이 없었다. 생성 구간과 기존 뷰의 경계가 같은 잡에서는 base plan이 덮어 증상이 없지만, 구간이
    기존 뷰보다 좁은 잡(재추출·격리 회차 재시도)에서는 새 버전이 접히는 **구간 밖 경계 뷰**가
    옛 delta 그대로 남는다 — 어드민 화면에는 정상 게시본으로 보이는 스테일이다.

    트리거 id는 **체인 키**다(버전 번호·본문 해시가 아니라): 같은 체인에 몇 번을 append하든 반경은
    (블록 × 경계 N ≥ 그 회차)로 같으므로, 버전마다 다른 id를 쓰면 멱등 흡수가 풀려 같은 반경의
    후보 판별만 그 수만큼 반복된다.
    """

    inner: DeltaStore
    ledger: RematerializeLedger

    def append_version(
        self,
        *,
        anime_id: int,
        episode_ordinal: int,
        block: Block,
        lane: Lane,
        filler_arc_id: str | None,
        facts: Sequence[Any],
        reasoning_citations: Sequence[Any] = (),
        provenance: str = "extracted",
        source_ref: Any = None,
        source_command_id: Any = None,
    ) -> Any:
        version = self.inner.append_version(
            anime_id=anime_id,
            episode_ordinal=episode_ordinal,
            block=block,
            lane=lane,
            filler_arc_id=filler_arc_id,
            facts=facts,
            reasoning_citations=reasoning_citations,
            provenance=provenance,
            source_ref=source_ref,
            source_command_id=source_command_id,
        )
        chain = self._record_chain(anime_id, episode_ordinal, block)
        self.ledger.record_cause(version.provenance)
        if version.provenance == CORRECTED_PROVENANCE:
            self.ledger.record_corrected_chain(chain)
        return version

    def ledger_touch(self, anime_id: int, episode_ordinal: int, block: Block) -> None:
        """무변화 재소화의 체인을 장부에 남긴다 — 앞 잡이 쌓고 끊겼으면 이 잡이 그 체인 뷰를 다시 만든다.

        사람 교정 원인은 그 체인 활성 판이 교정판일 때만 더한다: 교정판이 아닌 체인의 재전달(이미 다른 판이
        덮었다)을 교정 원인으로 세우면 이 잡의 기계 변화가 승인을 그대로 물려받는다.
        """
        chain = self._record_chain(anime_id, episode_ordinal, block)
        active = self.inner.active_version(anime_id, episode_ordinal, block)
        if active is not None and active.provenance == CORRECTED_PROVENANCE:
            self.ledger.record_cause(CORRECTED_PROVENANCE)
            self.ledger.record_corrected_chain(chain)

    def _record_chain(self, anime_id: int, episode_ordinal: int, block: Block) -> str:
        chain = f"{anime_id}:{episode_ordinal}:{block.value}"
        self.ledger.record_extracted(
            ChangedDelta(delta_id=chain, block=block.value, source_episode=episode_ordinal)
        )
        return chain

    def active_version(self, anime_id: int, episode_ordinal: int, block: Block) -> Any:
        return self.inner.active_version(anime_id, episode_ordinal, block)

    def all_versions(self, anime_id: int, episode_ordinal: int, block: Block) -> list[Any]:
        return self.inner.all_versions(anime_id, episode_ordinal, block)

    def active_episodes(self, anime_id: int, block: Block) -> list[int]:
        return self.inner.active_episodes(anime_id, block)

    def record_usage_marks(
        self, anime_id: int, episode_ordinal: int, block: Block, fold_keys: Sequence[str]
    ) -> None:
        # 사용 기록은 그 회차 이상 경계의 능력표 선택을 바꾼다 — 그 회차 추출 단위가 이미 delta append로
        # 장부를 태우므로(같은 단위·같은 회차) 별도 트리거를 남기지 않는다.
        self.inner.record_usage_marks(anime_id, episode_ordinal, block, fold_keys)

    def usage_marks(self, anime_id: int, block: Block) -> dict[str, tuple[int, ...]]:
        return self.inner.usage_marks(anime_id, block)

    def episode_presence(self, anime_id: int) -> dict[int, tuple[tuple[str, str], ...]]:
        return self.inner.episode_presence(anime_id)


@dataclass
class CastChangeTrackingCollectStore:
    """collect 저장소 래퍼 — **출연 목록 실 변경**(표출 게이트 판정 재료)을 재물질화 트리거로 남긴다.

    출연 목록은 delta 축이 없는 렌더 입력이다(게이트가 프리픽스에서 소비) — 재수집이 비중·별칭을
    갈아도 트리거가 0이면 이미 물질화된 과거 경계 뷰의 인물 집합이 낡은 채 남는다(글로서리 표기와
    같은 구멍). **반경은 전 뷰다**: 대조 사전·대조율·발동이 목록 전체의 함수라 한 행의 변경이
    다른 인물의 매칭(별칭 충돌)·작품 전체의 발동을 뒤집는다 — 엔티티 반경으로 좁히면 정확히 그
    교차 효과가 걸린 뷰가 후보에서 빠진다(과포함 비용은 ②의 무LLM 해시 비교가 흡수 — 정책 유도와
    같은 갈래). 비교 축은 게이트가 실제로 읽는 값(이름·비중·별칭 두 배열)이다 — 원어 표기·리비전만
    바뀐 재수집은 트리거를 남기지 않는다(매 잡 헛 후보 방지). 나머지 표면은 그대로 위임한다.
    """

    inner: InMemoryCollectStore | PostgresCollectStore
    ledger: RematerializeLedger
    _seen: dict[int, dict[str, Any]] = field(default_factory=dict)
    _swept: set[int] = field(default_factory=set)

    def __getattr__(self, name: str) -> Any:
        return getattr(self.inner, name)

    def put_character_cast(self, anime_id: int, cast: Any) -> None:
        if anime_id not in self._seen:
            self._seen[anime_id] = {
                c.entity_ref: c for c in self.inner.get_character_cast(anime_id)
            }
        previous = self._seen[anime_id].get(cast.entity_ref)
        changed = previous is None or (
            previous.name_full,
            previous.role,
            previous.alt_names,
            previous.alt_spoiler_names,
        ) != (cast.name_full, cast.role, cast.alt_names, cast.alt_spoiler_names)
        self.inner.put_character_cast(anime_id, cast)
        self._seen[anime_id][cast.entity_ref] = cast
        if changed:
            self._mark_changed(anime_id)

    def prune_character_cast(self, anime_id: int, keep_refs: Any) -> Any:
        removed = self.inner.prune_character_cast(anime_id, keep_refs)
        if anime_id in self._seen:
            for cast in removed:
                self._seen[anime_id].pop(cast.entity_ref, None)
        if removed:
            self._mark_changed(anime_id)
        return removed

    def _mark_changed(self, anime_id: int) -> None:
        if anime_id in self._swept:
            return  # 한 잡에 스윕 선언은 한 번이면 된다(ledger도 멱등이지만 헛 호출을 줄인다).
        self._swept.add(anime_id)
        _record_derived_change(self.ledger, CAST_CHANGE, CAST_DERIVED_CAUSE)


# ── 곡 목록 원천 배선(결정론 delta 경로) ─────────────────────
def music_source_active(
    store: InMemoryCollectStore | PostgresCollectStore, job: JobSpec, music_source: str
) -> bool:
    """이 작품에서 06이 **결정론 원천 소관**인가 — 원천이 선언됐거나 **곡 자산이 이미 있으면** 참.

    자산 실재를 판정에 함께 넣는 이유는 선언이 시간축으로 바뀔 수 있기 때문이다: 재등록이 원천을
    `none`으로 되돌리면 그 뒤 한 번의 실행이 06을 LLM 추출로 되돌리고 **같은 체인에 추출 버전을
    append**한다 — 활성 포인터가 넘어가면서 결정론 곡이 뷰·카탈로그에서 통째로 사라진다(복구는
    재수집뿐). 자산을 지우는 것이 그 축을 끄는 유일한 길이고, 그때는 이 경로가 delta도 함께 비운다.
    """
    if block_is_deterministic(Block.MUSIC_RELEASES.value, music_source):
        return True
    return bool(store.get_songs(job.anime_id))


def _plot_extracted_episodes(delta_store: DeltaStore) -> Callable[[int], set[int]]:
    """줄거리에서 추출된 delta가 있는 회차(작품 → 통산) — 「추출됨」 재료. 두 규칙이 같은 집합을 본다:
    위키 줄거리 부실 건너뛰기(자막 사용 꺼짐)는 그 회차를 재지 않고, 줄거리 원천 판정(자막 사용 켜짐)은
    그 회차를 위키 원천으로 고정한다.

    줄거리를 읽지 않는 블록은 뺀다: 코드가 카드 전량을 만드는 블록(시즌 카드)과 삽입곡(곡 자산에서
    수집 단계가 넣을 수 있다)은 그 회차가 줄거리로 추출됐다는 증거가 아니다. 넣으면 곡 delta만 있는
    회차가 「이미 추출됨」으로 잡혀, 예고문뿐인 회차가 건너뛰기 없이 추출되거나 위키 원천으로 고정된다.
    """
    plot_blocks = tuple(
        b for b in Block if b is not Block.MUSIC_RELEASES and not block_is_code_owned(b)
    )

    def extracted(anime_id: int) -> set[int]:
        return {e for block in plot_blocks for e in delta_store.active_episodes(anime_id, block)}

    return extracted


def _llm_extracted_blocks(blocks: Sequence[Block], deterministic: bool) -> list[Block]:
    """LLM 추출 대상 블록 — 결정론 산출 블록은 뺀다(같은 체인 이중 append 차단).

    카드 전량을 코드가 만드는 블록은 **작품과 무관하게** 항상 빠진다(시즌 카드): 추출 어휘가 하나도
    없어 부를 콜 자체가 없다. 여기서 빼는 것이 곧 격리율 분모에서도 빼는 것이다 — 산출이 0건인 게
    정상인 블록을 계획 단위로 남기면 매 회차가 「빈손」으로 잡혀 격리로 샌다.

    삽입곡은 조건부다: 결정론 원천(수집한 곡 자산)이 섰을 때만 빠지고, 그때 delta는 수집 단계가
    넣는다.
    """
    kept = [b for b in blocks if not block_is_code_owned(b)]
    if not deterministic:
        return kept
    return [b for b in kept if b is not Block.MUSIC_RELEASES]


class MusicSourceCollectNode:
    """collect 노드 래퍼 — ① 수집에 **곡 자산 → 06 결정론 delta** 단위를 얹는다.

    delta append의 소유 단계가 수집인 이유는 곡 목록이 **수집 데이터**라서다(정본의 「music은 수집
    데이터 우선·LLM 보조」 지시의 실이행). 노드 자체는 건드리지 않고 러너에 보이는 단위 목록만 이
    루트에서 넓힌다 — `SongLinkingProcessNode`가 가공에 하는 것과 같은 관례다.

    두 채널(위키 카탈로그·수기 등록)이 모두 `anime_song`에 앉으므로 이 단위는 **자산 표만 읽는다** —
    카탈로그 수집 자체는 base 노드의 작품 단위 준비가 이미 마쳤다(프로파일 설정 작품만).

    ⚠️ **verdict는 위임**한다: ① 종료 조건(회차 갭 0 · 빈-plot 비율)에 곡 목록이 없다. 곡 0건은
    블록 선택 가드가 이미 막는 상태(원천 미배선 = 온보딩 거부)라 여기서 다시 차단하면 같은 사실이
    두 층에서 잡 실패를 낸다 — 여기서는 관측 마커로만 드러낸다.
    """

    node_id: str = COLLECT

    def __init__(
        self,
        base: CollectNode,
        *,
        store: InMemoryCollectStore | PostgresCollectStore,
        appender: MusicDeltaAppender,
        music_source: str,
    ) -> None:
        self.base = base  # 진단·테스트가 감싼 노드를 그대로 본다(래핑이 주입을 가리지 않게).
        self._base = base
        self._store = store
        self._appender = appender
        self._music_source = music_source

    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> list[Unit]:
        # 곡 단위는 **뒤에** 둔다 — base.plan이 작품 단위 준비(축·프로파일·카탈로그 수집)를 마친 뒤라야
        # 자산 표가 채워져 있고, 회차 단위 실행 순서와도 어긋나지 않는다.
        units = list(self._base.plan(job, config))
        # 판별식은 추출 제외와 **같은 술어**다 — 결정론 append가 도는 잡과 06을 LLM 추출에서 빼는
        # 잡이 정확히 같아야 한다. 갈리면 어느 한쪽에서 그 블록이 통째로 비거나 두 경로가 같은 체인에
        # 붙는다. 원천 미배선 작품에는 단위 자체를 만들지 않는다(빈 자산 표를 도는 헛단위 0).
        if music_source_active(self._store, job, self._music_source):
            units.append(self._unit(job.anime_id))
        return units

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        if unit.coords.get("kind") != MUSIC_SOURCE_UNIT_KIND:
            return self._base.run(unit, ctx)
        anime_id = int(unit.coords["anime"])
        for reason, subject in self._base.music_markers(anime_id):
            # 프로파일이 설정됐는데 못 읽은 지점 — 조용한 0 금지(조용한 성공 금지). 차단은 하지
            # 않는다(격리-진행).
            ctx.observer.mark(
                MarkerKind.ISOLATION, subject=f"collect:music:{anime_id}:{reason}", detail=subject
            )
        songs = self._store.get_songs(anime_id)
        outcome = self._appender.append(anime_id, songs)
        for owner, dropped in outcome.collisions:
            # 자산 행은 둘인데 06 fold 키가 같아 한 곡만 실린 지점(조용한 소실 금지).
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"collect:music:{anime_id}:fold_key_collision",
                detail=f"{owner} ↔ {dropped}",
            )
        return RunResult(
            output_hash=input_hash({"music": anime_id, "songs": [s.title for s in songs]}),
            detail={
                "songs": len(songs),
                "appended": list(outcome.appended),
                "skipped": list(outcome.skipped),
            },
        )

    def artifact_missing(self, unit: Unit) -> bool:
        """드리프트 판정 — 회차 단위는 base의 답(청크 부재), 곡 단위는 종전대로 `exists`의 부정."""
        if unit.coords.get("kind") != MUSIC_SOURCE_UNIT_KIND:
            return self._base.artifact_missing(unit)
        return not self.exists(unit)

    def exists(self, unit: Unit) -> bool:
        if unit.coords.get("kind") != MUSIC_SOURCE_UNIT_KIND:
            return self._base.exists(unit)
        # 산출물 존재 = **이 자산 집합의 delta가 전부 활성**. append와 같은 산식을 봐야 한다 —
        # 상시 거짓으로 두면 러너가 매 재실행에서 "기록 done·산출물 부재" 드리프트 마커를 낸다
        # (실제로는 멱등 스킵인데 관측 채널이 매 잡 경보를 내는 형태).
        anime_id = int(unit.coords["anime"])
        return self._appender.is_current(anime_id, self._store.get_songs(anime_id))

    def verdict(self, job: JobSpec) -> Verdict:
        return self._base.verdict(job)

    def narrowed_range(self, job: JobSpec) -> RangeNarrowing | None:
        """러너의 구간 좁힘 문의 — base의 답 그대로(실효 범위의 소유자는 base다). 위임하지 않으면
        래핑 하나로 좁힘이 사라져 하류가 건너뛴 회차를 추출한다."""
        return self._base.narrowed_range(job)

    @staticmethod
    def _unit(anime_id: int) -> Unit:
        return Unit(
            node=COLLECT,
            key=unit_key(COLLECT, MUSIC_SOURCE_UNIT_KIND, anime=anime_id),
            coords={"kind": MUSIC_SOURCE_UNIT_KIND, "anime": anime_id},
        )


# ── 삽입곡 링크 배선(FR-19) ────────────────────────────
class SongLinkingProcessNode:
    """process 노드 래퍼 — ④ 가공에 **삽입곡 링크 수집 단위**를 얹는다(소유 단계).

    곡 목록이 삽입곡 delta에서 나오므로 링크 수집의 소유 단계는 가공이다. 노드 자체(4 서브스테이지)는
    건드리지 않고 러너에 보이는 단위 목록만 이 루트에서 넓힌다 — `RematerializingMaterializeNode`가
    물질화에 쓰는 것과 같은 관례다.

    ⚠️ **verdict는 위임**한다: ④ 종료 조건 4종(임베딩 커버리지·KO 이름 커버리지·요약 최신·이름 정책)에
    링크가 없다. 링크 미확보를 격리율에 계상하면 외부 API 사정이 파이프라인 차단 전환을 흔드는데,
    링크는 게시를 막는 자산이 아니라 상시 fallback 검색 URL로 대체되는 자산이다(프로젝션).
    미확보·차단·이월은 전부 관측 마커로만 드러낸다(MON-7).
    """

    node_id: str = PROCESS

    def __init__(self, base: ProcessNode, song: SongLinkDeps) -> None:
        self.base = base  # 진단·테스트가 감싼 노드를 그대로 본다(래핑이 주입을 가리지 않게).
        self._base = base
        self._song = song

    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> list[Unit]:
        if job.job_type is JobType.FACT_APPLY:
            # 사실만 반영 잡은 외부 링크 수집을 돌지 않는다 — 고친 사실의 반영과 무관한 외부 호출이다.
            return list(self._base.plan(job, config))
        return [*self._base.plan(job, config), self._unit(job.anime_id)]

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        if unit.coords.get("kind") != SONG_LINK_UNIT_KIND:
            return self._base.run(unit, ctx)
        anime_id = int(unit.coords["anime"])
        try:
            collect_song_links(anime_id, self._song, ctx)
        except AdapterError as exc:
            # 소스 장애는 링크 수집만 미완으로 남긴다 — 가공 단계를 죽이지 않는다(격리-진행).
            # 쿼터 소진·접근 차단은 수집 내부가 이미 흡수하므로 여기 오는 것은 그 밖의 장애다.
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:song-link:{anime_id}",
                detail=f"링크 수집 소스 장애(비차단): {type(exc).__name__}",
            )
        links = self._song.store.links(anime_id)
        return RunResult(output_hash=input_hash(sorted(str(row.link_id) for row in links)))

    def exists(self, unit: Unit) -> bool:
        if unit.coords.get("kind") != SONG_LINK_UNIT_KIND:
            return self._base.exists(unit)
        return not has_pending_collection(int(unit.coords["anime"]), self._song)

    def verdict(self, job: JobSpec) -> Verdict:
        return self._base.verdict(job)

    @staticmethod
    def _unit(anime_id: int) -> Unit:
        return Unit(
            node=PROCESS,
            key=unit_key(PROCESS, SONG_LINK_UNIT_KIND, anime=anime_id),
            coords={"kind": SONG_LINK_UNIT_KIND, "anime": anime_id},
        )


def build_process_node(
    base: ProcessNode, deps: PipelineDeps, song_link: SongLinkDeps | None
) -> ProcessNode | SongLinkingProcessNode:
    """④ 가공 노드에 곡 축 단위(링크 수집)를 얹는다 — 래퍼 조립의 단일 지점.

    곡 해설 번역 레인은 폐지됐다(해설이 가이드 뷰 계약에서 내려가 번역 산출의 소비처가 없다) —
    곡 축 단위는 링크 수집 하나다. 링크 트랙은 미배선 갈래가 있어(설정·저장소·카탈로그 전부 필요)
    None이면 기반 노드를 그대로 쓴다.
    """
    return SongLinkingProcessNode(base, song_link) if song_link is not None else base


def build_song_link_deps(deps: PipelineDeps, ledger: RematerializeLedger) -> SongLinkDeps | None:
    """링크 트랙 협력자 조립 — 설정·저장소·카탈로그가 **전부** 있을 때만 배선한다.

    하나라도 없으면 `None`(미배선)이다: 쿼터 버킷·재검증 임계·가중치를 코드 기본값으로 대신 돌면
    조용한 정책이 되고(코드 기본값 금지), 카탈로그 없이 도는 수집은 0곡을 성공으로 보고한다. 미배선은 소화기·
    실행 모드 미등록으로 드러난다(소화기 미등록 = `digest_commands`의 관측 마커 경로).
    """
    settings, stores, sources = deps.settings, deps.stores, deps.sources
    if settings.song_link is None or stores.song_link is None or sources.song_catalog is None:
        return None
    return SongLinkDeps(
        store=stores.song_link,
        catalog=sources.song_catalog,
        config=settings.song_link,
        clock=deps.clock,
        youtube=sources.youtube,
        spotify=sources.spotify,
        # 작품 표시명은 수집 산출이라 조립 시점엔 아직 없다 — 값이 아니라 조회를 넘긴다.
        anime_title_of=lambda aid: anime_display_title(stores.collect, aid) or "",
        # 링크 상태 변경 → 그 곡 delta의 06 블록 뷰 재물질화(비-delta 후보 산출 축).
        # 승인 URL ↔ fallback 검색 URL의 교체가 이 경로로만 게시에 반영된다(죽은 링크 잔존 0).
        rematerialize=lambda ref: ledger.record_changed(
            ChangedDelta(
                delta_id=ref.delta_id,
                block=Block.MUSIC_RELEASES.value,
                source_episode=ref.episode,
            )
        ),
    )


@dataclass
class SemanticAdvisor:
    """뷰 산출 **직후** 의미 누수 자문(비차단 기록) — 물질화 노드가 단위마다 부른다.

    **배치 위치 = 뷰 단위 직후**(배치 일괄 아님). 판단 근거: `select_semantic_batch`의 선정 축은
    ① 위험 신호 6종(그 뷰의 산출로 이미 확정) ② 뷰 키의 **결정적 버킷**(전역 표본 통계가 아니라
    키 함수)이라, 뷰를 다 모아 놓고 골라야 할 재료가 없다. 반대로 잡 끝으로 미루면 잡이 중간에
    끊긴 회차의 자문이 통째로 비고, 재개 시 뷰가 이미 존재해 러너 2단 검증이 스킵한다(자문 영구 결손).

    **게시 전/후**: 물질화 산출은 `draft`이고 승격은 publish 소관이다 — 즉 이 자리가 곧 게시 전이다.
    자문은 그래도 게시를 막지 않는다(scored T 없음): 기록·신호일 뿐이고 격리 판정에 들어가지 않는다.

    **실행 조건**은 config가 공급한다(코드 기본값 금지): `semantic_enabled=false`면 콜 0. 켜져 있을 때 콜
    예산은
    **신호 뷰 전수 + clean 뷰 표본**이다 — 재검수 실측(뷰 20건 중 19건 신호)에서는 사실상
    뷰당 1콜에 수렴하므로, 온보딩 대량 잡은 끄고 돌 수 있어야 한다.
    """

    repo: MaterializeRepositoryBridge
    sink: Any  # materialize.ports.SemanticReviewSink(+ reviewed_keys)
    # 자문은 판정 JSON을 파싱하는 소비처라 **structured 경계**를 받는다(산문 채널 없음).
    llm: StructuredExtractionClient
    model: str
    config: MaterializeConfig
    _reviewed: dict[int, set] = field(default_factory=dict)

    def published(self, unit: Unit) -> mat_models.MaterializedView | None:
        """단위 실행 **전** 게시본 — `advise`가 직전 자문을 옮길지 판단하는 재료. 꺼져 있으면 읽지 않는다."""
        if not self.config.semantic_enabled:
            return None
        try:
            return self.repo.get_view(_view_key_of(unit))
        except Exception:
            return None  # 못 읽으면 옮기지 않고 평소대로 자문한다(콜이 늘 뿐 판정은 안 틀린다).

    def advise(
        self,
        unit: Unit,
        ctx: NodeContext,
        *,
        previous: mat_models.MaterializedView | None = None,
    ) -> None:
        if not self.config.semantic_enabled:
            return
        key = _view_key_of(unit)
        if key.block_type == Block.MUSIC_RELEASES.value:
            return  # 카탈로그 값·코드 링크뿐 — 의미 누수를 볼 문장이 없다(뷰층 심판과 같은 근거).
        try:
            view = self.repo.get_view(key)
            if view is None:
                return  # 산출 없음(격리·미실행) — 자문 대상이 없다.
            # 자문 대상 = **게시본**이다. 프로즈 해시만 쓰면 재수리 채택 여부가 바뀌어 게시본이
            # 달라져도(수리본 ↔ 원본) 같은 키로 승계돼, 자문 기록이 지금 게시된 것이 아닌 산출을
            # 설명하게 된다(0061과 같은 축의 방어).
            current = f"{view.prose_input_hash}#r{view.harness_repair_rounds}"
            reviewed = self._reviewed_for(key.anime_id)
            if self._carry_forward(key, previous, view, current, reviewed):
                return
            batch = select_semantic_batch(
                [
                    SemanticCandidate(
                        key=key,
                        signals=RiskSignals(
                            signal_forward_bleed=view.signal_forward_bleed,
                            signal_harness=view.signal_harness,
                            signal_enriched_auto=view.signal_enriched_auto,
                            signal_name_auto=view.signal_name_auto,
                            signal_masking_fallback=view.signal_masking_fallback,
                            signal_isolation=view.signal_isolation,
                        ),
                        prose_hash=current,
                    )
                ],
                clean_sample_rate=self.config.semantic_clean_sample_rate,
                reviewed=reviewed,
            )
            if not batch:
                return  # 직전 자문 승계(프로즈 불변) 또는 clean 표본 밖 — LLM 콜 0.
            marker = (key.anime_id, key.boundary_n, key.lang, key.block_type)
            # 프로즈만 싣는다 — 프로젝션이 심는 작품 표시명·회차명은 TMDB에서 수집한 값이라 AI 입력으로 쓰지
            # 않는다(TMDB 약관, 표시 전용). 승계 키(프로즈 해시)와 같은 범위다.
            reviews = run_semantic(
                batch, {marker: payload_text(prose_body(view.payload))}, llm=self.llm, model=self.model
            )
            self.sink.record(reviews)
            self._reviewed_for(key.anime_id).update(r.review_key() for r in reviews)
        except Exception as exc:
            # 조용히 지나가지 않는다(조용한 성공 금지) — 원문 대신 종류만(원문 비저장).
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"semantic:{unit.key}",
                detail=f"의미 누수 자문 실패({type(exc).__name__}) — 비차단",
            )

    def _carry_forward(
        self,
        key: ViewKey,
        previous: mat_models.MaterializedView | None,
        view: mat_models.MaterializedView,
        current: str,
        reviewed: set,
    ) -> bool:
        """게시본 프로즈가 직전과 같은데 프로즈 해시만 바뀐 판 — 직전 자문을 새 키로 옮긴다.

        자문 입력은 뷰 언어와 게시본 텍스트라(`semantic_user_prompt`) 프로즈가 같으면 직전 자문이 그대로
        유효하다. 해시만 보면 성분 정의·후처리 규칙이 바뀐 라운드에 신호 뷰 전량을 상위 티어로 다시
        부르고, 같은 글에 대한 판정이 표집 잡음으로 뒤집힌 행이 검수 큐에 겹쳐 쌓인다. 대조는 게시본
        전체가 아니라 **프로즈**다(`prose_body`) — 정의가 바뀐 뒤 곡 링크·회차명 같은 데이터만 바뀐 판이
        새 자문을 부르지 않게(데이터 전용 변경은 자문을 다시 부르지 않는다는 보장). 복사가 아니라 옮기는
        이유도 같다 — 옛 키 행이 남으면 같은 판정이 큐에 두 줄로 선다.
        """
        if (
            previous is None
            or not previous.payload
            or prose_body(previous.payload) != prose_body(view.payload)
        ):
            return False
        prior = f"{previous.prose_input_hash}#r{previous.harness_repair_rounds}"
        if prior == current:
            return False  # 해시가 같으면 배치 선정의 평소 승계가 맡는다.
        old = review_key(key, prior, SEMANTIC_VERSION)
        rekey = getattr(self.sink, "rekey", None)
        if old not in reviewed or rekey is None:
            return False
        rekey(key, prior, current, SEMANTIC_VERSION)
        reviewed.discard(old)
        reviewed.add(review_key(key, current, SEMANTIC_VERSION))
        return True

    def _reviewed_for(self, anime_id: int) -> set:
        cached = self._reviewed.get(anime_id)
        if cached is None:
            reader = getattr(self.sink, "reviewed_keys", None)
            cached = set(reader(anime_id)) if reader is not None else set()
            self._reviewed[anime_id] = cached
        return cached


def _view_key_of(unit: Unit) -> ViewKey:
    return mat_models.ViewKey(
        anime_id=unit.coords["anime_id"],
        boundary_n=unit.coords["boundary_n"],
        lang=unit.coords["lang"],
        block_type=unit.coords["block_type"],
    )


def make_harness_slow_loop(
    *, recorder: Any, prompts: HarnessPromptStore
) -> Callable[[NodeContext], str]:
    """느린 루프 **판정** 실행 모드 — 루브릭 무효화 후보·블록별 pass율 급변.

    **구동 주체 판단**: 잡 종료 훅이 아니라 **별도 실행 축**(증분 잡 실행 모드 — 링크 재검증과 같은
    자리)이다. 근거 셋:
      ① 홀드아웃 **재채점 실행 파이프·오염 검사 러너는 소유**다(`harness.slow_loop` 모듈
         문면). 이 자리에 재채점을 넣으면 소유 침범이고, 온디맨드 배치 잡에 상위 추론 티어 대량
         재호출이 붙는다.
      ② 이 모드가 하는 일은 **판정뿐이라 LLM 콜 0**이다 — `quality_review` 행을 읽어 루브릭 해시를
         비교하고 블록별 pass율을 낸다. 잡 경로에 실려도 무게가 없다.
      ③ 회귀 게이트(`RegressionGate` — 홀드아웃 일치율 기준선 대비 롤백)는 **여기서 배선하지
         않는다**: 기준선의 원천이 Eval 홀드아웃 일치율이고 그 산출은 러너다(보고 사항).

    드리프트는 **루브릭 교체 전후**로 잰다: 옛 루브릭 채점(무효화 후보)과 현행 루브릭 채점의 블록별
    pass율 차다. 루브릭이 그대로면 비교 대상이 없어 경보도 없다(없는 기준선을 지어내지 않는다).
    """

    def _run(ctx: NodeContext) -> str:
        records = recorder.records_for(ctx.job.anime_id)
        if not records:
            return "records=0"
        current = {
            "delta": prompts.version("delta", "per_card"),
            "view": prompts.version("view", "whole_view"),
        }
        stale: list = []
        alerts: list = []
        for layer, rubric in current.items():
            layer_rows = [r for r in records if r.layer == layer]
            layer_stale = stale_scorings(layer_rows, rubric)
            stale += layer_stale
            if layer_stale and holdout_rescore_required(layer_stale[0].rubric_hash, rubric):
                ctx.observer.mark(
                    MarkerKind.ISOLATION,
                    subject=f"slow_loop:{layer}",
                    detail=(
                        f"루브릭 변경 — 옛 채점 {len(layer_stale)}건 무효화·홀드아웃 재채점 필요"
                        "(실행 주체 = Eval 러너)"
                    ),
                )
            alerts += detect_drift(
                _pass_rate_by_block(layer_stale),
                _pass_rate_by_block([r for r in layer_rows if r.rubric_hash == rubric]),
            )
        for alert in alerts:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"slow_loop:drift:{alert.block}",
                detail=(
                    f"블록 pass율 급변 {alert.prev_pass_rate:.2f}→{alert.now_pass_rate:.2f}"
                    f"(Δ{alert.delta:+.2f})"
                ),
            )
        return f"records={len(records)} stale={len(stale)} drift={len(alerts)}"

    return _run


def _pass_rate_by_block(records: Sequence[Any]) -> dict[str, float]:
    """블록별 pass 비율(느린 루프 드리프트 입력). 표본 없는 블록은 키 자체가 없다(0으로 위조 금지)."""
    totals: dict[str, list[int]] = {}
    for record in records:
        bucket = totals.setdefault(record.block, [0, 0])
        bucket[0] += 1
        bucket[1] += 1 if record.decision == "pass" else 0
    return {block: passed / total for block, (total, passed) in totals.items() if total}


def make_song_link_revalidation(song: SongLinkDeps) -> Callable[[NodeContext], str]:
    """증분 잡 실행 모드 — due 링크 재검증("매 실행마다 포함", 케이스 35)."""

    def _run(ctx: NodeContext) -> str:
        outcome = revalidate_song_links(ctx.job.anime_id, song, ctx)
        return f"verified={outcome.verified} removed={outcome.removed}"

    return _run


# ── 조립 ─────────────────────────────────────────────────────────────
@dataclass(frozen=True)
class PipelineAssembly:
    """조립 산출 — 러너에 넘기는 레지스트리 + 진단·테스트가 붙잡는 내부 배선."""

    nodes: dict[str, Node]
    digesters: dict[str, CommandDigester]
    ledger: RematerializeLedger
    process_repository: ProcessRepositoryBridge
    view_repository: MaterializeRepositoryBridge
    safety: SafetyUnion
    delta_port: RematerializeTrackingDeltaPort  # 노드·소화기가 실제로 잡는 표면(장부 연동분)
    run_modes: dict[str, Callable[[NodeContext], str]] = field(default_factory=dict)
    song_link: SongLinkDeps | None = None  # 링크 트랙 배선(미배선이면 None — 진단·테스트가 본다)
    # 판정·자문·의심 sink — 진단·테스트가 "정말 쌓였는가"를 여기서 본다(조용한 0 판별).
    quality_recorder: Any = None
    semantic_sink: Any = None
    suspicion_sink: Any = None


def _succession_view_store(deps: PipelineDeps, ledger: RematerializeLedger) -> ViewStore:
    """뷰 저장 슬롯 + 승계 접점 — 계약 표면이 주입됐을 때만 승계가 붙는다.

    직전 상태의 원천이 매체마다 다르다: 프로덕션은 `materialized_view` 한 행이라 저장 슬롯이 곧
    승인 상태의 원천이고, 인메모리 조립은 물질화 dict와 계약 dict가 갈라져 있어 승인·게시 상태가
    계약 쪽에만 있다. 가르는 기준은 **계약 표면이 행 조회를 제공하는가**다: 제공하면 그쪽이 승인
    상태를 들고 있는 것이고(인메모리), 없으면 계약이 저장 슬롯과 같은 행을 보는 것이다(PG).
    슬롯이 승인 상태를 들고 있지 못하는 조합에서 슬롯을 원천으로 삼으면 직전 상태가 항상 draft로
    읽혀 승계가 조용히 0이 된다.
    """
    inner = deps.stores.view if deps.stores.view is not None else InMemoryViewStore()
    surface = deps.stores.contract
    if surface is None:
        return inner
    prior = (
        contract_prior_source(surface, slot=inner)
        if hasattr(surface, "get_view")
        else view_store_prior_source(inner)
    )
    return SuccessionApplyingViewStore(
        inner=inner,
        surface=surface,
        prior=prior,
        causes=ledger.succession_causes,
        clock=deps.clock,
        view_causes=ledger.view_causes_for,
    )


def _view_reason_sink(view_store: Any) -> Any:
    """검수 사유 슬롯 — **뷰 저장 슬롯과 같은 매체**에 세운다.

    PG 뷰 스토어가 주입돼 있으면 같은 DB에 적재한다(어드민 표면이 뷰 행과 조인해 읽는 자리다).
    인메모리 조립이면 잡 수명 수집기다 — None으로 두면 종전처럼 신호만 남고 사유가 사라진다.
    """
    db = getattr(view_store, "db", None)
    if db is None:
        return InMemoryViewReviewReasonSink()
    from pipeline.materialize.store_pg import PostgresViewReviewReasonSink

    return PostgresViewReviewReasonSink(db=db)


def _bleed_evidence_reader(subtitle_store: Any):
    """전방 누출 근거 판독 — 채점 기록(`reliability_score`)의 인용 앵커를 뷰 사유로 옮긴다.

    근거는 **줄 앵커**(미래 회차 번호·줄 번호)다. 자막 원문 문장을 옮기지 않는 것이 채점 기록의
    규율이고 사유 기록도 같은 규율을 상속한다. 심판이 무근거라 지목한 delta 발췌(delta_claim)는
    자막이 아니라 우리 파생문이라 함께 싣는다 — 좌표만 실리던 동안 검수자가 무엇이 걸렸는지 볼 수
    없었다. 인용 검증 실패(`scoring_quality_marker`)는 그대로 실어 「근거가 있다」와 「근거가
    검증되지 않았다」를 가른다.
    """

    def read(anime_id: int, delta_id: str) -> BleedingDelta | None:
        score = subtitle_store.reliability_score(anime_id, delta_id)
        if score is None:
            return None
        return BleedingDelta(
            delta_id=delta_id,
            episode_ordinal=0,  # 회차는 fold가 채운다(채점 기록에는 없다).
            evidence=tuple((e.future_ordinal, e.line, e.delta_claim) for e in score.evidence),
            evidence_valid=not score.scoring_quality_marker,
            # 증거 축소 채점 — 채점 행에 영속만 되던 값을 검수 사유까지 잇는다(다운스트림 0 해소).
            evidence_reduced=score.quarantine_evidence_reduced,
        )

    return read


def _reconcile_node(
    stores: Any,
    process_repository: Any,
    ordinals: Callable[[int], list[int]],
    suspicion_sink: Any,
) -> ReconcileNode:
    """정합 노드 — reveal 산정의 두 근거 축 + 교차 스크립트 연결을 한자리에서 잇는다.

    근거는 자막이 낸 **이름 표면**과 회차 줄거리 원문의 **결정적 표면 스캔**이다. 둘 중 하나만 배선하면
    한쪽 축의 등장 증거가 통째로 사라진다 — 인물 블록이 없는 회차의 줄거리 언급이 도입 회차를 못 내리고,
    대사에서만 불린 이름이 근거를 잃는다. 연결(글로서리 KO 표기)은 두 곳에 함께 실린다: 스캔은 그
    표기로도 원문을 훑고, 하향 판정은 그 표기를 표시명으로 되돌린다.
    """
    surface_links = GlossarySurfaceLinks(process_repository, stores.registry)
    return ReconcileNode(
        registry=stores.registry,
        evidence=CombinedRevealEvidence(
            (
                SubtitleRevealEvidence(stores.subtitle, ordinals),
                SourceProseRevealEvidence(
                    stores.collect, stores.registry, ordinals, surface_links, plot_source=_plot_source(stores)
                ),
            )
        ),
        links=surface_links,
        # 의심 surface 큐 — 프로덕션은 PG 어댑터, 미주입이면 인메모리 수집.
        suspicions=suspicion_sink,
        # 출연 목록(정체 별칭) — 가면↔본명 링크 생산 재료. collect가 DAG상 앞이라 이 시점에
        # 이미 적재돼 있다(이름 표기 공급과 같은 근거).
        cast=lambda job: members_from_rows(stores.collect.get_character_cast(job.anime_id)),
        # 관계도 (주체, 관계 대상) 쌍 — 서로 관계로 이어진 두 엔티티는 같은 출연 인물에 맞아도 다른
        # 사람이다(아버지와 아들이 한 항목에 걸리는 경우). 저장된 키 그대로 넘긴다(정합이 대표로 푼다).
        relations=lambda job: related_pairs(
            (fact.fold_key, fact.payload)
            for _version, fact in iter_active_facts(
                stores.delta, job.anime_id, ordinals(job.anime_id), (Block.CHARACTER_GRAPH,)
            )
        ),
    )


def build_pipeline(deps: PipelineDeps) -> PipelineAssembly:
    """DAG 노드 전량 + 명령 소화기 조립. 실물 LLM·HTTP·PG는 `deps`가 공급하는 seam 뒤에 있다."""
    stores, clients, sources, settings = deps.stores, deps.clients, deps.sources, deps.settings
    block_values = tuple(block.value for block in settings.blocks)

    def ordinals(anime_id: int) -> list[int]:
        return [entry.ordinal for entry in stores.collect.get_axis(anime_id)]

    def seasons(anime_id: int) -> dict[int, int]:
        return {e.ordinal: (e.season or 1) for e in stores.collect.get_axis(anime_id)}

    def lanes(anime_id: int, ordinal: int) -> tuple[Lane, str | None]:
        for entry in stores.collect.get_axis(anime_id):
            if entry.ordinal == ordinal:
                return Lane(entry.classification), entry.filler_arc_id
        return Lane.CANON, None

    # ── 크로스 슬라이스 포트 접속 ──────────────────────────────────
    # 장부는 포트·저장소 접속보다 **먼저** 만든다 — promote 포트와 정책 쓰기가 둘 다 여기에 트리거를
    # 남기고, materialize 래퍼가 그 트리거를 같은 잡 안에서 읽는다(DAG상 ④ process → ⑤ materialize).
    ledger = RematerializeLedger()
    subtitle_axis = CollectSubtitleAxis(stores.collect, plot_source=_plot_source(stores))
    delta_port = RematerializeTrackingDeltaPort(
        ExtractDeltaPort(
            delta_store=stores.delta,
            registry=stores.registry,
            ordinals=ordinals,
            blocks=settings.blocks,
            lanes=lanes,
        ),
        ledger,
    )
    process_repository = ProcessRepositoryBridge(
        tables=stores.process,
        delta_store=stores.delta,
        registry=stores.registry,
        subtitle=stores.subtitle,
        ordinals=ordinals,
        blocks=settings.blocks,
        seasons=seasons,
        # 로스터 진입점은 운영자 등록 문자열이 아니라 **수집된 작품 타이틀에서 유도**한다
        # — collect 저장소를 그대로 잇고, 유도 기록·교정 마커도 같은 접점으로 오간다.
        collect=stores.collect,
        # 이름 노출 정책 **실 변경**(신규 행·reveal_start/표면 변경) → 재물질화 트리거.
        # 멱등 upsert(무변경)는 트리거를 남기지 않는다 — 매 잡 전량 재물질화는 비용 폭발이다.
        # 반경은 전 뷰다: 마스킹 대상 이름은 어느 delta의 프로즈에도 실릴 수 있고, 좁히는 판정이
        # 틀리면 강화된 정책이 닿지 않는 뷰가 남는다(실패 방향이 누출).
        policy_change_sink=lambda previous, row: _record_name_policy_change(
            ledger, previous, row
        ),
        # 요약 **실 변경**(콘텐츠 해시) → 그 요약을 소비하는 뷰만(시즌요약 = k 이후 롤링 체인).
        summary_change_sink=lambda summary: _record_summary_change(ledger, summary),
        # 글로서리 표기 **실 변경**(수기 사전 등재·교정 반영분 포함) → 재물질화 트리거.
        #
        # ⚠️ **이 트리거가 실제로 여는 것은 원어 축뿐이고, 원어 뷰는 글로서리로 해시가 원리적으로
        # 안 움직인다**(브리지가 원어 레인의 한국어 표기를 통째로 비운다) — 후보로 올라와 해시 비교에서
        # 전량 탈락한다. 표기 변경이 한국어 뷰에 닿는 길은 여기가 아니라 번역 노드다: 그 노드는 장부를
        # 안 보고 매 잡 작품 전량을 훑어 입력 해시를 다시 계산하며, 해시의 주입 성분(`_injection_rules`)이
        # 「이 뷰의 원문에 그 표면이 있는가」로 반경을 정확히 잡는다.
        #
        # 그래도 남겨 두는 이유는 원어 축에도 언젠가 글로서리 유래 렌더 입력이 생길 수 있어서다(지금은
        # 없다). 비용은 잡 안 후보 열거 한 벌이다.
        glossary_change_sink=lambda _entry: _record_derived_change(
            ledger, GLOSSARY_CORRECTION, GLOSSARY_DERIVED_CAUSE
        ),
        # 이름 정책 줄거리 축 — 자막 원천 회차는 검사 통과 줄거리 ∪ 위키 글(위키 원천 회차는 종전 그대로).
        plot_source=_plot_source(stores),
    )
    view_store = _succession_view_store(deps, ledger)
    view_repository = MaterializeRepositoryBridge(
        delta_store=stores.delta,
        registry=stores.registry,
        collect=stores.collect,
        process=stores.process,
        subtitle=stores.subtitle,
        ordinals=ordinals,
        blocks=settings.blocks,
        seasons=seasons,
        # 링크 프로젝션 입력(승인 URL·곡 등장 경계). 설정(`song_link`)이 없어도 **이미 승인된 링크는
        # 게시돼야** 하므로 수집 배선(`build_song_link_deps`)과 독립으로 잇는다.
        song_link_store=stores.song_link,
        song_catalog=sources.song_catalog,
        # 뷰 저장 슬롯 — 주입 슬롯(프로덕션 PG)이든 기본 인메모리든 승계 접점을 얹은 채 선다.
        view_store=view_store,
        # 원천 이름 목록 — 이름 정책 줄거리 축과 같은 해석기(자막 원천 회차는 줄거리 ∪ 위키 글).
        plot_source=_plot_source(stores),
    )

    # ── 안전 union·하네스(마커 #3·#5) ─────────────────────────────
    safety = LiveNamePolicyUnion(
        stores.process, forward_vocab=settings.forward_vocab, registry=stores.registry
    )
    harness_prompts = HarnessPromptStore()
    enrich_scorer = build_delta_scorer(
        llm=clients.extraction,
        prompts=harness_prompts,
        model=settings.harness_model,
        safety=safety,
        retry_k=settings.harness_retry_k,
    )
    # 자기완결성 해소 우주는 extract 바인더에 싣지 않는다 — 채점되는 payload는 민팅 전 모델
    # 원산출이라 참조 id가 구조적으로 없어 공진리이고(주입은 채점 뒤), 유닛마다 레지스트리 이름
    # 전량 조회 비용만 든다. 그 검사의 실효 자리는 enrich 후보 카드다(`enrich._score_card`).
    extract_binder = build_extract_harness_binder(
        llm=clients.extraction,
        prompts=harness_prompts,
        model=settings.harness_model,
        safety=safety,
        retry_k=settings.harness_retry_k,
    )
    view_judge = build_view_judge(
        llm=clients.extraction,
        prompts=harness_prompts,
        model=settings.harness_model,
        retry_k=settings.harness_retry_k,
    )

    # ── 판정 영속 ────────────────────────────────────────
    # 어댑터·DDL(0024)은 이미 있었고 없던 것은 **주입**이다. 미주입 슬롯은 인메모리로 세운다 —
    # None으로 두면 종전처럼 판정이 어디에도 남지 않아 "무엇이 지적됐는지"가 트레이스에만 남는다.
    quality_recorder = (
        stores.quality_review
        if stores.quality_review is not None
        else InMemoryQualityReviewRecorder()
    )
    view_quality_sink = ViewQualityReviewSink(
        recorder=quality_recorder,
        rubric_hash=harness_prompts.version("view", "whole_view"),
        clock=deps.clock,
    )
    extract_quality_recorder = ExtractQualityReviewRecorder(
        recorder=quality_recorder,
        delta_store=stores.delta,
        rubric_hash=harness_prompts.version("delta", "per_card"),
    )
    semantic_sink = (
        stores.semantic_review
        if stores.semantic_review is not None
        else InMemorySemanticReviewSink()
    )
    suspicion_sink = stores.suspicion if stores.suspicion is not None else InMemorySuspicionSink()

    # ── 노드 ───────────────────────────────────────────────────────
    subtitle_deps = SubtitleDeps(
        store=stores.subtitle,
        adapter=sources.subtitle,
        axis=subtitle_axis,
        delta_port=delta_port,
        # 원어·한국어 표기를 함께 넘긴다 — 로마자 표시명만으로는 한자·한글 자막 사실에
        # 한 번도 안 맞아 검역 대조와 증거 선별이 함께 죽는다.
        registry=RegistryExistencePort(stores.registry, collect=stores.collect, process=stores.process),
        scorer=enrich_scorer,
        llm=clients.extraction,
        prompts=SubtitlePromptStore(),
        subtitle_config=settings.subtitle,
        # 이름 노출 근거의 결정적 축 — 수집 로스터 표기를 자막에 훑는다. collect가 DAG상 derive보다
        # 앞이라 이 시점에 이름 표기가 이미 적재돼 있다.
        # 결정적 이름 스캔 우주 = 수집 캐릭터 2표기 ∪ 이름 정책 표면·원어 병기(영속분).
        # 로스터 유래 이름(비인물 포함)의 노출 근거가 LLM 파생 단독에서 결정적 스캔으로 넓어진다.
        names=CombinedNameSurfaces(stores.collect, stores.process),
        # 자막 원천 회차 판정 — 보강이 그 회차 delta의 coverage-gap을 건너뛴다(자기 확인 차단).
        subtitle_basis=_subtitle_basis(stores),
        # 자막 원천 회차의 채점 근거·환각 지목 재확인 근거 — 지금 판정에 맞는 활성 줄거리의 검증 통과 문장
        # (추출 입력과 같은 글).
        synopsis_sentences=_synopsis_sentences(stores),
    )
    nodes: dict[str, Node] = {
        **build_subtitle_nodes(subtitle_deps),
        SUBTITLE_SYNOPSIS: _synopsis_node(deps, subtitle_axis, safety),
    }

    collect_node = CollectNode(
        adapters=CollectAdapters(
            fandom=sources.fandom,
            tmdb=sources.tmdb,
            anilist=sources.anilist,
            # 시즌 채움의 파일명 대조 재료 — 시즌 없는 위키에서만 읽는다(목록 조회는 메타데이터뿐).
            subtitle=sources.subtitle,
        ),
        # 출연 목록 실 변경 → 재물질화 트리거(delta 축 없는 렌더 입력 — 글로서리 표기와 같은 규율).
        store=CastChangeTrackingCollectStore(stores.collect, ledger),
        image_store=stores.image,
        settings=_collect_settings(settings.collect, nodes[SUBTITLE_SYNOPSIS]),
        rescale_call_budget=deps.rescale_call_budget,
        # 위키 줄거리 부실 건너뛰기·줄거리 원천 판정의 「이미 추출된 회차」 재료 — 수집 시점의 추출 이력.
        extracted_episodes=_plot_extracted_episodes(stores.delta),
    )
    nodes[COLLECT] = MusicSourceCollectNode(
        collect_node,
        store=stores.collect,
        appender=MusicDeltaAppender(
            # `scope` = 잡 실효 끝 회차. 준비 단계를 거친 collect 노드가 그 값의 유일한
            # 소유자다 — append와 exists가 **같은 상한**을 봐야 재실행이 드리프트 마커를 내지 않는다.
            # 결정론 06 append도 추출과 같은 장부를 탄다 — 곡 목록이 바뀌면 그 회차 이상 경계의
            # 06 뷰가 낡고, 그 반경은 요청 구간과 무관하다.
            delta_store=RematerializeTrackingDeltaStore(stores.delta, ledger),
            ordinals=ordinals,
            lanes=lanes,
            scope=collect_node.effective_end,
        ),
        music_source=settings.music_source,
    )
    nodes[EXTRACT] = ExtractNode(
        client=clients.extraction,
        retries=settings.extraction_retries,
        # 추출 입력·이름 어휘 — 위키 원천 회차는 살균 줄거리 줄(종전 그대로), 자막 원천 회차는 검사 통과
        # 줄거리 문장. 줄거리가 없는 자막 원천 회차는 해석기가 예외를 내고 관문이 그 회차를 격리한다.
        source=_plot_source(stores),
        axis=CollectAxisProvider(stores.collect),
        # 추출 append도 재물질화 장부를 탄다 — 보강 append만 잇던 비대칭을 없앤다.
        delta_store=RematerializeTrackingDeltaStore(stores.delta, ledger),
        registry=stores.registry,
        # 결정론 원천이 선 블록은 LLM 추출 대상에서 뺀다(06은 수집 데이터가 곧 delta다).
        # 잡 스코프로 판정한다: 자산은 작품마다 다르고 조립은 프로세스당 한 번이다.
        selected_blocks=lambda job: _llm_extracted_blocks(
            settings.blocks, music_source_active(stores.collect, job, settings.music_source)
        ),
        harness_binder=extract_binder,
        # 이름·주제어 어휘 검사 — 모델이 짓는 슬롯의 고유명이 (회차 ≤ N) 원문·레지스트리 밖이면
        # 사전지식 유입으로 격리한다(실측: 25화 추론 보드 대상 「The Walls of Paradis」).
        name_grounding=settings.extraction_name_grounding,
        # 전투 최근 사건 목록 창 = fold 자동 종료 창(같은 값 — 목록에서 빠지는 회차에 카드도 닫힌다).
        battle_open_window=settings.materialize.battle_open_window_episodes,
        # 추출층 판정 영속. 계약 필드 2종의 원천은 실물에서 온다 — 논리 키 = delta 체인
        # `<작품>:<회차>:<블록>`, 멱등 축 = 방금 append된 활성 버전의 **내용 해시**. 브리지가 잇는다.
        recorder=extract_quality_recorder,
        # 자막 원천 회차는 자막 줄거리 단계가 만든 서술을 읽어야 한다 — 줄거리가 없는 회차를 빈 입력이나
        # 예고문으로 추출하지 않게 관문이 격리 사유를 낸다(단계가 섰으면 「활성 줄거리 없음」만, 서지 않았으면
        # 자막 원천 회차 전부). 위키 원천 회차는 그대로다.
        source_gate=_extract_source_gate(stores, nodes[SUBTITLE_SYNOPSIS]),
    )
    nodes[RECONCILE] = _reconcile_node(stores, process_repository, ordinals, suspicion_sink)
    process_node = ProcessNode(
        repository=process_repository,
        embedding_client=clients.embedding,
        glossary_llm=clients.glossary_llm,
        summary_llm=clients.summary_llm,
        roster_source=sources.roster,
        # 마커 #2 — 관련도 공용 결정적 모듈 정본 주입. 로컬 프록시 치환 완료(divergence 0).
        relevance=SHARED_RELEVANCE,
        process_config=settings.process,
        # 메타 수기 교정 → delta 축 없는 렌더 입력 변경. **회차 축 교정(회차명)은 회차 반경**
        # (episode-summary × N ≥ 해당 회차 — 규칙표)이고, 작품 축 교정(작품 타이틀)은
        # 뷰를 가리는 축이 없어 전 뷰 sweep으로 떨어진다.
        meta_correction_sink=lambda correction: _record_meta_correction(ledger, correction),
        # 사실만 반영 잡의 요약 조건 — 이번 잡 소화가 회차 요약 체인을 건드렸는가(장부 추출 축이 그 기록).
        fact_summary_needed=lambda anime_id: _touched_block(ledger, anime_id, Block.EPISODE_SUMMARY),
    )
    song_link = build_song_link_deps(deps, ledger)
    nodes[PROCESS] = build_process_node(process_node, deps, song_link)

    # 물질화가 태우는 프롬프트 — **축별로 나눠** 넘긴다. 뷰마다 실제로 태우는 것만 입력 해시에
    # 실려야 프롬프트 한 줄 편집이 전 뷰 재물질화로 번지지 않는다(`RenderPrompts` docstring).
    # 압축 축에 블록 의미 카탈로그가 함께 드는 이유: 압축 콜에 블록 정의가 렌더돼 실리므로 정의를
    # 고치면 카드 문면이 달라지는데, 그 문면은 프롬프트 템플릿 밖(주입값)이라 프롬프트 해시로는
    # 잡히지 않는다. 자문(semantic)은 payload를 안 바꾸므로 여기 없다.
    render_prompts = RenderPrompts(
        localize=LOCALIZE_PROMPT_VERSION,
        compaction=(prompts_process.SUMMARY_COMPACT_CARDS.version, BLOCK_CATALOG_VERSION),
        # 능력 설명 압축 — 능력표 뷰만의 성분(임계 초과 행이 이 프롬프트를 태운다).
        ability_compress=ABILITY_COMPRESS_PROMPT_VERSION,
        # 뷰층 심판 루브릭 — 편집하면 판정이 달라지고 그 판정이 뷰 행(신호·수리 채택)에 남는다.
        # 스토어가 조립 프롬프트 전문 + 퓨샷으로 버전을 내므로 주입 성분 변경까지 잡힌다.
        judge=harness_prompts.version(Layer.VIEW, Mode.WHOLE_VIEW),
    )
    nodes[MATERIALIZE] = _materialize_node(
        deps,
        view_repository=view_repository,
        render_prompts=render_prompts,
        view_judge=view_judge,
        view_quality_sink=view_quality_sink,
        semantic_sink=semantic_sink,
        ledger=ledger,
        blocks=block_values,
    )
    nodes[TRANSLATE] = _translate_node(
        deps,
        view_repository=view_repository,
        render_prompts=render_prompts,
        view_judge=view_judge,
        view_quality_sink=view_quality_sink,
        semantic_sink=semantic_sink,
        blocks=block_values,
        ledger=ledger,
    )

    # ── 명령 소화기 ────────────────────────────────────────────────
    # 자막 4종 + **뷰 4튜플 3종**(블록 재생성·재번역·delta 교정 — 물질화 소유). 뒤쪽 셋은 명시 거부를
    # 예외로 올리므로 여기서 비차단 계약을 입힌다(그 명령만 미소화 잔존 + 거부 종류 마커).
    # 교정판 delta는 추출과 **같은 장부를 타는 저장소**로 append한다 — 활성 버전 변경이 재물질화
    # 트리거·변경 원인(`corrected` = 사람 해소분)으로 함께 기록되는 자리가 그것이다.
    digesters: dict[str, CommandDigester] = {
        **build_subtitle_digesters(subtitle_deps),
        **{
            command_type: nonblocking_digester(digester, command_type)
            for command_type, digester in build_view_command_digesters(
                repo=view_repository,
                ledger=ledger,
                delta_store=RematerializeTrackingDeltaStore(stores.delta, ledger),
                blocks=settings.blocks,
                # 캐시 저장소 미주입 = 조립마다 새 캐시라 재사용 자체가 없다(무효화 0건·재생성이
                # 곧 재번역).
                cache_store=stores.translation,
                localize_model=settings.localize_model,
                localize_prompt_version=LOCALIZE_PROMPT_VERSION,
            ).items()
        },
    }
    # promote 소화는 delta append(설계 미확정 지점에서 명시 실패)를 타므로 bool 계약을 표면에서
    # 복원한다(바깥 래퍼). 트리거 기록은 포트가 append 시점에 남기고(자동/수기 대칭), 안쪽 래퍼는
    # **append를 건너뛴 소화 성공**(재전달 no-op)만 장부에 재확인한다 — 둘 다 남겨도 멱등이다.
    digesters[ENRICH_PROMOTE] = nonblocking_digester(
        track_promoted_delta(digesters[ENRICH_PROMOTE], stores.subtitle, ledger), ENRICH_PROMOTE
    )
    digesters[GLOSSARY_CORRECT] = make_glossary_correct_digester(process_repository, ledger)
    # 게시 판단 2종 — 집행은 쓰기 계약이 마쳤고 여기서는 명령을 닫기만 한다(미등록 = 상시 오보).
    digesters[SOFT_HIDE] = make_publish_decision_digester()
    digesters[SOFT_HIDE_RELEASE] = make_publish_decision_digester()
    # 소스 매핑 확정 — collect 소유 소화기. 증분 잡의 명령 소화는 노드 루프 **앞**이라
    # 확정이 그 잡의 collect 재산출에 실린다(회차 제목이 그 통산에 결합되는 경로).
    digesters[SOURCE_MAPPING_CORRECT] = nonblocking_digester(
        make_source_mapping_correct_digester(stores.collect), SOURCE_MAPPING_CORRECT
    )

    # 링크 명령 2종·실행 모드는 링크 트랙이 배선됐을 때만 등록한다. 소화기 표면의
    # 비차단 계약은 다른 유형과 같다 — 설계 공백에 걸린 실패도 그 명령만 미소화 잔존시킨다.
    run_modes: dict[str, Callable[[NodeContext], str]] = {}
    if song_link is not None:
        digesters[SONG_LINK_CONFIRM] = nonblocking_digester(
            make_song_link_confirm_digester(song_link), SONG_LINK_CONFIRM
        )
        digesters[SONG_LINK_REJECT] = nonblocking_digester(
            make_song_link_reject_digester(song_link), SONG_LINK_REJECT
        )
        run_modes[SONG_LINK_REVALIDATE] = make_song_link_revalidation(song_link)

    # 느린 루프 판정 — 별도 실행 축(증분 잡 실행 모드). LLM 콜 0(행 읽기·해시 비교뿐).
    # 재채점 **실행**은 여기 붙지 않는다(Eval 러너 소유 — 잡 경로에 대량 재호출 금지).
    if hasattr(quality_recorder, "records_for"):
        run_modes[HARNESS_SLOW_LOOP] = make_harness_slow_loop(
            recorder=quality_recorder, prompts=harness_prompts
        )

    # 소화 성공 = 사람 판정이 이 잡의 산출에 실렸다는 사실. 유형별 래퍼를 따로 두지 않고 등록이
    # 끝난 뒤 한 번에 감싼다 — 새 명령 유형이 붙을 때 원인 기록을 빠뜨릴 자리를 없앤다.
    # 등장인물 결정 6종(FDH-355)만 사람 명령 원인으로 감싸지 않는다 — 소화기가 기계 분류 원인을 남겨, 결정이
    # 다시 만든 관계도를 재승인으로 보낸다(`pipeline.identity_commands` 모듈 설명).
    digesters = {
        **{
            command_type: cause_recording_digester(digester, command_type, ledger)
            for command_type, digester in digesters.items()
        },
        **build_identity_digesters(registry=stores.registry, collect=stores.collect, ledger=ledger),
    }

    _assert_dag_complete(nodes)
    return PipelineAssembly(
        nodes=nodes,
        digesters=digesters,
        ledger=ledger,
        process_repository=process_repository,
        view_repository=view_repository,
        safety=safety,
        delta_port=delta_port,
        run_modes=run_modes,
        song_link=song_link,
        quality_recorder=quality_recorder,
        semantic_sink=semantic_sink,
        suspicion_sink=suspicion_sink,
    )


_DAG_NODE_IDS: tuple[str, ...] = (
    COLLECT,
    MAPPING_VALIDATE,
    SUBTITLE_DERIVE,
    SUBTITLE_SYNOPSIS,
    EXTRACT,
    RECONCILE,
    SCORE,
    ENRICH,
    PROCESS,
    MATERIALIZE,
    TRANSLATE,
)


def _plot_source(stores: PipelineStores) -> PlotSourceResolver:
    """회차 줄거리 원천 해석기 — 상태가 없어 소비처마다 만들어도 같은 답을 낸다(저장소 참조뿐)."""
    return PlotSourceResolver(collect=stores.collect, synopsis=stores.synopsis)


def _subtitle_basis(stores: PipelineStores) -> Callable[[int], frozenset[int]]:
    """작품 → 자막 원천 회차 집합 — 수집 판정 장부를 한 번 읽는다(행이 없는 회차는 위키 원천)."""
    collect = stores.collect
    return lambda anime_id: subtitle_ordinals(collect.plot_basis(anime_id))


def _synopsis_sentences(stores: PipelineStores) -> Callable[[int, int], tuple[str, ...] | None]:
    """(작품, 회차) → 검증 통과 줄거리 문장 — 위키 원천 회차·줄거리 없는 회차는 None(해석기와 같은 판정)."""
    resolver = _plot_source(stores)

    def read(anime_id: int, episode_ordinal: int) -> tuple[str, ...] | None:
        record = resolver.current_synopsis(anime_id, episode_ordinal)
        return None if record is None else record.accepted_texts

    return read


def synopsis_stage_ready(deps: PipelineDeps) -> bool:
    """자막 줄거리 단계를 세울 재료가 다 있는가 — 줄거리 저장소·운영 절·두 모델 배정(줄거리·문장 검증).

    하나라도 없으면 단계를 세우지 않는다(코드 기본값으로 대신 돌지 않는다). 자막 사용 작품은 프로덕션 조립이
    이 재료를 먼저 요구하므로(`pipeline.production`) 여기서 빠지는 것은 자막 사용이 꺼진 작품의 조립이다.
    """
    models = dict(deps.settings.model_identity)
    return (
        deps.stores.synopsis is not None
        and deps.settings.synopsis is not None
        and all(models.get(role) for role in SYNOPSIS_MODEL_ROLES)
    )


def _synopsis_node(
    deps: PipelineDeps, axis: CollectSubtitleAxis, safety: LiveNamePolicyUnion
) -> SubtitleSynopsisNode | InactiveSynopsisNode:
    """자막 줄거리 노드 — 재료가 다 있으면 실 노드, 아니면 단위 0인 자리."""
    if not synopsis_stage_ready(deps):
        return InactiveSynopsisNode()
    stores, sources = deps.stores, deps.sources
    assert stores.synopsis is not None and deps.settings.synopsis is not None  # synopsis_stage_ready
    return SubtitleSynopsisNode(
        store=stores.synopsis,
        plot_basis=stores.collect,
        adapter=sources.subtitle,
        axis=axis,
        # 이름표 재료 — 출연 목록(수집), 레지스트리 이름의 N화 기준 공개(이름 정책 중앙 union과 같은 판정),
        # 묘사 충돌 검사용 정책 표면, 미래 어휘.
        names=SynopsisNameSources(
            collect=stores.collect, registry=stores.registry, process=stores.process, safety=safety
        ),
        llm=deps.clients.extraction,
        prompts=SynopsisPromptStore(),
        config=deps.settings.synopsis,
    )


def _extract_source_gate(
    stores: PipelineStores, synopsis: Node
) -> SynopsisSourceGate | PlotBasisSourceGate:
    """추출 원천 관문 — 줄거리 단계가 섰으면 활성 줄거리 없는 자막 원천 회차만, 아니면 자막 원천 회차 전부."""
    if isinstance(synopsis, SubtitleSynopsisNode):
        return SynopsisSourceGate(_plot_source(stores))
    return PlotBasisSourceGate(stores.collect)


def _collect_settings(base: CollectSettings, synopsis: Node) -> CollectSettings:
    """줄거리 단계에 맞춘 수집 설정 — 단계가 섰으면 「범위에 자막 원천 회차가 있으면 잡을 세운다」를 푼다.

    단계가 서면 그 회차의 실패는 줄거리·추출 격리(격리율 집행)가 맡는다. 서지 않은 조립은 종전대로 수집이
    세운다 — 줄거리 없이 추출이 격리만 쌓고 잡이 계속 가는 반쪽 산출을 막는다.
    """
    if isinstance(synopsis, SubtitleSynopsisNode):
        return replace(base, subtitle_synopsis_stage=True)
    return base


def _assert_dag_complete(nodes: Mapping[str, Node]) -> None:
    """DAG 노드 전량 조립 확인 — 결손은 러너가 KeyError로 죽기 전에 명시 실패(조용한 성공 금지)."""
    missing = [node_id for node_id in _DAG_NODE_IDS if node_id not in nodes]
    if missing:
        msg = f"DAG 노드 결손: {missing}(dag.DAG 전량 조립 필수 — orchestration.dag)"
        raise AssemblyIncomplete(msg)
    extra = sorted(set(nodes) - set(_DAG_NODE_IDS))
    if extra:
        msg = f"DAG 밖 노드 등재: {extra}(러너는 dag.topological_order()만 실행)"
        raise AssemblyIncomplete(msg)


# ── 프로덕션 provider seam ────────────────────────────────────────────
_PROVIDER: Callable[[Mapping[str, str]], PipelineDeps] | None = None


def register_production_provider(provider: Callable[[Mapping[str, str]], PipelineDeps]) -> None:
    """실 어댑터 기반 `PipelineDeps` 공급자를 등록한다(Phase B — 실 LLM·HTTP·PG 배선 지점).

    재등록은 캐시된 조립을 무효화한다(옛 provider로 만든 저장소를 계속 보지 않게).
    """
    global _PROVIDER, _ASSEMBLY  # noqa: PLW0603 - 모듈 레벨 seam(프로세스당 1회 등록)
    _PROVIDER = provider
    _ASSEMBLY = None


def production_deps(env: Mapping[str, str] | None = None) -> PipelineDeps:
    """등록된 provider로 프로덕션 의존을 만든다. 미등록이면 명시 실패(빈 위장 금지)."""
    if _PROVIDER is None:
        msg = (
            "프로덕션 provider 미등록 — 실 LLM 클라이언트"
            "(llm.client_extract.StructuredExtractionClient)·실 소스 트랜스포트"
            "(adapters.base.Transport)·PG 저장 어댑터가 아직 없다(Phase B). 조립 구조·계약 정합은 "
            "`pipeline.assembly.build_pipeline(deps)`로 검증한다."
        )
        raise AssemblyIncomplete(msg)
    return _PROVIDER(env if env is not None else os.environ)


_ASSEMBLY: PipelineAssembly | None = None


def production_assembly() -> PipelineAssembly:
    """프로세스당 **단일** 프로덕션 조립(지연·캐시).

    ⚠️ 반드시 하나여야 한다: `NODE_REGISTRY`와 `DIGESTERS`가 각자 조립하면 노드와 소화기가 **다른
    저장소·다른 재물질화 장부**를 보게 되고, 소화기가 남긴 트리거를 materialize가 영영 못 읽는다
    (마커 #10 무효화 + 소화 산출물이 노드에 안 보이는 무증상 파손 — 적대 검토 confirmed).
    """
    global _ASSEMBLY  # noqa: PLW0603 - 프로세스당 1회 조립 캐시(seam)
    if _ASSEMBLY is None:
        _ASSEMBLY = build_pipeline(production_deps())
    return _ASSEMBLY


class _LazyRegistry(MappingABC):
    """지연 조립 매핑 — import는 항상 성공하고, **접근 시점**에 프로덕션 조립을 수행한다.

    `evalset.binding`이 `EVAL_SCORERS`만 쓰려고 이 모듈을 import해도 노드가 조립되지 않는다(그 경로에
    실 LLM·트랜스포트가 필요 없다). `orchestration.cli`는 이 객체를 그대로 러너에 넘기고, 첫 접근에서
    provider 미등록이면 `AssemblyIncomplete`로 끊긴다. 두 레지스트리는 **같은** 조립을 공유한다.
    """

    def __init__(self, attribute: str) -> None:
        self._attribute = attribute

    def _mapping(self) -> Mapping[str, Any]:
        return getattr(production_assembly(), self._attribute)

    def __getitem__(self, key: str) -> Any:
        return self._mapping()[key]

    def __iter__(self) -> Iterator[str]:
        return iter(self._mapping())

    def __len__(self) -> int:
        return len(self._mapping())

    def __repr__(self) -> str:
        """진단 표기 — **조립 없이** 현 상태만 읽는다(repr이 프로덕션 조립을 유발하면 안 된다).

        해소 여부의 실 상태는 모듈 캐시(`_ASSEMBLY`)다 — 인스턴스에는 상태가 없다(두 레지스트리가
        같은 조립을 공유하는 것이 계약). 존재하지 않는 인스턴스 속성을 보면 진단 표기 자체가
        `AttributeError`로 터진다(적대 검토 confirmed).
        """
        state = "resolved" if _ASSEMBLY is not None else "deferred"
        return f"<LazyRegistry {self._attribute} ({state})>"


# `orchestration.cli._assemble_nodes`가 이름으로 import하는 계약 표면.
NODE_REGISTRY: Mapping[str, Any] = _LazyRegistry("nodes")
DIGESTERS: Mapping[str, Any] = _LazyRegistry("digesters")
# 증분 잡 실행 모드 레지스트리(due 링크 재검증 — 러너가 소화기와 같은 방식으로 디스패치).
RUN_MODES: Mapping[str, Any] = _LazyRegistry("run_modes")

# `evalset.binding.production_registry`가 이름으로 import하는 계약 표면(`bind_into(registry)`).
EVAL_SCORERS = ScorerBindings()
