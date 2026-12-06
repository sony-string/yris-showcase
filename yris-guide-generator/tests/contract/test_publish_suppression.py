"""게시 억제 — 내림의 서빙 계층 이관(장부·삭제 채널·재게시 차단·명시 해제).

내림이 뷰 행 상태로만 남던 시절에는 재물질화 한 번이 그것을 지웠다: 행이 새 버전 draft로 돌아가고
재승인·재게시 경로를 한 바퀴 돌면 내렸다는 사실이 어디에도 없어 게시본이 도로 올라갔다. 그리고
전이가 성립한 경우에도 게시본(DynamoDB) 아이템을 지울 표면 자체가 없어, 내려진 블록이 사용자에게
계속 나갔다.

여기 테스트가 보는 것은 그 두 구멍의 폐색이다: 내림이 **게시 계약 표면의 장부**에 남고, 게시 경로가
그 장부를 대조하며, 내림이 서빙 아이템 제거까지 집행하고, 해제는 어드민 명시 명령으로만 열린다.
"""

from __future__ import annotations

import os
import pathlib
from datetime import UTC, datetime

import pytest
from contracts import enums
from contracts.promotion import (
    InMemoryDynamoTarget,
    enforce_suppressions,
    promote_once,
    promotion_item,
    run_hide,
    run_promotion,
    run_soft_hide_rejection,
)
from contracts.store import ViewKey
from pipeline.store_pg_base import json_value

from tests.support.publish_fixtures import make_contract_store, view_row

