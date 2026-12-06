"""검수 단계의 판 선택 — 비교는 되는데 고를 수 없던 구간의 폐색.

재생성이 판을 쌓으면(판 축) 검수자 앞에는 같은 뷰의 산출이 여럿 놓인다. 판 목록 뷰가 본문까지
내주어 비교는 되는데, 계약 표면은 전부 활성 판만 내므로 검수 화면에 뜨는 것은 언제나 마지막에
얹힌 판이었다 — 어드민이 「직전 판이 낫다」고 판단해도 그 판을 승인 대상으로 세울 수단이 0이다.

되돌리기로는 안 되는 이유가 이 스위트의 절반이다. 그쪽은 「예전에 나가던 게시본으로 급히 복귀」라
착지가 즉시 `published`이고 대상이 게시를 거친 판으로 좁다. 재생성 직후의 새 판들은 전부 나간 적이
없으므로 그 자격 아래에서는 고를 판이 하나도 없고, 반대로 즉시 게시 의미론을 빌리면 검수 조작이
승인 절차를 건너뛴 게시가 된다.

그래서 선택은 **포인터만 옮긴다**: 어느 판의 상태도 만들지 않고, 고른 판이 들고 있던 검수 상태가
그대로 그 뷰의 상태가 된다. 대신 게시 중인 뷰에서는 거부한다 — 게시 상한·승격 큐가 활성 판만 세므로
포인터를 떼는 순간 사용자에게 열려 있던 회차가 검수 화면의 비교 조작 하나로 닫힌다.
"""

from __future__ import annotations

import os
import pathlib
from datetime import UTC, datetime

import pytest
from contracts import enums
from contracts.store import ViewKey
from pipeline.store_pg_base import json_value

from tests.support.publish_fixtures import make_contract_store, source_sibling, view_row

