"""프로덕션 provider — env·잡 설정 → 실 어댑터·실 클라이언트·저장소 조립(Phase B 배선 지점).

`pipeline.assembly.register_production_provider`가 예약한 자리의 실물이다. `build_pipeline(deps)`가
**구조**를 만든다면 여기는 **실물**을 만든다: 실 HTTP 트랜스포트, 실 Gemini 클라이언트, S3 스토어,
Langfuse export.

규율:
  - **부분 등록 위장 금지(조용한 성공 금지)**: 필수 재료(작품 id·config·블록 선택·LLM 좌표·Fandom 진입점·자막
  키)가
    하나라도 없으면 `AssemblyIncomplete`다. 빈 어댑터·페이크로 대신 돌지 않는다.
  - **선택 자산은 명시적으로 선택**: 이미지 버킷·Langfuse·링크 소스는 없으면 그 트랙만 미배선이고,
    미배선 사실이 조립 결과(`ProductionHandles`)에 남는다.
  - **파이프라인 저장소는 스테이징 PG**(`YRIS_GUIDE_GEN_DSN` — 잡 스토어와 같은 논리 DB). 이미지
    바이트만 S3다(DB 비저장). 인메모리 어댑터는 **여기서 쓰이지 않는다**: 프로덕션 조립이
    프로세스 수명 저장소로 돌면 잡이 끝나는 순간 산출이 사라지고, 다음 잡의 재개·증분은 아무것도
    못 본 채 "성공"만 쌓는다(조용한 0). 결정적 스위트·구조 E2E는 그대로 인메모리 기판이다.

작품 축 재료(위키 호스트·외부 식별자)는 **전부 등록 설정에서 읽는다**. 종전에는 유입 컬럼이 없어
환경변수로 손 주입했고, 그래서 실행하는 사람마다 값이 달라도 아무 신호가 없었다 — 이제 등록이
유일한 채널이고 결손은 조립 거부다.

⚠️ **삽입곡 카탈로그 미배선**(assembly 마커 #11 그대로): 06 블록 delta payload의 곡명·아티스트 필드
키가 어느 스펙에도 없다(FE 뷰 계약에도 `title`만 있고 아티스트가 없다). 키를 추측해 바인딩하면 조용히
0곡이 되거나 엉뚱한 값으로 질의한다 — 링크 트랙은 미배선으로 두고, 게시 payload는 계약대로 fallback
검색 URL로 상시 채워진다.
"""

from __future__ import annotations

import re
import tomllib
from collections.abc import Callable
from dataclasses import dataclass, field, replace
from pathlib import Path
from typing import TYPE_CHECKING, Any

from adapters.anilist import SOURCE_ID as IMAGE_SOURCE
from adapters.anilist import AniListAdapter
from adapters.base import resolve_active
from adapters.fandom import FandomAdapter
from adapters.http import DEFAULT_USER_AGENT, HttpSession, RateLimiter
from adapters.http_anilist import MIN_INTERVAL_SECONDS as ANILIST_MIN_INTERVAL
from adapters.http_anilist import AniListTransport
from adapters.http_fandom import FandomTransport
from adapters.http_links import SpotifyTransport, YoutubeTransport
from adapters.http_roster import KoWikipediaHttpFetcher
from adapters.http_tmdb import TmdbTransport
from adapters.subs import SOURCE as SUBS_SOURCE
from adapters.subs import SubsAdapter
from adapters.ko_wikipedia import KoWikipediaRoster
from adapters.spotify import SpotifyAdapter
from adapters.tmdb import TmdbAdapter
from adapters.youtube import YoutubeAdapter
from contracts.store_pg import PostgresContractStore
from harness.quality_review import PostgresQualityReviewRecorder
from harness.scoring import HybridScorer
from llm.anthropic import AnthropicClient, AnthropicEndpoint
from llm.config import LlmClientConfig, load_llm_config
from llm.gemini import GeminiClient, GeminiEmbeddingClient, GeminiEndpoint
from llm.observation import CollectingLlmObserver, FanoutLlmObserver
from llm.openai import OpenAiClient, OpenAiEmbeddingClient, OpenAiEndpoint
from llm.prompts_harness import HarnessPromptStore
from llm.routing import RoutedLlmClient
from llm.transport import HttpLlmTransport, LlmCallBudget
from observability.langfuse import LangfuseExporter, config_from_env
from observability.trace import current_run_trace
from orchestration.config import REFUSAL_FALLBACK_ROLE, build_snapshot
from orchestration.store import OnboardingConfig
from registry.store_pg import PostgresRegistryStore

from pipeline.assembly import (
    AssemblyIncomplete,
    PipelineClients,
    PipelineDeps,
    PipelineSettings,
    PipelineSources,
    PipelineStores,
    register_production_provider,
)
from pipeline.collect.assets import LocalImageStore
from pipeline.collect.image_store_s3 import S3ImageStore
from pipeline.collect.settings import CollectSettings
from pipeline.collect.store_pg import PostgresCollectStore
from pipeline.extract.store_pg import PostgresDeltaStore
from pipeline.extract.vocab import Block, is_valid_block
from pipeline.materialize.config import load_materialize_config
from pipeline.materialize.store_pg import (
    PostgresSemanticReviewSink,
    PostgresTranslationCacheStore,
    PostgresViewStore,
)
from pipeline.process.config import load_process_config
from pipeline.process.llm_bindings import PromptedGlossaryLlm, PromptedSummaryLlm
from pipeline.process.song_config import load_song_link_config
from pipeline.process.song_store_pg import PostgresSongLinkStore
from pipeline.process.store_pg import PostgresProcessTables
from pipeline.reconcile.store_pg import PostgresSuspicionSink
from pipeline.store_bridge import CollectSubtitleAxis, DeltaSongCatalog
from pipeline.store_pg_base import PgDatabase
from pipeline.subtitle.config import load_subtitle_config
from pipeline.subtitle.store_pg import PostgresSubtitleStore
from pipeline.subtitle.synopsis.config import build_synopsis_config, missing_synopsis_assignment
from pipeline.subtitle.synopsis.store_pg import PostgresSynopsisStore

if TYPE_CHECKING:
    from collections.abc import Mapping

    from llm.observation import LlmObserver

    from pipeline.process.ports import EmbeddingClient
    from pipeline.rescan_cli import RescanDeps, ResetDeps
    from pipeline.synopsis_cli import RetractDeps

