"""뷰 상태 전이 이력 — 파이프라인 자동 전이가 어디에도 남지 않던 구간의 폐색.

어드민 활동 기록(`v_admin_activity`)의 모수는 사람이 적재한 명령뿐이라, 게이트 통과 승격·재물질화
강등·승계처럼 **명령 없이 일어나는 전이**는 화면에서 통째로 빈 자리였다. 뷰 행은 마지막 결과만
말하므로 「언제 왜 이 상태가 됐나」를 물을 자리도 없었다.

여기 테스트가 보는 것은 세 가지다. ① 상태를 옮기는 경로가 **빠짐없이** 이력을 남긴다 — 신설·clean
전이·승인·게시·내림·반려·검역 해제·승계·되돌리기. ② 「누가 왜」가 정확하다 — 같은 착지 상태가 서로
다른 사건에서 오므로(clean 전이 ↔ 검역 해제, 게시 마킹 ↔ 되돌리기) 원인 코드가 그것을 가른다.
③ 이력은 추가 전용이다 — 롤백된 승인은 아예 남지 않고, 남은 행은 고쳐 쓸 수 없다.
"""

from __future__ import annotations

import os
import pathlib
from datetime import UTC, datetime

import pytest
from contracts import enums
from contracts.store import ViewKey
from contracts.succession import ChangeCause, SuccessionInput

from tests.support.publish_fixtures import make_contract_store, source_sibling, view_row

_AT = datetime(2026, 8, 4, 12, 0, 0, tzinfo=UTC)
_LATER = datetime(2026, 8, 4, 18, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_OTHER_ACTOR = "박검수"
_KEY = ViewKey(42, 1, "ko", "episode-summary")


def _steps(store, anime_id: int = 42) -> list[tuple[int, str | None, str, str, str]]:
    """이력을 (판, 전 상태, 후 상태, 행위자, 원인)의 나열로 — 단정이 읽는 축 그대로."""
    return [
        (r.version, r.from_status, r.to_status, r.actor, r.cause)
        for r in store.view_transitions(anime_id)
    ]


def _store_with_published_first_version():
    """판 1이 승인·게시를 거친 뷰 하나(이력 5행 — EN 신설·ko 신설·EN 동반 승인·ko 승인·게시).

    원어(EN) 형제는 ko 승인의 동반 가드가 요구한다. validated로 세워 실제 경로 그대로 동반
    전이가 승인시키게 한다 — 승인 계열을 직접 심으면 「파이프라인이 approved 행을 신설했다」는
    실재 불가 사건이 이력 기대값에 박힌다(물질화는 draft·validated까지만 내려놓는다).
    """
    store, _ = make_contract_store()
    store.put_view(source_sibling(view_row(), status="validated"), at=_AT)
    store.put_view(view_row(status="validated"), at=_AT)
    store.promote_views([_KEY.as_dict()], "approved", _ACTOR, at=_AT)
    store.promote_views([_KEY.as_dict()], "published", _ACTOR, at=_AT)
    return store


def _rematerialized(store, *, input_hash: str = "hash-v2", status: str = "draft"):
    """재물질화가 새 판을 얹은 상태 — 게시 이력은 승계하고 판 축 스탬프는 승계하지 않는다."""
    previous = store.get_view(_KEY)
    return store.append_view_version(
        view_row(
            status=status,
            input_hash=input_hash,
            published_at=previous.published_at,
            approved_at=previous.approved_at,
        ),
        at=_LATER,
    )


# ── ① 신설 레인 — 첫 산출과 재물질화는 다른 사건이다 ──────────────────
def test_a_first_view_is_recorded_as_a_materialize_out_of_no_prior_status() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row(status="draft"), at=_AT)

    # 전 상태는 None이다 — 그 판의 첫 상태에는 전 상태가 없다(직전 판의 상태를 적으면 판이 다른
    # 두 사실이 한 행에 섞인다).
    assert _steps(store) == [(1, None, "draft", "pipeline", "materialize")]


