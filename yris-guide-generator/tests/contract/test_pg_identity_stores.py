"""`-m pg` 등장인물 결정의 사람 값 자리 — 실 스키마 위 저장소 왕복(FDH-355).

대상: `registry.store_pg`(어드민 묶기·풀기·출연 지정·회차 기준 나누기) ·
`pipeline.collect.store_pg`(초상 공개 회차) · `pipeline.materialize.store_pg`(인물별 대조 결과 통째 교체).
인메모리 기판(`test_identity_commands.py`·`test_entity_split.py`)과 같은 값을 돌려주는지, 병합 간선
트리거(0171)와 판정이 갈리지 않는지를 본다. YRIS_TEST_PG_DSN 미설정 시 skip.
"""

from __future__ import annotations

import os

import pytest
from pipeline.cast import CastGateEntity
from pipeline.collect.assets import PortraitRevealOverride
from pipeline.collect.store_pg import PostgresCollectStore
from pipeline.extract.vocab import EntityKind, Lane
from pipeline.materialize.store_pg import PostgresViewStore
from pipeline.store_pg_base import PgDatabase
from registry.entity import EntityName, EntityRecord
from registry.store_pg import PostgresRegistryStore

from tests.support.pg_store_fixtures import (
    create_store_database,
    drop_store_database,
    live_precondition,
    truncate_all,
)

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
A = 18
EMILIA = "18:character:emilia"
SATELLA = "18:character:satella"
PUCK = "18:character:puck"
SPLIT = "18:character:satella~14"


@pytest.fixture(scope="module")
def store_dsn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    pytest.importorskip("psycopg")
    reason = live_precondition(_DSN)
    if reason:
        pytest.skip(reason)
    dsn = create_store_database(_DSN)
    yield dsn
    drop_store_database(_DSN)


@pytest.fixture
def db(store_dsn):
    truncate_all(store_dsn)
    database = PgDatabase(dsn=store_dsn)
    yield database
    database.close()


@pytest.fixture
def registry(db):
    store = PostgresRegistryStore(db)
    for entity_id in (EMILIA, SATELLA, PUCK):
        store.upsert_entity(
            EntityRecord(entity_id=entity_id, kind=EntityKind.CHARACTER, anime_id=A, origin_lane=Lane.CANON)
        )
    return store


def _edge(db, entity_id: str):
    return db.fetchone(
        "SELECT merged_into, merge_origin, merge_locked FROM entity WHERE entity_id = %s", (entity_id,)
    )


def test_admin_merge_overwrites_a_reconcile_edge_and_locks(db, registry) -> None:
    assert registry.set_redirect(SATELLA, PUCK, origin="reconcile_cast")

    assert registry.admin_merge(SATELLA, EMILIA) is True

    row = _edge(db, SATELLA)
    assert (row["merged_into"], row["merge_origin"], row["merge_locked"]) == (EMILIA, "admin", True)
    assert registry.identity(A).canonical(SATELLA) == EMILIA


def test_admin_merge_refuses_a_cycle_without_raising(db, registry) -> None:
    # 트리거까지 가기 전에 걸러 거짓을 돌려준다 — 소화 실패로 남고 잡은 계속한다.
    assert registry.set_redirect(EMILIA, SATELLA, origin="reconcile_cast")

    assert registry.admin_merge(SATELLA, EMILIA) is False
    assert _edge(db, SATELLA)["merged_into"] is None


def test_admin_merge_refuses_a_mask_link(db, registry) -> None:
    registry.upsert_name(
        EntityName(
            entity_id=EMILIA, display_name="Emilia", reveal_episode=3, is_real_name=True, mask_of=SATELLA
        )
    )

    assert registry.admin_merge(SATELLA, EMILIA) is False
    assert _edge(db, SATELLA)["merged_into"] is None


def test_admin_unmerge_clears_the_edge_and_keeps_the_lock(db, registry) -> None:
    registry.admin_merge(SATELLA, EMILIA)

    assert registry.admin_unmerge(SATELLA) is True

    row = _edge(db, SATELLA)
    assert (row["merged_into"], row["merge_origin"], row["merge_locked"]) == (None, None, True)
    assert (
        registry.set_redirect(SATELLA, EMILIA, origin="reconcile_cast") is False
    )  # 잠금 — 정합이 다시 못 묶는다


