"""뷰 판(버전) 축과 되돌리기 — 재생성이 게시본을 소실시키던 구간의 폐색.

물질화는 산출을 덮었다. 재생성이 어드민 명령이 되면서 그 성질이 결함이 됐다: 블록 재생성은 입력이
그대로여도 새 산출을 내는데, 그것이 마음에 들지 않아도 직전 판이 어디에도 남지 않아 되돌릴 수단이
0이었다(사람이 승인해 나가 있던 게시본이 명령 한 번에 사라진다).

여기 테스트가 보는 것은 그 폐색의 두 축이다. ① 쓰기가 **쌓는다** — 판이 늘고 포인터가 전진하며,
기존 표면은 여전히 활성 판 하나만 낸다. ② 되돌리기는 **포인터 이동**이다 — 새 판을 지우지 않고,
대상은 과거에 나갔던 판으로만 좁으며, 그 판은 되돌린 즉시 게시본이 된다.

정합의 위험은 ①에 있다: 표면 하나가 포인터를 통과하지 않으면 지나간 판이 조용히 다시 승격된다.
그래서 승격 큐·검수 큐·게시 상한이 각각 활성 판만 보는지를 따로 단정한다.
"""

from __future__ import annotations

import os
import pathlib
from dataclasses import replace
from datetime import UTC, datetime

import pytest
from contracts import enums
from contracts.store import ViewKey
from pipeline.materialize.models import MaterializedView
from pipeline.materialize.models import ViewKey as MatViewKey
from pipeline.store_bridge import InMemoryViewStore
from pipeline.store_pg_base import json_value

from tests.support.publish_fixtures import make_contract_store, source_sibling, view_row

_AT = datetime(2026, 8, 4, 12, 0, 0, tzinfo=UTC)
_LATER = datetime(2026, 8, 4, 18, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_OTHER_ACTOR = "박검수"
_KEY = ViewKey(42, 1, "ko", "episode-summary")


def _store_with_published_first_version():
    """판 1이 승인·게시를 거친 뷰 하나 — 되돌리기 대상 자격을 갖춘 최소 상태."""
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated"))
    # 원어(EN) 형제 — ko 승인의 동반 가드가 원어 승인 계열을 요구한다. 판 축 단정은 ko로 좁힌다.
    store.put_view(source_sibling(view_row()))
    store.promote_views([_KEY.as_dict()], "approved", _ACTOR, at=_AT)
    store.promote_views([_KEY.as_dict()], "published", _ACTOR, at=_AT)
    return store


def _ko_versions(store):
    """판 축 단정의 모수 — 원어(EN) 형제 스캐폴드를 제외한 ko 뷰의 판들."""
    return [v for v in store.view_versions(42) if v.lang == "ko"]


def _rematerialized(store, *, input_hash: str = "hash-v2", status: str = "draft"):
    """재물질화가 새 판을 얹은 상태 — 게시 이력은 승계하고 판 축 스탬프는 승계하지 않는다."""
    previous = store.get_view(_KEY)
    return store.append_view_version(
        view_row(
            status=status,
            input_hash=input_hash,
            published_at=previous.published_at,
            approved_at=previous.approved_at,
        )
    )


# ── ① 물질화 저장 슬롯 — 쓰기가 판을 쌓는다 ────────────────────────────
def _mat_view(*, input_hash: str, status: str = "draft") -> MaterializedView:
    return MaterializedView(
        key=MatViewKey(42, 1, "ko", "episode-summary"),
        status=status,
        input_hash=input_hash,
        payload={"view": {"body": input_hash}},
    )


def test_rematerialization_appends_a_version_instead_of_overwriting_the_previous_one() -> None:
    store = InMemoryViewStore()
    store.write_view(_mat_view(input_hash="h1"))
    store.write_view(_mat_view(input_hash="h2"))

    marker = (42, 1, "ko", "episode-summary")
    assert [v.input_hash for v in store.version_log[marker]] == ["h1", "h2"]
    assert store.active_version(MatViewKey(*marker)) == 2


def test_view_store_reads_answer_the_active_version_after_a_new_one_lands() -> None:
    store = InMemoryViewStore()
    store.write_view(_mat_view(input_hash="h1"))
    store.write_view(_mat_view(input_hash="h2"))

    key = MatViewKey(42, 1, "ko", "episode-summary")
    assert store.get_view(key).input_hash == "h2"
    assert store.stored_input_hash(key) == "h2"
    # 후보 모수는 뷰 단위다 — 판 수만큼 중복으로 들어오면 재물질화 계획이 같은 뷰를 여러 번 돈다.
    assert store.markers() == [(42, 1, "ko", "episode-summary")]


def test_the_new_version_inherits_publish_history_and_falls_back_to_draft() -> None:
    store = InMemoryViewStore()
    store.write_view(_mat_view(input_hash="h1"))
    store.views[(42, 1, "ko", "episode-summary")] = replace(
        store.views[(42, 1, "ko", "episode-summary")],
        status="published",
        published_at=_AT,
        approved_at=_AT,
    )

    store.write_view(_mat_view(input_hash="h2"))

    landed = store.get_view(MatViewKey(42, 1, "ko", "episode-summary"))
    # 게시 이력은 감사 기록이라 물질화가 지우지 않고, 내용이 바뀐 뷰는 재검토 대상으로 되돌린다.
    assert (landed.status, landed.published_at, landed.approved_at) == ("draft", _AT, _AT)


def test_a_view_that_was_never_written_has_no_active_version() -> None:
    store = InMemoryViewStore()

    assert store.active_version(MatViewKey(42, 1, "ko", "episode-summary")) is None


# ── ② 계약 표면 — 판 목록·활성 판 노출 ────────────────────────────────
def test_an_existing_view_starts_at_version_one_and_is_active() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row())

    versions = store.view_versions(42)
    assert [(v.version, v.is_active) for v in versions] == [(1, True)]


