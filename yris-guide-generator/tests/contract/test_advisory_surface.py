"""자문·의심 계약 표면 — `v_entity_suspicion_queue`·`v_semantic_review_queue`(0053·0054·0060).

설계 산출물이 소비처 없이 떠 있던 둘(정합 의심 surface·의미 누수 자문)에 백킹 테이블과 어드민 읽기
표면을 붙였다. 여기 테스트는 ① DDL이 계약 속성(멱등 축·닫힌 어휘·비차단성)을 지키는가 ② 뷰가 실제로
"지금 봐야 할 것"만 싣는가 ③ PG 어댑터가 인메모리와 같은 의미론(작품 축 교체·자문 승계)인가를 본다.
"""

from __future__ import annotations

import os
import pathlib
import re

import pytest

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_SEMANTIC = (_MIGRATIONS / "0053_materialize_semantic_review.sql").read_text(encoding="utf-8")
_SUSPICION = (_MIGRATIONS / "0054_extract_entity_suspicion.sql").read_text(encoding="utf-8")
_SURFACE = (_MIGRATIONS / "0060_publish_contract_advisory_surface.sql").read_text(encoding="utf-8")
_SEMANTIC_FLAT = re.sub(r"\s+", " ", _SEMANTIC)
_SUSPICION_FLAT = re.sub(r"\s+", " ", _SUSPICION)
_SURFACE_FLAT = re.sub(r"\s+", " ", _SURFACE)

_ANIME = 42


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_both_tables_are_created_idempotently() -> None:
    assert "CREATE TABLE IF NOT EXISTS semantic_review" in _SEMANTIC
    assert "CREATE TABLE IF NOT EXISTS entity_suspicion" in _SUSPICION


def test_semantic_identity_is_the_prose_hash_not_the_full_input_hash() -> None:
    """멱등 축이 전체 입력 해시면 링크 승인 같은 데이터-only 변경마다 재자문이 강제된다."""
    assert (
        "PRIMARY KEY (anime_id, boundary_n, lang, block_type, prose_hash, prompt_version)"
        in _SEMANTIC_FLAT
    )
    assert "input_hash" not in _SEMANTIC_FLAT.replace("prose_hash", "")


def test_semantic_table_carries_no_publication_state() -> None:
    """비차단 계약 — 자문 행에 게시 상태·해소 상태 머신이 없어야 한다(자문 ≠ 게이팅)."""
    for column in ("status", "approved", "published", "resolved", "confirmed"):
        assert column not in _SEMANTIC_FLAT


def test_failed_advice_is_a_row_rather_than_an_absence() -> None:
    """무판정을 통과로 위장하지 않는다(조용한 성공 금지) — 실패도 행으로 남고 큐에 실린다."""
    assert "failed BOOLEAN NOT NULL DEFAULT false" in _SEMANTIC_FLAT
    assert "WHERE sr.leak_suspected OR sr.failed" in _SURFACE_FLAT


def test_suspicion_reason_vocabulary_is_closed_and_matches_the_code() -> None:
    """사유 어휘 정본은 코드(`reconcile.reconcile`)다 — DDL CHECK는 이중 방어다."""
    from pipeline.reconcile import reconcile as reconcile_mod

    source = pathlib.Path(reconcile_mod.__file__).read_text(encoding="utf-8")
    reasons = set(re.findall(r'reason="([a-z_]+)"', source))
    assert reasons
    for reason in reasons:
        assert f"'{reason}'" in _SUSPICION_FLAT


def test_suspicion_row_identity_is_the_subject_and_reason() -> None:
    """같은 대상·같은 사유가 여러 행이면 큐가 실행 횟수만큼 부풀어 회귀 가시화가 무너진다."""
    assert "PRIMARY KEY (anime_id, subject, reason)" in _SUSPICION_FLAT


def test_no_resolution_command_is_added_for_either_queue() -> None:
    """해소 명령을 신설하지 않는다 — 같은 상태를 두 축으로 관리하면 큐가 거짓말을 한다(파일 근거)."""
    assert "review_command" not in _SURFACE_FLAT.replace("`review_command`", "")
    assert "CREATE OR REPLACE FUNCTION" not in _SURFACE_FLAT


