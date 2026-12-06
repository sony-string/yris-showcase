"""검수 사유의 신선도 — 사유는 **지금 나가는 판**을 설명할 때만 표면에 실린다.

실측 결함: 재생성으로 3판이 활성인데 검수 큐의 격리 사유 칸이 2판 시절 `schema_reject`를 계속
지목했다. 사유 행이 뷰 4튜플만 알고 판을 몰랐기 때문이다 — 새 판을 쓰고 사유 적재까지 오지 못한
경로가 하나만 있어도 옛 사유가 남고, 남은 뒤엔 낡았다는 사실 자체가 데이터에 없어 거를 수 없다.

여기서 보는 것 둘: ① 개정 DDL이 사유 조인마다 판 술어를 걸었는가(DSN 없이도 지켜져야 하는 속성)
② 실 스키마 위에서 옛 판 사유가 정말 빠지고 새 판 사유가 실리는가(`-m pg`).
"""

from __future__ import annotations

import os
import pathlib
import re

import pytest

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_DDL = (_MIGRATIONS / "0119_materialize_view_review_reason_version.sql").read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", _DDL)


def _latest_review_queue_definition() -> str:
    """검수 작업대 최신판 — `v_review_queue`를 다시 정의한 마지막 마이그레이션 본문(평탄화).

    파일명을 박아 두면 다음 전문 교체가 왔을 때 죽은 정의를 계속 초록으로 본다. 조인이 늘 때마다 판 술어
    단정도 함께 늘어야 한다.
    """
    needle = "CREATE OR REPLACE VIEW contract.v_review_queue"
    files = sorted(p for p in _MIGRATIONS.glob("*.sql") if needle in p.read_text(encoding="utf-8"))
    return re.sub(r"\s+", " ", files[-1].read_text(encoding="utf-8"))


_FLAT_LATEST = _latest_review_queue_definition()

_ANIME = 42


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_every_reason_join_in_the_review_queue_carries_the_version_predicate() -> None:
    """사유 3종 중 하나라도 술어가 빠지면 그 칸만 옛 판 사유를 계속 노출한다(부분 신선도 = 결함)."""
    for alias in ("hr", "fb", "iso"):
        assert f"AND {alias}.view_version = mv.version" in _FLAT


def test_the_advisory_join_in_the_latest_queue_also_carries_the_version_predicate() -> None:
    """자문 조인(0161 가산)도 같은 신선도 규율 — 술어가 빠지면 그 칸만 옛 판 사유를 노출한다."""
    for alias in ("hr", "fb", "iso", "adv"):
        assert f"AND {alias}.view_version = mv.version" in _FLAT_LATEST
    assert "CREATE OR REPLACE VIEW contract.v_review_queue" in _FLAT_LATEST
    assert "DROP VIEW" not in _FLAT_LATEST


def test_the_canon_queue_joins_the_reason_to_the_version_it_describes() -> None:
    assert "AND r.view_version = mv.version" in _FLAT


def test_the_surfaces_are_replaced_in_place_so_the_admin_grants_survive() -> None:
    """전문 교체는 GRANT를 보존한다 — DROP이 섞이면 어드민이 읽던 뷰의 권한이 사라진다."""
    assert "CREATE OR REPLACE VIEW contract.v_review_queue" in _FLAT
    assert "CREATE OR REPLACE VIEW contract.v_canon_review_queue" in _FLAT
    assert "DROP VIEW" not in _FLAT


def test_the_version_column_stays_nullable_for_rows_that_predate_the_axis() -> None:
    """귀속 불명은 값이 아니다 — NOT NULL을 걸면 옛 행에 아무 판이나 찍어야 한다."""
    assert "ADD COLUMN IF NOT EXISTS view_version INTEGER" in _FLAT
    assert "ALTER COLUMN view_version SET NOT NULL" not in _FLAT
    assert "CHECK (view_version IS NULL OR view_version >= 1)" in _FLAT


def test_the_backfill_refuses_to_guess_when_a_view_has_several_versions() -> None:
    """판이 여럿인 뷰의 사유는 어느 판 것인지 알 수 없다 — 최신 판으로 찍으면 결함이 승격된다."""
    assert "v.versions = 1" in _FLAT
    assert "WHERE r.view_version IS NULL" in _FLAT


# ── 라이브 적합성(`-m pg`) ───────────────────────────────────────────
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


def _write_version(cur, *, input_hash: str) -> None:
    """뷰 행 한 판 적재 — 판 번호·활성 포인터는 표의 트리거가 진다(0109)."""
    cur.execute(
        "INSERT INTO materialized_view(anime_id, boundary_n, lang, block_type, status, input_hash)"
        " VALUES (%s, 5, 'ko', 'clue-board', 'draft', %s);",
        (_ANIME, input_hash),
    )


def _isolation_reason(key):
    from pipeline.materialize.review_reason import (
        ISOLATION_SCHEMA_REJECT,
        REASON_ISOLATION,
        ViewReviewReason,
    )

    return ViewReviewReason(
        key=key, kind=REASON_ISOLATION, code=ISOLATION_SCHEMA_REJECT, detail={"fields": ["note"]}
    )