def test_cast_designation_round_trips_and_clears(db, registry) -> None:
    assert registry.set_cast_designation(EMILIA, "88572") is True
    assert registry.set_cast_designation(PUCK, "none") is True
    assert registry.cast_designations(A) == {EMILIA: "88572", PUCK: "none"}

    assert registry.set_cast_designation(EMILIA, None) is True
    assert registry.cast_designations(A) == {PUCK: "none"}
    assert registry.set_cast_designation("18:character:nobody", "1") is False


def test_cast_designation_check_rejects_a_named_value(db, registry) -> None:
    # 0212 CHECK — 숫자 또는 'none'만. 코드 검증을 우회한 값이 게이트를 흔들지 않는다.
    errors = pytest.importorskip("psycopg").errors
    with pytest.raises(errors.CheckViolation):
        registry.set_cast_designation(EMILIA, "Emilia")


def test_split_round_trips_and_unsplit_folds_the_new_person_back(db, registry) -> None:
    # 새 인물 · 이름 복사 · 규칙이 한 트랜잭션이다. 해제는 새 인물을 나눌 엔티티로 어드민 묶기한다.
    registry.upsert_name(EntityName(entity_id=SATELLA, display_name="Satella", reveal_episode=1))
    registry.admin_merge(SATELLA, EMILIA)

    assert registry.split_entity(SATELLA, 14) == SPLIT
    assert registry.split_entity(SATELLA, 14) == SPLIT  # 재소화 — 같은 인물
    assert registry.split_entity(SATELLA, 20) is None
    assert registry.split_entity("18:character:nobody", 14) is None
    assert registry.splits(A) == {SATELLA: (14, SPLIT)}
    assert SPLIT in registry.locked_entities(A)
    assert [(n.display_name, n.reveal_episode, n.mask_of) for n in registry.names_of(SPLIT)] == [
        ("Satella", 14, None)
    ]

    assert registry.unsplit(SATELLA) is True
    assert registry.unsplit(SATELLA) is True  # 재소화 — 규칙이 이미 없다
    assert registry.splits(A) == {}
    assert registry.identity(A).canonical(SPLIT) == EMILIA


def test_portrait_override_round_trips_updates_and_deletes(db) -> None:
    collect = PostgresCollectStore(db)
    collect.put_portrait_override(A, PortraitRevealOverride(cast_id="88572", reveal_from=3))
    collect.put_portrait_override(A, PortraitRevealOverride(cast_id="88572", reveal_from=1))
    collect.put_portrait_override(A, PortraitRevealOverride(cast_id="88573", reveal_from=None, hidden=True))

    assert collect.portrait_overrides(A) == {
        "88572": PortraitRevealOverride(cast_id="88572", reveal_from=1),
        "88573": PortraitRevealOverride(cast_id="88573", reveal_from=None, hidden=True),
    }
    assert collect.delete_portrait_override(A, "88572") is True
    assert collect.delete_portrait_override(A, "88572") is False
    assert list(collect.portrait_overrides(A)) == ["88573"]


def test_cast_gate_entities_are_replaced_per_anime(db) -> None:
    views = PostgresViewStore(db=db)
    views.replace_cast_gate_entities(
        A,
        [
            CastGateEntity(anime_id=A, entity_id=EMILIA, candidates=("88572", "88573"), unmatched=True),
            CastGateEntity(anime_id=A, entity_id=PUCK, cast_match="90001", match_kind="real"),
        ],
    )
    views.replace_cast_gate_entities(
        A,
        [
            CastGateEntity(
                anime_id=A,
                entity_id=EMILIA,
                cast_match="88572",
                match_kind="admin",
                portrait_cast="88572",
                portrait_reveal=1,
            )
        ],
    )

    rows = db.fetchall(
        "SELECT entity_id, cast_match, match_kind, candidates, unmatched, portrait_cast, portrait_reveal,"
        " portrait_gap FROM cast_gate_entity WHERE anime_id = %s ORDER BY entity_id",
        (A,),
    )
    assert [dict(r) for r in rows] == [
        {
            "entity_id": EMILIA,
            "cast_match": "88572",
            "match_kind": "admin",
            "candidates": [],
            "unmatched": False,
            "portrait_cast": "88572",
            "portrait_reveal": 1,
            "portrait_gap": False,
        }
    ]
