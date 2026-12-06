"""clean 전이 접점 — 신규 산출 뷰의 draft→validated 호출자 배선.

계약 표면은 이 전이를 「파이프라인 전담」으로 선언하는데 부르는 곳이 없었다(승계 접점과 같은 부류의
미배선). 재물질화 뷰는 승계 적용이 상태를 올려 주지만, **신규 산출 뷰**는 게이트가 깨끗해도 draft에
머물러 어드민이 건건이 검역 해제 버튼을 눌러야 승인 대기 칸으로 올라갔다 — 그 버튼은 검역 해제용이라
누른 기록이 「해제자」로 남는다(해제할 검역이 없던 뷰에까지 그 감사가 붙는다).

호출 지점은 승계와 같은 뷰 영속 슬롯이다: 그 자리가 「물질화가 실제로 일어났다」를 아는 유일한
지점이고, 직전 뷰 유무가 두 갈래를 가른다. 판정은 전부 계약 표면 뒤에 있고 여기서는 부르기만 한다.
"""

from __future__ import annotations

import os
from dataclasses import replace
from datetime import UTC, datetime

import pytest
from contracts.store import MaterializedViewRow
from contracts.store import ViewKey as ContractViewKey
from contracts.store_memory import InMemoryContractStore
from pipeline.materialize.models import MaterializedView
from pipeline.materialize.models import ViewKey as MaterializeViewKey
from pipeline.store_bridge import (
    InMemoryViewStore,
    PriorView,
    SuccessionApplyingViewStore,
    SuccessionCauses,
)

_AT = datetime(2026, 8, 3, 12, 0, 0, tzinfo=UTC)
_ANIME = 42
_BOUNDARY = 5
_LANG = "ko"
_BLOCK = "episode-summary"


def _materialize_key() -> MaterializeViewKey:
    return MaterializeViewKey(
        anime_id=_ANIME, boundary_n=_BOUNDARY, lang=_LANG, block_type=_BLOCK
    )


def _contract_key() -> ContractViewKey:
    return ContractViewKey(_ANIME, _BOUNDARY, _LANG, _BLOCK)


def _landing(**kw) -> MaterializedView:
    """물질화가 막 내놓은 뷰(산출 상태 = draft · 게이트 통과분이 기본)."""
    base = {
        "key": _materialize_key(),
        "status": "draft",
        "input_hash": "h1",
        "payload": {"view": {"blockType": _BLOCK}},
        "gate1_passed": True,
        "gate2_passed": True,
    }
    base.update(kw)
    return MaterializedView(**base)


def _contract_row(**kw) -> MaterializedViewRow:
    """계약 표면의 그 뷰 행 — 인메모리 조립에서는 물질화 슬롯과 갈라져 있다."""
    base = {"key": _contract_key(), "status": "draft", "input_hash": "h1"}
    base.update(kw)
    return MaterializedViewRow(**base)


def _store(*, prior: PriorView | None) -> tuple[SuccessionApplyingViewStore, InMemoryContractStore]:
    """뷰 영속 슬롯 + 계약 표면. `prior`가 신규 산출/재물질화 갈래를 가른다."""
    contract = InMemoryContractStore()
    decorated = SuccessionApplyingViewStore(
        inner=InMemoryViewStore(),
        surface=contract,
        prior=lambda _key: prior,
        causes=SuccessionCauses,
        clock=lambda: _AT,
    )
    return decorated, contract


def test_a_newly_materialized_view_with_clean_gates_lands_validated() -> None:
    """이 호출이 없으면 게이트가 깨끗한 신규 뷰도 draft에 머문다(어드민이 건건이 올려야 했다)."""
    views, contract = _store(prior=None)
    contract.put_view(_contract_row())

    views.write_view(_landing())

    assert contract.get_view(_contract_key()).status == "validated"
    assert views.validated == [_materialize_key()]


