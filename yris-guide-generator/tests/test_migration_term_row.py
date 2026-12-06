"""0048 용어 행 DDL 정적 단정 — 예약 네임스페이스·비인물 고정·유령 키 금지·0012 불변.

라이브 적용·왕복은 `-m pg` 계열(`tests/contract/test_pg_pipeline_stores.py`)이 검증하고, 여기서는
DSN 없이도 지켜져야 하는 텍스트 속성과 **키 계열 3종의 어휘 비충돌**을 고정한다
(선례 = test_migration_ddl·test_migration_manual_dict).
"""

from __future__ import annotations

import re
from pathlib import Path

from pipeline.extract.vocab import Block, EntityKind
from pipeline.process.glossary import TERM_KEY_SEGMENT, term_entity_id

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_TERM_ROW = (_MIGRATIONS / "0048_process_glossary_term_row.sql").read_text(encoding="utf-8")
_BASE = (_MIGRATIONS / "0012_process_glossary_entry.sql").read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", _TERM_ROW)


def test_term_namespace_collides_with_neither_key_family():
    """`term`은 엔티티 종류 어휘에도 블록 슬러그에도 없다 — 세 계열이 한 키 공간을 안전하게 나눈다.

    가운데 성분이 겹치면 용어 행이 엔티티·주제 키를 덮어써 표기 권위가 통째로 뒤바뀐다.
    """
    assert TERM_KEY_SEGMENT not in {kind.value for kind in EntityKind}
    assert TERM_KEY_SEGMENT not in {block.value for block in Block}
    assert term_entity_id(42, "Grand Line") == f"42:{TERM_KEY_SEGMENT}:grandline"


def test_term_row_is_pinned_to_non_person_at_the_schema_layer():
    """용어 행이 인물로 새면 마스킹 표면·이름 정책이 오염된다(게이팅 회귀 금지 반경) — 코드 규칙의 이중
    방어."""
    assert "glossary_entry_term_row_ck" in _TERM_ROW
    assert "is_person = false" in _FLAT


def test_term_row_with_an_empty_normalized_key_is_refused():
    # 정규화 결과가 빈 표면(구두점뿐)은 어떤 표면과도 대조되지 않는 유령 행이다(0044와 같은 규칙).
    assert "entity_id <> (anime_id::text || ':term:')" in _FLAT


def test_constraint_is_applied_additively_and_idempotently():
    """0012는 불변 장부다 — 제약은 신규 번호에서 DROP IF EXISTS → ADD 순으로 얹는다(선례 0031·0034)."""
    assert "DROP CONSTRAINT IF EXISTS glossary_entry_term_row_ck" in _TERM_ROW
    assert _TERM_ROW.index("DROP CONSTRAINT IF EXISTS") < _TERM_ROW.index("ADD CONSTRAINT")
    assert "CREATE TABLE" not in _TERM_ROW  # 신규 테이블 아님(0012 확장)


def test_zero_zero_one_two_stays_an_immutable_ledger():
    """기존 행·PK 불변 — entity_id nullable화(PK 교체)를 택하지 않은 것이 키 설계의 전제다."""
    assert "PRIMARY KEY (anime_id, entity_id)" in _BASE
    assert "entity_id      TEXT NOT NULL" in _BASE
    assert "ALTER TABLE" not in _BASE
    assert "DROP CONSTRAINT glossary_entry_pkey" not in _TERM_ROW


def test_glossary_view_needs_no_revision_for_term_rows():
    """계약 뷰가 엔티티 조인이 아니라 용어 행이 그대로 실린다 — 실측 근거를 DDL에 못 박는다.

    현 정의처는 0114다(등재 전체 표면). 모순 관측을 붙이는 lateral 조인은 있으나 **엔티티 축 조인은
    없다** — 그 조인이 붙는 순간 엔티티 없는 용어 행이 표면에서 통째로 사라진다.
    """
    view = (_MIGRATIONS / "0114_publish_contract_glossary_surface.sql").read_text(encoding="utf-8")
    body = view[view.index("CREATE OR REPLACE VIEW contract.v_glossary AS") :]
    body = body[: body.index("DROP VIEW")]
    assert "FROM glossary_entry ge" in body
    assert "JOIN entity" not in body
    assert "entity_name" not in body
