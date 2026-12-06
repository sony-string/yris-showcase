"""회차 기준 나누기 — 규칙·새 인물·민팅·소화기(FDH-355 SPEC-split 케이스 1~11).

리제로 모양: 에밀리아(대표) 무리의 `18:character:satella`(이름 「Satella」 1화~)를 14화 기준으로
나눈다. 13화까지 「Satella」는 에밀리아의 가명이고, 14화부터 「Satella」로 들어오는 사실은 새 인물
`…satella~14`에 실린다.
"""

from __future__ import annotations

import uuid
from datetime import UTC, datetime

import pytest
from contracts import enums
from contracts.succession import ChangeCause
from orchestration.job import EpisodeRange
from orchestration.store import ReviewCommand
from pipeline.assembly import RematerializeLedger
from pipeline.collect.store import InMemoryCollectStore
from pipeline.extract.node import ExtractNode
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import EntityKind, Lane
from pipeline.identity_commands import IDENTITY_DECISION, IDENTITY_DECISION_CAUSE, build_identity_digesters
from registry.entity import EntityName, EntityRecord
from registry.store import InMemoryRegistryStore

from tests.support.builders import make_spec
from tests.support.extract_builders import (
    DictSourceProvider,
    FakeStructuredClient,
    ListAxisProvider,
    blocks_const,
    cite,
    episode_axis,
    extraction_json,
    node_context,
    raw_delta,
)
from tests.support.publish_fixtures import make_contract_store
from tests.support.publish_fixtures import node_context as digest_context

_ANIME = 18
EMILIA = "18:character:emilia"
SATELLA = "18:character:satella"
WITCH = "18:character:witch-of-envy"
SPLIT = "18:character:satella~14"
_AT = datetime(2026, 11, 1, 9, 0, 0, tzinfo=UTC)
_LINES = ("Satella appears at the sanctuary.", "Emilia calls out to Subaru.")


def _registry() -> InMemoryRegistryStore:
    registry = InMemoryRegistryStore()
    for entity_id in (EMILIA, SATELLA, WITCH):
        registry.upsert_entity(
            EntityRecord(
                entity_id=entity_id, kind=EntityKind.CHARACTER, anime_id=_ANIME, origin_lane=Lane.CANON
            )
        )
    registry.upsert_name(
        EntityName(entity_id=EMILIA, display_name="Emilia", reveal_episode=3, is_real_name=True)
    )
    registry.upsert_name(EntityName(entity_id=SATELLA, display_name="Satella", reveal_episode=1))
    registry.upsert_name(EntityName(entity_id=WITCH, display_name="Witch of Envy", reveal_episode=14))
    assert registry.admin_merge(SATELLA, EMILIA)
    return registry


def _minted(registry: InMemoryRegistryStore, episode: int, name: str) -> str:
    """그 회차를 실제로 추출해 이름 하나가 어느 키로 민팅되는지 본다(스냅샷·민팅 전 경로)."""
    delta_store = InMemoryDeltaStore()
    node = ExtractNode(
        client=FakeStructuredClient(
            responses=[
                extraction_json(
                    deltas=[raw_delta(name=name, citations=[cite(1 if name == "Satella" else 2, name)])],
                    reasoning_citations=[cite(1, "Satella appears")],
                )
            ]
        ),
        retries=0,
        source=DictSourceProvider({(_ANIME, episode): _LINES}),
        axis=ListAxisProvider([episode_axis(episode)]),
        delta_store=delta_store,
        registry=registry,
        selected_blocks=blocks_const("character-graph"),
    )
    job = make_spec(anime_id=_ANIME, episode_range=EpisodeRange(start=episode, end=episode))
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    version = delta_store.active_version(_ANIME, episode, node.selected_blocks(job)[0])
    return version.facts[0].fold_key


