"""delta_correct 회차·항목 단위 — 회차 사실 삭제·항목 삭제·지문 고치기·재전달·하한·모호·순서·실패 기록.

대상: `pipeline.materialize.commands.make_delta_correct_digester`(인메모리 delta 저장소 위)와
`orchestration.increment.digest_commands`(소화 순서·실패 기록). 카드 모양은 읽기 표면 → fold로 본다.
실 LLM 0·DB 0.
"""

from __future__ import annotations

import uuid
from datetime import UTC, datetime, timedelta
from types import SimpleNamespace

import pytest
from observability.trace import CollectingAlertSink, RunObserver
from orchestration.increment import digest_commands
from orchestration.job import EpisodeRange, JobType
from orchestration.nodes import NodeContext
from orchestration.store import ReviewCommand
from orchestration.store_memory import InMemoryJobStore
from pipeline.assembly import RematerializeLedger, RematerializeTrackingDeltaStore, nonblocking_digester
from pipeline.collect.store import InMemoryCollectStore
from pipeline.extract.delta import DeltaFact, LineCitation, SourceRef
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block, DeltaKind, Lane
from pipeline.materialize.commands import (
    CorrectionItemStale,
    CorrectionShapeInvalid,
    CorrectionTargetAmbiguous,
    ItemRemovalBelowBound,
    make_delta_correct_digester,
)
from pipeline.materialize.fact_item import item_digest
from pipeline.materialize.fold import fold
from pipeline.store_bridge import MaterializeRepositoryBridge, ProcessTables
from pipeline.subtitle.store_memory import InMemorySubtitleStore
from registry.store import InMemoryRegistryStore

from tests.support.builders import config_snapshot, make_spec

_ANIME = 1
_EREN = "1:character:eren"
_REF = SourceRef(basis="wiki", revision="555")
_AT = datetime(2026, 10, 20, 9, 0, tzinfo=UTC)


def _relation(target: str, description: str, *, tag: str = "colleague", line: str = "Neutral") -> dict:
    return {"characterEntityId": target, "description": description, "typeTag": [tag], "lineTag": line}


def _character(*relations: dict, description: str = "a soldier", key: str = _EREN) -> dict:
    return {
        "characters": [
            {"entityId": key, "alias": "", "groupTag": ["Scouts"], "description": description,
             "subDescription": [], "relations": list(relations)}
        ]
    }


_REINER = _relation("1:character:reiner", "betrayed him", tag="colleague", line="Hostility")
_MIKASA = _relation("1:character:mikasa", "adoptive sister", tag="family", line="Affinity")
_ARMIN = _relation("1:character:armin", "childhood friend", tag="friend", line="Affinity")


def _fact(payload: dict, *, key: str = _EREN, block: Block = Block.CHARACTER_GRAPH,
          kind: DeltaKind = DeltaKind.NEW) -> DeltaFact:
    return DeltaFact(block=block, kind=kind, fold_key=key, payload=payload, citations=(LineCitation(1),),
                     cited_digest="d" * 64)


def _append(store, n: int, *facts: DeltaFact, block: Block = Block.CHARACTER_GRAPH) -> None:
    store.append_version(anime_id=_ANIME, episode_ordinal=n, block=block, lane=Lane.CANON,
                         filler_arc_id=None, facts=list(facts), source_ref=_REF)


def _command(correction: dict, *, boundary: int = 12, block: str = "character-graph",
             at: datetime = _AT) -> ReviewCommand:
    return ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=_ANIME,
        command_type="delta_correct",
        target_key={"anime_id": _ANIME, "boundary_n": boundary, "lang": "en", "block_type": block},
        correction=correction,
        created_at=at,
    )


def _ctx():
    spec = make_spec(anime_id=_ANIME, job_type=JobType.FACT_APPLY, episode_range=EpisodeRange.empty())
    sink = CollectingAlertSink()
    return NodeContext(job=spec, config=config_snapshot(), observer=RunObserver.for_job(spec.job_id, sink))


