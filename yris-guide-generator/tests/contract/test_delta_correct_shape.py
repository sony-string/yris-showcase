"""delta_correct 적재 형태 검사 — 한 표를 파이썬 거울과 SQL 적재 함수(0202)가 같게 판정한다.

대상: `contracts.enums.validate_delta_correction` · `contract.enqueue_review_command`(`-m pg`) · 소화기 판정
(`pipeline.materialize.commands._parse_correction`). 거절 문구는 고정 머리말로 시작한다(어드민이 400으로
가린다).
"""

from __future__ import annotations

import json
import os
import pathlib

import pytest
from contracts.enums import DELTA_CORRECTION_SHAPE_PREFIX, ContractEnumError, validate_delta_correction
from pipeline.materialize.commands import CorrectionShapeInvalid, _parse_correction

_D = "a" * 64
_FIELDS = {"description": "x"}

ACCEPT = [
    ({"view_path": "characters.0", "corrected_fields": _FIELDS}, "view-patch"),
    ({"view_path": "", "corrected_fields": _FIELDS}, "view-patch-empty-path"),
    ({"fold_key": "k", "corrected_fields": _FIELDS}, "value-root"),
    ({"fold_key": "k", "corrected_fields": _FIELDS, "episode_ordinal": 7, "fact_path": "characters.0"},
     "value-path"),
    ({"fold_key": "k", "corrected_fields": _FIELDS, "episode_ordinal": 7, "fact_path": "characters.0",
      "item_digest": _D}, "value-digest"),
    ({"fold_key": "k", "corrected_fields": _FIELDS, "fact_path": "characters.0", "item_digest": _D},
     "value-digest-no-episode"),
    ({"fold_key": "k", "remove": True}, "remove-subject"),
    ({"fold_key": "k", "remove": True, "episode_ordinal": 7}, "remove-fact"),
    ({"fold_key": "k", "remove": True, "episode_ordinal": 7, "fact_path": "characters.0.relations.2",
      "item_digest": _D}, "remove-item"),
    ({"fold_key": "k#2", "corrected_fields": _FIELDS, "episode_ordinal": 7}, "value-suffix-key"),
]

REJECT = [
    ({}, "empty"),
    ({"fold_key": "k", "corrected_fields": _FIELDS, "typo": 1}, "unknown-key"),
    ({"fold_key": "k", "view_path": "", "corrected_fields": _FIELDS}, "fold-key-and-view-path"),
    ({"corrected_fields": _FIELDS}, "neither"),
    ({"view_path": "", "corrected_fields": _FIELDS, "episode_ordinal": 1}, "view-path-with-episode"),
    ({"view_path": "", "corrected_fields": _FIELDS, "item_digest": _D}, "view-path-with-digest"),
    ({"view_path": 3, "corrected_fields": _FIELDS}, "view-path-not-string"),
    ({"view_path": "", "corrected_fields": {}}, "empty-fields"),
    ({"view_path": "", "corrected_fields": "x"}, "fields-not-object"),
    ({"view_path": "", "corrected_fields": {"": 1}}, "empty-field-key"),
    ({"fold_key": "", "corrected_fields": _FIELDS}, "blank-fold-key"),
    ({"fold_key": 5, "corrected_fields": _FIELDS}, "fold-key-not-string"),
    ({"fold_key": "k", "corrected_fields": _FIELDS, "fact_path": 3}, "fact-path-not-string"),
    ({"fold_key": "k"}, "missing-fields"),
    ({"fold_key": "k", "remove": False}, "remove-false"),
    ({"fold_key": "k", "remove": True, "corrected_fields": _FIELDS}, "remove-with-fields"),
    ({"fold_key": "k", "remove": True, "fact_path": "characters.0"}, "remove-path-without-episode"),
    ({"fold_key": "k", "remove": True, "episode_ordinal": 7, "fact_path": "characters.0"},
     "remove-path-without-digest"),
    ({"fold_key": "k", "corrected_fields": _FIELDS, "fact_path": "", "item_digest": _D}, "digest-empty-path"),
    ({"fold_key": "k", "corrected_fields": _FIELDS, "item_digest": _D}, "digest-no-path"),
    ({"fold_key": "k", "corrected_fields": _FIELDS, "fact_path": "c.0", "item_digest": "A" * 64},
     "digest-uppercase"),
    ({"fold_key": "k", "corrected_fields": _FIELDS, "fact_path": "c.0", "item_digest": "a" * 63},
     "digest-short"),
    ({"fold_key": "k", "remove": True, "episode_ordinal": 7, "fact_path": "characters", "item_digest": _D},
     "remove-item-path-not-index"),
    ({"fold_key": "k", "corrected_fields": _FIELDS, "episode_ordinal": True}, "episode-bool"),
    ({"fold_key": "k", "corrected_fields": _FIELDS, "episode_ordinal": "7"}, "episode-string"),
    ({"fold_key": "k", "corrected_fields": _FIELDS, "episode_ordinal": 0}, "episode-zero"),
    ({"fold_key": "k", "corrected_fields": _FIELDS, "episode_ordinal": 2.5}, "episode-float"),
    ({"fold_key": "k#2", "remove": True}, "remove-suffix-key"),
    ({"fold_key": "k#2", "remove": True, "episode_ordinal": 3}, "remove-suffix-key-episode"),
]


