"""가림 결과 형태 — 기계 필드 제외·공개된 짧은 이름 대체·별칭 비우기."""

from __future__ import annotations

import pytest
from gates.name_exposure import mask_text
from pipeline.materialize.gates import (
    MaskedSurfaces,
    _mask_leaf,
    apply_gate1,
    apply_gate2,
    clear_masked_name_fields,
    grounded_surfaces,
    masked_name_surfaces,
    payload_text,
)
from pipeline.materialize.models import EntityNameRow, GlossaryRow, NameSource
from pipeline.materialize.node import machine_paths
from pipeline.process.models import NamePolicyRow

A = 3


def _name(eid, surface, reveal, *, lang="en", owner="", surface_en=""):
    return EntityNameRow(entity_id=eid, anime_id=A, lang=lang, surface=surface,
                         reveal_episode=reveal, name_key=owner, surface_en=surface_en)


def _pol(key, surface, reveal, surfaces=(), source=NameSource.REGISTRY):
    return NamePolicyRow(anime_id=A, name_key=key, surface=surface, reveal_start=reveal,
                         source=source, surfaces=tuple(surfaces) or (surface,))


LEVI_POLICY = [
    _pol("3:character:levi", "Levi", 4),
    _pol("3:character:levi-ackermann", "Levi Ackermann", 49),
    _pol("리바이 아커만", "리바이 아커만", 49, ("Levi Ackerman", "리바이 아커만"), NameSource.ROSTER),
]
LEVI_EN = [_name("3:character:levi", "Levi", 4),
           _name("3:character:levi", "Levi Ackermann", 49, owner="3:character:levi-ackermann")]
LEVI_KO = [_name("3:character:levi", "리바이", 4, lang="ko", surface_en="Levi"),
           _name("3:character:levi", "리바이 아커만", 49, lang="ko",
                 owner="3:character:levi-ackermann", surface_en="Levi Ackermann")]


def _g1(text, policy, n, names=(), glossary=()):
    ms = masked_name_surfaces(policy, n, entity_names=list(names), glossary_rows=list(glossary))
    return apply_gate1({"d": text}, masked_surfaces=ms).payload["d"]


def test_image_key_is_not_masked_but_prose_is():
    policy = [_pol("3:character:falco-grice", "Falco Grice", 61)]
    payload = {"characters": [{"name": "Falco", "alias": "Falco", "description": "Falco Grice trains.",
                               "image": "character/3/3:character:falco-grice.228dfab534346981.img"}],
               "imageMode": "image"}
    ms = masked_name_surfaces(policy, 60)
    out = apply_gate1(payload, masked_surfaces=ms, skip_paths=machine_paths("character-graph")).payload
    assert out["characters"][0]["image"].endswith("falco-grice.228dfab534346981.img")
    assert out["characters"][0]["description"] == "[???] trains."
    assert "falco-grice" not in payload_text(payload, skip_paths=machine_paths("character-graph"))


def test_machine_paths_exclude_name_fields():
    paths = machine_paths("character-graph")
    assert "characters.image" in paths
    assert "characters.name" not in paths and "characters.alias" not in paths
    assert "characters.relations.characterName" not in paths
    assert machine_paths("timeline") == frozenset()


@pytest.mark.parametrize(
    ("text", "expected"),
    [
        ("interrogated by Erwin Smith and Levi Ackermann. Levi decides.",
         "interrogated by Erwin Smith and Levi. Levi decides."),
        ("Levi Ackermann's squad waits.", "Levi's squad waits."),
        ("Levi and Mikasa Ackermann fight.", "Levi and Mikasa Ackermann fight."),
    ],
)
def test_full_name_falls_back_to_revealed_short_name(text, expected):
    assert _g1(text, LEVI_POLICY, 14, LEVI_EN) == expected


def test_after_reveal_nothing_changes():
    text = "Erwin Smith and Levi Ackermann."
    assert _g1(text, LEVI_POLICY, 49, LEVI_EN) == text


@pytest.mark.parametrize(
    ("translated", "expected"),
    [
        ("엘빈 스미스와 리바이 아커만에게 심문을 받는다.", "엘빈 스미스와 리바이에게 심문을 받는다."),
        ("리바이 아커만은 엘런을 맡는다.", "리바이는 엘런을 맡는다."),
        ("리바이 아커만이 나선다.", "리바이가 나선다."),
        ("리바이 아커만과 한지", "리바이와 한지"),
    ],
)
def test_korean_gate2_falls_back_with_particle(translated, expected):
    core = {"d": "Erwin Smith and Levi Ackermann."}
    ms = masked_name_surfaces(LEVI_POLICY, 14, entity_names=LEVI_KO)
    out = apply_gate2({"d": translated}, masked_surfaces=grounded_surfaces(ms, payload_text(core)),
                      source_text=payload_text(core)).payload["d"]
    assert out == expected


def test_no_registry_link_keeps_mask():
    policy = [
        _pol("3:character:levi", "Levi", 4),
        _pol("리바이 아커만", "리바이 아커만", 49, ("Levi Ackermann", "리바이 아커만"), NameSource.ROSTER),
    ]
    names = [_name("3:character:levi", "Levi", 4)]
    assert _g1("Smith and Levi Ackermann.", policy, 14, names) == "Smith and [???]."


