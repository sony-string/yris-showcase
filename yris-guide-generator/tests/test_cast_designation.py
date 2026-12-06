"""출연 게이트가 사람이 정한 출연 목록 짝을 따른다(FDH-355 SPEC-identity-gg 「출연 게이트가 지정을 따름」).

리제로 실측 모양: 에밀리아 무리의 이름 「Emilia」·「Satella」가 출연 목록 두 행(Emilia · 질투의 마녀
Satella)에 함께 맞아 자동 대조가 짝을 못 정한다. 지정은 그 애매함을 사람이 푼 값이다.
"""

from __future__ import annotations

from pipeline.cast import (
    MATCH_PATH_ADMIN,
    MATCH_REAL,
    CastMember,
    build_cast_gate,
    members_from_rows,
)

_EMILIA = "18:character:emilia"
_SATELLA_NODE = "18:character:satella"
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
_EXTRA_ROW = CastMember(
    entity_ref="18:character:guard", name_full="Guard", role="BACKGROUND", anilist_id="90001"
)
_SURFACES = {_EMILIA: ("Emilia", "Satella")}


def _gate(designations=None, members=(_EMILIA_ROW, _WITCH_ROW), surfaces=None):
    return build_cast_gate(
        list(members), surfaces or _SURFACES, min_match_ratio=0.0, designations=designations
    )


def test_ambiguous_group_stays_unmatched_and_lists_both_rows_as_candidates() -> None:
    gate = _gate()

    assert gate.match_of(_EMILIA) is None
    assert [m.anilist_id for m in gate.candidates[_EMILIA]] == ["88572", "88573"]
    assert gate.unmatched([_EMILIA]) == (_EMILIA,)


def test_designation_becomes_an_admin_real_match_ahead_of_auto_matching() -> None:
    gate = _gate({_EMILIA: "88572"})

    match = gate.match_of(_EMILIA)
    assert match is not None
    assert (match.member.anilist_id, match.kind, match.path) == ("88572", MATCH_REAL, MATCH_PATH_ADMIN)
    assert _EMILIA not in gate.candidates
    assert gate.unmatched([_EMILIA]) == ()
    assert gate.designated == frozenset({_EMILIA})


def test_designation_none_fixes_unmatched_without_the_signal() -> None:
    # 「해당 없음」 — 초상 없이 노드를 유지하고 출연 대조 실패에서 뺀다(PRD SD-5).
    gate = _gate({_EMILIA: "none"})

    assert gate.match_of(_EMILIA) is None
    assert gate.allows(_EMILIA) is True
    assert gate.unmatched([_EMILIA]) == ()
    assert _EMILIA not in gate.candidates
    assert gate.designated_none == frozenset({_EMILIA})


def test_designation_to_a_vanished_row_is_unmatched_with_the_signal_and_candidates() -> None:
    # 수집이 지정한 행을 지웠다 — 자동 대조로 돌아가지 않고 무매칭으로 둔다(지정 값은 남는다).
    gate = _gate({_EMILIA: "99999"})

    assert gate.match_of(_EMILIA) is None
    assert gate.designation_missing == frozenset({_EMILIA})
    assert gate.unmatched([_EMILIA]) == (_EMILIA,)
    assert [m.anilist_id for m in gate.candidates[_EMILIA]] == ["88572", "88573"]


def test_admin_match_to_a_background_row_keeps_the_node() -> None:
    # 단역 분류로 노드를 빼는 것은 자동 대조의 추측이다 — 사람이 그 행으로 정했으면 노드를 유지한다.
    surfaces = {"18:character:gate-keeper": ("Gate Keeper",)}
    auto = _gate(members=(_EXTRA_ROW,), surfaces={"18:character:guard": ("Guard",)})
    designated = _gate({"18:character:gate-keeper": "90001"}, members=(_EXTRA_ROW,), surfaces=surfaces)

    assert auto.allows("18:character:guard") is False
    assert designated.allows("18:character:gate-keeper") is True


def test_admin_match_outranks_an_exact_auto_match_on_the_same_row() -> None:
    # 묶이지 않은 두 인물이 같은 행에 맞으면 초상은 근거가 강한 한쪽만 받는다(PRD SD-6) — 사람 지정이
    # 가장 강하다.
    surfaces = {_EMILIA: ("Emilia",), "18:character:emilia-tan": ("Lia",)}
    gate = _gate({"18:character:emilia-tan": "88572"}, surfaces=surfaces)

    assert gate.match_of(_EMILIA).member.anilist_id == "88572"
    assert gate.match_of("18:character:emilia-tan").path == MATCH_PATH_ADMIN
    assert _EMILIA in gate.outranked
    assert "18:character:emilia-tan" not in gate.outranked


def test_designation_on_a_merged_member_is_ignored_in_favor_of_the_representative() -> None:
    # 게이트는 대표의 값만 쓴다 — 적재 함수가 대표 아닌 엔티티 지정을 거부하지만, 지정 뒤에 묶인 경우가
    # 남는다.
    gate = _gate({_SATELLA_NODE: "88573"})

    assert gate.match_of(_EMILIA) is None
    assert gate.designated == frozenset()


def test_rows_without_a_numeric_anilist_id_cannot_be_designated() -> None:
    class _Prov:
        def __init__(self, revision):
            self.revision = revision

    class _Row:
        def __init__(self, ref, revision):
            self.entity_ref, self.name_full, self.role = ref, "Emilia", "MAIN"
            self.alt_names, self.alt_spoiler_names = (), ()
            self.provenance = _Prov(revision)

    members = members_from_rows([_Row("18:character:emilia", "r0")])
    gate = _gate({_EMILIA: "r0"}, members=members)

    assert members[0].anilist_id is None
    assert gate.match_of(_EMILIA) is None
    assert gate.designation_missing == frozenset({_EMILIA})


def test_two_designations_to_the_same_row_are_equally_strong() -> None:
    # 묶이지 않은 두 인물을 같은 행에 지정 — 근거가 같아 어느 쪽도 밀리지 않는다. 화면이 지정 때
    # 경고한다(SD-6).
    surfaces = {_EMILIA: ("Emilia",), "18:character:lia": ("Lia",)}
    gate = _gate({_EMILIA: "88572", "18:character:lia": "88572"}, surfaces=surfaces)

    assert {gate.match_of(e).path for e in (_EMILIA, "18:character:lia")} == {MATCH_PATH_ADMIN}
    assert gate.outranked == frozenset()
