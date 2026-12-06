"""마이그레이션 0004(SPEC-FDH-12-visitor §5) — 케이스 24~26과 되돌리기."""

from __future__ import annotations

import uuid

import psycopg
import pytest
from alembic import command
from psycopg.errors import CheckViolation, UniqueViolation

from tests.guide_chat.conftest import alembic_config
from tests.guide_chat.support import Harness

pytestmark = pytest.mark.pg


async def _insert_turn(
    h: Harness, *, uid: str | None, visitor: str | None, request_id: str, status: str = "done"
) -> None:
    await h.rows(
        "INSERT INTO turn (conversation_id, anime_id, user_uid, visitor_id, question, episode_cut_answer,"
        " episode_cut_basis, lang, status, request_id)"
        " VALUES (gen_random_uuid(), 1, %s, %s, 'q', 1, 'view', 'ko', %s, %s)",
        uid,
        visitor,
        status,
        request_id,
    )


@pytest.mark.case(24)
@pytest.mark.parametrize("both", [False, True], ids=["neither", "both"])
async def test_owner_check_rejects_rows_with_no_owner_or_both_owners(pool, both: bool) -> None:
    h = Harness(pool)
    owner = (h.uid, str(uuid.uuid4())) if both else (None, None)
    with pytest.raises(CheckViolation) as turn_info:
        await _insert_turn(h, uid=owner[0], visitor=owner[1], request_id=str(uuid.uuid4()))
    with pytest.raises(CheckViolation) as conversation_info:
        await h.rows(
            "INSERT INTO conversation (user_uid, visitor_id, anime_id, title) VALUES (%s, %s, 1, 't')", *owner
        )
    assert (turn_info.value.diag.constraint_name, conversation_info.value.diag.constraint_name) == (
        "turn_owner_ck",
        "conversation_owner_ck",
    )


@pytest.mark.case(25)
async def test_second_streaming_turn_of_one_visitor_rejected_by_db(pool) -> None:
    h = Harness(pool)
    visitor = str(uuid.uuid4())
    await _insert_turn(h, uid=None, visitor=visitor, request_id=str(uuid.uuid4()), status="streaming")
    with pytest.raises(UniqueViolation) as info:
        await _insert_turn(h, uid=None, visitor=visitor, request_id=str(uuid.uuid4()), status="streaming")
    assert info.value.diag.constraint_name == "turn_visitor_streaming_uq"


@pytest.mark.case(25)
async def test_same_visitor_and_request_id_twice_rejected_by_db(pool) -> None:
    h = Harness(pool)
    visitor, request_id = str(uuid.uuid4()), str(uuid.uuid4())
    await _insert_turn(h, uid=None, visitor=visitor, request_id=request_id)
    with pytest.raises(UniqueViolation) as info:
        await _insert_turn(h, uid=None, visitor=visitor, request_id=request_id)
    assert info.value.diag.constraint_name == "turn_visitor_request_uq"


async def test_streaming_turns_of_two_visitors_and_a_member_are_allowed(pool) -> None:
    h = Harness(pool)
    for uid, visitor in ((None, str(uuid.uuid4())), (None, str(uuid.uuid4())), (h.uid, None)):
        await _insert_turn(h, uid=uid, visitor=visitor, request_id=str(uuid.uuid4()), status="streaming")
    assert await h.count("turn") == 3


@pytest.mark.case(26)
def test_upgrade_keeps_member_rows_written_before_0004(empty_database: str) -> None:
    config = alembic_config(empty_database)
    command.upgrade(config, "0003")
    uid = str(uuid.uuid4())
    with psycopg.connect(empty_database, autocommit=True) as conn:
        conversation = conn.execute(
            "INSERT INTO conversation (user_uid, anime_id, title) VALUES (%s, 1, 't') RETURNING id", (uid,)
        ).fetchone()[0]
        conn.execute(
            "INSERT INTO turn (conversation_id, user_uid, question, episode_cut_answer, episode_cut_basis,"
            " lang, status, request_id) VALUES (%s, %s, 'q', 1, 'view', 'ko', 'done', gen_random_uuid())",
            (conversation, uid),
        )
    command.upgrade(config, "head")
    with psycopg.connect(empty_database) as conn:
        owners = [
            conn.execute(f"SELECT user_uid::text, visitor_id FROM {table}").fetchall()
            for table in ("conversation", "turn")
        ]
        unvalidated = conn.execute(
            "SELECT count(*) FROM pg_constraint WHERE conname LIKE '%%_owner_ck' AND NOT convalidated"
        ).fetchone()[0]
    assert (owners, unvalidated) == ([[(uid, None)], [(uid, None)]], 0)


def test_downgrade_to_0003_and_upgrade_again_round_trips(empty_database: str) -> None:
    config = alembic_config(empty_database)
    command.upgrade(config, "head")
    command.downgrade(config, "0003")
    with psycopg.connect(empty_database) as conn:
        gone = conn.execute(
            "SELECT to_regclass('visitor_limit_window') IS NULL"
            " AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE column_name = 'visitor_id')"
        ).fetchone()[0]
    command.upgrade(config, "head")
    assert gone