def test_rematerialization_is_recorded_on_the_new_version_not_the_old_one() -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)

    assert _steps(store)[-1] == (2, None, "draft", "pipeline", "rematerialize")


def test_a_raw_status_swap_that_declares_no_cause_is_recorded_as_unattributed() -> None:
    # 원인 미신고는 위장이 아니라 드러냄이다: 신고 없는 전이가 실재한다는 사실 자체가 배선 공백의
    # 신호이고, 빈 값으로 두면 그 공백이 화면에서 「원인 없음」과 구분되지 않는다.
    store, _ = make_contract_store()
    store.put_view(view_row(status="draft"), at=_AT)
    store.put_view(view_row(status="validated"), at=_LATER)

    assert _steps(store)[-1] == (1, "draft", "validated", "pipeline", "unattributed")


# ── ② 파이프라인 자동 전이 — 명령 장부에 남지 않는 축 ─────────────────
def test_the_clean_transition_is_attributed_to_the_pipeline() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row(status="draft"), at=_AT)

    assert store.validate_view(_KEY.as_dict(), at=_LATER)

    assert _steps(store)[-1] == (1, "draft", "validated", "pipeline", "validate")


def test_a_quarantine_release_is_told_apart_from_the_clean_transition() -> None:
    # 착지 상태가 같다(draft→validated) — 원인이 갈라야 「사람이 풀었다」가 이력에 남는다.
    store, _ = make_contract_store()
    store.put_view(view_row(status="draft", signal_forward_bleed=True), at=_AT)

    store.promote_views([_KEY.as_dict()], "validated", _OTHER_ACTOR, "오탐", at=_LATER)

    released = store.view_transitions(42)[-1]
    assert (released.from_status, released.to_status) == ("draft", "validated")
    assert (released.actor, released.cause, released.reason) == (
        _OTHER_ACTOR,
        "quarantine_release",
        "오탐",
    )


def test_succession_records_the_status_the_judgement_applied() -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)

    store.apply_succession(
        _KEY.as_dict(),
        SuccessionInput(
            prior_status="published",
            change_causes=(ChangeCause.from_kind("corrected"),),
            new_signals=frozenset(),
            is_full_reprocess=False,
        ),
        at=_LATER,
    )

    # 자동 승계는 사람 승인 없이 게시 승격 대상이 되는 전이라, 이력에 남지 않으면 어드민은 그 뷰가
    # 언제 왜 승인 상태가 됐는지 물을 자리가 없다(명령이 없으므로 활동 기록에도 안 뜬다).
    assert _steps(store)[-1] == (2, "draft", "approved", "pipeline", "succession")


def test_a_succession_that_changes_nothing_records_no_transition() -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)
    before = len(store.view_transitions(42))

    store.apply_succession(
        _KEY.as_dict(),
        SuccessionInput(
            prior_status="published",
            change_causes=(ChangeCause.from_kind("corrected"),),
            new_signals=frozenset({"signal_harness"}),  # 강등 — 이미 draft다
            is_full_reprocess=False,
        ),
        at=_LATER,
    )

    assert len(store.view_transitions(42)) == before  # 상태가 그대로면 볼 것이 없다.


# ── ③ 어드민 판정 — 판정자 이름이 그 행에 남는다 ──────────────────────
def test_batch_approval_records_the_admin_who_approved_each_view() -> None:
    store, _ = make_contract_store()
    other = ViewKey(42, 2, "ko", "episode-summary")
    store.put_view(view_row(status="validated"), at=_AT)
    store.put_view(view_row(boundary_n=2, status="validated"), at=_AT)
    store.put_view(source_sibling(view_row(), status="validated"), at=_AT)
    store.put_view(source_sibling(view_row(boundary_n=2), status="validated"), at=_AT)

    store.promote_views([_KEY.as_dict(), other.as_dict()], "approved", _ACTOR, at=_LATER)

    # 동반 전이(원어 형제)까지 같은 판정자 이름이 남는다 — 동반분이 먼저 적힌다(전이 순서).
    approvals = [r for r in store.view_transitions(42) if r.cause == "approve"]
    assert [(r.boundary_n, r.lang, r.from_status, r.to_status, r.actor) for r in approvals] == [
        (1, "en", "validated", "approved", _ACTOR),
        (2, "en", "validated", "approved", _ACTOR),
        (1, "ko", "validated", "approved", _ACTOR),
        (2, "ko", "validated", "approved", _ACTOR),
    ]


