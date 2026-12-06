"""`song_search_attempt` DDL(0035) 검증 — 후보 0 곡의 재검색 백오프·정지 축.

스키마가 지켜야 하는 것 셋: ① 곡·플랫폼당 1행(시도 이력이 부풀지 않는다) ② 기한 없는 행이
만들어지지 않는다(선정 술어가 `now >= next_attempt_at` 한 식이라 NULL은 판정 불가) ③ 정지 여부를
컬럼으로 굳히지 않는다(상한은 잡 설정 — 행에 박으면 설정 변경이 기존 곡에 닿지 않는다).
"""

from __future__ import annotations

import re
from pathlib import Path

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_RAW = (_MIGRATIONS / "0035_process_song_search_attempt.sql").read_text(encoding="utf-8")
_DDL = re.sub(r"[ \t]+", " ", _RAW)
_BODY = re.sub(r"--[^\n]*", "", _DDL)  # 주석 제거본 — 설명 문구에 걸리는 단정 방지
_FLAT = re.sub(r"\s+", " ", _BODY)


def test_attempt_row_is_unique_per_song_and_platform() -> None:
    """(작품, 곡, 플랫폼)당 1행 — 시도 이력이 잡 수만큼 쌓이면 백오프 판정이 무의미해진다."""
    assert "PRIMARY KEY (anime_id, song_key, platform)" in _FLAT


def test_deadline_columns_are_not_nullable() -> None:
    """ 동형 — 기한 없는 행은 존재하지 않는다(선정 술어가 한 식이다)."""
    assert re.search(r"last_attempt_at TIMESTAMPTZ NOT NULL", _FLAT)
    assert re.search(r"next_attempt_at TIMESTAMPTZ NOT NULL", _FLAT)


def test_no_default_hides_a_missing_deadline() -> None:
    """기한 산출은 설정을 아는 코드의 몫 — DEFAULT는 누락을 조용한 값으로 덮는다(0030과 같은 규율)."""
    assert "DEFAULT" not in _BODY


def test_stop_decision_is_not_frozen_into_a_column() -> None:
    """상한은 잡 설정이다(코드 기본값 금지) — 정지 플래그를 행에 두면 설정 변경이 기존 곡에 닿지 않는다."""
    for frozen in ("exhausted", "stopped", "search_failure_limit"):
        assert frozen not in _BODY


def test_platform_vocabulary_matches_the_link_table() -> None:
    """플랫폼 어휘는 공식 API 2종 — `song_link.platform`과 갈리면 조인 축이 어긋난다."""
    assert "platform IN ('youtube', 'spotify')" in _FLAT


def test_failure_count_cannot_record_a_non_failure() -> None:
    """행의 존재 자체가 '실패가 있었다'는 뜻이다 — 0회 행은 의미가 없다."""
    assert "failure_count > 0" in _FLAT


def test_no_search_response_copy_is_persisted() -> None:
    """저장 규정 — 이 테이블에 질의·응답 사본 컬럼이 없다."""
    for forbidden in ("query", "title", "external_id", "video_id", "track_id", "url"):
        assert forbidden not in _BODY