def test_setting_the_active_row_again_does_not_add_a_version() -> None:
    # 픽스처 세팅과 재물질화는 다른 행위다 — 하나로 합치면 판 축을 안 보는 테스트의 모수가 달라진다.
    store, _ = make_contract_store()
    store.put_view(view_row(status="draft"))
    store.put_view(view_row(status="validated"))

    versions = store.view_versions(42)
    assert [(v.version, v.status) for v in versions] == [(1, "validated")]


def test_view_versions_lists_every_version_and_flags_only_the_active_one() -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)

    versions = _ko_versions(store)
    assert [(v.version, v.is_active, v.input_hash) for v in versions] == [
        (1, False, "hash-v1"),
        (2, True, "hash-v2"),
    ]


def test_publishing_stamps_the_version_axis_which_the_next_version_does_not_inherit() -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)

    stamps = {v.version: v.version_published_at for v in _ko_versions(store)}
    # 판 축 스탬프는 승계되지 않는다 — 승계하면 한 번도 나간 적 없는 새 판이 되돌리기 자격을 얻는다.
    assert (stamps[1], stamps[2]) == (_AT, None)
    # 뷰 축 게시 이력은 승계된다(재생성 구간에도 게시본이 계속 서빙된다는 사실).
    assert all(v.published_at == _AT for v in _ko_versions(store))


def test_review_queue_shows_only_the_active_version_with_its_number_and_body_length() -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)

    rows = [r for r in store.review_queue(42) if r.lang == "ko"]
    assert [(r.version, r.status) for r in rows] == [(2, "draft")]
    assert rows[0].payload_len > 0


def test_review_queue_carries_the_trace_of_the_run_that_produced_the_row() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row(generated_trace_id="trace-77"))

    assert store.review_queue(42)[0].generated_trace_id == "trace-77"


# ── ③ 되돌리기 ────────────────────────────────────────────────────────
def test_rollback_moves_the_pointer_back_and_republishes_the_target_version() -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)

    assert store.rollback_view(_KEY.as_dict(), 1, "재생성 반려", actor_name=_OTHER_ACTOR, at=_LATER)

    versions = {v.version: v for v in _ko_versions(store)}
    assert (versions[1].is_active, versions[1].status) == (True, "published")
    assert store.get_view(_KEY).input_hash == "hash-v1"


def test_rollback_keeps_the_superseded_version_available_to_go_forward_again() -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)
    store.rollback_view(_KEY.as_dict(), 1, actor_name=_OTHER_ACTOR, at=_LATER)

    versions = {v.version: v for v in _ko_versions(store)}
    # 되돌리기는 포인터 이동이지 파기가 아니다 — 판단이 바뀌면 다시 앞으로 갈 수 있어야 한다.
    assert (versions[2].is_active, versions[2].input_hash) == (False, "hash-v2")


