"""작품 메타 아이템 — 게시 상한 재계산(케이스 23).

게시 상한 = 그 작품 published 뷰의 최대 N(뷰 승격·soft-hide 반영 시 재계산 — 게시 상태가 값의
출처라 이 슬라이스 소유). 승격 워커가 뷰 아이템과 같은 채널로 메타 아이템 PutItem(멱등 덮어쓰기).
"""

from __future__ import annotations

from datetime import UTC, datetime

from contracts.promotion import InMemoryDynamoTarget, put_anime_meta, run_promotion

from tests.support.publish_fixtures import make_contract_store, view_row

_AT = datetime(2026, 7, 22, 19, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_ANIME = 42


def test_anime_meta_item_recomputes_publish_ceiling_from_max_published_boundary() -> None:
    # 케이스 23: 뷰 승격/soft-hide 발생 → 게시 상한 = published 최대 N 재계산 → 메타 아이템 PutItem.
    store, _ = make_contract_store()
    for n in (1, 2, 3):
        store.put_view(view_row(boundary_n=n, status="approved", approved_at=_AT))
    target = InMemoryDynamoTarget()

    run_promotion(store, target, _ACTOR, at=_AT)  # 1·2·3 승격 → published + 메타 갱신.

    assert store.max_published_boundary(_ANIME) == 3
    assert target.meta[_ANIME]["publish_ceiling_n"] == 3
    assert target.meta[_ANIME]["kind"] == "anime_meta"

    # soft-hide N=3 → published 최대 N이 2로 재계산(멱등 덮어쓰기 무해).
    key3 = {"anime_id": _ANIME, "boundary_n": 3, "lang": "ko", "block_type": "episode-summary"}
    store.reject_views([key3], "soft_hide", _ACTOR, target_key=key3, at=_AT)
    put_anime_meta(store, target, _ANIME)

    assert store.max_published_boundary(_ANIME) == 2
    assert target.meta[_ANIME]["publish_ceiling_n"] == 2
