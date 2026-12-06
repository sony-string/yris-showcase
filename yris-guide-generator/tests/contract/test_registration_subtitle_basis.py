"""회차 지정(`subtitle_basis`) — 자막으로 줄거리를 만들 회차를 등록 설정에 두고 등록 계약으로 받는다
(0205~0207).

어드민 화면의 회차 목록이 아직 원천이 정해지지 않은 회차를 「자막」으로 지정하면 그 값이 여기로 온다:
자막으로 정한 회차 목록(`ordinals`)과 「N화 이후」 시작점(`from`). 지켜야 할 것:

  - **생략은 저장값 유지, 객체는 두 칸 통째 교체다.** 등록은 매 호출 전 항목을 덮어쓴다. 칸마다 인자를
    두면 NULL이 「유지」라서 「N화 이후」를 지울 길이 없다 — 그래서 인자는 객체 하나다.
  - **자막 보충이 켜진 작품은 자막 수집을 끌 수 없다.** 자막이 없으면 자막으로 줄거리를 만들 회차가 빈 채로
    남는다. 저장될 자막 보충 값(생략이면 저장값)과 저장될 소스 토글로 판정한다.
  - **회차별 원천은 계약 뷰 하나로 읽는다** — 회차 축과 판정 장부의 단순 LEFT JOIN.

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

_AT = datetime(2026, 10, 21, 12, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_ANIME = 4343
_HOST = "kaiju-no-8.fandom.com"
_BLOCKS = ["episode-summary", "character-graph"]
_IDS = [{"season": 1, "media_id": 153288}]

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_COLUMNS = (_MIGRATIONS / "0205_orchestration_onboarding_config_subtitle_basis.sql").read_text(
    encoding="utf-8"
)
_SURFACE = (_MIGRATIONS / "0206_publish_register_subtitle_basis.sql").read_text(encoding="utf-8")
_PREVIOUS_SURFACE = (_MIGRATIONS / "0188_publish_register_use_subtitle.sql").read_text(encoding="utf-8")
_BASIS_VIEW = (_MIGRATIONS / "0207_collect_episode_plot_basis_view.sql").read_text(encoding="utf-8")


def _flat(text: str) -> str:
    return re.sub(r"\s+", " ", re.sub(r"--[^\n]*", "", text))


def _view_columns(sql: str) -> list[str]:
    body = _flat(sql)
    start = body.index("CREATE OR REPLACE VIEW contract.v_onboarding_registration AS SELECT")
    select = body[start:].split(" SELECT ", 1)[1].split(" FROM onboarding_config oc", 1)[0]
    return [column.strip() for column in select.split(",")]


# ── DDL 정적 단정 ─────────────────────────────────────────────────────
def test_subtitle_basis_columns_default_to_no_designation() -> None:
    """기존 행은 지정 없음(빈 목록·NULL)이다 — 열이 생기기 전과 같은 판정을 탄다."""
    flat = _flat(_COLUMNS)
    assert "ADD COLUMN IF NOT EXISTS subtitle_basis_ordinals INTEGER[] NOT NULL DEFAULT '{}'" in flat
    assert "ADD COLUMN IF NOT EXISTS subtitle_basis_from INTEGER" in flat


def test_register_function_drops_the_nine_argument_signature_before_recreating_it() -> None:
    """옛 시그니처가 남으면 9개·10개 오버로드가 공존해 어드민의 위치 인자 호출이 모호성으로 죽는다."""
    flat = _flat(_SURFACE)
    drop = flat.index(
        "DROP FUNCTION IF EXISTS contract.register_onboarding_config( BIGINT, TEXT, TEXT[], JSONB,"
        " BIGINT, JSONB, TEXT, TEXT, BOOLEAN);"
    )
    create = flat.index("CREATE OR REPLACE FUNCTION contract.register_onboarding_config(")
    assert drop < create


def test_subtitle_basis_argument_is_appended_last_with_a_null_default() -> None:
    """앞자리에 끼우면 어드민의 위치 인자가 한 칸씩 밀린다 — 맨 뒤 + DEFAULT NULL이어야 한다."""
    assert (
        "use_subtitle BOOLEAN DEFAULT NULL, subtitle_basis JSONB DEFAULT NULL ) RETURNS BOOLEAN"
        in _flat(_SURFACE)
    )


def test_reregistration_keeps_both_cells_when_the_argument_is_omitted() -> None:
    """생략(NULL)이면 두 칸 다 저장값이고, 객체를 받으면 두 칸 다 그 값이다(칸별 유지 없음)."""
    flat = _flat(_SURFACE)
    for column in ("subtitle_basis_ordinals", "subtitle_basis_from"):
        assert (
            f"{column} = CASE WHEN register_onboarding_config.subtitle_basis IS NULL"
            f" THEN onboarding_config.{column} ELSE EXCLUDED.{column} END" in flat
        )


def test_the_new_signature_is_revoked_from_public_and_granted_inside_the_role_guard() -> None:
    flat = _flat(_SURFACE)
    signature = (
        "contract.register_onboarding_config("
        " BIGINT, TEXT, TEXT[], JSONB, BIGINT, JSONB, TEXT, TEXT, BOOLEAN, JSONB)"
    )
    assert f"REVOKE EXECUTE ON FUNCTION {signature} FROM PUBLIC;" in flat
    guard = flat.index("IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api')")
    grant = flat.index(f"GRANT EXECUTE ON FUNCTION {signature} TO yris_admin_api;")
    assert guard < grant


def test_the_register_body_keeps_every_earlier_rule() -> None:
    """전문 교체가 앞 판(0188)의 검증을 하나라도 빠뜨리면 그 결손이 조용히 등록을 통과한다."""
    current = _flat(_SURFACE)
    earlier = _flat(_PREVIOUS_SURFACE)
    for message in re.findall(r"RAISE EXCEPTION '([^']+)'", earlier):
        assert message in current


def test_registration_view_appends_the_two_cells_after_the_existing_columns() -> None:
    previous = _view_columns(_PREVIOUS_SURFACE)
    current = _view_columns(_SURFACE)
    assert current[: len(previous)] == previous
    assert current[len(previous) :] == ["oc.subtitle_basis_ordinals", "oc.subtitle_basis_from"]


def test_plot_basis_view_is_a_plain_left_join_of_the_axis_and_the_decision() -> None:
    """집계·LATERAL·DISTINCT ON이 끼면 `anime_id` 조건이 두 테이블의 색인으로 내려가지 않는다."""
    flat = _flat(_BASIS_VIEW)
    assert "CREATE OR REPLACE VIEW contract.v_episode_plot_basis AS SELECT" in flat
    assert (
        "FROM episode_axis ea LEFT JOIN episode_plot_basis pb"
        " ON pb.anime_id = ea.anime_id AND pb.episode_ordinal = ea.episode_ordinal" in flat
    )
    for forbidden in ("GROUP BY", "LATERAL", "DISTINCT"):
        assert forbidden not in flat.upper()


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


def _cells(jobs: InMemoryJobStore) -> tuple[tuple[int, ...], int | None]:
    config = jobs.onboarding_config(_ANIME)
    return config.subtitle_basis_ordinals, config.subtitle_basis_from


def test_first_registration_without_a_designation_has_none() -> None:
    store, jobs = _store()
    _register(store)
    assert _cells(jobs) == ((), None)


def test_designation_is_stored_sorted_and_deduplicated() -> None:
    store, jobs = _store()
    _register(store, subtitle_basis={"ordinals": [106, 101, 101], "from": 121})
    assert _cells(jobs) == ((101, 106), 121)
    row = store.onboarding_registration(_ANIME)
    assert (row.subtitle_basis_ordinals, row.subtitle_basis_from) == ((101, 106), 121)


def test_reregistration_without_a_designation_keeps_the_stored_one() -> None:
    store, jobs = _store()
    _register(store, subtitle_basis={"ordinals": [101, 106], "from": 121})
    _register(store, tmdb_series_id=207468)
    assert _cells(jobs) == ((101, 106), 121)


def test_a_designation_object_replaces_both_cells_so_the_open_start_can_be_cleared() -> None:
    store, jobs = _store()
    _register(store, subtitle_basis={"ordinals": [101, 106], "from": 121})
    _register(store, subtitle_basis={"ordinals": [101], "from": None})
    assert _cells(jobs) == ((101,), None)


@pytest.mark.parametrize(
    "value",
    [
        {"ordinals": [0], "from": None},
        {"ordinals": [], "from": 0},
        {"ordinals": "1", "from": None},
        {"ordinals": [1.5], "from": None},
        {"ordinals": [True], "from": None},
        {"ordinals": [1]},
        {"ordinals": [1], "from": None, "until": 3},
        [1, 2],
    ],
    ids=[
        "zero-ordinal", "zero-from", "string-list", "fraction", "bool", "missing-from", "extra-key", "array"
    ],
)
def test_malformed_designation_is_rejected_and_the_stored_one_survives(value: object) -> None:
    store, jobs = _store()
    _register(store, subtitle_basis={"ordinals": [101], "from": 121})
    with pytest.raises(enums.ContractEnumError):
        _register(store, subtitle_basis=value)
    assert _cells(jobs) == ((101,), 121)


def test_subtitle_mode_with_subtitle_collection_off_is_rejected() -> None:
    store, _jobs = _store()
    with pytest.raises(enums.ContractEnumError, match="subs"):
        _register(store, use_subtitle=True, source_toggles={"subs": False})


def test_stored_subtitle_mode_rejects_turning_subtitle_collection_off_when_the_flag_is_omitted() -> None:
    """생략은 저장값이다 — 켜 둔 작품을 자막 보충 칸 없이 재등록하며 자막 수집을 끄면 거부한다."""
    store, _jobs = _store()
    _register(store, use_subtitle=True)
    with pytest.raises(enums.ContractEnumError, match="subs"):
        _register(store, source_toggles={"subs": False})


def test_subtitle_mode_without_a_subs_toggle_counts_collection_as_on() -> None:
    """토글 키가 없으면 자막 수집은 켜짐이다(잡 조립의 어댑터 기본과 같다)."""
    store, jobs = _store()
    _register(store, use_subtitle=True)
    assert jobs.onboarding_config(_ANIME).use_subtitle is True


def test_turning_subtitle_mode_off_keeps_the_designation() -> None:
    """끄면 지정은 효과가 없지만 지워지지 않는다 — 다시 켜면 그대로 다시 쓴다."""
    store, jobs = _store()
    _register(store, use_subtitle=True, subtitle_basis={"ordinals": [101, 106], "from": 121})
    _register(store, use_subtitle=False, source_toggles={"subs": False})
    config = jobs.onboarding_config(_ANIME)
    assert config.use_subtitle is False
    assert _cells(jobs) == ((101, 106), 121)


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
    database.execute("DELETE FROM episode_plot_basis WHERE anime_id = %s", (_ANIME,))
    database.execute("DELETE FROM episode_axis WHERE anime_id = %s", (_ANIME,))
    yield database
    database.close()


def _sql_register(
    db, *, toggles: dict | None = None, use_subtitle: bool | None = None, basis: object = None
) -> None:
    """어드민 서버의 호출 형태 — 위치 인자 10개(뒤 두 칸은 생략이면 SQL NULL)."""
    db.execute(
        "SELECT contract.register_onboarding_config("
        " %s, %s, %s::text[], %s::jsonb, %s, %s::jsonb, %s, %s, %s, %s::jsonb)",
        (
            _ANIME,
            _HOST,
            _BLOCKS,
            json.dumps(_IDS),
            None,
            json.dumps(toggles or {}),
            "none",
            _ACTOR,
            use_subtitle,
            None if basis is None else json.dumps(basis),
        ),
    )


def _stored(db) -> tuple[list[int], int | None, bool]:
    row = db.fetchone(
        "SELECT subtitle_basis_ordinals, subtitle_basis_from, use_subtitle"
        " FROM onboarding_config WHERE anime_id = %s",
        (_ANIME,),
    )
    return list(row["subtitle_basis_ordinals"]), row["subtitle_basis_from"], row["use_subtitle"]


@pytest.mark.pg
def test_sql_admin_api_eight_argument_call_still_registers_without_a_designation(db) -> None:
    """어드민 서버가 새 인자를 싣기 전(배포 순서 guide-gen → 어드민) 8개 호출이 그대로 돈다. 오버로드 하나·
    PUBLIC 실행 없음은 `test_registration_use_subtitle`의 라이브 검사가 마지막 정의 위에서 함께 본다."""
    db.execute(
        "SELECT contract.register_onboarding_config("
        " %s, %s, %s::text[], %s::jsonb, %s, %s::jsonb, %s, %s)",
        (_ANIME, _HOST, _BLOCKS, json.dumps(_IDS), None, json.dumps({}), "none", _ACTOR),
    )
    assert _stored(db) == ([], None, False)
    view = db.fetchone(
        "SELECT subtitle_basis_ordinals, subtitle_basis_from FROM contract.v_onboarding_registration"
        " WHERE anime_id = %s",
        (_ANIME,),
    )
    assert (list(view["subtitle_basis_ordinals"]), view["subtitle_basis_from"]) == ([], None)


@pytest.mark.pg
def test_sql_designation_is_normalized_kept_when_omitted_and_replaced_as_a_whole(db) -> None:
    _sql_register(db, basis={"ordinals": [106, 101, 101], "from": 121})
    assert _stored(db)[:2] == ([101, 106], 121)
    _sql_register(db)  # 생략 = 유지
    assert _stored(db)[:2] == ([101, 106], 121)
    _sql_register(db, basis={"ordinals": [101], "from": None})  # 객체 = 통째 교체
    assert _stored(db)[:2] == ([101], None)


@pytest.mark.pg
@pytest.mark.parametrize(
    "value",
    [
        {"ordinals": [0], "from": None},
        {"ordinals": [], "from": 0},
        {"ordinals": "1", "from": None},
        {"ordinals": [1.5], "from": None},
        {"ordinals": [1]},
        {"ordinals": [1], "from": None, "until": 3},
        [1, 2],
        {"ordinals": [2147483648], "from": None},
    ],
    ids=[
        "zero-ordinal",
        "zero-from",
        "string-list",
        "fraction",
        "missing-from",
        "extra-key",
        "array",
        "overflow",
    ],
)
def test_sql_malformed_designation_raises_p0001_and_keeps_the_stored_one(db, value: object) -> None:
    import psycopg

    _sql_register(db, basis={"ordinals": [101], "from": 121})
    with pytest.raises(psycopg.errors.RaiseException):
        _sql_register(db, basis=value)
    assert _stored(db)[:2] == ([101], 121)


@pytest.mark.pg
def test_sql_subtitle_mode_with_collection_off_raises_p0001(db) -> None:
    import psycopg

    with pytest.raises(psycopg.errors.RaiseException, match="subs"):
        _sql_register(db, use_subtitle=True, toggles={"subs": False})
    _sql_register(db, use_subtitle=True)
    with pytest.raises(psycopg.errors.RaiseException, match="subs"):
        _sql_register(db, toggles={"subs": False})  # 저장값 켜짐 + 자막 보충 생략
    _sql_register(db, use_subtitle=False, toggles={"subs": False})  # 끄면서 함께 끄기는 된다
    assert _stored(db)[2] is False


@pytest.mark.pg
def test_sql_adapter_round_trips_the_designation_through_the_view_and_the_job_loader(db, store_dsn) -> None:
    """쓰기(명명 인자)·등록 설정 뷰·잡 조립 로더가 같은 값을 본다."""
    from contracts.store_pg import PostgresContractStore
    from orchestration.store_pg import PostgresJobStore

    contract = PostgresContractStore(db)
    contract.register_onboarding_config(
        _ANIME,
        _HOST,
        _BLOCKS,
        _IDS,
        use_subtitle=True,
        subtitle_basis={"ordinals": [7, 3], "from": 10},
        actor_name=_ACTOR,
        at=_AT,
    )
    row = contract.onboarding_registration(_ANIME)
    assert (row.subtitle_basis_ordinals, row.subtitle_basis_from) == ((3, 7), 10)
    config = PostgresJobStore(store_dsn).onboarding_config(_ANIME)
    assert (config.subtitle_basis_ordinals, config.subtitle_basis_from) == ((3, 7), 10)

    contract.register_onboarding_config(
        _ANIME, _HOST, _BLOCKS, _IDS, tmdb_series_id=207468, actor_name=_ACTOR, at=_AT
    )
    assert contract.onboarding_registration(_ANIME).subtitle_basis_from == 10  # 생략 = 유지


@pytest.mark.pg
def test_sql_plot_basis_view_lists_every_axis_episode_with_its_decision_or_nulls(db) -> None:
    for ordinal, status in ((1, "success"), (2, "success"), (3, "pending")):
        db.execute(
            "INSERT INTO episode_axis (anime_id, episode_ordinal, season, in_season_no, source_revision,"
            " collection_status) VALUES (%s, %s, 1, %s, 'r1', %s)",
            (_ANIME, ordinal, ordinal, status),
        )
    db.execute(
        "INSERT INTO episode_plot_basis (anime_id, episode_ordinal, basis, reason, wiki_english_chars,"
        " threshold_chars) VALUES (%s, 1, 'subtitle', 'thin_wiki_plot', 112, 1500),"
        " (%s, 2, 'wiki', 'wiki_plot_sufficient', 4200, 1500)",
        (_ANIME, _ANIME),
    )
    rows = db.fetchall(
        "SELECT episode_ordinal, season, in_season_no, collection_status, basis, reason, wiki_english_chars"
        " FROM contract.v_episode_plot_basis WHERE anime_id = %s ORDER BY episode_ordinal",
        (_ANIME,),
    )
    assert [tuple(r.values()) for r in rows] == [
        (1, 1, 1, "success", "subtitle", "thin_wiki_plot", 112),
        (2, 1, 2, "success", "wiki", "wiki_plot_sufficient", 4200),
        (3, 1, 3, "pending", None, None, None),
    ]