def test_rollback_records_who_moved_which_version_to_which_and_why() -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)
    store.rollback_view(_KEY.as_dict(), 1, "본문 누락", actor_name=_OTHER_ACTOR, at=_LATER)

    log = store.rollback_log(42)
    assert [(r.from_version, r.to_version, r.actor_name, r.reason) for r in log] == [
        (2, 1, _OTHER_ACTOR, "본문 누락")
    ]
    row = next(v for v in _ko_versions(store) if v.version == 1)
    assert (row.rolled_back_by, row.rollback_reason, row.rolled_back_at) == (
        _OTHER_ACTOR,
        "본문 누락",
        _LATER,
    )


def test_rollback_is_refused_for_a_version_that_never_went_out() -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)
    store.rollback_view(_KEY.as_dict(), 1, actor_name=_OTHER_ACTOR, at=_LATER)

    # 판 2는 나간 적이 없다 — 되돌리기로 내보내면 승인 절차를 우회하는 게시 경로가 열린다.
    with pytest.raises(enums.ContractEnumError, match="게시를 거친 적 없는 판"):
        store.rollback_view(_KEY.as_dict(), 2, actor_name=_OTHER_ACTOR, at=_LATER)


def test_rollback_is_refused_for_the_version_that_is_already_active() -> None:
    store = _store_with_published_first_version()

    with pytest.raises(enums.ContractEnumError, match="이미 활성인 판"):
        store.rollback_view(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)


def test_rollback_is_refused_while_the_view_is_suppressed() -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)
    store.promote_views([_KEY.as_dict()], "hidden", _ACTOR, "spoiler", at=_LATER)

    # 되돌리기는 그 즉시 게시 마킹이다 — 억제 중에 통과시키면 장부와 행이 어긋난다.
    with pytest.raises(enums.ContractEnumError, match="억제 중인 뷰"):
        store.rollback_view(_KEY.as_dict(), 1, actor_name=_OTHER_ACTOR, at=_LATER)


def test_rollback_is_refused_for_a_view_that_was_never_materialized() -> None:
    store, _ = make_contract_store()

    with pytest.raises(enums.ContractEnumError, match="되돌릴 뷰가 없다"):
        store.rollback_view(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)


def test_rollback_is_refused_for_a_version_number_that_does_not_exist() -> None:
    store = _store_with_published_first_version()

    with pytest.raises(enums.ContractEnumError, match="그런 판이 없다"):
        store.rollback_view(_KEY.as_dict(), 9, actor_name=_ACTOR, at=_LATER)


@pytest.mark.parametrize("actor", [None, "", "   ", 7], ids=["none", "empty", "blank", "numeric"])
def test_rollback_is_refused_without_a_readable_actor_name(actor: object) -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)

    with pytest.raises(enums.ContractEnumError):
        store.rollback_view(_KEY.as_dict(), 1, actor_name=actor, at=_LATER)


@pytest.mark.parametrize("version", [0, -1, "1"], ids=["zero", "negative", "text"])
def test_rollback_is_refused_for_a_version_number_that_is_not_a_positive_integer(
    version: object,
) -> None:
    store = _store_with_published_first_version()

    with pytest.raises(enums.ContractEnumError, match="1 이상의 정수"):
        store.rollback_view(_KEY.as_dict(), version, actor_name=_ACTOR, at=_LATER)


@pytest.mark.parametrize(
    "bad_key",
    [
        {"anime_id": 42, "boundary_n": 1, "lang": "ko"},
        {"anime_id": 42, "boundary_n": 1, "lang": "jp", "block_type": "episode-summary"},
        {"anime_id": 42, "boundary_n": 1, "lang": "ko", "block_type": "no-such-block"},
    ],
    ids=["missing-key", "bad-lang", "bad-block"],
)
def test_rollback_is_refused_for_a_malformed_view_key(bad_key: dict[str, object]) -> None:
    store = _store_with_published_first_version()

    with pytest.raises(enums.ContractEnumError):
        store.rollback_view(bad_key, 1, actor_name=_ACTOR, at=_LATER)


# ── ④ 활성 판 정합 회귀 — 지나간 판이 다시 올라가지 않는다 ─────────────
def test_promotion_queue_never_offers_a_version_that_rollback_superseded() -> None:
    store = _store_with_published_first_version()
    # 판 2가 승인까지 올라간 상태에서 되돌리면, 그 판의 approved 상태는 그대로 남는다.
    _rematerialized(store, status="validated")
    store.promote_views([_KEY.as_dict()], "approved", _ACTOR, at=_LATER)
    store.rollback_view(_KEY.as_dict(), 1, actor_name=_OTHER_ACTOR, at=_LATER)

    # 활성 판은 published라 승격 대상이 아니다 — 포인터를 안 보면 판 2가 큐에 남아 다시 올라간다.
    assert store.promotion_queue(42) == []