def test_a_quarantined_view_stays_in_draft() -> None:
    """검역 플래그는 사람 해제 전까지 격리 유지다 — 자동 전이가 그 격리를 열면 안 된다."""
    views, contract = _store(prior=None)
    contract.put_view(_contract_row(signal_forward_bleed=True))

    views.write_view(_landing(signal_forward_bleed=True))

    assert contract.get_view(_contract_key()).status == "draft"
    assert views.validated == []  # 전이 0행 — 진단 목록에도 담기지 않는다


def test_a_view_that_failed_a_gate_stays_in_draft() -> None:
    views, contract = _store(prior=None)
    contract.put_view(_contract_row(gate2_passed=False))

    views.write_view(_landing(gate2_passed=False))

    assert contract.get_view(_contract_key()).status == "draft"
    assert views.validated == []


def test_a_rematerialized_view_takes_the_succession_branch_instead() -> None:
    """직전 뷰가 있으면 승계 판정이 돈다 — 두 갈래가 한 쓰기에서 겹쳐 불리지 않는다."""
    views, contract = _store(prior=PriorView(status="approved"))
    contract.put_view(_contract_row(status="approved", approved_at=_AT))

    views.write_view(_landing(input_hash="h2"))

    assert views.validated == []  # 승계 적용 대상(직전 = 승인 계열)에는 clean 전이가 끼지 않는다
    assert [a.key for a in views.applied] == [_materialize_key()]


def test_a_rematerialized_unapproved_view_gets_the_clean_transition_after_no_op_succession() -> None:
    """직전이 승인 대기(비승인)면 승계는 비적용이고, clean 전이가 이어받아 승인 대기로 복귀한다.

    계약 행은 재물질화 강등이 반영된 모습(draft)으로 둔다 — 인메모리 조립은 물질화 슬롯과 계약
    표면이 다른 저장소라 강등이 계약 행에 자동으로 닿지 않는다(프로덕션은 같은 행이라 자동).
    """
    views, contract = _store(prior=PriorView(status="validated"))
    contract.put_view(_contract_row(status="draft"))

    views.write_view(_landing(input_hash="h2"))

    assert [a.key for a in views.applied] == [_materialize_key()]  # 판정은 돌았다(비적용)
    assert views.validated == [_materialize_key()]  # 이어받은 clean 전이
    assert contract.get_view(_contract_key()).status == "validated"


def test_the_landing_row_is_written_before_the_transition_is_asked_for() -> None:
    """전이를 먼저 부르면 아직 없는(또는 옛) 행 위에서 판정이 돈다 — 순서가 계약이다."""
    views, contract = _store(prior=None)
    contract.put_view(_contract_row())

    views.write_view(_landing(input_hash="h2"))

    assert views.inner.get_view(_materialize_key()).input_hash == "h2"
    assert contract.get_view(_contract_key()).status == "validated"


# ── `-m pg` 라이브(프로덕션 조립 경로 — 뷰 슬롯과 계약 표면이 같은 행) ──
_DSN = os.environ.get("YRIS_TEST_PG_DSN")


@pytest.fixture
def db():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    pytest.importorskip("psycopg")
    from tests.support.pg_store_fixtures import (
        create_store_database,
        drop_store_database,
        live_precondition,
        truncate_all,
    )

    reason = live_precondition(_DSN)
    if reason:
        pytest.skip(reason)
    dsn = create_store_database(_DSN)
    truncate_all(dsn)
    from pipeline.store_pg_base import PgDatabase

    database = PgDatabase(dsn=dsn)
    yield database
    database.close()
    drop_store_database(_DSN)


@pytest.mark.pg
def test_pg_new_view_walks_to_validated_through_the_production_slot(db) -> None:
    """프로덕션은 뷰 슬롯과 계약 표면이 **같은 행**이다 — 착지 직후 전이가 그 행 위에서 돈다."""
    from contracts.store_pg import PostgresContractStore
    from pipeline.materialize.store_pg import PostgresViewStore
    from pipeline.store_bridge import view_store_prior_source

    inner = PostgresViewStore(db)
    contract = PostgresContractStore(db)
    views = SuccessionApplyingViewStore(
        inner=inner,
        surface=contract,
        prior=view_store_prior_source(inner),
        causes=SuccessionCauses,
        clock=lambda: _AT,
    )

    views.write_view(_landing())

    assert [r.status for r in contract.review_queue(_ANIME)] == ["validated"]
    assert views.validated == [_materialize_key()]


