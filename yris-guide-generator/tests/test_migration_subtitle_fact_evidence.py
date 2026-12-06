"""0178 DDL 정적 단정 — 사실 근거 축 열(DSN 없이도 지켜져야 하는 속성).

대상: `migrations/0178_subtitle_fact_evidence.sql`. 사실이 쌓인 테이블에 붙는 확장이라 기본값·멱등이
있어야 하고, 어휘가 코드 enum과 같은 닫힌 집합이어야 하며, 옛 스캔 행을 고정 문구로 표시해야 한다.
"""

from __future__ import annotations

import pathlib
import re

from pipeline.subtitle.enums import SubtitleFactEvidence, valid_values

_SQL = (
    pathlib.Path(__file__).resolve().parents[1]
    / "migrations"
    / "0178_subtitle_fact_evidence.sql"
).read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", _SQL)


def test_evidence_column_is_added_idempotently_with_a_model_default() -> None:
    """기존 행은 전부 모델 파생이거나 옛 스캔이다 — 기본값 없는 NOT NULL 확장은 통째로 거부된다."""
    assert "ALTER TABLE subtitle_fact" in _FLAT
    assert "ADD COLUMN IF NOT EXISTS evidence TEXT NOT NULL DEFAULT 'model'" in _FLAT


def test_evidence_vocabulary_in_the_ddl_matches_the_code_enum() -> None:
    """TEXT + CHECK + 코드 검증 병행 — 두 집합이 갈리면 새 축의 행이 적재에서 거부된다."""
    match = re.search(r"CHECK \(evidence IN \(([^)]*)\)\)", _FLAT)
    assert match is not None
    ddl_values = {value.strip().strip("'") for value in match.group(1).split(",")}
    assert ddl_values == set(valid_values(SubtitleFactEvidence))


def test_check_constraint_is_reapplicable() -> None:
    """재적용 멱등 — 제약이 이미 있으면 조용히 넘어가야 마이그레이션 순서가 깨지지 않는다."""
    assert "ADD CONSTRAINT subtitle_fact_evidence_ck" in _FLAT
    assert "WHEN duplicate_object THEN NULL" in _FLAT


def test_old_scan_rows_are_marked_by_their_fixed_phrase_only() -> None:
    """옛 스캔 사실은 고정 문구 하나로만 만들어졌다 — 그 문구 안의 표기가 행의 이름 표기와 같을 때만 고른다
    (재처리가 옛 스캔 행을 알아보는 판정과 같은 조건)."""
    assert "UPDATE subtitle_fact SET evidence = 'scan_mention'" in _FLAT
    assert "WHERE evidence = 'model'" in _FLAT
    assert "AND fact_type = 'name_reveal'" in _FLAT
    assert "AND name_surface <> ''" in _FLAT
    assert "AND content = '자막이 「' || name_surface || '」 표기로 이름을 부른다'" in _FLAT


def test_backfill_phrase_matches_the_phrase_the_scan_writes() -> None:
    """마이그레이션의 판별 문구가 스캔이 실제로 쓰는 문구와 갈리면 일괄 표시가 0행이 된다."""
    derive_src = (
        pathlib.Path(__file__).resolve().parents[1] / "pipeline" / "subtitle" / "derive.py"
    ).read_text(encoding="utf-8")
    assert 'f"자막이 「{sighting.surface}」 표기로 이름을 부른다"' in derive_src
