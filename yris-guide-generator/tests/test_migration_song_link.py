"""`song_link` 정본 DDL 검증 — 최소 식별자 저장·상태 5종·`removed` 파기 강제·재검증 축.

저장 규정은 약관 이행이라 코드 레이어 단독 방어로 두지 않는다 — 사멸 시 식별자 파기를
스키마 CHECK가 강제하는지, 검색 응답 사본 컬럼이 새어 들어오지 않았는지를 정적으로 고정한다.
"""

from __future__ import annotations

import re
from pathlib import Path

_RAW = (
    Path(__file__).resolve().parents[1] / "migrations" / "0027_process_song_link.sql"
).read_text(encoding="utf-8")
_DDL = re.sub(r"[ \t]+", " ", _RAW)  # 정렬 공백 정규화(단일 공백 검사).
# 주석 제거본 — "컬럼이 없다"는 단정은 설명 주석의 언급에 걸리면 안 된다.
_BODY = re.sub(r"--[^\n]*", "", _DDL)


def test_platform_enum_is_two_official_apis() -> None:
    """플랫폼 = 공식 API 2종만(FR-19 — 비공식 소스 금지)."""
    assert "platform TEXT NOT NULL" in _DDL
    assert "CHECK (platform IN ('youtube', 'spotify'))" in _DDL


def test_status_enum_includes_removed_death_state() -> None:
    """상태 5종 — `candidate→approved|rejected` · `manual` 수기 · `removed` 재검증 사멸."""
    assert (
        "CHECK (status IN ('candidate', 'approved', 'rejected', 'manual', 'removed'))" in _DDL
    )
    assert "status TEXT NOT NULL DEFAULT 'candidate'" in _DDL


def test_removed_rows_must_have_identifier_and_url_purged() -> None:
    """`removed` = 최소 식별자·URL 즉시 파기("실패 시 삭제") — 행은 곡 키·상태·사유만 잔존.

    파기 누락 행이 남으면 API Data 무기한 보유가 되므로 스키마 수준에서 거부한다.
    """
    assert "song_link_removed_purged_ck" in _DDL
    assert "status <> 'removed' OR (external_id IS NULL AND url IS NULL)" in _DDL
    assert "removed_reason TEXT" in _DDL


def test_only_minimal_identifiers_are_persisted() -> None:
    """저장은 최소 식별자(videoId/trackId + URL)만 — 검색 응답 나머지는 비영속."""
    assert "external_id TEXT" in _DDL
    assert "url TEXT" in _DDL
    lowered = _BODY.lower()
    for leaked in ("snippet", "thumbnail", "raw_response", "channel_title", "duration", "isrc"):
        assert leaked not in lowered


def test_revalidation_axis_columns_present_with_fail_visible_markers() -> None:
    """재검증 축 = `last_verified_at`(due 판정) + 실패 마커 + 플랫폼 강등 마커(조용한 방치 0)."""
    assert "last_verified_at TIMESTAMPTZ" in _DDL
    assert "verify_failed BOOLEAN NOT NULL DEFAULT false" in _DDL
    assert "platform_degraded BOOLEAN NOT NULL DEFAULT false" in _DDL


def test_review_surface_columns_present() -> None:
    """링크 표면(`v_song_link`) 표시 컬럼 — 곡명은 자체 수집 데이터, 점수는 수기 행 NULL."""
    assert "link_id UUID PRIMARY KEY" in _DDL
    assert "song_key TEXT NOT NULL" in _DDL
    assert "song_title TEXT NOT NULL" in _DDL
    assert "artist TEXT" in _DDL
    assert "match_score NUMERIC(5,3)" in _DDL


def test_due_batch_index_excludes_only_purged_rows() -> None:
    """due 인덱스는 검증할 식별자가 없는 사멸 행만 뺀다 — 기각 행은 대상에 남는다.

    due 판정식은 경과 시간만 보고 status를 보지 않는다. 술어를 좁혀 기각분을 빼면 식별자를
    보유한 채 재검증도 파기도 받지 않는 보유 경로가 생긴다("재검증 또는 삭제").
    """
    assert "song_link_verify_due" in _BODY
    assert "WHERE status <> 'removed'" in _BODY
