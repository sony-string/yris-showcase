"""마이그레이션 0002(SPEC-FDH-12-chatbot-quota §5) — 케이스 28~30과 되돌리기."""

from __future__ import annotations

from typing import Any

import psycopg
import pytest
from alembic import command
from psycopg.errors import CheckViolation, ForeignKeyViolation, UniqueViolation

from tests.guide_chat.conftest import alembic_config
from tests.guide_chat.support import Harness

pytestmark = pytest.mark.pg

PRICE_COLUMNS = ("input", "cached_input", "output", "embedding")
EFFECTIVE = "2026-01-01T00:00:00Z"


async def insert_price(h: Harness, model: str, **prices: int | None) -> int:
    values = [prices.get(column) for column in PRICE_COLUMNS]
    columns = ", ".join(f"{column}_usd_micro_per_1m" for column in PRICE_COLUMNS)
    rows = await h.rows(
        f"INSERT INTO model_price (model, {columns}, effective_from)"
        " VALUES (%s, %s, %s, %s, %s, %s) RETURNING id",
        model,
        *values,
        EFFECTIVE,
    )
    return rows[0]["id"]


def tables(dsn: str) -> list[str]:
    with psycopg.connect(dsn) as conn:
        rows = conn.execute("SELECT tablename FROM pg_tables WHERE schemaname = 'public'").fetchall()
    return sorted(row[0] for row in rows)


def test_downgrade_to_base_drops_every_table_and_upgrade_works_again(empty_database: str) -> None:
    config = alembic_config(empty_database)
    command.upgrade(config, "head")
    command.downgrade(config, "0001")
    after_0001 = tables(empty_database)
    command.downgrade(config, "base")
    after_base = tables(empty_database)
    command.upgrade(config, "head")
    assert after_0001 == ["alembic_version", "conversation", "turn"]
    assert after_base == ["alembic_version"]
    assert tables(empty_database) == [
        "alembic_version",
        "conversation",
        "model_price",
        "setting",
        "subtitle_embedding",
        "turn",
        "visitor_limit_window",
    ]


@pytest.mark.case(29)
async def test_model_price_same_model_and_effective_from_twice_rejected_by_db(pool) -> None:
    h = Harness(pool)
    await insert_price(h, "loop-model", input=250000, output=2000000)
    with pytest.raises(UniqueViolation) as info:
        await insert_price(h, "loop-model", input=300000, output=2000000)
    assert info.value.diag.constraint_name == "model_price_model_effective_uq"


@pytest.mark.case(29)
@pytest.mark.parametrize(
    "prices",
    [
        {"input": 250000, "output": 2000000, "embedding": 130000},
        {"input": 250000},
        {"output": 2000000},
        {"cached_input": 25000, "embedding": 130000},
        {},
    ],
    ids=["answer-and-embedding", "input-only", "output-only", "cached-with-embedding", "no-price"],
)
async def test_model_price_row_that_is_neither_answer_nor_embedding_rejected_by_db(
    pool, prices: dict[str, Any]
) -> None:
    h = Harness(pool)
    with pytest.raises(CheckViolation) as info:
        await insert_price(h, "some-model", **prices)
    assert info.value.diag.constraint_name == "model_price_kind_ck"


async def test_model_price_answer_row_without_cached_price_and_embedding_row_allowed(pool) -> None:
    h = Harness(pool)
    await insert_price(h, "loop-model", input=250000, output=2000000)
    await insert_price(h, "embed-model", embedding=130000)
    assert await h.count("model_price") == 2


@pytest.mark.case(30)
@pytest.mark.parametrize(
    ("column", "constraint"),
    [
        ("model_price_id", "turn_model_price_fk"),
        ("embedding_model_price_id", "turn_embedding_model_price_fk"),
    ],
    ids=["answer", "embedding"],
)
async def test_turn_price_column_pointing_at_missing_row_rejected_by_db(
    pool, column: str, constraint: str
) -> None:
    h = Harness(pool)
    turn_id = await h.seed_turn(await h.seed_conversation())
    with pytest.raises(ForeignKeyViolation) as info:
        await h.rows(f"UPDATE turn SET {column} = 999 WHERE id = %s", turn_id)
    assert info.value.diag.constraint_name == constraint


async def test_setting_unknown_key_rejected_by_db(pool) -> None:
    h = Harness(pool)
    with pytest.raises(CheckViolation) as info:
        await h.rows("INSERT INTO setting (key, value, updated_by) VALUES ('quota.window', '1', 'test')")
    assert info.value.diag.constraint_name == "setting_key_ck"
