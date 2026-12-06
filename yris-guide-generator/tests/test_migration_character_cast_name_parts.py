"""0190 출연 목록 이름·성 조각 DDL 정적 단정 — 멱등 가산·NULL 허용.

라이브 적용은 `-m pg`(`tests/contract/test_pg_pipeline_stores.py` 출연 목록 왕복)가 검증하고, 여기서는
DSN 없이도 지켜져야 하는 텍스트 속성만 고정한다(선례 = test_migration_episode_plot_basis).
"""

from __future__ import annotations

import re
from pathlib import Path

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_DDL = (_MIGRATIONS / "0190_collect_character_cast_name_parts.sql").read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", re.sub(r"--[^\n]*", "", _DDL))


def test_name_parts_are_added_idempotently_to_the_cast_table() -> None:
    assert "ALTER TABLE character_cast" in _FLAT
    assert "ADD COLUMN IF NOT EXISTS name_first TEXT" in _FLAT
    assert "ADD COLUMN IF NOT EXISTS name_last TEXT" in _FLAT


def test_name_parts_stay_nullable_because_the_source_leaves_some_empty() -> None:
    """외자 이름·통칭만 있는 인물은 조각이 없는 것이 사실이다 — 기본값·NOT NULL로 지어내지 않는다."""
    assert "NOT NULL" not in _FLAT
    assert "DEFAULT" not in _FLAT
