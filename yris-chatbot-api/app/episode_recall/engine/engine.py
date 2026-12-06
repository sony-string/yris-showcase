"""회차 추론 엔진 — 코퍼스 확인 뒤 ①~⑥(SPEC-FDH-112-engine §3, ARCH §3 AI · 파이프라인).

순서: 코퍼스 지문(0행이면 `CorpusUnavailable`, AI 호출 없음 — SD-14) → 글로서리·작품 제목 → ① 주제 판정·
검색문(주제 밖이면 여기서 끝) → ② 질문 임베딩 → ③ 캐시 적재·벡터·BM25·RRF·회차 묶음 → ④ 근거 검증
(라벨) → ⑤ 선택 → ⑥ 변환.

- 실패는 예외로 알린다(오류 코드는 api가 정함). 취소는 삼키지 않는다.
- 트레이스 이름은 ARCH §4 4)의 다섯 개만 쓴다. 단서 요약은 기록기가 지운다.
- 지표 태그에 계정·대화 값을 넣지 않는다.
"""

from __future__ import annotations

import asyncio
import contextlib
import logging
import time
from collections.abc import AsyncIterator, Callable
from concurrent.futures import Executor, ThreadPoolExecutor
from dataclasses import dataclass
from datetime import UTC, datetime
from typing import Any

from app.episode_recall.engine import telemetry as t
from app.episode_recall.engine.cache import CorpusCache
from app.episode_recall.engine.config import ModelConfig, SearchConfig, TimeoutConfig
from app.episode_recall.engine.db import CorpusSource, DbTimeout, VectorHits
from app.episode_recall.engine.glossary import glossary_hints
from app.episode_recall.engine.openai import EmbedPort, LlmPort
from app.episode_recall.engine.prompts import (
    TOPIC,
    TOPIC_SCHEMA,
    TOPIC_SCHEMA_NAME,
    VERIFY,
    VERIFY_SCHEMA_NAME,
    prompt_hash,
    verify_schema,
)
from app.episode_recall.engine.search import (
    Corpus,
    EpisodeEvidence,
    Fingerprint,
    bm25_top,
    group_episodes,
    rrf_fuse,
)
from app.episode_recall.engine.steps import (
    TopicDecision,
    anime_field,
    parse_topic,
    parse_verify,
    resolve_verdicts,
    select,
    topic_payload,
    verify_payload,
)
from app.episode_recall.engine_port import (
    CorpusUnavailable,
    EpisodeVerdict,
    RecallInput,
    RecallOutcome,
    SearchedEpisode,
)
from app.episode_recall.obs.metrics import Metrics
from app.episode_recall.trace import TraceRecorder, Usage

logger = logging.getLogger(__name__)

TRACE_TOPIC = "recall:topic"
TRACE_EMBED = "recall:embed"
TRACE_SEARCH = "recall:search"
TRACE_VERIFY = "recall:verify"
TRACE_SELECT = "recall:select"


def _utcnow() -> datetime:
    return datetime.now(UTC)


def cpu_executor() -> ThreadPoolExecutor:
    """적재 때 토큰화·색인과 BM25 점수 계산 전용 스레드 1개(§6)."""
    return ThreadPoolExecutor(max_workers=1, thread_name_prefix="recall-cpu")


@dataclass(frozen=True)
class EngineSettings:
    models: ModelConfig
    search: SearchConfig
    timeouts: TimeoutConfig
    # 프롬프트 본문(§3.7). 버전은 본문 해시라 본문을 바꾸면 결과·트레이스의 해시가 함께 바뀐다.
    topic_prompt: str = TOPIC
    verify_prompt: str = VERIFY


def _usage(value: Any) -> Usage | None:
    if value is None:
        return None
    return Usage(input_tokens=value.input_tokens, output_tokens=value.output_tokens)


