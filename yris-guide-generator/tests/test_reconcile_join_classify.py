"""정합의 출연 목록 자동 병합 + 이름 분류.

자동 병합은 같은 출연 인물로 **안전하게** 맞은 확신 인물 엔티티만 잇는다(본명 정확·표기 변형·이름 자리
부분명·가족 성만 근사한 앵커). 이름 분류는 인물 종류로 민팅된 집단·서술·가족 지칭을 가르고, 그 지칭은
병합에 끼지 않는다.
"""

from __future__ import annotations

from pipeline.cast import CastIndex, CastMember
from pipeline.reconcile.classify import classify_entity, surface_class
from pipeline.reconcile.join import cast_join_edges
from pipeline.reconcile.node import InMemorySuspicionSink, ReconcileNode
from registry.identity import EMPTY_IDENTITY
from registry.name_class import (
    NAME_CLASS_DESCRIPTIVE,
    NAME_CLASS_GROUP,
    NAME_CLASS_KIN,
    NAME_CLASS_PERSON,
    kin_base,
)
from registry.store import InMemoryRegistryStore

from tests.support.builders import make_spec
from tests.support.extract_builders import entity_name, entity_record, node_context

_ANIME = 42


def _cid(slug: str) -> str:
    return f"{_ANIME}:character:{slug}"


def _names(*rows: tuple[str, str, int]):
    return [entity_name(_cid(slug), display, reveal) for slug, display, reveal in rows]


# ── 자동 병합 ────────────────────────────────────────────────────────
def test_spelling_variants_and_short_given_names_join_on_the_earliest_revealed_root() -> None:
    members = [
        CastMember("c:grisha", "Grisha Yeager", "SUPPORTING", ("Grisha Jaeger",)),
        CastMember("c:colt", "Colt Grice", "SUPPORTING"),
    ]
    names = _names(
        ("grisha-yeager", "Grisha Yeager", 48),
        ("grisha-jaeger", "Grisha Jaeger", 3),
        ("colt", "Colt", 60),
        ("colt-grice", "Colt Grice", 61),
    )

    edges = {
        (e.source, e.target)
        for e in cast_join_edges(names=names, identity=EMPTY_IDENTITY, members=members)
    }

    # 대표는 먼저 공개된 쪽 — 늦게 공개되는 이름(성·본명)의 슬러그가 공개 전 회차의 판정 축에 앉지 않게.
    assert edges == {
        (_cid("grisha-yeager"), _cid("grisha-jaeger")),
        (_cid("colt-grice"), _cid("colt")),
    }


def test_an_epithet_joins_the_real_name_through_the_family_anchor() -> None:
    # 「Ackermann」(위키 철자)은 목록의 「Ackerman」과 근사로만 맞는다 — 목록에 그 성을 쓰는 사람이 둘
    # 이상이라(가족 성) 이름 자리가 아닌 성 자리만 근사한 앵커로 받는다.
    members = [
        CastMember("c:kenny", "Kenny Ackerman", "SUPPORTING", ("Kenny the Ripper",)),
        CastMember("c:mikasa", "Mikasa Ackerman", "MAIN"),
    ]
    names = _names(("kenny-the-ripper", "Kenny the Ripper", 38), ("kenny-ackermann", "Kenny Ackermann", 40))

    edges = cast_join_edges(names=names, identity=EMPTY_IDENTITY, members=members)

    assert [(e.source, e.target) for e in edges] == [(_cid("kenny-ackermann"), _cid("kenny-the-ripper"))]


def test_a_bare_surname_never_joins_two_people() -> None:
    """성씨 한 토큰은 목록에 본인이 없을 때 같은 성의 가족에게 유일하게 걸린다 — 병합은 두 사람을 합친다."""
    members = [CastMember("c:yuno", "Yuno Grinberryall", "MAIN"), CastMember("c:asta", "Asta", "MAIN")]
    names = _names(("grinberryall", "Grinberryall", 3), ("yuno", "Yuno", 1))

    assert cast_join_edges(names=names, identity=EMPTY_IDENTITY, members=members) == []


def test_related_entities_and_qualified_names_are_never_joined() -> None:
    members = [CastMember("c:ymir", "Ymir", "SUPPORTING")]
    related = _names(("ymir", "Ymir", 20), ("ymir-2", "Ymir", 22))
    qualified = _names(("ymir", "Ymir", 20), ("ymir-founder", "Ymir (the Founder)", 50))

    assert cast_join_edges(
        names=related,
        identity=EMPTY_IDENTITY,
        members=members,
        related=[(_cid("ymir"), _cid("ymir-2"))],
    ) == []
    assert cast_join_edges(names=qualified, identity=EMPTY_IDENTITY, members=members) == []


def test_non_person_classes_are_excluded_from_joins() -> None:
    members = [CastMember("c:kenny", "Kenny Ackerman", "SUPPORTING")]
    names = _names(("kenny-ackermann", "Kenny Ackermann", 40), ("kenny-s-squad", "Kenny Ackermann", 39))

    edges = cast_join_edges(
        names=names, identity=EMPTY_IDENTITY, members=members, excluded={_cid("kenny-s-squad")}
    )

    assert edges == []


