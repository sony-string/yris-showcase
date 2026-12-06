"""글로서리 등재 철회 계약 표면(0121) — 표시·소비 제외·재산출 억제.

존재 이유(실측 사고): 원작 문서가 이름 없는 인물을 부르는 서술구(「a girl」)가 인물 엔티티로 민팅돼
음차 「어 걸」이 등재됐고, 관계도·요약 본문까지 그 표기가 실렸다. 어드민이 쓸 수 있는 표면은 표기
교정뿐인데 그 채널은 「이 표기를 저 표기로」만 말할 수 있다 — 등재 자체가 잘못된 행 앞에서는 고쳐 쓸
표기가 애초에 없어 원리적으로 무력하다.

이 파일이 보는 것은 둘이다. ⓐ 철회가 **표시**인가(행이 남고 스탬프가 붙는가 — 지우면 완결도 판정이
그 엔티티를 다시 요구해 같은 표기가 되살아난다). ⓑ **기계 재산출이 철회를 풀지 못하는가**(해제는
사람의 새 판정 하나뿐이다). 표시가 소비까지 닿는지(강제 주입·표기 교체·마스킹 표면·자막 표면 연결에서
빠지고 그 표면이 일반 번역으로 흐르는지)는 그 축의 소유 모듈 쪽 suite(`test_store_bridge.py`)가 본다.

라이브 왕복은 이 파일의 `-m pg` 절이 담당한다.
"""

from __future__ import annotations

import os
import pathlib
from dataclasses import replace
from datetime import UTC, datetime

import pytest
from contracts import enums
from contracts.store_memory import GlossaryRow
from observability.trace import CollectingAlertSink, RunObserver
from orchestration.nodes import NodeContext
from pipeline.materialize.models import LANG_KO
from pipeline.materialize.relevance import SharedRelevance
from pipeline.process.config import ProcessConfig
from pipeline.process.models import UnitKind
from pipeline.process.node import ProcessNode
from pipeline.process.ports import AnimeTitles

from tests.support.builders import config_snapshot, make_spec
from tests.support.process_builders import (
    FakeEmbeddingClient,
    FakeGlossaryLlm,
    FakeRosterSource,
    FakeSummaryLlm,
    InMemoryProcessRepository,
    make_delta,
    make_entity,
    roster,
)
from tests.support.publish_fixtures import make_contract_store

_AT = datetime(2026, 8, 4, 9, 0, tzinfo=UTC)
_LATER = datetime(2026, 8, 4, 15, 0, tzinfo=UTC)
_ACTOR = "김검수"
_OTHER_ACTOR = "박검수"
_ANIME = 42
_ENTITY = "21:character:iso:d9d27f5bd36d"  # 실측 — 서술구가 받은 격리 인물 키


def _row(**kw) -> GlossaryRow:
    base = dict(
        entity_id=_ENTITY,
        anime_id=_ANIME,
        lang="ko",
        surface_en="a girl",
        display_ko="어 걸",
        is_person=True,
        provenance="llm-generated",
        match_stage="transliteration",
        exposure_count=3,
    )
    base.update(kw)
    return GlossaryRow(**base)


def _store(*rows: GlossaryRow):
    store, _jobs = make_contract_store()
    for row in rows or (_row(),):
        store.put_glossary(row)
    return store


# ── 계약 표면 — 표시(행 보존) ─────────────────────────────────────────
def test_withdrawal_stamps_the_row_instead_of_dropping_it() -> None:
    """행이 남는 근거가 감사 하나가 아니다 — 완결도 판정이 행 존재를 세므로 지우면 재산출이 돈다."""
    store = _store()

    assert store.withdraw_glossary_entry(_ANIME, _ENTITY, "이름이 아니다", actor_name=_ACTOR, at=_AT)

    row = store.glossary_entries(_ANIME)[0]
    assert row.is_withdrawn
    assert (row.withdrawn_at, row.withdrawn_by, row.withdraw_reason) == (
        _AT,
        _ACTOR,
        "이름이 아니다",
    )
    assert row.display_ko == "어 걸"  # 등재 내용은 그대로 남는다(삭제가 아니라 표시).


