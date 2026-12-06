"""검수·잡 상태 표면의 맥락 열 — 표기 검수의 첫 등장 회차 · 단계별 단위 수.

여기서 보는 것은 **화면이 판단에 필요한 수를 계약에서 얻는가**다. 표기 검수는 표면과 빈도만 보고
KO 표기를 고르고 있었고(빈도는 「얼마나 자주」만 답한다), 잡 상태는 격리 건수를 분모 없이 싣고
있었다(3건이 4단위 중인지 400단위 중인지 구분되지 않는다). 두 값 다 백킹에는 이미 있고 표면만
없던 것이라 개정은 추가형이다 — 기존 열·행 모수 불변.

라이브 적합성(같은 규칙이 SQL에서도 서는가)은 `-m pg` 절이 맡는다.
"""

from __future__ import annotations

import os
import pathlib
import re
from datetime import UTC, datetime

import pytest
from contracts.views import job_status
from orchestration.job import JobSpec
from orchestration.store import StepStatus
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import MutableClock, make_spec, place_running_job
from tests.support.publish_fixtures import glossary_row, make_contract_store

_ANIME = 42
_AT = datetime(2026, 8, 4, 9, 0, 0, tzinfo=UTC)
_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_DDL = (_MIGRATIONS / "0104_publish_contract_queue_context.sql").read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", _DDL)


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_the_two_views_are_replaced_without_dropping_them() -> None:
    """전문 교체는 GRANT를 보존한다 — DROP이 섞이면 어드민이 읽던 뷰의 권한이 사라진다.

    등재 표면은 그 뒤 0114가 이름째 갈아 세웠다(그 파일이 새 뷰의 GRANT를 다시 부여한다) — 여기서
    보는 것은 이 개정이 **그때 있던 뷰를 어떻게 얹었는가**다.
    """
    assert "CREATE OR REPLACE VIEW contract.v_glossary_queue" in _FLAT
    assert "CREATE OR REPLACE VIEW contract.v_job_status" in _FLAT
    assert "DROP VIEW" not in _FLAT


def test_the_review_queue_view_is_left_untouched() -> None:
    """검수 큐는 다른 축이 재정의 중이다 — 여기서 건드리면 마지막 적용이 상대를 되감는다."""
    assert "VIEW contract.v_review_queue" not in _FLAT


def test_the_first_appearance_is_read_from_the_active_delta_chain_only() -> None:
    """delta는 append-only라 옛 버전이 남는다 — 포인터가 넘어간 등장은 철회된 사실이다."""
    assert "first_appearance_ordinal" in _FLAT
    assert "JOIN delta_active_pointer ap" in _FLAT
    assert "ap.active_version = dv.version" in _FLAT
    assert "df.fold_key = ge.entity_id" in _FLAT


def test_the_stage_element_carries_the_unit_counts_next_to_the_isolation_count() -> None:
    """격리 건수만으로는 분모가 없다 — 같은 원소 안에 단위 수가 함께 서야 진행이 읽힌다."""
    assert "'unit_count', sa.unit_count" in _FLAT
    assert "'succeeded_count', sa.succeeded_count" in _FLAT
    assert "count(u.job_id)::int AS unit_count" in _FLAT
    assert "count(*) FILTER (WHERE u.status = 'done')::int AS succeeded_count" in _FLAT


# ── 결정적 기판(등재 표면) ──────────────────────────────────────────
def test_the_glossary_surface_carries_the_episode_a_surface_first_showed_up() -> None:
    store, _ = make_contract_store()
    store.put_glossary(glossary_row(entity_id="op:luffy", first_appearance_ordinal=1))

    rows = store.glossary_entries(_ANIME)

    assert [r.first_appearance_ordinal for r in rows] == [1]


def test_an_entry_without_a_delta_reference_has_no_first_appearance() -> None:
    """용어 행·표면 등장 전용 엔트리는 참조가 없다 — 미상을 1로 채우면 없는 사실이 화면에 선다."""
    store, _ = make_contract_store()
    store.put_glossary(glossary_row(entity_id="42:term:grand-line", is_person=False))

    rows = store.glossary_entries(_ANIME)

    assert [r.first_appearance_ordinal for r in rows] == [None]


