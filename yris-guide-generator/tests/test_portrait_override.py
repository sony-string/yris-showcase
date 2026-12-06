"""초상이 사람 값을 따른다 — 공개 회차 우선 · 「안 보임」 · 지정한 행만 다리 · 인물별 신호 기록(FDH-355).

SPEC-FDH-355-identity-gg 「초상 공개 회차」 · 「인물별 신호 기록」. 공개 회차는 노드를 더 일찍 세우지
않는다(PRD NFR-2) — 초상은 그 노드의 이름이 풀린 경계에만 붙는다.
"""

from __future__ import annotations

from dataclasses import replace

from pipeline.cast import CastMember, build_cast_gate
from pipeline.materialize.node import cast_gate_entities
from pipeline.materialize.resolve import Resolver

from tests.support.materialize import InMemoryMaterializeRepo, asset, entity_name

_ANIME = 18
_EMILIA = "18:character:emilia"
_WITCH_NODE = "18:character:satella"
_EMILIA_ROW = CastMember(
    entity_ref="18:character:emilia",
    name_full="Emilia",
    role="MAIN",
    alt_spoiler_names=("Witch's Daughter",),
    anilist_id="88572",
)
_WITCH_ROW = CastMember(
    entity_ref="18:character:satella",
    name_full="Satella",
    role="SUPPORTING",
    alt_names=("Witch of Envy",),
    anilist_id="88573",
)


def _emilia_names():
    # 무리 대표 에밀리아 — 1화부터 「Satella」, 3화부터 본명 「Emilia」.
    return [
        entity_name(_EMILIA, "Satella", reveal=1, lang="en", anime_id=_ANIME),
        entity_name(_EMILIA, "Emilia", reveal=3, lang="en", anime_id=_ANIME),
    ]


def _image(entity_id, *, reveal=None, suspect=False, cast_id=None, override=None, hidden=False):
    row = asset(
        entity_id,
        f"character/18/{entity_id}.img",
        reveal=reveal,
        anime_id=_ANIME,
        identity_reveal_suspect=suspect,
    )
    return replace(row, cast_id=cast_id, reveal_override=override, hidden=hidden)


def _gate(designations=None, surfaces=None):
    return build_cast_gate(
        [_EMILIA_ROW, _WITCH_ROW],
        surfaces or {_EMILIA: ("Emilia", "Satella")},
        min_match_ratio=0.0,
        designations=designations,
    )


def _image_at(boundary, *, assets, gate=None, names=None, entity_id=_EMILIA):
    resolver = Resolver(
        boundary_n=boundary, lang="en", names=names or _emilia_names(), assets=assets, cast_gate=gate
    )
    resolved = resolver.resolve(entity_id)
    return None if resolved is None else resolved.image_key


def test_ambiguous_group_gets_no_suspect_portrait_until_designated() -> None:
    # 리제로 실측 — 무매칭이라 본명 노드라는 증언이 없어, 정체 노출 의심 그림을 어느 경계에도 못 붙인다.
    assets = [_image(_EMILIA, suspect=True, cast_id="88572")]

    assert [_image_at(n, assets=assets, gate=_gate()) for n in (1, 3, 13)] == [None, None, None]
    assert _image_at(13, assets=assets, gate=_gate({_EMILIA: "88572"})) is not None


def test_override_reveal_wins_over_collected_and_derived_reveal() -> None:
    gate = _gate({_EMILIA: "88572"})
    late = [_image(_EMILIA, reveal=5, cast_id="88572", override=1)]
    early = [_image(_EMILIA, reveal=1, cast_id="88572", override=7)]

    assert _image_at(1, assets=late, gate=gate) is not None
    assert _image_at(6, assets=early, gate=gate) is None
    assert _image_at(7, assets=early, gate=gate) is not None


def test_hidden_portrait_never_attaches() -> None:
    assets = [_image(_EMILIA, reveal=1, cast_id="88572", hidden=True)]

    assert [_image_at(n, assets=assets, gate=_gate({_EMILIA: "88572"})) for n in (1, 13, 99)] == [None] * 3