# ── 이름 분류 ────────────────────────────────────────────────────────
def test_surface_classes() -> None:
    cases = {
        "Scout Regiment": NAME_CLASS_GROUP,
        "Interior Police": NAME_CLASS_GROUP,
        "authorities": NAME_CLASS_GROUP,
        "Tybur family": NAME_CLASS_GROUP,
        "Kenny's squad": NAME_CLASS_GROUP,
        "the King": NAME_CLASS_DESCRIPTIVE,
        "mysterious Titan": NAME_CLASS_DESCRIPTIVE,
        "glowing centipedal creature": NAME_CLASS_DESCRIPTIVE,
        "Reiner's mother": NAME_CLASS_KIN,
        "Armin's grandfather": NAME_CLASS_KIN,
        "the Founder": NAME_CLASS_PERSON,
        "The Owl": NAME_CLASS_PERSON,
        "King Fritz": NAME_CLASS_PERSON,
        "commander Müller": NAME_CLASS_PERSON,
        "van Augur": NAME_CLASS_PERSON,
        "Walls of Paradis": NAME_CLASS_PERSON,  # 「X of Y」는 집단 명사로 끝나도 집단이 아니다
        "Übel": NAME_CLASS_PERSON,
    }
    assert {surface: surface_class(surface) for surface in cases} == cases
    assert kin_base("Reiner's mother") == ("Reiner", "mother")
    assert kin_base("Reiner Braun") is None


def test_the_cast_list_overrides_group_and_descriptive_signals() -> None:
    """출연 목록이 그 표면을 사람으로 알아보면(본명·별칭 어느 축이든) 사람이다."""
    index = CastIndex.build([CastMember("c:prof", "Hiroshi", "SUPPORTING", ("The Professor",))])

    assert classify_entity(["The Professor"], index) == NAME_CLASS_PERSON
    assert classify_entity(["The Professor"], None) == NAME_CLASS_DESCRIPTIVE
    # 이름이 여럿이면 하나라도 사람이면 사람이다.
    assert classify_entity(["the King", "Karl Fritz"], None) == NAME_CLASS_PERSON


def _registry(*rows: tuple[str, str, int]) -> InMemoryRegistryStore:
    registry = InMemoryRegistryStore()
    for slug, display, reveal in rows:
        registry.upsert_entity(entity_record(_cid(slug)))
        registry.upsert_name(entity_name(_cid(slug), display, reveal))
    return registry


def _run(registry, members) -> None:
    node = ReconcileNode(
        registry=registry,
        evidence=lambda _job: (),
        suspicions=InMemorySuspicionSink(),
        cast=lambda _job: members,
    )
    job = make_spec(anime_id=_ANIME)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)


def test_reconcile_classifies_joins_and_keeps_an_admin_class() -> None:
    members = [
        CastMember("c:colt", "Colt Grice", "SUPPORTING"),
        CastMember("c:reiner", "Reiner Braun", "MAIN"),
    ]
    registry = _registry(
        ("colt", "Colt", 60),
        ("colt-grice", "Colt Grice", 61),
        ("scout-regiment", "Scout Regiment", 1),
        ("reiner-s-mother", "Reiner's mother", 30),
        ("the-king", "the King", 24),
    )
    registry.set_admin_name_class(_cid("the-king"), NAME_CLASS_PERSON)

    _run(registry, members)

    classes = {eid: cls for eid, (cls, _origin) in registry.name_classes(_ANIME).items()}
    assert classes == {
        _cid("scout-regiment"): NAME_CLASS_GROUP,
        _cid("reiner-s-mother"): NAME_CLASS_KIN,
        _cid("the-king"): NAME_CLASS_PERSON,  # 어드민 값은 정합이 덮지 않는다
    }
    assert registry.redirects(_ANIME) == {_cid("colt-grice"): _cid("colt")}

    _run(registry, members)  # 두 번째 실행은 아무것도 바꾸지 않는다(멱등)
    assert registry.redirects(_ANIME) == {_cid("colt-grice"): _cid("colt")}


def test_a_locked_entity_is_never_rejoined_in_either_direction() -> None:
    """어드민이 떼어 놓고 잠근 병합은 정합이 어느 쪽으로도 다시 잇지 않는다(계산에도 남기지 않는다)."""
    members = [CastMember("c:colt", "Colt Grice", "SUPPORTING")]
    registry = _registry(("colt", "Colt", 60), ("colt-grice", "Colt Grice", 61))
    registry.locked.add(_cid("colt-grice"))

    _run(registry, members)

    assert registry.redirects(_ANIME) == {}


def test_entities_minted_in_different_lanes_are_not_joined() -> None:
    members = [CastMember("c:colt", "Colt Grice", "SUPPORTING")]
    registry = InMemoryRegistryStore()
    registry.upsert_entity(entity_record(_cid("colt"), origin_lane="filler", origin_filler_arc_id="arc"))
    registry.upsert_name(entity_name(_cid("colt"), "Colt", 60))
    registry.upsert_entity(entity_record(_cid("colt-grice")))
    registry.upsert_name(entity_name(_cid("colt-grice"), "Colt Grice", 61))

    _run(registry, members)

    assert registry.redirects(_ANIME) == {}