# ── env 키(계약 표면) ────────────────────────────────────────────────
# 작품 축 — RunTask 파라미터의 env 폴백과 **같은 이름**을 쓴다(orchestration.params). 조립 seam이
# env만 받는데 온보딩 유래 설정은 작품별이라, 새 채널을 만들지 않고 계약이 이미 아는 이름을 쓴다.
ENV_ANIME_ID = "YRIS_ANIME_ID"
EPISODE_RANGE_ENV = "YRIS_EPISODE_RANGE"
# 잡 콜 상한 하한선(운영 재정의) — 새 회차 없이 규칙·병합 변경만 반영하는 잡(완결작 전면 재계산)은
# 요청 회차가 0이라 기본 예산에 멈춘다. 회차 구간을 넓혀 예산을 올리면 매핑 검증·수집 준비까지 전
# 회차로 다시 돈다(차단 단계·외부 호출). 그래서 예산만 따로 올리는 채널을 둔다 — 산식 값보다 클 때만
# 쓴다(낮추는 채널이 아니다).
CALL_BUDGET_ENV = "YRIS_CALL_BUDGET"
ENV_DSN = "YRIS_GUIDE_GEN_DSN"
ENV_CONFIG = "YRIS_PIPELINE_CONFIG"
ENV_PROFILE = "YRIS_PIPELINE_PROFILE"

# 자격 증명·선택 자산.
ENV_GOOGLE_KEY = "GOOGLE_API_KEY"
ENV_OPENAI_KEY = "OPENAI_API_KEY"
ENV_ANTHROPIC_KEY = "ANTHROPIC_API_KEY"
ENV_TMDB_KEY = "TMDB_API_KEY"
ENV_SUBS_KEY = "SUBS_API_KEY"
ENV_YOUTUBE_KEY = "YOUTUBE_API_KEY"
ENV_SPOTIFY_ID = "SPOTIFY_CLIENT_ID"
ENV_SPOTIFY_SECRET = "SPOTIFY_CLIENT_SECRET"
ENV_IMAGE_BUCKET = "YRIS_IMAGE_BUCKET"
ENV_IMAGE_PREFIX = "YRIS_IMAGE_PREFIX"

DEFAULT_CONFIG_PATH = "config/pipeline.toml"
DEFAULT_PROFILE = "default"

# HTTP 세션 기본 — 소스는 LLM보다 빠르게 실패해야 한다(런 전체를 붙잡지 않게).
SOURCE_TIMEOUT_SECONDS = 30.0
SOURCE_MAX_RETRIES = 3
SOURCE_RETRY_BASE_SECONDS = 0.5


@dataclass
class ProductionHandles:
    """조립 산출의 진단 표면 — 실측(콜·토큰·이미지 적재)과 미배선 사실이 여기 남는다.

    프로세스당 1건이다(`pipeline.assembly.production_assembly`가 조립을 캐시한다). `unwired`는
    잡 시작 시 경보 마커로 나간다(`orchestration.lifecycle._mark_unwired_axes` — 이 잡이 무엇
    없이 도는지). 나머지 실측 축은 스모크 러너류 진단 스크립트가 런 종료 후 읽는 자리다.
    """

    deps: PipelineDeps
    llm_calls: CollectingLlmObserver
    llm_budget: LlmCallBudget
    langfuse: LangfuseExporter | None
    image_store: Any
    sessions: dict[str, HttpSession] = field(default_factory=dict)
    unwired: tuple[str, ...] = ()

    def source_calls(self) -> dict[str, int]:
        return {name: session.calls for name, session in self.sessions.items()}


HANDLES: ProductionHandles | None = None


def install_production_provider() -> None:
    """`pipeline.assembly`에 프로덕션 provider를 등록한다(프로세스당 1회).

    등록만 하고 조립하지 않는다 — 조립은 레지스트리 첫 접근(지연)에서 일어난다.
    """
    register_production_provider(build_production_deps)


def _llm_clients(
    env: Mapping[str, str],
    snapshot: Any,
    llm_config: Any,
    budget: LlmCallBudget,
    llm_observer: LlmObserver,
) -> tuple[RoutedLlmClient, EmbeddingClient]:
    """배정표대로 provider 클라이언트를 세우고 모델별 라우팅을 만든다.

    **콜 예산은 provider를 가로질러 하나다**: 상한이 묻는 것은 "이 런이 얼마를 태웠나"이지 "어느
    provider에서"가 아니다. 카운터를 provider마다 두면 둘 다 상한 아래인데 합계는 두 배인 상태가
    조용히 성립한다.

    쓰이지 않는 provider의 자격 증명은 요구하지 않는다 — 배정표에 없는 provider를 세우려고
    조립이 거부되면, 안 쓰는 키 때문에 실행이 막힌다.
    """
    providers = dict(snapshot.providers)
    role_by_model = {model: role for role, model in snapshot.models.items()}
    client_by_model: dict[str, Any] = {}
    sinks: list[tuple[str, Any]] = []

    if "google" in providers.values():
        transport = HttpLlmTransport(
            # 프로젝트는 경로에 실리지 않는다(키가 곧 프로젝트) — `GOOGLE_CLOUD_PROJECT`는 더 이상 읽지
            # 않는다. 키 재발급이 태스크 환경변수 변경을 끌고 오지 않게 하는 자리다.
            endpoint=GeminiEndpoint(api_key=_require(env, ENV_GOOGLE_KEY)),
            config=llm_config,
            budget=budget,
            # 시도 축 관측 — 재시도·타임아웃처럼 청구는 나갈 수 있는데 산출이 없는 구간이 무기록으로
            # 남지 않게. 콜 축(아래 클라이언트)과 같은 sink로 흘린다.
            observer=llm_observer,
            # 워커 여럿이 이 전송 하나를 공유하므로 여기 간격이 곧 실질 분당 한도다.
            min_interval_seconds=llm_config.min_interval_seconds,
        )
        client = GeminiClient(
            transport=transport,
            observer=llm_observer,
            role_by_model=role_by_model,
            # 사고 강도 조회는 잡 설정이 소유한다 — 클라이언트가 표를 들지 않는다(프로파일 교체가
            # 코드 변경 없이 먹어야 하는 자리다).
            thinking_for=llm_config.thinking_for,
        )
        google_transport = transport
        sinks += [("gemini 전송(시도 실패 축)", transport), ("gemini 클라이언트(콜 축)", client)]
        for role, provider in providers.items():
            if provider == "google":
                client_by_model[snapshot.models[role]] = client
    else:
        google_transport = None

    if "openai" in providers.values():
        transport = HttpLlmTransport(
            endpoint=OpenAiEndpoint(api_key=_require(env, ENV_OPENAI_KEY)),
            config=llm_config,
            budget=budget,
            observer=llm_observer,
            min_interval_seconds=llm_config.min_interval_seconds,
        )
        client = OpenAiClient(
            transport=transport,
            observer=llm_observer,
            role_by_model=role_by_model,
            thinking_for=llm_config.thinking_for,
        )
        openai_transport = transport
        sinks += [("openai 전송(시도 실패 축)", transport), ("openai 클라이언트(콜 축)", client)]
        for role, provider in providers.items():
            if provider == "openai":
                client_by_model[snapshot.models[role]] = client
    else:
        openai_transport = None

    if "anthropic" in providers.values():
        # 이 provider는 응답 길이 상한을 요청마다 요구한다 — 설정이 비면 코드 값으로 채우지 않고 거부한다.
        if llm_config.max_output_tokens is None:
            raise AssemblyIncomplete(
                "anthropic provider 배정에 llm.max_output_tokens 결손 — 응답 길이 상한(사고 포함)은 "
                "이 provider의 필수 요청 값이다(코드 기본값 금지)"
            )
        transport = HttpLlmTransport(
            endpoint=AnthropicEndpoint(api_key=_require(env, ENV_ANTHROPIC_KEY)),
            config=llm_config,
            budget=budget,
            observer=llm_observer,
            min_interval_seconds=llm_config.min_interval_seconds,
        )
        client = AnthropicClient(
            transport=transport,
            max_tokens=llm_config.max_output_tokens,
            observer=llm_observer,
            role_by_model=role_by_model,
            thinking_for=llm_config.thinking_for,
        )
        sinks += [
            ("anthropic 전송(시도 실패 축)", transport),
            ("anthropic 클라이언트(콜 축)", client),
        ]
        for role, provider in providers.items():
            if provider == "anthropic":
                client_by_model[snapshot.models[role]] = client

    # 임베딩 경계는 두 provider가 구현한다. 배정된 provider의 전송이 안 서 있으면 **거부**한다 —
    # 그대로 두면 배정을 바꿨는데 호출은 다른 곳으로 나가는, 설정과 실행이 어긋난 상태가 조용히
    # 성립한다. 배정 밖 값도 같은 자리에서 끊는다(코드 기본값 금지).
    embedding_provider = providers["embedding"]
    if embedding_provider == "google" and google_transport is not None:
        embedding = GeminiEmbeddingClient(transport=google_transport, observer=llm_observer)
    elif embedding_provider == "openai" and openai_transport is not None:
        embedding = OpenAiEmbeddingClient(transport=openai_transport, observer=llm_observer)
    else:
        raise AssemblyIncomplete(
            f"임베딩 provider 미구현: {embedding_provider!r} — 이 경계는 google·openai만 있다"
        )
    _require_observation_sinks(*sinks, ("임베딩 클라이언트(콜 축)", embedding))
    # 거절 대체 — 만드는 모델의 거절 콜만 배정된 대체 모델로 한 번 더 보낸다(배정이 없으면 대체 없음).
    fallback = snapshot.models.get(REFUSAL_FALLBACK_ROLE)
    refusal_fallback = {snapshot.models["generation"]: fallback} if fallback else {}
    return RoutedLlmClient(client_by_model=client_by_model, refusal_fallback=refusal_fallback), embedding



