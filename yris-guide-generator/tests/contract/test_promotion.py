"""게시 승격 — 멱등 PutItem·재수행·격리 배제·게시본 논리 계약(케이스 7·8·14·15).

승격 워커 = payload 무변환 복사 PutItem + published 마킹. PG 마킹과 DynamoDB PutItem은 다른
스토어라 아웃박스(v_promotion_queue) + 멱등으로 at-least-once. 격리 마커 뷰·미승인 뷰는 승격 배제.
"""

from __future__ import annotations

from datetime import UTC, datetime

import pytest
from contracts.promotion import (
    DIAGNOSTIC_FIELDS,
    InMemoryDynamoTarget,
    promote_once,
    promotion_item,
    refresh_publish_ceilings,
    run_hide,
    run_promotion,
    run_soft_hide_rejection,
)

from tests.support.publish_fixtures import make_contract_store, view_row

_AT = datetime(2026, 7, 22, 15, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"


def _approved_view(**kw: object) -> object:
    return view_row(status="approved", approved_at=_AT, **kw)


def test_promotion_putitem_is_idempotent_with_no_duplicate_item_and_single_published() -> None:
    # 케이스 7: 승격 워커가 같은 뷰 2회 PutItem → 덮어쓰기 무해, 중복 아이템 0, published 1회.
    store, _ = make_contract_store()
    row = _approved_view(boundary_n=5)
    store.put_view(row)
    target = InMemoryDynamoTarget()

    promo_row = store.promotion_queue(row.key.anime_id)[0]
    target.put_item(promotion_item(promo_row, at=_AT))
    target.put_item(promotion_item(promo_row, at=_AT))  # 2회 PutItem, 같은 논리 키.

    assert target.put_calls == 2
    assert target.view_count() == 1  # 중복 아이템 0(멱등 덮어쓰기).

    result = store.promote_views([row.key.as_dict()], "published", _ACTOR, at=_AT)
    assert result.transitioned == (row.key,)
    assert store.get_view(row.key).status == "published"  # published 1회.


def test_promotion_resumes_and_marks_published_after_mark_interrupted() -> None:
    # 케이스 8: PutItem 성공, published 마킹 전 중단 → 큐 잔존→재감지→멱등 재수행, 최종 published.
    store, _ = make_contract_store()
    row = _approved_view(boundary_n=6)
    store.put_view(row)
    target = InMemoryDynamoTarget()

    promo_row = store.promotion_queue(row.key.anime_id)[0]
    interrupted = promote_once(store, target, promo_row, _ACTOR, at=_AT, mark=False)

    assert interrupted.put is True
    assert interrupted.marked_published is False
    assert store.get_view(row.key).status == "approved"  # 마킹 전 — 큐 잔존.
    assert len(store.promotion_queue(row.key.anime_id)) == 1  # 재감지 대상.

    promoted = run_promotion(store, target, _ACTOR, at=_AT)  # 재감지 → 멱등 PutItem → 마킹.

    assert row.key in promoted
    assert store.get_view(row.key).status == "published"
    assert target.view_count() == 1  # 2회 PutItem에도 중복 0(at-least-once, 무변환 복사).


@pytest.mark.parametrize(
    "marker",
    ["oversize_400kb", "materialize_fail", "schema_reject", "quarantine"],
    ids=["oversize_400kb", "materialize_fail", "schema_reject", "quarantine"],
)
def test_isolated_view_is_excluded_from_promotion_queue_regardless_of_reason(marker: str) -> None:
    # 케이스 14: 격리 마커(400KB 초과·물질화 실패 등) 붙은 뷰 → v_promotion_queue 미노출(이유 불문).
    store, _ = make_contract_store()
    row = _approved_view(boundary_n=7, isolation_marker=marker)
    store.put_view(row)

    assert store.promotion_queue(row.key.anime_id) == []  # 승격 경로 배제(400KB 검증 자체는).


def _publish_three_boundaries() -> tuple[object, InMemoryDynamoTarget]:
    """N=1·2·3을 게시한 상태 — 게시 상한 3에서 출발한다(내림 후 하락을 볼 기준선)."""
    store, _ = make_contract_store()
    for n in (1, 2, 3):
        store.put_view(_approved_view(boundary_n=n))
    target = InMemoryDynamoTarget()
    run_promotion(store, target, _ACTOR, at=_AT)
    assert target.meta[42]["publish_ceiling_n"] == 3
    return store, target


def _key(boundary_n: int) -> dict[str, object]:
    return {"anime_id": 42, "boundary_n": boundary_n, "lang": "ko", "block_type": "episode-summary"}


def test_soft_hide_pass_recomputes_the_publish_ceiling_without_a_separate_call() -> None:
    # 종전에는 재계산이 승격 패스에만 붙어 있어, 내림 뒤 아무도 승격되지 않으면 옛 상한이 남았다.
    store, target = _publish_three_boundaries()

    hidden = run_hide(store, target, [_key(3)], _ACTOR, at=_AT)

    assert [k.boundary_n for k in hidden] == [3]
    assert target.meta[42]["publish_ceiling_n"] == 2


def test_spoiler_rejection_pass_recomputes_the_publish_ceiling_after_the_hide() -> None:
    # 반려 경로도 같은 채널이어야 한다 — 판정 기록만 남고 경계가 옛 회차를 가리키면 안 된다.
    store, target = _publish_three_boundaries()

    command_id, demoted = run_soft_hide_rejection(
        store, target, [_key(3)], _ACTOR, target_key=_key(3), at=_AT
    )

    assert [k.boundary_n for k in demoted] == [3]
    assert command_id is not None
    assert target.meta[42]["publish_ceiling_n"] == 2


def test_ceiling_refresh_converges_after_a_rematerialization_demoted_a_published_view() -> None:
    # 재물질화는 게시된 뷰를 draft로 내려놓는데 파이프라인엔 게시본 스토어 자격 증명이 없다 —
    # 승격 워커가 자기 주기에 훑어 상한을 실제 게시 집합으로 수렴시킨다.
    store, target = _publish_three_boundaries()
    # 재물질화 강등 — 상태만 draft로 내려앉고 승인·게시 이력은 보존된다.
    store.put_view(view_row(boundary_n=3, status="draft", approved_at=_AT, published_at=_AT))

    refresh_publish_ceilings(store, target, [42])

    assert target.meta[42]["publish_ceiling_n"] == 2


def test_hide_of_a_view_that_was_not_published_leaves_the_ceiling_untouched() -> None:
    # 전이가 0행이면 재계산도 없다 — 롤백된 전이로 상한을 내리면 게시본이 있는데 경계가 사라진다.
    store, target = _publish_three_boundaries()
    store.put_view(view_row(boundary_n=9, status="draft"))  # 게시 이력 없는 뷰.

    hidden = run_hide(store, target, [_key(9)], _ACTOR, at=_AT)

    assert hidden == ()
    assert target.meta[42]["publish_ceiling_n"] == 3


def test_promoted_payload_carries_only_spoiler_safe_fields_without_diagnostics() -> None:
    # 케이스 15: 승격된 아이템 payload에 스포일러-세이프 필드만, 진단 필드 0(무변환 복사).
    store, _ = make_contract_store()
    safe_payload = {"title": "5화 요약", "body": "지금까지 공개된 내용", "characters": ["A", "B"]}
    row = _approved_view(boundary_n=8, payload=safe_payload)
    store.put_view(row)

    promo_row = store.promotion_queue(row.key.anime_id)[0]
    item = promotion_item(promo_row, at=_AT)

    assert item["payload"] == safe_payload  # 무변환 복사(승격 시점 필터링 없음).
    assert not (DIAGNOSTIC_FIELDS & set(item["payload"])), "진단 필드가 게시 payload에 혼입"
