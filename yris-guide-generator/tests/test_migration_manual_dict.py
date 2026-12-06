"""0044·0045·0103 수기 사전 DDL 정적 단정 — 테이블·정규화 키·CHECK·match_stage 6종·계약 함수·철회.

라이브 적용·왕복은 `-m pg` 계열(`tests/contract/test_manual_term_surface.py`)이 검증하고, 여기서는
DSN 없이도 지켜져야 하는 텍스트 속성과 **어휘 3중 일치**(enum·contracts.enums·DDL CHECK)를 고정한다
(선례 = test_migration_ddl·test_migration_masking_stamp).
"""

from __future__ import annotations

import re
from pathlib import Path

from contracts import enums
from pipeline.process.models import MatchStage

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_TABLE = (_MIGRATIONS / "0044_process_glossary_manual_term.sql").read_text(encoding="utf-8")
_SURFACE = (_MIGRATIONS / "0045_publish_contract_manual_term_surface.sql").read_text(
    encoding="utf-8"
)
_WITHDRAW = (_MIGRATIONS / "0103_publish_manual_term_withdraw.sql").read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", _TABLE)  # 줄바꿈·정렬 공백 정규화(단일 공백 검사).
_FLAT_WITHDRAW = re.sub(r"\s+", " ", _WITHDRAW)
# 정규화 문자류 정본 — 생성 열(0044)의 표현식. 철회 함수가 대상 행을 찾는 식이 이것과 갈리면
# 등재는 멀쩡히 서 있는데 철회가 「그런 등재가 없다」고 답한다(무증상 무효).
_NORMALIZE = "lower(regexp_replace(surface_en, '[[:space:]·・''’.-]', '', 'g'))"


def test_manual_term_table_is_created_idempotently():
    """재적용 멱등(`CREATE TABLE IF NOT EXISTS`·`CREATE INDEX IF NOT EXISTS` — README 규약)."""
    assert "CREATE TABLE IF NOT EXISTS glossary_manual_term" in _TABLE
    assert "CREATE INDEX IF NOT EXISTS glossary_manual_term_by_anime" in _TABLE


def test_uniqueness_axis_is_the_normalized_surface_not_the_raw_one():
    """키가 정규화 표면이다 — 원 표면이 키면 분리자 변형마다 등재가 갈려 수렴 채널이 무효가 된다."""
    assert "PRIMARY KEY (anime_id, surface_key)" in _FLAT
    assert "surface_key TEXT NOT NULL GENERATED ALWAYS AS" in _FLAT
    assert "STORED" in _FLAT  # 생성 열 = 직접 INSERT로 우회 불가


def test_normalization_rule_matches_the_python_authority_character_class():
    """SQL 정규화 문자류가 파이썬 정본(`normalize_surface_key`)과 같다 — 갈리면 조회가 등재를 못 찾는다."""
    assert _NORMALIZE in _FLAT


def test_registered_entry_cannot_be_empty_or_spelling_less():
    """등재 = "이 표기로 쓴다"다 — 값 없는 등재·공백 표면은 유령 행(계약 함수 검증의 이중 방어)."""
    assert "display_ko  TEXT NOT NULL" in _TABLE
    assert "CHECK (btrim(surface_en) <> '')" in _TABLE
    assert "CHECK (btrim(display_ko) <> '')" in _TABLE
    assert "CHECK (surface_key <> '')" in _TABLE


def test_match_stage_vocabulary_is_identical_in_three_places():
    """어휘 3중 일치(코드 enum · 계약 상수 · DDL CHECK) — 갈리면 코드가 쓰는 값을 DB가 거부한다."""
    ddl = re.search(r"match_stage IN \(([^)]*)\)", _FLAT)
    assert ddl is not None
    values = tuple(v.strip().strip("'") for v in ddl.group(1).split(","))
    assert values == enums.GLOSSARY_MATCH_STAGES
    assert values == tuple(s.value for s in MatchStage)


