"""전투 종료 판정 — 추출 소멸 delta → 읽기 표면 → fold 종료 전이 → 뷰 종료 회차.

세 고리가 함께 메워져야 '진행 중' 표기가 실제 상태를 따라간다: 소멸 delta를 읽기 표면이 실어
나르고(store_bridge), fold가 그 신호를 종료 전이로 읽고, 프로젝션이 그 판정을 계약 필드에 찍는다.
어느 하나만 고치면 뷰는 여전히 null이라, 이 스위트는 **고리 전체를 관통**해 잰다.

인메모리와 실 PG 양 경로를 같은 단정으로 본다 — 종류가 DB 왕복에서 떨어지면 실서버에서만 전투가
영원히 진행 중이 된다.
"""

from __future__ import annotations

import os

import pytest
from pipeline.collect.store import InMemoryCollectStore
from pipeline.extract.delta import DeltaFact, LineCitation
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block, DeltaKind, Lane
from pipeline.materialize.fold import fold
from pipeline.materialize.models import BLOCK_BATTLE_RECORD, DELTA_KIND_DISSIPATE
from pipeline.materialize.project import DeltaAxes, ProjectionContext, project, stamp_delta_axes
from pipeline.store_bridge import MaterializeRepositoryBridge, ProcessTables
from pipeline.subtitle.store_memory import InMemorySubtitleStore
from registry.store import InMemoryRegistryStore

_ANIME = 21
_KEY = f"{_ANIME}:battle:skirmish-at-shells-town"
_ORDINALS = (1, 2, 3)


def _battle_fact(title: str, kind: DeltaKind) -> DeltaFact:
    return DeltaFact(
        block=Block.BATTLE_RECORD,
        kind=kind,
        fold_key=_KEY,
        payload={
            "note": "",
            "battle": [
                {
                    "title": title,
                    "titleSub": "해군 기지",
                    "place": "쉘즈 타운 해군 기지",
                    "cause": "코비가 조로를 풀려다 모건이 발포를 명령했다",
                    "sidesLabel": "대치",
                    "sides": [{"name": "조로", "forces": [{"role": "검사", "members": ["조로"]}]}],
                    "result": "",
                    "aftermath": [],
                }
            ],
        },
        citations=(LineCitation(line=1),),
    )


def _seed(store, ordinal: int, title: str, kind: DeltaKind) -> None:
    store.append_version(
        anime_id=_ANIME,
        episode_ordinal=ordinal,
        block=Block.BATTLE_RECORD,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[_battle_fact(title, kind)],
    )


def _bridge(delta_store) -> MaterializeRepositoryBridge:
    return MaterializeRepositoryBridge(
        delta_store=delta_store,
        registry=InMemoryRegistryStore(),
        collect=InMemoryCollectStore(),
        process=ProcessTables(),
        subtitle=InMemorySubtitleStore(),
        ordinals=lambda _a: list(_ORDINALS),
        blocks=(Block.BATTLE_RECORD,),
    )


