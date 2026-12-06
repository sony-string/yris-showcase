"""엔진 시험 대역 — 가짜 OpenAI(HTTP 층)·메모리 근거 읽기·엔진 조립(SPEC-FDH-112-engine §4.3).

- `FakeOpenAI`: httpx `MockTransport` 처리기. 실제 `OpenAIClient`가 요청 본문을 만들고 응답을 해석하게
  두고 HTTP 응답만 각본대로 준다. 호출은 `topic`·`verify`·`embed`로 가르고 요청 본문을 모두 남긴다.
- `MemorySource`: `CorpusSource`의 메모리 구현. 지문·코사인 거리를 read-view §3.4와 같은 뜻으로 계산한다.
- 외부 호출 0 — 모든 시험 HTTP는 MockTransport 또는 로컬 소켓이다.
"""

from __future__ import annotations

import asyncio
import hashlib
import json
import math
import time
from collections import Counter, deque
from collections.abc import Callable, Iterable, Mapping, Sequence
from dataclasses import dataclass, field
from typing import Any

import httpx
from app.episode_recall.engine.cache import CorpusCache
from app.episode_recall.engine.config import ModelConfig, SearchConfig, TimeoutConfig, load_model_values
from app.episode_recall.engine.db import AnimeTitles, DbTimeout, VectorHits
from app.episode_recall.engine.engine import EngineSettings, RecallEngineImpl, cpu_executor
from app.episode_recall.engine.glossary import GlossaryRow
from app.episode_recall.engine.openai import OpenAIClient
from app.episode_recall.engine.search import ChunkRow, Fingerprint
from app.episode_recall.engine_port import RecallInput
from app.episode_recall.trace import MemoryTraceRecorder
from evalset import synthetic

from tests.support.fakes import RecordingMetrics
from tests.support.harness import ENGINE_API_KEY, ENGINE_DB_PASSWORD

API_KEY = ENGINE_API_KEY
DB_PASSWORD = ENGINE_DB_PASSWORD
EVIDENCE_MARK = "EVIDENCE-BODY"  # 로그 가드(tests/conftest.py)가 찾는 표지
CLUE_MARK = "CLUE-SUMMARY"
DIMENSION = 3072

# SPEC §3.9 초기값
SEARCH = SearchConfig(
    vector_top_k=30,
    bm25_top_k=30,
    fused_top_k=40,
    rrf_k=60,
    max_episodes=12,
    evidence_per_episode=3,
    bm25_k1=1.5,
    bm25_b=0.75,
)
TIMEOUTS = TimeoutConfig(topic_s=10, embed_s=5, verify_s=25, db_s=5)
CORPUS_MAX_BYTES = 201_326_592


def repo_models() -> ModelConfig:
    """레포의 `config/recall.toml` 값 그대로(파일이 깨지면 여기서 실패)."""
    from app.episode_recall.engine.config import CONFIG_PATH

    values, missing, invalid = load_model_values(CONFIG_PATH.read_text(encoding="utf-8"))
    assert not missing and not invalid
    return ModelConfig(**values)


# ── 가짜 OpenAI ──────────────────────────────────────────────────────


@dataclass
class Reply:
    status: int = 200
    body: Any = None
    headers: dict[str, str] = field(default_factory=dict)
    error: Exception | None = None  # httpx 예외를 던짐(연결 오류 등)
    delay: float = 0.0
    raw: bytes | None = None  # 본문을 그대로(깨진 JSON)


def responses_body(obj: Any = None, *, text: str | None = None, refusal: bool = False) -> dict[str, Any]:
    """Responses API 응답 모양 — reasoning 항목 + message 항목(파이프라인 실증 모양)."""
    if refusal:
        content = [{"type": "refusal", "refusal": "I can't help with that."}]
    else:
        content = [{"type": "output_text", "text": text if text is not None else json.dumps(obj)}]
    return {
        "id": "resp_test",
        "status": "completed",
        "output": [
            {"type": "reasoning", "id": "rs_test", "summary": []},
            {"type": "message", "id": "msg_test", "role": "assistant", "content": content},
        ],
        "usage": {"input_tokens": 120, "output_tokens": 30, "total_tokens": 150},
    }


def topic_reply(topic: str = "related", query: str = "", summary: str | None = None) -> Reply:
    if topic == "off_topic":
        query, summary = "", ""
    return Reply(
        body=responses_body(
            {"topic": topic, "searchQuery": query, "clueSummary": summary or f"{CLUE_MARK} 요약"}
        )
    )


