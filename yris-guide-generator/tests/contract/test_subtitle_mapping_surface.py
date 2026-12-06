"""자막 매핑 통합 표면 — 붙은 매핑 + 검수 대상 한 뷰(0093).

존재 이유(실검수 실측): 자막 파일↔회차 매핑이 **해소되면 계약 어디에도 나오지 않았다**. 미해소분만
담는 큐 뷰가 유일한 자막 매핑 표면이라, 자막이 전부 정상 매핑된 작품의 검수 화면은 빈 화면이 됐고
그 빈자리를 축이 다른 소스 매핑 큐(TMDB 회차 제목)가 채웠다 — 화면은 「자막 매핑」인데 행은
TMDB였고, 확정 버튼은 자막 명령 유형을 그 행에 적재했다(소화기가 달라 영영 소화되지 않는다).
그 큐 뷰는 이 표면이 모수를 흡수한 뒤 내렸다(소비처 0).

여기서 고정하는 계약:
  ① 붙은 매핑과 검수 대상이 **한 표면**에 실리고, 갈래는 `status` 한 축으로 읽는다.
  ② 붙은 매핑의 (엔트리,파일)은 생산자가 적재한 키를 되가른 값이다 — 확정 명령 target_key와 같다.
  ③ 두 표면(자막·소스 매핑)은 확정 명령 유형이 다르고, 그 축이 값으로 드러난다.
"""

from __future__ import annotations

import os
import pathlib
import re
from datetime import UTC, datetime

import pytest
from adapters.base import Provenance
from contracts import enums
from pipeline.collect.store import InMemoryCollectStore
from pipeline.collect.types import AxisEntry
from pipeline.store_bridge import CollectSubtitleAxis
from pipeline.subtitle.mapping import make_mapping_correct_digester
from pipeline.subtitle.records import MappingIssue, SourceEntry
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.publish_fixtures import make_contract_store, mapping_issue_row, node_context