def test_override_does_not_raise_a_node_before_its_name_reveals() -> None:
    # 공개 회차 1화로 정해도 3화 전엔 이 노드 이름이 안 풀린다 — 노드가 없으니 초상도 없다(NFR-2).
    names = [entity_name(_EMILIA, "Emilia", reveal=3, lang="en", anime_id=_ANIME)]
    assets = [_image(_EMILIA, cast_id="88572", override=1)]

    assert _image_at(2, assets=assets, gate=_gate({_EMILIA: "88572"}), names=names) is None
    assert _image_at(3, assets=assets, gate=_gate({_EMILIA: "88572"}), names=names) is not None


def test_designated_node_does_not_take_a_same_spelling_portrait() -> None:
    # 묶기 전 리제로 — 사테라 노드의 키 철자가 질투의 마녀 행과 같아 대조 없이 마녀 그림이 붙었다.
    names = [entity_name(_WITCH_NODE, "Satella", reveal=1, lang="en", anime_id=_ANIME)]
    assets = [_image(_WITCH_NODE, reveal=1, cast_id="88573")]
    surfaces = {_WITCH_NODE: ("Satella",)}

    auto = _image_at(1, assets=assets, gate=_gate(surfaces=surfaces), names=names, entity_id=_WITCH_NODE)
    none = _image_at(
        1, assets=assets, gate=_gate({_WITCH_NODE: "none"}, surfaces), names=names, entity_id=_WITCH_NODE
    )

    assert auto is not None
    assert none is None


def test_designation_bridges_to_the_designated_row_portrait() -> None:
    # 엔티티 id 철자가 출연 행과 달라도(「lia」) 지정한 행의 그림을 받는다.
    lia = "18:character:lia"
    names = [entity_name(lia, "Lia", reveal=1, lang="en", anime_id=_ANIME)]
    assets = [_image(_EMILIA, reveal=1, cast_id="88572")]
    gate = _gate({lia: "88572"}, {lia: ("Lia",)})

    assert _image_at(1, assets=assets, gate=gate, names=names, entity_id=lia) == f"character/18/{_EMILIA}.img"


def _repo(assets):
    return InMemoryMaterializeRepo(
        names=_emilia_names(), asset_rows=assets, cast_rows=[_EMILIA_ROW, _WITCH_ROW]
    )


def test_signal_rows_record_unmatched_with_candidates_and_portrait_gap() -> None:
    assets = [_image(_EMILIA, suspect=True, cast_id="88572")]
    repo = _repo(assets)
    # 무매칭이면 다리가 없다 — 이 그림은 직접 키(같은 철자)로만 이 노드에 닿는다.
    [row] = cast_gate_entities(repo, _ANIME, _gate(), {_EMILIA})

    assert (row.cast_match, row.match_kind, row.candidates) == (None, None, ("88572", "88573"))
    assert (row.unmatched, row.dropped) == (True, False)
    assert (row.portrait_cast, row.portrait_reveal, row.portrait_gap) == ("88572", None, True)


def test_signal_rows_after_designation_and_override_clear_both_signals() -> None:
    assets = [_image(_EMILIA, suspect=True, cast_id="88572", override=1)]
    [row] = cast_gate_entities(_repo(assets), _ANIME, _gate({_EMILIA: "88572"}), {_EMILIA})

    assert (row.cast_match, row.match_kind, row.candidates, row.unmatched) == ("88572", "admin", (), False)
    assert (row.portrait_cast, row.portrait_reveal, row.portrait_gap) == ("88572", 1, False)


def test_signal_rows_keep_the_hidden_portrait_without_a_gap() -> None:
    # 「안 보임」은 신호가 아니라 결정이다 — 어느 초상인지는 남겨 화면이 그 결정을 보이게 한다.
    assets = [_image(_EMILIA, reveal=1, cast_id="88572", hidden=True)]
    [row] = cast_gate_entities(_repo(assets), _ANIME, _gate({_EMILIA: "88572"}), {_EMILIA})

    assert (row.portrait_cast, row.portrait_reveal, row.portrait_gap) == ("88572", None, False)


