"""게시 상태 머신 — 뷰 전이 게이트·검역 해제(케이스 1~4).

"게시 상태 머신: validated 진입 조건 2종(gate①·② + forward-bleed 검역) 및
draft→validated→approved→published(+hidden) 전이 규칙"의 결정적 단정.
"""

from __future__ import annotations

from datetime import UTC, datetime

from tests.support.publish_fixtures import make_contract_store, view_row

_AT = datetime(2026, 7, 22, 13, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"


def test_clean_view_transitions_draft_to_validated_when_gates_pass_and_no_quarantine() -> None:
    # 케이스 1: gate①·② 통과 + 검역 무플래그 → draft→validated 자동 전이(파이프라인 전담).
    store, _ = make_contract_store()
    row = view_row(status="draft", gate1_passed=True, gate2_passed=True, signal_forward_bleed=False)
    store.put_view(row)

    transitioned = store.validate_view(row.key.as_dict(), at=_AT)

    assert transitioned is True
    assert store.get_view(row.key).status == "validated"


def test_forward_bleed_view_is_blocked_from_validated_and_kept_quarantined_in_draft() -> None:
    # 케이스 2: forward-bleed 플래그 뷰 → validated 진입 거부, draft 격리 유지(사람 해제 전 게시 불가).
    store, _ = make_contract_store()
    row = view_row(status="draft", signal_forward_bleed=True, gate1_passed=True, gate2_passed=True)
    store.put_view(row)

    transitioned = store.validate_view(row.key.as_dict(), at=_AT)

    assert transitioned is False
    assert store.get_view(row.key).status == "draft"


def test_quarantine_release_transitions_to_validated_and_records_releaser() -> None:
    # 케이스 3: admin 검역 해제 + 게이트 통과 유효 → 해제와 동시 validated, 해제자·시각 기록(재실행 없음).
    store, _ = make_contract_store()
    row = view_row(status="draft", signal_forward_bleed=True, gate1_passed=True, gate2_passed=True)
    store.put_view(row)

    result = store.promote_views([row.key.as_dict()], "validated", _ACTOR, at=_AT)

    assert result.transitioned == (row.key,)
    updated = store.get_view(row.key)
    assert updated.status == "validated"
    assert updated.signal_forward_bleed is False  # 해제 = 검역 플래그 해소(승인 가드 통과 가능화).
    assert updated.released_by == _ACTOR
    assert updated.released_at == _AT


def test_soft_hide_reaches_a_published_view_that_rematerialization_demoted_to_draft() -> None:
    # 재생성 뒤 도착한 스포일러 반려: 행은 draft로 내려앉았지만 게시본은 서빙 중 → 내릴 수 있어야 한다.
    store, _ = make_contract_store()
    row = view_row(boundary_n=9, status="draft", input_hash="hash-v2", published_at=_AT)
    store.put_view(row)

    result = store.promote_views([row.key.as_dict()], "hidden", _ACTOR, at=_AT)

    assert result.transitioned == (row.key,)
    assert store.get_view(row.key).status == "hidden"


def test_soft_hide_is_refused_for_a_draft_that_was_never_published() -> None:
    # 게시 이력 없는 draft는 내릴 게시본이 없다 — 내림 표시만 붙어 재검수 흐름에서 사라지면 안 된다.
    store, _ = make_contract_store()
    row = view_row(boundary_n=10, status="draft", published_at=None)
    store.put_view(row)

    result = store.promote_views([row.key.as_dict()], "hidden", _ACTOR, at=_AT)

    assert result.transitioned == ()
    assert store.get_view(row.key).status == "draft"


def test_quarantine_release_is_rejected_when_gate_record_invalid_keeping_draft() -> None:
    # 케이스 4: 해제 시도인데 게이트 통과 기록 무효(그 사이 입력 변경) → 전이 거부, draft 유지.
    store, _ = make_contract_store()
    row = view_row(status="draft", signal_forward_bleed=True, gate1_passed=True, gate2_passed=False)
    store.put_view(row)

    result = store.promote_views([row.key.as_dict()], "validated", _ACTOR, at=_AT)

    assert result.transitioned == ()
    updated = store.get_view(row.key)
    assert updated.status == "draft"
    assert updated.signal_forward_bleed is True  # 여전히 격리(해제 안 됨).
    assert updated.released_by is None
