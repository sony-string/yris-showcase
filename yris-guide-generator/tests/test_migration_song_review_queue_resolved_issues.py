"""`v_song_review_queue` 개정 DDL(0164) 검증 — 해소된 미해석 줄은 싣지 않는다.

미해석 줄의 화면 목적은 「무엇을 고쳐야 곡이 들어오나」다(0090). 같은 (작품, 곡명)의 곡 자산이
서면 그 물음은 해소되는데, 뷰가 줄을 계속 실으면 같은 곡명이 실패 행과 곡 행으로 중복 표시된다.
raw 삭제는 해법이 아니다 — 줄의 수명이 마지막 카탈로그 수집(권위적 교체)이라 다음 재수집이 같은
줄을 되살린다. 그래서 해소 판정은 뷰 술어로 선다(FDH-141 실사용 발견).
"""

from __future__ import annotations

import re
from pathlib import Path

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_RAW = (_MIGRATIONS / "0164_publish_contract_song_review_queue_resolved_issues.sql").read_text(
    encoding="utf-8"
)
_DDL = re.sub(r"[ \t]+", " ", _RAW)
_BODY = re.sub(r"--[^\n]*", "", _DDL)  # 주석 제거본 — 설명 문구에 걸리는 단정 방지
_FLAT = re.sub(r"\s+", " ", _BODY)  # 줄바꿈까지 접은 본문 — 여러 줄 표현 대조용


def test_view_is_replaced_in_place_keeping_grants() -> None:
    """컬럼 목록이 그대로라 CREATE OR REPLACE다 — DROP이 없으니 0162의 GRANT가 그대로 산다."""
    assert "CREATE OR REPLACE VIEW contract.v_song_review_queue AS" in _BODY
    assert "DROP VIEW" not in _BODY
    assert "GRANT" not in _BODY, "재부여가 보이면 DROP 경로다 — 이 개정의 전제(GRANT 보존)가 깨졌다"


def test_resolved_issue_lines_are_excluded_by_matching_asset() -> None:
    """같은 (작품, 곡명)의 곡 자산이 서 있으면 그 미해석 줄은 검수 대상이 아니다."""
    assert (
        "WHERE NOT EXISTS ( SELECT 1 FROM anime_song s"
        " WHERE s.anime_id = i.anime_id AND s.title = i.title )" in _FLAT
    )


def test_diagnosis_rows_are_not_deleted() -> None:
    """해소는 표시의 문제다 — 진단 표의 행(소스에 대한 사실)은 지우지 않는다(0090 규율)."""
    assert "DELETE FROM anime_song_issue" not in _BODY


def test_both_keys_from_0162_survive_the_replacement() -> None:
    """전문 재서술이라 0162의 두 키가 빠지면 조용히 사라진다 — 여기서 고정한다."""
    assert "AS row_key" in _FLAT
    assert "k.fold_key AS song_key" in _FLAT
    assert "NULL::TEXT AS song_key" in _FLAT