def _requested_episode_count(env: Mapping[str, str]) -> int:
    """이 런이 요청한 회차 수 — 예산 산정의 축. 미지정·해석 불가는 0(기본 예산만 쓴다).

    범위 문자열은 라이프사이클이 이미 검증한 형태(`A-B`·`A`)라 여기서는 형식 오류를 다시 판정하지
    않는다 — 못 읽으면 0으로 두고, 기본 예산이 모자라면 그때 명시 실패로 끊긴다(조용한 과금 금지).
    """
    raw = (env.get(EPISODE_RANGE_ENV) or "").strip()
    if not raw:
        return 0
    head, _, tail = raw.partition("-")
    try:
        start = int(head)
        end = int(tail) if tail else start
    except ValueError:
        return 0
    return max(0, end - start + 1)


def _call_budget_for(env: Mapping[str, str], llm_config: LlmClientConfig) -> int:
    """런 콜 상한 = 기본 + 회차당 계수 × 요청 회차 수.

    고정 상한은 회차 수가 늘면 같은 자리에서 다시 막힌다(실측: 25화 완주에 9,227콜이 필요한데
    고정 3,000에서 끊겼다). 기본값이 따로 있는 이유는 작품 단위 비용(글로서리·이름 정책·시즌
    요약·매핑 검증)이 회차 수에 덜 민감하기 때문이다 — 순수 비례로 두면 소규모 요청에서 그 몫이
    모자란다.
    """
    computed = llm_config.call_budget + llm_config.call_budget_per_episode * _requested_episode_count(
        env
    )
    raw = (env.get(CALL_BUDGET_ENV) or "").strip()
    try:
        override = int(raw) if raw else 0
    except ValueError:
        override = 0  # 잘못된 값은 무시한다(산식 값 — 조용히 낮아지는 방향은 없다).
    return max(computed, override)


def _call_budget_rescaler(
    budget: LlmCallBudget, llm_config: LlmClientConfig
) -> Callable[[int], None]:
    """collect 실효 회차 수 → 콜 상한 단조 상향(기본 + 회차당 계수 × 실효 수).

    조립 시점 산정은 요청 구간(env)만 알아서, 범위 미지정·열린 끝 발주는 기본 예산에 멈춘다 —
    전체 회차 수는 빈 DB에선 collect가 축을 확정해야만 알 수 있다(등록 설정에는 회차 수가 없다).
    그래서 같은 산식을 실효 수로 다시 계산해 올린다. 요청 구간이 방영분보다 넓었으면 실측이 더
    작은데, 그때는 `raise_to`가 감소를 무시한다(조립 시점 산정 유지 — fail-safe).
    """

    def rescale(effective_episode_count: int) -> None:
        budget.raise_to(
            llm_config.call_budget
            + llm_config.call_budget_per_episode * effective_episode_count
        )

    return rescale