def test_signal_rows_for_none_designation_and_missing_cast() -> None:
    [none] = cast_gate_entities(_repo([]), _ANIME, _gate({_EMILIA: "none"}), {_EMILIA})
    no_cast = InMemoryMaterializeRepo(names=_emilia_names())
    gate = build_cast_gate([], {_EMILIA: ("Emilia",)}, min_match_ratio=0.0)
    [bare] = cast_gate_entities(no_cast, _ANIME, gate, {_EMILIA})

    assert (none.unmatched, none.candidates, none.portrait_cast) == (False, (), None)
    assert bare.unmatched is False  # 출연 목록이 없는 작품은 대조 실패가 아니다


def test_bridge_assets_carry_the_human_reveal_keyed_by_anilist_id() -> None:
    # 초상 행 키는 이름 슬러그라 표기가 바뀌면 바뀐다 — 사람 값은 AniList 캐릭터 번호로 붙는다.
    from adapters.base import Provenance
    from pipeline.collect.assets import (
        ASSET_COLLECTED,
        REVEAL_INHERIT_REALNAME,
        ImageAsset,
        PortraitRevealOverride,
    )
    from pipeline.collect.store import InMemoryCollectStore
    from pipeline.extract.store import InMemoryDeltaStore
    from pipeline.store_bridge import MaterializeRepositoryBridge, ProcessTables
    from pipeline.subtitle.store_memory import InMemorySubtitleStore
    from registry.store import InMemoryRegistryStore

    collect = InMemoryCollectStore()
    for ref, revision in (
        ("18:character:emilia", "88572"),
        ("18:character:satella", "88573"),
        ("18:character:x", "r0"),
    ):
        collect.put_image_asset(
            _ANIME,
            ImageAsset(
                entity_ref=ref,
                s3_key=f"character/18/{revision}.img",
                reveal=REVEAL_INHERIT_REALNAME,
                first_seen_ordinal=None,
                provenance=Provenance(source="anilist", revision=revision),
                identity_suspect=True,
                state=ASSET_COLLECTED,
            ),
        )
    collect.put_portrait_override(_ANIME, PortraitRevealOverride(cast_id="88572", reveal_from=1))
    collect.put_portrait_override(
        _ANIME, PortraitRevealOverride(cast_id="88573", reveal_from=None, hidden=True)
    )
    bridge = MaterializeRepositoryBridge(
        delta_store=InMemoryDeltaStore(),
        registry=InMemoryRegistryStore(),
        collect=collect,
        process=ProcessTables(),
        subtitle=InMemorySubtitleStore(),
        ordinals=lambda _a: [1, 2, 3],
        blocks=(),
    )

    rows = {r.entity_id: (r.cast_id, r.reveal_override, r.hidden) for r in bridge.assets(_ANIME)}

    assert rows == {
        "18:character:emilia": ("88572", 1, False),
        "18:character:satella": ("88573", None, True),
        "18:character:x": (None, None, False),
    }


def test_designation_beats_the_direct_key_of_a_same_spelling_row() -> None:
    # 사테라 노드(키 철자 = 질투의 마녀 행)를 Emilia 행으로 지정하면 마녀 그림이 아니라 Emilia 그림이다.
    names = [entity_name(_WITCH_NODE, "Satella", reveal=1, lang="en", anime_id=_ANIME)]
    assets = [_image(_WITCH_NODE, reveal=1, cast_id="88573"), _image(_EMILIA, reveal=1, cast_id="88572")]
    gate = _gate({_WITCH_NODE: "88572"}, {_WITCH_NODE: ("Satella",)})

    image = _image_at(1, assets=assets, gate=gate, names=names, entity_id=_WITCH_NODE)

    assert image == f"character/18/{_EMILIA}.img"


def test_signal_rows_report_unmatched_even_when_the_gate_is_off() -> None:
    # 대조율이 낮아 게이트가 꺼진 작품도 짝이 없으면 초상이 없다 — 신호는 게이트 발동과 무관하다.
    gate = build_cast_gate([_EMILIA_ROW, _WITCH_ROW], {_EMILIA: ("Emilia", "Satella")}, min_match_ratio=0.99)
    [row] = cast_gate_entities(_repo([]), _ANIME, gate, {_EMILIA})

    assert gate.active is False
    assert row.unmatched is True
