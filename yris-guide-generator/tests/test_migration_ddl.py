"""materialized_view 정본 DDL 검증 — fail-closed gate 기록·4튜플·6신호·컬럼 정합(defect D·소유 DDL)."""

from __future__ import annotations

import re
from pathlib import Path

_RAW = (
    Path(__file__).resolve().parents[1]
    / "migrations"
    / "0016_materialize_materialized_view.sql"
).read_text(encoding="utf-8")
_DDL = re.sub(r"[ \t]+", " ", _RAW)  # 정렬 공백 정규화(단일 공백 검사).


def test_gate_passed_columns_are_fail_closed():
    """defect D: gate1_passed/gate2_passed는 DEFAULT false(fail-closed) — 미실행 행이 통과 주장 금지.

    검역 해제 `WHERE gate1_passed AND gate2_passed`가 신뢰하는 값이라 DEFAULT true는
    fail-open(게이트 미실행분 통과)이다.
    """
    assert "gate1_passed BOOLEAN NOT NULL DEFAULT false" in _DDL
    assert "gate2_passed BOOLEAN NOT NULL DEFAULT false" in _DDL
    assert "gate1_passed BOOLEAN NOT NULL DEFAULT true" not in _DDL
    assert "gate2_passed BOOLEAN NOT NULL DEFAULT true" not in _DDL


def test_four_tuple_primary_key():
    """식별자 4튜플 PK(작품·N·언어·블록) 정규화."""
    assert "PRIMARY KEY (anime_id, boundary_n, lang, block_type)" in _DDL


def test_six_risk_signals_present():
    """위험 신호 6종 컬럼(v_review_queue 정합)."""
    for sig in (
        "signal_forward_bleed",
        "signal_harness",
        "signal_enriched_auto",
        "signal_name_auto",
        "signal_masking_fallback",
        "signal_isolation",
    ):
        assert f"{sig} BOOLEAN NOT NULL DEFAULT false" in _DDL


def test_quarantine_confirm_columns_present():
    """검역 유지 확인 감사 컬럼(confirm_quarantine_hold — 정본 DDL 포함, 픽스처 정렬)."""
    assert "quarantine_confirmed_by BIGINT" in _DDL
    assert "quarantine_confirmed_at TIMESTAMPTZ" in _DDL


def test_boundary_n_not_episode_n():
    """스포일러 경계는 boundary_n(as-of-N 누적 뷰) — episode_n 금지(명명 규약)."""
    assert "boundary_n" in _DDL
    assert "episode_n INTEGER" not in _DDL