@pytest.mark.pg
def test_pg_quarantined_view_stays_in_draft_through_the_production_slot(db) -> None:
    from contracts.store_pg import PostgresContractStore
    from pipeline.materialize.store_pg import PostgresViewStore
    from pipeline.store_bridge import view_store_prior_source

    inner = PostgresViewStore(db)
    contract = PostgresContractStore(db)
    views = SuccessionApplyingViewStore(
        inner=inner,
        surface=contract,
        prior=view_store_prior_source(inner),
        causes=SuccessionCauses,
        clock=lambda: _AT,
    )

    views.write_view(_landing(signal_forward_bleed=True))

    assert [r.status for r in contract.review_queue(_ANIME)] == ["draft"]
    assert views.validated == []


@pytest.mark.pg
def test_pg_rematerialized_unapproved_view_is_revalidated_by_the_clean_transition(db) -> None:
    """승계 비적용(직전이 승인 대기) 재물질화는 clean 전이가 이어받아 승인 대기로 복귀한다.

    승계는 승인 계열(approved·published)의 이력을 잇는 판정이라 승인 대기 뷰에는 비적용이고,
    비적용이 곧 draft 잔존이면 증분이 돌 때마다 승인 대기분이 재검역 칸으로 이탈한다. 사람 승인
    (approve)은 여전히 계약 표면의 사람 몫 — 여기서 올라가는 것은 승인 대기까지다.
    """
    from contracts.store_pg import PostgresContractStore
    from pipeline.materialize.store_pg import PostgresViewStore
    from pipeline.store_bridge import view_store_prior_source

    inner = PostgresViewStore(db)
    contract = PostgresContractStore(db)
    views = SuccessionApplyingViewStore(
        inner=inner,
        surface=contract,
        prior=view_store_prior_source(inner),
        causes=SuccessionCauses,
        clock=lambda: _AT,
    )
    views.write_view(_landing())  # 첫 착지 — clean 전이로 validated

    # 재물질화(직전 = 승인 대기) — 산출이 달라야 새 판이 선다(같은 산출은 판·승계 없음)
    views.write_view(replace(_landing(), input_hash="h2", payload={"view": {"rev": "h2"}}))

    assert views.validated == [_materialize_key(), _materialize_key()]  # 복귀도 담긴다
    assert len(views.applied) == 1  # 승계 판정은 돌았고(비적용), clean 전이가 이어받았다
    # 프로덕션은 뷰 슬롯과 계약 표면이 같은 행이다 — 상태 확인은 슬롯으로 충분하다.
    assert inner.get_view(_materialize_key()).status == "validated"


@pytest.mark.pg
def test_pg_draft_view_rewritten_with_the_same_output_is_revalidated(db) -> None:
    """승인 취소(draft) 뒤 같은 산출 재기록 — 판은 그대로, clean 전이만 다시 받아 승인 대기로 복귀한다."""
    from contracts.store_pg import PostgresContractStore
    from pipeline.materialize.store_pg import PostgresViewStore
    from pipeline.store_bridge import view_store_prior_source

    inner = PostgresViewStore(db)
    contract = PostgresContractStore(db)
    views = SuccessionApplyingViewStore(
        inner=inner,
        surface=contract,
        prior=view_store_prior_source(inner),
        causes=SuccessionCauses,
        clock=lambda: _AT,
    )
    views.write_view(_landing())
    db.execute("UPDATE materialized_view SET status = 'draft' WHERE anime_id = %s", (_ANIME,))

    assert views.write_view(replace(_landing(), judge_input_digest="re-judged")) is False
    assert inner.active_version(_materialize_key()) == 1
    assert inner.get_view(_materialize_key()).status == "validated"
