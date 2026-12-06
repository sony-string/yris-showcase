"""등장인물 결정 소화기 — 사람 값 자리에 적고 전체 재검사·기계 원인을 남긴다(SPEC-FDH-355-identity-gg).

소화기는 값 한 자리만 쓴다. 그 값을 출연 게이트·초상이 따르는 것은 `test_cast_designation.py`·
`test_portrait_override.py`가, 나누기 2종은 `test_entity_split.py`가 본다.
"""

from __future__ import annotations

import uuid

import pytest
from contracts import enums
from contracts.succession import ChangeCause
from orchestration.increment import IMMEDIATE_FULFILLMENT_TYPES
from orchestration.store import ReviewCommand
from pipeline.assembly import RematerializeLedger
from pipeline.collect.assets import PortraitRevealOverride
from pipeline.collect.store import InMemoryCollectStore
from pipeline.extract.vocab import Lane
from pipeline.identity_commands import (
    IDENTITY_DECISION,
    IDENTITY_DECISION_CAUSE,
    build_identity_digesters,
)
from registry.entity import EntityKind, EntityName, EntityRecord
from registry.store import InMemoryRegistryStore

from tests.support.publish_fixtures import node_context

_ANIME = 18
_EMILIA = "18:character:emilia"
_SATELLA = "18:character:satella"
_PUCK = "18:character:puck"


def _registry() -> InMemoryRegistryStore:
    registry = InMemoryRegistryStore()
    for entity_id in (_EMILIA, _SATELLA, _PUCK):
        registry.upsert_entity(
            EntityRecord(
                entity_id=entity_id, kind=EntityKind.CHARACTER, anime_id=_ANIME, origin_lane=Lane.CANON
            )
        )
    return registry


def _rig(registry: InMemoryRegistryStore | None = None):
    registry = registry or _registry()
    collect = InMemoryCollectStore()
    ledger = RematerializeLedger()
    digesters = build_identity_digesters(registry=registry, collect=collect, ledger=ledger)
    return registry, collect, ledger, digesters


def _command(command_type: str, target_key: dict, correction: dict | None = None) -> ReviewCommand:
    return ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=_ANIME,
        command_type=command_type,
        target_key=target_key,
        correction=correction,
    )


def _digest(digesters, command: ReviewCommand) -> bool:
    return digesters[command.command_type](command, node_context(_ANIME))


def _swept(ledger: RematerializeLedger) -> bool:
    return ledger.full_sweep_reasons == [IDENTITY_DECISION] and ledger.causes == [
        ChangeCause.from_kind(IDENTITY_DECISION_CAUSE)
    ]


def test_identity_digesters_cover_every_identity_type_and_defer_fulfillment() -> None:
    # 모든 유형에 파급(재물질화)이 걸려 있다 — 즉시 완료면 물질화 전에 잡이 죽어도 반영된 것처럼 닫힌다.
    *_, digesters = _rig()

    assert set(digesters) == set(enums.IDENTITY_COMMAND_TYPES)
    assert not set(digesters) & IMMEDIATE_FULFILLMENT_TYPES


def test_identity_decision_cause_is_not_a_human_resolution() -> None:
    # 결정 하나가 그 인물이 실린 관계도 전부를 바꾼다 — 다시 만든 뷰는 재승인을 거친다(승계 닫힘).
    assert ChangeCause.from_kind(IDENTITY_DECISION_CAUSE).human_resolved is False