def test_the_read_surface_keeps_withdrawn_rows_in_its_population() -> None:
    """무엇을 물렀는지 안 보이면 재등재 판단이 서지 않고, 철회가 없던 등재와 구분되지 않는다."""
    store = _store(_row(), _row(entity_id="21:character:koby", surface_en="Koby", display_ko="코비"))
    store.withdraw_glossary_entry(_ANIME, _ENTITY, actor_name=_ACTOR, at=_AT)

    rows = {r.entity_id: r for r in store.glossary_entries(_ANIME)}

    assert set(rows) == {_ENTITY, "21:character:koby"}  # 모수 = 등재 전체(0114 규율 유지)
    assert rows["21:character:koby"].is_withdrawn is False


def test_withdrawing_twice_is_a_success_that_keeps_the_first_stamp() -> None:
    """반환은 「이 등재가 철회 상태인가」다 — 재시도를 오류로 돌리면 정합 재수행이 매번 실패한다."""
    store = _store()
    store.withdraw_glossary_entry(_ANIME, _ENTITY, "오등재", actor_name=_ACTOR, at=_AT)

    assert store.withdraw_glossary_entry(
        _ANIME, _ENTITY, "다시 물러본다", actor_name=_OTHER_ACTOR, at=_LATER
    )

    row = store.glossary_entries(_ANIME)[0]
    assert (row.withdrawn_at, row.withdrawn_by, row.withdraw_reason) == (_AT, _ACTOR, "오등재")


def test_withdrawing_an_entry_that_does_not_exist_is_refused() -> None:
    # 위장 성공 금지 — 오타로 친 키에도 성공을 돌려주면 어드민은 물러졌다고 믿는다.
    store = _store()
    with pytest.raises(enums.ContractEnumError):
        store.withdraw_glossary_entry(_ANIME, "21:character:nobody", actor_name=_ACTOR, at=_AT)


def test_withdraw_glossary_entry_requires_an_actor_for_audit() -> None:
    # 철회자 감사(쓰기 계약 공통) — SQL 함수도 같은 거부다.
    store = _store()
    with pytest.raises(enums.ContractEnumError):
        store.withdraw_glossary_entry(_ANIME, _ENTITY, actor_name=None, at=_AT)


@pytest.mark.parametrize("entity_id", ["", "   "], ids=["empty-key", "blank-key"])
def test_withdraw_glossary_entry_rejects_an_empty_target_key(entity_id: str) -> None:
    # 빈 키는 어떤 등재도 지목하지 못한다 — 「대상 없음」이 아니라 입력 위반으로 거른다.
    store = _store()
    with pytest.raises(enums.ContractEnumError):
        store.withdraw_glossary_entry(_ANIME, entity_id, actor_name=_ACTOR, at=_AT)


# ── 재산출 억제 — 기계가 어드민 판정을 풀지 못한다 ────────────────────
def _process_repo() -> InMemoryProcessRepository:
    repo = InMemoryProcessRepository()
    repo.titles[_ANIME] = AnimeTitles(title_ko="원피스", title_ko_provenance="collected")
    repo.entities[_ANIME] = [make_entity("21:character:koby", "Koby", reveal_episode=1)]
    repo.deltas[_ANIME] = [
        make_delta("d1", text="Koby trains.", n=1, entity_ids=("21:character:koby",))
    ]
    repo.facts[_ANIME] = []
    return repo


def _run_glossary_unit(repo: InMemoryProcessRepository) -> None:
    node = ProcessNode(
        repository=repo,
        embedding_client=FakeEmbeddingClient(),
        glossary_llm=FakeGlossaryLlm(transliterations={"Koby": "코비"}),
        summary_llm=FakeSummaryLlm(),
        roster_source=FakeRosterSource(rosters={_ANIME: roster()}),
        relevance=SharedRelevance(),
        process_config=ProcessConfig(
            embedding_dimension=8,
            embedding_char_cap=1000,
            ko_name_coverage_threshold=0.0,
            person_deterministic_stage_threshold=0.0,
            recap_window_k=2,
            rollup_interval_k=12,
            sweep_min_episodes=2,
            sweep_min_frequency=2,
            season_summary_max_sentences=3,
            season_summary_max_chars=600,
            season_summary_retry_k=2,
            topic_collision_threshold=0.7,
            cast_match_ratio_min=0.5,
        ),
    )
    spec = make_spec(anime_id=_ANIME)
    ctx = NodeContext(
        job=spec,
        config=config_snapshot(),
        observer=RunObserver.for_job(spec.job_id, CollectingAlertSink()),
    )
    unit = next(u for u in node.plan(spec, ctx.config) if u.coords["kind"] == UnitKind.GLOSSARY.value)
    node.run(unit, ctx)


