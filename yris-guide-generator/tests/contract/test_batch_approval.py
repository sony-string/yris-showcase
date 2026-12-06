"""회차 단위 일괄 승인 — 전체 원자(케이스 5~6 · US-3).

한 회차의 전이 대상 뷰 전체가 단일 트랜잭션(validated→approved). 하나라도 validated가 아니면
전체 롤백·성공 0(빈 반환) — 부분 승인 상태 원천 회피(fail-safe, 오류 신호).
"""

from __future__ import annotations

from datetime import UTC, datetime

from tests.support.publish_fixtures import make_contract_store, view_row

_AT = datetime(2026, 7, 22, 14, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"


def test_batch_approval_transitions_all_views_atomically_when_all_validated() -> None:
    # 케이스 5: 회차 전 뷰(언어×블록) validated → 단일 트랜잭션 전원 approved.
    # 원어(EN) 형제가 요청에 함께 들어 있으면 동반 가드는 본 전이 결과로 충족된다.
    store, _ = make_contract_store()
    rows = [
        view_row(boundary_n=3, lang="ko", block_type="episode-summary", status="validated"),
        view_row(boundary_n=3, lang="en", block_type="episode-summary", status="validated"),
        view_row(boundary_n=3, lang="ko", block_type="character-graph", status="validated"),
        view_row(boundary_n=3, lang="en", block_type="character-graph", status="validated"),
    ]
    for r in rows:
        store.put_view(r)

    result = store.promote_views([r.key.as_dict() for r in rows], "approved", _ACTOR, at=_AT)

    assert set(result.transitioned) == {r.key for r in rows}
    for r in rows:
        updated = store.get_view(r.key)
        assert updated.status == "approved"
        assert updated.approved_at == _AT


def test_batch_approval_rolls_back_entirely_when_one_view_quarantined_meanwhile() -> None:
    # 케이스 6: 회차 뷰 중 1개가 그 사이 검역됨 → 전체 롤백(성공 0·빈 반환), 부분 승인 없음.
    store, _ = make_contract_store()
    clean_a = view_row(boundary_n=3, lang="ko", block_type="episode-summary", status="validated")
    quarantined = view_row(  # 그 사이 검역(forward-bleed) — 승인 가드 NOT signal_forward_bleed 위반.
        boundary_n=3, lang="en", block_type="episode-summary", status="validated",
        signal_forward_bleed=True,
    )
    clean_b = view_row(boundary_n=3, lang="ko", block_type="character-graph", status="validated")
    for r in (clean_a, quarantined, clean_b):
        store.put_view(r)

    result = store.promote_views(
        [clean_a.key.as_dict(), quarantined.key.as_dict(), clean_b.key.as_dict()],
        "approved",
        _ACTOR,
        at=_AT,
    )

    assert result.transitioned == ()  # 롤백 시 빈 배열 = 전원 실패.
    # 부분 승인 없음 — clean 뷰도 validated로 유지(롤백).
    assert store.get_view(clean_a.key).status == "validated"
    assert store.get_view(clean_b.key).status == "validated"
    assert store.get_view(clean_a.key).approved_at is None
    assert store.get_view(clean_b.key).approved_at is None
