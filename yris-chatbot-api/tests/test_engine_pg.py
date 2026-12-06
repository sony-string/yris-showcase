"""실 PG 근거 뷰로 엔진 읽기 경로를 시험한다(마커 `pg`, SPEC-FDH-112-engine §4.3
케이스 14·15·17·26·28·31·34·35).

DB 준비: `uv run python -m evalset.pgload --dsn $YRIS_TEST_PG_DSN --migrations <guide-generator>/migrations
--chatbot-password chatbot-fdh255-pg-test`(로컬 전용). 엔진은 `chatbot_api` 계정으로만 읽는다.
"""

from __future__ import annotations

import asyncio
import contextlib
import hashlib
import json
import time
from collections.abc import AsyncIterator, Iterator

import psycopg
import pytest
from app.episode_recall.engine import telemetry as t
from app.episode_recall.engine.db import AnimeTitles, DbTimeout, PgCorpusSource
from app.episode_recall.engine_port import CorpusUnavailable
from evalset.pgload import SeedChunk, insert_anime, insert_chunks, insert_glossary, purge_anime

from tests.support.engine_fakes import FakeOpenAI, build_rig
from tests.support.fakes import RecordingMetrics
from tests.support.pg import admin_conn, next_anime_id, open_source

pytestmark = pytest.mark.pg

MODEL, DIM = "text-embedding-3-large", 3072


@pytest.fixture
def admin() -> Iterator[psycopg.Connection]:
    with admin_conn() as conn:
        yield conn


@pytest.fixture
def anime(admin: psycopg.Connection) -> Iterator[int]:
    anime_id = next_anime_id()
    purge_anime(admin, anime_id)
    yield anime_id
    purge_anime(admin, anime_id)


@contextlib.asynccontextmanager
async def pg_rig(metrics: RecordingMetrics | None = None, **pool: float) -> AsyncIterator:
    metrics = metrics or RecordingMetrics()
    source = await open_source(metrics, **pool)
    rig = build_rig(source=source, metrics=metrics)  # type: ignore[arg-type]
    try:
        yield rig
    finally:
        await rig.aclose()


def seed_small(admin: psycopg.Connection, anime_id: int, **overrides) -> list[SeedChunk]:
    chunks = [
        SeedChunk(1, 1, 1, "EVIDENCE-BODY Mira repairs the clockwork gate at dawn.", fold_key="a"),
        SeedChunk(1, 1, 1, "EVIDENCE-BODY Tobin doubts the mechanic.", fold_key="b"),
        SeedChunk(2, 1, 2, "EVIDENCE-BODY The baker bakes bread in the storm."),
        SeedChunk(3, 2, 1, "EVIDENCE-BODY Mira saves Tobin from the falling tower of gears."),
    ]
    insert_chunks(admin, anime_id, chunks)
    with admin.transaction():
        insert_glossary(admin, anime_id, [(f"{anime_id}:character:mira", "Mira", "미라")])
        insert_glossary(admin, anime_id, [(f"{anime_id}:character:old", "Old", "옛이름")], withdrawn=True)
        insert_anime(
            admin,
            anime_id,
            overrides.get("title_ko", "태엽 과수원"),
            overrides.get("title_english", "The Clockwork Orchard"),
        )
    return chunks


# ── 뷰 계약(케이스 34) ──────────────────────────────────────────────

VIEW_COLUMNS = {
    "v_recall_chunk": [
        ("anime_id", "bigint"),
        ("episode_ordinal", "integer"),
        ("season", "integer"),
        ("in_season_no", "integer"),
        ("block", "text"),
        ("chunk_key", "text"),
        ("chunk_text", "text"),
        ("model", "text"),
        ("dimension", "integer"),
        ("embedding", "vector"),
    ],
    "v_recall_glossary": [
        ("anime_id", "bigint"),
        ("entity_id", "text"),
        ("surface_en", "text"),
        ("display_ko", "text"),
    ],
    "v_recall_anime": [("anime_id", "bigint"), ("title_ko", "text"), ("title_english", "text")],
}


@pytest.mark.engine_case(34)
def test_view_columns_names_order_and_types_match_read_view_contract(admin) -> None:
    for view, expected in VIEW_COLUMNS.items():
        rows = admin.execute(
            "SELECT column_name, CASE WHEN data_type = 'USER-DEFINED' THEN udt_name ELSE data_type END"
            " FROM information_schema.columns WHERE table_schema = 'contract' AND table_name = %s"
            " ORDER BY ordinal_position",
            (view,),
        ).fetchall()
        assert rows == expected, view
    typmod = admin.execute(
        "SELECT format_type(atttypid, atttypmod) FROM pg_attribute"
        " WHERE attrelid = 'contract.v_recall_chunk'::regclass AND attname = 'embedding'"
    ).fetchone()[0]
    assert typmod == "vector(3072)"