def build_production_deps(env: Mapping[str, str]) -> PipelineDeps:
    """env + 잡 설정 → `PipelineDeps`. 필수 재료 결손은 `AssemblyIncomplete`(빈 위장 금지)."""
    global HANDLES  # noqa: PLW0603 - 프로세스당 1회 조립의 진단 핸들(assembly 캐시와 같은 수명)

    anime_id = _require_int(env, ENV_ANIME_ID)
    config_path = env.get(ENV_CONFIG, DEFAULT_CONFIG_PATH)
    profile = env.get(ENV_PROFILE, DEFAULT_PROFILE)
    doc = _load_config_doc(config_path)

    snapshot = build_snapshot(doc, profile)
    llm_config = load_llm_config(doc, profile)
    onboarding = _onboarding(env, anime_id)
    blocks = _blocks_for(onboarding)
    # 자막 줄거리 설정 — 절이 없으면 None. 자막 사용 작품은 두 모델 배정과 절이 다 있어야 조립한다:
    # 없는 채 돌면 자막 원천 회차마다 줄거리 없이 격리만 쌓인다. 설정 결손은 런 중간이 아니라 클라이언트를
    # 세우기 전에 끊는다. 자막 사용이 꺼진 작품은 절·배정이 없어도 종전대로 조립한다.
    synopsis_config = build_synopsis_config(doc, profile)
    if onboarding.use_subtitle:
        missing = missing_synopsis_assignment(snapshot.models, synopsis_config)
        if missing:
            raise AssemblyIncomplete(f"자막 사용 작품인데 자막 줄거리 설정 결손: {missing}")

    unwired: list[str] = []
    llm_observer, collecting, langfuse = _observers(env, unwired)
    budget = LlmCallBudget(budget=_call_budget_for(env, llm_config))
    llm, embedding = _llm_clients(env, snapshot, llm_config, budget, llm_observer)

    sessions: dict[str, HttpSession] = {}
    database = PgDatabase(dsn=_require(env, ENV_DSN))
    # 자막 파생은 회차 사실을 근거 축 열과 함께 적재한다 — 열이 없는 DB에서 돌면 모델을 부른 뒤 적재에서
    # 깨져 회차가 격리되고, 다음 잡이 같은 호출을 다시 산다. 운영은 잡 시작 때 마이그레이션 자가 적용이
    # 먼저 돌아 여기를 통과한다(자가 적용을 끈 DB만 걸린다).
    _require_subtitle_schema(database)
    if onboarding.use_subtitle:
        _require_synopsis_schema(database)
    collect_store = PostgresCollectStore(database)
    delta_store = PostgresDeltaStore(database)
    # 링크 운영 파라미터는 **어댑터 조립보다 먼저** 로드한다 — YouTube search 쿼터 버킷이 설정
    # 주입값이라(코드 기본값 금지) 어댑터 생성 시점에 이미 있어야 한다.
    song_link_config = load_song_link_config(doc, profile)
    # process 운영 파라미터도 **클라이언트 조립보다 먼저** — 시즌 요약 길이 상한이 프롬프트 렌더
    # 값이라(코드 기본값 금지) `PromptedSummaryLlm` 생성 시점에 이미 있어야 한다.
    process_config = load_process_config(doc, profile)
    sources, image_store = _sources(
        env,
        anime_id,
        onboarding,
        collect_store,
        sessions,
        unwired,
        song_link_config.youtube_search_call_budget,
    )
    # 삽입곡 카탈로그 = **활성 06 delta**(곡 목록 원천 2채널이 결정론 경로로 낸 delta).
    # 종전에는 "06 payload 곡명·아티스트 키 미정"이라 미배선이었고 그래서 링크 트랙이 서지 못했다 —
    # 이제 payload 형태가 결정론 경로로 고정돼(곡당 1항목·`title`/`artist`) 카탈로그가 성립한다.
    sources = replace(
        sources,
        song_catalog=DeltaSongCatalog(
            delta_store=delta_store,
            ordinals=lambda aid: [e.ordinal for e in collect_store.get_axis(aid)],
        ),
    )

    stores = PipelineStores(
        collect=collect_store,
        delta=delta_store,
        registry=PostgresRegistryStore(database),
        subtitle=PostgresSubtitleStore(database),
        process=PostgresProcessTables(database),
        image=image_store,  # 이미지 **바이트**만 S3 — 메타 행은 collect 스토어에 있다.
        song_link=PostgresSongLinkStore(database),
        translation=PostgresTranslationCacheStore(database),  # — 잡을 넘는 번역 재사용.
        # 뷰 영속 — 잡을 넘어 남아야 어드민 검수·게시 승격이 읽을 것이 있다(인메모리 슬롯이면
        # 잡 종료와 함께 산출이 사라지고, 다음 잡은 매번 전량 재물질화한다).
        view=PostgresViewStore(database),
        # 하네스 판정 영속(DDL 0024). 커넥션은 **공유 홀더**를 쓴다: 판정 기록은
        # (회차×블록)·뷰마다 한 번이라 기록마다 접속을 새로 열면 잡 하나가 수천 세션을 여닫는다.
        quality_review=PostgresQualityReviewRecorder(connection=database.connection),
        # 의미 누수 자문 영속(DDL 0053). 비차단 기록이라 실패해도 게시를 막지 않는다.
        semantic_review=PostgresSemanticReviewSink(database),
        # 정합 의심 surface 큐(DDL 0054). 인메모리면 가드 신호가 프로세스와 함께
        # 사라져 어드민 큐가 영원히 비어 있다.
        suspicion=PostgresSuspicionSink(database),
        # 계약 표면 — 재물질화 뷰의 승인 승계가 적용되는 자리. 뷰 슬롯과 **같은 커넥션·같은
        # `materialized_view` 행**이라 판정이 방금 착지한 버전 위에서 돈다. 미주입이면 재물질화가
        # 뷰를 draft로 내려놓고 끝나 증분 운영마다 어드민이 전 항목을 재승인한다.
        contract=PostgresContractStore(database),
        # 자막 줄거리 판 — 잡을 넘어 남아야 「한 번 만든 줄거리는 고정」이 선다(인메모리면 매 잡 다시 산다).
        synopsis=PostgresSynopsisStore(database),
    )
    clients = PipelineClients(
        extraction=llm,
        embedding=embedding,
        glossary_llm=PromptedGlossaryLlm(
            generation_model=snapshot.models["generation"],
            scoring_model=snapshot.models["scoring"],
            extraction=llm,
        ),
        # 시즌 요약 길이 상한은 프롬프트 문면에 렌더된다 — 값 원천은 config 하나이고
        # 결정적 검증(`process.summary`)이 같은 값으로 산출을 다시 확인한다.
        summary_llm=PromptedSummaryLlm(
            model=snapshot.models["generation"],
            season_max_sentences=process_config.season_summary_max_sentences,
            season_max_chars=process_config.season_summary_max_chars,
            # 네 콜 전부 structured다 — 압축 카드는 개수 계약이 좌표 스탬프의 전제라서,
            # 본문 3종은 게시 표면이라 산문 채널을 둘 수 없어서.
            extraction=llm,
        ),
    )
    settings = PipelineSettings(
        blocks=blocks,
        subtitle=load_subtitle_config(config_path, profile),
        process=process_config,
        materialize=load_materialize_config(doc, profile),
        model_identity=tuple(sorted(snapshot.models.items())),
        localize_model=snapshot.models["generation"],
        harness_model=snapshot.models["scoring"],
        # 곡 원천은 등록 설정이 정한다 — 수집이 작품 음악 표를 볼지 회차 인포박스를 볼지 가른다.
        # 자막 사용도 등록 설정이 정한다 — 켜진 작품만 수집이 회차별 줄거리 원천을 판정한다. 사람이 회차
        # 목록에서 자막으로 지정한 회차도 등록 설정에서 온다(꺼진 작품은 판정이 없어 지정이 닿지 않는다).
        collect=CollectSettings(
            music_source=onboarding.music_source,
            use_subtitle=onboarding.use_subtitle,
            force_subtitle_ordinals=frozenset(onboarding.subtitle_basis_ordinals),
            force_subtitle_from=onboarding.subtitle_basis_from,
            # 등록 시즌 — 위키 축이 등록보다 뒤 시즌을 담는지 질의 없이 가른다(방영 중 경로의 판정 재료).
            registered_seasons=tuple(entry.season for entry in onboarding.anilist_media_ids),
        ),
        music_source=onboarding.music_source,
        synopsis=synopsis_config,
        # 링크 운영 파라미터(쿼터 버킷·재검증 임계·가중치) — 카탈로그가 서서 트랙이 실제로 돈다.
        # 섹션이 없으면 `JobRejected`다(코드 기본값 금지 — 조용한 정책 방지).
        song_link=song_link_config,
        # 미래 암시 어휘(안전 축 forward-vocab) — 중앙 union(`LiveNamePolicyUnion`)이 소비한다.
        # 종전엔 이 인자가 안 넘어가 배선이 죽어 있었다(프로덕션 상시 공집합).
        forward_vocab=load_forward_vocab(doc, profile),
    )

    deps = PipelineDeps(
        stores=stores,
        clients=clients,
        sources=sources,
        settings=settings,
        rescale_call_budget=_call_budget_rescaler(budget, llm_config),
    )
    HANDLES = ProductionHandles(
        deps=deps,
        llm_calls=collecting,
        llm_budget=budget,
        langfuse=langfuse,
        image_store=image_store,
        sessions=sessions,
        unwired=tuple(unwired),
    )
    return deps


