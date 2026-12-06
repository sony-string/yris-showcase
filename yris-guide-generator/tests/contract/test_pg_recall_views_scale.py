"""`-m pg` 챗봇 근거 뷰(0184) 규모 시험 — SPEC-FDH-112-read-view §4 케이스 31·32(FDH-254).

합성 작품 1,000화 × 블록 10, 판마다 사실 1~2개(40%가 2개 → 활성 청크 14,000). 원천이 실제로 갖는
잡음도 함께 싣는다: 회차 10개마다 한 번 재추출돼 옛 판(비활성)과 그 옛 임베딩이 남은 체인, 압축 기억
(`compacted-memory`) 행, 다른 작품(100화). 새 색인 없이 §3.4 모양이 각 2초 안에 끝나야 한다(ARCH §7 —
넘으면 halfvec HNSW·전문 검색 인덱스 전환 검토, SPEC §5.4).

delta id·청크 키는 정본 파이썬 규칙(`delta_id_for`·`unit_key`)으로 만들어 넣고, 벡터만 서버에서
난수로 만든다(3072차원 × 1.6만 행을 리터럴로 보내지 않기 위해).

PR CI에는 DB가 없어 로컬에서만 돈다(`-m pg`, YRIS_TEST_PG_DSN 미설정 시 skip). 적재에 수십 초가 든다.
"""

from __future__ import annotations

import os
import time

import pytest
from orchestration.hashing import unit_key

from tests.support.recall_views import (
    EMBED_DIM,
    EMBED_MODEL,
    FINGERPRINT_SQL,
    delta_id,
    reset_and_apply,
    vector_literal,
)

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")

WORK = 920001  # 규모 작품(1,000화)
NEIGHBOR = 920002  # 같은 표를 쓰는 다른 작품(100화) — 작품 필터가 실제로 걸러야 하는 행
EPISODES = {WORK: 1000, NEIGHBOR: 100}
BLOCKS = (
    "episode-summary", "character-graph", "season-summary", "clue-board", "timeline",
    "music-releases", "world-memo", "battle-record", "deduction-board", "ability-table",
)
LIMIT_SECONDS = 2.0
REPEAT = 3
TOP_K = 30

_PROSE = (
    "In episode {n}, the scouts return to the wall after the expedition; {topic} is revealed as the "
    "turning point, and the survivors argue over what the basement key means for the next mission."
)


def _facts_in(episode: int, block_index: int) -> int:
    """판마다 사실 1~2개 — 40%가 2개(결정적)."""
    return 2 if (episode * 7 + block_index) % 5 < 2 else 1


def _chunk_key(source_id: str) -> str:
    return unit_key("process", "embed", source="delta", id=source_id, ord=0, model=EMBED_MODEL, dim=EMBED_DIM)


