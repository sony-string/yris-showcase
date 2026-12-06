"""`-m pg` 챗봇 근거 뷰(0184) 실 PG 시험 — SPEC-FDH-112-read-view §4 케이스 5~30(FDH-254).

원천 행은 superuser로 넣고, 권한 시험의 조회는 운영과 같은 이름의 role(`chatbot_api`)로 돈다
(`tests/support/recall_views.py` 머리말). delta id는 정본 `delta_id_for`로 만들어 넣는다 — 뷰가 SQL로
다시 만드는 규칙과 파이썬 규칙이 갈리면 여기서 0행으로 드러난다.

규모 시험(케이스 31·32)은 `test_pg_recall_views_scale.py`. YRIS_TEST_PG_DSN 미설정 시 전량 skip.
"""

from __future__ import annotations

import hashlib
import os

import pytest

from tests.support.recall_views import (
    EMBED_DIM,
    EMBED_MODEL,
    FINGERPRINT_SQL,
    RECALL_VIEWS,
    delta_id,
    insert_anime,
    insert_axis,
    insert_embedding,
    insert_glossary,
    insert_version,
    point,
    recall_migration_sql,
    reset_and_apply,
    vector_literal,
)

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")

A = 910001  # 작품 A
B = 910002  # 작품 B
BLOCK = "episode-summary"
ALL_BLOCKS = (
    "episode-summary", "character-graph", "season-summary", "clue-board", "timeline",
    "music-releases", "world-memo", "battle-record", "deduction-board", "ability-table",
)

_CHUNK_COLUMNS = (
    "anime_id, episode_ordinal, season, in_season_no, block, chunk_key, chunk_text, model, dimension"
)


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 챗봇 근거 뷰 실 PG 시험 skip")
    psycopg = pytest.importorskip("psycopg")
    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        reset_and_apply(cur)
    yield conn
    with conn.cursor() as cur:
        cur.execute("RESET ROLE;")
    conn.close()


def _chunks(cur, where: str = "TRUE", params: tuple = ()) -> list[tuple]:
    cur.execute(
        f"SELECT {_CHUNK_COLUMNS} FROM contract.v_recall_chunk WHERE {where} ORDER BY chunk_key",
        params,
    )
    return cur.fetchall()


def _chunk_keys(cur, where: str = "TRUE", params: tuple = ()) -> list[str]:
    return [row[5] for row in _chunks(cur, where, params)]


def _fact(cur, anime_id: int, episode: int, block: str, fold: str, body_hash: str, key: str, **kw) -> None:
    """활성 판 1개(사실 1개) + 그 사실의 임베딩 1행 — 가장 흔한 모양."""
    insert_version(cur, anime_id, episode, block, version=1, body_hash=body_hash, fold_keys=(fold,))
    source = delta_id(anime_id, episode, block, fold, body_hash)
    insert_embedding(cur, key, anime_id=anime_id, source_id=source, **kw)


# ── §2.1 근거 청크 뷰 ─────────────────────────────────────────────────


def test_chunk_view_emits_only_the_active_version(pg_conn) -> None:
    """케이스 5 — 판 1과 판 2(활성)의 청크가 모두 있어도 판 2 청크만 나온다."""
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 1, 1, 1)
        insert_version(cur, A, 1, BLOCK, version=1, body_hash="h1", fold_keys=("f1",))
        insert_version(cur, A, 1, BLOCK, version=2, body_hash="h2", fold_keys=("f2",))
        insert_embedding(cur, "k-v1", anime_id=A, source_id=delta_id(A, 1, BLOCK, "f1", "h1"))
        insert_embedding(cur, "k-v2", anime_id=A, source_id=delta_id(A, 1, BLOCK, "f2", "h2"))
        assert _chunk_keys(cur) == ["k-v2"]