def _digester(store, blocks=(Block.CHARACTER_GRAPH,)):
    return make_delta_correct_digester(store, repo=SimpleNamespace(), ledger=SimpleNamespace(),
                                       blocks=list(blocks))


def _digest(store, correction: dict, **kw) -> bool:
    blocks = kw.pop("blocks", (Block.CHARACTER_GRAPH,))
    return _digester(store, blocks)(_command(correction, **kw), _ctx())


def _active(store, n: int, block: Block = Block.CHARACTER_GRAPH):
    return store.active_version(_ANIME, n, block)


def _relations(store, n: int) -> list[str]:
    fact = next(f for f in _active(store, n).facts if f.fold_key == _EREN)
    return [r["characterEntityId"] for r in fact.payload["characters"][0]["relations"]]


def _card(store, *, boundary: int) -> dict:
    bridge = MaterializeRepositoryBridge(
        delta_store=store, registry=InMemoryRegistryStore(), collect=InMemoryCollectStore(),
        process=ProcessTables(), subtitle=InMemorySubtitleStore(), ordinals=lambda _a: list(range(1, 13)),
        blocks=(Block.CHARACTER_GRAPH,),
    )
    records = bridge.active_deltas(_ANIME, "character-graph")
    folded = fold(records, boundary_n=boundary, block="character-graph", strengthen_cap=99)
    return next(r.payload for r in folded.canon if r.fold_key == _EREN)


# ── 케이스 20 — 회차 사실 삭제 ───────────────────────────────────────
def test_episode_fact_removal_touches_only_that_chain_and_keeps_merge_group_members() -> None:
    store = InMemoryDeltaStore()
    _append(store, 3, _fact(_character(_REINER)))
    _append(store, 7, _fact(_character(_MIKASA)), _fact(_character(key="1:character:eren-titan"),
                                                        key="1:character:eren-titan"))
    _append(store, 12, _fact(_character(_ARMIN)))

    assert _digest(store, {"fold_key": _EREN, "remove": True, "episode_ordinal": 7}) is True

    assert [f.fold_key for f in _active(store, 7).facts] == ["1:character:eren-titan"]
    assert _active(store, 7).source_ref == _REF  # 이어받기(케이스 16)
    assert _active(store, 7).facts[0].cited_digest == "d" * 64
    assert [_active(store, n).version for n in (3, 12)] == [1, 1]


# ── 케이스 21 — 항목 삭제 ───────────────────────────────────────────
def test_item_removal_drops_only_that_element_and_the_earlier_relation_stays_on_the_card() -> None:
    store = InMemoryDeltaStore()
    _append(store, 3, _fact(_character(_REINER)))
    _append(store, 7, _fact(_character(_REINER, _MIKASA)))

    _digest(store, {"fold_key": _EREN, "remove": True, "episode_ordinal": 7,
                    "fact_path": "characters.0.relations.0", "item_digest": item_digest(_REINER)})

    assert _relations(store, 7) == ["1:character:mikasa"]
    card = _card(store, boundary=7)
    assert {r["characterEntityId"] for r in card["characters"][0]["relations"]} == {
        "1:character:reiner", "1:character:mikasa"
    }


# ── 케이스 22 — 밀린 번호 ───────────────────────────────────────────
def test_item_removals_follow_shifted_indexes_by_digest() -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER, _MIKASA, _ARMIN)))

    _digest(store, {"fold_key": _EREN, "remove": True, "episode_ordinal": 7,
                    "fact_path": "characters.0.relations.1", "item_digest": item_digest(_MIKASA)})
    _digest(store, {"fold_key": _EREN, "remove": True, "episode_ordinal": 7,
                    "fact_path": "characters.0.relations.2", "item_digest": item_digest(_ARMIN)})

    assert _relations(store, 7) == ["1:character:reiner"]


# ── 케이스 23·24 — 부모·자식 한 저장 ────────────────────────────────
def _run_in_store(store, commands: list[ReviewCommand], blocks=(Block.CHARACTER_GRAPH,)):
    jobs = InMemoryJobStore()
    for command in commands:
        jobs.put_command(command)
    ctx = _ctx()
    failed: list = []
    digester = nonblocking_digester(_digester(store, blocks), "delta_correct")
    fulfilled = digest_commands(jobs, ctx, {"delta_correct": digester}, ctx.observer, _AT, scope=None,
                                failed=failed)
    return jobs, fulfilled, failed


