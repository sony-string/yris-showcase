"""등장인물 결정 6종 적재·취소 계약 — 인메모리 기판(FDH-355 SPEC-identity-gg §3.1·§3.2).

인메모리 기판은 형태·사유·대기 중복·작품 번호만 거울로 둔다. 대상 상태(순환·가면↔본명·대표 여부·출연
목록 행)는 레지스트리를 보는 SQL 적재 함수 몫이라 `test_pg_character_identity.py`가 본다.
"""

from __future__ import annotations

from datetime import UTC, datetime

import pytest
from contracts import enums

from tests.support.publish_fixtures import make_contract_store

_AT = datetime(2026, 11, 1, 9, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_ANIME = 18
_EMILIA = "18:character:emilia"
_SATELLA = "18:character:satella"
_REASON = "1~3화 「사테라」는 에밀리아의 가명이다"

_VALID = [
    ("entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA}),
    ("entity_unmerge", {"entity_id": _SATELLA}, None),
    ("cast_designate", {"entity_id": _EMILIA}, {"cast_id": "88572"}),
    ("cast_designate", {"entity_id": _EMILIA}, {"cast_id": "none"}),
    ("cast_designate_clear", {"entity_id": _EMILIA}, None),
    ("portrait_reveal", {"anime_id": _ANIME, "cast_id": "88572"}, {"reveal_from": 1}),
    ("portrait_reveal", {"anime_id": _ANIME, "cast_id": "88572"}, {"hidden": True}),
    ("portrait_reveal_clear", {"anime_id": _ANIME, "cast_id": "88572"}, None),
]


def _enqueue(store, command_type, target_key, correction=None, reason=_REASON):
    return store.enqueue_review_command(
        command_type, target_key, correction, actor_name=_ACTOR, reason=reason, at=_AT
    )


@pytest.mark.parametrize(
    ("command_type", "target_key", "correction"),
    _VALID,
    ids=[
        "merge",
        "unmerge",
        "designate",
        "designate_none",
        "designate_clear",
        "reveal_from",
        "reveal_hidden",
        "reveal_clear",
    ],
)
def test_identity_command_valid_shape_lands_in_the_anime_queue(command_type, target_key, correction) -> None:
    # 엔티티 대상엔 anime_id가 없다 — 엔티티 id 앞자리로 작품 큐에 잡혀야 다음 잡이 소화한다.
    store, jobs = make_contract_store()

    command_id = _enqueue(store, command_type, target_key, correction)

    assert [c.command_id for c in jobs.unfulfilled_commands(_ANIME)] == [command_id]
    assert store.command_audit(command_id)["reason"] == _REASON


@pytest.mark.parametrize("reason", [None, "", "   ", "　\t"], ids=["none", "empty", "spaces", "ideographic"])
def test_identity_command_blank_reason_is_rejected_with_the_shape_prefix(reason) -> None:
    store, jobs = make_contract_store()

    with pytest.raises(enums.ContractEnumError, match=f"^{enums.IDENTITY_SHAPE_PREFIX}"):
        _enqueue(store, "entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA}, reason=reason)

    assert jobs.unfulfilled_commands(_ANIME) == []


@pytest.mark.parametrize(
    ("command_type", "target_key", "correction"),
    [
        ("entity_merge", {"entity_id": "satella"}, {"into": _EMILIA}),
        ("entity_merge", {"entity_id": "18:term:satella"}, {"into": _EMILIA}),
        ("entity_merge", {"entity_id": _SATELLA}, {"into": "emilia"}),
        ("entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA, "lock": True}),
        ("entity_merge", {"entity_id": _SATELLA}, None),
        ("entity_unmerge", {"entity_id": _SATELLA}, {"into": _EMILIA}),
        ("cast_designate", {"entity_id": _EMILIA}, {"cast_id": 88572}),
        ("cast_designate", {"entity_id": _EMILIA}, {"cast_id": "Emilia"}),
        ("cast_designate_clear", {"entity_id": _EMILIA}, {"cast_id": "88572"}),
        ("portrait_reveal", {"anime_id": _ANIME, "cast_id": 88572}, {"reveal_from": 1}),
        ("portrait_reveal", {"anime_id": True, "cast_id": "88572"}, {"reveal_from": 1}),
        ("portrait_reveal", {"anime_id": _ANIME, "cast_id": "88572"}, {"reveal_from": 0}),
        ("portrait_reveal", {"anime_id": _ANIME, "cast_id": "88572"}, {"reveal_from": True}),
        ("portrait_reveal", {"anime_id": _ANIME, "cast_id": "88572"}, {"reveal_from": 2**31}),
        ("portrait_reveal", {"anime_id": _ANIME, "cast_id": "88572"}, {"hidden": False}),
        ("portrait_reveal", {"anime_id": _ANIME, "cast_id": "88572"}, {"reveal_from": 3, "hidden": True}),
        ("portrait_reveal", {"anime_id": _ANIME, "cast_id": "88572"}, None),
        ("portrait_reveal_clear", {"anime_id": _ANIME, "cast_id": "88572"}, {"hidden": True}),
    ],
    ids=[
        "merge_bare_id",
        "merge_term_kind",
        "merge_into_bare",
        "merge_extra_key",
        "merge_no_correction",
        "unmerge_with_correction",
        "designate_int_cast",
        "designate_name_cast",
        "designate_clear_with_correction",
        "reveal_int_cast",
        "reveal_bool_anime",
        "reveal_zero",
        "reveal_bool_episode",
        "reveal_over_int4",
        "reveal_hidden_false",
        "reveal_both_keys",
        "reveal_no_correction",
        "reveal_clear_with_correction",
    ],
)
def test_identity_command_shape_violation_is_rejected_with_the_shape_prefix(
    command_type, target_key, correction
) -> None:
    store, jobs = make_contract_store()

    with pytest.raises(enums.ContractEnumError, match=f"^{enums.IDENTITY_SHAPE_PREFIX}"):
        _enqueue(store, command_type, target_key, correction)

    assert jobs.unfulfilled_commands(_ANIME) == []


def test_identity_command_same_family_pending_on_same_target_is_refused_with_its_id() -> None:
    # 다른 어드민의 결정을 모르고 덮지 않게 — 묶기 대기 중이면 같은 엔티티의 풀기도 막힌다(PRD SD-9).
    store, _ = make_contract_store()
    first = _enqueue(store, "entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA})

    with pytest.raises(enums.ContractEnumError) as caught:
        _enqueue(store, "entity_unmerge", {"entity_id": _SATELLA})

    assert str(caught.value) == f"{enums.IDENTITY_PENDING_PREFIX} {first}"


def test_identity_command_other_family_or_other_target_may_wait_together() -> None:
    # 시안 시나리오 1 — 출연 지정과 초상 공개 회차는 계열이 달라 함께 대기한다.
    store, jobs = make_contract_store()

    _enqueue(store, "cast_designate", {"entity_id": _EMILIA}, {"cast_id": "88572"})
    _enqueue(store, "portrait_reveal", {"anime_id": _ANIME, "cast_id": "88572"}, {"reveal_from": 1})
    _enqueue(store, "entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA})
    _enqueue(store, "portrait_reveal", {"anime_id": _ANIME, "cast_id": "88573"}, {"hidden": True})

    assert len(jobs.unfulfilled_commands(_ANIME)) == 4


def test_identity_command_canceled_pending_frees_the_family_slot() -> None:
    store, _ = make_contract_store()
    first = _enqueue(store, "cast_designate", {"entity_id": _EMILIA}, {"cast_id": "88572"})

    store.cancel_review_command(first, "잘못 고름", actor_name=_ACTOR, at=_AT)

    assert _enqueue(store, "cast_designate", {"entity_id": _EMILIA}, {"cast_id": "88573"}) != first


@pytest.mark.parametrize("reason", [None, " "], ids=["none", "blank"])
def test_identity_command_cancel_requires_a_reason(reason) -> None:
    store, jobs = make_contract_store()
    command_id = _enqueue(store, "entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA})

    with pytest.raises(enums.ContractEnumError, match=f"^{enums.IDENTITY_SHAPE_PREFIX}"):
        store.cancel_review_command(command_id, reason, actor_name=_ACTOR, at=_AT)

    assert [c.command_id for c in jobs.unfulfilled_commands(_ANIME)] == [command_id]


def test_identity_command_cancel_after_fulfillment_points_to_the_opposite_decision() -> None:
    # 반영 뒤엔 가이드가 이미 바뀌었다 — 취소가 아니라 반대 결정으로 남긴다(PRD SD-3).
    store, jobs = make_contract_store()
    command_id = _enqueue(store, "entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA})
    jobs.mark_command_fulfilled(command_id, _AT)

    with pytest.raises(enums.ContractEnumError, match=f"^{enums.IDENTITY_REJECT_PREFIX}.*반대 결정"):
        store.cancel_review_command(command_id, "늦음", actor_name=_ACTOR, at=_AT)


def test_identity_command_recancel_is_idempotent_without_a_reason() -> None:
    store, _ = make_contract_store()
    command_id = _enqueue(store, "entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA})
    store.cancel_review_command(command_id, "잘못 고름", actor_name=_ACTOR, at=_AT)

    assert store.cancel_review_command(command_id, None, actor_name=_ACTOR, at=_AT) is True


def test_identity_command_families_pair_each_decision_with_its_clear() -> None:
    assert set(enums.IDENTITY_COMMAND_TYPES) <= set(enums.COMMAND_TYPES)
    for command_type, family in enums.IDENTITY_COMMAND_FAMILIES.items():
        assert command_type in family
        assert enums.IDENTITY_COMMAND_FAMILIES[family[0]] == enums.IDENTITY_COMMAND_FAMILIES[family[1]]