def test_chunk_view_follows_a_pointer_rolled_back_to_version_one(pg_conn) -> None:
    """케이스 6 — 포인터를 판 1로 옮기면 판 1 청크만 나온다."""
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 1, 1, 1)
        insert_version(cur, A, 1, BLOCK, version=1, body_hash="h1", fold_keys=("f1",))
        insert_version(cur, A, 1, BLOCK, version=2, body_hash="h2", fold_keys=("f2",))
        insert_embedding(cur, "k-v1", anime_id=A, source_id=delta_id(A, 1, BLOCK, "f1", "h1"))
        insert_embedding(cur, "k-v2", anime_id=A, source_id=delta_id(A, 1, BLOCK, "f2", "h2"))
        point(cur, A, 1, BLOCK, 1)
        assert _chunk_keys(cur) == ["k-v1"]


def test_two_facts_with_the_same_fold_key_yield_one_chunk_row(pg_conn) -> None:
    """케이스 7 — 한 판에 fold_key가 같은 사실 2개, 청크 1개 → 1행(청크와 사실을 곱하지 않는다)."""
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 1, 1, 1)
        insert_version(cur, A, 1, BLOCK, version=1, body_hash="h1", fold_keys=("same", "same"))
        insert_embedding(cur, "k-same", anime_id=A, source_id=delta_id(A, 1, BLOCK, "same", "h1"))
        assert _chunk_keys(cur) == ["k-same"]


def test_a_split_fact_yields_one_row_per_chunk_ordinal(pg_conn) -> None:
    """케이스 8 — 한 사실에 `ordinal` 0·1 → 2행."""
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 1, 1, 1)
        insert_version(cur, A, 1, BLOCK, version=1, body_hash="h1", fold_keys=("f1",))
        source = delta_id(A, 1, BLOCK, "f1", "h1")
        insert_embedding(cur, "k-ord0", anime_id=A, source_id=source, ordinal=0)
        insert_embedding(cur, "k-ord1", anime_id=A, source_id=source, ordinal=1)
        assert _chunk_keys(cur) == ["k-ord0", "k-ord1"]


def test_two_embedding_models_yield_two_rows_and_the_model_filter_one(pg_conn) -> None:
    """케이스 9 — 같은 사실에 모델 2종 → 2행, `model`로 거르면 1행(뷰는 모델로 거르지 않는다)."""
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 1, 1, 1)
        insert_version(cur, A, 1, BLOCK, version=1, body_hash="h1", fold_keys=("f1",))
        source = delta_id(A, 1, BLOCK, "f1", "h1")
        insert_embedding(cur, "k-m1", anime_id=A, source_id=source, model=EMBED_MODEL)
        insert_embedding(cur, "k-m2", anime_id=A, source_id=source, model="text-embedding-3-large")
        assert _chunk_keys(cur) == ["k-m1", "k-m2"]
        assert _chunk_keys(cur, "model = %s", (EMBED_MODEL,)) == ["k-m1"]


def test_a_compacted_memory_row_is_never_a_recall_chunk(pg_conn) -> None:
    """케이스 10 — `compacted-memory` 행은 원천 id가 활성 delta id와 같아도 0행."""
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 1, 1, 1)
        insert_version(cur, A, 1, BLOCK, version=1, body_hash="h1", fold_keys=("f1",))
        insert_embedding(
            cur, "k-recap", anime_id=A, source_id=delta_id(A, 1, BLOCK, "f1", "h1"),
            source_kind="compacted-memory",
        )
        insert_embedding(
            cur, "k-recap-2", anime_id=A, source_id="recap:1-3@v1", source_kind="compacted-memory"
        )
        assert _chunks(cur) == []


@pytest.mark.parametrize("body_hash", [None, ""], ids=["hash_null", "hash_empty"])
def test_an_active_version_without_body_hash_emits_no_chunk(pg_conn, body_hash) -> None:
    """케이스 11 — 활성 판의 `body_hash`가 비었으면 delta id가 없어 그 판 0행."""
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 1, 1, 1)
        insert_version(cur, A, 1, BLOCK, version=1, body_hash=body_hash, fold_keys=("f1",))
        # 해시 자리가 빈 채로 이어 붙인 id — 정본 규칙은 이 id를 만들지 않는다(delta_id_for가 거부).
        insert_embedding(cur, "k-nohash", anime_id=A, source_id=f"{A}:1:{BLOCK}:f1:")
        assert _chunks(cur) == []