_AT = datetime(2026, 8, 4, 12, 0, 0, tzinfo=UTC)
_LATER = datetime(2026, 8, 4, 18, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_OTHER_ACTOR = "박검수"
_KEY = ViewKey(42, 1, "ko", "episode-summary")


def _two_versions(*, first_status: str = "validated", second_status: str = "draft"):
    """나간 적 없는 판 둘 — 검수 단계에서 비교 대상이 되는 최소 상태(활성은 판 2)."""
    store, _ = make_contract_store()
    store.put_view(view_row(status=first_status), at=_AT)
    store.append_view_version(
        view_row(status=second_status, input_hash="hash-v2"), at=_LATER
    )
    return store


def _published_then_rematerialized():
    """판 1이 나간 뒤 재생성이 판 2를 얹은 상태(활성 = 판 2 draft, 게시 이력은 승계)."""
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated"), at=_AT)
    # 원어(EN) 형제 — ko 승인의 동반 가드가 원어 승인 계열을 요구한다.
    store.put_view(source_sibling(view_row()), at=_AT)
    store.promote_views([_KEY.as_dict()], "approved", _ACTOR, at=_AT)
    store.promote_views([_KEY.as_dict()], "published", _ACTOR, at=_AT)
    previous = store.get_view(_KEY)
    store.append_view_version(
        view_row(
            status="draft",
            input_hash="hash-v2",
            published_at=previous.published_at,
            approved_at=previous.approved_at,
        ),
        at=_LATER,
    )
    return store


# ── ① 선택 = 포인터 이동 · 검수 표면이 따라온다 ────────────────────────
def test_selecting_a_version_makes_it_the_active_one() -> None:
    store = _two_versions()

    assert store.select_view_version(_KEY.as_dict(), 1, "판 2 본문 누락", actor_name=_ACTOR, at=_LATER)

    versions = {v.version: v for v in store.view_versions(42)}
    assert (versions[1].is_active, versions[2].is_active) == (True, False)
    assert store.get_view(_KEY).input_hash == "hash-v1"


def test_the_review_queue_follows_the_selected_version() -> None:
    store = _two_versions()
    store.select_view_version(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)

    # 검수 큐는 여전히 뷰당 한 행이고, 그 행이 고른 판이다 — 안 따라오면 어드민은 고른 판이 아니라
    # 마지막에 얹힌 판을 계속 검수하게 된다.
    rows = store.review_queue(42)
    assert [(r.version, r.status) for r in rows] == [(1, "validated")]


def test_selecting_does_not_discard_the_version_it_moved_off() -> None:
    store = _two_versions()
    store.select_view_version(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)

    # 선택은 포인터 이동이지 파기가 아니다 — 판단이 바뀌면 다시 그 판으로 갈 수 있어야 한다.
    versions = {v.version: v for v in store.view_versions(42)}
    assert (versions[2].is_active, versions[2].input_hash) == (False, "hash-v2")


def test_selection_moves_forward_and_back_as_many_times_as_the_review_needs() -> None:
    store = _two_versions()

    store.select_view_version(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)
    store.select_view_version(_KEY.as_dict(), 2, actor_name=_ACTOR, at=_LATER)
    store.select_view_version(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)

    # 되돌리기와 달리 방향 제약이 없다(비교가 목적이라 왕복이 정상 사용이다).
    assert [v.version for v in store.view_versions(42) if v.is_active] == [1]


def test_selecting_the_version_that_is_already_active_is_refused_rather_than_ignored() -> None:
    store = _two_versions()

    # 멱등이 아니다 — 바뀌는 것이 없는 호출을 성공으로 돌려주면 화면은 「골랐다」고 말하는데
    # 실제로는 아무 판단도 반영되지 않은 상태가 구분되지 않는다.
    with pytest.raises(enums.ContractEnumError, match="이미 활성인 판"):
        store.select_view_version(_KEY.as_dict(), 2, actor_name=_ACTOR, at=_LATER)


# ── ② 상태 의미론 — 게시 상태를 만들지 않는다 ──────────────────────────
def test_the_selected_version_keeps_the_review_status_it_already_had() -> None:
    store = _two_versions(first_status="validated", second_status="draft")

    store.select_view_version(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)

    versions = {v.version: v for v in store.view_versions(42)}
    # 되돌리기였다면 여기서 published가 됐다 — 선택은 상태를 만들지 않는다.
    assert (versions[1].status, versions[2].status) == ("validated", "draft")
    assert store.max_published_boundary(42) is None


def test_selecting_a_draft_over_an_approved_version_returns_the_view_to_review() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row(status="draft"), at=_AT)
    store.append_view_version(view_row(status="validated", input_hash="hash-v2"), at=_LATER)
    store.put_view(source_sibling(view_row()), at=_AT)
    store.promote_views([_KEY.as_dict()], "approved", _ACTOR, at=_LATER)

    store.select_view_version(_KEY.as_dict(), 1, actor_name=_OTHER_ACTOR, at=_LATER)

    # 승인은 판정한 **산출**에 붙은 사실이라 판을 따라간다 — 승인 안 된 판을 고르면 그 뷰는 자연히
    # 승인 전으로 돌아간다(그 사실이 검수 큐에 그대로 뜬다).
    rows = [r for r in store.review_queue(42) if r.lang == "ko"]
    assert [(r.version, r.status) for r in rows] == [(1, "draft")]
    assert store.promotion_queue(42) == []


def test_selecting_an_approved_version_puts_that_version_back_in_the_promotion_queue() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated"), at=_AT)
    store.put_view(source_sibling(view_row()), at=_AT)
    store.promote_views([_KEY.as_dict()], "approved", _ACTOR, at=_AT)
    store.append_view_version(view_row(status="draft", input_hash="hash-v2"), at=_LATER)
    assert store.promotion_queue(42) == []

    store.select_view_version(_KEY.as_dict(), 1, actor_name=_OTHER_ACTOR, at=_LATER)

    # 승인 우회가 아니다 — 나가는 것은 사람이 승인한 바로 그 산출이다. 승격 큐가 활성 판을 안 보면
    # 반대로 어드민이 고르지 않은 판이 계속 승격 대상으로 남는다.
    assert [r.input_hash for r in store.promotion_queue(42)] == ["hash-v1"]


# ── ③ 게시 중인 뷰 · 억제 중인 뷰는 이 통로를 쓰지 않는다 ──────────────
def test_selection_is_refused_while_the_active_version_is_published() -> None:
    store = _published_then_rematerialized()
    store.select_view_version(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)

    # 판 1은 나가 있는 게시본이다. 여기서 포인터를 떼면 게시 상한이 그 자리에서 내려가 사용자에게
    # 열려 있던 회차가 검수 화면의 조작 하나로 닫힌다 — 그 판단은 되돌리기·내림 경로 몫이다.
    with pytest.raises(enums.ContractEnumError, match="게시 중인 뷰"):
        store.select_view_version(_KEY.as_dict(), 2, actor_name=_ACTOR, at=_LATER)