def test_regeneration_does_not_resurrect_a_withdrawn_entry() -> None:
    """다음 잡이 같은 표기를 다시 쓰면 철회는 한 바퀴짜리가 된다 — 산출 경로가 스탬프를 못 만진다."""
    repo = _process_repo()
    _run_glossary_unit(repo)
    written = repo.glossary_entries(_ANIME)[0]
    repo.write_glossary_entry(
        replace(written, withdrawn_at=_AT, withdrawn_by=_ACTOR, withdraw_reason="오등재")
    )

    _run_glossary_unit(repo)

    row = repo.glossary_entries(_ANIME)[0]
    assert row.is_withdrawn
    assert (row.withdrawn_by, row.withdraw_reason) == (_ACTOR, "오등재")


def test_a_withdrawn_entry_still_counts_as_covered_for_completeness() -> None:
    """건너뛰기가 영구 미완결이 되면 매 잡 재실행 + LLM 콜이다 — 행이 남아 있으니 커버리지는 찬다."""
    repo = _process_repo()
    _run_glossary_unit(repo)
    written = repo.glossary_entries(_ANIME)[0]
    repo.write_glossary_entry(replace(written, withdrawn_at=_AT, withdrawn_by=_ACTOR))

    covered = {e.entity_id for e in repo.glossary_entries(_ANIME)}
    assert {e.entity_id for e in repo.entity_names(_ANIME)} <= covered


def test_a_manual_correction_is_the_release_path() -> None:
    """교정 = 재등재 = 해제(0103과 같은 계보) — 별도 해제 표면을 두면 되돌릴 길이 영영 없다."""
    repo = _process_repo()
    _run_glossary_unit(repo)
    written = repo.glossary_entries(_ANIME)[0]
    repo.write_glossary_entry(replace(written, withdrawn_at=_AT, withdrawn_by=_ACTOR))

    assert repo.update_glossary_display_ko(_ANIME, written.entity_id, "ko", "코비")

    row = repo.glossary_entries(_ANIME)[0]
    assert row.is_withdrawn is False
    assert (row.withdrawn_at, row.withdrawn_by, row.withdraw_reason) == (None, None, None)


# ── `-m pg` 라이브 왕복(DSN 미설정 시 skip) ────────────────────────────
_DSN = os.environ.get("YRIS_TEST_PG_DSN")
_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    from tests.support.pg_fixtures import DROP_TABLES, MIGRATION_FILES

    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        cur.execute("DROP SCHEMA IF EXISTS contract CASCADE;")
        cur.execute("DROP ROLE IF EXISTS yris_admin_api_probe;")
        cur.execute(f"DROP TABLE IF EXISTS {', '.join(DROP_TABLES)} CASCADE;")
        for name in MIGRATION_FILES:
            cur.execute((_MIGRATIONS / name).read_text(encoding="utf-8"))
    yield conn
    conn.close()


def _seed(cur, *, entity_id: str = _ENTITY, surface_en: str = "a girl", display_ko: str = "어 걸"):
    cur.execute(
        "INSERT INTO glossary_entry (anime_id, entity_id, surface_en, display_ko, is_person,"
        " provenance, match_stage, exposure_count) VALUES (%s,%s,%s,%s,%s,%s,%s,%s)",
        (_ANIME, entity_id, surface_en, display_ko, True, "llm-generated", "transliteration", 3),
    )


@pytest.mark.pg
def test_sql_withdrawal_stamps_the_row_instead_of_deleting_it(pg_conn) -> None:
    """행은 남고 스탬프만 붙는다 — 지우면 완결도 판정이 그 엔티티를 다시 요구한다."""
    with pg_conn.cursor() as cur:
        _seed(cur)
        cur.execute(
            "SELECT contract.withdraw_glossary_entry(%s, %s, %s, %s)",
            (_ANIME, _ENTITY, _OTHER_ACTOR, "이름이 아니다"),
        )
        assert cur.fetchone()[0] is True
        cur.execute(
            "SELECT display_ko, is_withdrawn, withdrawn_by, withdraw_reason,"
            " (withdrawn_at IS NOT NULL) AS stamped"
            " FROM contract.v_glossary WHERE anime_id = %s",
            (_ANIME,),
        )
        assert cur.fetchall() == [("어 걸", True, _OTHER_ACTOR, "이름이 아니다", True)]