@pytest.mark.parametrize(
    "review_state",
    ["no_view_row", "draft", "isolation_marker"],
    ids=["no_view_row", "draft", "isolation_marker"],
)
def test_unreviewed_episodes_still_supply_chunks(pg_conn, review_state) -> None:
    """케이스 12(PRD EV-6) — 뷰 판이 없는 회차 / draft / isolation_marker 있음 → 셋 다 청크가 나온다."""
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 1, 1, 1)
        _fact(cur, A, 1, BLOCK, "f1", "h1", "k-unreviewed")
        if review_state != "no_view_row":
            cur.execute(
                "INSERT INTO materialized_view (anime_id, boundary_n, lang, block_type, status, input_hash,"
                " isolation_marker) VALUES (%s, 1, 'ko', %s, 'draft', 'ih', %s)",
                (A, BLOCK, "quarantine" if review_state == "isolation_marker" else None),
            )
        assert _chunk_keys(cur) == ["k-unreviewed"]


def test_no_progress_lane_or_block_bound_applies(pg_conn) -> None:
    """케이스 13 — filler 판, 블록 10종, `max_episode_touched`가 회차보다 큰 사실이 모두 나온다."""
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 3, 1, 3)
        for index, block in enumerate(ALL_BLOCKS):
            insert_version(
                cur, A, 3, block, version=1, body_hash=f"h{index}", fold_keys=(f"f{index}",),
                lane="filler" if index % 2 else "canon", max_episode_touched=50,
            )
            insert_embedding(
                cur, f"k-{index:02d}", anime_id=A, source_id=delta_id(A, 3, block, f"f{index}", f"h{index}"),
                max_episode_touched=50,
            )
        rows = _chunks(cur)
    assert len(rows) == 10
    assert {row[4] for row in rows} == set(ALL_BLOCKS)


@pytest.mark.parametrize(
    "axis",
    [(None, 2), (2, None), "missing"],
    ids=["season_null", "in_season_no_null", "axis_row_missing"],
)
def test_an_episode_without_a_season_tuple_emits_no_chunk(pg_conn, axis) -> None:
    """케이스 14(ARCH LD-8) — `season` 빈 값 / `in_season_no` 빈 값 / 축 행 없음 → 그 회차 0행."""
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 1, 1, 1)  # 대조 회차 — 축이 온전하면 나온다
        _fact(cur, A, 1, BLOCK, "f1", "h1", "k-ok")
        if axis != "missing":
            insert_axis(cur, A, 2, *axis)
        _fact(cur, A, 2, BLOCK, "f2", "h2", "k-no-season")
        assert _chunk_keys(cur) == ["k-ok"]


def test_a_reextracted_block_is_empty_until_the_new_version_is_embedded(pg_conn) -> None:
    """케이스 15 — 본문 해시가 다른 새 판으로 포인터 전환: 새 임베딩 전 0행, 후 새 청크만."""
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 1, 1, 1)
        _fact(cur, A, 1, BLOCK, "f1", "h-old", "k-old")
        assert _chunk_keys(cur) == ["k-old"]
        insert_version(cur, A, 1, BLOCK, version=2, body_hash="h-new", fold_keys=("f1",))
        assert _chunks(cur, "anime_id = %s AND episode_ordinal = 1 AND block = %s", (A, BLOCK)) == []
        insert_embedding(cur, "k-new", anime_id=A, source_id=delta_id(A, 1, BLOCK, "f1", "h-new"))
        assert _chunk_keys(cur) == ["k-new"]