_AT = datetime(2026, 8, 3, 12, 0, 0, tzinfo=UTC)
_LATER = datetime(2026, 8, 3, 18, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_OTHER_ACTOR = "박검수"


def _published_view(**kw: object) -> object:
    """게시본이 실재하는 뷰(내림 대상의 전제 — 게시 이력 없는 draft는 내릴 것이 없다)."""
    return view_row(status="published", approved_at=_AT, published_at=_AT, **kw)


def _item_row(row):
    """뷰 행 → 승격 큐 행(게시본 아이템 조립 재료). 서빙에 올려 둔 상태를 만들 때 쓴다."""
    from contracts.store import PromotionQueueRow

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


def _queue_row(store, row):
    return next(r for r in store.promotion_queue(row.key.anime_id) if r.boundary_n == row.key.boundary_n)


# ── 삭제 채널 ─────────────────────────────────────────────────────────
def test_deleting_a_view_removes_only_that_item_from_serving() -> None:
    target = InMemoryDynamoTarget()
    kept = view_row(boundary_n=1)
    dropped = view_row(boundary_n=2)
    target.put_item(promotion_item(_item_row(kept), at=_AT))
    target.put_item(promotion_item(_item_row(dropped), at=_AT))

    target.delete_view(dropped.key)

    assert target.get_view(dropped.key) is None
    assert target.get_view(kept.key) is not None  # 이웃 아이템은 그대로.
    assert target.view_count() == 1


def test_deleting_a_view_that_is_not_there_is_a_success_not_an_error() -> None:
    # 멱등이라야 at-least-once 패스가 성립한다 — 두 번째 삭제가 오류면 재수행이 곧 실패다.
    target = InMemoryDynamoTarget()
    row = view_row(boundary_n=3)
    target.put_item(promotion_item(_item_row(row), at=_AT))

    target.delete_view(row.key)
    target.delete_view(row.key)  # 이미 없는 키.

    assert target.delete_calls == 2
    assert target.view_count() == 0


# ── 내림 = 장부 기록 + 서빙 제거 ──────────────────────────────────────
def test_hide_records_the_suppression_and_removes_the_published_item() -> None:
    store, _ = make_contract_store()
    row = _published_view(boundary_n=4)
    store.put_view(row)
    target = InMemoryDynamoTarget()
    target.put_item(promotion_item(_item_row(row), at=_AT))

    hidden = run_hide(store, target, [row.key.as_dict()], _ACTOR, at=_LATER, reason="spoiler")

    assert hidden == (row.key,)
    assert store.get_view(row.key).status == "hidden"
    assert store.is_view_suppressed(row.key.as_dict()) is True
    assert target.get_view(row.key) is None  # 서빙에서 사라졌다 — 내림의 실효.


def test_hide_stamps_who_hid_it_and_why() -> None:
    store, _ = make_contract_store()
    row = _published_view(boundary_n=5)
    store.put_view(row)

    run_hide(store, InMemoryDynamoTarget(), [row.key.as_dict()], _ACTOR, at=_LATER, reason="spoiler")

    record = store.suppression_log(row.key.anime_id)[0]
    assert record.key == row.key
    assert record.suppressed_by == _ACTOR
    assert record.suppress_reason == "spoiler"
    assert record.suppressed_at == _LATER
    assert record.released_at is None


def test_spoiler_rejection_also_removes_the_published_item() -> None:
    # 진입점이 둘이다(검수 화면의 내림·스포일러 반려) — 둘 다 서빙까지 닿아야 한다.
    store, _ = make_contract_store()
    row = _published_view(boundary_n=6)
    store.put_view(row)
    target = InMemoryDynamoTarget()
    target.put_item(promotion_item(_item_row(row), at=_AT))

    _, demoted = run_soft_hide_rejection(
        store, target, [row.key.as_dict()], _ACTOR, target_key=row.key.as_dict(), at=_LATER
    )

    assert demoted == (row.key,)
    assert store.is_view_suppressed(row.key.as_dict()) is True
    assert target.get_view(row.key) is None


def test_hiding_the_same_view_twice_keeps_the_first_stamp() -> None:
    # 재물질화로 draft가 된 게시본을 다시 내리는 경로가 실재한다 — 새 스탬프가 최초 판정을 덮으면
    # 「누가 언제 처음 내렸나」가 마지막 호출로 바뀐다.
    store, _ = make_contract_store()
    row = _published_view(boundary_n=7)
    store.put_view(row)
    target = InMemoryDynamoTarget()

    run_hide(store, target, [row.key.as_dict()], _ACTOR, at=_AT, reason="first")
    row.status = "draft"  # 재물질화가 새 버전을 얹은 상태(게시 시각은 남는다).
    run_hide(store, target, [row.key.as_dict()], _OTHER_ACTOR, at=_LATER, reason="second")

    records = store.suppression_log(row.key.anime_id)
    assert len(records) == 1
    assert (records[0].suppressed_by, records[0].suppress_reason) == (_ACTOR, "first")


def test_hide_reaches_a_published_item_whose_row_walked_back_up_to_validated() -> None:
    # 재생성된 게시본은 draft에서 멈추지 않는다 — 게이트 통과로 validated, 재승인으로 approved까지
    # 걸어 올라가는 동안에도 서빙은 계속된다. 그 구간에서 내림이 0행이면 스포일러를 발견해도 내릴
    # 수단이 없고, 다음 승격 패스가 그대로 다시 게시한다.
    store, _ = make_contract_store()
    row = _published_view(boundary_n=19)
    store.put_view(row)
    target = InMemoryDynamoTarget()
    target.put_item(promotion_item(_item_row(row), at=_AT))
    row.status = "draft"  # 재물질화.
    assert store.validate_view(row.key.as_dict(), at=_AT) is True  # 파이프라인 clean 전이.

    hidden = run_hide(store, target, [row.key.as_dict()], _ACTOR, at=_LATER, reason="spoiler")

    assert hidden == (row.key,)
    assert store.is_view_suppressed(row.key.as_dict()) is True
    assert target.get_view(row.key) is None


def test_hide_reaches_a_published_item_whose_row_was_already_reapproved() -> None:
    store, _ = make_contract_store()
    row = _published_view(boundary_n=20)
    store.put_view(row)
    target = InMemoryDynamoTarget()
    target.put_item(promotion_item(_item_row(row), at=_AT))
    row.status = "approved"  # 재물질화 → 재검수 → 재승인까지 마친 상태(게시본은 그대로 서빙 중).

    hidden = run_hide(store, target, [row.key.as_dict()], _ACTOR, at=_LATER, reason="spoiler")

    assert hidden == (row.key,)
    assert store.suppressed_views(row.key.anime_id) == (row.key,)
    assert target.get_view(row.key) is None


def test_a_validated_view_without_a_published_item_is_still_not_hideable() -> None:
    # 게시 이력이 없으면 내릴 게시본도 없다 — 내림 표시만 붙어 그 뷰가 재검수 흐름에서 사라진다.
    store, _ = make_contract_store()
    row = view_row(boundary_n=21, status="validated")
    store.put_view(row)

    assert run_hide(store, InMemoryDynamoTarget(), [row.key.as_dict()], _ACTOR, at=_AT) == ()
    assert store.suppressed_views(row.key.anime_id) == ()


def test_marking_published_is_refused_while_the_view_is_suppressed() -> None:
    # 큐가 이미 거르지만 어드민은 쓰기 계약을 직접 부른다 — 큐를 읽은 뒤 내림이 끼어든 창에서 마킹만
    # 통과하면 장부는 「내려짐」인데 행은 published가 되고 게시 상한이 그 회차를 다시 가리킨다.
    store, _ = make_contract_store()
    row = _published_view(boundary_n=22)
    store.put_view(row)
    run_hide(store, InMemoryDynamoTarget(), [row.key.as_dict()], _ACTOR, at=_AT)
    row.status = "approved"
    row.approved_at = _LATER

    result = store.promote_views([row.key.as_dict()], "published", _ACTOR, at=_LATER)

    assert result.transitioned == ()
    assert store.get_view(row.key).status == "approved"
    assert store.max_published_boundary(row.key.anime_id) is None


def test_release_rejects_a_key_that_is_missing_a_tuple_field() -> None:
    # 형태 위반의 거부 종류가 어댑터마다 다르면 소비자가 어댑터를 갈아 끼울 때 예외 처리를 다시 쓴다.
    store, _ = make_contract_store()
    partial = {"anime_id": 42, "boundary_n": 23, "lang": "ko"}  # block_type 결손.

    with pytest.raises(enums.ContractEnumError):
        store.release_suppression(partial, _ACTOR, at=_AT)


def test_a_view_that_was_never_published_leaves_no_suppression() -> None:
    # 내릴 게시본이 없는 draft는 내림 대상이 아니다 — 전이가 0행이면 장부도 비어야 한다.
    store, _ = make_contract_store()
    row = view_row(boundary_n=8, status="draft")
    store.put_view(row)

    hidden = run_hide(store, InMemoryDynamoTarget(), [row.key.as_dict()], _ACTOR, at=_AT)

    assert hidden == ()
    assert store.suppressed_views(row.key.anime_id) == ()


# ── 억제 중 재게시 차단 ───────────────────────────────────────────────
def test_a_regenerated_and_reapproved_view_stays_out_of_the_promotion_queue() -> None:
    # 이 회귀가 이 수술의 이유다: 종전에는 재생성 한 번이 내림을 지웠다.
    store, _ = make_contract_store()
    row = _published_view(boundary_n=9)
    store.put_view(row)
    target = InMemoryDynamoTarget()
    run_hide(store, target, [row.key.as_dict()], _ACTOR, at=_AT, reason="spoiler")

    row.status = "approved"  # 재물질화 → 재검수 → 재승인까지 한 바퀴 돈 상태.
    row.approved_at = _LATER

    assert store.promotion_queue(row.key.anime_id) == []
    assert run_promotion(store, target, _ACTOR, at=_LATER) == []
    assert target.get_view(row.key) is None


def test_promoting_a_suppressed_row_directly_puts_nothing() -> None:
    # 큐를 거치지 않고 행을 직접 넘기는 호출도 있다 — 마지막 관문을 큐 하나에만 두지 않는다.
    store, _ = make_contract_store()
    row = view_row(boundary_n=10, status="approved", approved_at=_AT, published_at=_AT)
    store.put_view(row)
    target = InMemoryDynamoTarget()
    queued = _queue_row(store, row)  # 억제 전에 큐 행을 떠 둔다(오래된 큐 스냅샷 재현).

    row.status = "published"
    run_hide(store, target, [row.key.as_dict()], _ACTOR, at=_AT)
    outcome = promote_once(store, target, queued, _ACTOR, at=_LATER)

    assert (outcome.put, outcome.marked_published) == (False, False)
    assert target.view_count() == 0


def test_an_unsuppressed_neighbour_still_promotes() -> None:
    # 억제는 뷰 4튜플 단위다 — 한 블록을 내렸다고 그 회차의 다른 블록까지 멎으면 안 된다.
    store, _ = make_contract_store()
    hidden_row = _published_view(boundary_n=11, block_type="timeline")
    neighbour = view_row(boundary_n=11, block_type="episode-summary", status="approved", approved_at=_AT)
    store.put_view(hidden_row)
    store.put_view(neighbour)
    target = InMemoryDynamoTarget()
    run_hide(store, target, [hidden_row.key.as_dict()], _ACTOR, at=_AT)

    promoted = run_promotion(store, target, _ACTOR, at=_LATER)

    assert promoted == [neighbour.key]
    assert target.get_view(neighbour.key) is not None
    assert target.get_view(hidden_row.key) is None


# ── 명시 해제 ─────────────────────────────────────────────────────────
def test_release_reopens_publication_and_leaves_the_command_record() -> None:
    store, job_store = make_contract_store()
    row = _published_view(boundary_n=12)
    store.put_view(row)
    target = InMemoryDynamoTarget()
    run_hide(store, target, [row.key.as_dict()], _ACTOR, at=_AT, reason="spoiler")

    command_id, released = store.release_suppression(
        row.key.as_dict(), _OTHER_ACTOR, "확인 완료", at=_LATER
    )

    assert released is True
    assert store.is_view_suppressed(row.key.as_dict()) is False
    command = job_store.unfulfilled_commands(row.key.anime_id)[0]
    assert command.command_id == command_id
    assert (command.command_type, command.target_key) == ("soft_hide_release", row.key.as_dict())

    row.status = "approved"  # 해제 뒤의 재승인 — 이제 큐가 내준다.
    row.approved_at = _LATER
    assert run_promotion(store, target, _ACTOR, at=_LATER) == [row.key]
    assert target.get_view(row.key) is not None


def test_release_keeps_the_hide_history_instead_of_erasing_it() -> None:
    store, _ = make_contract_store()
    row = _published_view(boundary_n=13)
    store.put_view(row)
    run_hide(store, InMemoryDynamoTarget(), [row.key.as_dict()], _ACTOR, at=_AT, reason="spoiler")

    store.release_suppression(row.key.as_dict(), _OTHER_ACTOR, "확인 완료", at=_LATER)

    record = store.suppression_log(row.key.anime_id)[0]
    assert (record.suppressed_by, record.suppress_reason) == (_ACTOR, "spoiler")
    assert (record.released_by, record.release_reason) == (_OTHER_ACTOR, "확인 완료")
    assert record.released_at == _LATER


def test_releasing_a_view_that_is_not_suppressed_reports_false_but_still_records() -> None:
    # 위장 성공 금지 — 그래도 「올리기로 했다」는 판단은 기록으로 남는다(반려가 0행 강등에도
    # 명령을 남기는 것과 같은 이유).
    store, job_store = make_contract_store()
    row = _published_view(boundary_n=14)
    store.put_view(row)

    command_id, released = store.release_suppression(row.key.as_dict(), _ACTOR, at=_LATER)

    assert released is False
    recorded = job_store.unfulfilled_commands(row.key.anime_id)[0]
    assert (recorded.command_id, recorded.command_type) == (command_id, "soft_hide_release")


def test_a_released_view_can_be_hidden_again_as_a_new_ledger_entry() -> None:
    store, _ = make_contract_store()
    row = _published_view(boundary_n=15)
    store.put_view(row)
    target = InMemoryDynamoTarget()
    run_hide(store, target, [row.key.as_dict()], _ACTOR, at=_AT, reason="first")
    store.release_suppression(row.key.as_dict(), _ACTOR, at=_AT)

    row.status = "published"
    run_hide(store, target, [row.key.as_dict()], _OTHER_ACTOR, at=_LATER, reason="second")

    records = store.suppression_log(row.key.anime_id)
    assert len(records) == 2  # 재억제는 새 행 — 지난 판단을 덮지 않는다.
    assert store.is_view_suppressed(row.key.as_dict()) is True


# ── 장부 ↔ 서빙 정합 패스 ─────────────────────────────────────────────
def test_the_enforcement_pass_clears_items_hidden_outside_this_module() -> None:
    # 어드민은 계약 함수를 직접 부른다(그 호출도 장부는 남긴다) — 그 경로엔 아이템을 지울 손이 없다.
    store, _ = make_contract_store()
    row = _published_view(boundary_n=16)
    store.put_view(row)
    target = InMemoryDynamoTarget()
    target.put_item(promotion_item(_item_row(row), at=_AT))
    store.promote_views([row.key.as_dict()], "hidden", _ACTOR, "spoiler", at=_AT)  # 직접 호출.
    assert target.get_view(row.key) is not None  # 아직 서빙에 남아 있다.

    swept = enforce_suppressions(store, target, row.key.anime_id)

    assert swept == (row.key,)
    assert target.get_view(row.key) is None
    enforce_suppressions(store, target, row.key.anime_id)  # 재수행 무해(재계산형).
    assert target.view_count() == 0


def test_suppressed_views_lists_only_the_active_entries_of_that_anime() -> None:
    store, _ = make_contract_store()
    kept = _published_view(anime_id=42, boundary_n=17)
    released = _published_view(anime_id=42, boundary_n=18)
    other_anime = _published_view(anime_id=43, boundary_n=17)
    for row in (kept, released, other_anime):
        store.put_view(row)
    target = InMemoryDynamoTarget()
    for row in (kept, released, other_anime):
        run_hide(store, target, [row.key.as_dict()], _ACTOR, at=_AT)
    store.release_suppression(released.key.as_dict(), _ACTOR, at=_LATER)

    assert store.suppressed_views(42) == (kept.key,)
    assert store.suppressed_views(43) == (other_anime.key,)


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


def _seed_published(store, boundary_n: int) -> ViewKey:
    key = ViewKey(42, boundary_n, "ko", "episode-summary")
    store.db.execute(
        "INSERT INTO materialized_view (anime_id, boundary_n, lang, block_type, status, payload,"
        " input_hash, gate1_passed, gate2_passed, approved_at, published_at)"
        " VALUES (%s,%s,%s,%s,'published','{}'::jsonb,'h1',true,true,now(),now())",
        (key.anime_id, key.boundary_n, key.lang, key.block_type),
    )
    return key


@pytest.mark.pg
def test_pg_hide_writes_the_ledger_and_blocks_requeue_until_release(pg_store) -> None:
    key = _seed_published(pg_store, 20)

    hidden = pg_store.promote_views([key.as_dict()], "hidden", _ACTOR, "spoiler", at=_AT)
    assert hidden.transitioned == (key,)
    assert pg_store.suppressed_views(42) == (key,)
    assert pg_store.is_view_suppressed(key.as_dict()) is True

    # 재물질화 → 재승인을 거쳐도 큐가 내주지 않는다.
    pg_store.db.execute(
        "UPDATE materialized_view SET status='approved', approved_at=now() WHERE boundary_n = %s",
        (key.boundary_n,),
    )
    assert pg_store.promotion_queue(42) == []

    command_id, released = pg_store.release_suppression(key.as_dict(), _OTHER_ACTOR, "확인", at=_AT)
    assert released is True
    assert [r.boundary_n for r in pg_store.promotion_queue(42)] == [key.boundary_n]

    row = pg_store.db.fetchone(
        "SELECT command_type, actor_name FROM review_command WHERE command_id = %s", (command_id,)
    )
    assert (row["command_type"], row["actor_name"]) == ("soft_hide_release", _OTHER_ACTOR)


@pytest.mark.pg
def test_pg_release_stamps_the_row_instead_of_deleting_the_hide_record(pg_store) -> None:
    key = _seed_published(pg_store, 21)
    pg_store.promote_views([key.as_dict()], "hidden", _ACTOR, "spoiler", at=_AT)

    assert pg_store.release_suppression(key.as_dict(), _OTHER_ACTOR, "확인", at=_AT)[1] is True
    assert pg_store.release_suppression(key.as_dict(), _OTHER_ACTOR, "확인", at=_AT)[1] is False

    rows = pg_store.db.fetchall(
        "SELECT suppressed_by, suppress_reason, released_by, release_reason FROM view_suppression"
    )
    assert [(r["suppressed_by"], r["released_by"]) for r in rows] == [(_ACTOR, _OTHER_ACTOR)]
    assert rows[0]["suppress_reason"] == "spoiler"


@pytest.mark.pg
def test_pg_rehide_after_release_opens_a_new_ledger_row(pg_store) -> None:
    key = _seed_published(pg_store, 22)
    pg_store.promote_views([key.as_dict()], "hidden", _ACTOR, "first", at=_AT)
    pg_store.release_suppression(key.as_dict(), _ACTOR, at=_AT)
    pg_store.db.execute(
        "UPDATE materialized_view SET status='published' WHERE boundary_n = %s", (key.boundary_n,)
    )

    pg_store.promote_views([key.as_dict()], "hidden", _OTHER_ACTOR, "second", at=_AT)

    row = pg_store.db.fetchone("SELECT count(*) AS n FROM view_suppression")
    assert row["n"] == 2
    assert pg_store.suppressed_views(42) == (key,)


@pytest.mark.pg
def test_pg_release_rejects_a_key_outside_the_block_vocabulary(pg_store) -> None:
    # 오타를 조회로 흘리면 「억제 중이 아니다」로 돌아와, 해제가 안 먹은 이유를 알 수 없다.
    psycopg = pytest.importorskip("psycopg")
    bad = {"anime_id": 42, "boundary_n": 24, "lang": "ko", "block_type": "episode-summry"}
    with pytest.raises(psycopg.errors.RaiseException):
        pg_store.db.fetchone(
            "SELECT contract.release_suppression(%s::jsonb, %s) AS released", (json_value(bad), _ACTOR)
        )


@pytest.mark.pg
def test_pg_hiding_twice_while_active_keeps_one_ledger_row(pg_store) -> None:
    key = _seed_published(pg_store, 23)
    pg_store.promote_views([key.as_dict()], "hidden", _ACTOR, "first", at=_AT)
    pg_store.db.execute(
        "UPDATE materialized_view SET status='draft' WHERE boundary_n = %s", (key.boundary_n,)
    )

    pg_store.promote_views([key.as_dict()], "hidden", _OTHER_ACTOR, "second", at=_AT)

    row = pg_store.db.fetchone(
        "SELECT count(*) AS n, min(suppressed_by) AS first_actor FROM view_suppression"
    )
    assert (row["n"], row["first_actor"]) == (1, _ACTOR)


# ── `-m dynamodb` 라이브 삭제(엔드포인트 미설정 시 skip) ───────────────
@pytest.mark.dynamodb
def test_boto_target_delete_is_idempotent_on_dynamodb_local() -> None:
    endpoint = os.environ.get("YRIS_TEST_DYNAMODB_ENDPOINT")
    if not endpoint:
        pytest.skip("YRIS_TEST_DYNAMODB_ENDPOINT 미설정 — DynamoDB Local 적합성 skip")
    boto3 = pytest.importorskip("boto3")
    from contracts.promotion import BotoDynamoTarget

    region = os.environ.get("AWS_REGION", os.environ.get("AWS_DEFAULT_REGION", "ap-northeast-2"))
    table_name = os.environ.get("YRIS_TEST_DYNAMODB_TABLE", "yris_guide_publish_test") + "_delete"
    client = boto3.client("dynamodb", endpoint_url=endpoint, region_name=region)
    try:
        client.delete_table(TableName=table_name)
        client.get_waiter("table_not_exists").wait(TableName=table_name)
    except client.exceptions.ResourceNotFoundException:
        pass
    client.create_table(
        TableName=table_name,
        KeySchema=[{"AttributeName": "pk", "KeyType": "HASH"}, {"AttributeName": "sk", "KeyType": "RANGE"}],
        AttributeDefinitions=[
            {"AttributeName": "pk", "AttributeType": "S"},
            {"AttributeName": "sk", "AttributeType": "S"},
        ],
        BillingMode="PAY_PER_REQUEST",
    )
    client.get_waiter("table_exists").wait(TableName=table_name)
    try:
        target = BotoDynamoTarget(table_name, endpoint_url=endpoint, region=region)
        row = view_row(boundary_n=30)
        target.put_item(promotion_item(_item_row(row), at=_AT))
        assert target.get_view(row.key) is not None

        target.delete_view(row.key)
        target.delete_view(row.key)  # 없는 키 삭제도 성공(멱등).

        assert target.get_view(row.key) is None
    finally:
        client.delete_table(TableName=table_name)
        client.get_waiter("table_not_exists").wait(TableName=table_name)