@pytest.mark.parametrize("reverse_ids", [False, True], ids=["ids-ascending", "ids-descending"])
def test_parent_and_child_corrections_saved_together_both_apply(reverse_ids) -> None:
    store = InMemoryDeltaStore()
    payload = _character(_REINER, _MIKASA, _ARMIN)
    _append(store, 7, _fact(payload))
    parent = payload["characters"][0]
    ids = sorted([uuid.uuid4(), uuid.uuid4()], key=str, reverse=reverse_ids)
    parent_cmd = _command({"fold_key": _EREN, "episode_ordinal": 7, "fact_path": "characters.0",
                           "item_digest": item_digest(parent), "corrected_fields": {"description": "x"}})
    child_cmd = _command({"fold_key": _EREN, "episode_ordinal": 7, "fact_path": "characters.0.relations.2",
                          "item_digest": item_digest(_ARMIN), "corrected_fields": {"typeTag": ["family"]}})
    from dataclasses import replace

    commands = [replace(child_cmd, command_id=ids[0]), replace(parent_cmd, command_id=ids[1])]

    _jobs, fulfilled, failed = _run_in_store(store, commands)

    assert failed == [] and len(fulfilled) == 2  # 완료 보류 없이 부른 소화 — 둘 다 즉시 마킹
    character = _active(store, 7).facts[0].payload["characters"][0]
    assert character["description"] == "x"
    assert character["relations"][2]["typeTag"] == ["family"]


def _battle(*sides: dict, title: str = "Raid on Trost") -> dict:
    return {"note": "", "battle": [{"title": title, "titleSub": "", "place": "Trost", "cause": "breach",
                                    "sidesLabel": "", "sides": list(sides), "result": "", "aftermath": [],
                                    "fought": True, "concluded": False}]}


_SCOUTS = {"name": "Scouts", "forces": [{"role": "vanguard", "members": ["Eren"]}]}
_TITANS = {"name": "Titans", "forces": [{"role": "horde", "members": []}]}


@pytest.mark.parametrize("removal_first", [True, False], ids=["removal-enqueued-first", "fix-enqueued-first"])
def test_child_removal_and_parent_title_correction_both_apply_in_either_order(removal_first) -> None:
    store = InMemoryDeltaStore()
    payload = _battle(_SCOUTS, _TITANS)
    _append(store, 7, _fact(payload, key="1:battle:trost", block=Block.BATTLE_RECORD),
            block=Block.BATTLE_RECORD)
    removal = _command({"fold_key": "1:battle:trost", "remove": True, "episode_ordinal": 7,
                        "fact_path": "battle.0.sides.1", "item_digest": item_digest(_TITANS)},
                       block="battle-record", at=_AT if removal_first else _AT + timedelta(seconds=1))
    title = _command({"fold_key": "1:battle:trost", "episode_ordinal": 7, "fact_path": "battle.0",
                      "item_digest": item_digest(payload["battle"][0]),
                      "corrected_fields": {"title": "Battle of Trost"}},
                     block="battle-record", at=_AT + timedelta(seconds=1) if removal_first else _AT)

    _jobs, _fulfilled, failed = _run_in_store(store, [removal, title], blocks=(Block.BATTLE_RECORD,))

    battle = _active(store, 7, Block.BATTLE_RECORD).facts[0].payload["battle"][0]
    assert failed == []
    assert battle["title"] == "Battle of Trost"
    assert [s["name"] for s in battle["sides"]] == ["Scouts"]


