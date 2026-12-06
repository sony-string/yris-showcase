"""`v_song_review_queue` 개정 DDL(0162) 검증 — `song_key`(결합 키)·`row_key`(식별자 축) 동봉.

두 키의 의미가 스키마 문면에 서야 소비자(admin-api)가 다른 뜻으로 읽지 못한다: ① `song_key`는
활성 물질화 delta의 fold 키라 링크 행과 같은 원천이고 물질화 전·미해석 줄에서는 NULL이다(결합
키이지 식별자 축이 아니다) ② `row_key`는 두 가지 모두 NULL 불가라 읽기 전용 매핑의 식별자 축이
된다. 0126은 불변 장부라 신규 번호의 DROP 후 재창조로만 얹혔는지도 함께 고정한다(FDH-141 SD-8).
"""

from __future__ import annotations

import re
from pathlib import Path

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_RAW = (_MIGRATIONS / "0162_publish_contract_song_review_queue_keys.sql").read_text(encoding="utf-8")
_DDL = re.sub(r"[ \t]+", " ", _RAW)
_BODY = re.sub(r"--[^\n]*", "", _DDL)  # 주석 제거본 — 설명 문구에 걸리는 단정 방지
_FLAT = re.sub(r"\s+", " ", _BODY)  # 줄바꿈까지 접은 본문 — 여러 줄 표현 대조용


def test_view_is_recreated_not_replaced() -> None:
    """열 추가 개정은 DROP 후 재창조다 — 0126을 고치지 않고 신규 번호로 얹는다(불변 장부)."""
    assert "DROP VIEW IF EXISTS contract.v_song_review_queue" in _BODY
    assert "CREATE VIEW contract.v_song_review_queue AS" in _BODY
    assert "CREATE OR REPLACE VIEW" not in _BODY


def test_song_key_comes_from_active_materialized_delta() -> None:
    """`song_key`의 원천은 활성 06 delta의 fold 키다 — 링크 행(song_link.song_key)과 같은 원천이라
    소비자의 곡명→슬러그 재파생이 사라진다(SD-8이 기각한 위험의 해소)."""
    assert "FROM delta_active_pointer p" in _FLAT
    assert "AND v.version = p.active_version" in _FLAT
    assert "JOIN delta_fact f ON f.delta_version_id = v.delta_version_id" in _FLAT
    assert "AND p.block = 'music-releases'" in _FLAT
    assert "f.payload -> 'music' -> 0 ->> 'title' = s.title" in _FLAT
    assert "k.fold_key AS song_key" in _FLAT


def test_song_key_join_is_outer_and_deterministic() -> None:
    """물질화 전 곡이 목록에서 사라지면 안 된다(LEFT JOIN — NULL로 선다). 같은 곡명의 활성 사실이
    여럿이어도 결과가 실행마다 갈리면 안 된다(ORDER + LIMIT 고정)."""
    assert "LEFT JOIN LATERAL" in _FLAT
    assert "ORDER BY v.episode_ordinal, v.version, f.delta_fact_id LIMIT 1" in _FLAT


def test_issue_branch_carries_no_song_key() -> None:
    """미해석 줄은 곡이 아니다 — 링크 자리도 결합 키도 없다."""
    assert "NULL::TEXT AS song_key" in _FLAT


def test_row_key_is_total_and_collision_safe() -> None:
    """`row_key`는 두 가지 모두 NULL 불가여야 식별자 축이 된다. 가지 표지와 백킹 PK 전체를 US(0x1F)
    구분자로 이어 해시한다 — 구분자 없는 연결은 서로 다른 튜플이 같은 문자열로 접힐 수 있고, issue
    가지의 PK는 (anime_id, title, kind, episode_range) 4축이라 넷이 전부 실려야 한다(0090)."""
    assert "md5('song' || chr(31) || s.anime_id::text || chr(31) || s.title) AS row_key" in _FLAT
    assert (
        "md5('issue' || chr(31) || i.anime_id::text || chr(31) || i.title"
        " || chr(31) || i.kind || chr(31) || i.episode_range) AS row_key" in _FLAT
    )


def test_grant_is_reissued_for_recreated_view() -> None:
    """재창조 객체는 GRANT가 함께 사라진다 — 0126과 같은 규율로 재부여한다(contract 스키마만)."""
    assert "GRANT SELECT ON contract.v_song_review_queue TO yris_admin_api" in _BODY
    assert re.search(r"IF EXISTS \(SELECT 1 FROM pg_roles WHERE rolname = 'yris_admin_api'\)", _BODY)