@pytest.mark.engine_case(34)
async def test_every_read_shape_succeeds_as_chatbot_api(admin, anime) -> None:
    seed_small(admin, anime)
    metrics = RecordingMetrics()
    source = await open_source(metrics)
    try:
        fp = await source.fingerprint(anime, MODEL, DIM)
        rows = await source.corpus_rows(anime, MODEL, DIM)
        hits = await source.vector_top(anime, MODEL, DIM, [0.01] * DIM, 30)
        glossary = await source.glossary(anime)
        titles = await source.anime(anime)
    finally:
        await source.aclose()
    assert fp.count == 4 and len(fp.digest) == 32
    assert sorted((r.episode_ordinal, r.season, r.in_season_no) for r in rows) == [
        (1, 1, 1),
        (1, 1, 1),
        (2, 1, 2),
        (3, 2, 1),
    ]
    assert len(hits.hits) == 4 and hits.hits == sorted(hits.hits, key=lambda h: h[1])
    assert [(g.surface_en, g.display_ko) for g in glossary] == [("Mira", "미라")]  # 철회 행 없음
    assert titles == AnimeTitles(title_english="The Clockwork Orchard")  # title_ko(TMDB)는 읽지 않는다


@pytest.mark.engine_case(34)
async def test_chatbot_role_cannot_read_source_tables(admin) -> None:
    with (
        psycopg.connect(
            **{
                k: v
                for k, v in (await _chatbot_kwargs()).items()
                if k in {"host", "port", "dbname", "user", "password"}
            }
        ) as conn,
        pytest.raises(psycopg.errors.InsufficientPrivilege),
    ):
        conn.execute("SELECT 1 FROM embedding LIMIT 1")


async def _chatbot_kwargs() -> dict:
    from app.episode_recall.engine.db import connection_kwargs

    from tests.support.pg import chatbot_db_config

    return connection_kwargs(chatbot_db_config(), sslmode="disable")


async def test_fingerprint_of_unknown_anime_is_zero_rows_and_empty_hash() -> None:
    source = await open_source(RecordingMetrics())
    try:
        fp = await source.fingerprint(next_anime_id(), MODEL, DIM)
    finally:
        await source.aclose()
    assert (fp.count, fp.digest) == (0, "")


@pytest.mark.engine_case(35)
async def test_fingerprint_orders_chunk_keys_by_bytes_not_db_collation(admin, anime) -> None:
    """지문 해시는 `chunk_key` 바이트 순(`COLLATE "C"`) — DB 기본 정렬(en_US 등)이 달라도 같은 판이면 같은 값.

    대소문자만 다른 두 키(`kB`·`ka`): 바이트 순은 `kB`가 앞(0x42 < 0x61), 사전 순(en_US)은 `ka`가 앞.
    """
    chunks = [
        SeedChunk(1, 1, 1, "EVIDENCE-BODY lower", fold_key="ka"),
        SeedChunk(1, 1, 1, "EVIDENCE-BODY upper", fold_key="kB"),
    ]
    insert_chunks(admin, anime, chunks)
    source = await open_source(RecordingMetrics())
    try:
        fp = await source.fingerprint(anime, MODEL, DIM)
    finally:
        await source.aclose()
    lower, upper = (c.chunk_key(anime) for c in chunks)
    assert upper < lower  # 바이트 순으로 kB 행이 앞
    joined = f"{upper}:1:1,{lower}:1:1"
    assert (fp.count, fp.digest) == (2, hashlib.md5(joined.encode()).hexdigest())


# ── 미지원 작품(케이스 14·15) ───────────────────────────────────────


@pytest.mark.engine_case(14)
async def test_rows_only_for_other_model_is_unsupported_without_ai_calls(admin, anime) -> None:
    insert_chunks(admin, anime, [SeedChunk(1, 1, 1, "EVIDENCE-BODY gate", model="gemini-embedding-001")])
    async with pg_rig() as rig:
        with pytest.raises(CorpusUnavailable):
            await rig.engine.run(rig.input(anime_id=anime), rig.tracer())
        assert rig.openai.requests == []


@pytest.mark.engine_case(15)
async def test_anime_without_rows_is_unsupported_without_ai_calls(anime) -> None:
    async with pg_rig() as rig:
        with pytest.raises(CorpusUnavailable):
            await rig.engine.run(rig.input(anime_id=anime), rig.tracer())
        assert rig.openai.requests == []