# ── 케이스 25 — 재전달 ──────────────────────────────────────────────
@pytest.mark.parametrize(
    "correction",
    [
        {"fold_key": _EREN, "remove": True, "episode_ordinal": 7, "fact_path": "characters.0.relations.0",
         "item_digest": item_digest(_REINER)},
        {"fold_key": _EREN, "remove": True, "episode_ordinal": 7},
        {"fold_key": _EREN, "episode_ordinal": 7, "fact_path": "characters.0.relations.0",
         "item_digest": item_digest(_REINER), "corrected_fields": {"lineTag": "Mixed"}},
    ],
    ids=["item-removal", "episode-removal", "digest-correction"],
)
def test_a_redelivered_scoped_command_is_a_no_op_success(correction) -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER, _MIKASA)))
    ledger = RematerializeLedger()
    tracked = RematerializeTrackingDeltaStore(store, ledger)

    assert _digest(tracked, correction) is True
    versions = len(store.all_versions(_ANIME, 7, Block.CHARACTER_GRAPH))
    ledger.clear()
    assert _digest(tracked, correction) is True

    assert len(store.all_versions(_ANIME, 7, Block.CHARACTER_GRAPH)) == versions
    # 무변화 재소화도 체인을 남기고, 활성 판이 교정판이라 교정 원인도 붙는다(케이스 11의 재료).
    assert [c.delta_id for c in ledger.extracted] == [f"{_ANIME}:7:character-graph"]
    assert ledger.corrected_chains == [f"{_ANIME}:7:character-graph"]
    assert [c.kind for c in ledger.causes] == ["corrected"]


def test_a_no_op_redigest_on_a_chain_whose_active_version_is_not_corrected_leaves_no_cause() -> None:
    """단순 재전달(케이스 13) — 체인만 남기고 교정 원인은 없다."""
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER)))
    ledger = RematerializeLedger()
    tracked = RematerializeTrackingDeltaStore(store, ledger)

    assert _digest(tracked, {"fold_key": _EREN, "episode_ordinal": 7, "fact_path": "characters.0",
                             "corrected_fields": {"description": "a soldier"}}) is True

    assert [c.delta_id for c in ledger.extracted] == [f"{_ANIME}:7:character-graph"]
    assert ledger.corrected_chains == [] and ledger.causes == []


# ── 케이스 26 — 낡은 지문 ───────────────────────────────────────────
def test_a_digest_whose_own_fields_were_changed_by_another_command_is_stale() -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER)))
    _digest(store, {"fold_key": _EREN, "episode_ordinal": 7, "fact_path": "characters.0.relations.0",
                    "item_digest": item_digest(_REINER), "corrected_fields": {"description": "enemy"}})

    with pytest.raises(CorrectionItemStale):
        _digest(store, {"fold_key": _EREN, "episode_ordinal": 7, "fact_path": "characters.0.relations.0",
                        "item_digest": item_digest(_REINER), "corrected_fields": {"lineTag": "Mixed"}})


def test_a_digest_never_seen_in_history_is_stale() -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER)))

    with pytest.raises(CorrectionItemStale):
        _digest(store, {"fold_key": _EREN, "remove": True, "episode_ordinal": 7,
                        "fact_path": "characters.0.relations.0", "item_digest": "a" * 64})


# ── 케이스 27·28 — 하한 ─────────────────────────────────────────────
@pytest.mark.parametrize(
    ("block", "key", "payload", "path"),
    [
        (Block.CHARACTER_GRAPH, _EREN, _character(_REINER), "characters.0"),
        (Block.ABILITY_TABLE, "1:ability:harden",
         {"rows": [{"userEntityId": "1:character:annie", "ability": "Harden", "description": "x"}]},
         "rows.0"),
        (Block.CLUE_BOARD, "1:clue:key", {"clue": [{"title": "Key", "description": "basement"}]}, "clue.0"),
        (Block.MUSIC_RELEASES, "1:music:op",
         {"music": [{"title": "OP", "type": "OP", "artist": "", "lastEpisode": None}]}, "music.0"),
    ],
    ids=["characters", "rows-last", "clue-last", "music"],
)
def test_removing_the_last_primary_item_is_rejected(block, key, payload, path) -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(payload, key=key, block=block), block=block)
    element = payload[path.split(".")[0]][0]

    with pytest.raises(ItemRemovalBelowBound):
        _digest(store, {"fold_key": key, "remove": True, "episode_ordinal": 7, "fact_path": path,
                        "item_digest": item_digest(element)}, block=block.value, blocks=(block,))


