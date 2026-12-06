"""자막 줄거리 노드 재료 브리지 — 레지스트리 이름의 N화 기준 판정 재료·정책 표면·작품 제목.

대상: `pipeline.store_bridge.SynopsisNameSources`. 인메모리 저장소만 쓴다(DB 0·외부 API 0).
레지스트리 이름이 줄거리에 너무 일찍 열리면 이름표 밖 이름이 통과한다.
"""

from __future__ import annotations

import pytest
from pipeline.collect.meta import AnimeMeta
from pipeline.collect.store import InMemoryCollectStore
from pipeline.extract.vocab import EntityKind, Lane
from pipeline.process.models import NamePolicyRow, NameSource
from pipeline.store_bridge import ProcessTables, SynopsisNameSources
from registry.entity import EntityName, EntityRecord
from registry.store import InMemoryRegistryStore

ANIME = 42


class _Union:
    def __init__(self, reveals: dict[str, int | None], forward: frozenset[str] = frozenset()) -> None:
        self._reveals = reveals
        self._forward = forward

    def reveal_episode(self, anime_id: int, entity_id: str) -> int | None:
        return self._reveals.get(entity_id)

    def is_forward_vocab(self, term: str) -> bool:
        return term in self._forward


def _sources(reveals: dict[str, int | None]) -> tuple[SynopsisNameSources, InMemoryRegistryStore]:
    registry = InMemoryRegistryStore()
    for entity_id, kind in (("c:taro", EntityKind.CHARACTER), ("s:gate", EntityKind.SETTING)):
        registry.upsert_entity(
            EntityRecord(entity_id=entity_id, kind=kind, anime_id=ANIME, origin_lane=Lane.CANON)
        )
    registry.upsert_name(EntityName(entity_id="c:taro", display_name="Taro", reveal_episode=2))
    registry.upsert_name(
        EntityName(entity_id="c:taro", display_name="Taro Kawanami", reveal_episode=5, is_real_name=True,
                   mask_of="c:taro")
    )
    registry.upsert_name(EntityName(entity_id="s:gate", display_name="The Gate", reveal_episode=1))
    sources = SynopsisNameSources(
        collect=InMemoryCollectStore(),
        registry=registry,
        process=ProcessTables(),
        safety=_Union(reveals, forward=frozenset({"Rumbling"})),
    )
    return sources, registry


def test_registered_names_take_the_later_of_name_row_and_policy_and_mark_masks_and_people() -> None:
    sources, _ = _sources({"c:taro": 3, "s:gate": None})

    names = {name.display: name for name in sources.registered_names(ANIME)}

    assert names["Taro"].reveal_episode == 3 and names["Taro"].person and not names["Taro"].masked
    assert names["Taro Kawanami"].reveal_episode == 5 and names["Taro Kawanami"].masked
    # 정책이 미확정이면 미확정이다 — 이름 행 회차가 일러도 열지 않는다.
    assert names["The Gate"].reveal_episode is None and not names["The Gate"].person


def test_policy_surfaces_list_only_masking_rows_with_their_reveal() -> None:
    sources, _ = _sources({})
    sources.process.write_name_policy(
        NamePolicyRow(anime_id=ANIME, name_key="c:zeke", surface="Zeke", reveal_start=40,
                      source=NameSource.REGISTRY, surfaces=("Zeke", "Beast Titan"))
    )
    sources.process.write_name_policy(
        NamePolicyRow(anime_id=ANIME, name_key="scouts", surface="Scout Regiment", reveal_start=None,
                      source=NameSource.REGISTRY, masks_surfaces=False)
    )

    assert sorted(sources.policy_surfaces(ANIME)) == [("Beast Titan", 40), ("Zeke", 40)]
    assert sources.is_forward_vocab("Rumbling") and not sources.is_forward_vocab("Gate")


@pytest.mark.parametrize(
    ("meta", "title"),
    [
        (AnimeMeta(anime_id=ANIME, title_english="Gate Story", title_romaji="Mon"), "Gate Story"),
        (AnimeMeta(anime_id=ANIME, title_romaji="Mon no Hanashi", title_native="門の話"), "Mon no Hanashi"),
        (None, ""),
    ],
    ids=["english", "romaji_fallback", "no_meta"],
)
def test_work_title_prefers_english_then_romaji(meta, title) -> None:
    sources, _ = _sources({})
    if meta is not None:
        sources.collect.upsert_anime_meta(meta)

    assert sources.work_title(ANIME) == title