def verify_reply(*pairs: tuple[str, str]) -> Reply:
    return Reply(body=responses_body({"episodes": [{"label": lab, "verdict": v} for lab, v in pairs]}))


def embed_reply(vector: Sequence[float]) -> Reply:
    return Reply(
        body={
            "object": "list",
            "data": [{"object": "embedding", "index": 0, "embedding": list(vector)}],
            "model": "text-embedding-3-large",
            "usage": {"prompt_tokens": 12, "total_tokens": 12},
        }
    )


# ④ 기본 응답 각본: 요청 데이터(`candidates[{label, evidence}]`) → (라벨, 판정) 목록
VerifyScript = Callable[[dict[str, Any]], list[tuple[str, str]]]


def all_insufficient(data: dict[str, Any]) -> list[tuple[str, str]]:
    return [(c["label"], "insufficient") for c in data["candidates"]]


@dataclass
class FakeOpenAI:
    """호출별 각본. 각본이 비면 기본 응답(주제 안·합성 임베딩·`verify_default`)."""

    query: str = "mechanic repairs the clockwork gate"
    verify_default: VerifyScript = all_insufficient
    queues: dict[str, deque[Reply]] = field(
        default_factory=lambda: {"topic": deque(), "verify": deque(), "embed": deque(), "judge": deque()}
    )
    requests: list[tuple[str, dict[str, Any]]] = field(default_factory=list)

    def script(self, call: str, *replies: Reply) -> FakeOpenAI:
        self.queues[call].extend(replies)
        return self

    def calls(self, call: str | None = None) -> list[dict[str, Any]]:
        return [body for name, body in self.requests if call is None or name == call]

    def count(self, call: str) -> int:
        return len(self.calls(call))

    def verify_data(self, index: int = -1) -> dict[str, Any]:
        """④ 요청의 데이터 필드(JSON)."""
        body = self.calls("verify")[index]
        return json.loads(body["input"][0]["content"][0]["text"])

    def topic_data(self, index: int = -1) -> dict[str, Any]:
        body = self.calls("topic")[index]
        return json.loads(body["input"][0]["content"][0]["text"])

    def _default(self, call: str, body: dict[str, Any]) -> Reply:
        if call == "topic":
            return topic_reply("related", self.query)
        if call == "embed":
            return embed_reply(synthetic.embed(body["input"], body["dimensions"]))
        data = json.loads(body["input"][0]["content"][0]["text"])
        if call == "judge":
            scores = [{"label": c["label"], "score": 1, "reason": "fake"} for c in data["candidates"]]
            return Reply(body=responses_body({"candidates": scores}))
        return verify_reply(*self.verify_default(data))

    async def handler(self, request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content)
        if request.url.path.endswith("/embeddings"):
            call = "embed"
        else:
            call = {"recall_topic": "topic", "recall_verify": "verify", "recall_judge": "judge"}[
                body["text"]["format"]["name"]
            ]
        self.requests.append((call, body))
        reply = self.queues[call].popleft() if self.queues[call] else self._default(call, body)
        if reply.delay:
            await asyncio.sleep(reply.delay)
        if reply.error is not None:
            raise reply.error
        if reply.raw is not None:
            return httpx.Response(reply.status, content=reply.raw, headers=reply.headers)
        return httpx.Response(reply.status, json=reply.body, headers=reply.headers)

    def transport(self) -> httpx.MockTransport:
        return httpx.MockTransport(self.handler)


# ── 메모리 근거 읽기 ─────────────────────────────────────────────────


@dataclass
class MemChunk:
    anime_id: int
    episode_ordinal: int
    season: int
    in_season_no: int
    chunk_key: str
    text: str
    model: str = "text-embedding-3-large"
    dimension: int = DIMENSION
    vector: list[float] | None = None
    embed: bool = True  # False면 벡터 빈 값(원천이 허용)

    def __post_init__(self) -> None:
        if self.vector is None and self.embed:
            self.vector = synthetic.embed(self.text, self.dimension)