# ── 조립 조각 ────────────────────────────────────────────────────────
def _require_observation_sinks(*bindings: tuple[str, Any]) -> None:
    """관측 sink 배선 단정 — 미배선은 조립 거부다(관측이 no-op로 도는 프로덕션 금지).

    관측 층은 예외를 삼키는 것이 계약이라(관측 실패가 파이프라인을 죽이지 않는다) 배선이 빠져도
    아무 신호가 없다: 시도 실패 관측은 sink가 None이면 그냥 반환하고, 그 런은 재시도·타임아웃이
    한 건도 없었던 것처럼 보인다. 청구서와 트레이스가 갈리는데 갈렸다는 사실도 남지 않는 형태다.

    그래서 **조립 시점에** 확인한다 — 런타임에는 「관측이 없는 것」과 「관측할 것이 없는 것」이
    구분되지 않지만, 조립 시점에는 슬롯이 비었는지가 그 자리에서 보인다. 필수 재료 결손과 같은
    갈래(`AssemblyIncomplete`)로 끊는 이유는 이것도 프로덕션 조립의 부분 등록 위장이라서다.

    테스트 대역·인메모리 조립은 이 경로를 지나지 않는다(결정적 스위트는 수집 sink를 직접 주입하고
    관측 없는 조립도 정당하다). 여기는 실 클라이언트가 서는 자리 하나다.
    """
    unwired = [name for name, holder in bindings if getattr(holder, "observer", None) is None]
    if unwired:
        msg = (
            f"관측 sink 미배선: {', '.join(unwired)} — 배선이 빠지면 그 축의 관측이 조용히 사라진다"
            "(관측 층은 예외를 삼키므로 런타임에는 아무 신호가 없다)."
        )
        raise AssemblyIncomplete(msg)


def _observers(
    env: Mapping[str, str], unwired: list[str]
) -> tuple[LlmObserver, CollectingLlmObserver, LangfuseExporter | None]:
    """관측 sink — 수집(실측 집계)은 항상, Langfuse는 자격 증명이 있을 때만."""
    collecting = CollectingLlmObserver()
    langfuse_config = config_from_env(env)
    if langfuse_config is None:
        unwired.append("langfuse(자격 증명 미설정)")
        return collecting, collecting, None
    exporter = LangfuseExporter(
        config=langfuse_config, session=HttpSession(timeout_seconds=SOURCE_TIMEOUT_SECONDS)
    )
    # run-level 트레이스를 **여기서** 잡 유래 id로 못 박는다. 조립은 라이프사이클이 잡 시작에 런
    # 채널을 세팅한 뒤(레지스트리 첫 접근 = 러너 안) 일어나므로 이 시점에 값이 있다. 미바인드로
    # 두면 첫 관측이 들어오는 순간 export가 스스로 id를 발급할 수 있고, 그 트레이스는 잡 행
    # `trace_id`와 이어지지 않아 어드민이 잡에서 관측으로 넘어갈 길이 없다.
    run_trace = current_run_trace()
    if run_trace:
        exporter.bind_trace(run_trace, metadata={"trace_source": "run-channel"})
    else:
        # 잡 밖 조립(단발 스크립트·수동 진단)만 여기 온다 — export는 돌되 자체 발급 id다.
        unwired.append("langfuse run trace(런 채널 미설정 — 잡 유래 id 없이 자체 발급)")
    # 종료 flush — 배치 임계 미만의 꼬리 이벤트(단계 스팬 endTime 포함)를 프로세스 종료 시 내보낸다.
    # 런 종료 훅 채널이 따로 없고 run-job은 프로세스당 잡 1이라 atexit이 곧 런 종료다.
    import atexit

    atexit.register(exporter.flush)
    return FanoutLlmObserver(sinks=(collecting, exporter)), collecting, exporter