def test_merge_digest_writes_an_admin_edge_locks_it_and_requests_a_sweep() -> None:
    registry, _, ledger, digesters = _rig()

    assert _digest(digesters, _command("entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA}))

    assert registry.identity(_ANIME).canonical(_SATELLA) == _EMILIA
    assert registry._redirects[_SATELLA] == (_EMILIA, "admin")
    assert _SATELLA in registry.locked_entities(_ANIME)
    assert _swept(ledger)


def test_merge_digest_overwrites_an_existing_reconcile_edge() -> None:
    # 정합의 `set_redirect`는 간선이 있으면 쓰지 않는다 — 어드민 묶기는 그 간선을 고쳐 쓴다.
    registry = _registry()
    assert registry.set_redirect(_SATELLA, _PUCK, origin="reconcile")
    registry, _, _, digesters = _rig(registry)

    assert _digest(digesters, _command("entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA}))

    assert registry.identity(_ANIME).canonical(_SATELLA) == _EMILIA


def test_merge_digest_twice_gives_the_same_result() -> None:
    registry, _, _, digesters = _rig()
    command = _command("entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA})

    assert _digest(digesters, command)
    assert _digest(digesters, command)

    assert registry.redirects(_ANIME) == {_SATELLA: _EMILIA}


def test_merge_digest_refuses_a_cycle_made_after_enqueue_and_leaves_no_trace() -> None:
    # 적재 뒤 무리 구성이 바뀌었다(에밀리아가 사테라로 묶임) — 그 명령만 소화 실패로 남는다.
    registry = _registry()
    assert registry.set_redirect(_EMILIA, _SATELLA, origin="reconcile")
    registry, _, ledger, digesters = _rig(registry)

    assert not _digest(digesters, _command("entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA}))

    assert registry.redirects(_ANIME) == {_EMILIA: _SATELLA}
    assert ledger.full_sweep_reasons == []
    assert ledger.causes == []


def test_merge_digest_refuses_a_mask_and_its_real_name() -> None:
    # 가면 노드에 본명이 드러나는 묶기 — 본명 이름의 `mask_of`가 가면 엔티티를 가리킨다.
    registry = _registry()
    registry.upsert_name(
        EntityName(
            entity_id=_EMILIA, display_name="Emilia", reveal_episode=3, is_real_name=True, mask_of=_SATELLA
        )
    )
    registry, _, ledger, digesters = _rig(registry)

    assert not _digest(digesters, _command("entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA}))

    assert registry.redirects(_ANIME) == {}
    assert ledger.full_sweep_reasons == []


@pytest.mark.parametrize(
    "correction",
    [None, {}, {"into": 7}, {"into": "18:character:nobody"}],
    ids=["none", "empty", "not_str", "missing_target"],
)
def test_merge_digest_without_a_valid_target_is_not_digested(correction) -> None:
    registry, _, ledger, digesters = _rig()

    assert not _digest(digesters, _command("entity_merge", {"entity_id": _SATELLA}, correction))

    assert registry.redirects(_ANIME) == {}
    assert ledger.full_sweep_reasons == []


def test_unmerge_digest_clears_the_edge_and_keeps_the_lock() -> None:
    # 푼 묶음은 정합이 다시 묶지 않는다(PRD FR-4) — 잠금이 그 표시다.
    registry, _, ledger, digesters = _rig()
    _digest(digesters, _command("entity_merge", {"entity_id": _SATELLA}, {"into": _EMILIA}))

    assert _digest(digesters, _command("entity_unmerge", {"entity_id": _SATELLA}))

    assert registry.redirects(_ANIME) == {}
    assert _SATELLA in registry.locked_entities(_ANIME)
    assert not registry.set_redirect(_SATELLA, _EMILIA, origin="reconcile")
    assert _swept(ledger)


@pytest.mark.parametrize("cast_id", ["88572", "none"], ids=["row", "none"])
def test_designate_digest_writes_the_designation(cast_id) -> None:
    registry, _, ledger, digesters = _rig()

    assert _digest(digesters, _command("cast_designate", {"entity_id": _EMILIA}, {"cast_id": cast_id}))

    assert registry.cast_designations(_ANIME) == {_EMILIA: cast_id}
    assert _swept(ledger)


def test_designate_clear_digest_removes_the_designation() -> None:
    registry, _, _, digesters = _rig()
    registry.set_cast_designation(_EMILIA, "88572")

    assert _digest(digesters, _command("cast_designate_clear", {"entity_id": _EMILIA}))

    assert registry.cast_designations(_ANIME) == {}


def test_designate_digest_on_a_missing_entity_is_not_digested() -> None:
    _, _, ledger, digesters = _rig()

    assert not _digest(
        digesters, _command("cast_designate", {"entity_id": "18:character:nobody"}, {"cast_id": "1"})
    )

    assert ledger.full_sweep_reasons == []


@pytest.mark.parametrize(
    ("correction", "expected"),
    [
        ({"reveal_from": 1}, PortraitRevealOverride(cast_id="88572", reveal_from=1)),
        ({"hidden": True}, PortraitRevealOverride(cast_id="88572", reveal_from=None, hidden=True)),
    ],
    ids=["from_1", "hidden"],
)
def test_reveal_digest_writes_the_override(correction, expected) -> None:
    _, collect, ledger, digesters = _rig()
    target = {"anime_id": _ANIME, "cast_id": "88572"}

    assert _digest(digesters, _command("portrait_reveal", target, correction))

    assert collect.portrait_overrides(_ANIME) == {"88572": expected}
    assert _swept(ledger)


@pytest.mark.parametrize(
    "correction",
    [None, {"reveal_from": 0}, {"reveal_from": True}, {"hidden": False}],
    ids=["none", "zero", "bool", "hidden_false"],
)
def test_reveal_digest_with_an_invalid_value_is_not_digested(correction) -> None:
    _, collect, ledger, digesters = _rig()

    assert not _digest(
        digesters, _command("portrait_reveal", {"anime_id": _ANIME, "cast_id": "88572"}, correction)
    )

    assert collect.portrait_overrides(_ANIME) == {}
    assert ledger.full_sweep_reasons == []


def test_reveal_clear_digest_is_idempotent() -> None:
    # 다시 소화할 때는 이미 지워져 있다 — 결과가 같으니 성공이다.
    _, collect, ledger, digesters = _rig()
    collect.put_portrait_override(_ANIME, PortraitRevealOverride(cast_id="88572", reveal_from=5))
    command = _command("portrait_reveal_clear", {"anime_id": _ANIME, "cast_id": "88572"})

    assert _digest(digesters, command)
    assert _digest(digesters, command)

    assert collect.portrait_overrides(_ANIME) == {}
    assert _swept(ledger)
