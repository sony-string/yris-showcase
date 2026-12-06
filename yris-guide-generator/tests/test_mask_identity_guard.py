"""짧은 이름 대체를 멈추는 정체 별칭 가드.

재료(출연 목록·명단 별칭 행·가면↔본명 링크 두 방향)와 범위(리프를 담은 가장 가까운 객체)를 본다.
"""

from __future__ import annotations

from pipeline.cast import MATCH_REAL, CastGate, CastMatch, CastMember
from pipeline.materialize.gates import (
    apply_gate1,
    apply_gate2,
    grounded_surfaces,
    masked_name_surfaces,
    payload_text,
)
from pipeline.materialize.models import EntityNameRow, NameSource
from pipeline.process.models import NamePolicyRow

A = 3
ZEKE = "3:character:zeke"


def _name(eid, surface, reveal, *, lang="en", owner="", surface_en="", alias_of=None):
    return EntityNameRow(entity_id=eid, anime_id=A, lang=lang, surface=surface, reveal_episode=reveal,
                         name_key=owner, surface_en=surface_en, alias_of=alias_of)


def _pol(key, surface, reveal, surfaces=(), source=NameSource.REGISTRY):
    return NamePolicyRow(anime_id=A, name_key=key, surface=surface, reveal_start=reveal, source=source,
                         surfaces=tuple(surfaces) or (surface,))


def _gate(rep, member):
    return CastGate(active=True, match_ratio=1.0, confident_total=1,
                    matched={rep: CastMatch(member=member, kind=MATCH_REAL)})


ZEKE_POLICY = [
    _pol(ZEKE, "Zeke", 31),
    _pol("3:character:zeke-yeager", "Zeke Yeager", 67),
    _pol("지크 예거", "지크 예거", None, ("Zeke Yeager", "지크 예거"), NameSource.ROSTER),
    _pol("짐승 거인", "짐승 거인", 25, ("Beast Titan", "짐승 거인"), NameSource.ROSTER),
]
ZEKE_EN = [_name(ZEKE, "Zeke", 31), _name(ZEKE, "Zeke Yeager", 67, owner="3:character:zeke-yeager")]
ZEKE_KO = [
    _name(ZEKE, "지크", 31, lang="ko", surface_en="Zeke"),
    _name(ZEKE, "지크 예거", 67, lang="ko", owner="3:character:zeke-yeager", surface_en="Zeke Yeager"),
]
# 로컬 진격거 출연 목록 그대로 — 본명 칸이 짧은 이름이고 전체 이름이 정체 별칭이다.
ZEKE_MEMBER = CastMember(entity_ref="zeke", name_full="Zeke", role="MAIN", alt_names=("Beast Titan",),
                         alt_spoiler_names=("Zeke Yeager",))


def _g1(payload, policy, n, names, *, gate=None):
    ms = masked_name_surfaces(policy, n, entity_names=list(names), cast_gate=gate)
    return apply_gate1(payload, masked_surfaces=ms).payload


def test_without_any_link_the_short_name_is_used():
    """재료가 하나도 없으면 가드가 없다 — 종전과 같이 대체한다(가드는 재료가 있어야 선다)."""
    ms = masked_name_surfaces(ZEKE_POLICY, 40, entity_names=ZEKE_EN)
    assert dict(ms.fallbacks) == {"Zeke Yeager": "Zeke"} and ms.fallback_guards == ()
    assert _g1({"d": "The Beast Titan, Zeke Yeager, smiles."}, ZEKE_POLICY, 40, ZEKE_EN)["d"] == (
        "The Beast Titan, Zeke, smiles."
    )


