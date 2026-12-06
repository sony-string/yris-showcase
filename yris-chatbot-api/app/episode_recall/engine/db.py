"""근거 뷰 읽기 — `yris_guide_gen.contract.v_recall_*`(read-view §3.4 읽기 모양, LD-6·LD-7).

- 계정 `chatbot_api`(infra 주입 `DB_USERNAME`)는 세 뷰 SELECT만 있다. 접속 옵션은 `sslmode=require`,
  `default_transaction_read_only=on`, 문장 상한 `statement_timeout`(§3.8 5초, 재시도 없음).
- 풀: 크기 `YRIS_RECALL_DB_POOL_SIZE`(api 동시 작업 수와 같음), 최소 0 — `create_engine`은 DB에 접속하지
  않는다(§3.1). 연결 대기가 `YRIS_RECALL_DB_POOL_TIMEOUT_S`를 넘으면 예외.
- 작업 하나는 연결을 한 번에 하나만 쓴다(문장마다 빌리고 돌려준다).
- 문장 시간 초과는 지표 `yris.recall.engine.db.timeout{op}`를 올리고 `DbTimeout`으로 알린다.
"""

from __future__ import annotations

import math
import time
from collections.abc import Sequence
from dataclasses import dataclass
from typing import Any, Protocol

from psycopg import errors as pg_errors
from psycopg_pool import AsyncConnectionPool

from app.episode_recall.engine import telemetry as t
from app.episode_recall.engine.config import DbConfig
from app.episode_recall.engine.glossary import GlossaryRow
from app.episode_recall.engine.search import ChunkRow, Fingerprint
from app.episode_recall.obs.metrics import Metrics

# read-view §3.4 — 지문. 조건에 맞는 행이 없으면 (0, NULL) → 해시는 빈 값.
# 정렬은 `COLLATE "C"`(바이트 순) — DB 기본 정렬 규칙과 무관하게 같은 판이면 같은 해시(engine §6, 케이스 35).
SQL_FINGERPRINT = (
    "SELECT count(*),"
    " md5(string_agg(concat_ws(':', chunk_key, season, in_season_no), ','"
    ' ORDER BY chunk_key COLLATE "C"))'
    " FROM contract.v_recall_chunk WHERE anime_id = %s AND model = %s AND dimension = %s"
)
# BM25 코퍼스 — embedding 열을 뺀다(캐시에 벡터를 두지 않음).
SQL_CORPUS = (
    "SELECT chunk_key, episode_ordinal, season, in_season_no, chunk_text"
    " FROM contract.v_recall_chunk WHERE anime_id = %s AND model = %s AND dimension = %s"
)
# 벡터 상위 k — 코사인 거리 오름차순. 벡터가 빈 청크는 이 경로에서만 빠진다.
SQL_VECTOR = (
    "SELECT chunk_key, embedding <=> %s::vector AS distance"
    " FROM contract.v_recall_chunk"
    " WHERE anime_id = %s AND model = %s AND dimension = %s AND embedding IS NOT NULL"
    " ORDER BY distance LIMIT %s"
)
SQL_GLOSSARY = "SELECT entity_id, surface_en, display_ko FROM contract.v_recall_glossary WHERE anime_id = %s"
# 영어 제목(AniList)만 — title_ko는 TMDB 값이라 읽지 않는다(TMDB 약관이 AI 입력을 금지, 표시 전용).
SQL_ANIME = "SELECT title_english FROM contract.v_recall_anime WHERE anime_id = %s"


class DbTimeout(Exception):
    """문장이 `statement_timeout`에 걸림. `statement_ms`는 걸리기까지 걸린 시간(벡터 문장만 채움)."""

    def __init__(self, op: str) -> None:
        self.op = op
        self.statement_ms: float | None = None
        super().__init__(op)


@dataclass(frozen=True)
class AnimeTitles:
    title_english: str | None


@dataclass(frozen=True)
class VectorHits:
    hits: list[tuple[str, float]]  # (chunk_key, 코사인 거리) 거리 오름차순
    statement_ms: float


class CorpusSource(Protocol):
    """엔진이 보는 근거 읽기 경계. 운영은 `PgCorpusSource`, 결정적 시험은 메모리 대역."""

    async def fingerprint(self, anime_id: int, model: str, dimension: int) -> Fingerprint: ...
    async def corpus_rows(self, anime_id: int, model: str, dimension: int) -> list[ChunkRow]: ...
    async def vector_top(
        self, anime_id: int, model: str, dimension: int, vector: Sequence[float], limit: int
    ) -> VectorHits: ...
    async def glossary(self, anime_id: int) -> list[GlossaryRow]: ...
    async def anime(self, anime_id: int) -> AnimeTitles | None: ...
    async def aclose(self) -> None: ...