# ── 적재 형태(케이스 1·2) ───────────────────────────────────────────
def test_split_enqueue_lands_in_its_own_family() -> None:
    store, jobs = make_contract_store()
    store.enqueue_review_command(
        "entity_merge", {"entity_id": SATELLA}, {"into": WITCH}, actor_name="김검수", reason="r", at=_AT
    )

    store.enqueue_review_command(
        "entity_split", {"entity_id": SATELLA}, {"from_episode": 14}, actor_name="김검수", reason="r", at=_AT
    )

    assert [c.command_type for c in jobs.unfulfilled_commands(_ANIME)] == ["entity_merge", "entity_split"]
    with pytest.raises(enums.ContractEnumError, match=f"^{enums.IDENTITY_PENDING_PREFIX}"):
        store.enqueue_review_command(
            "entity_split_clear", {"entity_id": SATELLA}, actor_name="김검수", reason="r", at=_AT
        )


@pytest.mark.parametrize(
    ("command_type", "correction"),
    [
        ("entity_split", {"from_episode": 1}),
        ("entity_split", {"from_episode": 0}),
        ("entity_split", {"from_episode": True}),
        ("entity_split", {"from_episode": "14"}),
        ("entity_split", {"from_episode": 14, "into": EMILIA}),
        ("entity_split", None),
        ("entity_split_clear", {"from_episode": 14}),
    ],
    ids=["first_episode", "zero", "bool", "string", "extra_key", "missing", "clear_with_correction"],
)
def test_split_shape_violation_is_refused(command_type, correction) -> None:
    store, _ = make_contract_store()

    with pytest.raises(enums.ContractEnumError, match=f"^{enums.IDENTITY_SHAPE_PREFIX}"):
        store.enqueue_review_command(
            command_type, {"entity_id": SATELLA}, correction, actor_name="김검수", reason="r", at=_AT
        )


# ── 레지스트리(케이스 4·10·11) ──────────────────────────────────────
def test_split_creates_a_locked_new_person_with_names_from_the_split_episode() -> None:
    registry = _registry()

    assert registry.split_entity(SATELLA, 14) == SPLIT

    assert registry.splits(_ANIME) == {SATELLA: (14, SPLIT)}
    assert SPLIT in registry.locked_entities(_ANIME)
    assert registry.identity(_ANIME).canonical(SPLIT) == SPLIT
    assert [(n.display_name, n.reveal_episode, n.mask_of) for n in registry.names_of(SPLIT)] == [
        ("Satella", 14, None)
    ]


def test_split_redigest_returns_the_same_person_and_another_episode_is_refused() -> None:
    registry = _registry()
    registry.split_entity(SATELLA, 14)

    assert registry.split_entity(SATELLA, 14) == SPLIT
    assert registry.split_entity(SATELLA, 20) is None
    assert registry.split_entity("18:character:nobody", 14) is None


def test_unsplit_folds_the_new_person_back_into_the_split_entity() -> None:
    registry = _registry()
    registry.split_entity(SATELLA, 14)

    assert registry.unsplit(SATELLA) is True
    assert registry.unsplit(SATELLA) is True  # 재소화 — 규칙이 이미 없다

    assert registry.splits(_ANIME) == {}
    assert registry.identity(_ANIME).canonical(SPLIT) == EMILIA  # 새 인물 → 사테라 → 에밀리아
    assert _minted(registry, 14, "Satella") == EMILIA


def test_resplit_after_a_clear_reuses_the_same_new_person() -> None:
    registry = _registry()
    registry.split_entity(SATELLA, 14)
    registry.unsplit(SATELLA)

    assert registry.split_entity(SATELLA, 14) == SPLIT

    assert registry.identity(_ANIME).canonical(SPLIT) == SPLIT  # 해제가 건 간선을 비운다
    assert SPLIT in registry.locked_entities(_ANIME)
    assert [n.display_name for n in registry.names_of(SPLIT)] == ["Satella"]


def test_unsplit_while_the_new_person_is_merged_elsewhere_rewrites_its_edge() -> None:
    registry = _registry()
    registry.split_entity(SATELLA, 14)
    registry.admin_merge(SPLIT, WITCH)

    assert registry.unsplit(SATELLA) is True

    assert registry.identity(_ANIME).canonical(SPLIT) == EMILIA


