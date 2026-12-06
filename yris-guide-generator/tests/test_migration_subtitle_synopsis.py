"""0191 자막 줄거리 DDL 정적 단정 — 표·어휘 CHECK·코드 어휘 일치·원문 열 없음·활성 부분 유일 색인.

라이브 적용은 `-m pg`(`tests/contract/test_pg_subtitle_synopsis_store.py`)가 검증하고, 여기서는 DSN 없이도
지켜져야 하는 텍스트 속성만 고정한다(선례 = test_migration_episode_plot_basis).
"""

from __future__ import annotations

import re
from pathlib import Path

from pipeline.subtitle.synopsis.store import (
    ENDING_SOURCES,
    ISOLATION_REASONS,
    SENTENCE_STATES,
    STATUSES,
    TRACKS,
    VERDICTS,
)

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_DDL = (_MIGRATIONS / "0191_subtitle_synopsis.sql").read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", re.sub(r"--[^\n]*", "", _DDL))


def _in(column: str, values) -> str:
    return f"{column} IN (" + ", ".join(f"'{v}'" for v in values) + ")"


def test_both_tables_are_created_idempotently_with_version_keys() -> None:
    assert "CREATE TABLE IF NOT EXISTS subtitle_synopsis (" in _FLAT
    assert "CREATE TABLE IF NOT EXISTS subtitle_synopsis_sentence (" in _FLAT
    assert "PRIMARY KEY (anime_id, episode_ordinal, version)" in _FLAT
    assert "PRIMARY KEY (anime_id, episode_ordinal, version, seq)" in _FLAT
    assert "ON DELETE CASCADE" in _FLAT


def test_vocabularies_match_the_code() -> None:
    """어휘가 갈리면 코드가 쓴 판이 적재에서 죽거나, 스키마가 받은 값을 코드가 못 읽는다."""
    for column, values in (
        ("status", STATUSES),
        ("track", TRACKS),
        ("ending_source", ENDING_SOURCES),
        ("state", SENTENCE_STATES),
        ("verdict", VERDICTS),
    ):
        assert _in(column, values) in _FLAT, column
    reasons = "isolation_reason IN ( " + ", ".join(f"'{r}'" for r in ISOLATION_REASONS) + " )"
    assert reasons in _FLAT


def test_one_active_accepted_version_per_episode() -> None:
    assert (
        "CREATE UNIQUE INDEX IF NOT EXISTS subtitle_synopsis_active ON subtitle_synopsis"
        " (anime_id, episode_ordinal) WHERE is_active" in _FLAT
    )
    assert "CHECK (NOT is_active OR status = 'accepted')" in _FLAT
    assert "CHECK ((status = 'isolated') = (isolation_reason IS NOT NULL))" in _FLAT


def test_accepted_sentences_must_be_cited_and_verified_in_the_schema() -> None:
    assert (
        "state <> 'accepted' OR (cardinality(line_anchors) > 0 AND verdict IS NOT DISTINCT FROM 'supported')"
        in _FLAT
    )


def test_no_column_holds_subtitle_text_or_the_overview_itself() -> None:
    """원문 비저장 — 자막 줄 텍스트·개요 본문 열이 없다(다이제스트·줄 번호·영어 서술·이름 표기만)."""
    columns = set(re.findall(r"^\s{4}([a-z_]+)\s", _DDL, flags=re.MULTILINE))
    assert "overview_digest" in columns and "subtitle_digest" in columns
    forbidden = ("overview", "overview_text", "subtitle_text", "raw_text", "lines", "line_text", "quote")
    for column in forbidden:
        assert column not in columns, column