class RecallEngineImpl:
    def __init__(
        self,
        *,
        settings: EngineSettings,
        llm: LlmPort,
        embedder: EmbedPort,
        source: CorpusSource,
        cache: CorpusCache,
        metrics: Metrics,
        executor: Executor,
        closers: tuple[Callable[[], Any], ...] = (),
        clock: Callable[[], datetime] = _utcnow,
    ) -> None:
        self._settings = settings
        self._topic_hash = prompt_hash(settings.topic_prompt)
        self._verify_hash = prompt_hash(settings.verify_prompt)
        self._llm = llm
        self._embedder = embedder
        self._source = source
        self._cache = cache
        self._metrics = metrics
        self._executor = executor
        self._closers = closers
        self._clock = clock

    @property
    def cache(self) -> CorpusCache:
        return self._cache

    def _models(self) -> ModelConfig:
        return self._settings.models

    # ── 단계 시간 지표 ───────────────────────────────────────────────

    @contextlib.asynccontextmanager
    async def _stage(self, stage: str) -> AsyncIterator[None]:
        started = time.perf_counter()
        status = "ok"
        try:
            yield
        except asyncio.CancelledError:
            status = "cancelled"
            raise
        except BaseException:
            status = "error"
            raise
        finally:
            elapsed_ms = (time.perf_counter() - started) * 1000
            self._metrics.histogram(t.STAGE_DURATION, elapsed_ms, {"stage": stage, "status": status})

    # ── 포트 ─────────────────────────────────────────────────────────

    async def run(self, inp: RecallInput, tracer: TraceRecorder) -> RecallOutcome:
        models = self._models()
        key = (inp.anime_id, models.embed_model, models.embed_dimension)

        # 코퍼스 확인(① 전) — 0행이면 미지원 작품(SD-14): LLM·임베딩을 부르지 않는다.
        async with self._stage(t.STAGE_CORPUS):
            fingerprint = await self._source.fingerprint(*key)
        if fingerprint.count == 0:
            self._metrics.increment(t.CORPUS, {"event": "unsupported"})
            raise CorpusUnavailable

        async with self._stage(t.STAGE_CONTEXT):
            glossary = await self._source.glossary(inp.anime_id)
            titles = await self._source.anime(inp.anime_id)
        messages = [*inp.utterances, inp.text]
        payload = topic_payload(
            language=inp.lang,
            anime=anime_field(titles),
            previous=inp.utterances,
            current=inp.text,
            hints=glossary_hints(messages, glossary),
        )

        # ① 주제 판정·검색문
        decision = await self._topic(payload, inp.deadline_at, tracer)
        self._metrics.increment(t.TOPIC, {"topic": decision.topic})
        if decision.topic == "off_topic":
            self._metrics.histogram(t.CANDIDATES, 0)
            return RecallOutcome(
                topic="off_topic",
                candidates=[],
                search_query=None,
                searched=[],
                verdicts=[],
                prompt_hashes={"topic": self._topic_hash},
                models={"topic": models.topic_model},
            )
        query = decision.search_query or ""

        # ② 질문 임베딩
        vector = await self._embed(query, inp.deadline_at, tracer)

        # ③ 검색
        episodes = await self._search(key, fingerprint, query, vector, tracer)

        # ④ 근거 검증
        verdict_of: dict[int, str] = {}
        if episodes:
            verdict_of = await self._verify(messages, query, episodes, inp.deadline_at, tracer)

        # ⑤ 선택 · ⑥ 변환
        async with self._stage(t.STAGE_SELECT):
            selection = select(episodes, verdict_of)
        tracer.event(
            TRACE_SELECT,
            output={
                "rule": selection.rule,
                "verifiedEpisodes": [e.episode_ordinal for e in episodes],
                "candidates": [
                    {"episodeOrdinal": e.episode_ordinal, "season": s, "inSeasonNo": n}
                    for e, (s, n) in zip(selection.episodes, selection.candidates, strict=True)
                ],
                "subsetOfVerified": {e.episode_ordinal for e in selection.episodes}
                <= {e.episode_ordinal for e in episodes},
            },
        )
        self._metrics.histogram(t.CANDIDATES, len(selection.candidates))
        return RecallOutcome(
            topic="related",
            candidates=selection.candidates,
            search_query=query,
            searched=[SearchedEpisode(e.episode_ordinal, list(e.chunk_keys)) for e in episodes],
            verdicts=[EpisodeVerdict(e.episode_ordinal, verdict_of[e.episode_ordinal]) for e in episodes],  # type: ignore[arg-type]
            prompt_hashes={"topic": self._topic_hash, "verify": self._verify_hash},
            models={"topic": models.topic_model, "embed": models.embed_model, "verify": models.verify_model},
        )

    async def aclose(self) -> None:
        for close in self._closers:
            result = close()
            if asyncio.iscoroutine(result):
                await result
        await self._source.aclose()
        if isinstance(self._executor, ThreadPoolExecutor):
            self._executor.shutdown(wait=False, cancel_futures=True)

    # ── ① ──────────────────────────────────────────────────────────

    async def _topic(self, payload: dict[str, Any], deadline_at: int, tracer: TraceRecorder) -> TopicDecision:
        models = self._models()
        start = self._clock()
        try:
            async with self._stage(t.STAGE_TOPIC):
                reply = await self._llm.respond(
                    call="topic",
                    model=models.topic_model,
                    effort=models.topic_effort,
                    instructions=self._settings.topic_prompt,
                    data=payload,
                    schema_name=TOPIC_SCHEMA_NAME,
                    schema=TOPIC_SCHEMA,
                    timeout_s=self._settings.timeouts.topic_s,
                    deadline_at_ms=deadline_at,
                    validate=parse_topic,
                )
        except Exception as exc:
            tracer.generation(
                TRACE_TOPIC,
                input=payload,
                output=None,
                model=models.topic_model,
                usage=None,
                start=start,
                end=self._clock(),
                prompt_hash=self._topic_hash,
                level="ERROR",
                status_message=_reason(exc),
            )
            raise
        tracer.generation(
            TRACE_TOPIC,
            input=payload,
            output=dict(reply.raw),  # clueSummary는 기록기가 지운다
            model=models.topic_model,
            usage=_usage(reply.usage),
            start=start,
            end=self._clock(),
            prompt_hash=self._topic_hash,
        )
        return reply.value

    # ── ② ──────────────────────────────────────────────────────────

    async def _embed(self, query: str, deadline_at: int, tracer: TraceRecorder) -> list[float]:
        models = self._models()
        start = self._clock()
        try:
            async with self._stage(t.STAGE_EMBED):
                reply = await self._embedder.embed(
                    text=query,
                    model=models.embed_model,
                    dimension=models.embed_dimension,
                    timeout_s=self._settings.timeouts.embed_s,
                    deadline_at_ms=deadline_at,
                )
        except Exception as exc:
            tracer.generation(
                TRACE_EMBED,
                input=query,
                output=None,
                model=models.embed_model,
                usage=None,
                start=start,
                end=self._clock(),
                prompt_hash=None,
                level="ERROR",
                status_message=_reason(exc),
            )
            raise
        tracer.generation(
            TRACE_EMBED,
            input=query,
            output={"dimension": len(reply.vector)},
            model=models.embed_model,
            usage=_usage(reply.usage),
            start=start,
            end=self._clock(),
            prompt_hash=None,
        )
        return reply.vector

    # ── ③ ──────────────────────────────────────────────────────────

    async def _search(
        self,
        key: tuple[int, str, int],
        fingerprint: Fingerprint,
        query: str,
        vector: list[float],
        tracer: TraceRecorder,
    ) -> list[EpisodeEvidence]:
        search = self._settings.search
        start = self._clock()
        record: dict[str, Any] = {"corpusReloaded": False}
        try:
            async with self._stage(t.STAGE_SEARCH):
                corpus, reloaded = await self._cache.ensure(
                    key, fingerprint, lambda: self._source.corpus_rows(*key)
                )
                record["corpusReloaded"] = reloaded
                record["corpusChunks"] = len(corpus)
                vector_hits = await self._vector(key, vector, record)
                loop = asyncio.get_running_loop()
                bm25 = await loop.run_in_executor(
                    self._executor,
                    lambda: bm25_top(
                        corpus, query, k1=search.bm25_k1, b=search.bm25_b, top_k=search.bm25_top_k
                    ),
                )
                episodes = self._fuse(corpus, vector_hits, bm25, record)
        except Exception as exc:
            record["error"] = _reason(exc)
            tracer.span(
                TRACE_SEARCH, input={"searchQuery": query}, output=record, start=start, end=self._clock()
            )
            raise
        tracer.span(TRACE_SEARCH, input={"searchQuery": query}, output=record, start=start, end=self._clock())
        return episodes

    async def _vector(
        self, key: tuple[int, str, int], vector: list[float], record: dict[str, Any]
    ) -> VectorHits:
        try:
            hits = await self._source.vector_top(*key, vector, self._settings.search.vector_top_k)
        except DbTimeout as exc:
            # 시간 초과여도 구간에 문장 시간을 남긴다(§8, read-view §5.4)
            record["vector"] = {"statementMs": exc.statement_ms, "timedOut": True}
            raise
        record["vector"] = {
            "hits": len(hits.hits),
            "statementMs": round(hits.statement_ms, 3),
            "timedOut": False,
        }
        return hits

    def _fuse(
        self,
        corpus: Corpus,
        vector_hits: VectorHits,
        bm25: list[tuple[str, float]],
        record: dict[str, Any],
    ) -> list[EpisodeEvidence]:
        search = self._settings.search
        # 캐시 판에 없는 벡터 적중(지문 확인과 벡터 문장 사이에 원천이 바뀐 경우)은 버린다
        vector_keys = [k for k, _ in vector_hits.hits if k in corpus.index_of]
        record["vector"]["outsideCorpus"] = len(vector_hits.hits) - len(vector_keys)
        bm25_keys = [k for k, _ in bm25]
        fused = rrf_fuse([vector_keys, bm25_keys], k=search.rrf_k, top_k=search.fused_top_k)
        episodes = group_episodes(
            fused,
            corpus,
            max_episodes=search.max_episodes,
            evidence_per_episode=search.evidence_per_episode,
        )
        record["bm25"] = {"hits": len(bm25_keys)}
        record["fused"] = [{"chunkKey": k, "rrf": round(s, 6)} for k, s in fused]
        record["episodes"] = [
            {"episodeOrdinal": e.episode_ordinal, "score": round(e.score, 6), "chunkKeys": list(e.chunk_keys)}
            for e in episodes
        ]
        return episodes

    # ── ④ ──────────────────────────────────────────────────────────

    async def _verify(
        self,
        messages: list[str],
        query: str,
        episodes: list[EpisodeEvidence],
        deadline_at: int,
        tracer: TraceRecorder,
    ) -> dict[int, str]:
        models = self._models()
        payload, labels = verify_payload(messages=messages, search_query=query, episodes=episodes)
        trace_input = {"request": payload, "labels": labels}
        start = self._clock()
        try:
            async with self._stage(t.STAGE_VERIFY):
                reply = await self._llm.respond(
                    call="verify",
                    model=models.verify_model,
                    effort=models.verify_effort,
                    instructions=self._settings.verify_prompt,
                    data=payload,
                    schema_name=VERIFY_SCHEMA_NAME,
                    schema=verify_schema(list(labels)),
                    timeout_s=self._settings.timeouts.verify_s,
                    deadline_at_ms=deadline_at,
                    validate=parse_verify,
                )
        except Exception as exc:
            tracer.generation(
                TRACE_VERIFY,
                input=trace_input,
                output=None,
                model=models.verify_model,
                usage=None,
                start=start,
                end=self._clock(),
                prompt_hash=self._verify_hash,
                level="ERROR",
                status_message=_reason(exc),
            )
            raise
        resolution = resolve_verdicts(reply.value, list(labels))
        tracer.generation(
            TRACE_VERIFY,
            input=trace_input,
            output={
                "response": dict(reply.raw),
                "verdicts": [
                    {"label": label, "episodeOrdinal": labels[label], "verdict": verdict}
                    for label, verdict in resolution.by_label.items()
                ],
                "dropped": resolution.dropped,
            },
            model=models.verify_model,
            usage=_usage(reply.usage),
            start=start,
            end=self._clock(),
            prompt_hash=self._verify_hash,
        )
        return {labels[label]: verdict for label, verdict in resolution.by_label.items()}


def _reason(exc: BaseException) -> str:
    """트레이스 상태 문구 — 클래스 이름과 닫힌 이유 코드만(본문·키 없음)."""
    reason = getattr(exc, "reason", None) or getattr(exc, "op", None)
    return f"{type(exc).__name__}:{reason}" if isinstance(reason, str) else type(exc).__name__