def test_chunk_values_come_straight_from_their_sources(pg_conn) -> None:
    """케이스 16(ARCH LD-8) — 시즌·시즌 내 회차는 축 값, 블록은 판 값, 본문·벡터는 원천 값 그대로."""
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 27, 2, 3)
        insert_version(cur, A, 27, "world-memo", version=1, body_hash="h27", fold_keys=("wall",))
        insert_embedding(
            cur, "k-27", anime_id=A, source_id=delta_id(A, 27, "world-memo", "wall", "h27"),
            chunk_text="벽 안쪽 사람들은 거인을 두려워한다.", seed=27,
        )
        assert _chunks(cur) == [
            (A, 27, 2, 3, "world-memo", "k-27", "벽 안쪽 사람들은 거인을 두려워한다.", EMBED_MODEL, EMBED_DIM)
        ]
        cur.execute(
            "SELECT r.embedding::text = e.embedding::text, r.embedding IS NOT NULL"
            " FROM contract.v_recall_chunk r JOIN embedding e USING (chunk_key)"
        )
        assert cur.fetchall() == [(True, True)]


def test_the_anime_filter_isolates_one_work(pg_conn) -> None:
    """케이스 17(PRD EV-5) — 작품 A·B가 있어도 `anime_id` = A면 A 행만."""
    with pg_conn.cursor() as cur:
        for anime in (A, B):
            insert_axis(cur, anime, 1, 1, 1)
            _fact(cur, anime, 1, BLOCK, "f1", "h1", f"k-{anime}")
        rows = _chunks(cur, "anime_id = %s", (A,))
    assert [(row[0], row[5]) for row in rows] == [(A, f"k-{A}")]


# ── §3.1 열 계약 ─────────────────────────────────────────────────────

_COLUMN_CONTRACT = {
    "v_recall_chunk": [
        ("anime_id", "bigint"), ("episode_ordinal", "integer"), ("season", "integer"),
        ("in_season_no", "integer"), ("block", "text"), ("chunk_key", "text"), ("chunk_text", "text"),
        ("model", "text"), ("dimension", "integer"), ("embedding", "vector(3072)"),
    ],
    "v_recall_glossary": [
        ("anime_id", "bigint"), ("entity_id", "text"), ("surface_en", "text"), ("display_ko", "text"),
    ],
    "v_recall_anime": [("anime_id", "bigint"), ("title_ko", "text"), ("title_english", "text")],
}
_NEVER_NULL = {
    "v_recall_chunk": (
        "anime_id", "episode_ordinal", "season", "in_season_no", "block", "chunk_key", "chunk_text",
        "model", "dimension",
    ),
    "v_recall_glossary": ("anime_id", "entity_id", "surface_en"),
    "v_recall_anime": ("anime_id",),
}


def test_view_columns_match_the_contract_and_never_null_columns_hold(pg_conn) -> None:
    """케이스 18 — 이름·순서·타입이 §3.1과 같고, 「빈 값 없음」 열에 빈 값이 0이다(키 유일 포함)."""
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 1, 1, 1)
        _fact(cur, A, 1, BLOCK, "f1", "h1", "k-vec", seed=1)
        insert_version(cur, A, 1, "timeline", version=1, body_hash="h2", fold_keys=("f2",))
        insert_embedding(cur, "k-novec", anime_id=A, source_id=delta_id(A, 1, "timeline", "f2", "h2"))
        insert_glossary(cur, A, f"{A}:character:eren", "Eren", None)
        insert_anime(cur, A, None, None)
        for view in RECALL_VIEWS:
            cur.execute(
                "SELECT a.attname, format_type(a.atttypid, a.atttypmod) FROM pg_attribute a"
                " WHERE a.attrelid = %s::regclass AND a.attnum > 0 AND NOT a.attisdropped"
                " ORDER BY a.attnum",
                (f"contract.{view}",),
            )
            assert cur.fetchall() == _COLUMN_CONTRACT[view], view
            null_checks = " + ".join(f"count(*) FILTER (WHERE {c} IS NULL)" for c in _NEVER_NULL[view])
            cur.execute(f"SELECT count(*), {null_checks} FROM contract.{view}")
            total, nulls = cur.fetchone()
            assert total > 0, view
            assert nulls == 0, view
        cur.execute("SELECT count(*) = count(DISTINCT chunk_key) FROM contract.v_recall_chunk")
        assert cur.fetchone() == (True,)
        cur.execute("SELECT count(*) = count(DISTINCT anime_id) FROM contract.v_recall_anime")
        assert cur.fetchone() == (True,)