def test_publish_ceiling_counts_only_the_active_version() -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)

    # 판 1이 활성이고 published라 상한은 그 경계다.
    store.rollback_view(_KEY.as_dict(), 1, actor_name=_OTHER_ACTOR, at=_LATER)
    assert store.max_published_boundary(42) == 1


# ── `-m pg` 라이브 왕복(DSN 미설정 시 skip) ────────────────────────────
_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_DSN = os.environ.get("YRIS_TEST_PG_DSN")


@pytest.fixture
def pg_store():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    from contracts.store_pg import PostgresContractStore
    from pipeline.store_pg_base import PgDatabase

    from tests.support.pg_fixtures import DROP_TABLES, MIGRATION_FILES

    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        cur.execute("DROP SCHEMA IF EXISTS contract CASCADE;")
        cur.execute(f"DROP TABLE IF EXISTS {', '.join(DROP_TABLES)} CASCADE;")
        for name in MIGRATION_FILES:
            cur.execute((_MIGRATIONS / name).read_text(encoding="utf-8"))
    conn.close()
    db = PgDatabase(dsn=_DSN)
    yield PostgresContractStore(db=db)
    db.close()


def _pg_insert_view(store, *, input_hash: str, status: str = "draft") -> None:
    """판 번호를 적지 않는 INSERT — 배정과 포인터 전진이 표에 붙어 있음을 함께 본다."""
    store.db.execute(
        "INSERT INTO materialized_view (anime_id, boundary_n, lang, block_type, status, payload,"
        " input_hash, gate1_passed, gate2_passed)"
        " VALUES (42, 1, 'ko', 'episode-summary', %s, %s::jsonb, %s, true, true)",
        (status, '{"view": {"body": "x"}}', input_hash),
    )


def _pg_rematerialize(store, *, input_hash: str) -> None:
    """새 판 적재 — 게시 이력 승계·draft 강등까지 물질화 쓰기 경로와 같은 모양으로 둔다.

    그 경로 자체(`PostgresViewStore.write_view`)의 라이브 왕복은 스테이징 스토어 스위트가 본다 —
    여기서는 그 위에 선 계약 표면이 판을 어떻게 읽고 옮기는가가 대상이다.
    """
    store.db.execute(
        "INSERT INTO materialized_view (anime_id, boundary_n, lang, block_type, status, payload,"
        " input_hash, gate1_passed, gate2_passed, approved_at, published_at)"
        " SELECT 42, 1, 'ko', 'episode-summary', 'draft', %s::jsonb, %s, true, true,"
        "        mv.approved_at, mv.published_at"
        "   FROM materialized_view mv"
        "   JOIN materialized_view_active ap"
        "     ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n"
        "    AND ap.lang = mv.lang AND ap.block_type = mv.block_type"
        "    AND ap.active_version = mv.version"
        "  WHERE mv.anime_id = 42 AND mv.boundary_n = 1 AND mv.lang = 'ko'",
        ('{"view": {"body": "x"}}', input_hash),
    )


def _pg_insert_source_sibling(store) -> None:
    """원어(EN) 형제 행 — ko 승인의 동반 가드(0156)가 원어 승인 계열을 요구한다.

    approved_at은 비워 둔다 — 승격 큐는 스탬프 필수라, 이 스캐폴드가 큐 단정에 끼지 않는다.
    """
    store.db.execute(
        "INSERT INTO materialized_view (anime_id, boundary_n, lang, block_type, status, payload,"
        " input_hash, gate1_passed, gate2_passed)"
        " VALUES (42, 1, 'en', 'episode-summary', 'approved', %s::jsonb, %s, true, true)",
        ('{"view": {"body": "x"}}', "h1-src"),
    )


def _pg_published_first_version(store) -> None:
    """판 1이 승인·게시를 거친 상태(되돌리기 대상 자격)."""
    _pg_insert_view(store, input_hash="h1", status="validated")
    _pg_insert_source_sibling(store)
    store.promote_views([_KEY.as_dict()], "approved", _ACTOR, at=_AT)
    store.promote_views([_KEY.as_dict()], "published", _ACTOR, at=_AT)


