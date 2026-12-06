"""0186 DDL 정적 단정 — 파생 기록의 모델 사실 수·탈락 수·탈락 사유 열(DSN 없이도 지켜져야 하는 속성).

대상: `migrations/0186_subtitle_derive_status_drop_diagnostics.sql`. 기록이 쌓인 테이블에 붙는 확장이라
멱등이어야 하고, 잰 적 없는 행(옛 행·폴백·격리)은 NULL로 남아야 하며(0이면 「모델이 0건을 냈다」와 같아진다),
탈락 수가 모델 사실 수를 넘지 않아야 한다.
"""

from __future__ import annotations

import pathlib
import re

_ROOT = pathlib.Path(__file__).resolve().parents[1]
_NAME = "0186_subtitle_derive_status_drop_diagnostics.sql"
_SQL = (_ROOT / "migrations" / _NAME).read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", _SQL)


def test_drop_diagnostic_columns_are_added_idempotently_and_nullable() -> None:
    assert "ALTER TABLE subtitle_derive_status" in _FLAT
    assert "ADD COLUMN IF NOT EXISTS model_fact_count INTEGER," in _FLAT
    assert "ADD COLUMN IF NOT EXISTS dropped_fact_count INTEGER," in _FLAT
    assert "ADD COLUMN IF NOT EXISTS drop_reasons JSONB;" in _FLAT
    # 기본값을 두면 옛 행이 「탈락 0건」으로 읽힌다.
    assert "DEFAULT" not in _FLAT.split("DO $$")[0].split("ALTER TABLE subtitle_derive_status", 1)[1]


def test_drop_count_constraint_is_reapplicable_and_bounds_drops_by_model_facts() -> None:
    assert "ADD CONSTRAINT subtitle_derive_status_drop_counts_ck" in _FLAT
    assert "WHEN duplicate_object THEN NULL" in _FLAT
    assert "(model_fact_count IS NULL AND dropped_fact_count IS NULL AND drop_reasons IS NULL)" in _FLAT
    # NULL 비교는 CHECK를 통과시킨다 — 한쪽만 잰 행을 막으려면 IS NOT NULL을 명시해야 한다.
    measured = "model_fact_count IS NOT NULL AND dropped_fact_count IS NOT NULL AND drop_reasons IS NOT NULL"
    assert measured in _FLAT
    assert "dropped_fact_count BETWEEN 0 AND model_fact_count" in _FLAT


def test_migration_is_registered_in_the_ownership_table() -> None:
    readme = (_ROOT / "migrations" / "README.md").read_text(encoding="utf-8")
    assert f"`{_NAME}`" in readme