def test_only_contract_schema_is_granted() -> None:
    """raw 테이블 미GRANT 규율 — 0023·0033·0043과 같은 형태."""
    assert "GRANT SELECT ON contract.v_entity_suspicion_queue TO yris_admin_api" in _SURFACE
    assert "GRANT SELECT ON contract.v_semantic_review_queue  TO yris_admin_api" in _SURFACE
    assert "GRANT SELECT ON entity_suspicion" not in _SURFACE
    assert "GRANT SELECT ON semantic_review" not in _SURFACE


# ── `-m pg` 라이브 왕복(DSN 미설정 시 skip) ────────────────────────────
_DSN = os.environ.get("YRIS_TEST_PG_DSN")


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    from tests.support.pg_fixtures import DROP_TABLES, MIGRATION_FILES

    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        cur.execute("DROP SCHEMA IF EXISTS contract CASCADE;")
        cur.execute(f"DROP TABLE IF EXISTS {', '.join(DROP_TABLES)} CASCADE;")
        for name in MIGRATION_FILES:
            cur.execute((_MIGRATIONS / name).read_text(encoding="utf-8"))
    yield conn
    conn.close()


def _db(conn):
    from pipeline.store_pg_base import PgDatabase

    db = PgDatabase(dsn=_DSN)
    db._local.conn = conn
    return db


@pytest.mark.pg
def test_suspicion_sink_replaces_the_set_per_anime(pg_conn) -> None:
    """작품 축 교체 — 다음 정합 실행이 낸 집합이 곧 큐다(해소된 의심은 사라진다)."""
    from pipeline.reconcile.reconcile import Suspicion
    from pipeline.reconcile.store_pg import PostgresSuspicionSink

    sink = PostgresSuspicionSink(_db(pg_conn))
    sink.replace(
        _ANIME,
        [
            Suspicion(subject="42:character:a", reason="ambiguous_merge"),
            Suspicion(subject="42:character:b", reason="floating_reference"),
        ],
    )
    assert sink.of_anime(_ANIME) == [
        ("42:character:a", "ambiguous_merge"),
        ("42:character:b", "floating_reference"),
    ]
    sink.replace(_ANIME, [Suspicion(subject="42:character:a", reason="ambiguous_merge")])
    assert sink.of_anime(_ANIME) == [("42:character:a", "ambiguous_merge")]


@pytest.mark.pg
def test_suspicion_queue_view_shows_the_earliest_revealed_display_name(pg_conn) -> None:
    """육안 확인 재료는 **이미 노출된** 이름이어야 한다 — 미래 이름을 큐에 실으면 검수 화면이 샌다."""
    from pipeline.reconcile.reconcile import Suspicion
    from pipeline.reconcile.store_pg import PostgresSuspicionSink

    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO entity (entity_id, anime_id, kind, origin_lane) VALUES (%s,%s,%s,%s)",
            ("42:character:a", _ANIME, "character", "canon"),
        )
        cur.executemany(
            "INSERT INTO entity_name (entity_id, display_name, reveal_episode) VALUES (%s,%s,%s)",
            [("42:character:a", "가면남", 1), ("42:character:a", "본명", 40)],
        )
    PostgresSuspicionSink(_db(pg_conn)).replace(
        _ANIME, [Suspicion(subject="42:character:a", reason="ambiguous_merge")]
    )
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT subject, reason, display_name FROM contract.v_entity_suspicion_queue"
            " WHERE anime_id = %s",
            (_ANIME,),
        )
        rows = cur.fetchall()
    assert rows == [("42:character:a", "ambiguous_merge", "가면남")]


