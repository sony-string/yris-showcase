"""`onboarding_config` 정본 DDL 검증 — 등재 컬럼·결손 표현 가능성·블록 enum·진입점 부재."""

from __future__ import annotations

import re
from pathlib import Path

from contracts.enums import BLOCK_TYPES

_RAW = (
    Path(__file__).resolve().parents[1]
    / "migrations"
    / "0025_orchestration_onboarding_config.sql"
).read_text(encoding="utf-8")
_DDL = re.sub(r"[ \t]+", " ", _RAW)  # 정렬 공백 정규화(단일 공백 검사).
# 주석 제거본 — "컬럼이 없다"는 단정은 설명 주석의 언급에 걸리면 안 된다.
_BODY = re.sub(r"--[^\n]*", "", _DDL)


def test_arch_enumerated_columns_present() -> None:
    """ 등재 항목 6종(작품·진입점·블록 집합·토글·필러 그룹·시즌 폴백)이 전부 있다."""
    assert "anime_id BIGINT PRIMARY KEY" in _DDL
    assert "wiki_entrypoint TEXT" in _DDL
    assert "block_selection TEXT[] NOT NULL DEFAULT '{}'" in _DDL
    assert "source_toggles JSONB" in _DDL
    assert "filler_arc_groups JSONB" in _DDL
    assert "season_mapping_fallback JSONB" in _DDL


def test_required_materials_stay_nullable_so_deficient_config_is_representable() -> None:
    """필수 재료 결손 config는 잡이 **명시 거부**할 관측 대상(케이스 27) — NOT NULL로 막지 않는다.

    `wiki_entrypoint NOT NULL`이면 결손 행을 만들 수 없어 "config 부재"와 "필수 재료 결손"이
    구분되지 않는다(두 경로가 별개 거부 사유).
    """
    assert "wiki_entrypoint TEXT NOT NULL" not in _DDL
    assert "block_selection TEXT[] NOT NULL DEFAULT '{}'" in _DDL  # 빈 집합 = 결손


def test_block_selection_constrained_to_ten_block_enum() -> None:
    """블록 선택 집합은 enum 10종 밖 값을 담을 수 없다 — 허용값은 `contracts.enums` 정본을 그대로.

    리터럴을 복사해 두면 정본이 바뀌어도 DDL·테스트가 함께 낡은 채 초록으로 통과한다.
    """
    assert "onboarding_config_block_selection_ck" in _BODY
    for block in BLOCK_TYPES:
        assert f"'{block}'" in _BODY


def test_blank_wiki_entrypoint_is_rejected_while_missing_one_stays_representable() -> None:
    """공백 문자열 진입점은 `is_complete`가 완전한 config로 오판한다 — 스키마가 막는다.

    결손 표현(NULL)은 그대로 열려 있어야 케이스 27의 "필수 재료 결손" 거부 경로가 산다.
    """
    assert "onboarding_config_wiki_entrypoint_ck" in _BODY
    assert "wiki_entrypoint IS NULL OR btrim(wiki_entrypoint) <> ''" in _BODY


def test_no_roster_entrypoint_column() -> None:
    """ko.wikipedia 로스터 진입점은 운영자 입력 항목이 아니다 — 해소 기록은 `anime_meta` 소재.

    아키텍처가 "선등재·미배선" 계획을 폐지하고 자동 유도로 확정했다(테이블 신설).
    """
    assert "roster_entrypoint" not in _BODY
    assert "roster_resolution" not in _BODY
