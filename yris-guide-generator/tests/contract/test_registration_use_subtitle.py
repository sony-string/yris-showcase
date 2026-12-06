"""작품 단위 자막 사용(`use_subtitle`) — 등록 계약의 새 인자와 그 저장·읽기 통로(0187·0188).

이 인자는 등록 표면이 선 뒤에 붙었다. 그래서 두 가지가 지켜져야 한다:

  - **생략은 저장값 유지다.** 등록 함수는 매 호출 전 항목을 덮어쓰는데, 이 인자를 모르는 호출자(지금의
    어드민 폼)가 재등록할 때마다 켜 둔 자막 사용이 꺼지면 자막 원천 회차가 조용히 위키 원천으로 돈다.
  - **어드민 서버의 지금 호출이 그대로 돈다.** 어드민은 위치 인자 8개로 부른다 — 인자를 뒤에 기본값과
    붙이고 옛 시그니처를 떨어뜨려야 8개 호출이 모호성 없이 새 정의로 해소된다.

라이브 왕복은 YRIS_TEST_PG_DSN 미설정 시 skip.
"""

from __future__ import annotations

import json
import os
import pathlib
import re
from datetime import UTC, datetime

import pytest
from contracts import enums
from contracts.store_memory import InMemoryContractStore
from orchestration.store_memory import InMemoryJobStore

