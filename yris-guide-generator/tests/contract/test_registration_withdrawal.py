"""작품 등록 철회 — 등록의 역방향(표시·게시본 전량 제거·스테이징 보존).

등록은 있는데 철회가 없었다: 운영자는 등록을 고쳐 쓸 수는 있어도 물릴 수는 없어서, 잘못 올린
작품을 멈추는 유일한 수단이 설정을 망가뜨려 잡이 거부되게 만드는 것이었다 — 그 우회는 「결손」과
「의도된 철회」를 구분하지 못해, 다음 사람이 설정을 채워 주는 순간 철회가 조용히 풀린다.

여기서 보는 것은 철회의 세 갈래가 각각 제자리에 서는가다: 설정 행은 **표시만**(삭제 아님 — 재등록이
곧 복원) · 게시본은 **전량 제거**(서빙에서 사라진다) · 스테이징 생성물은 **보존**(재등록이 재사용).
그리고 철회된 작품의 잡은 시작 자체가 거부된다.
"""

from __future__ import annotations

import os
import pathlib
import re
from datetime import UTC, datetime

import pytest
from contracts import enums
from contracts.promotion import (
    InMemoryDynamoTarget,
    enforce_withdrawal,
    promotion_item,
    run_withdrawal,
)
from contracts.store import PromotionQueueRow
from orchestration.job import JobStatus

from tests.support.builders import MutableClock, make_spec, place_running_job
from tests.support.publish_fixtures import make_contract_store, view_row