def _sources(
    env: Mapping[str, str],
    anime_id: int,
    onboarding: OnboardingConfig,
    collect_store: PostgresCollectStore,
    sessions: dict[str, HttpSession],
    unwired: list[str],
    youtube_search_call_budget: int,
) -> tuple[PipelineSources, Any]:
    """소스 어댑터 조립 — 필수(fandom·subs·ko.wikipedia)와 선택(tmdb·anilist·링크 2종)을 가른다.

    작품 축 재료(위키 호스트·외부 식별자·소스 토글)는 전부 등록 설정에서 온다 — 이 조립이
    작품에 대해 아는 것의 유일한 원천이다.

    소스 토글은 등록 설정이 **정본**이다(잡 단위 덮어쓰기 폐지 — 파라미터 층이 명시 거부).
    노드가 읽는 `job.source_toggles`는 잡 구성 시점에 굳힌 같은 값의 스냅샷이라, 조립과 노드가
    같은 토글 값을 본다(종전에는 이미지 어댑터만 잡 덮어쓰기를 읽어 조립 가드와 어긋날 수 있었다).
    """
    toggles = dict(onboarding.source_toggles)
    fandom_session = _session("fandom", sessions)
    fandom = FandomAdapter(
        FandomTransport(session=fandom_session, wiki_host=_wiki_host(onboarding))
    )

    subtitle_session = _session("subs", sessions)
    season_media_ids = _season_media_ids(onboarding, anime_id)
    subs_active = resolve_active(SUBS_SOURCE, toggles, default=True)
    if not subs_active:
        unwired.append("subs(작품 토글 OFF — 자막 트랙 정지, 무자막 폴백)")
    subtitle = _subs_adapter(
        env, anime_id, season_media_ids, collect_store, subtitle_session, enabled=subs_active
    )

    roster = KoWikipediaRoster(
        fetcher=KoWikipediaHttpFetcher(session=_session("ko_wikipedia", sessions))
    )

    tmdb = None
    tmdb_key = env.get(ENV_TMDB_KEY)
    if onboarding.tmdb_series_id is not None and tmdb_key:
        tmdb = TmdbAdapter(
            TmdbTransport(
                session=_session("tmdb", sessions),
                series_id=onboarding.tmdb_series_id,
                access_token=tmdb_key,
            )
        )
    else:
        unwired.append("tmdb(시리즈 id·키 결손 — 회차 KO 제목 미수집)")

    anilist = AniListAdapter(
        AniListTransport(
            session=_session(
                "anilist", sessions, min_interval_seconds=ANILIST_MIN_INTERVAL
            ),
            media_ids=tuple(media_id for _season, media_id in season_media_ids),
            anime_id=anime_id,
            # 시즌 없는 위키의 시즌 채움 재료 — 어느 항목이 몇 기인지는 등록 설정만 안다.
            season_media_ids=season_media_ids,
        )
    )

    youtube = None
    if env.get(ENV_YOUTUBE_KEY):
        youtube = YoutubeAdapter(
            YoutubeTransport(session=_session("youtube", sessions), api_key=env[ENV_YOUTUBE_KEY]),
            search_call_budget=youtube_search_call_budget,
        )
    spotify = None
    if env.get(ENV_SPOTIFY_ID) and env.get(ENV_SPOTIFY_SECRET):
        spotify = SpotifyAdapter(
            SpotifyTransport(
                session=_session("spotify", sessions),
                client_id=env[ENV_SPOTIFY_ID],
                client_secret=env[ENV_SPOTIFY_SECRET],
            )
        )

    image_store = _image_store(env, sessions, unwired, toggles=toggles)
    return (
        PipelineSources(
            fandom=fandom,
            subtitle=subtitle,
            roster=roster,
            tmdb=tmdb,
            anilist=anilist,
            youtube=youtube,
            spotify=spotify,
            song_catalog=None,
        ),
        image_store,
    )


def _season_media_ids(onboarding: OnboardingConfig, anime_id: int) -> tuple[tuple[int, int], ...]:
    """등록 설정의 (시즌, AniList 미디어 id) — 수집 축의 필수 재료라 없으면 조립을 끊는다."""
    season_media_ids = tuple(
        (entry.season, entry.media_id) for entry in onboarding.anilist_media_ids
    )
    if not season_media_ids:
        # 등록 식별자가 없으면 자막 트랙이 통째로 서지 않는다(필수 재료).
        msg = (
            f"AniList 미디어 id 미등록: anime_id={anime_id} — 자막 트랙과 캐릭터 이미지 "
            "축이 없어 조립할 수 없다. 빈 자막 소스로 대신 돌면 derive가 0건을 '성공'으로 보고한다."
        )
        raise AssemblyIncomplete(msg)
    return season_media_ids


def _subs_adapter(
    env: Mapping[str, str],
    anime_id: int,
    season_media_ids: tuple[tuple[int, int], ...],
    collect_store: PostgresCollectStore,
    session: HttpSession,
    *,
    enabled: bool,
) -> SubsAdapter:
    """subs 자막 어댑터 — 잡과 재처리 명령이 같은 조립을 쓴다(같은 파일 선택 규칙을 타야 한다)."""
    # [비공개] 자막 원천 HTTP 페처 조립은 공개 저장소에서 제외했습니다.
    raise NotImplementedError


def _image_store(
    env: Mapping[str, str],
    sessions: dict[str, HttpSession],
    unwired: list[str],
    *,
    toggles: Mapping[str, bool],
):
    """이미지 스토어 — 버킷이 있으면 S3, 없으면 토글이 꺼져 있을 때만 로컬 대체.

    로컬 대체는 이미지 어댑터 토글이 꺼진 운영과 짝이다. 토글이 켜져 있는데 버킷이 없으면 바이트는
    프로세스 dict에 담겼다 사라지는데 자산 행에는 정상 S3 키가 남는다 — 그 키는 물질화를 지나
    게시본까지 실려 화면에 깨진 이미지가 뜨고, 저장된 값만으로는 실체가 없다는 것을 알 방법이
    없다. 없는 사실을 만들어 내는 쪽이라 다른 필수 재료 결손과 같이 조립에서 끊는다.
    """
    bucket = env.get(ENV_IMAGE_BUCKET)
    if not bucket:
        if resolve_active(IMAGE_SOURCE, toggles, default=False):
            msg = (
                f"{ENV_IMAGE_BUCKET} 미설정인데 이미지 수집 토글이 켜져 있다 — 로컬 대체로 돌면 "
                "실체 없는 S3 키가 자산 행·게시 뷰에 남는다(빈 어댑터로 대신 돌지 않는다)."
            )
            raise AssemblyIncomplete(msg)
        unwired.append("s3 image store(버킷 미설정 — 이미지 토글 OFF)")
        return LocalImageStore()
    return S3ImageStore(
        bucket=bucket,
        session=_session("s3_source", sessions),
        prefix=env.get(ENV_IMAGE_PREFIX, ""),
    )


def _session(
    name: str, sessions: dict[str, HttpSession], *, min_interval_seconds: float = 0.0
) -> HttpSession:
    session = HttpSession(
        user_agent=DEFAULT_USER_AGENT,
        timeout_seconds=SOURCE_TIMEOUT_SECONDS,
        max_retries=SOURCE_MAX_RETRIES,
        retry_base_seconds=SOURCE_RETRY_BASE_SECONDS,
        rate_limiter=RateLimiter(min_interval_seconds=min_interval_seconds),
    )
    sessions[name] = session
    return session


def _wiki_host(config: OnboardingConfig) -> str:
    """Fandom 호스트 = 등록 설정의 위키 진입점(값이 하나뿐이라 갈릴 자리가 없다).

    기존 행이 전체 URL을 담고 있을 수 있어 스킴·경로를 여기서 벗긴다 — 등록 함수는 호스트 단독만
    받지만, 그 표면이 서기 전에 들어간 행까지 조립이 거부하면 재발사가 등록 재작업에 막힌다.
    """
    raw = (config.wiki_entrypoint or "").strip().lower()
    # 등록 계약과 같은 규칙으로 벗긴다(스킴은 슬래시 둘을 요구 — `호스트:포트`를 스킴으로 오인하지
    # 않게). 계약이 이미 호스트만 저장하지만, 그 표면이 서기 전에 들어간 행이 남아 있어 조립도
    # 같은 산식을 든다.
    host = re.sub(r"^[a-z][a-z0-9+.-]*://", "", raw)
    host = re.sub(r"^[^@/]*@", "", host)
    for cut in ("/", "?", "#", ":"):
        host = host.split(cut, 1)[0]
    if not host:
        msg = f"위키 진입점에서 호스트를 얻지 못했다: {raw!r}"
        raise AssemblyIncomplete(msg)
    return host