def test_the_published_view_keeps_serving_the_boundary_after_the_refusal() -> None:
    store = _published_then_rematerialized()
    store.select_view_version(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)

    with pytest.raises(enums.ContractEnumError):
        store.select_view_version(_KEY.as_dict(), 2, actor_name=_ACTOR, at=_LATER)

    assert store.max_published_boundary(42) == 1


def test_selection_is_refused_while_the_view_is_suppressed() -> None:
    store = _published_then_rematerialized()
    store.promote_views([_KEY.as_dict()], "hidden", _ACTOR, "스포일러", at=_LATER)

    # 억제는 「지금 나가면 안 된다」는 명시 판정이다 — 그 아래에서 활성 판을 갈아 끼우면 해제
    # 시점에 무엇이 나갈지가 어드민 모르게 달라진다.
    with pytest.raises(enums.ContractEnumError, match="억제 중인 뷰"):
        store.select_view_version(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)


# ── ④ 이력 — 상태 델타가 0인 사건이 남는다 ────────────────────────────
def test_the_selection_is_recorded_with_its_own_cause_even_though_no_status_changed() -> None:
    store = _two_versions()

    store.select_view_version(_KEY.as_dict(), 1, "판 2 인명 오역", actor_name=_OTHER_ACTOR, at=_LATER)

    last = store.view_transitions(42)[-1]
    assert (last.version, last.from_status, last.to_status) == (1, "validated", "validated")
    assert (last.actor, last.cause, last.reason) == (_OTHER_ACTOR, "select", "판 2 인명 오역")


def test_the_selection_cause_is_told_apart_from_the_rollback() -> None:
    store = _published_then_rematerialized()
    store.select_view_version(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)

    causes = [r.cause for r in store.view_transitions(42)]
    # 두 사건은 같은 포인터를 옮기지만 하나는 게시를 만들고 하나는 만들지 않는다 — 한 코드로
    # 뭉개면 감사가 「이 판은 나갔던 판인가」를 이력에서 물을 수 없다.
    assert "rollback" not in causes
    assert causes[-1] == "select"
    assert set(causes) <= set(enums.VIEW_TRANSITION_CAUSES)


# ── ⑤ 거부 갈래 — 형태·대상 ───────────────────────────────────────────
def test_selection_is_refused_for_a_view_that_was_never_materialized() -> None:
    store, _ = make_contract_store()

    with pytest.raises(enums.ContractEnumError, match="판을 고를 뷰가 없다"):
        store.select_view_version(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)


def test_selection_is_refused_for_a_version_number_that_does_not_exist() -> None:
    store = _two_versions()

    with pytest.raises(enums.ContractEnumError, match="그런 판이 없다"):
        store.select_view_version(_KEY.as_dict(), 9, actor_name=_ACTOR, at=_LATER)


@pytest.mark.parametrize("actor", [None, "", "   ", 7], ids=["none", "empty", "blank", "numeric"])
def test_selection_is_refused_without_a_readable_actor_name(actor: object) -> None:
    store = _two_versions()

    with pytest.raises(enums.ContractEnumError):
        store.select_view_version(_KEY.as_dict(), 1, actor_name=actor, at=_LATER)


@pytest.mark.parametrize("version", [0, -1, "1"], ids=["zero", "negative", "text"])
def test_selection_is_refused_for_a_version_number_that_is_not_a_positive_integer(
    version: object,
) -> None:
    store = _two_versions()

    with pytest.raises(enums.ContractEnumError, match="1 이상의 정수"):
        store.select_view_version(_KEY.as_dict(), version, actor_name=_ACTOR, at=_LATER)


@pytest.mark.parametrize(
    "bad_key",
    [
        {"anime_id": 42, "boundary_n": 1, "lang": "ko"},
        {"anime_id": 42, "boundary_n": 1, "lang": "jp", "block_type": "episode-summary"},
        {"anime_id": 42, "boundary_n": 1, "lang": "ko", "block_type": "no-such-block"},
    ],
    ids=["missing-key", "bad-lang", "bad-block"],
)
def test_selection_is_refused_for_a_malformed_view_key(bad_key: dict[str, object]) -> None:
    store = _two_versions()

    with pytest.raises(enums.ContractEnumError):
        store.select_view_version(bad_key, 1, actor_name=_ACTOR, at=_LATER)