def test_removing_the_last_relation_is_allowed() -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER)))

    assert _digest(store, {"fold_key": _EREN, "remove": True, "episode_ordinal": 7,
                           "fact_path": "characters.0.relations.0", "item_digest": item_digest(_REINER)})
    assert _relations(store, 7) == []


# ── 케이스 29 — 모호 ────────────────────────────────────────────────
@pytest.mark.parametrize(
    "correction",
    [
        {"fold_key": _EREN, "remove": True, "episode_ordinal": 7},
        {"fold_key": _EREN, "remove": True, "episode_ordinal": 7, "fact_path": "characters.0.relations.0",
         "item_digest": item_digest(_REINER)},
        {"fold_key": _EREN, "episode_ordinal": 7, "fact_path": "characters.0.relations.0",
         "item_digest": item_digest(_REINER), "corrected_fields": {"lineTag": "Mixed"}},
    ],
    ids=["episode-removal", "item-removal", "item-correction"],
)
def test_scoped_commands_on_a_duplicated_key_are_ambiguous(correction) -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER)), _fact(_character(_MIKASA)))

    with pytest.raises(CorrectionTargetAmbiguous):
        _digest(store, correction)


def test_whole_subject_removal_still_drops_every_duplicate() -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER)), _fact(_character(_MIKASA)))

    assert _digest(store, {"fold_key": _EREN, "remove": True}) is True
    assert _active(store, 7).facts == ()


def test_an_episode_beyond_the_boundary_is_rejected() -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER)))

    with pytest.raises(CorrectionShapeInvalid):
        _digest(store, {"fold_key": _EREN, "remove": True, "episode_ordinal": 7}, boundary=5)


# ── 케이스 34 — 실패 기록·해제 ─────────────────────────────────────
def test_a_rejected_digest_records_its_kind_and_a_later_success_clears_it() -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER)))
    stale = _command({"fold_key": _EREN, "remove": True, "episode_ordinal": 7,
                      "fact_path": "characters.0.relations.0", "item_digest": "b" * 64})

    jobs, _fulfilled, failed = _run_in_store(store, [stale])

    assert failed == [stale.command_id]
    row = jobs.get_command(stale.command_id)
    assert (row.last_digest_failure, row.last_digest_failed_at) == ("CorrectionItemStale", _AT)
    assert row.fulfilled is False

    # 같은 명령이 이번엔 받아들여지는 상태(지문의 원소가 생김)가 되면 성공 소화가 기록을 비운다.
    _append(store, 7, _fact(_character(_REINER, {"characterEntityId": "1:character:x", "fix": "b"})))
    jobs.put_command(
        __import__("dataclasses").replace(
            jobs.get_command(stale.command_id),
            correction={"fold_key": _EREN, "remove": True, "episode_ordinal": 7,
                        "fact_path": "characters.0.relations.0", "item_digest": item_digest(_REINER)},
        )
    )
    ctx = _ctx()
    digest_commands(jobs, ctx, {"delta_correct": nonblocking_digester(_digester(store), "delta_correct")},
                    ctx.observer, _AT, scope=None)
    row = jobs.get_command(stale.command_id)
    assert (row.last_digest_failure, row.last_digest_failed_at) == (None, None)
    assert row.fulfilled is True


def test_a_digester_returning_false_is_recorded_as_such() -> None:
    jobs = InMemoryJobStore()
    command = _command({"fold_key": _EREN, "remove": True})
    jobs.put_command(command)
    ctx = _ctx()

    digest_commands(jobs, ctx, {"delta_correct": lambda _c, _x: False}, ctx.observer, _AT, scope=None)

    assert jobs.get_command(command.command_id).last_digest_failure == "digest_returned_false"


