"""`-m pg` 챗봇 계정 `public` USAGE(0194) 실 PG 시험 — FDH-254 · yris-chatbot-api#10.

기본 PG는 `public`에 PUBLIC USAGE가 있어 운영 사고가 재현되지 않는다. 그래서 시험 트랜잭션 안에서
운영 ACL을 흉내 낸다 — PUBLIC·`chatbot_api`의 `public` USAGE를 회수하고, 적용 계정(guide_gen 역할)에는
운영과 같이 grant option 없는 USAGE·CREATE만 준다. 마스터 단계는 그 계정에 USAGE WITH GRANT OPTION을
주는 것이다. 트랜잭션은 끝에 되돌려 다른 시험의 `public` ACL을 건드리지 않는다.

YRIS_TEST_PG_DSN 미설정 시 전량 skip.
"""

from __future__ import annotations

import os

import pytest

from tests.support.recall_views import MIGRATIONS_DIR, chatbot_role_hidden, reset_and_apply

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")

_MIGRATION = "0194_publish_recall_public_schema_usage.sql"
# 운영 guide_gen(= yoyo 적용 계정) 역할. role은 클러스터 전역이라 운영 이름과 겹치지 않게 짓는다.
_MIGRATOR = "guide_gen_fdh254_migrator"
# 챗봇 engine의 근거 조회 모양 — 사고가 난 `embedding <=> %s::vector`.
_RECALL_QUERY = "SELECT chunk_key FROM contract.v_recall_chunk ORDER BY embedding <=> %s::vector LIMIT 5"


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 챗봇 public USAGE 실 PG 시험 skip")
    psycopg = pytest.importorskip("psycopg")
    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        reset_and_apply(cur)
    yield conn
    conn.close()


def _migration_sql() -> str:
    return (MIGRATIONS_DIR / _MIGRATION).read_text(encoding="utf-8")


def _imitate_prod_public_acl(cur) -> None:
    """운영 `public` ACL — PUBLIC USAGE 없음, 적용 계정은 grant option 없는 UC(`guide_gen=UC/yris_master`)."""
    cur.execute(
        "DO $$ BEGIN"
        f" IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = '{_MIGRATOR}') THEN"
        f"  CREATE ROLE {_MIGRATOR} NOLOGIN;"
        " END IF; END $$;"
    )
    cur.execute("REVOKE USAGE ON SCHEMA public FROM PUBLIC;")
    cur.execute("REVOKE USAGE ON SCHEMA public FROM chatbot_api;")  # 픽스처 적재가 준 것까지 걷는다
    cur.execute(f"GRANT USAGE, CREATE ON SCHEMA public TO {_MIGRATOR};")


def _apply_as_migrator(cur) -> None:
    cur.execute(f"SET ROLE {_MIGRATOR};")
    cur.execute(_migration_sql())
    cur.execute("RESET ROLE;")


def _as_chatbot(conn, cur, sql: str, params: tuple = ()) -> str:
    """`chatbot_api`로 한 문장 — 성공이면 `ok`, 실패면 SQLSTATE. 세이브포인트라 바깥 트랜잭션은 산다."""
    import psycopg

    try:
        with conn.transaction():
            cur.execute("SET ROLE chatbot_api;")
            cur.execute(sql, params)
            cur.fetchall()
            cur.execute("RESET ROLE;")
    except psycopg.Error as exc:
        outcome = exc.sqlstate or "unknown"
    else:
        outcome = "ok"
    cur.execute("SELECT current_user = session_user")  # 세이브포인트 되돌림이 SET ROLE도 되돌렸다
    assert cur.fetchone()[0] is True
    return outcome


def _chatbot_public_acl(cur) -> list[tuple]:
    cur.execute(
        "SELECT x.privilege_type, x.is_grantable FROM pg_namespace n, aclexplode(n.nspacl) x"
        " WHERE n.nspname = 'public' AND x.grantee = 'chatbot_api'::regrole ORDER BY 1"
    )
    return cur.fetchall()


def _public_usage(cur) -> bool:
    cur.execute("SELECT has_schema_privilege('chatbot_api', 'public', 'USAGE')")
    return cur.fetchone()[0]