def test_the_first_appearance_column_does_not_change_the_row_order() -> None:
    """빈도순 정렬은 그대로다 — 새 열은 판단 재료지 줄 세우는 축이 아니다."""
    store, _ = make_contract_store()
    store.put_glossary(glossary_row(entity_id="op:zoro", exposure_count=3, first_appearance_ordinal=6))
    store.put_glossary(glossary_row(entity_id="op:luffy", exposure_count=9, first_appearance_ordinal=1))

    rows = store.glossary_entries(_ANIME)

    assert [r.entity_id for r in rows] == ["op:luffy", "op:zoro"]
    assert [r.first_appearance_ordinal for r in rows] == [1, 6]


# ── 결정적 기판(잡 상태) ──────────────────────────────────────────────
def _job_with_collect_units() -> tuple[InMemoryJobStore, JobSpec]:
    job_store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(anime_id=_ANIME)
    place_running_job(job_store, spec, clock)
    for unit, status in (
        ("collect:episode:n=1", StepStatus.DONE),
        ("collect:episode:n=2", StepStatus.DONE),
        ("collect:episode:n=3", StepStatus.FAILED),
    ):
        job_store.upsert_step(
            job_id=spec.job_id,
            anime_id=_ANIME,
            node="collect",
            unit_key=unit,
            status=status,
            at=clock(),
            isolated=status is StepStatus.FAILED,
        )
    return job_store, spec


def test_a_stage_reports_how_many_units_ran_and_how_many_succeeded() -> None:
    job_store, spec = _job_with_collect_units()

    row = job_status(job_store, spec.job_id)

    assert row is not None
    assert row.stage_states["collect"]["unit_count"] == 3
    assert row.stage_states["collect"]["succeeded_count"] == 2


def test_the_stage_verdict_row_does_not_swallow_the_unit_counts() -> None:
    """판정 행은 단계 축의 스냅샷이라 단위 수를 들고 있지 않다 — 그 축은 늘 단위 행에서 센다."""
    job_store, spec = _job_with_collect_units()
    job_store.upsert_step(
        job_id=spec.job_id,
        anime_id=_ANIME,
        node="collect",
        unit_key="__stage__",
        status=StepStatus.DONE,
        at=_AT,
        isolated_count=1,
    )

    row = job_status(job_store, spec.job_id)

    assert row is not None
    assert row.stage_states["collect"] == {
        "status": "done",
        "isolated_count": 1,
        "unit_count": 3,
        "succeeded_count": 2,
    }


def test_a_stage_nobody_entered_reports_zero_units_rather_than_nothing() -> None:
    """무진입 단계도 원소는 있다(NULL 아님) — 화면이 결손과 0을 구분할 필요가 없게."""
    job_store, spec = _job_with_collect_units()

    row = job_status(job_store, spec.job_id)

    assert row is not None
    assert row.stage_states["materialize"] == {
        "status": "pending",
        "isolated_count": 0,
        "unit_count": 0,
        "succeeded_count": 0,
    }


# ── `-m pg` 라이브 적합성 ─────────────────────────────────────────────
_DSN = os.environ.get("YRIS_TEST_PG_DSN")


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    from tests.support.pg_fixtures import DROP_TABLES, MIGRATION_FILES

    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        cur.execute("DROP SCHEMA IF EXISTS contract CASCADE;")
        cur.execute(f"DROP TABLE IF EXISTS {', '.join(DROP_TABLES)} CASCADE;")
        for name in MIGRATION_FILES:
            cur.execute((_MIGRATIONS / name).read_text(encoding="utf-8"))
    yield conn
    conn.close()