def test_an_old_shape_pending_command_does_not_stop_an_incremental_job() -> None:
    """옛 형태 대기 명령(적재 검사 이전 — 지금 판정표로는 거절)이 남아도 소화는 비차단이다."""
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER)))
    old = _command({"fold_key": _EREN, "remove": True, "fact_path": "characters.0"})
    good = _command({"fold_key": _EREN, "remove": True, "episode_ordinal": 7}, at=_AT + timedelta(seconds=1))

    jobs, _fulfilled, failed = _run_in_store(store, [old, good])

    assert failed == [old.command_id]
    assert jobs.get_command(old.command_id).last_digest_failure == "CorrectionShapeInvalid"
    assert jobs.get_command(good.command_id).fulfilled is True


# ── 케이스 35 — 소화 순서 ───────────────────────────────────────────
def test_corrections_are_digested_before_removals_of_the_same_fact_regardless_of_load_order() -> None:
    from orchestration.increment import order_source_fact_commands

    removal = _command({"fold_key": _EREN, "remove": True, "episode_ordinal": 7}, at=_AT)
    deep = _command({"fold_key": _EREN, "episode_ordinal": 7, "fact_path": "characters.0.relations.0",
                     "corrected_fields": {"lineTag": "Mixed"}}, at=_AT + timedelta(seconds=1))
    shallow = _command({"fold_key": _EREN, "episode_ordinal": 7, "fact_path": "characters.0",
                        "corrected_fields": {"description": "x"}}, at=_AT + timedelta(seconds=2))
    other = ReviewCommand(command_id=uuid.uuid4(), anime_id=_ANIME, command_type="block_regen",
                          target_key={}, created_at=_AT + timedelta(seconds=3))
    another_fact = _command({"fold_key": "1:character:levi", "remove": True, "episode_ordinal": 7},
                            at=_AT + timedelta(seconds=4))
    jobs = InMemoryJobStore()
    for command in (another_fact, other, shallow, deep, removal):
        jobs.put_command(command)

    loaded = jobs.unfulfilled_commands(_ANIME)
    ordered = order_source_fact_commands(loaded)

    assert [c.command_id for c in loaded] == [c.command_id for c in (removal, deep, shallow, other,
                                                                      another_fact)]
    assert [c.command_id for c in ordered] == [c.command_id for c in (shallow, deep, removal, other,
                                                                       another_fact)]


# ── 케이스 36 — 전투 첫 사실 ────────────────────────────────────────
def test_removing_a_new_battle_fact_renumbers_later_engagements() -> None:
    store = InMemoryDeltaStore()
    key = "1:battle:trost"
    for n, kind in ((2, DeltaKind.NEW), (5, DeltaKind.NEW)):
        _append(store, n, _fact(_battle(_SCOUTS, title=f"Raid {n}"), key=key, block=Block.BATTLE_RECORD,
                                kind=kind), block=Block.BATTLE_RECORD)

    def cards():
        bridge = MaterializeRepositoryBridge(
            delta_store=store, registry=InMemoryRegistryStore(), collect=InMemoryCollectStore(),
            process=ProcessTables(), subtitle=InMemorySubtitleStore(),
            ordinals=lambda _a: list(range(1, 8)), blocks=(Block.BATTLE_RECORD,),
        )
        records = bridge.active_deltas(_ANIME, "battle-record")
        return sorted(r.fold_key for r in fold(records, boundary_n=7, block="battle-record",
                                               strengthen_cap=99).canon)

    before = cards()
    _digest(store, {"fold_key": key, "remove": True, "episode_ordinal": 2}, block="battle-record",
            blocks=(Block.BATTLE_RECORD,))

    assert before == [key, f"{key}#2"]
    assert cards() == [key]  # 5화 교전이 첫 교전이 되어 접미 번호가 당겨졌다


# ── 재소화 — 판에 남긴 명령 번호 ─────────────────────────────────────
def _relations_of(store, n: int) -> list[dict]:
    fact = next(f for f in _active(store, n).facts if f.fold_key == _EREN)
    return list(fact.payload["characters"][0]["relations"])