def vector_literal(vector: Sequence[float]) -> str:
    return "[" + ",".join(repr(float(v)) for v in vector) + "]"


def connection_kwargs(config: DbConfig, *, sslmode: str = "require") -> dict[str, Any]:
    """접속 옵션(§3.9). `sslmode`는 운영에서 require 고정 — 인자는 TLS 없는 로컬 시험 PG용이다."""
    statement_ms = max(1, round(config.statement_timeout_s * 1000))
    return {
        "host": config.host,
        "port": config.port,
        "dbname": config.name,
        "user": config.username,
        "password": config.password,
        "sslmode": sslmode,
        "application_name": "yris-chatbot-api",
        # libpq 접속 상한(정수 초, 최소 2) — 풀 대기 상한보다 길 이유가 없다
        "connect_timeout": max(2, math.ceil(config.pool_timeout_s)),
        "options": f"-c statement_timeout={statement_ms} -c default_transaction_read_only=on",
        "autocommit": True,
    }


class PgCorpusSource:
    def __init__(self, config: DbConfig, metrics: Metrics, *, sslmode: str = "require") -> None:
        self._metrics = metrics
        self._timeout = config.pool_timeout_s
        self._pool = AsyncConnectionPool(
            kwargs=connection_kwargs(config, sslmode=sslmode),
            min_size=0,
            max_size=config.pool_size,
            timeout=config.pool_timeout_s,
            open=False,
            name="recall-corpus",
        )

    def __repr__(self) -> str:
        return "PgCorpusSource()"

    async def open(self) -> None:
        """풀 가동(최소 0이라 접속은 없음)."""
        await self._pool.open(wait=False)

    async def aclose(self) -> None:
        await self._pool.close()

    async def _fetch(self, op: str, sql: str, params: Sequence[Any]) -> list[tuple[Any, ...]]:
        async with self._pool.connection(timeout=self._timeout) as conn:
            try:
                cursor = await conn.execute(sql, params)
                return await cursor.fetchall()
            except pg_errors.QueryCanceled:
                self._metrics.increment(t.DB_TIMEOUT, {"op": op})
                raise DbTimeout(op) from None

    async def fingerprint(self, anime_id: int, model: str, dimension: int) -> Fingerprint:
        rows = await self._fetch("fingerprint", SQL_FINGERPRINT, (anime_id, model, dimension))
        count, digest = rows[0]
        return Fingerprint(count=int(count), digest=digest or "")

    async def corpus_rows(self, anime_id: int, model: str, dimension: int) -> list[ChunkRow]:
        rows = await self._fetch("corpus", SQL_CORPUS, (anime_id, model, dimension))
        return [ChunkRow(k, int(o), int(s), int(n), text) for k, o, s, n, text in rows]

    async def vector_top(
        self, anime_id: int, model: str, dimension: int, vector: Sequence[float], limit: int
    ) -> VectorHits:
        started = time.perf_counter()
        try:
            rows = await self._fetch(
                "vector", SQL_VECTOR, (vector_literal(vector), anime_id, model, dimension, limit)
            )
        except DbTimeout as exc:
            exc.statement_ms = (time.perf_counter() - started) * 1000
            raise
        elapsed_ms = (time.perf_counter() - started) * 1000
        return VectorHits(hits=[(k, float(d)) for k, d in rows], statement_ms=elapsed_ms)

    async def glossary(self, anime_id: int) -> list[GlossaryRow]:
        rows = await self._fetch("glossary", SQL_GLOSSARY, (anime_id,))
        return [GlossaryRow(entity_id=e, surface_en=s, display_ko=d) for e, s, d in rows]

    async def anime(self, anime_id: int) -> AnimeTitles | None:
        rows = await self._fetch("anime", SQL_ANIME, (anime_id,))
        if not rows:
            return None
        (title_english,) = rows[0]
        return AnimeTitles(title_english=title_english)


__all__ = [
    "AnimeTitles",
    "CorpusSource",
    "DbTimeout",
    "PgCorpusSource",
    "VectorHits",
    "connection_kwargs",
    "vector_literal",
]