# ── 한 턴·캐시·회차 축(케이스 17·26·28) ────────────────────────────


@pytest.mark.engine_case(17)
@pytest.mark.engine_case(26)
async def test_axis_update_changes_fingerprint_reloads_and_converts_new_value(admin, anime) -> None:
    seed_small(admin, anime)
    async with pg_rig() as rig:
        rig.openai.verify_default = lambda data: [
            (c["label"], "supported" if "saves Tobin" in c["evidence"][0] else "insufficient")
            for c in data["candidates"]
        ]
        first = await rig.engine.run(
            rig.input("Mira saves Tobin from the tower", anime_id=anime), rig.tracer()
        )
        again = await rig.engine.run(rig.input("Mira saves Tobin", anime_id=anime), rig.tracer())
        assert first.candidates == again.candidates == [(2, 1)]
        assert rig.engine.cache.loads == 1  # 지문 같음 → 재적재 0
        admin.execute(
            "UPDATE episode_axis SET in_season_no = 9 WHERE anime_id = %s AND episode_ordinal = 3", (anime,)
        )
        changed = await rig.engine.run(rig.input("Mira saves Tobin", anime_id=anime), rig.tracer())
        assert changed.candidates == [(2, 9)]
        assert rig.engine.cache.loads == 2


@pytest.mark.engine_case(28)
async def test_chunk_without_vector_is_in_bm25_corpus_but_not_vector_path(admin, anime) -> None:
    insert_chunks(
        admin,
        anime,
        [
            SeedChunk(1, 1, 1, "EVIDENCE-BODY Mira repairs the gate.", fold_key="a"),
            SeedChunk(1, 1, 1, "EVIDENCE-BODY zeppelin lighthouse keeper", fold_key="b", vector=None),
        ],
    )
    source = await open_source(RecordingMetrics())
    try:
        rows = await source.corpus_rows(anime, MODEL, DIM)
        hits = await source.vector_top(anime, MODEL, DIM, [0.01] * DIM, 30)
    finally:
        await source.aclose()
    assert len(rows) == 2
    assert len(hits.hits) == 1
    assert ":a:" in hits.hits[0][0]  # 벡터 빈 청크(fold b)는 벡터 경로에서만 빠진다


async def test_full_turn_against_views_returns_candidates(admin, anime) -> None:
    seed_small(admin, anime)
    async with pg_rig() as rig:
        rig.openai.verify_default = lambda data: [
            (c["label"], "supported" if "repairs" in " ".join(c["evidence"]) else "insufficient")
            for c in data["candidates"]
        ]
        tracer = rig.tracer()
        outcome = await rig.engine.run(rig.input("미라가 문을 고쳤어", anime_id=anime, lang="ko"), tracer)
        assert outcome.candidates == [(1, 1)]
        assert rig.openai.topic_data()["anime"] == {"title_english": "The Clockwork Orchard"}
        assert "태엽 과수원" not in json.dumps(rig.openai.calls("topic")[-1], ensure_ascii=False)
        assert rig.openai.topic_data()["glossaryHints"] == [{"display_ko": "미라", "surface_en": "Mira"}]
        search = next(o for o in tracer.observations if o["body"]["name"] == "recall:search")["body"][
            "output"
        ]
        assert search["vector"]["statementMs"] > 0


@pytest.mark.engine_case(28)
async def test_full_turn_with_korean_title_only_passes_null_anime(admin, anime) -> None:
    seed_small(admin, anime, title_english=None)
    async with pg_rig() as rig:
        await rig.engine.run(rig.input("미라가 문을 고쳤어", anime_id=anime, lang="ko"), rig.tracer())
        assert rig.openai.topic_data()["anime"] is None
        assert "태엽 과수원" not in json.dumps(rig.openai.calls("topic")[-1], ensure_ascii=False)


# ── 풀·문장 시간 초과(케이스 31) ────────────────────────────────────


@pytest.mark.engine_case(31)
async def test_request_waits_pool_timeout_when_all_connections_are_busy(admin, anime) -> None:
    seed_small(admin, anime)
    metrics = RecordingMetrics()
    source: PgCorpusSource = await open_source(metrics, pool_size=8, pool_timeout_s=0.5)
    release = asyncio.Event()
    held = 0

    async def hold() -> None:
        nonlocal held
        async with source._pool.connection():
            held += 1
            await release.wait()

    holders = [asyncio.create_task(hold()) for _ in range(8)]
    for _ in range(100):
        if held == 8:
            break
        await asyncio.sleep(0.05)
    assert held == 8
    rig = build_rig(source=source, metrics=metrics)  # type: ignore[arg-type]
    started = time.perf_counter()
    with pytest.raises(Exception) as info:
        await rig.engine.run(rig.input(anime_id=anime), rig.tracer())
    elapsed = time.perf_counter() - started
    release.set()
    await asyncio.gather(*holders)
    await rig.aclose()
    assert type(info.value).__name__ == "PoolTimeout"
    assert 0.45 <= elapsed < 3
    assert rig.openai.requests == []