@pytest.mark.pg
def test_sql_withdrawal_is_idempotent_and_keeps_the_first_stamp(pg_conn) -> None:
    # 최초 철회자·시각이 감사의 값이다 — 두 번째 호출이 덮으면 누가 처음 물렀는지가 사라진다.
    with pg_conn.cursor() as cur:
        _seed(cur)
        cur.execute(
            "SELECT contract.withdraw_glossary_entry(%s, %s, %s, %s)",
            (_ANIME, _ENTITY, _ACTOR, "오등재"),
        )
        cur.execute("SELECT withdrawn_at FROM glossary_entry WHERE anime_id = %s", (_ANIME,))
        first_stamp = cur.fetchone()[0]
        cur.execute(
            "SELECT contract.withdraw_glossary_entry(%s, %s, %s, %s)",
            (_ANIME, _ENTITY, _OTHER_ACTOR, "다시"),
        )
        assert cur.fetchone()[0] is True
        cur.execute(
            "SELECT withdrawn_at, withdrawn_by, withdraw_reason FROM glossary_entry"
            " WHERE anime_id = %s",
            (_ANIME,),
        )
        assert cur.fetchall() == [(first_stamp, _ACTOR, "오등재")]


@pytest.mark.pg
@pytest.mark.parametrize(
    ("entity_id", "actor_name"),
    [(_ENTITY, None), (_ENTITY, "  "), ("  ", _ACTOR), ("21:character:nobody", _ACTOR)],
    ids=["no-actor", "blank-actor", "blank-key", "unregistered-key"],
)
def test_sql_withdrawal_rejects_the_same_violations_as_python(
    pg_conn, entity_id: str, actor_name: str | None
) -> None:
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        _seed(cur)
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        cur.execute(
            "SELECT contract.withdraw_glossary_entry(%s, %s, %s)",
            (_ANIME, entity_id, actor_name),
        )


@pytest.mark.pg
def test_sql_the_withdrawal_stamp_pair_is_enforced_by_the_table(pg_conn) -> None:
    # 시각과 철회자는 함께만 의미가 있다 — 한쪽만 있는 행은 감사에서 읽을 수 없다.
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.CheckViolation):
        cur.execute(
            "INSERT INTO glossary_entry (anime_id, entity_id, surface_en, display_ko, is_person,"
            " provenance, match_stage, exposure_count, withdrawn_at)"
            " VALUES (%s,%s,%s,%s,%s,%s,%s,%s, now())",
            (_ANIME, _ENTITY, "a girl", "어 걸", True, "llm-generated", "transliteration", 3),
        )


@pytest.mark.pg
def test_sql_the_pipeline_reads_the_stamp_and_stops_consuming_the_row(pg_conn) -> None:
    """생산자 스토어가 스탬프를 읽어야 소비 제외가 프로덕션에서도 성립한다(결정적 기판과 같은 판정).

    스탬프를 읽지 못하면 결정적 기판의 소비 제외는 전부 초록인 채 프로덕션만 철회를 모른다 —
    그 상태가 곧 「물렀다고 믿는 표기가 다음 뷰에 그대로 나온다」다.
    """
    from pipeline.collect.store import InMemoryCollectStore
    from pipeline.extract.store import InMemoryDeltaStore
    from pipeline.materialize.localize import Localizer
    from pipeline.materialize.models import BLOCK_WORLD_MEMO
    from pipeline.process.store_pg import PostgresProcessTables
    from pipeline.store_bridge import MaterializeRepositoryBridge
    from pipeline.store_pg_base import PgDatabase
    from pipeline.subtitle.store_memory import InMemorySubtitleStore
    from registry.store import InMemoryRegistryStore

    from tests.support.materialize import FixtureLlm

    with pg_conn.cursor() as cur:
        _seed(cur)
        _seed(cur, entity_id="21:character:koby", surface_en="Koby", display_ko="코비")
        cur.execute(
            "SELECT contract.withdraw_glossary_entry(%s, %s, %s)", (_ANIME, _ENTITY, _ACTOR)
        )

    database = PgDatabase(dsn=_DSN)
    try:
        tables = PostgresProcessTables(database)
        stored = {e.entity_id: e for e in tables.glossary_entries(_ANIME)}
        assert stored[_ENTITY].is_withdrawn
        assert stored["21:character:koby"].is_withdrawn is False
        bridge = MaterializeRepositoryBridge(
            delta_store=InMemoryDeltaStore(),
            registry=InMemoryRegistryStore(),
            collect=InMemoryCollectStore(),
            process=tables,
            subtitle=InMemorySubtitleStore(),
            ordinals=lambda _a: [1],
            blocks=(),
        )
        rows = bridge.glossary(_ANIME, LANG_KO)
        assert [r.entity_id for r in rows] == ["21:character:koby"]

        llm = FixtureLlm(table={"Koby meets a girl.": "코비는 소녀를 만난다."})
        result = Localizer(llm, model="gemini-3.5-flash").localize_payload(
            {"text": "Koby meets a girl."}, block=BLOCK_WORLD_MEMO, glossary_rows=rows
        )
        assert result.payload["text"] == "코비는 소녀를 만난다."  # 일반 번역 경로로 흐른다
    finally:
        database.close()