def test_cast_alias_of_the_same_person_blocks_the_short_name():
    gate = _gate(ZEKE, ZEKE_MEMBER)
    ms = masked_name_surfaces(ZEKE_POLICY, 40, entity_names=ZEKE_EN, cast_gate=gate)
    # 출연 목록 별칭 + 그 별칭의 명단 정책 행 한국어 표기. 대상 자신(정체 별칭 칸의 「Zeke Yeager」)은 빠진다.
    assert dict(ms.fallback_guards) == {"Zeke Yeager": ("Beast Titan", "짐승 거인")}
    out = _g1({"d": "The Beast Titan, Zeke Yeager, smiles."}, ZEKE_POLICY, 40, ZEKE_EN, gate=gate)
    assert out["d"] == "The Beast Titan, [???], smiles."
    assert _g1({"d": "Zeke Yeager smiles."}, ZEKE_POLICY, 40, ZEKE_EN, gate=gate)["d"] == "Zeke smiles."


def test_registry_link_in_the_convention_direction_counts():
    """등록 규약은 본명 행이 가면 엔티티를 가리킨다 — 이 방향 링크도 가드가 된다.

    종전엔 반대 방향만 읽었다. 두 방향 모두 같은 결합이다.
    """
    names = [
        _name(ZEKE, "Zeke", 31),
        _name(ZEKE, "Zeke Yeager", 67, owner="3:character:zeke-yeager", alias_of="3:character:beast-titan"),
        _name("3:character:beast-titan", "Beast Titan", 25),
    ]
    ms = masked_name_surfaces(ZEKE_POLICY, 40, entity_names=names)
    assert dict(ms.fallback_guards)["Zeke Yeager"][0] == "Beast Titan"
    reverse = [
        _name(ZEKE, "Zeke", 31),
        _name(ZEKE, "Zeke Yeager", 67, owner="3:character:zeke-yeager"),
        _name("3:character:beast-titan", "Beast Titan", 25, alias_of=ZEKE),
    ]
    assert "Beast Titan" in dict(masked_name_surfaces(ZEKE_POLICY, 40, entity_names=reverse).fallback_guards)[
        "Zeke Yeager"
    ]


def test_guard_scope_is_the_nearest_object_not_the_leaf():
    gate = _gate(ZEKE, ZEKE_MEMBER)
    events = {
        "events": [
            {"title": "The Beast Titan appears", "description": "Zeke Yeager throws rocks."},
            {"title": "Aftermath", "description": "Zeke Yeager retreats."},
        ]
    }
    out = _g1(events, ZEKE_POLICY, 40, ZEKE_EN, gate=gate)
    assert out["events"][0]["description"] == "[???] throws rocks."  # 형제 필드(제목)에 가면 이름
    assert out["events"][1]["description"] == "Zeke retreats."  # 다른 사건은 범위 밖
    graph = {
        "characters": [{"name": "Zeke Yeager", "alias": "Beast Titan"}, {"name": "Zeke Yeager", "alias": ""}]
    }
    nodes = _g1(graph, ZEKE_POLICY, 40, ZEKE_EN, gate=gate)["characters"]
    assert nodes[0]["name"] == "[???]" and nodes[1]["name"] == "Zeke"


def test_guard_scope_covers_nested_objects_of_the_item():
    """진영 이름과 구성원, 노드 이름과 관계 설명은 한 항목이다 — 하위 객체 리프도 항목 범위를 본다."""
    gate = _gate(ZEKE, ZEKE_MEMBER)
    battle = {
        "battle": [
            {"sides": [{"name": "Beast Titan", "forces": [{"members": ["Zeke Yeager"]}]}]},
            {"sides": [{"name": "Marley", "forces": [{"members": ["Zeke Yeager"]}]}]},
        ]
    }
    out = _g1(battle, ZEKE_POLICY, 40, ZEKE_EN, gate=gate)["battle"]
    assert out[0]["sides"][0]["forces"][0]["members"] == ["[???]"]
    assert out[1]["sides"][0]["forces"][0]["members"] == ["Zeke"]
    graph = {
        "characters": [
            {
                "name": "Beast Titan",
                "relations": [{"characterName": "Eren", "description": "Zeke Yeager waits."}],
            }
        ]
    }
    nodes = _g1(graph, ZEKE_POLICY, 40, ZEKE_EN, gate=gate)["characters"]
    assert nodes[0]["relations"][0]["description"] == "[???] waits."


