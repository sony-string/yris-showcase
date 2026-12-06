"""앱 조립 — `uvicorn --factory app.main:create_app`(Dockerfile).

설정은 환경변수로만 받는다. 필수 변수가 비면 빠진 이름만 로그에 남기고 기동하지 않는다(SPEC §2.11).
Redis·엔진 DB에는 기동 때 접속하지 않는다 — 의존성이 죽어 있어도 뜨고 `/health`는 200이다.

종료(SPEC §2.10): uvicorn이 SIGTERM에 새 연결을 받지 않고 진행 중 요청을 최대 25초 마친 뒤
(`--timeout-graceful-shutdown 25`) lifespan 종료로 넘어온다. 여기서 작업 태스크를 최대 45초,
후처리 태스크를 최대 5초 기다리고 풀을 닫는다.
"""

from __future__ import annotations

import logging
import os
from collections.abc import AsyncIterator, Awaitable, Callable, Mapping
from contextlib import asynccontextmanager
from typing import Any

import httpx
import redis.asyncio as aioredis
from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

from app import apm, usage_event
from app.episode_recall import engine_port
from app.episode_recall.api.intake import Intake
from app.episode_recall.api.middleware import CatchAllMiddleware, CorsMiddleware, ObservabilityMiddleware
from app.episode_recall.api.problems import ApiProblem, blank_response, invalid_request, problem_response
from app.episode_recall.api.routes import router
from app.episode_recall.api.services import Services
from app.episode_recall.api.slots import Slots
from app.episode_recall.auth import AccessTokenVerifier
from app.episode_recall.conversation import ConversationService
from app.episode_recall.engine_port import RecallEngine
from app.episode_recall.obs import metrics as m
from app.episode_recall.obs.logging import configure_logging
from app.episode_recall.obs.metrics import DogStatsdMetrics, Metrics
from app.episode_recall.recall import RecallRunner, TaskRegistry
from app.episode_recall.request import RequestService, wall_ms
from app.episode_recall.settings import Settings, SettingsError, load_settings
from app.episode_recall.store import RedisGateway, build_client
from app.episode_recall.trace import LangfuseExporter
from app.guide_chat.agent.config import EngineConfig, load_engine_config
from app.guide_chat.api.services import mount as mount_guide_chat
from app.guide_chat.settings import Settings as GuideChatSettings
from app.guide_chat.settings import load_settings as load_guide_chat_settings

logger = logging.getLogger("app.main")

EngineFactory = Callable[[Mapping[str, str]], Awaitable[RecallEngine]]
GatewayFactory = Callable[[aioredis.Redis, Metrics], RedisGateway]


def create_app(
    env: Mapping[str, str] | None = None,
    *,
    engine_factory: EngineFactory | None = None,
    metrics: Metrics | None = None,
    gateway_factory: GatewayFactory | None = None,
    langfuse_transport: httpx.AsyncBaseTransport | None = None,
    clock: Callable[[], int] = wall_ms,
    configure_logs: bool = True,
) -> FastAPI:
    """uvicorn 팩토리. 키워드 인자는 시험용 주입 자리다(운영은 인자 없이 부른다)."""
    if configure_logs:
        configure_logging()
    apm.install()  # ddtrace-run으로 떴을 때만 — 스팬의 예외 메시지·경로 값 정리(app/apm.py)
    source: Mapping[str, str] = os.environ if env is None else env
    try:
        settings = load_settings(source)
        guide_chat = load_guide_chat_settings(source)
        guide_chat_engine = load_engine_config(guide_chat.config_path)  # 모델 · 상한(LD-13)
    except SettingsError as exc:
        logger.error("필수 설정이 없어 기동하지 않음", extra={"missing": exc.missing, "invalid": exc.invalid})
        raise SystemExit(1) from None
    return build_app(
        settings,
        guide_chat,
        guide_chat_engine,
        env=source,
        engine_factory=engine_factory or engine_port.create_engine,
        metrics=metrics
        or DogStatsdMetrics(
            settings.dd_agent_host,
            settings.dd_dogstatsd_port,
            service=settings.dd_service,
            env=settings.dd_env,
        ),
        gateway_factory=gateway_factory or RedisGateway,
        langfuse_transport=langfuse_transport,
        clock=clock,
    )


