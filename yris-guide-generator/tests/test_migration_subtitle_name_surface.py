"""0094 DDL 정적 단정 — 이름 표면·언어 태그·예고 플래그(DSN 없이도 지켜져야 하는 속성).

대상: `migrations/0094_subtitle_fact_name_surface.sql`. 서술과 표면을 컬럼으로 가르는 확장이라,
기존 행이 있는 테이블에 안전하게 붙고(기본값·멱등) 언어 어휘가 닫혀 있어야 한다.
"""

from __future__ import annotations

import pathlib
import re

_SQL = (
    pathlib.Path(__file__).resolve().parents[1]
    / "migrations"
    / "0094_subtitle_fact_name_surface.sql"
).read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", _SQL)


def test_extension_is_idempotent_on_an_existing_table() -> None:
    """이미 사실이 쌓인 테이블 위에 붙는다 — 재적용이 실패하면 마이그레이션 순서가 깨진다."""
    assert "ALTER TABLE subtitle_fact" in _FLAT
    assert _FLAT.count("ADD COLUMN IF NOT EXISTS") == 3


def test_new_columns_have_defaults_so_existing_rows_stay_valid() -> None:
    """기존 행에는 표면이 없다 — 기본값이 없으면 NOT NULL 확장이 통째로 거부된다."""
    assert "name_surface TEXT NOT NULL DEFAULT ''" in _FLAT
    assert "name_lang TEXT NOT NULL DEFAULT ''" in _FLAT
    assert "is_preview BOOLEAN NOT NULL DEFAULT false" in _FLAT


def test_language_vocabulary_is_closed_in_the_ddl_as_well_as_in_code() -> None:
    """enum류는 TEXT + CHECK + 코드 검증 병행이 레포 규약이다(빈 문자열 = 미상)."""
    assert "CHECK (name_lang IN ('', 'ko', 'ja', 'en'))" in _FLAT


def test_policy_input_index_excludes_facts_without_a_surface() -> None:
    """표면 없는 사실은 이름 정책 입력이 아니다 — 모수에서 빼야 조회가 근거만 본다."""
    assert "CREATE INDEX IF NOT EXISTS subtitle_fact_name_surface" in _FLAT
    assert "WHERE is_active AND name_surface <> ''" in _FLAT
