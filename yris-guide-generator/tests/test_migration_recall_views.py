"""챗봇 근거 뷰 DDL(0184) 정적 단정 — SPEC-FDH-112-read-view §4 케이스 1~4(FDH-254).

실 PG 동작은 `tests/contract/test_pg_recall_views.py`(`-m pg`)가 본다. 여기서는 PR CI(DB 없음)에서
문면으로 지킬 수 있는 것만 묶는다: 뷰 3개의 정의 형태, 승인 필터 부재, 권한 문장의 모양과 범위.
"""

from __future__ import annotations

import re
from pathlib import Path

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
_RAW = (_MIGRATIONS / "0184_publish_contract_recall_views.sql").read_text(encoding="utf-8")
_BODY = re.sub(r"--[^\n]*", "", _RAW)  # 주석 제거본 — 설명 문구에 걸리는 단정 방지
_FLAT = re.sub(r"\s+", " ", _BODY)  # 줄바꿈까지 접은 본문 — 여러 줄 표현 대조용

_RECALL_VIEWS = ("v_recall_chunk", "v_recall_glossary", "v_recall_anime")


def _view_body(name: str) -> str:
    start = _FLAT.index(f"CREATE OR REPLACE VIEW contract.{name}")
    return _FLAT[start : _FLAT.index(";", start)]


def test_migration_defines_the_three_recall_views_with_create_or_replace() -> None:
    """케이스 1 — 재적용이 오류 없이 같은 정의가 되려면 `CREATE OR REPLACE VIEW`여야 한다."""
    created = re.findall(r"CREATE\s+(?:OR\s+REPLACE\s+)?VIEW\s+contract\.(\w+)", _BODY)
    assert sorted(created) == sorted(_RECALL_VIEWS)
    for name in _RECALL_VIEWS:
        assert f"CREATE OR REPLACE VIEW contract.{name}" in _FLAT
    assert "DROP VIEW" not in _BODY


def test_views_read_sources_with_owner_rights() -> None:
    """§2.4 5 — 챗봇 계정에는 원천 권한이 없으니 뷰는 소유자 권한으로 읽어야 한다."""
    for name in _RECALL_VIEWS:
        assert "WITH (security_invoker = false) AS" in _view_body(name)


def test_migration_has_no_approval_filter_and_no_progress_bound() -> None:
    """케이스 2 — 승인·게시 상태로 거르지 않는다(SD-7). 진행도 경계도 두지 않는다(ARCH §1)."""
    assert "materialized_view" not in _BODY
    assert "status" not in _BODY
    assert "max_episode_touched" not in _BODY
    assert "lane" not in _BODY


def test_chunk_view_rebuilds_the_delta_id_rule_and_joins_only_active_versions() -> None:
    """§3.2·§5.1 — delta id는 `delta_id_for` 규칙 그대로, 판은 활성 포인터가 가리키는 것만."""
    chunk = _view_body("v_recall_chunk")
    assert (
        "v.anime_id::text || ':' || v.episode_ordinal::text || ':' || v.block"
        " || ':' || f.fold_key || ':' || v.body_hash AS delta_id" in chunk
    )
    assert "AND v.version = p.active_version" in chunk
    assert "SELECT DISTINCT" in chunk  # 같은 id는 하나로 — 청크와 판을 곱하지 않는다(케이스 7·32)
    assert "WHERE v.body_hash <> ''" in chunk  # 해시 없는 판은 id가 없다(케이스 11)
    assert "AND e.source_id = d.delta_id AND e.source_kind = 'delta'" in chunk
    assert "WHERE a.season IS NOT NULL AND a.in_season_no IS NOT NULL" in chunk


def test_glossary_view_drops_only_withdrawn_rows() -> None:
    """§2.2 — 철회 행만 뺀다. 인물·용어 구분이나 표기 유무로 거르지 않는다."""
    glossary = _view_body("v_recall_glossary")
    assert "WHERE g.withdrawn_at IS NULL" in glossary
    assert "is_person" not in glossary
    assert "display_ko IS" not in glossary


def test_migration_revokes_public_execute_on_every_contract_function() -> None:
    """케이스 3 — §3.3의 `ALL FUNCTIONS` 회수 문장이 있고, role 가드 밖에서 적용된다."""
    statement = "REVOKE EXECUTE ON ALL FUNCTIONS IN SCHEMA contract FROM PUBLIC;"
    assert statement in _FLAT
    revoke_at = _BODY.index("REVOKE EXECUTE ON ALL FUNCTIONS")
    before = _BODY[:revoke_at]
    assert before.count("DO $$") == before.count("END $$")  # role 존재와 관계없이 적용(§2.4 3)


def test_migration_sets_no_default_privileges() -> None:
    """케이스 3 — 기본 권한을 걸면 뒤 연번의 계약 객체가 챗봇 계정에 새어 나간다."""
    assert "ALTER DEFAULT PRIVILEGES" not in _BODY


def test_chatbot_role_gets_only_usage_and_the_three_views() -> None:
    """케이스 3 — `chatbot_api`에 `ALL TABLES` 부여 0, SELECT 대상은 뷰 3개뿐, 함수 실행 부여 0."""
    grants = re.findall(r"GRANT\s+(.+?)\s+TO\s+(\w+)\s*;", _FLAT)
    to_chatbot = [privilege for privilege, grantee in grants if grantee == "chatbot_api"]
    assert all(grantee == "chatbot_api" for _, grantee in grants)  # 다른 계정 권한은 건드리지 않는다
    assert "ALL TABLES" not in _FLAT
    assert not any("EXECUTE" in privilege for privilege in to_chatbot)
    selected = sorted(
        re.fullmatch(r"SELECT ON contract\.(\w+)", privilege).group(1)
        for privilege in to_chatbot
        if privilege.startswith("SELECT")
    )
    assert selected == sorted(_RECALL_VIEWS)
    assert "USAGE ON SCHEMA contract" in to_chatbot
    assert len(to_chatbot) == 4


def test_chatbot_grant_is_conditional_on_the_role_with_a_notice_branch() -> None:
    """케이스 4 — role이 없으면 부여만 건너뛰고 NOTICE를 낸다(스킵을 조용히 두지 않는다)."""
    guard = re.search(
        r"DO \$\$ BEGIN IF EXISTS \(SELECT FROM pg_roles WHERE rolname = 'chatbot_api'\) THEN"
        r"(?P<grant>.*?) ELSE (?P<skip>.*?) END IF; END \$\$;",
        _FLAT,
    )
    assert guard is not None
    assert guard.group("grant").count("GRANT ") == 4
    assert "RAISE NOTICE '0184: role chatbot_api" in guard.group("skip")
    assert re.search(r"GRANT\s+\S+\s+ON\s", guard.group("skip")) is None  # 스킵 갈래에 부여 문장 없음