def _bulk_seed(admin: psycopg.Connection, anime_id: int, n: int) -> None:
    """서버 쪽에서 n청크를 만든다(원천 규칙 그대로, 벡터는 상수 배열)."""
    with admin.transaction():
        admin.execute(
            "INSERT INTO episode_axis (anime_id, episode_ordinal, season, in_season_no, source_revision)"
            " SELECT %s, g, 1, g, 'bulk' FROM generate_series(1, %s) g",
            (anime_id, n),
        )
        admin.execute(
            "INSERT INTO delta_version (anime_id, episode_ordinal, block, lane, version, max_episode_touched,"
            " body_hash) SELECT %s, g, 'episode-summary', 'canon', 1, g, 'h' FROM generate_series(1, %s) g",
            (anime_id, n),
        )
        admin.execute(
            "INSERT INTO delta_fact (delta_version_id, fold_key, kind)"
            " SELECT delta_version_id, 'f', 'new' FROM delta_version WHERE anime_id = %s",
            (anime_id,),
        )
        admin.execute(
            "INSERT INTO delta_active_pointer (anime_id, episode_ordinal, block, active_version)"
            " SELECT %s, g, 'episode-summary', 1 FROM generate_series(1, %s) g",
            (anime_id, n),
        )
        admin.execute(
            "INSERT INTO embedding (chunk_key, anime_id, source_kind, source_id, max_episode_touched,"
            " ordinal, chunk_text, model, dimension, embedding)"
            " SELECT 'bulk:' || %s || ':' || g, %s, 'delta', %s || ':' || g || ':episode-summary:f:h', g, 0,"
            " 'EVIDENCE-BODY chunk ' || g, %s, 3072, array_fill((g %% 7 + 1)::real, ARRAY[3072])::vector"
            " FROM generate_series(1, %s) g",
            (anime_id, anime_id, anime_id, MODEL, n),
        )


async def test_statement_timeout_raises_db_timeout_with_op_metric(admin, anime) -> None:
    _bulk_seed(admin, anime, 800)
    metrics = RecordingMetrics()
    source = await open_source(metrics, statement_timeout_s=0.001)
    try:
        with pytest.raises(DbTimeout) as info:
            await source.vector_top(anime, MODEL, DIM, [0.5] * DIM, 30)
    finally:
        await source.aclose()
    assert info.value.op == "vector"
    assert info.value.statement_ms is not None
    assert metrics.count(t.DB_TIMEOUT, op="vector") == 1


class _SlowVectorSource:
    """벡터 문장만 1ms 상한 풀로 보내는 대역 — 지문·코퍼스는 보통 상한."""

    def __init__(self, normal: PgCorpusSource, slow: PgCorpusSource) -> None:
        self._normal, self._slow = normal, slow

    def __getattr__(self, name: str):
        return getattr(self._normal, name)

    async def vector_top(self, *args):
        return await self._slow.vector_top(*args)

    async def aclose(self) -> None:
        await self._normal.aclose()
        await self._slow.aclose()


async def test_vector_timeout_still_records_search_span_with_statement_time(admin, anime) -> None:
    _bulk_seed(admin, anime, 800)
    metrics = RecordingMetrics()
    source = _SlowVectorSource(
        await open_source(metrics), await open_source(metrics, statement_timeout_s=0.001)
    )
    rig = build_rig(source=source, metrics=metrics)  # type: ignore[arg-type]
    tracer = rig.tracer()
    with pytest.raises(DbTimeout):
        await rig.engine.run(rig.input(anime_id=anime), tracer)
    await rig.aclose()
    span = next(o["body"] for o in tracer.observations if o["body"]["name"] == "recall:search")
    assert span["output"]["vector"]["timedOut"] is True
    assert span["output"]["vector"]["statementMs"] > 0
    assert span["output"]["error"] == "DbTimeout:vector"
    assert metrics.count(t.DB_TIMEOUT, op="vector") == 1
    assert rig.openai.count("verify") == 0


def test_fake_openai_default_is_offline() -> None:
    assert FakeOpenAI().requests == []