def test_a_rolled_back_batch_approval_leaves_no_trace_in_the_history() -> None:
    # 전체 원자 실패(중복 4튜플)는 아무것도 승인하지 않는다 — 일어나지 않은 일이 이력에 남으면
    # 감사가 「승인됐다가 사라진 뷰」를 보게 된다.
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated"), at=_AT)
    before = _steps(store)

    result = store.promote_views(
        [_KEY.as_dict(), _KEY.as_dict()], "approved", _ACTOR, at=_LATER
    )

    assert result.transitioned == ()
    assert _steps(store) == before


def test_publishing_and_soft_hiding_record_their_own_causes_and_reason() -> None:
    store = _store_with_published_first_version()

    store.promote_views([_KEY.as_dict()], "hidden", _ACTOR, "스포일러", at=_LATER)

    assert _steps(store) == [
        (1, None, "validated", "pipeline", "materialize"),  # 원어(EN) 형제 신설
        (1, None, "validated", "pipeline", "materialize"),  # ko 신설
        (1, "validated", "approved", _ACTOR, "approve"),  # 원어 동반 승인(같은 판정자·원인)
        (1, "validated", "approved", _ACTOR, "approve"),  # ko 승인
        (1, "approved", "published", _ACTOR, "publish"),
        (1, "published", "hidden", _ACTOR, "hide"),
    ]
    assert store.view_transitions(42)[-1].reason == "스포일러"


def test_a_rejection_records_the_demotion_by_the_admin_who_rejected_it() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated"), at=_AT)

    store.reject_views(
        [_KEY.as_dict()], "retranslate", _ACTOR, target_key=_KEY.as_dict(), reason="오역", at=_LATER
    )

    assert _steps(store)[-1] == (1, "validated", "draft", _ACTOR, "demote")


def test_rollback_is_recorded_even_though_the_target_version_stays_published() -> None:
    store = _store_with_published_first_version()
    _rematerialized(store)

    store.rollback_view(_KEY.as_dict(), 1, "본문 누락", actor_name=_OTHER_ACTOR, at=_LATER)

    # 상태 델타가 0이다(판 1은 이미 published였다) — 사건은 상태가 아니라 「지금 나가는 것이 이
    # 판으로 바뀌었다」는 사실이라, 델타만 보면 되돌리기가 통째로 이력에서 빠진다.
    last = store.view_transitions(42)[-1]
    assert (last.version, last.from_status, last.to_status) == (1, "published", "published")
    assert (last.actor, last.cause, last.reason) == (_OTHER_ACTOR, "rollback", "본문 누락")


# ── ④ 이력의 형태 — 모수·순서·어휘 ────────────────────────────────────
def test_the_history_is_scoped_to_one_anime_and_ordered_by_when_it_happened() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row(status="draft"), at=_AT)
    store.put_view(view_row(anime_id=99, status="draft"), at=_AT)
    store.validate_view(_KEY.as_dict(), at=_LATER)

    assert _steps(store, 42) == [
        (1, None, "draft", "pipeline", "materialize"),
        (1, "draft", "validated", "pipeline", "validate"),
    ]
    assert _steps(store, 99) == [(1, None, "draft", "pipeline", "materialize")]
    ids = [r.transition_id for r in store.view_transitions(42)]
    assert ids == sorted(ids)  # 번호가 순서 축이다(한 트랜잭션의 여러 전이는 시각이 같다).


