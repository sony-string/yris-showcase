"""0189 회차 줄거리 원천 판정 장부 DDL 정적 단정 — 표·어휘 CHECK·원천·사유 짝·코드 어휘 일치(0193 강제 사유
포함).

라이브 적용은 `-m pg`(`tests/contract/test_pg_collect_plot_basis.py` 왕복)가 검증하고, 여기서는 DSN 없이도
지켜져야 하는 텍스트 속성만 고정한다(선례 = test_migration_episode_axis_season_source).
"""

from __future__ import annotations

import re
from pathlib import Path

from pipeline.collect.plot_basis import (
    DECISION_REASONS,
    PLOT_BASES,
    REASON_FORCED_SUBTITLE,
    REASON_THIN_WIKI_PLOT,
    SUBTITLE_REASONS,
)

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_DDL = (_MIGRATIONS / "0189_collect_episode_plot_basis.sql").read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", re.sub(r"--[^\n]*", "", _DDL))
_FORCED = (_MIGRATIONS / "0193_collect_episode_plot_basis_forced_reason.sql").read_text(encoding="utf-8")
_FORCED_FLAT = re.sub(r"\s+", " ", re.sub(r"--[^\n]*", "", _FORCED))


def test_plot_basis_table_is_created_idempotently_with_one_row_per_episode() -> None:
    assert "CREATE TABLE IF NOT EXISTS episode_plot_basis" in _FLAT
    assert "PRIMARY KEY (anime_id, episode_ordinal)" in _FLAT


def test_plot_basis_vocabularies_match_the_code() -> None:
    """어휘가 갈리면 코드가 쓴 판정이 적재에서 죽거나, 스키마가 받은 값을 코드가 못 읽는다 — 사유 CHECK의
    정본은 마지막으로 다시 건 0193이다(0189는 강제 사유가 없던 어휘)."""
    basis = "CHECK (basis IN (" + ", ".join(f"'{b}'" for b in PLOT_BASES) + "))"
    reason = "reason IN (" + ", ".join(f"'{r}'" for r in DECISION_REASONS) + ")"
    earlier = [r for r in DECISION_REASONS if r != REASON_FORCED_SUBTITLE]
    before = "reason IN (" + ", ".join(f"'{r}'" for r in earlier) + ")"
    assert basis in _FLAT
    assert before in _FLAT
    assert reason in _FORCED_FLAT


def test_subtitle_basis_is_paired_with_the_thin_plot_or_forced_reason_in_the_schema() -> None:
    assert f"CHECK ((basis = 'subtitle') = (reason = '{REASON_THIN_WIKI_PLOT}'))" in _FLAT
    reasons = ", ".join(f"'{r}'" for r in SUBTITLE_REASONS)
    pair = f"CHECK ( (basis = 'subtitle') = (reason IN ({reasons})) )"
    assert pair in _FORCED_FLAT


def test_the_forced_reason_migration_replaces_both_constraints_idempotently() -> None:
    for name in ("episode_plot_basis_reason_ck", "episode_plot_basis_pair_ck"):
        assert f"DROP CONSTRAINT IF EXISTS {name}" in _FORCED_FLAT
        assert f"ADD CONSTRAINT {name} CHECK" in _FORCED_FLAT


def test_the_decision_keeps_its_material_and_stamp_but_no_raw_text() -> None:
    """판정 재료(글자 수·기준·리비전)와 스탬프는 남기고 원문은 남기지 않는다."""
    for column in (
        "wiki_english_chars INTEGER NOT NULL",
        "threshold_chars INTEGER NOT NULL",
        "source_revision TEXT NOT NULL DEFAULT ''",
        "decided_job_id TEXT",
        "decided_at TIMESTAMPTZ NOT NULL DEFAULT now()",
    ):
        assert column in _FLAT
    assert not re.search(r"\b(prose|plot_text|sanitized_text|raw)\b", _FLAT)