def _insert_delta(cur, *, ordinal: int, version: int, fold_key: str, active: bool) -> None:
    cur.execute(
        "INSERT INTO delta_version(anime_id, episode_ordinal, block, lane, version,"
        " max_episode_touched) VALUES (42, %s, 'episode-summary', 'canon', %s, %s)"
        " RETURNING delta_version_id;",
        (ordinal, version, ordinal),
    )
    (delta_version_id,) = cur.fetchone()
    cur.execute(
        "INSERT INTO delta_fact(delta_version_id, fold_key, kind) VALUES (%s, %s, 'new');",
        (delta_version_id, fold_key),
    )
    if active:
        cur.execute(
            "INSERT INTO delta_active_pointer(anime_id, episode_ordinal, block, active_version)"
            " VALUES (42, %s, 'episode-summary', %s)"
            " ON CONFLICT (anime_id, episode_ordinal, block)"
            " DO UPDATE SET active_version = EXCLUDED.active_version;",
            (ordinal, version),
        )


@pytest.mark.pg
def test_sql_glossary_surface_shows_the_earliest_active_appearance(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO glossary_entry(anime_id, entity_id, surface_en, display_ko, is_person,"
            " provenance, match_stage, exposure_count)"
            " VALUES (42, 'op:luffy', 'Luffy', '루피', true, 'llm-generated', 'llm-judge', 9),"
            " (42, '42:term:grand-line', 'Grand Line', NULL, false, 'llm-generated', 'semantic', 4);"
        )
        _insert_delta(cur, ordinal=7, version=1, fold_key="op:luffy", active=True)
        _insert_delta(cur, ordinal=3, version=1, fold_key="op:luffy", active=True)
        cur.execute(
            "SELECT entity_id, first_appearance_ordinal FROM contract.v_glossary"
            " WHERE anime_id = 42 ORDER BY entity_id;"
        )
        rows = dict(cur.fetchall())
    assert rows["op:luffy"] == 3  # 최소 통산 회차.
    assert rows["42:term:grand-line"] is None  # 용어 행은 fold 키 공간 밖 — 미상은 미상.


@pytest.mark.pg
def test_sql_first_appearance_ignores_a_superseded_delta_version(pg_conn) -> None:
    # 재추출은 새 버전을 append하고 포인터를 넘긴다 — 옛 버전이 들고 있던 등장은 철회된 사실이다.
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO glossary_entry(anime_id, entity_id, surface_en, display_ko, is_person,"
            " provenance, match_stage, exposure_count)"
            " VALUES (42, 'op:luffy', 'Luffy', '루피', true, 'llm-generated', 'llm-judge', 9);"
        )
        _insert_delta(cur, ordinal=2, version=1, fold_key="op:luffy", active=False)
        _insert_delta(cur, ordinal=2, version=2, fold_key="op:other", active=True)
        _insert_delta(cur, ordinal=8, version=1, fold_key="op:luffy", active=True)
        cur.execute(
            "SELECT first_appearance_ordinal FROM contract.v_glossary"
            " WHERE entity_id = 'op:luffy';"
        )
        (ordinal,) = cur.fetchone()
    assert ordinal == 8  # 2화의 등장은 비활성 버전에만 남아 있다.


@pytest.mark.pg
def test_sql_job_status_counts_units_and_successes_per_stage(pg_conn) -> None:
    jid = "00000000-0000-0000-0000-0000000000c4"
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO pipeline_job(job_id, anime_id, job_type, status, created_at, updated_at)"
            " VALUES (%s, 42, 'onboarding', 'running', now(), now());",
            (jid,),
        )
        cur.execute(
            "INSERT INTO pipeline_step_state(job_id, anime_id, node, unit_key, status, updated_at,"
            " isolated, isolated_count) VALUES"
            " (%s, 42, 'collect', 'collect:episode:n=1', 'done', now(), false, 0),"
            " (%s, 42, 'collect', 'collect:episode:n=2', 'done', now(), false, 0),"
            " (%s, 42, 'collect', 'collect:episode:n=3', 'failed', now(), true, 0),"
            " (%s, 42, 'collect', '__stage__', 'done', now(), false, 1);",
            (jid, jid, jid, jid),
        )
        cur.execute("SELECT stage_states FROM contract.v_job_status WHERE job_id = %s;", (jid,))
        (stage_states,) = cur.fetchone()
    assert stage_states["collect"] == {
        "status": "done",
        "isolated_count": 1,
        "unit_count": 3,
        "succeeded_count": 2,
    }
    assert stage_states["extract"]["unit_count"] == 0  # 무진입 단계도 0이지 결손이 아니다.