def _battle_view(delta_store, *, boundary_n: int) -> dict:
    """읽기 표면 → fold → 축 스탬프 → 프로젝션까지 실제 순서대로 관통한 뷰."""
    bridge = _bridge(delta_store)
    records = bridge.active_deltas(_ANIME, BLOCK_BATTLE_RECORD)
    folded = fold(records, boundary_n=boundary_n, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    first = min(
        (r.max_episode_touched for r in records if r.max_episode_touched <= boundary_n),
        default=boundary_n,
    )
    core = stamp_delta_axes(
        BLOCK_BATTLE_RECORD,
        folded.canon[0].payload,
        DeltaAxes(
            season=1,
            episode_ordinal=folded.canon[0].max_episode_touched,
            in_season_episode=folded.canon[0].max_episode_touched,
            first_ordinal=first,
        ),
    )
    result = project(
        BLOCK_BATTLE_RECORD,
        core,
        boundary_n=boundary_n,
        ctx=ProjectionContext(season_id=1, episode_id=boundary_n),
    )
    assert result.ok is True, result.errors
    return result.view


def _seed_started_then_closed(store) -> None:
    _seed(store, 2, "쉘즈 타운 해군 기지 전투", DeltaKind.NEW)
    _seed(store, 3, "모건 패배로 전투 종결", DeltaKind.DISSIPATE)


# ── 인메모리 경로 ─────────────────────────────────────────────────────
def test_read_surface_carries_the_delta_kind_to_materialize() -> None:
    """종류가 읽기 표면에서 떨어지면 소멸이 '그 키의 최신 내용'으로 접힌다(전 블록 공통 파손)."""
    store = InMemoryDeltaStore()
    _seed_started_then_closed(store)
    records = _bridge(store).active_deltas(_ANIME, BLOCK_BATTLE_RECORD)
    assert {r.max_episode_touched: r.kind for r in records}[3] == DELTA_KIND_DISSIPATE


def test_battle_started_at_two_and_dissipated_at_three_ends_at_three() -> None:
    """2화 시작·3화 소멸 → 3화 뷰의 전투는 2화 시작·3화 종료다('진행 중'이 아니다)."""
    store = InMemoryDeltaStore()
    _seed_started_then_closed(store)
    battle = _battle_view(store, boundary_n=3)["battle"][0]
    assert (battle["startEp"], battle["endEp"]) == (2, 3)


def test_closed_battle_card_keeps_the_body_written_at_the_start_episode() -> None:
    """종료가 카드 본문을 갈아끼우지 않는다 — 장소·발단은 시작 회차 서술이 정본이다."""
    store = InMemoryDeltaStore()
    _seed_started_then_closed(store)
    battle = _battle_view(store, boundary_n=3)["battle"][0]
    assert battle["title"] == "쉘즈 타운 해군 기지 전투"
    assert battle["cause"].startswith("코비가")


def test_battle_is_still_open_in_the_view_of_the_episode_before_the_closure() -> None:
    """2화 뷰는 여전히 진행 중이다 — 종료는 소멸 delta가 경계 안에 들어온 회차부터다."""
    store = InMemoryDeltaStore()
    _seed_started_then_closed(store)
    battle = _battle_view(store, boundary_n=2)["battle"][0]
    assert (battle["startEp"], battle["endEp"]) == (2, None)


def test_battle_without_a_dissipation_stays_open() -> None:
    """소멸 delta가 없으면 종료 판정도 없다 — 근거 없이 끝났다고 찍지 않는다."""
    store = InMemoryDeltaStore()
    _seed(store, 2, "쉘즈 타운 해군 기지 전투", DeltaKind.NEW)
    _seed(store, 3, "모건 참전", DeltaKind.STRENGTHEN)
    battle = _battle_view(store, boundary_n=3)["battle"][0]
    assert battle["endEp"] is None


def test_battle_concluded_within_its_own_episode_closes_at_that_episode() -> None:
    """항목이 결판을 선언하면 소멸 delta 없이도 그 회차가 종료 회차다 — 한 회차 안에서
    시작하고 끝난 전투는 같은 버전에 소멸 fact를 실을 수 없다(delta_id 충돌)."""
    store = InMemoryDeltaStore()
    _seed_concluded(store, 1, "알비다 해적단과의 충돌")
    battle = _battle_view(store, boundary_n=1)["battle"][0]
    assert (battle["startEp"], battle["endEp"]) == (1, 1)
    assert "concluded" not in battle  # 추출 전용 필드는 뷰에 나가지 않는다


def _seed_concluded(store, ordinal: int, title: str) -> None:
    fact = _battle_fact(title, DeltaKind.NEW)
    fact.payload["battle"][0]["concluded"] = True
    store.append_version(
        anime_id=_ANIME,
        episode_ordinal=ordinal,
        block=Block.BATTLE_RECORD,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[fact],
    )


# ── 실 PG 경로(같은 단정) ─────────────────────────────────────────────
_DSN = os.environ.get("YRIS_TEST_PG_DSN")


@pytest.fixture
def pg_delta_store():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    pytest.importorskip("psycopg")
    from tests.support.pg_store_fixtures import (
        create_store_database,
        drop_store_database,
        live_precondition,
        truncate_all,
    )

    reason = live_precondition(_DSN)
    if reason:
        pytest.skip(reason)
    dsn = create_store_database(_DSN)
    truncate_all(dsn)
    from pipeline.extract.store_pg import PostgresDeltaStore
    from pipeline.store_pg_base import PgDatabase

    database = PgDatabase(dsn=dsn)
    yield PostgresDeltaStore(database)
    database.close()
    drop_store_database(_DSN)


@pytest.mark.pg
def test_pg_read_surface_carries_the_delta_kind_through_the_round_trip(pg_delta_store) -> None:
    """행에 적힌 종류가 읽기 표면까지 살아 온다 — 여기서 떨어지면 실서버에서만 종료가 안 잡힌다."""
    _seed_started_then_closed(pg_delta_store)
    records = _bridge(pg_delta_store).active_deltas(_ANIME, BLOCK_BATTLE_RECORD)
    assert {r.max_episode_touched: r.kind for r in records}[3] == DELTA_KIND_DISSIPATE


@pytest.mark.pg
def test_pg_battle_started_at_two_and_dissipated_at_three_ends_at_three(pg_delta_store) -> None:
    _seed_started_then_closed(pg_delta_store)
    battle = _battle_view(pg_delta_store, boundary_n=3)["battle"][0]
    assert (battle["startEp"], battle["endEp"]) == (2, 3)
    assert battle["title"] == "쉘즈 타운 해군 기지 전투"


@pytest.mark.pg
def test_pg_absence_declaration_persists_as_a_version_with_zero_facts(pg_delta_store) -> None:
    """'사건 없음' 종료는 사실 0건 버전으로 남는다 — 그 행이 곧 '돌았고 없었다'의 증거다."""
    pg_delta_store.append_version(
        anime_id=_ANIME,
        episode_ordinal=1,
        block=Block.BATTLE_RECORD,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[],
    )
    active = pg_delta_store.active_version(_ANIME, 1, Block.BATTLE_RECORD)
    assert active is not None
    assert active.facts == ()
    assert _bridge(pg_delta_store).active_deltas(_ANIME, BLOCK_BATTLE_RECORD) == []