@pytest.mark.parametrize("correction", [c for c, _ in ACCEPT], ids=[i for _, i in ACCEPT])
def test_python_mirror_accepts(correction) -> None:
    validate_delta_correction(correction)
    _parse_correction(correction)  # 소화기 판정표도 같은 표다


@pytest.mark.parametrize("correction", [c for c, _ in REJECT], ids=[i for _, i in REJECT])
def test_python_mirror_rejects_with_the_fixed_prefix(correction) -> None:
    with pytest.raises(ContractEnumError) as raised:
        validate_delta_correction(correction)
    assert str(raised.value).startswith(DELTA_CORRECTION_SHAPE_PREFIX)
    with pytest.raises(CorrectionShapeInvalid):
        _parse_correction(correction)


# ── `-m pg` — SQL 적재 함수가 같은 표를 같게 판정한다 ────────────────────
_DSN = os.environ.get("YRIS_TEST_PG_DSN")
_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_TARGET = {"anime_id": 42, "boundary_n": 7, "lang": "en", "block_type": "character-graph"}


@pytest.fixture(scope="module")
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    from tests.support.pg_fixtures import DROP_TABLES, MIGRATION_FILES

    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        cur.execute("DROP SCHEMA IF EXISTS contract CASCADE;")
        cur.execute(f"DROP TABLE IF EXISTS {', '.join(DROP_TABLES)} CASCADE;")
        for name in MIGRATION_FILES:
            cur.execute((_MIGRATIONS / name).read_text(encoding="utf-8"))
    yield conn
    conn.close()


def _enqueue(conn, correction):
    with conn.cursor() as cur:
        cur.execute(
            "SELECT contract.enqueue_review_command('delta_correct', %s::jsonb, %s::jsonb, NULL, '검수자')",
            (json.dumps(_TARGET), json.dumps(correction)),
        )
        return cur.fetchone()[0]


@pytest.mark.pg
@pytest.mark.parametrize("correction", [c for c, _ in ACCEPT], ids=[i for _, i in ACCEPT])
def test_sql_function_accepts_the_same_table(pg_conn, correction) -> None:
    assert _enqueue(pg_conn, correction) is not None


@pytest.mark.pg
@pytest.mark.parametrize("correction", [c for c, _ in REJECT], ids=[i for _, i in REJECT])
def test_sql_function_rejects_the_same_table_with_the_fixed_prefix(pg_conn, correction) -> None:
    psycopg = pytest.importorskip("psycopg")
    with pytest.raises(psycopg.errors.RaiseException) as raised:
        _enqueue(pg_conn, correction)
    assert raised.value.diag.message_primary.startswith(DELTA_CORRECTION_SHAPE_PREFIX)


@pytest.mark.pg
def test_sql_function_keeps_the_null_correction_rejection(pg_conn) -> None:
    psycopg = pytest.importorskip("psycopg")
    with (
        pytest.raises(psycopg.errors.RaiseException, match="delta_correct correction 필수"),
        pg_conn.cursor() as cur,
    ):
        cur.execute(
            "SELECT contract.enqueue_review_command('delta_correct', %s::jsonb, NULL, NULL, '검수자')",
            (json.dumps(_TARGET),),
        )
