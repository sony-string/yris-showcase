"""회차 추론 엔진(engine 슬라이스 FDH-255, SPEC-FDH-112-engine) — 포트 `engine_port.create_engine`이 적재한다.

- `create_engine(env)`: 설정 검증(§3.9), OpenAI 클라이언트, DB 풀(최소 0 — DB에 접속하지 않음), 지표
  클라이언트, 프롬프트(모듈 상수) 적재. 빠진·틀린 설정은 이름만 담은 `EngineConfigError`로 기동을 막는다.
- 구현은 `engine.RecallEngineImpl`. 단계별 모양은 `steps`, 검색 계산은 `search`, 캐시는 `cache`,
  근거 읽기는 `db`, OpenAI 호출은 `openai`, 프롬프트는 `prompts`.
"""

from __future__ import annotations

import logging
from collections.abc import Mapping

import httpx

from app.episode_recall.engine.cache import CorpusCache
from app.episode_recall.engine.config import EngineConfigError, load_engine_config
from app.episode_recall.engine.db import PgCorpusSource
from app.episode_recall.engine.engine import EngineSettings, RecallEngineImpl, cpu_executor
from app.episode_recall.engine.openai import OpenAIClient
from app.episode_recall.obs.metrics import DogStatsdMetrics

logger = logging.getLogger(__name__)

__all__ = ["EngineConfigError", "RecallEngineImpl", "create_engine"]


async def create_engine(env: Mapping[str, str]) -> RecallEngineImpl:
    try:
        config = load_engine_config(env)
    except EngineConfigError as exc:
        logger.error(
            "엔진 필수 설정이 없어 기동하지 않음", extra={"missing": exc.missing, "invalid": exc.invalid}
        )
        raise
    metrics = DogStatsdMetrics(
        config.dd_agent_host, config.dd_dogstatsd_port, service=config.dd_service, env=config.dd_env
    )
    http = httpx.AsyncClient()
    source = PgCorpusSource(config.db, metrics)
    await source.open()
    executor = cpu_executor()
    client = OpenAIClient(config.openai_api_key, http=http, metrics=metrics)
    return RecallEngineImpl(
        settings=EngineSettings(models=config.models, search=config.search, timeouts=config.timeouts),
        llm=client,
        embedder=client,
        source=source,
        cache=CorpusCache(max_bytes=config.corpus_max_bytes, metrics=metrics, executor=executor),
        metrics=metrics,
        executor=executor,
        closers=(http.aclose, metrics.close),
    )
