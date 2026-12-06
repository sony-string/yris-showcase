"""`anime_meta`·`anime_meta_episode` 정본 DDL 검증 — 타이틀 3종+KO·회차명 양 축 provenance·교정 마커.

계약 표면(`v_anime_meta`)이 이 두 테이블의 UNION 위에 얹히므로,
컬럼 어휘가 그 표면 계약과 1:1인지를 정적으로 고정한다(개명 = 어드민 병렬 소비자 계약 파손).

**유효 스키마 = 0026(원형) + 0029(교정 마커 축 교체)**. 0026은 불변 장부라 원형 그대로
남고, 마커의 소화 축은 0029가 상태 열거에서 **마지막 교정 시각**으로 바꾼다.
"""

from __future__ import annotations

import re
from pathlib import Path

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_RAW = (_MIGRATIONS / "0026_collect_anime_meta.sql").read_text(encoding="utf-8")
_RAW_0029 = (_MIGRATIONS / "0029_collect_anime_meta_corrected_at.sql").read_text(encoding="utf-8")
_DDL_0029 = re.sub(r"[ \t]+", " ", _RAW_0029)
# 주석 제거 + 개행 접기 — 문장 단위 검사(설명 주석의 언급·줄바꿈 정렬에 걸리지 않게).
_FLAT_0029 = re.sub(r"\s+", " ", re.sub(r"--[^\n]*", "", _RAW_0029))
_DDL = re.sub(r"[ \t]+", " ", _RAW)  # 정렬 공백 정규화(단일 공백 검사).
# 주석 제거본 — "컬럼이 없다"는 단정은 설명 주석의 언급에 걸리면 안 된다.
_BODY = re.sub(r"--[^\n]*", "", _DDL)


def test_anilist_three_titles_and_ko_columns_present() -> None:
    """작품 타이틀 3종(AniList native/romaji/english) + KO(TMDB) — 수집 대상 전부."""
    assert "anime_id BIGINT PRIMARY KEY" in _DDL
    for column in ("title_native TEXT", "title_romaji TEXT", "title_english TEXT", "title_ko TEXT"):
        assert column in _DDL


def test_ko_missing_marker_is_not_a_persisted_column() -> None:
    """KO 미확보 마커 = 계약 표면 산출값 `title_ko IS NULL`(영속 컬럼 아님 — 수기 입력 시 자동 해소).

    컬럼으로 영속하면 교정 후에도 마커가 남아 MON-5 잔량이 부풀고, 표면 산출식과 갈라진다.
    """
    assert "title_ko_missing" not in _BODY


def test_manual_provenance_axis_present_on_every_correctable_field() -> None:
    """수기 우선 보호의 축 — 계약 ④ 교정 대상 3필드가 각각 provenance를 갖는다."""
    assert "title_ko_provenance TEXT" in _DDL
    assert "episode_title_en_provenance TEXT" in _DDL
    assert "episode_title_ko_provenance TEXT" in _DDL
    assert _DDL.count("IN ('collected', 'manual')") == 3


def test_value_and_provenance_are_paired_so_recollect_cannot_overwrite_manual() -> None:
    """provenance 없는 값은 재수집 upsert가 수기 여부를 판별 못 해 보호가 뚫린다 — 쌍 강제."""
    for constraint in (
        "anime_meta_title_ko_provenance_ck",
        "anime_meta_episode_title_en_provenance_ck",
        "anime_meta_episode_title_ko_provenance_ck",
    ):
        assert constraint in _DDL
    assert "(title_ko IS NULL) = (title_ko_provenance IS NULL)" in _DDL


def test_episode_axis_is_keyed_by_anime_and_ordinal() -> None:
    """회차 축 = 1행/회차, 식별은 `episode_axis`와 같은 논리 참조(통산 회차 — 코드 스탬프)."""
    assert "PRIMARY KEY (anime_id, episode_ordinal)" in _DDL
    assert "episode_title_en TEXT" in _DDL
    assert "episode_title_ko TEXT" in _DDL


def test_correction_marker_columns_are_paired_on_both_axes() -> None:
    """교정 마커 두 컬럼은 함께 존재하거나 함께 비어 있다 — 클리어 = 둘 다 NULL(0029 축 기준)."""
    assert _FLAT_0029.count("(correction_field IS NULL) = (corrected_at IS NULL)") == 2
    assert _FLAT_0029.count("ADD CONSTRAINT anime_meta_correction_marker_ck") == 1
    assert _FLAT_0029.count("ADD CONSTRAINT anime_meta_episode_correction_marker_ck") == 1


def test_correction_marker_digest_axis_is_the_last_correction_time() -> None:
    """마커의 소화 축 = **마지막 교정 시각** — 상태 열거로는 compare-and-clear가 불가능하다.

    "내가 읽은 그 교정"을 식별할 판별값이 없으면 소화 중 도착한 신규 교정까지 지워 유실이 난다.
    """
    for table in ("anime_meta", "anime_meta_episode"):
        assert f"ALTER TABLE {table} ADD COLUMN IF NOT EXISTS corrected_at TIMESTAMPTZ" in _FLAT_0029
        assert f"ALTER TABLE {table} DROP COLUMN IF EXISTS correction_state" in _FLAT_0029
    # 감지 인덱스도 새 축으로 재생성(옛 축 부분 인덱스는 컬럼과 함께 정리).
    assert _FLAT_0029.count("WHERE corrected_at IS NOT NULL") == 2
    assert _FLAT_0029.count("DROP INDEX IF EXISTS") == 2


def test_marker_migration_is_additive_and_leaves_0026_untouched() -> None:
    """0026은 불변 장부다 — 마커 형태 변경은 신규 번호의 ALTER로 얹는다(README 규약·선례 0028)."""
    assert "corrected_at" not in _DDL  # 원형 파일은 그대로
    assert "ALTER TABLE" not in _DDL
    # 재적용 멱등: 컬럼 추가·제약 교체가 IF EXISTS/IF NOT EXISTS 경유.
    assert _FLAT_0029.count("DROP CONSTRAINT IF EXISTS") == 2
    assert _FLAT_0029.count("ADD COLUMN IF NOT EXISTS corrected_at") == 2


def test_existing_pending_markers_are_backfilled_toward_reprocessing() -> None:
    """백필 실패 방향은 **재처리**다 — 근사 시각이 어긋나면 클리어가 실패해 다음 잡이 다시 처리한다."""
    assert _FLAT_0029.count("SET corrected_at = updated_at") == 2
    assert _FLAT_0029.count("WHERE correction_field IS NOT NULL AND corrected_at IS NULL") == 2


def test_correction_marker_target_fields_match_write_contract_enum() -> None:
    """마커 대상 필드 = 쓰기 계약 ④ field enum(작품 축 title_ko · 회차 축 en/ko). 0029도 이 축은 불변."""
    assert "correction_field TEXT CHECK (correction_field IN ('title_ko'))" in _DDL
    assert "CHECK (correction_field IN ('episode_title_en', 'episode_title_ko'))" in _DDL


def test_roster_resolution_record_lives_here_not_in_onboarding_config() -> None:
    """로스터 진입점 해소 기록은 이 테이블 소재 — 쓰기 주체만."""
    assert "roster_resolution JSONB" in _DDL