@pytest.mark.pg
def test_pg_a_second_write_lands_as_a_new_version_and_the_pointer_follows(pg_store) -> None:
    _pg_insert_view(pg_store, input_hash="h1")
    _pg_insert_view(pg_store, input_hash="h2")

    versions = pg_store.view_versions(42)
    assert [(v.version, v.is_active, v.input_hash) for v in versions] == [
        (1, False, "h1"),
        (2, True, "h2"),
    ]
    # 검수 큐는 활성 판 하나만 낸다(판 수만큼 뜨면 검수자가 같은 뷰를 여러 번 본다).
    queue = pg_store.review_queue(42)
    assert [(r.version, r.status) for r in queue] == [(2, "draft")]
    assert queue[0].payload_len > 0


@pytest.mark.pg
def test_pg_a_new_version_carries_publish_history_but_not_the_version_stamp(pg_store) -> None:
    _pg_published_first_version(pg_store)

    _pg_rematerialize(pg_store, input_hash="h2")

    versions = {v.version: v for v in pg_store.view_versions(42) if v.lang == "ko"}
    # 뷰 축 게시 이력은 승계된다(재생성 구간에도 게시본이 계속 서빙된다는 사실).
    assert versions[2].published_at == versions[1].published_at
    # 판 축 스탬프는 승계하지 않는다 — 새 판은 아직 나간 적이 없다(되돌리기 대상 자격 없음).
    assert versions[2].version_published_at is None


@pytest.mark.pg
def test_pg_rollback_republishes_the_target_and_keeps_the_newer_version(pg_store) -> None:
    _pg_published_first_version(pg_store)
    _pg_rematerialize(pg_store, input_hash="h2")

    assert pg_store.rollback_view(_KEY.as_dict(), 1, "본문 누락", actor_name=_OTHER_ACTOR, at=_LATER)

    versions = {v.version: v for v in pg_store.view_versions(42) if v.lang == "ko"}
    assert (versions[1].is_active, versions[1].status) == (True, "published")
    assert (versions[2].is_active, versions[2].input_hash) == (False, "h2")
    assert (versions[1].rolled_back_by, versions[1].rollback_reason) == (_OTHER_ACTOR, "본문 누락")
    row = pg_store.db.fetchone("SELECT from_version, to_version, actor_name FROM view_rollback")
    assert (row["from_version"], row["to_version"], row["actor_name"]) == (2, 1, _OTHER_ACTOR)


@pytest.mark.pg
def test_pg_rollback_is_refused_for_a_version_that_never_went_out(pg_store) -> None:
    _pg_published_first_version(pg_store)
    _pg_rematerialize(pg_store, input_hash="h2")
    pg_store.rollback_view(_KEY.as_dict(), 1, actor_name=_OTHER_ACTOR, at=_LATER)

    # 거부 형태는 두 어댑터가 같다(소비자가 어댑터를 갈아 끼워도 예외 처리를 다시 쓰지 않는다).
    with pytest.raises(enums.ContractEnumError, match="게시를 거친 적 없는 판"):
        pg_store.rollback_view(_KEY.as_dict(), 2, actor_name=_OTHER_ACTOR, at=_LATER)


@pytest.mark.pg
def test_pg_the_sql_guard_refuses_an_ineligible_rollback_on_its_own(pg_store) -> None:
    # 판정의 권위는 SQL이다 — 어댑터 선행 조회를 우회해 함수를 직접 불러도 같은 갈래로 막힌다
    # (어드민 서버는 이 함수를 직접 부른다).
    psycopg = pytest.importorskip("psycopg")
    _pg_published_first_version(pg_store)
    _pg_rematerialize(pg_store, input_hash="h2")
    pg_store.rollback_view(_KEY.as_dict(), 1, actor_name=_OTHER_ACTOR, at=_LATER)

    with pytest.raises(psycopg.errors.RaiseException, match="게시를 거친 적 없는 판"):
        pg_store.db.fetchone(
            "SELECT contract.rollback_view(%s, 2, %s, NULL) AS ok",
            (json_value(_KEY.as_dict()), _ACTOR),
        )
    with pytest.raises(psycopg.errors.RaiseException, match="행위자 이름은 필수다"):
        pg_store.db.fetchone(
            "SELECT contract.rollback_view(%s, 1, NULL, NULL) AS ok",
            (json_value(_KEY.as_dict()),),
        )


