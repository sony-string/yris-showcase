""" — 재추출 = 버전 append + 활성 포인터 전환(1). 과거 행 삭제/수정 0.

대상: `pipeline.extract.store` InMemoryDeltaStore. append-only 불변식을 파이썬에서 강제(migrations
`delta` DDL이 정본). 체인 = (작품, 통산 회차, 블록), 활성 포인터 정확히 1.
"""

from __future__ import annotations

from pipeline.extract.delta import DeltaFact, LineCitation
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block, DeltaKind, Lane


def _fact(fold_key: str) -> DeltaFact:
    return DeltaFact(
        block=Block.CHARACTER_GRAPH,
        kind=DeltaKind.NEW,
        fold_key=fold_key,
        payload={"note": fold_key},
        citations=(LineCitation(line=1),),
    )


def _append(store: InMemoryDeltaStore, fold_key: str):
    return store.append_version(
        anime_id=42,
        episode_ordinal=12,
        block=Block.CHARACTER_GRAPH,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[_fact(fold_key)],
    )


def test_append_version_switches_active_pointer_to_new_version() -> None:
    store = InMemoryDeltaStore()
    _append(store, "v1-key")
    v2 = _append(store, "v2-key")
    active = store.active_version(42, 12, Block.CHARACTER_GRAPH)
    assert active.version == v2.version == 2
    assert active.facts[0].fold_key == "v2-key"


def test_append_version_preserves_past_versions_immutably() -> None:
    # 과거 버전 삭제/수정 0 — 재추출은 새 버전 append(wipe-and-rebuild 금지).
    store = InMemoryDeltaStore()
    v1 = _append(store, "v1-key")
    _append(store, "v2-key")
    versions = store.all_versions(42, 12, Block.CHARACTER_GRAPH)
    assert [v.version for v in versions] == [1, 2]
    assert versions[0].facts[0].fold_key == "v1-key"  # v1 내용 불변.
    assert versions[0] is v1  # 같은 불변 객체(수정 없음).


def test_active_version_is_exactly_one_per_chain() -> None:
    store = InMemoryDeltaStore()
    _append(store, "a")
    _append(store, "b")
    _append(store, "c")
    # 체인당 활성은 정확히 최신 1개, 전 버전은 3개 보존.
    assert store.active_version(42, 12, Block.CHARACTER_GRAPH).version == 3
    assert len(store.all_versions(42, 12, Block.CHARACTER_GRAPH)) == 3


def test_max_episode_touched_is_code_stamped_not_from_llm() -> None:
    # 회차 스탬프는 코드. delta의 max_episode_touched = 통산 회차(LLM 출력 숫자 미사용).
    store = InMemoryDeltaStore()
    v = _append(store, "k")
    assert v.max_episode_touched == 12
    assert v.episode_ordinal == 12


def test_distinct_chains_are_independent() -> None:
    store = InMemoryDeltaStore()
    store.append_version(
        anime_id=42, episode_ordinal=12, block=Block.CHARACTER_GRAPH,
        lane=Lane.CANON, filler_arc_id=None, facts=[_fact("a")],
    )
    store.append_version(
        anime_id=42, episode_ordinal=13, block=Block.CHARACTER_GRAPH,
        lane=Lane.CANON, filler_arc_id=None, facts=[_fact("b")],
    )
    assert store.active_version(42, 12, Block.CHARACTER_GRAPH).facts[0].fold_key == "a"
    assert store.active_version(42, 13, Block.CHARACTER_GRAPH).facts[0].fold_key == "b"