def test_every_recorded_cause_belongs_to_the_contract_vocabulary() -> None:
    # 어휘 밖 코드는 화면이 해석할 수 없고 SQL CHECK도 거부한다(코드 레이어 검증 병행).
    store = _store_with_published_first_version()
    _rematerialized(store)
    store.rollback_view(_KEY.as_dict(), 1, actor_name=_OTHER_ACTOR, at=_LATER)

    causes = {r.cause for r in store.view_transitions(42)}
    assert causes <= set(enums.VIEW_TRANSITION_CAUSES)
    assert causes == {"materialize", "approve", "publish", "rematerialize", "rollback"}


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


def _pg_insert_view(store, *, input_hash: str, status: str = "draft", quarantined: bool = False) -> None:
    """판 번호를 적지 않는 INSERT — 물질화 쓰기가 표에 닿는 모양 그대로."""
    store.db.execute(
        "INSERT INTO materialized_view (anime_id, boundary_n, lang, block_type, status, payload,"
        " input_hash, gate1_passed, gate2_passed, signal_forward_bleed)"
        " VALUES (42, 1, 'ko', 'episode-summary', %s, %s::jsonb, %s, true, true, %s)",
        (status, '{"view": {"body": "x"}}', input_hash, quarantined),
    )


def _pg_rematerialize(store, *, input_hash: str) -> None:
    """새 판 적재 — 게시 이력 승계·draft 강등까지 물질화 쓰기 경로와 같은 모양으로 둔다."""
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


@pytest.mark.pg
def test_pg_every_step_of_a_views_life_lands_in_the_history_with_its_actor(pg_store) -> None:
    _pg_insert_view(pg_store, input_hash="h1")
    assert pg_store.validate_view(_KEY.as_dict(), at=_AT)
    # 원어(EN) 형제 — ko 승인의 동반 가드(0156)가 요구한다. validated로 세워 동반 전이가 실제
    # 경로 그대로 승인시킨다(물질화는 승인 계열 행을 신설하지 않는다 — 이력 사실성).
    pg_store.db.execute(
        "INSERT INTO materialized_view (anime_id, boundary_n, lang, block_type, status, payload,"
        " input_hash, gate1_passed, gate2_passed)"
        " VALUES (42, 1, 'en', 'episode-summary', 'validated', %s::jsonb, %s, true, true)",
        ('{"view": {"body": "x"}}', "h1-src"),
    )
    pg_store.promote_views([_KEY.as_dict()], "approved", _ACTOR, at=_AT)
    pg_store.promote_views([_KEY.as_dict()], "published", _ACTOR, at=_AT)
    _pg_rematerialize(pg_store, input_hash="h2")
    pg_store.rollback_view(_KEY.as_dict(), 1, "본문 누락", actor_name=_OTHER_ACTOR, at=_LATER)

    assert _steps(pg_store) == [
        (1, None, "draft", "pipeline", "materialize"),
        (1, "draft", "validated", "pipeline", "validate"),
        (1, None, "validated", "pipeline", "materialize"),  # 원어(EN) 형제 신설
        (1, "validated", "approved", _ACTOR, "approve"),  # 원어 동반 승인(같은 판정자·원인)
        (1, "validated", "approved", _ACTOR, "approve"),  # ko 승인
        (1, "approved", "published", _ACTOR, "publish"),
        (2, None, "draft", "pipeline", "rematerialize"),
        # 되돌리기는 상태 델타가 0이어도 사건이다(지금 나가는 판이 바뀐다).
        (1, "published", "published", _OTHER_ACTOR, "rollback"),
    ]
    assert pg_store.view_transitions(42)[-1].reason == "본문 누락"


@pytest.mark.pg
def test_pg_a_status_change_that_declares_no_cause_is_recorded_as_unattributed(pg_store) -> None:
    # 트리거가 중앙에서 잡으므로 계약을 거치지 않은 쓰기도 이력에 남는다 — 이력에 구멍이 나는
    # 대신 「누가 왜인지 모르는 전이가 있다」가 드러난다.
    _pg_insert_view(pg_store, input_hash="h1")
    pg_store.db.execute("UPDATE materialized_view SET status = 'validated' WHERE anime_id = 42")

    assert _steps(pg_store)[-1] == (1, "draft", "validated", "pipeline", "unattributed")