def _queue_isolation_code(cur):
    cur.execute(
        "SELECT version, isolation_reason_code FROM contract.v_review_queue WHERE anime_id = %s;",
        (_ANIME,),
    )
    return cur.fetchone()


@pytest.mark.pg
def test_sql_a_reason_left_by_an_earlier_version_stops_explaining_the_active_one(pg_conn) -> None:
    """새 판이 활성인데 사유 적재가 오지 못한 경우 — 옛 사유는 그 판의 설명이 아니다(칸이 빈다)."""
    from pipeline.materialize.models import BLOCK_CLUE_BOARD, ViewKey
    from pipeline.materialize.store_pg import PostgresViewReviewReasonSink

    key = ViewKey(_ANIME, 5, "ko", BLOCK_CLUE_BOARD)
    sink = PostgresViewReviewReasonSink(db=_db(pg_conn))
    with pg_conn.cursor() as cur:
        _write_version(cur, input_hash="h1")
        sink.record_reasons(key, [_isolation_reason(key)])
        assert _queue_isolation_code(cur) == (1, "schema_reject")  # 1판의 사유가 1판을 설명한다.

        _write_version(cur, input_hash="h2")  # 재생성 — 사유 적재 없이 새 판만 착지한 상태.
        assert _queue_isolation_code(cur) == (2, None)

        sink.record_reasons(key, [_isolation_reason(key)])  # 2판이 자기 사유를 적으면 다시 실린다.
        assert _queue_isolation_code(cur) == (2, "schema_reject")


@pytest.mark.pg
def test_sql_the_advisory_columns_surface_the_hallucination_claims(pg_conn) -> None:
    """환각 자문이 검수 작업대에 실린다 — 코드·상세(검산 인용 포함)가 그 판의 행에서 읽히고,
    사유 적재 없이 새 판이 착지하면 칸이 비는 신선도 규율도 같다."""
    from pipeline.materialize.models import BLOCK_CLUE_BOARD, ViewKey
    from pipeline.materialize.review_reason import advisory_reason
    from pipeline.materialize.store_pg import PostgresViewReviewReasonSink

    key = ViewKey(_ANIME, 5, "ko", BLOCK_CLUE_BOARD)
    sink = PostgresViewReviewReasonSink(db=_db(pg_conn))
    with pg_conn.cursor() as cur:
        _write_version(cur, input_hash="h1")
        sink.record_reasons(
            key,
            [advisory_reason(key, hallucinated=({"delta_id": "d9", "claims": ["무근거 서술"]},))],
        )
        cur.execute(
            "SELECT advisory_score_reason_code, advisory_score_reason_detail"
            " FROM contract.v_review_queue WHERE anime_id = %s;",
            (_ANIME,),
        )
        code, detail = cur.fetchone()
        assert code == "hallucination"
        assert detail["deltas"] == [{"delta_id": "d9", "claims": ["무근거 서술"]}]

        _write_version(cur, input_hash="h2")  # 재생성 — 사유 적재 전이면 자문 칸도 비어야 한다.
        cur.execute(
            "SELECT advisory_score_reason_code FROM contract.v_review_queue WHERE anime_id = %s;",
            (_ANIME,),
        )
        assert cur.fetchone() == (None,)


@pytest.mark.pg
def test_sql_the_sink_stamps_the_version_it_just_wrote(pg_conn) -> None:
    """적재는 활성 포인터에서 판을 읽는다 — 호출 순서가 뷰 쓰기 → 사유 적재라 방금 쓴 판이 잡힌다."""
    from pipeline.materialize.models import BLOCK_CLUE_BOARD, ViewKey
    from pipeline.materialize.store_pg import PostgresViewReviewReasonSink

    key = ViewKey(_ANIME, 5, "ko", BLOCK_CLUE_BOARD)
    sink = PostgresViewReviewReasonSink(db=_db(pg_conn))
    with pg_conn.cursor() as cur:
        _write_version(cur, input_hash="h1")
        _write_version(cur, input_hash="h2")
    sink.record_reasons(key, [_isolation_reason(key)])
    assert [row["view_version"] for row in sink.reasons_for(key)] == [2]


@pytest.mark.pg
def test_sql_a_reason_without_any_view_row_is_stamped_unattributed(pg_conn) -> None:
    """뷰 행이 없으면 가리킬 판도 없다 — 아무 번호나 찍지 않고 비운다(그 사유는 표면에 못 선다)."""
    from pipeline.materialize.models import BLOCK_CLUE_BOARD, ViewKey
    from pipeline.materialize.store_pg import PostgresViewReviewReasonSink

    key = ViewKey(_ANIME, 5, "ko", BLOCK_CLUE_BOARD)
    sink = PostgresViewReviewReasonSink(db=_db(pg_conn))
    sink.record_reasons(key, [_isolation_reason(key)])
    assert [row["view_version"] for row in sink.reasons_for(key)] == [None]