def _collect(conn) -> list[tuple[str, str, str]]:
    messages: list[tuple[str, str, str]] = []
    conn.add_notice_handler(
        lambda d: messages.append((d.severity_nonlocalized or "", d.sqlstate or "", d.message_primary or ""))
    )
    return messages


def test_prod_public_acl_hides_vector_until_the_master_step_and_the_grant(pg_conn) -> None:
    """운영 재현 — 42704 → 마스터 단계 없이 적용(WARNING만, 권한 0) → 마스터 단계 뒤 적용: 근거 조회 통과."""
    messages = _collect(pg_conn)
    vector = ("[0.1,0.2,0.3]",)
    with pg_conn.transaction(force_rollback=True), pg_conn.cursor() as cur:
        _imitate_prod_public_acl(cur)
        incident = (
            _as_chatbot(pg_conn, cur, "SELECT '[1]'::vector"),
            _as_chatbot(pg_conn, cur, _RECALL_QUERY, vector),
        )

        _apply_as_migrator(cur)  # 마스터 단계 없음 — 운영의 첫 적용 상태
        without_option = (_public_usage(cur), list(messages))
        messages.clear()

        cur.execute(f"GRANT USAGE ON SCHEMA public TO {_MIGRATOR} WITH GRANT OPTION;")  # 마스터 단계
        _apply_as_migrator(cur)
        with_option = (_public_usage(cur), list(messages), _chatbot_public_acl(cur))
        reads = (
            _as_chatbot(pg_conn, cur, "SELECT '[1]'::vector"),
            _as_chatbot(pg_conn, cur, _RECALL_QUERY, vector),
            # USAGE는 이름 찾기만 연다 — 원천 테이블은 여전히 거부(read-view 케이스 22).
            _as_chatbot(pg_conn, cur, "SELECT 1 FROM embedding LIMIT 1"),
        )

    assert incident == ("42704", "42704")
    usage, notices = without_option
    assert usage is False
    assert ("WARNING", "01007", 'no privileges were granted for "public"') in notices, notices
    assert any(
        s == "WARNING" and m.startswith("0194: chatbot_api 에 public USAGE 가 없다") for s, _, m in notices
    ), notices
    usage, notices, acl = with_option
    assert usage is True
    assert notices == []  # 부여가 실제로 붙으면 경고가 없다
    assert acl == [("USAGE", False)]  # USAGE 하나, 남에게 넘길 수 없다(CREATE·grant option 없음)
    assert reads == ("ok", "ok", "42501")


def test_reapplying_after_the_master_step_changes_nothing(pg_conn) -> None:
    """재적용 — 마스터가 같은 부여를 이미 해 둔 운영 상태: 권한은 USAGE 그대로, 두 번째 적용은 ACL 불변.

    첫 적용은 부여자가 적용 계정인 같은 USAGE 항목을 하나 더 남길 수 있다(받는 권한은 같다).
    """
    messages = _collect(pg_conn)
    with pg_conn.transaction(force_rollback=True), pg_conn.cursor() as cur:
        _imitate_prod_public_acl(cur)
        cur.execute(f"GRANT USAGE ON SCHEMA public TO {_MIGRATOR} WITH GRANT OPTION;")
        cur.execute("GRANT USAGE ON SCHEMA public TO chatbot_api;")  # 2026-10-07 마스터 수동 부여
        acl = []
        for _ in range(2):
            _apply_as_migrator(cur)
            cur.execute("SELECT nspacl::text FROM pg_namespace WHERE nspname = 'public'")
            acl.append(cur.fetchone()[0])
        privileges = set(_chatbot_public_acl(cur))
    assert acl[1] == acl[0]
    assert privileges == {("USAGE", False)}
    assert [m for _, _, m in messages if m.startswith("0194")] == []


def test_public_usage_without_the_chatbot_role_finishes_with_a_notice(pg_conn) -> None:
    """계정 없음 — 오류 없이 끝나고 0194 이름으로 NOTICE를 낸다(부여·재확인 둘 다 건너뜀)."""
    messages = _collect(pg_conn)
    with pg_conn.cursor() as cur, chatbot_role_hidden(cur):
        cur.execute(_migration_sql())
    assert any(s == "NOTICE" and m.startswith("0194: role chatbot_api") for s, _, m in messages), messages
    assert not any(s == "WARNING" for s, _, _ in messages), messages