# ── §2.2 글로서리 · §2.3 작품 ────────────────────────────────────────


def test_glossary_view_drops_only_withdrawn_entries(pg_conn) -> None:
    """케이스 19 — 철회 행, `display_ko` 빈 행, 용어 행 중 철회 행만 빠진다."""
    with pg_conn.cursor() as cur:
        insert_glossary(cur, A, f"{A}:character:gone", "Gone", "간", withdrawn=True)
        insert_glossary(cur, A, f"{A}:character:reiner", "Reiner", None)
        insert_glossary(cur, A, f"{A}:term:titan", "Titan", "거인", is_person=False)
        cur.execute(
            "SELECT anime_id, entity_id, surface_en, display_ko FROM contract.v_recall_glossary"
            " WHERE anime_id = %s ORDER BY entity_id",
            (A,),
        )
        assert cur.fetchall() == [
            (A, f"{A}:character:reiner", "Reiner", None),
            (A, f"{A}:term:titan", "Titan", "거인"),
        ]


def test_anime_view_keeps_a_work_with_empty_titles(pg_conn) -> None:
    """케이스 20 — 제목이 빈 작품도 1행, 빈 값 그대로."""
    with pg_conn.cursor() as cur:
        insert_anime(cur, A, None, None)
        insert_anime(cur, B, "진격의 거인", "Attack on Titan")
        cur.execute("SELECT anime_id, title_ko, title_english FROM contract.v_recall_anime ORDER BY anime_id")
        assert cur.fetchall() == [(A, None, None), (B, "진격의 거인", "Attack on Titan")]


# ── §2.4 권한 ────────────────────────────────────────────────────────


def _seed_readable_work(cur) -> None:
    insert_axis(cur, A, 1, 1, 1)
    insert_axis(cur, A, 2, 1, 2)
    _fact(cur, A, 1, BLOCK, "f1", "h1", "k1", seed=1)
    _fact(cur, A, 2, BLOCK, "f2", "h2", "k2", seed=2)
    insert_glossary(cur, A, f"{A}:character:eren", "Eren", "에렌")
    insert_anime(cur, A, "진격의 거인", "Attack on Titan")


def test_chatbot_role_runs_every_read_shape(pg_conn) -> None:
    """케이스 21 — `chatbot_api`로 §3.4 다섯 모양(지문 포함)이 전부 성공한다."""
    with pg_conn.cursor() as cur:
        _seed_readable_work(cur)
        cur.execute("SET ROLE chatbot_api;")
        cur.execute(
            "SELECT chunk_key, episode_ordinal FROM contract.v_recall_chunk"
            " WHERE anime_id = %s AND model = %s AND dimension = %s AND embedding IS NOT NULL"
            " ORDER BY embedding <=> %s::vector LIMIT %s",
            (A, EMBED_MODEL, EMBED_DIM, vector_literal(2), 30),
        )
        vector_top = cur.fetchall()
        cur.execute(
            "SELECT anime_id, episode_ordinal, season, in_season_no, block, chunk_key, chunk_text"
            " FROM contract.v_recall_chunk WHERE anime_id = %s AND model = %s AND dimension = %s",
            (A, EMBED_MODEL, EMBED_DIM),
        )
        corpus = cur.fetchall()
        cur.execute(FINGERPRINT_SQL, (A, EMBED_MODEL, EMBED_DIM))
        fingerprint = cur.fetchone()
        cur.execute(FINGERPRINT_SQL, (B, EMBED_MODEL, EMBED_DIM))
        empty_fingerprint = cur.fetchone()
        cur.execute("SELECT entity_id, display_ko FROM contract.v_recall_glossary WHERE anime_id = %s", (A,))
        glossary = cur.fetchall()
        cur.execute("SELECT title_ko, title_english FROM contract.v_recall_anime WHERE anime_id = %s", (A,))
        title = cur.fetchall()
        cur.execute("RESET ROLE;")
    assert vector_top == [("k2", 2), ("k1", 1)]  # 같은 벡터가 가장 가깝다
    assert len(corpus) == 2
    assert fingerprint[0] == 2 and len(fingerprint[1]) == 32
    assert empty_fingerprint == (0, None)  # 조건에 맞는 행이 없으면 행 수 0, 해시는 빈 값
    assert glossary == [(f"{A}:character:eren", "에렌")]
    assert title == [("진격의 거인", "Attack on Titan")]