def test_new_buckets_are_added_without_dropping_the_original_four():
    """음차·정확 키 등 기존 4종은 유지 — 값 제거는 기존 행을 CHECK 위반으로 만든다(추가형 개정)."""
    for stage in ("exact-key", "fuzzy", "llm-judge", "transliteration", "semantic", "manual-dict"):
        assert f"'{stage}'" in _FLAT


def test_zero_zero_one_two_stays_an_immutable_ledger():
    """0012는 불변 장부 — CHECK 교체는 신규 번호의 추가형 ALTER로만 얹힌다(선례 0028·0031)."""
    base = (_MIGRATIONS / "0012_process_glossary_entry.sql").read_text(encoding="utf-8")
    assert "semantic" not in base
    assert "manual-dict" not in base
    assert "DROP CONSTRAINT IF EXISTS glossary_entry_match_stage_check" in _TABLE


def test_write_contract_is_security_definer_with_pinned_search_path():
    """계약 함수는 SECURITY DEFINER + search_path 고정 — admin은 raw GRANT가 없다(주입 방어)."""
    assert "CREATE OR REPLACE FUNCTION contract.register_manual_term(" in _SURFACE
    assert (
        "LANGUAGE plpgsql\nSECURITY DEFINER\nSET search_path = public, contract, pg_temp"
        in _SURFACE
    )


def test_write_contract_enforces_actor_and_non_blank_inputs():
    # 적재 시점 거부가 계약이다(소화 시점 실패 마커로 미루지 않는다 — 0023·0033과 같은 규율).
    assert "actor_id는 필수다" in _SURFACE  # 0045 원문(불변 장부) — 이름 전환은 0096 전문 재정의
    assert "등재 표면이 비었다" in _SURFACE
    assert "등재 표기가 비었다" in _SURFACE


def test_write_contract_upserts_by_constraint_name_and_touches_updated_at():
    """충돌은 제약 이름으로 지목(컬럼 목록은 동명 파라미터와 모호 — 0033 라이브 실측) + 교정 시각 갱신."""
    assert "ON CONFLICT ON CONSTRAINT glossary_manual_term_pkey DO UPDATE" in _SURFACE
    assert "updated_at = now_ts" in _SURFACE
    assert "ON CONFLICT (anime_id, surface_key)" not in _SURFACE


def test_write_contract_grant_is_scoped_to_the_contract_schema():
    # raw 테이블은 미GRANT — 계약 함수 EXECUTE만(0023·0033과 같은 규율, 롤 존재 시에만 멱등 적용).
    assert "GRANT EXECUTE ON FUNCTION" in _SURFACE
    assert "contract.register_manual_term(BIGINT, TEXT, TEXT, BIGINT) TO yris_admin_api" in _SURFACE
    assert "GRANT SELECT ON glossary_manual_term" not in _SURFACE


# ── 0103 철회 표시 ────────────────────────────────────────────────────
def test_withdrawal_columns_are_added_idempotently():
    """0044는 불변 장부 — 스탬프 3열은 신규 번호의 `ADD COLUMN IF NOT EXISTS`로 얹힌다(README 규약)."""
    for column in ("withdrawn_at TIMESTAMPTZ", "withdrawn_by TEXT", "withdraw_reason TEXT"):
        assert f"ADD COLUMN IF NOT EXISTS {column}" in _FLAT_WITHDRAW
    assert "withdrawn_at" not in _TABLE  # 원 장부는 손대지 않는다.


def test_withdrawal_stamp_keeps_time_and_actor_together():
    """둘 중 하나만 있는 행은 감사에서 읽을 수 없다(등록 철회·억제 해제 스탬프와 같은 규율)."""
    assert "DROP CONSTRAINT IF EXISTS glossary_manual_term_withdrawn_ck" in _FLAT_WITHDRAW
    assert "CHECK ((withdrawn_at IS NULL) = (withdrawn_by IS NULL))" in _FLAT_WITHDRAW


