"""수동 재확인 기록 표면 DDL(0163) 검증 — `record_song_link_verification`.

세 규칙이 계약 문면에 서야 준수 의무가 데이터로 남는다: ① 재설정 일수는 호출자가 넘기고 계약은
약관 상한(1~30일, SD-6)만 거부한다 — 플랫폼별 임계의 정본은 잡 설정이고 「임계를 아는 주체는 코드
한 곳」(0030)이라 계약에 값이 박히면 소유가 두 곳이 된다 ② 확인자가 행에 남는다 — 저장 없는 필수
인자는 장식이고 약관 준수 증적은 「누가」까지다 ③ 사람이 확인을 마치면 `verify_failed` 마커가
해소된다 — 죽음 감지는 `status='removed'` 몫이라는 0030의 축 분리 그대로다(FDH-141 SD-10).
"""

from __future__ import annotations

import re
from pathlib import Path

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_RAW = (_MIGRATIONS / "0163_publish_contract_song_link_verification.sql").read_text(encoding="utf-8")
_DDL = re.sub(r"[ \t]+", " ", _RAW)
_BODY = re.sub(r"--[^\n]*", "", _DDL)  # 주석 제거본 — 설명 문구에 걸리는 단정 방지
_FLAT = re.sub(r"\s+", " ", _BODY)  # 줄바꿈까지 접은 본문 — 여러 줄 표현 대조용


def test_verifier_column_is_added_additively() -> None:
    """0027·0030은 불변 장부다 — 확인자 열은 신규 번호의 추가형 ALTER로만 얹는다. NULL 허용이어야
    기존 파이프라인 자동 확인 경로(열을 모른 채 계속 쓴다)가 깨지지 않는다."""
    assert "ADD COLUMN IF NOT EXISTS last_verified_by TEXT" in _BODY
    assert "SET NOT NULL" not in _BODY


def test_function_signature_and_definer() -> None:
    """actor는 계약 관례상 필수인데 PG가 default 뒤 non-default를 금지한다 — DEFAULT NULL + 본문
    강제(0050 선례). admin-api는 raw GRANT가 없어 SECURITY DEFINER가 통행 수단이다."""
    assert (
        "CREATE OR REPLACE FUNCTION contract.record_song_link_verification("
        " link_id UUID, verify_days INTEGER, actor_name TEXT DEFAULT NULL ) RETURNS BOOLEAN" in _FLAT
    )
    assert "SECURITY DEFINER" in _BODY
    assert "SET search_path = public, contract, pg_temp" in _BODY


def test_days_are_caller_supplied_and_capped_at_terms_limit() -> None:
    """계약은 값이 아니라 규정을 진다 — 1~30일 밖은 P0001로 거부하고, 임계 값 자체는 담지 않는다."""
    assert "verify_days < 1 OR verify_days > 30" in _BODY
    assert "재검증 기한 일수는 1~30이다" in _RAW
    assert "make_interval(days => verify_days)" in _BODY
    assert not re.search(r"\b21\b", _BODY), "플랫폼 임계 값이 계약에 박히면 정본(잡 설정)과 소유가 갈린다"


def test_recording_resets_both_stamps_and_clears_failure_marker() -> None:
    """기록 = 확인 시각·기한 재설정 + 실패 마커 해소 + 확인자 각인 — 넷이 한 UPDATE다."""
    assert "SET last_verified_at = now_ts" in _FLAT
    assert "verify_due_at = now_ts + make_interval(days => verify_days)" in _FLAT
    assert "verify_failed = false" in _FLAT
    assert "last_verified_by = btrim(record_song_link_verification.actor_name)" in _FLAT


def test_missing_link_and_missing_actor_are_loud() -> None:
    """부재 행 UPDATE 0건은 조용한 성공이 되기 쉽다 — ROW_COUNT를 세어 시끄럽게 거부한다."""
    assert "GET DIAGNOSTICS touched = ROW_COUNT" in _BODY
    assert "그 링크가 없다" in _RAW
    assert "actor_name은 필수다" in _RAW


def test_grant_covers_new_surface_only() -> None:
    assert (
        "GRANT EXECUTE ON FUNCTION contract.record_song_link_verification(UUID, INTEGER, TEXT)"
        " TO yris_admin_api" in _FLAT
    )
    assert re.search(r"IF EXISTS \(SELECT 1 FROM pg_roles WHERE rolname = 'yris_admin_api'\)", _BODY)