@pytest.mark.parametrize(
    "correction",
    [
        {"fold_key": _EREN, "remove": True, "episode_ordinal": 7, "fact_path": "characters.0.relations.0",
         "item_digest": item_digest(_REINER)},
        {"fold_key": _EREN, "remove": True, "episode_ordinal": 7},
        {"fold_key": _EREN, "episode_ordinal": 7, "fact_path": "characters.0.relations.0",
         "item_digest": item_digest(_REINER), "corrected_fields": {"lineTag": "Mixed"}},
        {"fold_key": _EREN, "remove": True},
    ],
    ids=["item-removal", "episode-removal", "digest-correction", "subject-removal"],
)
def test_the_version_a_source_command_stacks_carries_its_command_id(correction) -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER, _MIKASA)))
    command = _command(correction)

    assert _digester(store)(command, _ctx()) is True

    versions = store.all_versions(_ANIME, 7, Block.CHARACTER_GRAPH)
    assert [v.source_command_id for v in versions] == [None, command.command_id]


def test_a_later_extraction_does_not_inherit_the_command_id() -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER, _MIKASA)))
    _digest(store, {"fold_key": _EREN, "remove": True, "episode_ordinal": 7,
                    "fact_path": "characters.0.relations.0", "item_digest": item_digest(_REINER)})

    _append(store, 7, _fact(_character(_ARMIN)))

    assert _active(store, 7).source_command_id is None


def test_a_redelivered_removal_of_one_of_two_identical_items_keeps_the_twin() -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_MIKASA, _REINER, dict(_REINER))))
    command = _command({"fold_key": _EREN, "remove": True, "episode_ordinal": 7,
                        "fact_path": "characters.0.relations.2", "item_digest": item_digest(_REINER)})
    digester = _digester(store)

    assert digester(command, _ctx()) is True
    assert digester(command, _ctx()) is True

    assert _relations_of(store, 7) == [_MIKASA, _REINER]
    assert len(store.all_versions(_ANIME, 7, Block.CHARACTER_GRAPH)) == 2


def test_a_redelivered_correction_of_one_of_two_identical_items_leaves_the_twin() -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER, dict(_REINER))))
    command = _command({"fold_key": _EREN, "episode_ordinal": 7, "fact_path": "characters.0.relations.1",
                        "item_digest": item_digest(_REINER), "corrected_fields": {"description": "FIXED"}})
    digester = _digester(store)

    assert digester(command, _ctx()) is True
    assert digester(command, _ctx()) is True

    assert [r["description"] for r in _relations_of(store, 7)] == ["betrayed him", "FIXED"]


def test_a_redelivered_removal_beside_another_item_of_the_same_identity_succeeds() -> None:
    store = InMemoryDeltaStore()
    comrade = _relation("1:character:reiner", "was his comrade")
    _append(store, 7, _fact(_character(_REINER, comrade)))
    command = _command({"fold_key": _EREN, "remove": True, "episode_ordinal": 7,
                        "fact_path": "characters.0.relations.0", "item_digest": item_digest(_REINER)})
    digester = _digester(store)

    assert digester(command, _ctx()) is True
    assert digester(command, _ctx()) is True

    assert _relations_of(store, 7) == [comrade]


def test_rerunning_a_parent_and_child_correction_saved_together_fails_nothing() -> None:
    store = InMemoryDeltaStore()
    payload = _character(_REINER, _MIKASA, _ARMIN)
    _append(store, 7, _fact(payload))
    parent = _command({"fold_key": _EREN, "episode_ordinal": 7, "fact_path": "characters.0",
                       "item_digest": item_digest(payload["characters"][0]),
                       "corrected_fields": {"description": "x"}})
    child = _command({"fold_key": _EREN, "episode_ordinal": 7, "fact_path": "characters.0.relations.2",
                      "item_digest": item_digest(_ARMIN), "corrected_fields": {"typeTag": ["family"]}},
                     at=_AT + timedelta(seconds=1))
    _run_in_store(store, [parent, child])
    versions = len(store.all_versions(_ANIME, 7, Block.CHARACTER_GRAPH))

    # 잡이 뒤 단계에서 실패해 두 명령이 다시 전달됐다.
    _jobs, _fulfilled, failed = _run_in_store(store, [parent, child])

    assert failed == []
    assert len(store.all_versions(_ANIME, 7, Block.CHARACTER_GRAPH)) == versions


