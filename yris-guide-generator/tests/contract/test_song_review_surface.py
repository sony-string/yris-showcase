"""곡 검수 표면 + 요약 격리 표면 — 읽기 계약 뷰 2종(0090·0091).

곡의 쓰기 경로(계약 ⑥ 등재·재등재)는 완비인데 읽기 표면이 없어 편집 가능 범위가 실질 0이었다:
어드민은 수집된 곡도, 그 곡이 몇 화부터 실리는지도, 어느 줄이 해석되지 못했는지도 볼 수 없었다.
미해석 줄은 잡 안의 관측 마커에만 있어 잡이 끝나면 사라졌다.

요약 격리도 같은 부류다 — 폐기 갈래 컬럼(0085)이 생겼는데 그 위에 계약 뷰가 없어, 검수 화면에는
편집 품질 문제(길이 위반)와 스포일러 문제(누출)가 같은 모양으로 도착했다.

여기서 보는 것: 두 부류가 **한 표면**에 실리고(자산 + 미해석 줄), 미해석 줄이 재등재 호출에 필요한
값을 전부 나르며, 고쳐진 줄은 다음 수집에서 사라진다는 것.
"""

from __future__ import annotations

import os
import pathlib
import re
from datetime import UTC, datetime

import pytest
from adapters.fandom import MusicCatalogRow
from contracts.store_memory import InMemoryContractStore
from pipeline.collect.music import (
    MARKER_OFF_AXIS_RANGE,
    MARKER_UNKNOWN_KIND,
    MARKER_UNPARSED_RANGE,
    normalize_catalog,
)
from pipeline.collect.store import InMemoryCollectStore
from pipeline.store_bridge import ProcessTables

from pipeline.process import models as proc_models
from tests.support.publish_fixtures import make_contract_store

