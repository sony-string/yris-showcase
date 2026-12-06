"""`name_exposure_policy.surfaces` 확장 DDL 검증 — 다표면 영속·백필·fail-closed·원본 불변.

마스킹·완결도 비교·뷰 입력 해시가 **같은 영속 성분**을 봐야 표면 간 판정이 어긋나지 않는다.
빈 표면 목록은 아무것도 가리지 않아 fail-open이므로(게이팅 회귀 금지) 등재 자체를 거부한다.
"""

from __future__ import annotations

import re
from pathlib import Path

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_RAW = (_MIGRATIONS / "0028_process_name_exposure_policy_surfaces.sql").read_text(encoding="utf-8")
_DDL = re.sub(r"[ \t]+", " ", _RAW)  # 정렬 공백 정규화(단일 공백 검사).
_ORIGINAL = (_MIGRATIONS / "0013_process_name_exposure_policy.sql").read_text(encoding="utf-8")


def test_surfaces_is_persisted_as_text_array_not_derived() -> None:
    """다표면 목록은 파생 계산이 아니라 컬럼 영속(표면 간 재계산 불일치 0)."""
    assert "ADD COLUMN IF NOT EXISTS surfaces TEXT[] NOT NULL" in _DDL


def test_existing_rows_are_backfilled_from_the_single_surface() -> None:
    """백필 없이 빈 배열로 남기면 기존 정책 행의 마스킹 대상이 0개가 된다(fail-open)."""
    assert "SET surfaces = ARRAY[surface]" in _DDL
    assert "WHERE cardinality(surfaces) = 0" in _DDL


def test_default_is_dropped_so_missing_surfaces_fails_loud() -> None:
    """백필용 기본값은 제거한다 — 표면을 대지 않은 INSERT는 조용한 빈 정책 대신 실패한다(조용한 성공 금지)."""
    assert "ALTER COLUMN surfaces DROP DEFAULT" in _DDL


def test_empty_surface_list_is_rejected_and_prose_surface_must_be_included() -> None:
    """fail-closed: 빈 목록 거부 + 프로즈 누출 검사 대상 `surface`가 목록 안에 있어야 한다."""
    assert "name_exposure_policy_surfaces_ck" in _DDL
    assert "cardinality(surfaces) >= 1 AND surface = ANY (surfaces)" in _DDL


def test_extension_is_idempotent_on_reapply() -> None:
    """마이그레이션은 순번대로 재적용될 수 있다 — 제약 재추가가 중복 에러로 죽지 않아야 한다."""
    assert "DROP CONSTRAINT IF EXISTS name_exposure_policy_surfaces_ck" in _DDL


def test_original_migration_is_left_untouched() -> None:
    """기존 마이그레이션은 불변 장부 — 확장이 0013으로 새어 들어가지 않았다."""
    assert "surfaces" not in _ORIGINAL