def test_fingerprint_orders_chunk_keys_by_bytes(pg_conn) -> None:
    """케이스 21b — 대소문자만 다른 `chunk_key`(`kB`·`ka`)는 바이트 순으로 `kB`가 앞선다.

    DB 기본 정렬 규칙(en_US 등)은 `ka`를 앞에 두므로, `COLLATE "C"`가 빠지면 해시가 달라진다.
    """
    with pg_conn.cursor() as cur:
        insert_axis(cur, A, 1, 1, 1)
        insert_axis(cur, A, 2, 1, 2)
        _fact(cur, A, 1, BLOCK, "f1", "h1", "kB")
        _fact(cur, A, 2, BLOCK, "f2", "h2", "ka")
        cur.execute("SET ROLE chatbot_api;")
        cur.execute(FINGERPRINT_SQL, (A, EMBED_MODEL, EMBED_DIM))
        fingerprint = cur.fetchone()
        cur.execute("RESET ROLE;")
    assert fingerprint == (2, hashlib.md5(b"kB:1:1,ka:1:2").hexdigest())


@pytest.mark.parametrize(
    "table",
    ["embedding", "delta_version", "glossary_entry", "anime_meta"],
    ids=["embedding", "delta_version", "glossary_entry", "anime_meta"],
)
def test_chatbot_role_cannot_read_source_tables(pg_conn, table) -> None:
    """케이스 22 — `chatbot_api`로 원천 테이블 SELECT는 권한 오류."""
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        cur.execute("SET ROLE chatbot_api;")
        with pytest.raises(psycopg.errors.InsufficientPrivilege):
            cur.execute(f"SELECT 1 FROM {table} LIMIT 1")


def test_chatbot_role_cannot_read_other_contract_views(pg_conn) -> None:
    """케이스 23 — `chatbot_api`로 `v_review_queue` SELECT는 권한 오류."""
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        cur.execute("SET ROLE chatbot_api;")
        with pytest.raises(psycopg.errors.InsufficientPrivilege):
            cur.execute("SELECT 1 FROM contract.v_review_queue LIMIT 1")


def _contract_function_privileges(cur, role: str) -> list[tuple[str, bool]]:
    cur.execute(
        "SELECT p.oid::regprocedure::text, has_function_privilege(%s, p.oid, 'EXECUTE')"
        " FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace"
        " WHERE n.nspname = 'contract' ORDER BY 1",
        (role,),
    )
    return cur.fetchall()


def test_chatbot_role_cannot_execute_any_contract_function(pg_conn) -> None:
    """케이스 24 — `contract` 함수 전부에 `has_function_privilege('chatbot_api', …, 'EXECUTE')`가 false."""
    with pg_conn.cursor() as cur:
        privileges = _contract_function_privileges(cur, "chatbot_api")
    assert len(privileges) >= 17  # 픽스처 목록이 계약 함수 전부를 만든다(재생 단정과 같은 규모)
    assert [name for name, allowed in privileges if allowed] == []


def test_chatbot_role_cannot_write_through_a_recall_view(pg_conn) -> None:
    """케이스 25 — `chatbot_api`로 `v_recall_anime` UPDATE는 권한 오류(자동 갱신 가능한 뷰라도)."""
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        insert_anime(cur, A, None, None)
        cur.execute("SET ROLE chatbot_api;")
        with pytest.raises(psycopg.errors.InsufficientPrivilege):
            cur.execute("UPDATE contract.v_recall_anime SET title_english = 'x' WHERE anime_id = %s", (A,))