def test_glossary_mislink_never_supplies_another_persons_name():
    policy = [_pol("3:character:eren-jaeger", "Eren Jaeger", 1),
              _pol("에렌 크루거", "에렌 크루거", 57, ("Eren Kruger", "에렌 크루거"), NameSource.ROSTER)]
    names = [_name("3:character:eren-jaeger", "Eren", 1, owner="3:character:eren"),
             _name("3:character:eren-jaeger", "Eren Jaeger", 1)]
    glossary = [GlossaryRow(entity_id="3:character:eren-jaeger", anime_id=A, lang="ko",
                            surface_en="Eren Kruger", display_ko="에렌 크루거")]
    out = _g1("The Owl, Eren Kruger, meets Grisha.", policy, 30, names, glossary)
    assert out == "The Owl, [???], meets Grisha."


def test_unrevealed_short_name_is_not_used():
    policy = [
        _pol("3:character:historia-reiss", "Historia Reiss", 38),
        _pol("3:character:historia", "Historia", 30),
    ]
    names = [_name("3:character:christa", "Historia Reiss", 38, owner="3:character:historia-reiss"),
             _name("3:character:christa", "Historia", 30, owner="3:character:historia")]
    assert _g1("Historia Reiss", policy, 20, names) == "[???]"
    assert _g1("Historia Reiss", policy, 33, names) == "Historia"


def test_no_fallback_is_byte_identical_to_mask_text():
    policy = [_pol("3:character:attack-titan", "Attack Titan", 58, ("Attack Titan", "진격의 거인"))]
    text = "to brutally attack and slaughter other Titans; the Attack Titan roars"
    ms = masked_name_surfaces(policy, 7, entity_names=LEVI_EN)
    assert ms.fallbacks == ()
    assert apply_gate1({"d": text}, masked_surfaces=ms).payload["d"] == mask_text(text, list(ms.prose))[0]


def test_alias_only_mask_is_cleared_name_left():
    payload = {"characters": [{"name": "Christa Lenz", "alias": "[???]"}, {"name": "[???]", "alias": "x"}]}
    out, changed = clear_masked_name_fields(payload)
    assert changed
    assert out["characters"][0]["alias"] == ""
    assert out["characters"][1]["name"] == "[???]"
    assert clear_masked_name_fields({"characters": [{"name": "A", "alias": "[???] 목사"}]})[1] is False


def test_masked_surfaces_without_fallbacks_equal_old_shape():
    ms = MaskedSurfaces(prose=("Levi Ackermann",))
    assert ms.grounded_in("nothing").fallbacks == ()


def test_fallback_path_keeps_name_case_check():
    prose = ("Levi Ackermann", "Attack Titan")
    axes = MaskedSurfaces(
        prose=prose, groups=(prose,), fallbacks=(("Levi Ackermann", "Levi"),)
    )
    text = "Erwin Smith and Levi Ackermann watch a Titan attack and kill other Titans."
    out, _ = _mask_leaf(text, axes)
    assert out == "Erwin Smith and Levi watch a Titan attack and kill other Titans."


def test_disguise_name_in_scope_blocks_fallback():
    axes = MaskedSurfaces(
        prose=("Zeke Yeager",),
        groups=(("Zeke Yeager",),),
        fallbacks=(("Zeke Yeager", "Zeke"),),
        fallback_guards=(("Zeke Yeager", ("Beast Titan",)),),
    )
    assert _mask_leaf("The Beast Titan, Zeke Yeager, smiles.", axes)[0] == "The Beast Titan, [???], smiles."
    assert _mask_leaf("Zeke Yeager smiles.", axes)[0] == "Zeke smiles."


def test_disguise_guard_from_registry_alias_link_without_cast():
    policy = [
        _pol("3:character:zeke", "Zeke", 31),
        _pol("3:character:zeke-yeager", "Zeke Yeager", 67),
        _pol("3:character:beast-titan", "Beast Titan", 25),
    ]
    names = [
        _name("3:character:zeke", "Zeke", 31),
        _name("3:character:zeke", "Zeke Yeager", 67, owner="3:character:zeke-yeager"),
        EntityNameRow(entity_id="3:character:beast-titan", anime_id=A, lang="en",
                      surface="Beast Titan", reveal_episode=25, alias_of="3:character:zeke"),
    ]
    ms = masked_name_surfaces(policy, 40, entity_names=names)
    assert dict(ms.fallbacks) == {"Zeke Yeager": "Zeke"}
    assert dict(ms.fallback_guards) == {"Zeke Yeager": ("Beast Titan",)}
    # 같은 대표로 병합된 이름(리바이의 전체 이름)은 제 이름이라 가드가 서지 않는다.
    levi = masked_name_surfaces(LEVI_POLICY, 14, entity_names=LEVI_EN)
    assert levi.fallback_guards == ()


def test_slug_still_grounds_translation_check():
    axes = MaskedSurfaces(prose=("Pieck", "피크"), structural=(), groups=(("Pieck", "피크"),))
    assert axes.grounded_in("character/3/3:character:pieck.228d.img").prose == ("Pieck", "피크")


def test_parallel_phrase_picks_nearest_head():
    out, _ = mask_text(
        "the Armored and Colossal Titans became Titan shifters.", ["Armored Titan", "Colossal Titan"]
    )
    assert out == "the [???] and [???] became Titan shifters."