# ── ⑥ DDL 정적 — 어휘 확장과 포착 조건이 실제 파일에 있다 ──────────────
_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_DDL = (_MIGRATIONS / "0122_publish_contract_view_selection.sql").read_text(encoding="utf-8")


def test_the_write_contract_is_security_definer_with_a_pinned_search_path() -> None:
    # 어드민 서버에는 raw 테이블 권한이 없다 — DEFINER가 아니면 이 함수는 부를 수 있어도 못 돈다.
    attr_block = "LANGUAGE plpgsql\nSECURITY DEFINER\nSET search_path = public, contract, pg_temp"
    assert "CREATE OR REPLACE FUNCTION contract.select_view_version(" in _DDL
    assert _DDL.count(attr_block) == 1
    assert "GRANT EXECUTE ON FUNCTION" in _DDL
    assert "contract.select_view_version(JSONB, INT, TEXT, TEXT) TO yris_admin_api" in _DDL


def test_the_cause_vocabulary_gains_select_without_dropping_the_existing_ones() -> None:
    # 제약 교체는 전량 재선언이라 하나만 빠져도 그 원인의 전이가 이후 전부 거부된다.
    for cause in enums.VIEW_TRANSITION_CAUSES:
        assert f"'{cause}'" in _DDL


def test_the_capture_trigger_records_the_pointer_move_that_leaves_no_status_delta() -> None:
    # 선택은 어느 행의 상태도 바꾸지 않는다 — 포착 조건이 되돌리기 하나만 예외로 두면 이 사건이
    # 통째로 이력에서 사라진다(이 단정이 없으면 트리거 전문 교체가 조용히 되돌아가도 안 잡힌다).
    assert "CREATE OR REPLACE FUNCTION materialized_view_record_transition()" in _DDL
    assert "declared_cause IN ('rollback', 'select')" in _DDL


def test_the_function_refuses_a_published_or_suppressed_view_at_the_sql_layer() -> None:
    # 판정의 권위는 SQL이다(어드민 서버는 어댑터를 거치지 않고 이 함수를 직접 부른다).
    assert "게시 중인 뷰는 판을 고를 수 없다" in _DDL
    assert "억제 중인 뷰는 판을 고를 수 없다" in _DDL
    assert "이미 활성인 판은 고를 수 없다" in _DDL
    assert "판을 고를 뷰가 없다" in _DDL
    assert "그런 판이 없다" in _DDL


def test_the_function_never_writes_a_published_status() -> None:
    # 되돌리기와 갈라 두는 이유가 여기다 — 이 통로가 상태를 만들면 검수 조작이 게시 경로가 된다.
    assert "SET status = 'published'" not in _DDL
    assert "SET status = mv.status" in _DDL


# ── `-m pg` 라이브 왕복(DSN 미설정 시 skip) ────────────────────────────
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


@pytest.mark.pg
def test_pg_selection_moves_the_pointer_without_touching_any_status(pg_store) -> None:
    _pg_insert_view(pg_store, input_hash="h1", status="validated")
    _pg_insert_view(pg_store, input_hash="h2")

    assert pg_store.select_view_version(_KEY.as_dict(), 1, "판 2 반려", actor_name=_ACTOR, at=_LATER)

    versions = {v.version: v for v in pg_store.view_versions(42)}
    assert (versions[1].is_active, versions[1].status) == (True, "validated")
    assert (versions[2].is_active, versions[2].status) == (False, "draft")
    # 판 축 게시 스탬프도 서지 않는다 — 선택은 게시가 아니다.
    assert versions[1].version_published_at is None
    assert [(r.version, r.status) for r in pg_store.review_queue(42)] == [(1, "validated")]


@pytest.mark.pg
def test_pg_the_selection_lands_in_the_history_with_its_own_cause(pg_store) -> None:
    _pg_insert_view(pg_store, input_hash="h1", status="validated")
    _pg_insert_view(pg_store, input_hash="h2")

    pg_store.select_view_version(_KEY.as_dict(), 1, "판 2 인명 오역", actor_name=_OTHER_ACTOR, at=_LATER)

    last = pg_store.view_transitions(42)[-1]
    assert (last.version, last.from_status, last.to_status) == (1, "validated", "validated")
    assert (last.actor, last.cause, last.reason) == (_OTHER_ACTOR, "select", "판 2 인명 오역")