@pytest.mark.pg
def test_pg_the_history_refuses_to_be_rewritten_or_erased(pg_store) -> None:
    psycopg = pytest.importorskip("psycopg")
    _pg_insert_view(pg_store, input_hash="h1")

    for statement in (
        "UPDATE view_status_transition SET actor = '위조' WHERE transition_id > 0",
        "DELETE FROM view_status_transition WHERE transition_id > 0",
    ):
        with pytest.raises(psycopg.errors.RaiseException, match="추가 전용"):
            pg_store.db.execute(statement)


@pytest.mark.pg
def test_pg_a_rolled_back_batch_approval_leaves_no_trace_in_the_history(pg_store) -> None:
    _pg_insert_view(pg_store, input_hash="h1", status="validated")
    before = _steps(pg_store)

    # 중복 4튜플 → 전이 수 재검 불일치 → 서브트랜잭션 롤백. 이력 행도 그 안에 들어 함께 사라진다.
    assert pg_store.promote_views(
        [_KEY.as_dict(), _KEY.as_dict()], "approved", _ACTOR, at=_AT
    ).transitioned == ()
    assert _steps(pg_store) == before


@pytest.mark.pg
def test_pg_the_quarantine_release_and_the_succession_carry_their_own_causes(pg_store) -> None:
    from contracts.succession import SuccessionInput as Inp

    _pg_insert_view(pg_store, input_hash="h1", quarantined=True)
    pg_store.promote_views([_KEY.as_dict()], "validated", _OTHER_ACTOR, "오탐", at=_AT)
    pg_store.apply_succession(
        _KEY.as_dict(),
        Inp(
            prior_status="published",
            change_causes=(ChangeCause.from_kind("corrected"),),
            new_signals=frozenset(),
            is_full_reprocess=False,
        ),
        at=_AT,
    )

    assert _steps(pg_store)[1:] == [
        (1, "draft", "validated", _OTHER_ACTOR, "quarantine_release"),
        (1, "validated", "approved", "pipeline", "succession"),
    ]
    assert pg_store.view_transitions(42)[1].reason == "오탐"


@pytest.mark.pg
def test_pg_the_contract_view_carries_the_whole_ledger_shape(pg_store) -> None:
    _pg_insert_view(pg_store, input_hash="h1")

    row = pg_store.db.fetchone("SELECT * FROM contract.v_view_transition")
    assert set(row) == {
        "transition_id", "anime_id", "boundary_n", "lang", "block_type", "version",
        "from_status", "to_status", "actor", "cause", "reason", "occurred_at",
    }
    assert row["occurred_at"] is not None  # 표의 기본값이 채운다(시각 없는 사건은 없다).


@pytest.mark.pg
def test_pg_the_cause_check_constraint_covers_the_code_vocabulary(pg_store) -> None:
    # TEXT + CHECK 관행 — SQL 어휘와 `contracts.enums`가 갈리면 한쪽만 아는 원인이 생긴다.
    psycopg = pytest.importorskip("psycopg")
    definition = pg_store.db.fetchone(
        "SELECT pg_get_constraintdef(oid) AS def FROM pg_constraint"
        " WHERE conname = 'view_status_transition_cause_ck'"
    )["def"]
    for cause in enums.VIEW_TRANSITION_CAUSES:
        assert f"'{cause}'" in definition
    with pytest.raises(psycopg.errors.CheckViolation):
        pg_store.db.execute(
            "INSERT INTO view_status_transition (anime_id, boundary_n, lang, block_type, version,"
            " to_status, actor, cause) VALUES (42, 1, 'ko', 'episode-summary', 1, 'draft',"
            " 'pipeline', 'no_such_cause')"
        )
