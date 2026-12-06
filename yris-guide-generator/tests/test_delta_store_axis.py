"""InMemoryDeltaStore.active_episodes — 작품 축(잡 회차 범위 무관) 활성 회차 조회."""

from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block, Lane


def _append(
    store: InMemoryDeltaStore, *, anime_id: int = 42, episode: int = 1, block: Block = Block.CLUE_BOARD
) -> None:
    store.append_version(
        anime_id=anime_id,
        episode_ordinal=episode,
        block=block,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[],
    )


def test_active_episodes_lists_anime_axis_ordinals_sorted() -> None:
    store = InMemoryDeltaStore()
    _append(store, episode=3)
    _append(store, episode=1)
    _append(store, episode=2)
    _append(store, episode=9, block=Block.WORLD_MEMO)  # 다른 블록 — 모수 밖
    _append(store, anime_id=7, episode=5)  # 다른 작품 — 모수 밖
    assert store.active_episodes(42, Block.CLUE_BOARD) == [1, 2, 3]


def test_active_episodes_empty_when_no_versions() -> None:
    assert InMemoryDeltaStore().active_episodes(42, Block.CLUE_BOARD) == []
