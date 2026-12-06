"""0204 회차 축 규칙 표지 DDL 정적 단정 — 열·어휘 CHECK·기존 행 무변경·불변 장부 규약.

라이브 적용은 `-m pg`(`tests/contract/test_pg_collect_axis_rule.py` 왕복)가 검증하고, 여기서는 DSN 없이도
지켜져야 하는 텍스트 속성만 고정한다(선례 = test_migration_episode_axis_season_source).
"""

from __future__ import annotations

from pathlib import Path

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_DDL = (_MIGRATIONS / "0204_collect_episode_axis_axis_rule.sql").read_text(encoding="utf-8")


def test_axis_rule_column_is_added_idempotently() -> None:
    assert "ALTER TABLE episode_axis" in _DDL
    assert "ADD COLUMN IF NOT EXISTS axis_rule TEXT" in _DDL


def test_axis_rule_vocabulary_is_checked_with_reapplicable_constraint() -> None:
    assert "DROP CONSTRAINT IF EXISTS episode_axis_axis_rule_check" in _DDL
    assert "CHECK (axis_rule IS NULL OR axis_rule IN ('enumerated', 'airing'))" in _DDL


def test_existing_rows_are_left_on_the_wiki_rule() -> None:
    """기존 행은 전부 위키 축이다 — 채우지 않는다(NULL = 종전 경로)."""
    assert "UPDATE" not in _DDL
    assert "DEFAULT" not in _DDL


def test_zero_zero_zero_three_stays_an_immutable_ledger() -> None:
    base = (_MIGRATIONS / "0003_collect_episode_axis.sql").read_text(encoding="utf-8")
    assert "axis_rule" not in base