def fingerprint_of(chunks: Iterable[MemChunk]) -> Fingerprint:
    """read-view §3.4 지문과 같은 뜻 — `concat_ws(':', chunk_key, season, in_season_no)`를 바이트 순.

    str 정렬은 코드 포인트 순 = UTF-8 바이트 순이라 SQL의 `ORDER BY chunk_key COLLATE "C"`와 같다.
    """
    rows = sorted(chunks, key=lambda c: c.chunk_key)
    if not rows:
        return Fingerprint(count=0, digest="")
    joined = ",".join(f"{c.chunk_key}:{c.season}:{c.in_season_no}" for c in rows)
    return Fingerprint(count=len(rows), digest=hashlib.md5(joined.encode()).hexdigest())


def _cosine_distance(a: Sequence[float], b: Sequence[float]) -> float:
    dot = sum(x * y for x, y in zip(a, b, strict=True))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(y * y for y in b))
    return 1 - dot / (na * nb)


@dataclass
class MemorySource:
    chunks: list[MemChunk] = field(default_factory=list)
    glossaries: dict[int, list[GlossaryRow]] = field(default_factory=dict)
    animes: dict[int, AnimeTitles] = field(default_factory=dict)
    calls: Counter[str] = field(default_factory=Counter)
    timeouts: set[str] = field(default_factory=set)  # 이 op는 DbTimeout
    closed: bool = False

    def _rows(self, anime_id: int, model: str, dimension: int) -> list[MemChunk]:
        return [
            c for c in self.chunks if c.anime_id == anime_id and c.model == model and c.dimension == dimension
        ]

    def _enter(self, op: str) -> None:
        self.calls[op] += 1
        if op in self.timeouts:
            raise DbTimeout(op)

    async def fingerprint(self, anime_id: int, model: str, dimension: int) -> Fingerprint:
        self._enter("fingerprint")
        return fingerprint_of(self._rows(anime_id, model, dimension))

    async def corpus_rows(self, anime_id: int, model: str, dimension: int) -> list[ChunkRow]:
        self._enter("corpus")
        return [
            ChunkRow(c.chunk_key, c.episode_ordinal, c.season, c.in_season_no, c.text)
            for c in self._rows(anime_id, model, dimension)
        ]

    async def vector_top(
        self, anime_id: int, model: str, dimension: int, vector: Sequence[float], limit: int
    ) -> VectorHits:
        started = time.perf_counter()
        self._enter("vector")
        scored = [
            (c.chunk_key, _cosine_distance(c.vector, vector))
            for c in self._rows(anime_id, model, dimension)
            if c.vector is not None
        ]
        scored.sort(key=lambda item: (item[1], item[0]))
        return VectorHits(hits=scored[:limit], statement_ms=(time.perf_counter() - started) * 1000)

    async def glossary(self, anime_id: int) -> list[GlossaryRow]:
        self._enter("glossary")
        return list(self.glossaries.get(anime_id, []))

    async def anime(self, anime_id: int) -> AnimeTitles | None:
        self._enter("anime")
        return self.animes.get(anime_id)

    async def aclose(self) -> None:
        self.closed = True


# ── 작은 가상 작품 코퍼스(엔진 시험 공용) ─────────────────────────────

ANIME = 7
TITLES = AnimeTitles(title_english="The Clockwork Orchard")


def chunk(anime_id: int, ordinal: int, season: int, number: int, idx: int, text: str, **kw: Any) -> MemChunk:
    key = f"process:embed:dim=3072,id={anime_id}:{ordinal}:episode-summary:f{idx}:h{ordinal},model=t3l"
    return MemChunk(anime_id, ordinal, season, number, key, text, **kw)


def small_corpus(anime_id: int = ANIME) -> list[MemChunk]:
    """시즌 2개·6화. 텍스트에는 로그 가드 표지(EVIDENCE-BODY)를 섞는다."""
    m = EVIDENCE_MARK
    return [
        chunk(anime_id, 1, 1, 1, 1, f"{m} Mira repairs the clockwork gate of the orchard at dawn."),
        chunk(anime_id, 1, 1, 1, 2, f"{m} Tobin watches the gate and doubts the mechanic."),
        chunk(anime_id, 2, 1, 2, 1, f"{m} A storm breaks the windmill; the baker bakes bread for all."),
        chunk(anime_id, 3, 1, 3, 1, f"{m} Mira saves Tobin from the collapsing tower of gears."),
        chunk(anime_id, 3, 1, 3, 2, f"{m} The tower of gears falls into the river."),
        chunk(anime_id, 4, 2, 1, 1, f"{m} The wizard duels Captain Hale on the bridge of lanterns."),
        chunk(anime_id, 5, 2, 2, 1, f"{m} Mira repairs the clockwork gate again after the flood."),
        chunk(anime_id, 6, 2, 3, 1, f"{m} The archivist reads the forbidden ledger in the library."),
    ]


