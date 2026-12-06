"""0041 마스킹 관측 스탬프 DDL 정적 단정 — 컬럼 2종·기본값·음수 금지·불변 장부 규약.

라이브 적용은 `-m pg` 계열(`tests/contract/test_pg_pipeline_stores.py` 왕복)이 검증하고, 여기서는 DSN
없이도 지켜져야 하는 텍스트 속성만 고정한다(선례 = test_migration_ddl·test_migration_anime_meta).
"""

from __future__ import annotations

from pathlib import Path

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_DDL = (_MIGRATIONS / "0041_materialize_materialized_view_masking_stamp.sql").read_text(
    encoding="utf-8"
)


def test_masking_stamp_columns_are_added_idempotently():
    """건수·표면 목록 2종 추가 + 재적용 멱등(`ADD COLUMN IF NOT EXISTS` — README 규약)."""
    assert "ADD COLUMN IF NOT EXISTS mask_token_count INTEGER NOT NULL DEFAULT 0" in _DDL
    assert "ADD COLUMN IF NOT EXISTS masked_surfaces TEXT[] NOT NULL DEFAULT '{}'" in _DDL
    assert "ALTER TABLE materialized_view" in _DDL


def test_mask_token_count_rejects_negative_values():
    """음수 건수는 집계 버그의 조용한 영속 — 재적용 멱등 형태의 CHECK로 거부(선례 0028)."""
    assert "DROP CONSTRAINT IF EXISTS materialized_view_mask_token_count_ck" in _DDL
    assert "CHECK (mask_token_count >= 0)" in _DDL


def test_existing_rows_keep_defaults_instead_of_backfill():
    """기존 행은 0·빈 배열로 남는다 — payload 역산 백필은 그 시점 표면 목록을 모르므로 반쪽 참이다."""
    assert "UPDATE materialized_view" not in _DDL
    assert "DEFAULT 0" in _DDL


def test_zero_zero_one_six_stays_an_immutable_ledger():
    """0016은 불변 장부 — 스탬프 확장은 이 신규 번호의 ALTER로만 얹힌다(선례 0028·0032·0039)."""
    base = (_MIGRATIONS / "0016_materialize_materialized_view.sql").read_text(encoding="utf-8")
    assert "mask_token_count" not in base
    assert "masked_surfaces" not in base