_AT = datetime(2026, 10, 4, 12, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_ANIME = 4242
_HOST = "kaiju-no-8.fandom.com"
_BLOCKS = ["episode-summary", "character-graph"]
_IDS = [{"season": 1, "media_id": 153288}, {"season": 2, "media_id": 178754}]

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_COLUMN = (_MIGRATIONS / "0187_orchestration_onboarding_config_use_subtitle.sql").read_text(
    encoding="utf-8"
)
_SURFACE = (_MIGRATIONS / "0188_publish_register_use_subtitle.sql").read_text(encoding="utf-8")
_PREVIOUS_VIEW = (_MIGRATIONS / "0100_publish_contract_admin_surfaces.sql").read_text(encoding="utf-8")


def _flat(text: str) -> str:
    return re.sub(r"\s+", " ", re.sub(r"--[^\n]*", "", text))


def _view_columns(sql: str) -> list[str]:
    body = _flat(sql)
    start = body.index("CREATE OR REPLACE VIEW contract.v_onboarding_registration AS SELECT")
    select = body[start:].split(" SELECT ", 1)[1].split(" FROM onboarding_config oc", 1)[0]
    return [column.strip() for column in select.split(",")]


# ── DDL 정적 단정 ─────────────────────────────────────────────────────
def test_use_subtitle_column_is_a_not_null_boolean_defaulting_to_false() -> None:
    """기본 꺼짐 — 켜지 않은 작품(운영 전부)은 이 열이 생기기 전과 같다. NULL은 「모름」이라 막는다."""
    assert "ADD COLUMN IF NOT EXISTS use_subtitle BOOLEAN NOT NULL DEFAULT false" in _flat(_COLUMN)


def test_register_function_drops_the_eight_argument_signature_before_recreating_it() -> None:
    """옛 시그니처가 남으면 8개·9개 오버로드가 공존해 어드민의 8개 인자 호출이 모호성으로 죽는다."""
    flat = _flat(_SURFACE)
    drop = flat.index(
        "DROP FUNCTION IF EXISTS contract.register_onboarding_config( BIGINT, TEXT, TEXT[], JSONB,"
        " BIGINT, JSONB, TEXT, TEXT);"
    )
    create = flat.index("CREATE OR REPLACE FUNCTION contract.register_onboarding_config(")
    assert drop < create


def test_use_subtitle_argument_is_appended_last_with_a_null_default() -> None:
    """앞자리에 끼우면 어드민의 위치 인자가 한 칸씩 밀린다 — 맨 뒤 + DEFAULT NULL이어야 한다."""
    assert "actor_name TEXT DEFAULT NULL, use_subtitle BOOLEAN DEFAULT NULL ) RETURNS BOOLEAN" in _flat(
        _SURFACE
    )


def test_reregistration_keeps_the_stored_value_when_the_argument_is_omitted() -> None:
    """EXCLUDED는 이미 false로 접힌 값이라 「생략」과 「끔」을 못 가른다 — 인자를 직접 본다."""
    flat = _flat(_SURFACE)
    assert "COALESCE(register_onboarding_config.use_subtitle, false)" in flat
    assert (
        "use_subtitle = COALESCE(register_onboarding_config.use_subtitle, onboarding_config.use_subtitle)"
        in flat
    )


def test_the_new_signature_is_granted_inside_the_role_guard() -> None:
    """DROP은 권한도 지운다 — 다시 부여하지 않으면 어드민이 등록 계약을 통째로 잃는다."""
    flat = _flat(_SURFACE)
    guard = flat.index("IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api')")
    grant = flat.index(
        "GRANT EXECUTE ON FUNCTION contract.register_onboarding_config( BIGINT, TEXT, TEXT[], JSONB,"
        " BIGINT, JSONB, TEXT, TEXT, BOOLEAN) TO yris_admin_api;"
    )
    assert guard < grant


def test_registration_view_appends_use_subtitle_after_the_existing_columns() -> None:
    """기존 열 순서를 읽는 소비자가 깨지지 않게 — CREATE OR REPLACE VIEW가 허용하는 유일한 변경."""
    previous = _view_columns(_PREVIOUS_VIEW)
    current = _view_columns(_SURFACE)
    assert current[: len(previous)] == previous
    assert current[len(previous) :] == ["oc.use_subtitle"]


# ── 파이썬 계약(SQL 함수와 같은 규칙) ─────────────────────────────────
def _store() -> tuple[InMemoryContractStore, InMemoryJobStore]:
    jobs = InMemoryJobStore()
    return InMemoryContractStore(job_store=jobs), jobs


def _register(store: InMemoryContractStore, **overrides) -> bool:
    kwargs = {
        "anime_id": _ANIME,
        "wiki_entrypoint": _HOST,
        "block_selection": _BLOCKS,
        "anilist_media_ids": _IDS,
    }
    kwargs.update(overrides)
    return store.register_onboarding_config(**kwargs, actor_name=_ACTOR, at=_AT)


def test_first_registration_without_the_argument_leaves_subtitle_off() -> None:
    store, jobs = _store()
    _register(store)
    assert jobs.onboarding_config(_ANIME).use_subtitle is False
    assert store.onboarding_registration(_ANIME).use_subtitle is False


def test_registration_turns_subtitle_on_and_the_registration_row_shows_it() -> None:
    store, jobs = _store()
    _register(store, use_subtitle=True)
    assert jobs.onboarding_config(_ANIME).use_subtitle is True
    assert store.onboarding_registration(_ANIME).use_subtitle is True


def test_reregistration_that_omits_the_argument_keeps_subtitle_on() -> None:
    """지금의 어드민 폼은 이 칸을 모른다 — 그 폼으로 재등록해도 켜 둔 값이 유지된다."""
    store, jobs = _store()
    _register(store, use_subtitle=True)
    _register(store, tmdb_series_id=207468)  # 다른 항목만 고친 재등록
    config = jobs.onboarding_config(_ANIME)
    assert config.use_subtitle is True
    assert config.tmdb_series_id == 207468


def test_reregistration_with_false_turns_subtitle_off() -> None:
    store, jobs = _store()
    _register(store, use_subtitle=True)
    _register(store, use_subtitle=False)
    assert jobs.onboarding_config(_ANIME).use_subtitle is False


@pytest.mark.parametrize("value", ["true", 1, 0], ids=["string-true", "int-one", "int-zero"])
def test_registration_rejects_a_non_boolean_use_subtitle(value: object) -> None:
    """문자열 「false」가 참으로 읽히면 위키 원천 작품이 자막 원천 판정을 타기 시작한다."""
    store, _jobs = _store()
    with pytest.raises(enums.ContractEnumError):
        _register(store, use_subtitle=value)


# ── `-m pg` 라이브 왕복 ───────────────────────────────────────────────
_DSN = os.environ.get("YRIS_TEST_PG_DSN")


@pytest.fixture(scope="module")
def store_dsn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    pytest.importorskip("psycopg")
    from tests.support.pg_store_fixtures import (
        create_store_database,
        drop_store_database,
        live_precondition,
    )

    reason = live_precondition(_DSN)
    if reason:
        pytest.skip(reason)
    dsn = create_store_database(_DSN)
    yield dsn
    drop_store_database(_DSN)


@pytest.fixture
def db(store_dsn):
    from pipeline.store_pg_base import PgDatabase

    database = PgDatabase(dsn=store_dsn)
    database.execute("DELETE FROM onboarding_config WHERE anime_id = %s", (_ANIME,))
    yield database
    database.close()


def _admin_api_register(db, *, music_source: str = "none") -> None:
    """어드민 서버의 호출 형태 그대로 — 위치 인자 8개, TMDB id는 형 없는 NULL."""
    db.execute(
        "SELECT contract.register_onboarding_config("
        " %s, %s, %s::text[], %s::jsonb, %s, %s::jsonb, %s, %s)",
        (_ANIME, _HOST, _BLOCKS, json.dumps(_IDS), None, json.dumps({}), music_source, _ACTOR),
    )


def _stored_use_subtitle(db) -> bool:
    return db.fetchone("SELECT use_subtitle FROM onboarding_config WHERE anime_id = %s", (_ANIME,))[
        "use_subtitle"
    ]


@pytest.mark.pg
def test_sql_register_has_exactly_one_overload(db) -> None:
    """오버로드가 둘이면 어드민의 형 없는 인자 호출이 「모호한 함수」로 실패한다."""
    row = db.fetchone(
        "SELECT count(*) AS n FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace"
        " WHERE n.nspname = 'contract' AND p.proname = 'register_onboarding_config'"
    )
    assert row["n"] == 1


@pytest.mark.pg
def test_sql_register_is_not_executable_by_public(db) -> None:
    """새 시그니처는 새 함수 객체라 PUBLIC 실행이 다시 붙는다 — 회수가 빠지면 읽기 전용 계정이 등록을 쓴다."""
    row = db.fetchone(
        "SELECT count(*) AS n FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace,"
        " aclexplode(coalesce(p.proacl, acldefault('f', p.proowner))) a"
        " WHERE n.nspname = 'contract' AND p.proname = 'register_onboarding_config'"
        " AND a.grantee = 0 AND a.privilege_type = 'EXECUTE'"
    )
    assert row["n"] == 0


@pytest.mark.pg
def test_sql_admin_api_eight_argument_call_still_registers_with_subtitle_off(db) -> None:
    _admin_api_register(db)
    assert _stored_use_subtitle(db) is False


@pytest.mark.pg
def test_sql_admin_api_reregistration_keeps_subtitle_on(db) -> None:
    """켜 둔 작품을 어드민 폼으로 재등록해도(인자를 모르는 8개 호출) 자막 사용이 유지된다."""
    from contracts.store_pg import PostgresContractStore

    PostgresContractStore(db).register_onboarding_config(
        _ANIME, _HOST, _BLOCKS, _IDS, use_subtitle=True, actor_name=_ACTOR, at=_AT
    )
    _admin_api_register(db, music_source="none")
    assert _stored_use_subtitle(db) is True


@pytest.mark.pg
def test_sql_adapter_round_trips_use_subtitle_through_the_view_and_the_job_loader(db, store_dsn) -> None:
    """쓰기(명명 인자)·읽기 뷰·잡 조립 로더가 같은 값을 본다 — 셋 중 하나라도 빠지면 스위치가 헛돈다."""
    from contracts.store_pg import PostgresContractStore
    from orchestration.store_pg import PostgresJobStore

    contract = PostgresContractStore(db)
    contract.register_onboarding_config(
        _ANIME, _HOST, _BLOCKS, _IDS, use_subtitle=True, actor_name=_ACTOR, at=_AT
    )
    jobs = PostgresJobStore(store_dsn)
    assert contract.onboarding_registration(_ANIME).use_subtitle is True
    assert jobs.onboarding_config(_ANIME).use_subtitle is True

    contract.register_onboarding_config(
        _ANIME, _HOST, _BLOCKS, _IDS, use_subtitle=False, actor_name=_ACTOR, at=_AT
    )
    assert contract.onboarding_registration(_ANIME).use_subtitle is False
    assert jobs.onboarding_config(_ANIME).use_subtitle is False