def small_source(anime_id: int = ANIME) -> MemorySource:
    return MemorySource(
        chunks=small_corpus(anime_id),
        glossaries={
            anime_id: [
                GlossaryRow("7:character:mira", "Mira", "미라"),
                GlossaryRow("7:character:tobin", "Tobin", "토빈"),
                GlossaryRow("7:character:hale", "Captain Hale", "헤일 대장"),
            ]
        },
        animes={anime_id: TITLES},
    )


# ── 엔진 조립 ────────────────────────────────────────────────────────


@dataclass
class FakeClock:
    """벽시계(ms)와 잠들기 기록 — 재시도 대기를 실제로 기다리지 않는다."""

    now_ms: int = 1_800_000_000_000
    slept: list[float] = field(default_factory=list)

    def ms(self) -> int:
        return self.now_ms

    async def sleep(self, seconds: float) -> None:
        self.slept.append(seconds)
        self.now_ms += round(seconds * 1000)


@dataclass
class EngineRig:
    engine: RecallEngineImpl
    openai: FakeOpenAI
    source: MemorySource
    metrics: RecordingMetrics
    clock: FakeClock
    http: httpx.AsyncClient

    def tracer(self) -> MemoryTraceRecorder:
        return MemoryTraceRecorder(self.metrics)

    def input(
        self,
        text: str = "Mira repairs the gate",
        *,
        utterances: Sequence[str] = (),
        lang: str = "en",
        anime_id: int = ANIME,
        turn: int | None = None,
        deadline_in_s: float = 45.0,
    ) -> RecallInput:
        return RecallInput(
            anime_id=anime_id,
            lang=lang,  # type: ignore[arg-type]
            text=text,
            utterances=list(utterances),
            turn=turn if turn is not None else len(utterances) + 1,
            deadline_at=self.clock.now_ms + round(deadline_in_s * 1000),
        )

    async def aclose(self) -> None:
        await self.engine.aclose()
        await self.http.aclose()


def build_rig(
    *,
    source: MemorySource | None = None,
    openai: FakeOpenAI | None = None,
    search: SearchConfig = SEARCH,
    timeouts: TimeoutConfig = TIMEOUTS,
    max_bytes: int = CORPUS_MAX_BYTES,
    topic_prompt: str | None = None,
    verify_prompt: str | None = None,
    metrics: RecordingMetrics | None = None,
    builder: Any = None,
) -> EngineRig:
    source = source if source is not None else small_source()
    openai = openai or FakeOpenAI()
    metrics = metrics or RecordingMetrics()
    clock = FakeClock()
    http = httpx.AsyncClient(transport=openai.transport())
    client = OpenAIClient(API_KEY, http=http, metrics=metrics, clock_ms=clock.ms, sleep=clock.sleep)
    executor = cpu_executor()
    settings_kwargs: dict[str, Any] = {}
    if topic_prompt is not None:
        settings_kwargs["topic_prompt"] = topic_prompt
    if verify_prompt is not None:
        settings_kwargs["verify_prompt"] = verify_prompt
    cache_kwargs: dict[str, Any] = {}
    if builder is not None:
        cache_kwargs["builder"] = builder
    engine = RecallEngineImpl(
        settings=EngineSettings(models=repo_models(), search=search, timeouts=timeouts, **settings_kwargs),
        llm=client,
        embedder=client,
        source=source,
        cache=CorpusCache(max_bytes=max_bytes, metrics=metrics, executor=executor, **cache_kwargs),
        metrics=metrics,
        executor=executor,
    )
    return EngineRig(engine=engine, openai=openai, source=source, metrics=metrics, clock=clock, http=http)


def by_episode(source: MemorySource, table: Mapping[int, str]) -> VerifyScript:
    """회차 → 판정 표를 ④ 각본으로. 후보의 첫 근거 본문으로 회차를 찾는다(요청에는 회차 번호가 없다)."""
    ordinal_of = {c.text: c.episode_ordinal for c in source.chunks}

    def script(data: dict[str, Any]) -> list[tuple[str, str]]:
        return [
            (c["label"], table.get(ordinal_of[c["evidence"][0]], "insufficient")) for c in data["candidates"]
        ]

    return script