def build_app(
    settings: Settings,
    guide_chat: GuideChatSettings,
    guide_chat_engine: EngineConfig,
    *,
    env: Mapping[str, str],
    engine_factory: EngineFactory,
    metrics: Metrics,
    gateway_factory: GatewayFactory,
    langfuse_transport: httpx.AsyncBaseTransport | None,
    clock: Callable[[], int],
) -> FastAPI:
    usage_event.configure(settings.usage_events_enabled)

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        gateway = gateway_factory(build_client(settings), metrics)
        http = httpx.AsyncClient(transport=langfuse_transport)
        engine = await engine_factory(env)
        job_slots = Slots(settings.max_jobs)
        waiter_slots = Slots(settings.max_waiters, on_change=lambda n: metrics.gauge(m.POLL_WAITERS, n))
        requests = RequestService(gateway, settings, metrics, clock)
        runner = RecallRunner(
            requests=requests,
            engine=engine,
            exporter=LangfuseExporter(
                http,
                base_url=settings.langfuse_base_url,
                public_key=settings.langfuse_public_key,
                secret_key=settings.langfuse_secret_key,
                timeout_s=settings.trace_timeout_s,
                metrics=metrics,
            ),
            tasks=TaskRegistry(metrics),
            slots=job_slots,
            metrics=metrics,
        )
        app.state.services = Services(
            settings=settings,
            verifier=AccessTokenVerifier(settings.access_signing_secret),
            gateway=gateway,
            requests=requests,
            conversation=ConversationService(gateway, window_ms=settings.quota_window_ms),
            runner=runner,
            intake=Intake(
                settings=settings,
                requests=requests,
                runner=runner,
                job_slots=job_slots,
                waiter_slots=waiter_slots,
                metrics=metrics,
            ),
            job_slots=job_slots,
            waiter_slots=waiter_slots,
            metrics=metrics,
        )
        logger.info("기동", extra={"max_jobs": settings.max_jobs, "max_waiters": settings.max_waiters})
        try:
            yield
        finally:
            await runner.shutdown(
                job_grace_s=settings.shutdown_job_grace_s,
                post_grace_s=settings.shutdown_post_grace_s,
                # 취소 뒤 `fail`·HGET 두 번의 Redis 상한 — 25+45+이것+5가 stopTimeout 120초 안쪽
                cancel_grace_s=2 * settings.redis_timeout_s + 1,
            )
            await engine.aclose()
            await http.aclose()
            await gateway.aclose()
            logger.info("종료")

    # 끝 `/` 붙은 경로도 정의 없는 경로다 — 307 리다이렉트가 아니라 404 `about:blank`(SPEC §3.4, 케이스 77).
    app = FastAPI(lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None, redirect_slashes=False)
    app.include_router(router)
    # 가이드 챗봇(FDH-12) — 같은 프로세스, 수명 주기는 라우터가 갖는다
    mount_guide_chat(app, settings, guide_chat, guide_chat_engine)

    @app.exception_handler(ApiProblem)
    async def _problem(request: Request, exc: ApiProblem) -> JSONResponse:
        return problem_response(exc, request.url.path)

    @app.exception_handler(StarletteHTTPException)
    async def _http(request: Request, exc: StarletteHTTPException) -> JSONResponse:
        return blank_response(exc.status_code, request.url.path, exc.headers)

    @app.exception_handler(RequestValidationError)
    async def _validation(request: Request, exc: RequestValidationError) -> JSONResponse:
        # FastAPI 기본 422를 쓰지 않는다(SPEC §2.2 1). 검증 오류 내용은 싣지 않는다.
        return problem_response(invalid_request(), request.url.path)

    # 뒤에 더한 것이 바깥 — CORS가 가장 바깥, 예외 500 층이 그 안쪽(SPEC §2.9 4).
    app.add_middleware(CatchAllMiddleware)
    app.add_middleware(ObservabilityMiddleware, metrics=metrics)
    app.add_middleware(CorsMiddleware, allowed_origins=settings.cors_allowed_origins)
    return app


__all__: list[Any] = ["build_app", "create_app"]