# ── 민팅(케이스 5~9) ────────────────────────────────────────────────
def test_names_before_the_split_episode_keep_minting_to_the_group() -> None:
    registry = _registry()
    registry.split_entity(SATELLA, 14)

    assert _minted(registry, 13, "Satella") == EMILIA


def test_names_from_the_split_episode_mint_to_the_new_person() -> None:
    registry = _registry()
    registry.split_entity(SATELLA, 14)

    assert _minted(registry, 14, "Satella") == SPLIT
    assert _minted(registry, 14, "Emilia") == EMILIA  # 다른 이름은 그대로


def test_slug_path_of_the_split_entity_also_goes_to_the_new_person() -> None:
    # 이름 조회가 못 잇는 경우(새 인물의 이름 행이 아직 없음)에도 슬러그 키가 나눌 엔티티면 새 인물로 간다.
    registry = _registry()
    registry.split_entity(SATELLA, 14)
    registry._names.pop((SPLIT, "Satella"))

    assert _minted(registry, 14, "Satella") == SPLIT


def test_merging_the_new_person_sends_the_split_names_to_that_person() -> None:
    # 나눠서 생긴 인물이 실은 질투의 마녀 — 이어서 묶으면 14화 이후 「Satella」가 마녀에 모인다(SD-4).
    registry = _registry()
    registry.split_entity(SATELLA, 14)
    assert registry.admin_merge(SPLIT, WITCH)

    assert _minted(registry, 14, "Satella") == WITCH


def test_snapshot_from_the_split_episode_lists_the_name_once_under_the_new_person() -> None:
    registry = _registry()
    registry.split_entity(SATELLA, 14)
    node = ExtractNode(
        client=FakeStructuredClient(responses=[]),
        retries=0,
        source=DictSourceProvider({}),
        axis=ListAxisProvider([]),
        delta_store=InMemoryDeltaStore(),
        registry=registry,
        selected_blocks=blocks_const("character-graph"),
    )

    before = node._snapshot(_ANIME, (), 13)
    after = node._snapshot(_ANIME, (), 14)

    assert before.visible_names[EMILIA] == ("Satella", "Emilia")
    assert before.splits == {}
    assert after.visible_names[EMILIA] == ("Emilia",)
    assert after.visible_names[SPLIT] == ("Satella",)
    assert after.render_context().count("Satella") == 1


# ── 소화기 ─────────────────────────────────────────────────────────
def _digest(registry, command_type, correction=None) -> tuple[bool, RematerializeLedger]:
    ledger = RematerializeLedger()
    digesters = build_identity_digesters(registry=registry, collect=InMemoryCollectStore(), ledger=ledger)
    command = ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=_ANIME,
        command_type=command_type,
        target_key={"entity_id": SATELLA},
        correction=correction,
    )
    return digesters[command_type](command, digest_context(_ANIME)), ledger


def test_split_digesters_write_the_rule_and_its_clear_with_a_machine_cause() -> None:
    registry = _registry()

    done, ledger = _digest(registry, "entity_split", {"from_episode": 14})
    assert done is True
    assert registry.splits(_ANIME) == {SATELLA: (14, SPLIT)}
    assert ledger.full_sweep_reasons == [IDENTITY_DECISION]
    assert ledger.causes == [ChangeCause.from_kind(IDENTITY_DECISION_CAUSE)]

    cleared, _ = _digest(registry, "entity_split_clear")
    assert cleared is True
    assert registry.splits(_ANIME) == {}


@pytest.mark.parametrize(
    "correction", [None, {"from_episode": 1}, {"from_episode": True}], ids=["none", "first_episode", "bool"]
)
def test_split_digester_with_an_invalid_episode_is_not_digested(correction) -> None:
    registry = _registry()

    done, ledger = _digest(registry, "entity_split", correction)

    assert done is False
    assert registry.splits(_ANIME) == {}
    assert ledger.full_sweep_reasons == []