def test_admin_role_keeps_every_function_and_reads_the_new_views(pg_conn) -> None:
    """케이스 26 — `admin_api`: 계약 함수 EXECUTE 전부 true(개별 부여), 새 뷰 SELECT true(0136 기본 권한)."""
    with pg_conn.cursor() as cur:
        privileges = _contract_function_privileges(cur, "admin_api")
        cur.execute(
            "SELECT bool_and(has_table_privilege('admin_api', 'contract.' || v, 'SELECT'))"
            " FROM unnest(%s::text[]) AS v",
            (list(RECALL_VIEWS),),
        )
        reads_new_views = cur.fetchone()[0]
    assert privileges and [name for name, allowed in privileges if not allowed] == []
    assert reads_new_views is True


def _public_can_execute(cur, signature: str) -> bool:
    cur.execute(
        "SELECT p.proacl IS NULL OR EXISTS ("
        "  SELECT 1 FROM aclexplode(p.proacl) x WHERE x.grantee = 0 AND x.privilege_type = 'EXECUTE')"
        " FROM pg_proc p WHERE p.oid = %s::regprocedure",
        (signature,),
    )
    return cur.fetchone()[0]


def test_a_later_contract_function_with_its_own_revoke_stays_closed(pg_conn) -> None:
    """케이스 27 — 적용 뒤 §3.3 함수별 회수 문장을 둔 계약 함수: PUBLIC 실행 없음, `admin_api` 실행 있음.

    대조로, 회수 문장을 빠뜨린 함수는 PUBLIC 실행을 기본으로 가져 챗봇 계정이 부를 수 있다 — 이것이
    PR CI 정적 검사(케이스 33)가 막는 자리다.
    """
    body = (
        "RETURNS BIGINT LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, contract, pg_temp"
        " AS $$ BEGIN RETURN target; END; $$;"
    )
    with pg_conn.cursor() as cur:
        cur.execute(f"CREATE OR REPLACE FUNCTION contract.fdh254_probe(target BIGINT) {body}")
        cur.execute("REVOKE EXECUTE ON FUNCTION contract.fdh254_probe(BIGINT) FROM PUBLIC;")
        cur.execute(f"CREATE OR REPLACE FUNCTION contract.fdh254_probe_open(target BIGINT) {body}")
        closed_public = _public_can_execute(cur, "contract.fdh254_probe(bigint)")
        cur.execute(
            "SELECT has_function_privilege('chatbot_api', 'contract.fdh254_probe(bigint)', 'EXECUTE'),"
            " has_function_privilege('admin_api', 'contract.fdh254_probe(bigint)', 'EXECUTE'),"
            " has_function_privilege('chatbot_api', 'contract.fdh254_probe_open(bigint)', 'EXECUTE')"
        )
        chatbot_closed, admin_closed, chatbot_open = cur.fetchone()
    assert closed_public is False
    assert chatbot_closed is False
    assert admin_closed is True
    assert chatbot_open is True  # 대조 — 회수가 빠지면 열린다