def test_withdrawal_is_a_mark_not_a_delete():
    """행을 지우면 등재 이력이 통째로 사라지고 재등재가 최초 등재와 구분되지 않는다."""
    assert "DELETE FROM glossary_manual_term" not in _WITHDRAW
    assert "SET withdrawn_at    = now_ts" in _WITHDRAW


def test_withdrawal_function_finds_the_row_by_the_same_normalization_as_the_generated_column():
    """대조 축이 갈리면 등재는 서 있는데 철회가 「그런 등재가 없다」고 답한다(무증상 무효)."""
    assert _NORMALIZE in _FLAT_WITHDRAW


def test_withdrawal_function_is_security_definer_with_pinned_search_path():
    """어드민 서버에는 raw 테이블 권한이 없다 — 계약 함수가 대신 쓴다(주입 방어로 search_path 고정)."""
    assert "CREATE OR REPLACE FUNCTION contract.withdraw_manual_term(" in _WITHDRAW
    assert (
        "LANGUAGE plpgsql\nSECURITY DEFINER\nSET search_path = public, contract, pg_temp"
        in _WITHDRAW
    )


def test_withdrawal_function_takes_the_actor_as_a_required_name():
    """행위자 축은 어드민 이름이고 결손·공백은 적재 시점 거부다(0096 이후 쓰기 계약 공통)."""
    assert "actor_name TEXT DEFAULT NULL" in _WITHDRAW
    assert "IF actor_name IS NULL OR btrim(actor_name) = '' THEN" in _WITHDRAW
    assert "행위자 이름은 필수다(철회자 감사)" in _WITHDRAW


def test_withdrawing_a_surface_that_was_never_registered_is_refused():
    """위장 성공 금지 — 오타로 친 표면에도 성공을 돌려주면 어드민은 물러졌다고 믿는다."""
    assert "등재되지 않은 표면은 철회할 수 없다" in _WITHDRAW


def test_withdrawing_twice_keeps_the_first_stamp():
    """반환의 의미는 「이 등재가 철회 상태인가」다 — 재시도를 오류로 돌리지 않고 최초 철회자를 지킨다."""
    assert "IF already_at IS NOT NULL THEN\n        RETURN true;" in _WITHDRAW


def test_reregistration_clears_the_withdrawal_stamp():
    """재등재가 곧 철회 해제다(별도 해제 표면 없음) — 0096 정의를 같은 시그니처로 교체한다."""
    assert "CREATE OR REPLACE FUNCTION contract.register_manual_term(" in _WITHDRAW
    for reset in ("withdrawn_at    = NULL", "withdrawn_by    = NULL", "withdraw_reason = NULL"):
        assert reset in _WITHDRAW


def test_the_read_surface_exposes_the_withdrawal_without_moving_the_old_columns():
    """`CREATE OR REPLACE VIEW`는 기존 컬럼의 이름·타입·순서를 그대로 요구한다 — 개정은 끝에만 붙는다."""
    view = _FLAT_WITHDRAW.split("CREATE OR REPLACE VIEW contract.v_glossary_manual_term AS")[1]
    body = view.split("FROM glossary_manual_term t;")[0]
    assert body.index("t.updated_at") < body.index("(t.withdrawn_at IS NOT NULL) AS is_withdrawn")
    for column in ("t.withdrawn_at", "t.withdrawn_by", "t.withdraw_reason"):
        assert column in body


def test_withdrawal_grant_is_scoped_to_the_contract_schema():
    # raw 테이블은 미GRANT — 신규 함수 EXECUTE만(교체분은 이름·시그니처가 같아 GRANT가 유지된다).
    assert (
        "contract.withdraw_manual_term(BIGINT, TEXT, TEXT, TEXT) TO yris_admin_api" in _WITHDRAW
    )
    assert "GRANT SELECT ON glossary_manual_term" not in _WITHDRAW