def test_korean_lane_uses_the_roster_alias_row_notation():
    gate = _gate(ZEKE, ZEKE_MEMBER)
    core = {"d": "The Beast Titan, Zeke Yeager, smiles."}
    ms = masked_name_surfaces(ZEKE_POLICY, 40, entity_names=ZEKE_KO, cast_gate=gate)
    g2 = grounded_surfaces(ms, payload_text(core))
    blocked = apply_gate2({"d": "짐승 거인, 지크 예거가 웃는다."}, masked_surfaces=g2,
                          source_text=payload_text(core)).payload["d"]
    assert blocked == "짐승 거인, [???]가 웃는다."
    free = apply_gate2({"d": "지크 예거가 웃는다."}, masked_surfaces=g2, source_text=payload_text(core))
    assert free.payload["d"] == "지크가 웃는다."


# ── 대상 자신이 출연 목록의 정체 별칭인 경우 — 리바이·히스토리아는 막히지 않아야 한다 ─────────────
LEVI = "3:character:levi"
LEVI_POLICY = [
    _pol(LEVI, "Levi", 4),
    _pol("3:character:levi-ackermann", "Levi Ackermann", 49),
    _pol("리바이 아커만", "리바이 아커만", 49, ("Levi Ackerman", "리바이 아커만"), NameSource.ROSTER),
]
LEVI_EN = [_name(LEVI, "Levi", 4), _name(LEVI, "Levi Ackermann", 49, owner="3:character:levi-ackermann")]
LEVI_MEMBER = CastMember(
    entity_ref="levi", name_full="Levi", role="MAIN",
    alt_names=("Levi Heichou (リヴァイ兵長)", "Captain Levi", "Humanity's Strongest Soldier"),
    alt_spoiler_names=("Levi Ackerman (リヴァイ・アッカーマン)",),
)


def test_levi_full_name_that_is_itself_the_identity_alias_still_falls_back():
    gate = _gate(LEVI, LEVI_MEMBER)
    ms = masked_name_surfaces(LEVI_POLICY, 14, entity_names=LEVI_EN, cast_gate=gate)
    guards = dict(ms.fallback_guards)
    own = {"Levi Ackerman", "Levi Ackermann", "Captain Levi", "Levi Heichou", "リヴァイ・アッカーマン"}
    for surface, guard in guards.items():
        assert not own & set(guard), (surface, guard)
    text = "Eren is interrogated by Erwin Smith and Levi Ackermann. Captain Levi decides."
    out = _g1({"d": text}, LEVI_POLICY, 14, LEVI_EN, gate=gate)["d"]
    assert out == "Eren is interrogated by Erwin Smith and Levi. Captain Levi decides."


def test_historia_alias_node_is_not_blocked_by_her_own_names():
    christa = "3:character:christa"
    policy = [
        _pol("3:character:historia-reiss", "Historia Reiss", 38),
        _pol("3:character:historia", "Historia", 30),
    ]
    names = [
        _name(christa, "Christa Lenz", 1),
        _name(christa, "Historia Reiss", 38, owner="3:character:historia-reiss"),
        _name(christa, "Historia", 30, owner="3:character:historia"),
    ]
    member = CastMember(entity_ref="krista", name_full="Krista Lenz", role="MAIN",
                        alt_names=("Christa", "Cattle-Taming Goddess"),
                        alt_spoiler_names=("Historia Reiss (ヒストリア・レイス)",))
    gate = _gate(christa, member)
    node = {
        "characters": [{"name": "Christa Lenz", "alias": "Historia Reiss", "description": "Christa smiles."}]
    }
    out = _g1(node, policy, 33, names, gate=gate)["characters"][0]
    assert out["alias"] == "Historia"
    ms = masked_name_surfaces(policy, 33, entity_names=names, cast_gate=gate)
    assert dict(ms.fallback_guards) == {"Historia Reiss": ("Cattle-Taming Goddess",)}