@pytest.mark.pg
def test_pg_promotion_queue_and_ceiling_read_the_active_version_only(pg_store) -> None:
    _pg_published_first_version(pg_store)
    _pg_rematerialize(pg_store, input_hash="h2")
    pg_store.db.execute("UPDATE materialized_view SET status='validated' WHERE version = 2")
    pg_store.promote_views([_KEY.as_dict()], "approved", _ACTOR, at=_LATER)
    assert [r.input_hash for r in pg_store.promotion_queue(42)] == ["h2"]

    pg_store.rollback_view(_KEY.as_dict(), 1, actor_name=_OTHER_ACTOR, at=_LATER)

    # 판 2는 approved인 채 남지만 활성이 아니다 — 포인터를 안 보면 워커가 그것을 다시 올린다.
    assert pg_store.promotion_queue(42) == []
    assert pg_store.max_published_boundary(42) == 1


@pytest.mark.pg
def test_pg_clean_transition_and_succession_apply_to_the_active_version(pg_store) -> None:
    from contracts.succession import SuccessionInput

    _pg_published_first_version(pg_store)
    _pg_rematerialize(pg_store, input_hash="h2")

    assert pg_store.validate_view(_KEY.as_dict(), at=_LATER) is True
    pg_store.apply_succession(
        _KEY.as_dict(),
        SuccessionInput(
            prior_status="published",
            change_causes=(),
            new_signals=frozenset(),
            is_full_reprocess=False,
            gates_clean=True,
        ),
        at=_LATER,
    )

    versions = {v.version: v for v in pg_store.view_versions(42) if v.lang == "ko"}
    # 전이는 활성 판 위에서만 돈다 — 판 1은 게시본 그대로다.
    assert versions[1].status == "published"
    assert versions[2].status != "published"


@pytest.mark.pg
def test_pg_rollback_is_refused_while_the_view_is_suppressed(pg_store) -> None:
    _pg_published_first_version(pg_store)
    _pg_rematerialize(pg_store, input_hash="h2")
    pg_store.promote_views([_KEY.as_dict()], "hidden", _ACTOR, "spoiler", at=_LATER)

    with pytest.raises(enums.ContractEnumError, match="억제 중인 뷰"):
        pg_store.rollback_view(_KEY.as_dict(), 1, actor_name=_OTHER_ACTOR, at=_LATER)


@pytest.mark.pg
def test_pg_deleting_every_version_leaves_no_dangling_pointer(pg_store) -> None:
    _pg_insert_view(pg_store, input_hash="h1")
    _pg_insert_view(pg_store, input_hash="h2")

    pg_store.db.execute("DELETE FROM materialized_view WHERE version = 2")
    row = pg_store.db.fetchone("SELECT active_version FROM materialized_view_active")
    assert row["active_version"] == 1

    pg_store.db.execute("DELETE FROM materialized_view")
    assert pg_store.db.fetchone("SELECT count(*) AS n FROM materialized_view_active")["n"] == 0


@pytest.mark.pg
def test_pg_the_admin_edit_mark_reaches_both_read_surfaces(pg_store) -> None:
    """열을 만든 목적은 어드민이 읽는 것이다 — 계약 뷰가 안 실으면 표시는 있으나 마나다.

    두 표면의 질문이 달라 둘 다 본다: 판 목록은 「지나온 판 중 어느 것이 사람 수정본인가」(되돌리기
    대상 선택), 검수 큐는 「지금 나가는 이 판이 사람 수정본인가」(검수자가 읽는 문장의 정체).
    """
    _pg_insert_view(pg_store, input_hash="h1")  # 파이프라인 산출 판
    pg_store.db.execute(
        "INSERT INTO materialized_view (anime_id, boundary_n, lang, block_type, status, payload,"
        " input_hash, gate1_passed, gate2_passed, admin_edited)"
        " VALUES (42, 1, 'ko', 'episode-summary', 'draft', %s::jsonb, %s, true, true, true)",
        ('{"view": {"body": "사람이 고친 값"}}', "h1"),  # 교정본은 입력 해시가 그대로다
    )

    versions = pg_store.view_versions(42)
    assert [(v.version, v.admin_edited) for v in versions] == [(1, False), (2, True)]
    assert [r.admin_edited for r in pg_store.review_queue(42)] == [True]  # 활성 판이 교정본
    # 교정본이라고 검수 큐에서 빠지거나 clean 판정이 흔들리지 않는다(정체 표시일 뿐 위험 신호가 아니다).
    assert pg_store.review_queue(42)[0].is_clean() is True
