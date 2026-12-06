"""조립(SPEC-FDH-12-chatbot-api §3.1 · §3.4) — `app/main.py`가 `mount` 한 줄로 붙인다.

쿼터 포트와 답변 엔진 포트의 구현을 고르는 자리는 `mount` 하나다. 쿼터는 실제 구현
(SPEC-FDH-12-chatbot-quota)이고 엔진도 실제 구현(SPEC-FDH-12-chatbot-core)이다. 요청자 판정 · 비로그인 한도 ·
만료 한도 창 주기 삭제는 SPEC-FDH-12-visitor의 구현(`visitor/`)이다.

기동 때 PostgreSQL · Redis · core-api · OpenAI에 접속하지 않는다 — 의존성이 죽어 있어도 뜨고 `/health`는
200이다(읽기 전용 풀 둘도 뒤에서 붙는다). 종료(SIGTERM): uvicorn이 진행 중 요청을 마친 뒤 lifespan
종료로 넘어온다. 여기서 새 질문을 막고 대기 중인 턴을 끝내고 실행 중인 턴을 종료 유예까지 기다린 뒤
풀을 닫는다.
"""

from __future__ import annotations

import asyncio
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from dataclasses import dataclass

import httpx
import redis.asyncio as aioredis
from fastapi import APIRouter, FastAPI
from langfuse import Langfuse
from psycopg_pool import AsyncConnectionPool

from app.episode_recall.auth import AccessTokenVerifier
from app.episode_recall.settings import Settings as SharedSettings
from app.guide_chat.agent.config import EngineConfig
from app.guide_chat.agent.corpus import Corpus
from app.guide_chat.agent.engine import build_engine
from app.guide_chat.api.intake import Intake
from app.guide_chat.api.problems import ApiProblem, problem_handler
from app.guide_chat.api.routes import router
from app.guide_chat.conversation import Conversations
from app.guide_chat.episode_axis import EpisodeAxis
from app.guide_chat.ports import AnswerEngine, QuotaPort, VisitorLimitPort
from app.guide_chat.quota.service import QuotaService
from app.guide_chat.settings import Settings
from app.guide_chat.store import build_pool, build_read_pool, build_redis
from app.guide_chat.stream import EventBuffer
from app.guide_chat.turn_runner import TurnRunner
from app.guide_chat.visitor.identity import Identity
from app.guide_chat.visitor.limit import VisitorLimit
from app.guide_chat.visitor.merge import Merge
from app.guide_chat.visitor.purge import Purger


@dataclass(frozen=True)
class Services:
    identity: Identity
    ip_hash_key: bytes
    intake: Intake
    runner: TurnRunner


def build_services(
    settings: Settings,
    *,
    verifier: AccessTokenVerifier,
    pool: AsyncConnectionPool,
    redis: aioredis.Redis,
    axis: EpisodeAxis,
    quota: QuotaPort,
    engine: AnswerEngine,
    visitor_limit: VisitorLimitPort | None = None,
    web_origins: frozenset[str] = frozenset(),
) -> Services:
    """`visitor_limit`을 주지 않으면 실제 구현(`VisitorLimit`)이다 — 시험이 대역을 끼우는 자리.

    `web_origins`는 CORS 허용 목록 그대로다 — 이용 사건의 웹 · 확장 구분에 쓴다.
    """
    conversations = Conversations(pool)
    visitor_limit = visitor_limit or VisitorLimit(pool)
    buffer = EventBuffer(redis)
    runner = TurnRunner(
        conversations=conversations,
        buffer=buffer,
        quota=quota,
        visitor_limit=visitor_limit,
        engine=engine,
        time_limit_s=settings.turn_time_limit_s,
        retry_max=settings.engine_retry_max,
        max_turns=settings.max_concurrent_turns,
        max_queued=settings.max_queued_turns,
        queue_wait_s=settings.queue_wait_limit_s,
        shutdown_grace_s=settings.shutdown_grace_s,
    )
    intake = Intake(
        conversations=conversations,
        axis=axis,
        buffer=buffer,
        quota=quota,
        visitor_limit=visitor_limit,
        runner=runner,
    )
    return Services(
        identity=Identity(verifier, Merge(pool), web_origins=web_origins),
        ip_hash_key=settings.ip_hash_key,
        intake=intake,
        runner=runner,
    )


def mount(app: FastAPI, shared: SharedSettings, settings: Settings, engine_config: EngineConfig) -> None:
    """`/v1/chat/*` 라우터 · 오류 처리기 · 수명 주기를 앱에 붙인다."""

    @asynccontextmanager
    async def lifespan(_: FastAPI) -> AsyncIterator[None]:
        pool = build_pool(settings.db_dsn, max_size=settings.max_concurrent_turns)
        await pool.open(wait=False)
        # 답변 엔진의 읽기 — 코퍼스(`yris_guide_gen`)와 자막 색인(`yris_chatbot`), 도구가 스레드에서 쓴다
        corpus_pool = build_read_pool(settings.corpus_dsn, max_size=settings.max_concurrent_turns)
        index_pool = build_read_pool(settings.db_dsn, max_size=settings.max_concurrent_turns)
        corpus_pool.open(wait=False)
        index_pool.open(wait=False)
        langfuse = Langfuse(
            public_key=shared.langfuse_public_key,
            secret_key=shared.langfuse_secret_key,
            base_url=shared.langfuse_base_url,
        )
        engine, openai_client = build_engine(
            engine_config,
            api_key=settings.openai_api_key,
            corpus=Corpus(corpus_pool, index_pool),
            langfuse=langfuse,
        )
        redis = build_redis(shared)
        http = httpx.AsyncClient(base_url=settings.core_api_base_url)
        services = build_services(
            settings,
            verifier=AccessTokenVerifier(shared.access_signing_secret),
            pool=pool,
            redis=redis,
            axis=EpisodeAxis(http),
            quota=QuotaService(pool, redis),
            engine=engine,
            web_origins=frozenset(shared.cors_allowed_origins),
        )
        app.state.guide_chat = services
        purger = Purger(
            pool, settings.visitor_purge_interval_s
        )  # 만료 한도 창 주기 삭제(SPEC-FDH-12-visitor)
        purger.start()
        try:
            yield
        finally:
            await purger.stop()  # 진행 중인 DELETE를 기다리지 않는다
            await services.runner.shutdown()
            await http.aclose()
            await redis.aclose()
            await openai_client.close()
            # 남은 트레이스 반출(막히는 호출이라 스레드에서). `shutdown`은 부르지 않는다 — Langfuse
            # 클라이언트는 공개 키마다 프로세스에 하나라, 한 번 내리면 같은 프로세스의 다음 lifespan에서
            # flush가 멈춘다. 프로세스가 끝날 때의 정리는 Langfuse가 건 atexit가 한다.
            await asyncio.to_thread(langfuse.flush)
            await asyncio.to_thread(corpus_pool.close)
            await asyncio.to_thread(index_pool.close)
            await pool.close()

    lifecycle = APIRouter(lifespan=lifespan)
    lifecycle.include_router(router)
    app.include_router(lifecycle)
    app.add_exception_handler(ApiProblem, problem_handler)