@pytest.mark.parametrize("shape", ["side-removal-and-title", "parent-removal-and-child-fix"])
def test_rerunning_a_battle_removal_with_a_related_correction_fails_nothing(shape) -> None:
    store = InMemoryDeltaStore()
    key = "1:battle:trost"
    first = _battle(_SCOUTS, _TITANS)["battle"][0]
    if shape == "side-removal-and-title":
        payload = _battle(_SCOUTS, _TITANS)
        removal = {"fold_key": key, "remove": True, "episode_ordinal": 7, "fact_path": "battle.0.sides.1",
                   "item_digest": item_digest(_TITANS)}
        fix = {"fold_key": key, "episode_ordinal": 7, "fact_path": "battle.0",
               "item_digest": item_digest(first), "corrected_fields": {"title": "Battle of Trost"}}
    else:
        second = dict(first, title="Second", sides=[{"name": "Garrison", "forces": []}])
        payload = {"note": "", "battle": [first, second]}
        removal = {"fold_key": key, "remove": True, "episode_ordinal": 7, "fact_path": "battle.0",
                   "item_digest": item_digest(first)}
        fix = {"fold_key": key, "episode_ordinal": 7, "fact_path": "battle.0.sides.0",
               "item_digest": item_digest(_SCOUTS), "corrected_fields": {"name": "Survey Corps"}}
    _append(store, 7, _fact(payload, key=key, block=Block.BATTLE_RECORD), block=Block.BATTLE_RECORD)
    commands = [_command(removal, block="battle-record"),
                _command(fix, block="battle-record", at=_AT + timedelta(seconds=1))]
    _run_in_store(store, commands, blocks=(Block.BATTLE_RECORD,))
    active = _active(store, 7, Block.BATTLE_RECORD).version

    _jobs, _fulfilled, failed = _run_in_store(store, commands, blocks=(Block.BATTLE_RECORD,))

    assert failed == []
    assert _active(store, 7, Block.BATTLE_RECORD).version == active


def test_a_subject_removal_cut_after_some_chains_stacks_only_the_rest_and_records_both() -> None:
    store = InMemoryDeltaStore()
    _append(store, 3, _fact(_character(_REINER)))
    _append(store, 7, _fact(_character(_MIKASA)))
    command = _command({"fold_key": _EREN, "remove": True})
    # 앞 소화가 3화 체인만 쌓고 끊겼다.
    store.append_version(anime_id=_ANIME, episode_ordinal=3, block=Block.CHARACTER_GRAPH, lane=Lane.CANON,
                         filler_arc_id=None, facts=[], provenance="corrected", source_ref=_REF,
                         source_command_id=command.command_id)
    ledger = RematerializeLedger()

    assert _digester(RematerializeTrackingDeltaStore(store, ledger))(command, _ctx()) is True

    assert len(store.all_versions(_ANIME, 3, Block.CHARACTER_GRAPH)) == 2
    assert _active(store, 7).facts == () and _active(store, 7).source_command_id == command.command_id
    assert sorted(ledger.corrected_chains) == [f"{_ANIME}:3:character-graph", f"{_ANIME}:7:character-graph"]


def test_a_redelivery_over_a_version_stacked_before_command_ids_falls_back_to_the_values() -> None:
    store = InMemoryDeltaStore()
    _append(store, 7, _fact(_character(_REINER, _MIKASA)))
    # 명령 번호를 싣기 전 소화기가 쌓은 삭제판 — 값은 반영됐고 번호는 없다.
    store.append_version(anime_id=_ANIME, episode_ordinal=7, block=Block.CHARACTER_GRAPH, lane=Lane.CANON,
                         filler_arc_id=None, facts=[_fact(_character(_MIKASA))], provenance="corrected",
                         source_ref=_REF)

    redelivered = {"fold_key": _EREN, "remove": True, "episode_ordinal": 7,
                   "fact_path": "characters.0.relations.0", "item_digest": item_digest(_REINER)}

    assert _digest(store, redelivered) is True
    assert len(store.all_versions(_ANIME, 7, Block.CHARACTER_GRAPH)) == 2