@pytest.mark.pg
def test_pg_the_promotion_queue_follows_the_selected_version(pg_store) -> None:
    _pg_insert_view(pg_store, input_hash="h1", status="validated")
    _pg_insert_source_sibling(pg_store)
    pg_store.promote_views([_KEY.as_dict()], "approved", _ACTOR, at=_AT)
    _pg_insert_view(pg_store, input_hash="h2")
    assert pg_store.promotion_queue(42) == []

    pg_store.select_view_version(_KEY.as_dict(), 1, actor_name=_OTHER_ACTOR, at=_LATER)

    assert [r.input_hash for r in pg_store.promotion_queue(42)] == ["h1"]
    # 게시본은 아직 없다 — 승격 워커가 집어 올릴 대상이 됐을 뿐이다.
    assert pg_store.max_published_boundary(42) is None


@pytest.mark.pg
def test_pg_selection_is_refused_while_the_active_version_is_published(pg_store) -> None:
    _pg_insert_view(pg_store, input_hash="h1", status="validated")
    _pg_insert_source_sibling(pg_store)
    pg_store.promote_views([_KEY.as_dict()], "approved", _ACTOR, at=_AT)
    pg_store.promote_views([_KEY.as_dict()], "published", _ACTOR, at=_AT)
    _pg_insert_view(pg_store, input_hash="h2")
    pg_store.select_view_version(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)

    with pytest.raises(enums.ContractEnumError, match="게시 중인 뷰"):
        pg_store.select_view_version(_KEY.as_dict(), 2, actor_name=_ACTOR, at=_LATER)
    assert pg_store.max_published_boundary(42) == 1


@pytest.mark.pg
def test_pg_the_sql_guard_refuses_an_ineligible_selection_on_its_own(pg_store) -> None:
    # 어드민 서버는 이 함수를 직접 부른다 — 어댑터 선행 조회를 우회해도 같은 갈래로 막혀야 한다.
    psycopg = pytest.importorskip("psycopg")
    _pg_insert_view(pg_store, input_hash="h1", status="validated")
    _pg_insert_source_sibling(pg_store)
    pg_store.promote_views([_KEY.as_dict()], "approved", _ACTOR, at=_AT)
    pg_store.promote_views([_KEY.as_dict()], "published", _ACTOR, at=_AT)
    _pg_insert_view(pg_store, input_hash="h2")
    pg_store.select_view_version(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)

    for sql, args, message in (
        ("SELECT contract.select_view_version(%s, 2, %s, NULL) AS ok",
         (json_value(_KEY.as_dict()), _ACTOR), "게시 중인 뷰"),
        ("SELECT contract.select_view_version(%s, 1, NULL, NULL) AS ok",
         (json_value(_KEY.as_dict()),), "행위자 이름은 필수다"),
    ):
        with pytest.raises(psycopg.errors.RaiseException, match=message):
            pg_store.db.fetchone(sql, args)


@pytest.mark.pg
def test_pg_selection_is_refused_while_the_view_is_suppressed(pg_store) -> None:
    _pg_insert_view(pg_store, input_hash="h1", status="validated")
    _pg_insert_source_sibling(pg_store)
    pg_store.promote_views([_KEY.as_dict()], "approved", _ACTOR, at=_AT)
    pg_store.promote_views([_KEY.as_dict()], "published", _ACTOR, at=_AT)
    pg_store.promote_views([_KEY.as_dict()], "hidden", _ACTOR, "스포일러", at=_AT)
    # 억제된 뒤 재생성이 새 판을 얹는다 — 활성 판은 draft라 게시 중 갈래가 아니고, 막는 것은 억제다.
    _pg_insert_view(pg_store, input_hash="h2")

    with pytest.raises(enums.ContractEnumError, match="억제 중인 뷰"):
        pg_store.select_view_version(_KEY.as_dict(), 1, actor_name=_ACTOR, at=_LATER)


@pytest.mark.pg
def test_pg_the_cause_check_constraint_admits_the_selection(pg_store) -> None:
    # TEXT + CHECK 관행 — SQL 어휘와 `contracts.enums`가 갈리면 한쪽만 아는 원인이 생긴다.
    definition = pg_store.db.fetchone(
        "SELECT pg_get_constraintdef(oid) AS def FROM pg_constraint"
        " WHERE conname = 'view_status_transition_cause_ck'"
    )["def"]
    for cause in enums.VIEW_TRANSITION_CAUSES:
        assert f"'{cause}'" in definition