def test_applying_without_the_chatbot_role_skips_only_the_grant_with_a_notice(pg_conn) -> None:
    """케이스 28 — `chatbot_api` 없이 적용: 오류 없이 끝남, 뷰·회수는 적용, NOTICE.

    role은 클러스터 전역이라 지우지 않고 잠시 이름을 바꿔 숨긴다(다른 DB의 부여가 있어도 안전하고,
    되돌리면 원래 role과 그 권한이 그대로 돌아온다).
    """
    notices: list[str] = []
    pg_conn.add_notice_handler(lambda diag: notices.append(diag.message_primary or ""))
    with pg_conn.cursor() as cur:
        # 적용 전 상태를 되돌려 둔다 — 뷰가 없고 계약 함수에 PUBLIC 실행이 있다.
        for view in RECALL_VIEWS:
            cur.execute(f"DROP VIEW contract.{view};")
        cur.execute("GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA contract TO PUBLIC;")
        cur.execute("ALTER ROLE chatbot_api RENAME TO chatbot_api_fdh254_hidden;")
        try:
            cur.execute(recall_migration_sql())
        finally:
            cur.execute("ALTER ROLE chatbot_api_fdh254_hidden RENAME TO chatbot_api;")
        cur.execute(
            "SELECT count(*) FROM pg_views WHERE schemaname = 'contract' AND viewname = ANY(%s)",
            (list(RECALL_VIEWS),),
        )
        views = cur.fetchone()[0]
        cur.execute(
            "SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace"
            " WHERE n.nspname = 'contract' AND (p.proacl IS NULL OR EXISTS ("
            "  SELECT 1 FROM aclexplode(p.proacl) x WHERE x.grantee = 0 AND x.privilege_type = 'EXECUTE'))"
        )
        public_executable = cur.fetchone()[0]
        cur.execute("SELECT has_table_privilege('chatbot_api', 'contract.v_recall_anime', 'SELECT')")
        chatbot_reads = cur.fetchone()[0]
    assert views == 3
    assert public_executable == 0
    assert chatbot_reads is False  # 부여만 건너뛰었다 — 새 연번이 같은 부여 블록을 다시 내야 한다
    assert any(n.startswith("0184: role chatbot_api") for n in notices), notices


def _privilege_snapshot(cur) -> list[tuple]:
    cur.execute(
        "SELECT c.relname, pg_get_viewdef(c.oid), c.relacl::text, c.reloptions::text FROM pg_class c"
        " JOIN pg_namespace n ON n.oid = c.relnamespace"
        " WHERE n.nspname = 'contract' AND c.relkind = 'v' ORDER BY c.relname"
    )
    views = cur.fetchall()
    cur.execute(
        "SELECT p.oid::regprocedure::text, p.proacl::text FROM pg_proc p"
        " JOIN pg_namespace n ON n.oid = p.pronamespace WHERE n.nspname = 'contract' ORDER BY 1"
    )
    functions = cur.fetchall()
    cur.execute("SELECT nspacl::text FROM pg_namespace WHERE nspname = 'contract'")
    return [*views, *functions, cur.fetchone()]


def test_reapplying_the_migration_is_a_no_op(pg_conn) -> None:
    """케이스 29 — 같은 파일 두 번: 오류 없음, 뷰 정의·옵션·권한과 함수 권한이 같다."""
    with pg_conn.cursor() as cur:
        before = _privilege_snapshot(cur)
        cur.execute(recall_migration_sql())
        after = _privilege_snapshot(cur)
    assert after == before
    recall_rows = [row for row in before if row[0] in RECALL_VIEWS]
    assert len(recall_rows) == 3
    assert all(row[3] == "{security_invoker=false}" for row in recall_rows)  # §2.4 5


def test_append_only_and_view_pointer_triggers_still_fire_after_the_revoke(pg_conn) -> None:
    """케이스 30 — 회수 뒤에도 추가 전용(delta)·판 포인터(물질화 뷰) 트리거가 그대로 돈다.

    본 증거는 회수가 적용된 픽스처 위에서 도는 기존 `-m pg` 스위트 전체의 그린이다(보고서 기재).
    여기서는 두 트리거를 직접 한 번씩 부른다 — 트리거 함수는 public 스키마라 회수 대상이 아니다.
    """
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        insert_version(cur, A, 1, BLOCK, version=1, body_hash="h1", fold_keys=("f1",))
        with pytest.raises(psycopg.errors.RaiseException):
            cur.execute("UPDATE delta_version SET body_hash = 'x' WHERE anime_id = %s", (A,))
        cur.execute(
            "INSERT INTO materialized_view (anime_id, boundary_n, lang, block_type, status, input_hash)"
            " VALUES (%s, 1, 'ko', %s, 'draft', 'ih')",
            (A, BLOCK),
        )
        cur.execute("SELECT count(*) FROM materialized_view_active WHERE anime_id = %s", (A,))
        assert cur.fetchone()[0] == 1