_AT = datetime(2026, 8, 4, 12, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_ANIME = 42
_SOURCE = "subs"
_ENTRY = "anilist-21"
_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_DDL = (_MIGRATIONS / "0093_publish_contract_subtitle_mapping_surface.sql").read_text(
    encoding="utf-8"
)


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_the_unified_view_is_not_named_a_queue() -> None:
    """이 표면은 처리 대기 목록이 아니라 매핑 상태 전체다 — queue로 부르면 정상 행이 미처리로 읽힌다."""
    assert "CREATE OR REPLACE VIEW contract.v_subtitle_mapping AS" in _DDL
    assert "v_subtitle_mapping_queue" not in _DDL


def test_the_view_unions_the_bound_mappings_and_the_review_targets() -> None:
    assert "FROM episode_source_mapping esm" in _DDL
    assert "FROM subtitle_mapping_issue smi" in _DDL
    assert "UNION ALL" in _DDL
    assert "WHERE smi.is_resolved = false;" in _DDL  # 해소분은 위 갈래가 싣는다(중복 금지)


def test_the_bound_branch_reads_the_subtitle_source_only() -> None:
    """키 조립 규칙이 소스마다 다르다 — 술어를 「TMDB가 아닌 것」으로 두면 엉뚱하게 쪼갠 값이 나온다."""
    assert "WHERE esm.source_id = 'subs'" in _DDL
    assert "esm.episode_ordinal IS NOT NULL" in _DDL


def test_the_state_vocabulary_matches_the_contract_enum() -> None:
    for state in enums.MAPPING_STATES:
        assert f"'{state}'" in _DDL
    assert "AS mapping_state" in _DDL


def test_both_surfaces_carry_their_own_confirm_command_type() -> None:
    """화면이 명령 유형을 추측하면 축이 섞인 순간 적재만 되고 소화가 안 되는 명령이 쌓인다."""
    flat = re.sub(r"\s+", " ", _DDL)
    assert flat.count("'mapping_correct'::TEXT AS command_type") == 2  # 자막 축 두 갈래
    assert "'source_mapping_correct'::TEXT AS command_type" in flat


def test_the_subtitle_surface_exposes_no_column_named_source_key() -> None:
    """소비 화면이 두 표면을 가르는 판별에 그 필드의 존재를 쓴다 — 실으면 판별이 뒤집힌다.

    내부 조립 키를 **읽는** 것은 자유다(파일·엔트리를 되가르는 재료다). 금지는 그 이름의 **출력
    컬럼**이다.
    """
    flat = re.sub(r"\s+", " ", _DDL)
    view = flat[
        flat.index("VIEW contract.v_subtitle_mapping") : flat.index("v_source_mapping_queue 개정")
    ]  # 0093은 불변 장부다 — 그때 그 파일이 자막 뷰 뒤에 소스 축 큐를 얹었다.
    assert "AS source_key" not in view
    assert "AS entry," in view and "AS file," in view  # 식별은 이 두 값이 전부다


def test_the_new_surface_is_granted_to_the_admin_role_only() -> None:
    assert "GRANT SELECT ON contract.v_subtitle_mapping TO yris_admin_api" in _DDL
    assert "GRANT SELECT ON episode_source_mapping" not in _DDL
    assert "GRANT SELECT ON subtitle_mapping_issue" not in _DDL


def test_the_subtitle_surface_does_not_touch_the_backing_tables() -> None:
    """백킹 raw는 타 슬라이스 소유다 — 이 파일은 그 위 뷰만 등재한다(0043·0091 선례)."""
    assert "ALTER TABLE subtitle_mapping_issue" not in _DDL
    assert "ALTER TABLE episode_source_mapping" not in _DDL
    assert "CREATE TABLE" not in _DDL


# ── 통합 표면(생산자 경로 위) ─────────────────────────────────────────
def _axis_entry(ordinal: int) -> AxisEntry:
    return AxisEntry(
        ordinal=ordinal,
        season=1,
        in_season_no=ordinal,
        title=f"Episode {ordinal}",
        provenance=Provenance("fandom", "r1"),
    )


def _wired(*, resolved: int = 5) -> tuple:
    """생산자 경로로 자막 매핑을 적재한 계약 스토어 — 픽스처 쌍둥이를 두지 않는다.

    해소 행은 자막 슬라이스가 실제로 쓰는 통로(`CollectSubtitleAxis.record_subs_mapping`)로 넣는다.
    그래야 이 표면이 되가르는 키와 생산자가 조립하는 키가 같다는 것이 증명된다.
    """
    collect = InMemoryCollectStore()
    collect.put_axis(_ANIME, tuple(_axis_entry(n) for n in range(1, 9)))
    axis = CollectSubtitleAxis(store=collect)
    subtitle = InMemorySubtitleStore()
    subtitle.put_source_entry(
        SourceEntry(
            anime_id=_ANIME,
            source=_SOURCE,
            entry=_ENTRY,
            entry_url="https://subs.example/entry/21",
            file_count=1790,
        )
    )
    for n in range(1, resolved + 1):
        axis.record_subs_mapping(_ANIME, _ENTRY, f"[Group] ONE PIECE - {n:02d}.srt", n, "auto")
    store, job_store = make_contract_store(
        source_mapping_source=collect, subtitle_status_source=subtitle
    )
    return store, job_store, collect, axis, subtitle


def test_the_surface_carries_the_bound_mappings_that_no_view_used_to_expose() -> None:
    """해소분 5행 — 종전에는 raw 테이블에만 있어 어드민 표면 어디에도 나오지 않던 행들이다."""
    store, *_ = _wired()
    rows = store.subtitle_mapping(_ANIME)
    assert [(r.file, r.episode_ordinal) for r in rows] == [
        (f"[Group] ONE PIECE - {n:02d}.srt", n) for n in range(1, 6)
    ]
    assert {r.mapping_state for r in rows} == {"auto_mapped"}
    assert {r.correction_channel for r in rows} == {"auto"}
    assert {r.entry for r in rows} == {_ENTRY}  # 생산자가 조립한 키를 되가른 값
    assert {r.entry_url for r in rows} == {"https://subs.example/entry/21"}


def test_the_review_targets_share_the_surface_with_the_bound_rows() -> None:
    """한 화면에서 답할 질문이 하나라서 표면도 하나다 — 「이 작품 자막이 회차에 제대로 붙었나」."""
    store, *_ = _wired()
    store.put_mapping_issue(
        mapping_issue_row(anime_id=_ANIME, entry=_ENTRY, file="ONE PIECE 13.5 OVA.srt")
    )
    rows = store.subtitle_mapping(_ANIME)
    assert len(rows) == 6
    pending = [r for r in rows if r.mapping_state == "review_required"]
    assert [(r.file, r.episode_ordinal, r.parser_candidates) for r in pending] == [
        ("ONE PIECE 13.5 OVA.srt", None, [5])
    ]
    assert pending[0].file_url  # 육안 확인용 내려받기 링크는 검수 대상 행에만 있다


def test_the_state_axis_is_the_only_place_the_branch_is_read() -> None:
    """갈래를 파생 불리언으로 병기하지 않는다 — 두 벌이 되면 어느 쪽을 보느냐로 화면이 갈린다.

    값이 둘뿐인 것도 계약이다: 차단 의미가 `review_required` 하나에만 붙어야 「미처리 건수」가
    붙은 매핑까지 세지 않는다.
    """
    store, *_ = _wired(resolved=1)
    row = store.subtitle_mapping(_ANIME)[0]
    assert not hasattr(row, "is_resolved")
    assert not hasattr(row, "source_key")  # 표면 판별 축 — 이름이 겹치면 화면이 축을 잘못 고른다
    assert set(enums.MAPPING_STATES) == {"auto_mapped", "review_required"}


def test_who_bound_the_mapping_is_carried_on_its_own_axis() -> None:
    """사람이 붙인 매핑은 다시 물을 대상이 아니다 — 그 구분이 사라지면 재검수 판단이 갈릴 수 없다.

    다만 「붙었나」와 「누가 붙였나」는 다른 질문이라 상태 enum에 섞지 않는다(값 2종 유지).
    """
    store, _jobs, _collect, axis, _subtitle = _wired(resolved=1)
    axis.record_subs_mapping(_ANIME, _ENTRY, "ONE PIECE 13.5 OVA.srt", 2, "manual")
    rows = {r.file: r for r in store.subtitle_mapping(_ANIME)}
    assert rows["ONE PIECE 13.5 OVA.srt"].correction_channel == "manual"
    assert rows["[Group] ONE PIECE - 01.srt"].correction_channel == "auto"
    assert {r.correction_channel for r in rows.values()} <= set(enums.MAPPING_CHANNELS)
    assert {r.mapping_state for r in rows.values()} == {"auto_mapped"}  # 둘 다 붙은 행이다


def test_every_row_carries_the_key_its_confirm_command_needs() -> None:
    """행이 명령 인자를 다 나르지 않으면 어드민은 소스를 따로 열어야 한다(확정 UX 불성립)."""
    store, *_ = _wired(resolved=2)
    for row in store.subtitle_mapping(_ANIME):
        assert row.command_type == "mapping_correct"
        target = {"anime_id": row.anime_id, "source": row.source, "entry": row.entry, "file": row.file}
        enums.validate_target_key(row.command_type, target)  # 계약 형태 검증 통과 = 인자 완비


def test_a_confirm_command_built_from_a_row_is_digested_by_the_subtitle_slice() -> None:
    """명령 키 왕복 — 표면이 낸 키로 만든 확정이 실 소화기에 닿고, 그 행의 갈래가 바뀐다."""
    store, job_store, _collect, axis, subtitle = _wired(resolved=1)
    store.put_mapping_issue(
        mapping_issue_row(anime_id=_ANIME, entry=_ENTRY, file="ONE PIECE 13.5 OVA.srt")
    )
    subtitle.put_mapping_issue(
        MappingIssue(
            anime_id=_ANIME,
            source=_SOURCE,
            entry=_ENTRY,
            file="ONE PIECE 13.5 OVA.srt",
            entry_url="https://subs.example/entry/21",
            file_url="https://subs.example/entry/21/files/ova.srt",
        )
    )
    row = next(
        r for r in store.subtitle_mapping(_ANIME) if r.mapping_state == "review_required"
    )
    command_id = store.enqueue_review_command(
        row.command_type,
        {"anime_id": row.anime_id, "source": row.source, "entry": row.entry, "file": row.file},
        {"ordinal": 6},
        actor_name=_ACTOR,
        at=_AT,
    )
    command = next(c for c in job_store.unfulfilled_commands(_ANIME) if c.command_id == command_id)
    assert make_mapping_correct_digester(subtitle, axis)(command, node_context(_ANIME)) is True

    # 소화 결과가 표면에 그대로 나타난다 — 그 파일이 6화에 붙었고 갈래가 사람 확정으로 바뀐다.
    confirmed = next(
        r for r in store.subtitle_mapping(_ANIME) if r.file == "ONE PIECE 13.5 OVA.srt"
    )
    assert (confirmed.mapping_state, confirmed.episode_ordinal) == ("auto_mapped", 6)
    assert confirmed.correction_channel == "manual"  # 사람이 붙였다는 사실은 별도 축에 남는다


def test_the_source_mapping_surface_declares_the_other_command_axis() -> None:
    """두 표면은 축이 다르다 — 그 사실이 컬럼으로 드러나야 화면이 유형을 섞지 않는다."""
    store, *_ = _wired(resolved=1)
    assert {r.command_type for r in store.subtitle_mapping(_ANIME)} == {"mapping_correct"}
    assert enums.COMMAND_TARGET_KEY_FIELDS["mapping_correct"] != (
        enums.COMMAND_TARGET_KEY_FIELDS["source_mapping_correct"]
    )


# ── 라이브 PG(-m pg — DSN 주입 시) ────────────────────────────────────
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
        cur.execute("DROP ROLE IF EXISTS yris_admin_api_probe;")
        cur.execute(f"DROP TABLE IF EXISTS {', '.join(DROP_TABLES)} CASCADE;")
        for name in MIGRATION_FILES:
            cur.execute((_MIGRATIONS / name).read_text(encoding="utf-8"))
    yield conn
    conn.close()


@pytest.mark.pg
def test_sql_view_puts_bound_mappings_and_review_targets_on_one_surface(pg_conn) -> None:
    sep = "\x1f"
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO subtitle_source_entry(anime_id, source, entry, entry_url)"
            " VALUES (42, 'subs', 'anilist-21', 'https://subs.example/entry/21');"
        )
        cur.execute(
            "INSERT INTO episode_source_mapping(anime_id, source_id, episode_ordinal, source_key,"
            " provenance) VALUES (42, 'subs', 1, %s, 'auto'),"
            " (42, 'subs', 2, %s, 'manual'),"
            " (42, 'tmdb', NULL, 's0e3', 'auto');",  # 축이 다른 행은 이 표면에 오지 않는다
            (f"anilist-21{sep}op-01.srt", f"anilist-21{sep}op-02.srt"),
        )
        cur.execute(
            "INSERT INTO subtitle_mapping_issue(anime_id, source, entry, file, entry_url, file_url,"
            " parser_candidates) VALUES (42, 'subs', 'anilist-21', 'ova.srt',"
            " 'https://subs.example/entry/21', 'https://subs.example/dl/ova.srt', '[5]'::jsonb);"
        )
        cur.execute(
            "SELECT entry, file, episode_ordinal, mapping_state, correction_channel,"
            " entry_url, command_type"
            " FROM contract.v_subtitle_mapping WHERE anime_id = 42 ORDER BY file;"
        )
        rows = cur.fetchall()
    link = "https://subs.example/entry/21"
    assert rows == [
        ("anilist-21", "op-01.srt", 1, "auto_mapped", "auto", link, "mapping_correct"),
        ("anilist-21", "op-02.srt", 2, "auto_mapped", "manual", link, "mapping_correct"),
        ("anilist-21", "ova.srt", None, "review_required", None, link, "mapping_correct"),
    ]


