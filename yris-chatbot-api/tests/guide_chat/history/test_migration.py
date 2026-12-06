"""마이그레이션 0005(SPEC-FDH-356-chatbot §2 · §5) — 케이스 356-1 ~ 356-6."""

from __future__ import annotations

import uuid
from typing import Any

import psycopg
import pytest
import sqlalchemy.exc
from alembic import command
from psycopg.errors import InsufficientPrivilege, RaiseException

from tests.guide_chat.conftest import alembic_config

pytestmark = pytest.mark.pg

NEW_COLUMNS = ["anime_id", "duration_ms", "first_sentence_ms", "trace_id"]
INDEXES = sorted(
    [
        "turn_created_id_idx",
        "turn_anime_id_idx",
        "turn_user_id_idx",
        "turn_visitor_id_idx",
        "turn_result_id_idx",
        "conversation_recent_idx",
        "conversation_anime_recent_idx",
    ]
)


def _scalar(dsn: str, query: str, *params: Any) -> Any:
    with psycopg.connect(dsn) as conn:
        return conn.execute(query, params).fetchone()[0]


def _shape(dsn: str) -> tuple[list[str], list[str]]:
    """(turn의 새 칸, 0005 인덱스) — 이름순."""
    with psycopg.connect(dsn) as conn:
        columns = conn.execute(
            "SELECT column_name FROM information_schema.columns"
            " WHERE table_name = 'turn' AND column_name = ANY(%s) ORDER BY column_name",
            (NEW_COLUMNS,),
        ).fetchall()
        indexes = conn.execute(
            "SELECT indexname FROM pg_indexes WHERE indexname = ANY(%s) ORDER BY indexname", (INDEXES,)
        ).fetchall()
    return [row[0] for row in columns], [row[0] for row in indexes]


def _seed_turn(conn: psycopg.Connection, conversation_id: Any) -> None:
    conn.execute(
        "INSERT INTO turn (conversation_id, user_uid, question, episode_cut_answer, episode_cut_basis,"
        " lang, status, request_id) VALUES (%s, %s, 'q', 1, 'view', 'ko', 'done', gen_random_uuid())",
        (conversation_id, str(uuid.uuid4())),
    )


def _role_exists(dsn: str) -> bool:
    return _scalar(dsn, "SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'admin_api')")


@pytest.mark.case("356-1")
def test_upgrade_fills_turn_anime_id_from_its_conversation_and_sets_not_null(empty_database: str) -> None:
    config = alembic_config(empty_database)
    command.upgrade(config, "0004")
    with psycopg.connect(empty_database, autocommit=True) as conn:
        for anime_id, turns in ((21, 2), (63, 1)):
            conversation = conn.execute(
                "INSERT INTO conversation (user_uid, anime_id, title) VALUES (gen_random_uuid(), %s, 't')"
                " RETURNING id",
                (anime_id,),
            ).fetchone()[0]
            for _ in range(turns):
                _seed_turn(conn, conversation)
    command.upgrade(config, "head")
    with psycopg.connect(empty_database) as conn:
        filled = [row[0] for row in conn.execute("SELECT anime_id FROM turn ORDER BY id").fetchall()]
    not_null = _scalar(
        empty_database,
        "SELECT is_nullable FROM information_schema.columns"
        " WHERE table_name = 'turn' AND column_name = 'anime_id'",
    )
    assert (filled, not_null) == ([21, 21, 63], "NO")


@pytest.mark.case("356-2")
def test_upgrade_with_a_turn_without_conversation_fails_and_rolls_back_everything(
    empty_database: str,
) -> None:
    config = alembic_config(empty_database)
    command.upgrade(config, "0004")
    with psycopg.connect(empty_database, autocommit=True) as conn:
        _seed_turn(conn, uuid.uuid4())
    with pytest.raises(sqlalchemy.exc.DBAPIError) as info:
        command.upgrade(config, "head")
    version = _scalar(empty_database, "SELECT version_num FROM alembic_version")
    assert isinstance(info.value.orig, RaiseException)
    assert (_shape(empty_database), version) == (([], []), "0004")


@pytest.mark.case("356-3")
def test_admin_api_role_can_select_the_three_tables_and_nothing_else(empty_database: str) -> None:
    existed = _role_exists(empty_database)
    with psycopg.connect(empty_database, autocommit=True) as conn:
        if not existed:
            conn.execute("CREATE ROLE admin_api NOLOGIN")
    config = alembic_config(empty_database)
    try:
        command.upgrade(config, "head")
        with psycopg.connect(empty_database, autocommit=True) as conn:
            conn.execute("SET ROLE admin_api")
            counts = [
                conn.execute(f"SELECT count(*) FROM {table}").fetchone()[0]
                for table in ("conversation", "turn", "model_price")
            ]
            with pytest.raises(InsufficientPrivilege):
                conn.execute("INSERT INTO turn DEFAULT VALUES")
            with pytest.raises(InsufficientPrivilege):
                conn.execute("SELECT * FROM setting")
    finally:
        command.downgrade(config, "0004")  # 되돌리기가 권한을 거둔다 — 거둬야 역할도 지울 수 있다
        revoked = not _scalar(empty_database, "SELECT has_table_privilege('admin_api', 'turn', 'SELECT')")
        if not existed:
            with psycopg.connect(empty_database, autocommit=True) as conn:
                conn.execute("DROP ROLE admin_api")
    assert (counts, revoked) == ([0, 0, 0], True)


@pytest.mark.case("356-4")
def test_upgrade_without_admin_api_role_passes_with_one_notice(
    empty_database: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    if _role_exists(empty_database):
        pytest.skip("시험 서버에 admin_api 역할이 이미 있다 — 역할 없는 경우를 만들 수 없다")
    config = alembic_config(empty_database)
    command.upgrade(config, "0004")
    notices: list[str] = []
    connect = psycopg.connect

    def listening(*args: Any, **kwargs: Any) -> psycopg.Connection:
        conn = connect(*args, **kwargs)
        conn.add_notice_handler(lambda diag: notices.append(diag.message_primary or ""))
        return conn

    monkeypatch.setattr(psycopg, "connect", listening)  # migrations/env.py가 이 이름으로 접속한다
    command.upgrade(config, "head")
    monkeypatch.undo()
    version = _scalar(empty_database, "SELECT version_num FROM alembic_version")
    assert (version, len(notices)) == ("0005", 1)
    assert "admin_api" in notices[0]


@pytest.mark.case("356-5")
def test_downgrade_to_0004_drops_columns_and_indexes_and_upgrade_restores_them(empty_database: str) -> None:
    config = alembic_config(empty_database)
    command.upgrade(config, "head")
    command.downgrade(config, "0004")
    after_down = _shape(empty_database)
    command.upgrade(config, "head")
    assert after_down == ([], [])
    assert _shape(empty_database) == (NEW_COLUMNS, INDEXES)


@pytest.mark.case("356-6")
def test_head_database_has_the_seven_admin_indexes(migrated: str) -> None:
    assert _shape(migrated)[1] == INDEXES