def _load(cur) -> int:
    """합성 원천을 적재하고 규모 작품의 활성 청크 수(기대값)를 돌려준다."""
    axis_rows, version_rows, fact_rows, embed_rows = [], [], [], []
    expected_active = 0
    for anime, episodes in EPISODES.items():
        for n in range(1, episodes + 1):
            axis_rows.append((anime, n, (n - 1) // 25 + 1, (n - 1) % 25 + 1, "rev-1"))
            for b, block in enumerate(BLOCKS):
                latest = 2 if n % 10 == 0 else 1  # 회차 10개마다 재추출 — 옛 판과 옛 임베딩이 남는다
                for version in range(1, latest + 1):
                    body_hash = f"h{anime}-{n}-{b}-{version}"
                    version_rows.append((anime, n, block, "canon", version, n, body_hash))
                    for k in range(_facts_in(n, b)):
                        fold = f"topic-{n}-{b}-{k}"
                        fact_rows.append((anime, n, block, version, fold))
                        source = delta_id(anime, n, block, fold, body_hash)
                        prose = _PROSE.format(n=n, topic=fold)
                        embed_rows.append((_chunk_key(source), anime, source, n, prose))
                        if anime == WORK and version == latest:
                            expected_active += 1

    cur.execute("CREATE TEMP TABLE fdh254_fact_src (anime_id BIGINT, episode_ordinal INT, block TEXT,"
                " version INT, fold_key TEXT)")
    cur.execute("CREATE TEMP TABLE fdh254_embed_src (chunk_key TEXT, anime_id BIGINT, source_id TEXT,"
                " max_episode_touched INT, chunk_text TEXT)")
    copies = (
        ("episode_axis (anime_id, episode_ordinal, season, in_season_no, source_revision)", axis_rows),
        (
            "delta_version (anime_id, episode_ordinal, block, lane, version, max_episode_touched, body_hash)",
            version_rows,
        ),
        ("fdh254_fact_src", fact_rows),
        ("fdh254_embed_src", embed_rows),
    )
    for target, rows in copies:
        with cur.copy(f"COPY {target} FROM STDIN") as copy:
            for row in rows:
                copy.write_row(row)
    cur.execute(
        "INSERT INTO delta_fact (delta_version_id, fold_key, kind)"
        " SELECT v.delta_version_id, s.fold_key, 'new' FROM fdh254_fact_src s JOIN delta_version v"
        " USING (anime_id, episode_ordinal, block, version)"
    )
    cur.execute(
        "INSERT INTO delta_active_pointer (anime_id, episode_ordinal, block, active_version)"
        " SELECT anime_id, episode_ordinal, block, max(version) FROM delta_version GROUP BY 1, 2, 3"
    )
    cur.execute(
        "INSERT INTO embedding (chunk_key, anime_id, source_kind, source_id, max_episode_touched, ordinal,"
        " chunk_text, model, dimension, embedding)"
        " SELECT s.chunk_key, s.anime_id, 'delta', s.source_id, s.max_episode_touched, 0, s.chunk_text,"
        f" '{EMBED_MODEL}', {EMBED_DIM},"
        f" (SELECT array_agg(random() - 0.5) FROM generate_series(1, {EMBED_DIM}) g"
        "   WHERE s.max_episode_touched > 0)::vector"
        " FROM fdh254_embed_src s"
    )
    # 압축 기억(recap) — 같은 작품·같은 모델이지만 근거 뷰에는 나오지 않아야 하는 행.
    cur.execute(
        "INSERT INTO embedding (chunk_key, anime_id, source_kind, source_id, max_episode_touched, ordinal,"
        " chunk_text, model, dimension, embedding)"
        " SELECT 'recap-' || n, %s, 'compacted-memory', 'recap:' || n || '@v1', n, 0, 'recap ' || n,"
        f" '{EMBED_MODEL}', {EMBED_DIM},"
        f" (SELECT array_agg(random() - 0.5) FROM generate_series(1, {EMBED_DIM}) g WHERE n > 0)::vector"
        " FROM generate_series(10, 1000, 10) n",
        (WORK,),
    )
    cur.execute("ANALYZE episode_axis, delta_version, delta_fact, delta_active_pointer, embedding")
    return expected_active


@pytest.fixture(scope="module")
def scale_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 챗봇 근거 뷰 규모 시험 skip")
    psycopg = pytest.importorskip("psycopg")
    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        reset_and_apply(cur)
        expected = _load(cur)
    yield conn, expected
    with conn.cursor() as cur:
        cur.execute("RESET ROLE;")
        cur.execute("TRUNCATE embedding, delta_fact, delta_version, delta_active_pointer, episode_axis")
    conn.close()


def test_scale_chunk_view_row_count_and_unique_chunk_keys(scale_conn) -> None:
    """케이스 31 — 합성 1,000화: 약 14,000행, `chunk_key` 중복 0(옛 판·압축 기억·다른 작품 제외)."""
    conn, expected = scale_conn
    with conn.cursor() as cur:
        cur.execute(
            "SELECT count(*), count(DISTINCT chunk_key) FROM contract.v_recall_chunk WHERE anime_id = %s",
            (WORK,),
        )
        rows, distinct_keys = cur.fetchone()
    assert expected == 14_000
    assert rows == expected
    assert distinct_keys == rows


def _timed(cur, sql: str, params: tuple) -> tuple[float, list[tuple]]:
    best_effort: list[float] = []
    result: list[tuple] = []
    for _ in range(REPEAT):
        started = time.perf_counter()
        cur.execute(sql, params)
        result = cur.fetchall()
        best_effort.append(time.perf_counter() - started)
    return max(best_effort), result


def test_scale_read_shapes_finish_within_two_seconds(scale_conn) -> None:
    """케이스 32(NFR-4 · ARCH §7) — §3.4 지문·코퍼스와 벡터 상위 30이 `chatbot_api`로 각 2초 이내.

    반복 3회의 최댓값으로 잰다(첫 회가 캐시를 데우는 몫까지 포함).
    """
    conn, expected = scale_conn
    shapes = {
        "fingerprint": (FINGERPRINT_SQL, (WORK, EMBED_MODEL, EMBED_DIM)),
        "bm25_corpus": (
            "SELECT anime_id, episode_ordinal, season, in_season_no, block, chunk_key, chunk_text"
            " FROM contract.v_recall_chunk WHERE anime_id = %s AND model = %s AND dimension = %s",
            (WORK, EMBED_MODEL, EMBED_DIM),
        ),
        "vector_top30": (
            "SELECT chunk_key, episode_ordinal FROM contract.v_recall_chunk"
            " WHERE anime_id = %s AND model = %s AND dimension = %s AND embedding IS NOT NULL"
            " ORDER BY embedding <=> %s::vector LIMIT %s",
            (WORK, EMBED_MODEL, EMBED_DIM, vector_literal(31), TOP_K),
        ),
    }
    seconds: dict[str, float] = {}
    with conn.cursor() as cur:
        cur.execute("SET ROLE chatbot_api;")
        try:
            for name, (sql, params) in shapes.items():
                seconds[name], result = _timed(cur, sql, params)
                if name == "fingerprint":
                    assert result[0][0] == expected
                elif name == "bm25_corpus":
                    assert len(result) == expected
                else:
                    assert len(result) == TOP_K
        finally:
            cur.execute("RESET ROLE;")
    print(f"\n[FDH-254 규모 시험] 최대 소요(초, {REPEAT}회): " + ", ".join(
        f"{name}={value:.3f}" for name, value in seconds.items()
    ))
    slow = {name: round(value, 3) for name, value in seconds.items() if value >= LIMIT_SECONDS}
    assert slow == {}, f"2초를 넘은 읽기 모양(SPEC §5.4 인덱스 전환 검토 대상): {slow}"