@pytest.mark.pg
def test_sql_the_two_mapping_surfaces_are_told_apart_by_their_columns(pg_conn) -> None:
    """소비 화면의 축 판별 = `source_key` 필드의 유무다 — 실 컬럼 목록으로 그것을 못 박는다."""
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT table_name, column_name FROM information_schema.columns"
            " WHERE table_schema = 'contract'"
            "   AND table_name IN ('v_subtitle_mapping', 'v_source_mapping');"
        )
        columns: dict[str, set[str]] = {}
        for table, column in cur.fetchall():
            columns.setdefault(table, set()).add(column)
    assert "source_key" not in columns["v_subtitle_mapping"]
    assert {"entry", "file", "mapping_state", "correction_channel"} <= columns["v_subtitle_mapping"]
    assert {"source_key", "marker", "source_title_en", "source_title_ko", "source_air_date"} <= (
        columns["v_source_mapping"]
    )


@pytest.mark.pg
def test_sql_source_mapping_keeps_its_columns_and_carries_the_command_axis(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO episode_source_mapping(anime_id, source_id, episode_ordinal, source_key,"
            " provenance, provenance_revision, marker, source_title_en, source_air_date) VALUES"
            " (42, 'tmdb', NULL, 's0e3', 'auto', 'r7', 'tmdb_mapping_unresolved', 'Special',"
            " '2003-12-14');"
        )
        cur.execute(
            "SELECT source_key, marker, source_revision, mapping_state, source_title_en,"
            " source_air_date, command_type FROM contract.v_source_mapping;"
        )
        rows = cur.fetchall()
    assert rows == [
        ("s0e3", "tmdb_mapping_unresolved", "r7", "review_required", "Special", "2003-12-14",
         "source_mapping_correct"),
    ]


@pytest.mark.pg
def test_pg_adapter_reads_both_mapping_surfaces(pg_conn) -> None:
    """어댑터 교차 공백 방지 — 뷰는 있는데 프로덕션만 못 읽는 상태를 여기서 잡는다."""
    from contracts.store_pg import PostgresContractStore
    from pipeline.store_pg_base import PgDatabase

    sep = "\x1f"
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO episode_source_mapping(anime_id, source_id, episode_ordinal, source_key,"
            " provenance, provenance_revision, marker, source_title_ko) VALUES"
            " (42, 'subs', 1, %s, 'auto', NULL, NULL, NULL),"
            " (42, 'tmdb', NULL, 's0e3', 'auto', 'r7', 'tmdb_mapping_unresolved', '스페셜');",
            (f"anilist-21{sep}op-01.srt",),
        )
    store = PostgresContractStore(db=PgDatabase(dsn=str(_DSN)))
    mapped = store.subtitle_mapping(42)
    assert [(r.entry, r.file, r.episode_ordinal, r.mapping_state) for r in mapped] == [
        ("anilist-21", "op-01.srt", 1, "auto_mapped")
    ]
    # 자막 축 행은 소스 매핑 표면의 모수가 아니다 — 같은 행이 두 표면에 뜨면 건수가 갈린다.
    sourced = store.source_mappings(42)
    assert [(r.source_key, r.source_title_ko, r.mapping_state, r.command_type) for r in sourced] == [
        ("s0e3", "스페셜", "review_required", "source_mapping_correct")
    ]