_AT = datetime(2026, 8, 3, 12, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_ANIME = 42
_AXIS = frozenset({1, 2, 3, 4, 5})

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_ISSUE_DDL = (_MIGRATIONS / "0090_collect_anime_song_issue.sql").read_text(encoding="utf-8")
_VIEWS = (_MIGRATIONS / "0091_publish_contract_review_surfaces.sql").read_text(encoding="utf-8")
_FLAT_ISSUE = re.sub(r"\s+", " ", _ISSUE_DDL)


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_issue_table_is_created_idempotently() -> None:
    assert "CREATE TABLE IF NOT EXISTS anime_song_issue" in _ISSUE_DDL
    assert "CREATE INDEX IF NOT EXISTS anime_song_issue_by_anime" in _ISSUE_DDL


def test_issue_rows_do_not_carry_a_fabricated_episode_coordinate() -> None:
    """좌표가 없다는 것이 그 줄이 자산이 되지 못한 이유다 — 자산 표에 섞으면 그 제약이 무너진다."""
    body = _FLAT_ISSUE[_FLAT_ISSUE.index("CREATE TABLE IF NOT EXISTS anime_song_issue") :]
    assert "start_ordinal" not in body
    assert "PRIMARY KEY (anime_id, title, kind, episode_range)" in body


def test_issue_reason_vocabulary_matches_the_code_drop_branches() -> None:
    """어휘가 코드와 갈리면 나중에 쓰는 쪽이 제약에 막힌다(TEXT+CHECK + 코드 검증 병행)."""
    for reason in (MARKER_UNKNOWN_KIND, MARKER_UNPARSED_RANGE, MARKER_OFF_AXIS_RANGE):
        assert f"'{reason}'" in _FLAT_ISSUE


def test_issue_kind_is_kept_as_the_source_wrote_it() -> None:
    """종류가 어휘 밖인 것이 사유인 행이 있다 — 어휘를 강제하면 그 갈래가 기록되지 못한다."""
    assert "CHECK (kind IN" not in _FLAT_ISSUE


def test_song_review_view_unions_assets_and_unparsed_lines() -> None:
    assert "CREATE OR REPLACE VIEW contract.v_song_review_queue" in _VIEWS
    assert "UNION ALL" in _VIEWS
    assert "FROM anime_song s" in _VIEWS
    assert "FROM anime_song_issue i" in _VIEWS


def test_the_new_read_surfaces_are_granted_to_the_admin_role_only() -> None:
    """계약 스키마만 부여하고 raw 테이블은 부여하지 않는다(부패 방지 계층)."""
    assert "GRANT SELECT ON contract.v_song_review_queue TO yris_admin_api" in _VIEWS
    assert "GRANT SELECT ON contract.v_summary_isolation TO yris_admin_api" in _VIEWS
    assert "GRANT SELECT ON anime_song" not in _VIEWS


# ── 곡 검수 표면(생산자 스토어 위) ────────────────────────────────────
def _catalog(**kw) -> MusicCatalogRow:
    base = {"kind": "OP", "title": "We Are!", "artist": "히로시마 키타다니", "episodes": "1-3"}
    base.update(kw)
    return MusicCatalogRow(**base)


def _collected(collect: InMemoryCollectStore, *rows: MusicCatalogRow) -> None:
    """수집 경로 그대로 카탈로그를 적재한다(정규화 → 자산 upsert + 미해석 줄 권위적 교체)."""
    normalized = normalize_catalog(_ANIME, rows, axis_ordinals=_AXIS)
    for song in normalized.songs:
        collect.upsert_song(song)
    collect.replace_song_issues(_ANIME, normalized.issues)


def _store() -> tuple[InMemoryContractStore, InMemoryCollectStore]:
    collect = InMemoryCollectStore()
    store, _jobs = make_contract_store(song_catalog_source=collect)
    return store, collect


def test_the_queue_carries_collected_and_manual_songs_in_first_appearance_order() -> None:
    store, collect = _store()
    _collected(collect, _catalog(), _catalog(kind="ED", title="Memories", episodes="1-2"))
    store.register_song(
        _ANIME, "삽입곡", "가수", "insert", "3", actor_name=_ACTOR, at=_AT
    )

    rows = store.song_review_queue(_ANIME)

    assert [(r.title, r.kind, r.provenance, r.start_ordinal) for r in rows] == [
        ("Memories", "ED", "collected", 1),
        ("We Are!", "OP", "collected", 1),
        ("삽입곡", "insert", "manual", 3),
    ]
    assert all(r.issue is None for r in rows)


@pytest.mark.parametrize(
    ("row", "reason"),
    [
        (_catalog(kind="Insert Song", title="미상 종류곡"), MARKER_UNKNOWN_KIND),
        (_catalog(title="해석 불가곡", episodes="극장판"), MARKER_UNPARSED_RANGE),
        (_catalog(title="축 밖곡", episodes="900"), MARKER_OFF_AXIS_RANGE),
    ],
    ids=["unknown-kind", "unparsed-range", "off-axis-range"],
)
def test_a_line_that_did_not_become_an_asset_still_shows_up_as_a_row(row, reason: str) -> None:
    """마커는 잡이 끝나면 사라진다 — 그 줄이 표면에 없으면 어드민은 고칠 대상을 볼 수 없다."""
    store, collect = _store()
    _collected(collect, row)

    queue = store.song_review_queue(_ANIME)

    assert [(r.title, r.issue, r.start_ordinal) for r in queue] == [(row.title, reason, None)]
    assert queue[0].is_asset() is False


def test_an_unparsed_line_carries_everything_the_reregistration_call_needs() -> None:
    """편집 수단이 기존 등재 계약이라, 인자를 다 주지 못하면 어드민은 소스를 따로 열어야 한다."""
    store, collect = _store()
    _collected(collect, _catalog(title="해석 불가곡", artist="가수", episodes="극장판 1"))

    row = store.song_review_queue(_ANIME)[0]

    assert (row.title, row.kind, row.artist, row.episode_range) == (
        "해석 불가곡",
        "OP",
        "가수",
        "극장판 1",
    )
    # 그 값들로 그대로 재등재가 선다(범위만 사람이 고친다).
    assert store.register_song(
        _ANIME, row.title, row.artist, row.kind, "4", actor_name=_ACTOR, at=_AT
    )


def test_unparsed_lines_sort_after_the_asset_rows() -> None:
    """어드민이 「여기까지가 곡 목록, 아래가 못 읽은 줄」로 읽는다."""
    store, collect = _store()
    _collected(collect, _catalog(), _catalog(title="해석 불가곡", episodes="극장판"))

    rows = store.song_review_queue(_ANIME)

    assert [r.issue is None for r in rows] == [True, False]


def test_a_line_fixed_in_the_source_disappears_from_the_queue_on_the_next_collection() -> None:
    """누적하면 이미 해소된 것이 검수 화면에 영원히 남는다 — 행 수명은 마지막 수집이다."""
    store, collect = _store()
    _collected(collect, _catalog(title="We Are!", episodes="극장판"))
    assert [r.issue for r in store.song_review_queue(_ANIME)] == [MARKER_UNPARSED_RANGE]

    _collected(collect, _catalog(title="We Are!", episodes="1-3"))  # 위키가 표기를 고쳤다

    rows = store.song_review_queue(_ANIME)
    assert [(r.title, r.issue, r.start_ordinal) for r in rows] == [("We Are!", None, 1)]


def test_a_manual_registration_never_lands_as_an_unparsed_line() -> None:
    """사람 입력은 범위 해석 실패를 적재 시점에 거부한다 — 해석 못 한 채 남는 상태가 없다."""
    from pipeline.collect.music import SongRegistrationRejected

    store, _collect = _store()
    with pytest.raises(SongRegistrationRejected):
        store.register_song(_ANIME, "곡", "가수", "OP", "극장판", actor_name=_ACTOR, at=_AT)

    assert store.song_review_queue(_ANIME) == []


def test_the_queue_is_empty_when_the_catalog_surface_is_not_wired() -> None:
    assert InMemoryContractStore().song_review_queue(_ANIME) == []


# ── 요약 격리 표면 ────────────────────────────────────────────────────
def _isolation(**kw) -> proc_models.SummaryIsolation:
    base = {
        "anime_id": _ANIME,
        "kind": proc_models.SummaryKind.SEASON,
        "unit_id": "season:1",
        "boundary_n": 12,
        "leaked_names": ("Ace",),
        "reason": "leak",
    }
    base.update(kw)
    return proc_models.SummaryIsolation(**base)


def test_the_isolation_surface_separates_the_discard_branches() -> None:
    """빈 누출 목록은 「누출 아님」과 「이름 미확보」를 구분하지 못한다 — 갈래가 값으로 있어야 한다."""
    tables = ProcessTables()
    tables.replace_summary_isolations(
        _ANIME,
        [
            _isolation(),
            _isolation(kind=proc_models.SummaryKind.RECAP, unit_id="arc:2", boundary_n=20,
                       leaked_names=(), reason="over-length"),
        ],
    )
    store, _jobs = make_contract_store(summary_isolation_source=tables)

    rows = store.summary_isolations(_ANIME)

    assert [(r.kind, r.unit_id, r.boundary_n, r.reason) for r in rows] == [
        ("recap", "arc:2", 20, "over-length"),
        ("season-summary", "season:1", 12, "leak"),
    ]
    assert rows[1].leaked_names == ("Ace",)


def test_a_row_written_before_the_reason_stamp_reads_as_unknown_rather_than_a_guess() -> None:
    tables = ProcessTables()
    tables.replace_summary_isolations(_ANIME, [_isolation(reason=None)])
    store, _jobs = make_contract_store(summary_isolation_source=tables)

    assert store.summary_isolations(_ANIME)[0].reason is None


def test_the_isolation_surface_is_empty_when_the_process_store_is_not_wired() -> None:
    assert InMemoryContractStore().summary_isolations(_ANIME) == []


# ── `-m pg` 라이브 왕복(DSN 미설정 시 skip) ────────────────────────────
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


@pytest.mark.pg
def test_sql_song_review_view_puts_assets_and_unparsed_lines_on_one_surface(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO anime_song(anime_id, title, kind, artist, start_ordinal, end_ordinal,"
            " episode_range, provenance) VALUES (%s, 'We Are!', 'OP', '가수', 1, 3, '1-3',"
            " 'collected');",
            (_ANIME,),
        )
        cur.execute(
            "INSERT INTO anime_song_issue(anime_id, title, kind, artist, episode_range, reason)"
            " VALUES (%s, '해석 불가곡', 'Insert Song', '', '극장판', 'music_kind_unknown');",
            (_ANIME,),
        )
        cur.execute(
            "SELECT title, kind, start_ordinal, end_ordinal, provenance, issue"
            " FROM contract.v_song_review_queue WHERE anime_id = %s"
            " ORDER BY (issue IS NOT NULL), title COLLATE \"C\";",
            (_ANIME,),
        )
        rows = cur.fetchall()
    assert rows == [
        ("We Are!", "OP", 1, 3, "collected", None),
        ("해석 불가곡", "Insert Song", None, None, "collected", "music_kind_unknown"),
    ]


@pytest.mark.pg
def test_sql_issue_table_rejects_a_reason_outside_the_drop_vocabulary(pg_conn) -> None:
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.CheckViolation):
        cur.execute(
            "INSERT INTO anime_song_issue(anime_id, title, kind, artist, episode_range, reason)"
            " VALUES (%s, 'x', 'OP', '', '1', 'music_catalog_empty');",
            (_ANIME,),
        )


@pytest.mark.pg
def test_sql_summary_isolation_view_exposes_the_discard_branch(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO reading_summary_isolation(anime_id, kind, unit_id, boundary_n,"
            " leaked_names, reason) VALUES (%s, 'season-summary', 'season:1', 12,"
            " ARRAY['Ace'], 'leak');",
            (_ANIME,),
        )
        cur.execute(
            "SELECT kind, unit_id, boundary_n, reason, leaked_names"
            " FROM contract.v_summary_isolation WHERE anime_id = %s;",
            (_ANIME,),
        )
        rows = cur.fetchall()
    assert rows == [("season-summary", "season:1", 12, "leak", ["Ace"])]


@pytest.mark.pg
def test_pg_adapter_reads_both_new_surfaces(pg_conn) -> None:
    """SQL 뷰만 있고 어댑터 메서드가 없던 교차 공백의 왕복(표면 일치 대조의 실증)."""
    from contracts.store_pg import PostgresContractStore
    from pipeline.store_pg_base import PgDatabase

    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO anime_song(anime_id, title, kind, artist, start_ordinal,"
            " episode_range, provenance) VALUES (%s, 'We Are!', 'OP', '가수', 1, '1-3', 'manual');",
            (_ANIME,),
        )
        cur.execute(
            "INSERT INTO anime_song_issue(anime_id, title, kind, artist, episode_range, reason)"
            " VALUES (%s, '축 밖곡', 'ED', '', '900', 'music_range_off_axis');",
            (_ANIME,),
        )
        cur.execute(
            "INSERT INTO reading_summary_isolation(anime_id, kind, unit_id, boundary_n,"
            " leaked_names, reason) VALUES (%s, 'recap', 'arc:2', 20, '{}', 'over-length');",
            (_ANIME,),
        )
    database = PgDatabase(dsn=_DSN)
    try:
        store = PostgresContractStore(database)
        songs = store.song_review_queue(_ANIME)
        isolations = store.summary_isolations(_ANIME)
    finally:
        database.close()
    assert [(r.title, r.provenance, r.issue) for r in songs] == [
        ("We Are!", "manual", None),
        ("축 밖곡", "collected", "music_range_off_axis"),
    ]
    assert [(r.kind, r.reason, r.leaked_names) for r in isolations] == [("recap", "over-length", ())]