_AT = datetime(2026, 8, 3, 12, 0, 0, tzinfo=UTC)
_LATER = datetime(2026, 8, 3, 18, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_ANIME = 42
_HOST = "onepiece.fandom.com"
_BLOCKS = ["episode-summary", "character-graph"]
_IDS = [{"season": 1, "media_id": 21}]

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_COLUMNS = (_MIGRATIONS / "0087_orchestration_onboarding_config_withdrawal.sql").read_text(
    encoding="utf-8"
)
_SURFACE = (_MIGRATIONS / "0088_publish_contract_withdrawal_surface.sql").read_text(encoding="utf-8")
_FLAT_COLUMNS = re.sub(r"\s+", " ", _COLUMNS)


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_withdrawal_columns_are_added_idempotently() -> None:
    for column in ("withdrawn_at TIMESTAMPTZ", "withdrawn_by BIGINT", "withdraw_reason TEXT"):
        assert f"ADD COLUMN IF NOT EXISTS {column}" in _FLAT_COLUMNS


def test_withdrawal_stamp_keeps_time_and_actor_together() -> None:
    """둘 중 하나만 있는 행은 감사에서 읽을 수 없다(억제 장부 해제 스탬프와 같은 규율)."""
    assert "CHECK ((withdrawn_at IS NULL) = (withdrawn_by IS NULL))" in _FLAT_COLUMNS


def test_withdrawal_is_a_mark_not_a_delete() -> None:
    """행을 지우면 등록 이력이 통째로 사라지고 재등록이 최초 등록과 구분되지 않는다."""
    assert "DELETE FROM onboarding_config" not in _SURFACE
    assert "UPDATE onboarding_config" in _SURFACE


def test_withdraw_contract_is_security_definer_with_pinned_search_path() -> None:
    """계약 함수는 SECURITY DEFINER + search_path 고정 — admin은 raw GRANT가 없다(주입 방어)."""
    assert "CREATE OR REPLACE FUNCTION contract.withdraw_onboarding_config(" in _SURFACE
    assert (
        "LANGUAGE plpgsql\nSECURITY DEFINER\nSET search_path = public, contract, pg_temp"
        in _SURFACE
    )


def test_reregistration_clears_the_withdrawal_stamp_in_the_same_upsert() -> None:
    """재등록이 곧 철회 해제다 — 별도 복원 표면을 두면 「해제만 하고 설정은 옛것」 상태가 생긴다."""
    body = _SURFACE[_SURFACE.index("ON CONFLICT ON CONSTRAINT onboarding_config_pkey") :]
    for column in ("withdrawn_at", "withdrawn_by", "withdraw_reason"):
        assert f"{column}       = NULL" in body or f"{column}    = NULL" in body


# ── 파이썬 계약(SQL 함수와 같은 거부 규칙) ────────────────────────────
def _registered() -> tuple:
    """등록된 작품 하나 — 철회 시나리오의 공통 선행."""
    store, jobs = make_contract_store()
    store.register_onboarding_config(
        _ANIME, _HOST, _BLOCKS, _IDS, actor_name=_ACTOR, at=_AT
    )
    return store, jobs


def _item_row(row) -> PromotionQueueRow:
    return PromotionQueueRow(
        anime_id=row.key.anime_id,
        boundary_n=row.key.boundary_n,
        lang=row.key.lang,
        block_type=row.key.block_type,
        payload=row.payload,
        input_hash=row.input_hash,
        approved_at=row.approved_at,
        is_succession=row.is_succession,
    )


def _serving(store, target: InMemoryDynamoTarget, *rows) -> None:
    """뷰 행을 스테이징에 세우고 그 게시본을 서빙에 올려 둔다(철회 전 정상 운영 상태)."""
    for row in rows:
        store.put_view(row)
        target.put_item(promotion_item(_item_row(row), at=_AT))


def test_withdrawal_removes_every_published_item_and_the_publish_ceiling() -> None:
    store, _jobs = _registered()
    target = InMemoryDynamoTarget()
    published = view_row(boundary_n=1, status="published", approved_at=_AT, published_at=_AT)
    _serving(store, target, published)

    run_withdrawal(store, target, _ANIME, _ACTOR, at=_LATER, reason="계약 종료")

    assert target.view_count() == 0  # 서빙에서 사라졌다 — 철회의 실효.
    assert target.meta[_ANIME]["publish_ceiling_n"] is None  # 상한도 함께 사라진다.
    assert store.is_registration_withdrawn(_ANIME) is True


def test_withdrawal_also_removes_items_of_views_that_fell_back_to_draft() -> None:
    """재물질화로 draft에 내려앉은 뷰의 게시본도 서빙 중이다 — 상태 이름으로 모수를 좁히면 남는다."""
    store, _jobs = _registered()
    target = InMemoryDynamoTarget()
    regenerated = view_row(boundary_n=2, status="draft", approved_at=_AT, published_at=_AT)
    _serving(store, target, regenerated)

    run_withdrawal(store, target, _ANIME, _ACTOR, at=_LATER)

    assert target.get_view(regenerated.key) is None


def test_withdrawal_preserves_the_staging_rows_and_the_registration_row() -> None:
    """회수하는 것은 게시 표면뿐이다 — 스테이징을 지우면 재등록 비용이 폭발한다."""
    store, jobs = _registered()
    target = InMemoryDynamoTarget()
    published = view_row(boundary_n=3, status="published", approved_at=_AT, published_at=_AT)
    _serving(store, target, published)

    run_withdrawal(store, target, _ANIME, _ACTOR, at=_LATER)

    assert store.get_view(published.key).status == "published"  # 스테이징 뷰 행 보존
    config = jobs.onboarding_config(_ANIME)
    assert config is not None  # 설정 행도 보존 — 표시만 붙었다
    assert config.withdrawn is True
    assert config.block_selection == tuple(_BLOCKS)  # 등록 내용 그대로(재등록 재료)


def test_reregistration_restores_the_anime_without_a_separate_release_surface() -> None:
    store, jobs = _registered()
    store.withdraw_onboarding_config(_ANIME, "오등록", actor_name=_ACTOR, at=_LATER)

    store.register_onboarding_config(_ANIME, _HOST, _BLOCKS, _IDS, actor_name=_ACTOR, at=_LATER)

    assert jobs.onboarding_config(_ANIME).withdrawn is False
    assert store.is_registration_withdrawn(_ANIME) is False


def test_withdrawing_an_unregistered_anime_is_refused_instead_of_reported_as_done() -> None:
    """없는 등록을 물렀다고 성공을 돌려주면 오타로 친 작품 번호도 「철회했다」로 돌아온다."""
    store, _jobs = make_contract_store()
    with pytest.raises(enums.ContractEnumError):
        store.withdraw_onboarding_config(_ANIME, actor_name=_ACTOR, at=_AT)


def test_withdrawal_is_refused_while_a_job_is_running_and_does_not_cancel_it() -> None:
    """돌고 있는 잡이 무엇을 쓰고 있는지 철회 명령은 알 수 없다 — 취소는 별도 판단이다."""
    store, jobs = _registered()
    clock = MutableClock()
    spec = make_spec(anime_id=_ANIME)
    place_running_job(jobs, spec, clock)

    with pytest.raises(enums.ContractEnumError):
        store.withdraw_onboarding_config(_ANIME, actor_name=_ACTOR, at=_LATER)

    assert jobs.get_job(spec.job_id).status is JobStatus.RUNNING  # 자동 취소 발동 0
    assert jobs.onboarding_config(_ANIME).withdrawn is False


def test_withdrawing_twice_is_a_success_that_keeps_the_first_state() -> None:
    """반환의 의미가 「이 작품은 철회 상태다」라 두 번째 호출을 실패로 돌리면 재수행이 곧 오류다."""
    store, jobs = _registered()

    assert store.withdraw_onboarding_config(_ANIME, actor_name=_ACTOR, at=_LATER) is True
    assert store.withdraw_onboarding_config(_ANIME, actor_name=_ACTOR, at=_LATER) is True
    assert jobs.onboarding_config(_ANIME).withdrawn is True


def test_a_missing_actor_is_refused_like_every_other_write_contract() -> None:
    store, _jobs = _registered()
    with pytest.raises(enums.ContractEnumError):
        store.withdraw_onboarding_config(_ANIME, actor_name=None, at=_AT)


def test_withdrawal_without_a_config_surface_is_refused_instead_of_silently_dropped() -> None:
    from contracts.store_memory import InMemoryContractStore

    with pytest.raises(enums.ContractEnumError):
        InMemoryContractStore().withdraw_onboarding_config(_ANIME, actor_name=_ACTOR, at=_AT)


def test_a_withdrawn_anime_stays_out_of_the_promotion_queue() -> None:
    """철회 시점에 승격 대기였던 뷰가 큐에 남으면 워커 한 바퀴가 게시본을 도로 올린다."""
    store, _jobs = _registered()
    store.put_view(view_row(boundary_n=6, status="approved", approved_at=_AT))
    assert len(store.promotion_queue(_ANIME)) == 1  # 철회 전에는 승격 대상이다

    store.withdraw_onboarding_config(_ANIME, actor_name=_ACTOR, at=_LATER)

    assert store.promotion_queue(_ANIME) == []
    assert store.promotion_queue() == []  # 작품 미지정 조회에서도 빠진다


def test_promoting_a_view_of_a_withdrawn_anime_directly_puts_nothing() -> None:
    """큐를 거치지 않는 호출도 있다 — 되돌리기의 실효를 큐 하나에만 맡기지 않는다."""
    from contracts.promotion import promote_once

    store, _jobs = _registered()
    row = view_row(boundary_n=7, status="approved", approved_at=_AT)
    store.put_view(row)
    queued = _item_row(row)
    store.withdraw_onboarding_config(_ANIME, actor_name=_ACTOR, at=_LATER)
    target = InMemoryDynamoTarget()

    outcome = promote_once(store, target, queued, _ACTOR, at=_LATER)

    assert outcome.put is False
    assert target.view_count() == 0


def test_reregistration_reopens_promotion() -> None:
    """철회 해제(= 재등록) 뒤에는 승격이 다시 열린다 — 철회가 편도가 되면 안 된다."""
    store, _jobs = _registered()
    store.put_view(view_row(boundary_n=8, status="approved", approved_at=_AT))
    store.withdraw_onboarding_config(_ANIME, actor_name=_ACTOR, at=_LATER)

    store.register_onboarding_config(_ANIME, _HOST, _BLOCKS, _IDS, actor_name=_ACTOR, at=_LATER)

    assert len(store.promotion_queue(_ANIME)) == 1


# ── 정합 패스(어드민이 계약 함수를 직접 부른 경로) ────────────────────
def test_the_enforcement_pass_clears_items_of_an_anime_withdrawn_outside_this_module() -> None:
    """어드민은 계약 함수를 직접 부르고 그 경로에는 게시본을 지울 손이 없다(억제 패스와 같은 사정)."""
    store, _jobs = _registered()
    target = InMemoryDynamoTarget()
    _serving(store, target, view_row(boundary_n=4, status="published", published_at=_AT))
    store.withdraw_onboarding_config(_ANIME, actor_name=_ACTOR, at=_LATER)  # 계약 함수 직접 호출

    swept = enforce_withdrawal(store, target, _ANIME)

    assert len(swept) == 1
    assert target.view_count() == 0
    assert target.meta[_ANIME]["publish_ceiling_n"] is None


def test_the_enforcement_pass_leaves_a_live_anime_alone() -> None:
    """이 패스는 「철회된 작품인가」 한 값으로 진입한다 — 아니면 아무것도 지우지 않는다."""
    store, _jobs = _registered()
    target = InMemoryDynamoTarget()
    _serving(store, target, view_row(boundary_n=5, status="published", published_at=_AT))

    assert enforce_withdrawal(store, target, _ANIME) == ()
    assert target.view_count() == 1


# ── `-m pg` 라이브 왕복(DSN 미설정 시 skip) ────────────────────────────
_DSN = os.environ.get("YRIS_TEST_PG_DSN")


@pytest.fixture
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


def _sql_register(cur) -> None:
    import json

    cur.execute(
        "SELECT contract.register_onboarding_config(%s::bigint, %s::text, %s::text[], %s::jsonb,"
        " NULL, NULL, 'none', %s::text)",
        (_ANIME, _HOST, _BLOCKS, json.dumps(_IDS), _ACTOR),
    )


@pytest.mark.pg
def test_sql_withdrawal_stamps_the_row_instead_of_deleting_it(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        _sql_register(cur)
        cur.execute("SELECT contract.withdraw_onboarding_config(%s, %s, %s);",
                    (_ANIME, "계약 종료", _ACTOR))
        cur.execute(
            "SELECT withdrawn_at IS NOT NULL, withdrawn_by, withdraw_reason, wiki_entrypoint"
            " FROM onboarding_config WHERE anime_id = %s",
            (_ANIME,),
        )
        row = cur.fetchone()
    assert row == (True, _ACTOR, "계약 종료", _HOST)  # 등록 내용은 그대로 남는다


@pytest.mark.pg
def test_sql_reregistration_clears_the_withdrawal(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        _sql_register(cur)
        cur.execute("SELECT contract.withdraw_onboarding_config(%s, NULL, %s);", (_ANIME, _ACTOR))
        _sql_register(cur)
        cur.execute(
            "SELECT withdrawn_at, withdrawn_by, withdraw_reason FROM onboarding_config"
            " WHERE anime_id = %s",
            (_ANIME,),
        )
        row = cur.fetchone()
    assert row == (None, None, None)


@pytest.mark.pg
def test_sql_withdrawal_is_idempotent_and_keeps_the_first_stamp(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        _sql_register(cur)
        cur.execute("SELECT contract.withdraw_onboarding_config(%s, '첫 사유', %s);",
                    (_ANIME, _ACTOR))
        cur.execute("SELECT withdrawn_at, withdraw_reason FROM onboarding_config WHERE anime_id = %s",
                    (_ANIME,))
        first = cur.fetchone()
        cur.execute("SELECT contract.withdraw_onboarding_config(%s, '둘째 사유', %s);",
                    (_ANIME, "박검수"))
        cur.execute("SELECT withdrawn_at, withdraw_reason, withdrawn_by FROM onboarding_config"
                    " WHERE anime_id = %s", (_ANIME,))
        second = cur.fetchone()
    assert (second[0], second[1], second[2]) == (first[0], first[1], _ACTOR)


@pytest.mark.pg
@pytest.mark.parametrize(
    ("anime_id", "actor"),
    [(_ANIME, None), (999, _ACTOR)],
    ids=["no-actor", "unregistered-anime"],
)
def test_sql_withdrawal_rejects_the_same_violations_as_python(pg_conn, anime_id: int, actor) -> None:
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        _sql_register(cur)
        with pytest.raises(psycopg.errors.RaiseException):
            cur.execute(
                "SELECT contract.withdraw_onboarding_config(%s, NULL, %s);", (anime_id, actor)
            )


@pytest.mark.pg
def test_sql_promotion_queue_drops_the_views_of_a_withdrawn_anime(pg_conn) -> None:
    """큐 술어가 억제와 같은 자리에 선다 — 큐에 나오지 않는 것이 곧 「다시 올라가지 않는다」다."""
    with pg_conn.cursor() as cur:
        _sql_register(cur)
        cur.execute(
            "INSERT INTO materialized_view(anime_id, boundary_n, lang, block_type, status,"
            " input_hash, approved_at) VALUES (%s, 1, 'ko', 'episode-summary', 'approved', 'h1',"
            " now());",
            (_ANIME,),
        )
        cur.execute("SELECT count(*) FROM contract.v_promotion_queue WHERE anime_id = %s;",
                    (_ANIME,))
        assert cur.fetchone()[0] == 1

        cur.execute("SELECT contract.withdraw_onboarding_config(%s, NULL, %s);", (_ANIME, _ACTOR))
        cur.execute("SELECT count(*) FROM contract.v_promotion_queue WHERE anime_id = %s;",
                    (_ANIME,))
        assert cur.fetchone()[0] == 0

        _sql_register(cur)  # 재등록 = 철회 해제 — 승격이 다시 열린다
        cur.execute("SELECT count(*) FROM contract.v_promotion_queue WHERE anime_id = %s;",
                    (_ANIME,))
        assert cur.fetchone()[0] == 1


@pytest.mark.pg
def test_sql_withdrawal_is_refused_while_a_job_is_running(pg_conn) -> None:
    """철회 표시만으로는 실행 중 잡이 멈추지 않는다 — 잡은 시작 시점 설정을 굳혀 들고 돈다."""
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        _sql_register(cur)
        cur.execute(
            "INSERT INTO pipeline_job(job_id, anime_id, job_type, status, created_at, updated_at)"
            " VALUES (gen_random_uuid(), %s, 'incremental', 'running', now(), now());",
            (_ANIME,),
        )
        with pytest.raises(psycopg.errors.RaiseException):
            cur.execute("SELECT contract.withdraw_onboarding_config(%s, NULL, %s);",
                        (_ANIME, _ACTOR))
    with pg_conn.cursor() as cur:
        cur.execute("SELECT withdrawn_at FROM onboarding_config WHERE anime_id = %s", (_ANIME,))
        assert cur.fetchone()[0] is None  # 거부는 아무것도 남기지 않는다