@pytest.mark.pg
def test_a_token_suspicion_has_no_display_name_instead_of_a_fabricated_one(pg_conn) -> None:
    """토큰 유래 의심(엔티티가 아님)은 표시명이 NULL이다 — 없는 이름을 지어내지 않는다."""
    from pipeline.reconcile.reconcile import Suspicion
    from pipeline.reconcile.store_pg import PostgresSuspicionSink

    PostgresSuspicionSink(_db(pg_conn)).replace(
        _ANIME, [Suspicion(subject="Luffy", reason="ambiguous_name")]
    )
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT display_name FROM contract.v_entity_suspicion_queue WHERE anime_id = %s",
            (_ANIME,),
        )
        assert cur.fetchall() == [(None,)]


@pytest.mark.pg
def test_semantic_sink_round_trips_and_reuses_the_row_for_the_same_content(pg_conn) -> None:
    """같은 식별 키 재자문은 덮어쓴다(행 증식 0) + 승계 판정 축이 그대로 읽힌다."""
    from pipeline.materialize.models import ViewKey
    from pipeline.materialize.semantic import SemanticReview
    from pipeline.materialize.store_pg import PostgresSemanticReviewSink

    sink = PostgresSemanticReviewSink(_db(pg_conn))
    key = ViewKey(_ANIME, 5, "ko", "clue-board")
    sink.record([SemanticReview(key=key, leak_suspected=False, note="ok", prose_hash="ph1")])
    sink.record([SemanticReview(key=key, leak_suspected=True, note="leak", prose_hash="ph1")])
    with pg_conn.cursor() as cur:
        cur.execute("SELECT leak_suspected, note FROM semantic_review WHERE anime_id = %s", (_ANIME,))
        assert cur.fetchall() == [(True, "leak")]
    assert sink.reviewed_keys(_ANIME) == {
        (_ANIME, 5, "ko", "clue-board", "ph1", SemanticReview(key=key, leak_suspected=False).prompt_version)
    }


@pytest.mark.pg
def test_semantic_queue_view_carries_only_the_signals_worth_reviewing(pg_conn) -> None:
    """통과분까지 실으면 검수 화면이 '판정 있음' 목록이 돼 신호가 묻힌다."""
    from pipeline.materialize.models import ViewKey
    from pipeline.materialize.semantic import SemanticReview
    from pipeline.materialize.store_pg import PostgresSemanticReviewSink

    sink = PostgresSemanticReviewSink(_db(pg_conn))
    sink.record(
        [
            SemanticReview(
                key=ViewKey(_ANIME, 1, "ko", "clue-board"), leak_suspected=False, prose_hash="a"
            ),
            SemanticReview(
                key=ViewKey(_ANIME, 2, "ko", "clue-board"), leak_suspected=True, prose_hash="b"
            ),
            SemanticReview(
                key=ViewKey(_ANIME, 3, "ko", "clue-board"),
                leak_suspected=False,
                failed=True,
                prose_hash="c",
            ),
        ]
    )
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT boundary_n FROM contract.v_semantic_review_queue WHERE anime_id = %s",
            (_ANIME,),
        )
        assert [r[0] for r in cur.fetchall()] == [2, 3]


@pytest.mark.pg
def test_quality_review_recorder_shares_the_pipeline_connection(pg_conn) -> None:
    """판정 기록이 기록마다 새 세션을 열지 않는다(공유 홀더 경로) + 멱등 재채점 왕복."""
    from harness.quality_review import PostgresQualityReviewRecorder, build_record

    with pg_conn.cursor() as cur:
        cur.execute(
            (_MIGRATIONS / "0024_harness_quality_review.sql").read_text(encoding="utf-8")
        )
    db = _db(pg_conn)
    recorder = PostgresQualityReviewRecorder(connection=db.connection)
    for decision, stop in (("fail", "no_progress"), ("pass", "pass")):
        recorder.record(
            build_record(
                anime_id=_ANIME,
                layer="view",
                block="clue-board",
                target_kind="view",
                target_key="42:5:ko:clue-board",
                target_content_id="ph1",
                episode_ordinal=5,
                decision=decision,
                confidence=0.7,
                stop_reason=stop,
                rubric_hash="r1",
            )
        )
    rows = recorder.records_for(_ANIME)
    assert len(rows) == 1
    assert rows[0].decision == "pass"
    assert rows[0].target_content_id == "ph1"
