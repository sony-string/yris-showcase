"""마이그레이션 0001(SPEC-FDH-12-chatbot-api §5) — 케이스 53과 빈 DB 적용(head까지)."""

from __future__ import annotations

import uuid

import psycopg
import pytest
from alembic import command
from psycopg import sql
from psycopg.errors import CheckViolation, UniqueViolation

from tests.guide_chat.conftest import alembic_config
from tests.guide_chat.support import Harness

pytestmark = pytest.mark.pg


async def _insert_turn(h: Harness, uid: str, *, request_id: str, status: str = "done") -> None:
    await h.rows(
        "INSERT INTO turn (conversation_id, anime_id, user_uid, question, episode_cut_answer,"
        " episode_cut_basis, lang, status, request_id)"
        " VALUES (gen_random_uuid(), 1, %s, 'q', 1, 'view', 'ko', %s, %s)",
        uid,
        status,
        request_id,
    )


@pytest.mark.case(53)
async def test_turn_same_user_and_request_id_twice_rejected_by_db(pool) -> None:
    h = Harness(pool)
    request_id = str(uuid.uuid4())
    await _insert_turn(h, h.uid, request_id=request_id)
    with pytest.raises(UniqueViolation) as info:
        await _insert_turn(h, h.uid, request_id=request_id)
    assert info.value.diag.constraint_name == "turn_user_request_uq"


@pytest.mark.case(53)
async def test_turn_second_streaming_row_for_one_account_rejected_by_db(pool) -> None:
    h = Harness(pool)
    await _insert_turn(h, h.uid, request_id=str(uuid.uuid4()), status="streaming")
    with pytest.raises(UniqueViolation) as info:
        await _insert_turn(h, h.uid, request_id=str(uuid.uuid4()), status="streaming")
    assert info.value.diag.constraint_name == "turn_user_streaming_uq"


async def test_turn_streaming_rows_of_two_accounts_and_many_finished_rows_allowed(pool) -> None:
    h = Harness(pool)
    for uid in (h.uid, str(uuid.uuid4())):
        await _insert_turn(h, uid, request_id=str(uuid.uuid4()), status="streaming")
        await _insert_turn(h, uid, request_id=str(uuid.uuid4()), status="done")
        await _insert_turn(h, uid, request_id=str(uuid.uuid4()), status="aborted")
    assert await h.count("turn") == 6


@pytest.mark.parametrize(
    ("column", "value"),
    [("status", "queued"), ("lang", "jp"), ("episode_cut_basis", "other"), ("result", "refused")],
    ids=["status", "lang", "basis-kind", "result"],
)
async def test_turn_enum_columns_reject_unknown_value(pool, column: str, value: str) -> None:
    h = Harness(pool)
    await _insert_turn(h, h.uid, request_id=str(uuid.uuid4()))
    with pytest.raises(CheckViolation):
        await h.rows(sql.SQL("UPDATE turn SET {} = %s").format(sql.Identifier(column)), value)


def test_alembic_upgrade_head_on_empty_database_creates_every_table(empty_database: str) -> None:
    command.upgrade(alembic_config(empty_database), "head")
    with psycopg.connect(empty_database) as conn:
        tables = conn.execute(
            "SELECT tablename FROM pg_tables WHERE schemaname = 'public' ORDER BY tablename"
        ).fetchall()
    assert [row[0] for row in tables] == [
        "alembic_version",
        "conversation",
        "model_price",
        "setting",
        "subtitle_embedding",
        "turn",
        "visitor_limit_window",
    ]
