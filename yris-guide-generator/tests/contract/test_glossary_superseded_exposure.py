"""등재 이전 표기 이력 노출(0124) — superseded_display_ko가 계약 표면에 실린다.

존재 이유: 표기 교정이 소화되면 옛 표기가 저장층(0034)에 쌓이는데 뷰가 내보내지 않아, 검수
화면의 「이전 표기 N건」 이력이 실검수 스냅샷에서 비었다(목업이 빈 배열을 지어 넣던 자리).
여기서 보는 것: ① 뷰 전문 교체가 기존 컬럼 순서를 지키고 새 컬럼을 끝에만 붙인다 ② 실 PG에서
저장값이 그대로 나온다(현 표기 비포함 CHECK는 0034 소관 — 여기선 노출만).
"""

from __future__ import annotations

import os
import pathlib
import re

import pytest

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_DDL = (_MIGRATIONS / "0124_publish_glossary_superseded_exposure.sql").read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", _DDL)


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_the_replacement_keeps_original_columns_and_appends_history_at_the_end() -> None:
    body = _DDL[_DDL.index("CREATE OR REPLACE VIEW contract.v_glossary") :]
    positions = [
        body.index(column)
        for column in (
            "ge.entity_id,",
            "ge.anime_id,",
            "ge.surface_en,",
            "ge.display_ko,",
            "AS first_appearance_ordinal,",
            "AS canon_conflict,",
            "AS needs_review,",
            "AS is_withdrawn,",
            "ge.withdrawn_at,",
            "ge.withdrawn_by,",
            "ge.withdraw_reason,",
            "ge.superseded_display_ko",  # ── 0124 추가분 — 반드시 종전 컬럼 전부의 뒤 ──
        )
    ]
    assert positions == sorted(positions)
    # 뷰 전문 교체 하나뿐 — 판정 산출식(첫 등장·모순·검수 필요)은 종전 정의 그대로여야 한다.
    assert _FLAT.count("CREATE OR REPLACE VIEW") == 1
    assert "ALTER TABLE" not in _FLAT
    assert "delta_active_pointer" in _DDL  # 첫 등장 산출식(활성 체인 한정) 보존
    assert "reason_kind = 'canon'" in _DDL  # 모순 산출식 보존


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


@pytest.mark.pg
def test_sql_view_exposes_the_superseded_history_verbatim(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            """
            INSERT INTO glossary_entry(
                anime_id, entity_id, surface_en, display_ko, is_person,
                provenance, match_stage, exposure_count, superseded_display_ko)
            VALUES (42, '42:term:marines', 'Marines', '해군', false,
                    'manual', 'exact-key', 7, ARRAY['해병대', '해병']);
            """
        )
        cur.execute(
            "SELECT display_ko, superseded_display_ko"
            "  FROM contract.v_glossary WHERE anime_id = 42 AND entity_id = '42:term:marines';"
        )
        row = cur.fetchone()
    assert row == ("해군", ["해병대", "해병"])
