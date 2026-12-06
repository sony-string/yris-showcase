"""병합 무리를 소비하는 자리 — 카드 삭제·관계선·뷰 반영 표식."""

from __future__ import annotations

from pipeline.extract.delta import DeltaFact, LineCitation
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block, DeltaKind, Lane
from pipeline.materialize.commands import _DeltaRemoval, _digest_delta_removal, _merged_keys
from pipeline.materialize.models import LANG_EN, EntityNameRow, ViewKey
from pipeline.materialize.node import registry_digest
from pipeline.materialize.project import _resolve_relations

from tests.support.builders import make_spec
from tests.support.extract_builders import node_context

_ANIME = 3


def _cid(slug: str) -> str:
    return f"{_ANIME}:character:{slug}"


class _Names:
    def __init__(self, rows):
        self._rows = rows

    def entity_names(self, anime_id, lang):
        return list(self._rows)


def _row(owner: str, root: str, surface: str, *, is_person: bool = True) -> EntityNameRow:
    return EntityNameRow(
        entity_id=_cid(root), anime_id=_ANIME, lang=LANG_EN, surface=surface, reveal_episode=1,
        name_key=_cid(owner), is_person=is_person,
    )


def _fact(key: str) -> DeltaFact:
    return DeltaFact(
        block=Block.CHARACTER_GRAPH, kind=DeltaKind.NEW, fold_key=key,
        payload={"characters": [{"entityId": key}]}, citations=(LineCitation(1),),
    )


def test_a_card_removal_drops_every_merged_members_facts() -> None:
    """카드는 무리의 사실이 한 장으로 접힌 것이다 — 한 키만 지우면 다른 구성원 내용으로 되살아난다."""
    repo = _Names([_row("colt", "colt", "Colt"), _row("colt-grice", "colt", "Colt Grice")])
    store = InMemoryDeltaStore()
    for ordinal, key in ((60, _cid("colt")), (61, _cid("colt-grice"))):
        store.append_version(
            anime_id=_ANIME, episode_ordinal=ordinal, block=Block.CHARACTER_GRAPH, lane=Lane.CANON,
            filler_arc_id=None, facts=[_fact(key), _fact(_cid("eren"))],
        )
    key = ViewKey(anime_id=_ANIME, boundary_n=61, lang=LANG_EN, block_type=Block.CHARACTER_GRAPH.value)
    removal = _DeltaRemoval(fold_key=_cid("colt"))
    ctx, _ = node_context(make_spec(anime_id=_ANIME))

    assert _merged_keys(repo, key, removal) == frozenset({_cid("colt"), _cid("colt-grice")})
    _digest_delta_removal(
        store, key, Block.CHARACTER_GRAPH, removal, ctx, group=_merged_keys(repo, key, removal)
    )

    for ordinal in (60, 61):
        active = store.active_version(_ANIME, ordinal, Block.CHARACTER_GRAPH)
        assert [f.fold_key for f in active.facts] == [_cid("eren")]


def test_a_merged_pairs_mutual_relation_is_not_drawn_as_a_self_edge() -> None:
    relations = [
        {"characterEntityId": _cid("colt"), "type": "sibling"},
        {"characterEntityId": _cid("falco"), "type": "brother"},
    ]

    names = {_cid("colt"): "Colt", _cid("falco"): "Falco"}

    edges = _resolve_relations(relations, names, subject=_cid("colt"))

    assert edges == [{"type": "brother", "characterName": "Falco"}]


def test_the_registry_digest_moves_with_merges_and_non_person_classes_only() -> None:
    plain = _Names([_row("eren", "eren", "Eren")])
    merged = _Names([_row("eren", "eren", "Eren"), _row("colt-grice", "colt", "Colt Grice")])
    grouped = _Names(
        [_row("eren", "eren", "Eren"), _row("scouts", "scouts", "Scout Regiment", is_person=False)]
    )

    assert registry_digest(plain, _ANIME) is None  # 반영할 것이 없다
    assert registry_digest(merged, _ANIME) is not None
    assert registry_digest(grouped, _ANIME) is not None
    assert registry_digest(merged, _ANIME) != registry_digest(grouped, _ANIME)