def _onboarding(env: Mapping[str, str], anime_id: int) -> OnboardingConfig:
    """작품 온보딩 설정(등록형) — 블록 선택·소스 토글의 유일한 원천.

    잡 저장소(소유 — 이 테이블의 읽기·검증 주체)로 읽는다. 결손은 명시 거부다: 결손 상태로
    조립하면 delta·뷰를 하나도 만들지 않으면서 잡이 성공한다(조용한 0).
    """
    dsn = _require(env, ENV_DSN)
    from orchestration.store_pg import PostgresJobStore

    config = PostgresJobStore(dsn).onboarding_config(anime_id)
    if config is None or not config.is_complete():
        msg = (
            f"onboarding_config 결손: anime_id={anime_id} — 위키 진입점·블록 선택 집합이 필요하다"
            "(등록은 어드민 계약 함수가 유일한 유입 경로다). 결손 상태로 조립하면 뷰 0행인 채 잡이 성공한다."
        )
        raise AssemblyIncomplete(msg)
    return config


def _blocks_for(config) -> tuple[Block, ...]:
    """블록 선택 집합 = `onboarding_config.block_selection`(어휘 밖 값은 명시 거부)."""
    invalid = [value for value in config.block_selection if not is_valid_block(value)]
    if invalid:
        msg = f"onboarding_config 블록 어휘 밖 값: {invalid}(닫힌 어휘 — extract.vocab.Block)"
        raise AssemblyIncomplete(msg)
    return tuple(Block(value) for value in config.block_selection)


def _load_config_doc(config_path: str) -> dict[str, Any]:
    path = Path(config_path)
    if not path.is_file():
        msg = f"잡 설정 파일 부재: {path}(코드 기본값 금지 — 활성 프로파일이 명시해야 한다)"
        raise AssemblyIncomplete(msg)
    return tomllib.loads(path.read_text(encoding="utf-8"))


# 소비 스캔(`harness.safety`)의 어절 토큰 형태 — 이 형태가 아닌 항목은 union에 실려도 영구
# 미매칭이다(스캔이 본문을 어절 단위로 쪼개 완전 일치 멤버십을 묻는다).
_FORWARD_VOCAB_TOKEN = re.compile(r"[^\W\d_]+")


def load_forward_vocab(doc: dict[str, Any], profile: str) -> tuple[str, ...]:
    """미래 암시 어휘(안전 축 forward-vocab) — `[profiles.<p>.gates] forward_vocab` 로드.

    나중에 추가된 키라 절 결손은 공집합 완충이다(기존 프로파일 호환 — subtitle 후행 키 선례).
    운영 프로파일은 명시해야 하고(tests/test_prod_profile.py가 지킨다), 어휘 목록의 내용 자체는
    운영 자산이다(🔴 — 선정·검토는 코드 밖). 코드가 강제하는 것은 둘이다: ① 주입 표면 — 어휘는
    어디에 두든 중앙 union(`LiveNamePolicyUnion`)을 경유한다(검사기 안 리터럴 목록 금지 — safety
    규율). ② **소비 가능 형태** — 스캔이 본문을 어절 토큰으로 쪼개 완전 일치를 묻으므로 다어절
    구·공백 부착·숫자 포함 항목은 실려도 영구 미매칭이다. 그런 항목은 조용히 통과시키지 않고
    명시 거부한다(「어휘를 채웠는데 신호 0」은 진단 표면이 없는 실패다 — 반증 확인).
    """
    body = doc.get("profiles", {}).get(profile)
    gates = body.get("gates") if isinstance(body, dict) else None
    if gates is None:
        return ()
    if not isinstance(gates, dict):
        msg = f"프로파일 {profile!r} [gates] 형식 무효(테이블 필요)"
        raise AssemblyIncomplete(msg)
    raw = gates.get("forward_vocab", [])
    if not isinstance(raw, list) or any(
        not isinstance(term, str) or not term.strip() for term in raw
    ):
        msg = f"프로파일 {profile!r} gates.forward_vocab 무효(비어 있지 않은 문자열 배열)"
        raise AssemblyIncomplete(msg)
    unmatchable = [term for term in raw if not _FORWARD_VOCAB_TOKEN.fullmatch(term)]
    if unmatchable:
        msg = (
            f"프로파일 {profile!r} gates.forward_vocab 소비 불가 항목 {unmatchable!r} — 스캔이 "
            "어절 토큰 단위라 단일 어절(공백·숫자·기호 없는)만 발화한다. 다어절 구는 항목을 "
            "어절로 쪼개 등재할 것"
        )
        raise AssemblyIncomplete(msg)
    return tuple(raw)


def _require(env: Mapping[str, str], key: str) -> str:
    value = env.get(key, "").strip()
    if not value:
        msg = f"{key} 미설정 — 프로덕션 조립 필수 재료(빈 어댑터로 대신 돌지 않는다)"
        raise AssemblyIncomplete(msg)
    return value


def _require_int(env: Mapping[str, str], key: str) -> int:
    raw = _require(env, key)
    try:
        return int(raw)
    except ValueError as exc:
        msg = f"{key} 정수 아님: {raw!r}"
        raise AssemblyIncomplete(msg) from exc


def build_rescan_deps(env: Mapping[str, str], anime_id: int) -> RescanDeps:
    """자막 재처리 명령(`rescan-subtitle`)의 실물 — 자막 저장소·자막 어댑터·이름 포트·정책 행 읽기·잡 확인.

    LLM 클라이언트는 조립하지 않는다(이 명령은 모델을 부르지 않는다). 자막 어댑터와 이름 포트는 잡의 조립과
    같은 함수·같은 배선이다 — 파일 선택 규칙이나 표기 우주가 잡과 갈리면 같은 파일 증명이 엉뚱한 파일을
    대조한다. 사실 근거 축 열이 없는 DB면 조립을 끊는다(이 명령이 그 열을 읽고 쓴다).
    """
    from orchestration.job import JobStatus
    from orchestration.store_pg import PostgresJobStore

    from pipeline.rescan_cli import RescanDeps
    from pipeline.store_bridge import CombinedNameSurfaces

    dsn = _require(env, ENV_DSN)
    onboarding = _onboarding(env, anime_id)
    if not resolve_active(SUBS_SOURCE, dict(onboarding.source_toggles), default=True):
        msg = f"subs 토글 OFF: anime_id={anime_id} — 다시 받을 자막 소스가 없다"
        raise AssemblyIncomplete(msg)
    database = PgDatabase(dsn=dsn)
    _require_subtitle_schema(database)
    collect_store = PostgresCollectStore(database)
    process_tables = PostgresProcessTables(database)
    adapter = _subs_adapter(
        env,
        anime_id,
        _season_media_ids(onboarding, anime_id),
        collect_store,
        _session("subs", {}),
        enabled=True,
    )
    jobs = PostgresJobStore(dsn)
    waiting = (JobStatus.QUEUED, JobStatus.RUNNING)
    return RescanDeps(
        store=PostgresSubtitleStore(database),
        source=adapter,
        names=CombinedNameSurfaces(collect_store, process_tables),
        policies=process_tables,
        job_active=lambda anime: any(job.status in waiting for job in jobs.jobs_for_anime(anime)),
    )