@pytest.mark.pg
def test_sql_regeneration_upsert_never_clears_the_withdrawal(pg_conn) -> None:
    """산출 upsert의 SET 목록에 철회 3열이 없다 — 있으면 어드민 판정이 다음 잡 한 바퀴에 풀린다."""
    from pipeline.process.store_pg import PostgresProcessTables
    from pipeline.store_pg_base import PgDatabase

    with pg_conn.cursor() as cur:
        _seed(cur)
        cur.execute(
            "SELECT contract.withdraw_glossary_entry(%s, %s, %s)", (_ANIME, _ENTITY, _ACTOR)
        )

    database = PgDatabase(dsn=_DSN)
    try:
        tables = PostgresProcessTables(database)
        stored = tables.glossary_entry_row(_ANIME, _ENTITY)
        tables.write_glossary_entry(replace(stored, display_ko="어 걸 재산출"))
        assert tables.glossary_entry_row(_ANIME, _ENTITY).is_withdrawn
    finally:
        database.close()


@pytest.mark.pg
def test_sql_a_manual_correction_releases_the_withdrawal(pg_conn) -> None:
    # 교정이 곧 재등재다 — 스탬프 3열이 함께 비워져야 산출 불리언이 풀린다.
    from pipeline.process.store_pg import PostgresProcessTables
    from pipeline.store_pg_base import PgDatabase

    with pg_conn.cursor() as cur:
        _seed(cur)
        cur.execute(
            "SELECT contract.withdraw_glossary_entry(%s, %s, %s)", (_ANIME, _ENTITY, _ACTOR)
        )

    database = PgDatabase(dsn=_DSN)
    try:
        tables = PostgresProcessTables(database)
        assert tables.update_glossary_display_ko(_ANIME, _ENTITY, "ko", "소녀")
        row = tables.glossary_entry_row(_ANIME, _ENTITY)
        assert row.is_withdrawn is False
        assert (row.withdrawn_by, row.withdraw_reason) == (None, None)
    finally:
        database.close()


@pytest.mark.pg
def test_admin_role_executes_the_withdrawal_without_raw_grant(pg_conn) -> None:
    """SECURITY DEFINER — admin 롤이 raw 테이블 GRANT 없이 계약 함수로 철회한다(anti-corruption)."""
    with pg_conn.cursor() as cur:
        _seed(cur)
        cur.execute("CREATE ROLE yris_admin_api_probe;")
        cur.execute("GRANT USAGE ON SCHEMA contract TO yris_admin_api_probe;")
        cur.execute(
            "GRANT EXECUTE ON FUNCTION"
            " contract.withdraw_glossary_entry(BIGINT, TEXT, TEXT, TEXT) TO yris_admin_api_probe;"
        )
        cur.execute("SET ROLE yris_admin_api_probe;")
        cur.execute(
            "SELECT contract.withdraw_glossary_entry(%s, %s, %s)", (_ANIME, _ENTITY, _ACTOR)
        )
        assert cur.fetchone()[0] is True
        with pytest.raises(Exception, match="permission denied"):
            cur.execute("SELECT 1 FROM glossary_entry;")
        cur.execute("RESET ROLE;")
