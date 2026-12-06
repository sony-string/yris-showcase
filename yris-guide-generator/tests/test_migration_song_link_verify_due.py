"""`song_link` 확장 DDL(0030) 검증 — 재검증 기한·수기 대기 상태·승인 단일화.

세 규칙이 스키마 수준에서 서야 코드 규율이 무너져도 데이터가 버틴다: ① 기한 없는 행이 만들어지지
않는다 ② 수기 대기 행에 식별자가 실리지 않는다 ③ 곡·플랫폼당 승인은 1행이다.
0027은 불변 장부라 추가형 ALTER로만 얹혔는지도 함께 고정한다.
"""

from __future__ import annotations

import re
from pathlib import Path

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_RAW = (_MIGRATIONS / "0030_process_song_link_verify_due.sql").read_text(encoding="utf-8")
_DDL = re.sub(r"[ \t]+", " ", _RAW)
_BODY = re.sub(r"--[^\n]*", "", _DDL)  # 주석 제거본 — 설명 문구에 걸리는 단정 방지
_FLAT = re.sub(r"\s+", " ", _BODY)  # 줄바꿈까지 접은 본문 — 여러 줄 CHECK 표현 대조용


def test_verify_due_at_column_is_added_and_sealed_not_null() -> None:
    """ — 기한은 모든 행이 보유한다(기한 없는 행 = 미검증 보유 경로)."""
    assert "ADD COLUMN IF NOT EXISTS verify_due_at TIMESTAMPTZ" in _DDL
    assert "ALTER COLUMN verify_due_at SET NOT NULL" in _DDL
    assert "ALTER COLUMN last_verified_at SET NOT NULL" in _DDL


def test_existing_rows_are_backfilled_toward_immediate_recheck() -> None:
    """기한을 모르는 기존 행은 즉시 due로 둔다 — 반대 방향(먼 미래)은 미검증 보유가 된다."""
    assert "UPDATE song_link SET verify_due_at = now() WHERE verify_due_at IS NULL" in _DDL
    assert "UPDATE song_link SET last_verified_at = now() WHERE last_verified_at IS NULL" in _DDL


def test_no_default_hides_a_missing_deadline() -> None:
    """기한 산출은 플랫폼별 임계를 아는 코드의 몫 — DEFAULT는 누락을 조용한 값으로 덮는다."""
    assert "verify_due_at TIMESTAMPTZ DEFAULT" not in _BODY
    assert "SET DEFAULT" not in _BODY


def test_status_vocabulary_gains_the_manual_pending_state() -> None:
    """ — 차단 중 발견된 곡의 수기 대기 상태(6종)."""
    assert (
        "status IN ('candidate', 'approved', 'rejected', 'manual', 'manual_pending', 'removed')"
        in _FLAT
    )
    # 0027의 인라인 CHECK(자동 명명)를 이름 있는 제약으로 교체한다 — 재적용 멱등.
    assert "DROP CONSTRAINT IF EXISTS song_link_status_check" in _DDL
    assert "ADD CONSTRAINT song_link_status_ck" in _DDL


def test_manual_pending_rows_cannot_carry_identifier_url_or_score() -> None:
    """수기 대기는 아직 아무것도 매칭하지 않은 작업 항목이다(식별자가 실리면 상태 의미가 무너진다)."""
    assert "song_link_pending_empty_ck" in _DDL
    assert (
        "status <> 'manual_pending' OR (external_id IS NULL AND url IS NULL AND match_score IS NULL)"
        in _FLAT
    )


def test_partial_unique_index_seals_one_approval_per_song_and_platform() -> None:
    """ — 승인이 복수면 물질화의 URL 선택 규칙이 없어 결정성과 충돌한다."""
    assert "CREATE UNIQUE INDEX IF NOT EXISTS song_link_approved_unique" in _DDL
    assert "ON song_link (anime_id, song_key, platform)" in _DDL
    assert "WHERE status IN ('approved', 'manual')" in _DDL


def test_due_index_moves_to_the_deadline_axis_and_selects_by_identifier() -> None:
    """판정 축 교체(경과 → 기한). 술어는 식별자 유무 — 확인할 대상이 있는 행만 든다.

    상태 열거로 좁히면 식별자 없는 기각 행(수기 대기 해소분)이 영원히 due로 남아 확인 실패가 쌓인다.
    """
    assert "CREATE INDEX IF NOT EXISTS song_link_verify_due_at" in _BODY
    assert "ON song_link (verify_due_at)" in _BODY
    assert "WHERE external_id IS NOT NULL" in _BODY
    assert "DROP INDEX IF EXISTS song_link_verify_due;" in _BODY  # 옛 축 인덱스 제거


def test_original_song_link_migration_stays_untouched() -> None:
    """0027은 불변 장부다 — 확장은 이 파일의 ALTER로만 얹힌다(README 규약)."""
    original = (_MIGRATIONS / "0027_process_song_link.sql").read_text(encoding="utf-8")
    assert "verify_due_at" not in original
    assert "manual_pending" not in original
    assert "CREATE TABLE" not in _BODY  # 확장 파일이 테이블을 다시 만들지 않는다
