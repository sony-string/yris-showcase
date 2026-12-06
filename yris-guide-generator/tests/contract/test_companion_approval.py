"""KO 승인의 원어(EN) 동반 전이 — 사람 승인은 KO 한 곳(0156 promote_views 교체).

EN-first에서 내용은 원어가 확정하고 KO는 그 번역이라, KO를 승인한 사람은 그 내용을 승인한
것이다. 승인·전이는 뷰 키(언어 포함) 단위라 이 함수 개정이 없으면 언어당 한 번씩 총 2배 승인이
남는다. 규칙 4종을 단정한다: ① KO→EN 단방향 ② EN 이미 승인 = no-op ③ EN 전이 불가면 KO 승인
전량 거부(사유와 함께 — 해지 후 재승인이 자연 작동) ④ 일괄 승인 동일 적용(전체 원자에 합류).
"""

from __future__ import annotations

import os
import pathlib
from datetime import UTC, datetime

import pytest
from contracts import enums
from contracts.store import ViewKey

from tests.support.publish_fixtures import make_contract_store, source_sibling, view_row

_AT = datetime(2026, 8, 25, 12, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_KO = ViewKey(42, 1, "ko", "episode-summary")
_EN = ViewKey(42, 1, "en", "episode-summary")


def test_approving_the_translation_carries_its_source_view_along() -> None:
    # 어드민은 종전대로 KO 키만 보낸다 — 형제 탐색·전이는 계약 함수 몫이다(호출 계약 불변).
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated"))
    store.put_view(source_sibling(view_row(), status="validated"))

    result = store.promote_views([_KO.as_dict()], "approved", _ACTOR, at=_AT)

    # 반환은 요청 키의 전이분만이다 — 동반 전이분을 얹으면 「요청 수 = 반환 수」 호출자가 흔들린다.
    assert result.transitioned == (_KO,)
    assert store.get_view(_KO).status == "approved"
    sibling = store.get_view(_EN)
    assert sibling.status == "approved"
    assert sibling.approved_at == _AT
    # 동반 전이도 같은 판정자·원인으로 이력에 남는다(감사는 반환이 아니라 이력이 진다).
    companion = [
        r for r in store.view_transitions(42) if r.lang == "en" and r.cause == "approve"
    ]
    assert [(r.from_status, r.to_status, r.actor) for r in companion] == [
        ("validated", "approved", _ACTOR)
    ]
    # 동반 승인된 원어도 승격 큐에 든다 — 스탬프까지 섰으므로 승격 워커가 두 언어를 함께 올린다.
    assert sorted(r.lang for r in store.promotion_queue(42)) == ["en", "ko"]


def test_an_already_approved_source_is_a_no_op_not_an_error() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated"))
    store.put_view(source_sibling(view_row()))  # 기본 approved — 이미 승인된 원어.

    result = store.promote_views([_KO.as_dict()], "approved", _ACTOR, at=_AT)

    assert result.transitioned == (_KO,)
    # no-op — 원어 행의 승인 이력이 이번 호출로 다시 적히지 않는다.
    assert [r for r in store.view_transitions(42) if r.lang == "en" and r.cause == "approve"] == []


def test_a_quarantined_source_blocks_the_translation_approval_with_a_reason() -> None:
    # 규칙 ③ — 원어가 미승인인 번역이 게시되는 통로를 닫는다. 해지 후 재승인이 자연 작동한다.
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated"))
    store.put_view(view_row(lang="en", status="validated", signal_forward_bleed=True))

    with pytest.raises(enums.ContractEnumError, match="동반 승인 불가"):
        store.promote_views([_KO.as_dict()], "approved", _ACTOR, at=_AT)

    # 전량 롤백 — KO도 승인되지 않았고 이력에도 흔적이 없다.
    assert store.get_view(_KO).status == "validated"
    assert [r for r in store.view_transitions(42) if r.cause == "approve"] == []


def test_a_missing_source_row_also_blocks_the_translation_approval() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated"))  # EN 형제 없음 — 비정상 상태(원어 없는 번역).

    with pytest.raises(enums.ContractEnumError, match="동반 승인 불가"):
        store.promote_views([_KO.as_dict()], "approved", _ACTOR, at=_AT)

    assert store.get_view(_KO).status == "validated"


def test_a_blocked_approval_restores_the_inherited_approval_stamp() -> None:
    """거부 롤백은 승인 스탬프를 전이 전 값으로 **복원**한다 — 재물질화가 직전 판에서 승계해 온
    승인 이력(approved_at)을 거부 한 번이 지우면 SQL 롤백과 관측이 갈린다."""
    earlier = datetime(2026, 8, 20, 9, 0, 0, tzinfo=UTC)
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated", approved_at=earlier))  # 직전 판 승계 승인 이력

    with pytest.raises(enums.ContractEnumError, match="동반 승인 불가"):
        store.promote_views([_KO.as_dict()], "approved", _ACTOR, at=_AT)

    row = store.get_view(_KO)
    assert (row.status, row.approved_at) == ("validated", earlier)


def test_approving_the_source_view_alone_leaves_the_translation_untouched() -> None:
    # 규칙 ① — 단방향. EN 승인이 KO를 끌어올리면 사람이 안 본 번역 문장이 승인된다.
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated"))
    store.put_view(source_sibling(view_row(), status="validated"))

    result = store.promote_views([_EN.as_dict()], "approved", _ACTOR, at=_AT)

    assert result.transitioned == (_EN,)
    assert store.get_view(_KO).status == "validated"


def test_a_batch_with_both_languages_transitions_each_exactly_once() -> None:
    # 요청에 직접 든 원어 키는 본 전이가 처리한다 — 동반 전이가 겹치면 원자성 산식이 어긋난다.
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated"))
    store.put_view(source_sibling(view_row(), status="validated"))

    result = store.promote_views([_KO.as_dict(), _EN.as_dict()], "approved", _ACTOR, at=_AT)

    assert set(result.transitioned) == {_KO, _EN}
    approvals = [r for r in store.view_transitions(42) if r.cause == "approve"]
    assert len(approvals) == 2  # 언어당 정확히 한 번


def test_a_failed_batch_rolls_the_companion_transition_back_too() -> None:
    # 규칙 ④ — 전체 원자에 합류한다. 본 전이 실패가 동반 전이만 남기면 부분 승인이다.
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated"))
    store.put_view(source_sibling(view_row(), status="validated"))
    quarantined = view_row(  # 같은 배치의 다른 KO 뷰가 그 사이 검역 — 전량 실패 사유.
        boundary_n=2, status="validated", signal_forward_bleed=True
    )
    store.put_view(quarantined)
    store.put_view(source_sibling(view_row(boundary_n=2), status="validated"))

    result = store.promote_views(
        [_KO.as_dict(), quarantined.key.as_dict()], "approved", _ACTOR, at=_AT
    )

    assert result.transitioned == ()
    assert store.get_view(_EN).status == "validated"  # 동반 전이까지 롤백
    assert [r for r in store.view_transitions(42) if r.cause == "approve"] == []


def test_two_translations_of_one_source_fold_the_companion_into_one_transition() -> None:
    # (작품×N×블록) 중복 접기 — 같은 형제를 두 번 전이 시도하지 않는다.
    store, _ = make_contract_store()
    graph_ko = view_row(block_type="character-graph", status="validated")
    graph_en = source_sibling(view_row(block_type="character-graph"), status="validated")
    store.put_view(view_row(status="validated"))
    store.put_view(source_sibling(view_row(), status="validated"))
    store.put_view(graph_ko)
    store.put_view(graph_en)

    result = store.promote_views(
        [_KO.as_dict(), graph_ko.key.as_dict()], "approved", _ACTOR, at=_AT
    )

    assert set(result.transitioned) == {_KO, graph_ko.key}
    companion = [r for r in store.view_transitions(42) if r.lang == "en" and r.cause == "approve"]
    assert len(companion) == 2  # 블록당 형제 하나씩 — 중복 전이 없음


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


def _pg_insert(store, *, lang: str, status: str, quarantined: bool = False) -> None:
    store.db.execute(
        "INSERT INTO materialized_view (anime_id, boundary_n, lang, block_type, status, payload,"
        " input_hash, gate1_passed, gate2_passed, signal_forward_bleed)"
        " VALUES (42, 1, %s, 'episode-summary', %s, %s::jsonb, %s, true, true, %s)",
        (lang, status, '{"view": {"body": "x"}}', f"h1-{lang}", quarantined),
    )


@pytest.mark.pg
def test_pg_the_sql_function_approves_the_source_alongside_the_translation(pg_store) -> None:
    _pg_insert(pg_store, lang="ko", status="validated")
    _pg_insert(pg_store, lang="en", status="validated")

    result = pg_store.promote_views([_KO.as_dict()], "approved", _ACTOR, at=_AT)

    assert result.transitioned == (_KO,)  # 반환은 요청 키만
    rows = pg_store.db.fetchall(
        "SELECT lang, status, approved_at FROM materialized_view ORDER BY lang"
    )
    assert [(r["lang"], r["status"]) for r in rows] == [("en", "approved"), ("ko", "approved")]
    assert all(r["approved_at"] is not None for r in rows)  # 동반 전이도 같은 스탬프
    ledger = pg_store.db.fetchall(
        "SELECT lang, actor, cause FROM view_status_transition"
        " WHERE to_status = 'approved' ORDER BY lang"
    )
    assert [(r["lang"], r["actor"], r["cause"]) for r in ledger] == [
        ("en", _ACTOR, "approve"),
        ("ko", _ACTOR, "approve"),
    ]
    # 동반 승인된 원어도 승격 큐 표면에 든다(스탬프 필수 술어 충족).
    queue = pg_store.db.fetchall("SELECT lang FROM contract.v_promotion_queue ORDER BY lang")
    assert [r["lang"] for r in queue] == ["en", "ko"]


@pytest.mark.pg
def test_pg_a_blocked_source_rejects_the_whole_call_and_rolls_everything_back(pg_store) -> None:
    _pg_insert(pg_store, lang="ko", status="validated")
    _pg_insert(pg_store, lang="en", status="validated", quarantined=True)  # 원어 검역 중

    # 거부 형태는 두 어댑터가 같다(SQL RAISE를 어댑터가 인메모리와 같은 예외로 번역).
    with pytest.raises(enums.ContractEnumError, match="동반 승인 불가"):
        pg_store.promote_views([_KO.as_dict()], "approved", _ACTOR, at=_AT)

    rows = pg_store.db.fetchall("SELECT lang, status FROM materialized_view ORDER BY lang")
    # 함수 실패가 본 전이·동반 전이를 전부 롤백한다 — 부분 승인 0.
    assert [(r["lang"], r["status"]) for r in rows] == [("en", "validated"), ("ko", "validated")]
    assert pg_store.db.fetchone(
        "SELECT count(*) AS n FROM view_status_transition WHERE to_status = 'approved'"
    )["n"] == 0


@pytest.mark.pg
def test_pg_a_missing_source_row_blocks_the_translation_approval(pg_store) -> None:
    psycopg = pytest.importorskip("psycopg")
    _pg_insert(pg_store, lang="ko", status="validated")

    with pytest.raises(enums.ContractEnumError, match="동반 승인 불가"):
        pg_store.promote_views([_KO.as_dict()], "approved", _ACTOR, at=_AT)

    row = pg_store.db.fetchone("SELECT status FROM materialized_view WHERE lang = 'ko'")
    assert row["status"] == "validated"

    # 어드민 서버는 어댑터 없이 함수를 직접 부른다 — SQL 층 거부는 psycopg 예외 그대로다.
    with pytest.raises(psycopg.errors.RaiseException, match="동반 승인 불가"):
        pg_store.db.fetchall(
            "SELECT * FROM contract.promote_views(%s::jsonb, 'approved', %s, NULL)",
            ('[{"anime_id":42,"boundary_n":1,"lang":"ko","block_type":"episode-summary"}]', _ACTOR),
        )


@pytest.mark.pg
def test_pg_the_duplicate_key_recheck_still_yields_empty_without_companion_leftovers(pg_store) -> None:
    # 0112의 전체 원자 재검(중복 4튜플 → 빈 배열)이 개정 후에도 유지되고, 서브트랜잭션 롤백이
    # 동반 전이를 함께 지운다.
    _pg_insert(pg_store, lang="ko", status="validated")
    _pg_insert(pg_store, lang="en", status="validated")

    result = pg_store.promote_views(
        [_KO.as_dict(), _KO.as_dict()], "approved", _ACTOR, at=_AT
    )

    assert result.transitioned == ()
    rows = pg_store.db.fetchall("SELECT lang, status FROM materialized_view ORDER BY lang")
    assert [(r["lang"], r["status"]) for r in rows] == [("en", "validated"), ("ko", "validated")]


def test_the_companion_guard_locks_the_source_rows_before_checking() -> None:
    """가드 SELECT와 커밋 사이의 창을 닫는 선잠금이 DDL에 실재한다 — 잠금 없이 가드만 있으면
    형제가 이미 승인 계열인 정상 경로(동반 UPDATE 0행)에서 형제 행에 아무 잠금도 걸리지 않아,
    그 창에 끼어든 형제 강등·포인터 전진이 「KO approved · EN 미승인」을 커밋시킨다."""
    ddl = (
        pathlib.Path(__file__).resolve().parents[2]
        / "migrations"
        / "0156_publish_promote_views_companion_approval.sql"
    ).read_text(encoding="utf-8")
    approved_branch = ddl[ddl.index("IF target_status = 'approved'") :]
    lock_at = approved_branch.index("FOR UPDATE OF sib, sap")
    # 잠금이 동반 UPDATE·가드보다 앞이다(순서가 뒤면 잠금 전 관측이 그대로 창이 된다).
    assert lock_at < approved_branch.index("SET status = 'approved'")
    assert lock_at < approved_branch.index("blocked_labels")
