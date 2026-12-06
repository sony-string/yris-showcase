"""0183 시즌 라벨 출처 DDL 정적 단정 — 열·어휘 CHECK·기존 행 1회 채움·불변 장부 규약.

라이브 적용은 `-m pg`(`tests/contract/test_pg_collect_season_source.py` 왕복)가 검증하고, 여기서는 DSN
없이도 지켜져야 하는 텍스트 속성만 고정한다(선례 = test_migration_masking_stamp).
"""

from __future__ import annotations

from pathlib import Path

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_DDL = (_MIGRATIONS / "0183_collect_episode_axis_season_source.sql").read_text(encoding="utf-8")


def test_season_source_column_is_added_idempotently() -> None:
    assert "ALTER TABLE episode_axis" in _DDL
    assert "ADD COLUMN IF NOT EXISTS season_source TEXT" in _DDL


def test_season_source_vocabulary_is_checked_with_reapplicable_constraint() -> None:
    """어휘 밖 값은 거부 — 재적용 멱등 형태(DROP IF EXISTS → ADD, README 규약)."""
    assert "DROP CONSTRAINT IF EXISTS episode_axis_season_source_check" in _DDL
    assert "CHECK (season_source IS NULL OR season_source IN ('fandom', 'anilist'))" in _DDL


def test_existing_seasoned_rows_are_stamped_as_wiki_once() -> None:
    """채움 규칙 이전 행은 전부 위키 유래 — 시즌 있는 행만, 이미 찍힌 행은 건드리지 않는다."""
    assert "SET season_source = 'fandom'" in _DDL
    assert "WHERE season IS NOT NULL" in _DDL
    assert "AND season_source IS NULL" in _DDL


def test_zero_zero_zero_three_stays_an_immutable_ledger() -> None:
    base = (_MIGRATIONS / "0003_collect_episode_axis.sql").read_text(encoding="utf-8")
    assert "season_source" not in base