def build_reveal_reset_deps(env: Mapping[str, str]) -> ResetDeps:
    """근거 초기화 명령(`reset-reveal-basis`)의 실물 — 정책 행·자막 사실 읽기·잡 확인(외부 소스·LLM 없음)."""
    from orchestration.job import JobStatus
    from orchestration.store_pg import PostgresJobStore

    from pipeline.rescan_cli import ResetDeps

    dsn = _require(env, ENV_DSN)
    database = PgDatabase(dsn=dsn)
    _require_subtitle_schema(database)
    jobs = PostgresJobStore(dsn)
    waiting = (JobStatus.QUEUED, JobStatus.RUNNING)
    return ResetDeps(
        policies=PostgresProcessTables(database),
        store=PostgresSubtitleStore(database),
        job_active=lambda anime: any(job.status in waiting for job in jobs.jobs_for_anime(anime)),
    )


def build_synopsis_retract_deps(env: Mapping[str, str]) -> RetractDeps:
    """줄거리 철회 명령(`retract-synopsis`)의 실물 — 줄거리 저장소·잡 확인(외부 소스·LLM 없음)."""
    from orchestration.job import JobStatus
    from orchestration.store_pg import PostgresJobStore

    from pipeline.synopsis_cli import RetractDeps

    dsn = _require(env, ENV_DSN)
    database = PgDatabase(dsn=dsn)
    _require_synopsis_schema(database)
    jobs = PostgresJobStore(dsn)
    waiting = (JobStatus.QUEUED, JobStatus.RUNNING)
    return RetractDeps(
        store=PostgresSynopsisStore(database),
        job_active=lambda anime: any(job.status in waiting for job in jobs.jobs_for_anime(anime)),
    )


def _require_subtitle_schema(database: PgDatabase) -> None:
    """자막 파생이 쓰는 스키마가 있는가 — 없으면 조립을 끊는다(잡·재처리·근거 초기화 공통).

    회차 사실 근거 축 열(마이그레이션 0178)·이름 조각 확인 표(0179)·파생 기록의 탈락 진단 열(0186). 셋 다
    파생이 모델을 부른 뒤에 쓴다 — 없으면 적재에서 깨져 회차가 격리되고 다음 잡이 같은 호출을 다시 산다.
    """
    row = database.fetchone(
        "SELECT 1 AS ok FROM information_schema.columns"
        " WHERE table_schema = current_schema() AND table_name = 'subtitle_fact'"
        " AND column_name = 'evidence'"
    )
    if row is None:
        msg = "subtitle_fact.evidence 열이 없다 — 마이그레이션 0178을 먼저 적용해야 한다"
        raise AssemblyIncomplete(msg)
    row = database.fetchone(
        "SELECT 1 AS ok FROM information_schema.tables"
        " WHERE table_schema = current_schema() AND table_name = 'subtitle_name_fragment'"
    )
    if row is None:
        msg = "subtitle_name_fragment 표가 없다 — 마이그레이션 0179를 먼저 적용해야 한다"
        raise AssemblyIncomplete(msg)
    row = database.fetchone(
        "SELECT 1 AS ok FROM information_schema.columns"
        " WHERE table_schema = current_schema() AND table_name = 'subtitle_derive_status'"
        " AND column_name = 'drop_reasons'"
    )
    if row is None:
        msg = "subtitle_derive_status.drop_reasons 열이 없다 — 마이그레이션 0186을 먼저 적용해야 한다"
        raise AssemblyIncomplete(msg)


def _require_synopsis_schema(database: PgDatabase) -> None:
    """자막 줄거리 표가 있는가 — 자막 사용 작품만 묻는다(그 작품의 자막 원천 회차가 이 표에 쓴다).

    줄거리 단계는 모델을 부른 뒤에 판을 적재한다 — 표가 없으면 적재에서 깨져 회차가 격리되고 다음 잡이
    같은 호출을 다시 산다. 운영은 잡 시작 때 마이그레이션 자가 적용이 먼저 돌아 여기를 통과한다.
    """
    row = database.fetchone(
        "SELECT 1 AS ok FROM information_schema.tables"
        " WHERE table_schema = current_schema() AND table_name = 'subtitle_synopsis_sentence'"
    )
    if row is None:
        msg = "subtitle_synopsis_sentence 표가 없다 — 마이그레이션 0191을 먼저 적용해야 한다"
        raise AssemblyIncomplete(msg)


def build_judge_scorer(env: Mapping[str, str]) -> HybridScorer:
    """env + 잡 설정 → 하네스 심판 채점기 하나(DB·저장소 없이 LLM 경계만).

    모델·프롬프트를 바꾼 뒤 골든셋 홀드아웃으로 심판 자신을 재는 자리다. 전체 파이프라인 조립을
    빌려 쓰지 않는 이유는 재료가 다르기 때문이다 — 재채점은 저장된 산출을 읽지 않고 사례 파일이
    들고 온 카드만 채점하므로 DB·S3·소스 어댑터가 전부 불필요하고, 그것들을 요구하면 심판 하나
    보려고 운영 자원을 세워야 한다.

    안전 union은 주입하지 않는다. 골든셋은 편집 품질 라벨이고 안전 판정의 권위는 게이트라,
    여기서 unsafe를 발급하면 심판 일치율에 다른 축이 섞인다(뷰층 채점 관례와 같다).
    """
    doc = _load_config_doc(env.get(ENV_CONFIG, DEFAULT_CONFIG_PATH))
    profile = env.get(ENV_PROFILE, DEFAULT_PROFILE)
    snapshot = build_snapshot(doc, profile)
    llm_config = load_llm_config(doc, profile)

    unwired: list[str] = []
    llm_observer, _collecting, _langfuse = _observers(env, unwired)
    # 배정표를 여기서도 그대로 쓴다 — 심판 모델이 어느 provider인지는 파이프라인 조립과 같은
    # 사실이다. 이 자리만 provider를 박아 두면 배정을 바꾼 날 재채점이 옛 provider로 나가고,
    # 그 실패는 「모델 이름은 맞는데 400」으로만 보인다.
    llm, _embedding = _llm_clients(
        env, snapshot, llm_config, LlmCallBudget(budget=llm_config.call_budget), llm_observer
    )
    return HybridScorer(
        llm=llm,
        prompts=HarnessPromptStore(),
        model=snapshot.models["scoring"],
        safety=None,
    )
