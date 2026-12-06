"""`-m pg` 챗봇 근거 뷰 부여 재실행(0185) 실 PG 시험 — FDH-254.

운영에서 0184가 `chatbot_api` 생성 전에 적용돼 role 조건부 부여를 건너뛰었다. 그 순서(0184 적용 →
계정 생성 → 0185 적용)를 role 이름을 잠시 바꾸는 방식으로 재현한다(`chatbot_role_hidden`). 권한은
`has_*_privilege`로 읽고, 실제 조회는 `SET ROLE chatbot_api`로 한 번 돈다.

YRIS_TEST_PG_DSN 미설정 시 전량 skip.
"""

from __future__ import annotations

import os

import pytest

from tests.support.recall_views import (
    RECALL_MIGRATION,
    RECALL_VIEWS,
    chatbot_role_hidden,
    recall_grant_migration_sql,
    reset_and_apply,
)

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")

_SOURCE_TABLES = (
    "embedding", "delta_version", "delta_fact", "delta_active_pointer",
    "glossary_entry", "anime_meta", "episode_axis",
)


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 챗봇 근거 뷰 부여 재실행 실 PG 시험 skip")
    psycopg = pytest.importorskip("psycopg")
    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        reset_and_apply(cur)
    yield conn
    with conn.cursor() as cur:
        cur.execute("RESET ROLE;")
    conn.close()


def _chatbot_privileges(cur) -> dict[str, object]:
    """`chatbot_api`가 가진 권한 — 근거 뷰 4권한과, 0이어야 하는 나머지 표면의 개수."""
    cur.execute("SELECT has_schema_privilege('chatbot_api', 'contract', 'USAGE')")
    privileges: dict[str, object] = {"usage": cur.fetchone()[0]}
    for view in RECALL_VIEWS:
        cur.execute("SELECT has_table_privilege('chatbot_api', %s, 'SELECT')", (f"contract.{view}",))
        privileges[view] = cur.fetchone()[0]
    # 이름이 아니라 oid로 묻는다 — 조건 평가 순서에 따라 다른 스키마의 뷰 이름을 contract로 풀 수 있다.
    cur.execute(
        "SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace"
        " WHERE n.nspname = 'contract' AND c.relkind = 'v' AND c.relname <> ALL(%s)"
        " AND has_table_privilege('chatbot_api', c.oid, 'SELECT')",
        (list(RECALL_VIEWS),),
    )
    privileges["other_contract_views"] = cur.fetchone()[0]
    cur.execute(
        "SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace"
        " WHERE n.nspname = 'contract' AND has_function_privilege('chatbot_api', p.oid, 'EXECUTE')"
    )
    privileges["contract_functions"] = cur.fetchone()[0]
    cur.execute(
        "SELECT count(*) FROM unnest(%s::text[]) t WHERE has_table_privilege('chatbot_api', t, 'SELECT')",
        (list(_SOURCE_TABLES),),
    )
    privileges["source_tables"] = cur.fetchone()[0]
    return privileges


_NOTHING = {
    "usage": False, **dict.fromkeys(RECALL_VIEWS, False),
    "other_contract_views": 0, "contract_functions": 0, "source_tables": 0,
}
_RECALL_ONLY = {**_NOTHING, "usage": True, **dict.fromkeys(RECALL_VIEWS, True)}


def _acl_snapshot(cur) -> list[tuple]:
    cur.execute(
        "SELECT c.relname, c.relacl::text FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace"
        " WHERE n.nspname = 'contract' ORDER BY c.relname"
    )
    relations = cur.fetchall()
    cur.execute(
        "SELECT p.oid::regprocedure::text, p.proacl::text FROM pg_proc p"
        " JOIN pg_namespace n ON n.oid = p.pronamespace WHERE n.nspname = 'contract' ORDER BY 1"
    )
    functions = cur.fetchall()
    cur.execute("SELECT nspacl::text FROM pg_namespace WHERE nspname = 'contract'")
    return [*relations, *functions, cur.fetchone()]


def test_regrant_without_the_chatbot_role_finishes_with_a_notice(pg_conn) -> None:
    """(a) 계정 없음 — 0184·0185 모두 오류 없이 끝나고, 0185가 자기 이름으로 NOTICE를 낸다."""
    notices: list[str] = []
    pg_conn.add_notice_handler(lambda diag: notices.append(diag.message_primary or ""))
    with pg_conn.cursor() as cur:
        with chatbot_role_hidden(cur):
            reset_and_apply(cur, roles=("admin_api",))
        privileges = _chatbot_privileges(cur)
    assert privileges == _NOTHING  # 둘 다 부여를 건너뛰었다 — 다음 연번이 다시 내야 하는 상태
    assert any(n.startswith("0184: role chatbot_api") for n in notices), notices
    assert any(n.startswith("0185: role chatbot_api") for n in notices), notices


def test_regrant_after_a_late_role_gives_exactly_the_recall_privileges(pg_conn) -> None:
    """(b) 운영 재현 — 0184 적용 → 계정 생성 → 0185 적용: USAGE·뷰 3개 SELECT만 생긴다."""
    with pg_conn.cursor() as cur:
        with chatbot_role_hidden(cur):
            reset_and_apply(cur, through=RECALL_MIGRATION, roles=("admin_api",))
        before = _chatbot_privileges(cur)  # 계정은 있는데 권한이 없다(운영 10-05 실측과 같은 상태)
        cur.execute(recall_grant_migration_sql())
        after = _chatbot_privileges(cur)
        cur.execute("SET ROLE chatbot_api;")
        try:
            for view in RECALL_VIEWS:
                cur.execute(f"SELECT count(*) FROM contract.{view}")
                assert cur.fetchone()[0] == 0
        finally:
            cur.execute("RESET ROLE;")
    assert before == _NOTHING
    assert after == _RECALL_ONLY


def test_reapplying_the_regrant_changes_no_privilege(pg_conn) -> None:
    """(c) 멱등 — 이미 부여된 상태에서 0185를 두 번 더 적용해도 계약 표면 권한이 같다."""
    with pg_conn.cursor() as cur:
        before = _acl_snapshot(cur)
        privileges_before = _chatbot_privileges(cur)
        cur.execute(recall_grant_migration_sql())
        cur.execute(recall_grant_migration_sql())
        after = _acl_snapshot(cur)
        privileges_after = _chatbot_privileges(cur)
    assert after == before
    assert privileges_before == privileges_after == _RECALL_ONLY
