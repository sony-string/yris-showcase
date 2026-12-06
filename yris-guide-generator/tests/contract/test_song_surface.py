"""곡 자산 계약 표면 — 쓰기 계약 ⑥ `register_song`(0046·0047·0050) + 곡 해설 축 폐기(0126).

표면은 **생산자 스토어 위에 선다**(`anime_song` = collect 소유) — 여기 테스트는 그 위임이
실제로 서 있는지와, SQL 계약 함수가 파이썬 도메인(`pipeline.collect.music`)과 **같은 회차 범위
해석·같은 거부 규칙**을 갖는지를 본다. 두 벌이 갈리면 어드민이 등록한 곡이 재수집분과 다른 회차에
delta를 낸다(그 곡이 이른 회차 뷰에서 사라지거나 늦은 뷰에만 나타난다).

곡 해설이 등재와 **다른 표면**인 것도 같은 종류의 규율이다: 등재는 upsert라 호출마다 그 행을
수기 유래로 찍어 이후 재수집 갱신을 끊는다 — 해설 한 줄이 카탈로그를 얼리지 않게 축을 나눈다.
"""

from __future__ import annotations

import os
import pathlib
import re
from datetime import UTC, datetime

import pytest
from contracts import enums
from contracts.store_memory import InMemoryContractStore
from pipeline.collect.music import (
    SONG_KIND_INSERT,
    SONG_SOURCE_MANUAL,
    EpisodeSpan,
    parse_episode_range,
)
from pipeline.collect.store import InMemoryCollectStore
from pipeline.collect.store_pg import PostgresCollectStore

_AT = datetime(2026, 7, 30, 12, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_ANIME = 42

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_TABLE = (_MIGRATIONS / "0047_collect_anime_song.sql").read_text(encoding="utf-8")
_PROFILE = (_MIGRATIONS / "0046_collect_wiki_profile_music_catalog.sql").read_text(encoding="utf-8")
_DELTA = (_MIGRATIONS / "0049_extract_delta_provenance_collected.sql").read_text(encoding="utf-8")
_SURFACE = (_MIGRATIONS / "0050_publish_contract_song_surface.sql").read_text(encoding="utf-8")
_RETIRE = (_MIGRATIONS / "0126_publish_song_description_retire.sql").read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", _TABLE)


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_song_table_is_created_idempotently() -> None:
    assert "CREATE TABLE IF NOT EXISTS anime_song" in _TABLE
    assert "CREATE INDEX IF NOT EXISTS anime_song_by_anime" in _TABLE


def test_row_identity_is_the_title_so_both_write_paths_agree() -> None:
    """쓰기 경로가 파이프라인(파이썬)·계약 함수(SQL) 둘이라 파생 키를 두면 규칙이 갈린다."""
    assert "PRIMARY KEY (anime_id, title)" in _FLAT
    assert "song_key" not in _FLAT


def test_vocabularies_are_closed_in_the_ddl_as_well_as_in_code() -> None:
    """enum류는 TEXT + CHECK + 코드 검증 병행이 레포 규약이다."""
    assert "CHECK (kind IN ('OP', 'ED', 'insert'))" in _FLAT
    assert "CHECK (provenance IN ('collected', 'manual'))" in _FLAT


def test_span_constraints_close_the_off_axis_row() -> None:
    """축 밖·역전 범위는 어느 뷰에도 못 실리면서 격리율만 오염시키는 행이다."""
    assert "CHECK (start_ordinal >= 1)" in _FLAT
    assert "CHECK (end_ordinal IS NULL OR end_ordinal >= start_ordinal)" in _FLAT
    # 절단 집합이 파이썬 `str.strip`과 같은 축이다 — 1인자 `btrim`은 스페이스만 깎는다.
    assert "CHECK (btrim(title, E' \\t\\n\\r\\f\\v\\u00A0\\u3000') <> '')" in _FLAT


def test_music_profile_columns_default_to_unset() -> None:
    """부분 설정 = 미설정 — 기본값이 있어야 기존 작품 행이 그대로 '음악 축 없음'으로 남는다."""
    assert "ADD COLUMN IF NOT EXISTS music_page TEXT NOT NULL DEFAULT ''" in _PROFILE
    assert "ADD COLUMN IF NOT EXISTS music_sections JSONB NOT NULL DEFAULT '{}'::jsonb" in _PROFILE
    assert "jsonb_typeof(music_sections) = 'object'" in _PROFILE


def test_delta_provenance_revision_is_additive_over_the_immutable_ledger() -> None:
    """0010은 불변 장부 — CHECK 교체는 신규 번호의 추가형 ALTER로만 얹힌다(선례 0028·0031·0044)."""
    base = (_MIGRATIONS / "0010_extract_delta.sql").read_text(encoding="utf-8")
    assert "'collected'" not in base
    for value in ("extracted", "enriched-auto", "enriched-manual", "corrected", "collected"):
        assert f"'{value}'" in _DELTA


def test_retirement_drops_the_description_surface_from_the_ledger() -> None:
    """곡 해설 축 폐기(0126) — 쓰기 함수·검수 뷰 해설 열·저장 열이 함께 내려간다.

    0092·0107이 세운 축의 폐기 기록이다: 함수는 DROP, 뷰는 해설 열 없이 재창조(+GRANT 재부여),
    저장 열 8종은 제거된다. 남는 것은 카탈로그 축뿐이다.
    """
    assert "DROP FUNCTION IF EXISTS contract.describe_song(BIGINT, TEXT, TEXT, TEXT, TEXT)" in _RETIRE
    assert "DROP VIEW IF EXISTS contract.v_song_review_queue" in _RETIRE
    assert "CREATE VIEW contract.v_song_review_queue" in _RETIRE
    assert "GRANT SELECT ON contract.v_song_review_queue TO yris_admin_api" in _RETIRE
    view_body = _RETIRE[_RETIRE.index("CREATE VIEW") : _RETIRE.index("-- GRANT")]
    assert "description" not in view_body  # 해설 열이 재창조 뷰에 남지 않는다
    for column in (
        "description",
        "description_lang",
        "description_actor_id",
        "description_actor_name",
        "description_updated_at",
        "description_translated",
        "description_translated_at",
        "description_translated_model",
    ):
        assert f"ALTER TABLE anime_song DROP COLUMN IF EXISTS {column};" in _RETIRE


def test_write_contract_is_security_definer_with_pinned_search_path() -> None:
    """계약 함수는 SECURITY DEFINER + search_path 고정 — admin은 raw GRANT가 없다(주입 방어)."""
    assert "CREATE OR REPLACE FUNCTION contract.register_song(" in _SURFACE
    assert (
        "LANGUAGE plpgsql\nSECURITY DEFINER\nSET search_path = public, contract, pg_temp"
        in _SURFACE
    )
    assert "ON CONFLICT ON CONSTRAINT anime_song_pkey" in _SURFACE  # 제약 이름 지목(0033 실측)


# ── 위임 단정(계약 표면이 자기 사본을 들지 않는다) ────────────────────
def test_register_song_upserts_through_the_producer_store() -> None:
    source = InMemoryCollectStore()
    store = InMemoryContractStore(song_catalog_source=source)

    assert store.register_song(
        _ANIME, "Bink's Sake", "Brook", SONG_KIND_INSERT, "377-378", actor_name=_ACTOR, at=_AT
    )

    rows = source.get_songs(_ANIME)
    assert [(r.title, r.span, r.provenance, r.actor_name) for r in rows] == [
        ("Bink's Sake", EpisodeSpan(377, 378), SONG_SOURCE_MANUAL, _ACTOR)
    ]


def test_register_song_requires_an_actor() -> None:
    store = InMemoryContractStore(song_catalog_source=InMemoryCollectStore())
    with pytest.raises(enums.ContractEnumError):
        store.register_song(
            _ANIME, "X", "", SONG_KIND_INSERT, "1", actor_name=None, at=_AT
        )


# ── 곡 목록 원천 자동 승격(수기 등재 = 사용 선언) ──────────────────────
def _store_with_config(music_source: str, blocks: tuple[str, ...]):
    """등록 설정이 선 작품 + 곡 계약 표면. 반환 = (계약 스토어, 잡 스토어)."""
    from orchestration.store import OnboardingConfig
    from orchestration.store_memory import InMemoryJobStore

    jobs = InMemoryJobStore()
    jobs.put_onboarding_config(
        OnboardingConfig(
            anime_id=_ANIME,
            wiki_entrypoint="onepiece.fandom.com",
            block_selection=blocks,
            music_source=music_source,
        )
    )
    return InMemoryContractStore(job_store=jobs, song_catalog_source=InMemoryCollectStore()), jobs


def test_manual_song_on_a_sourceless_anime_promotes_the_source_and_joins_the_block() -> None:
    # 종전에는 등재가 조용히 성공하되 곡이 어디에도 나타나지 않았다: 원천 선언이 없으면 삽입곡 블록을
    # 고를 수 없어(등록 함수의 거부 규칙) 그 작품의 블록 선택에 애초에 그 블록이 없다.
    store, jobs = _store_with_config("none", ("episode-summary",))

    assert store.register_song(
        _ANIME, "Bink's Sake", "Brook", SONG_KIND_INSERT, "377", actor_name=_ACTOR, at=_AT
    )

    config = jobs.onboarding_config(_ANIME)
    assert config.music_source == "manual"
    assert config.block_selection == ("episode-summary", "music-releases")


def test_a_second_manual_song_does_not_duplicate_the_music_block() -> None:
    # 선택 집합의 중복은 등록 함수가 거부한다 — 두 번 들어가면 다음 재등록이 그 행을 못 고친다.
    store, jobs = _store_with_config("none", ("episode-summary",))
    store.register_song(_ANIME, "A", "x", SONG_KIND_INSERT, "1", actor_name=_ACTOR, at=_AT)

    store.register_song(_ANIME, "B", "y", SONG_KIND_INSERT, "2", actor_name=_ACTOR, at=_AT)

    assert jobs.onboarding_config(_ANIME).block_selection == ("episode-summary", "music-releases")


def test_a_wiki_catalog_anime_keeps_its_declared_source() -> None:
    # 이미 원천이 서 있는 작품은 승격 대상이 아니다 — 등재 한 번에 원천 축이 뒤집히면 안 된다.
    store, jobs = _store_with_config("wiki_catalog", ("episode-summary", "music-releases"))

    store.register_song(_ANIME, "A", "x", SONG_KIND_INSERT, "1", actor_name=_ACTOR, at=_AT)

    config = jobs.onboarding_config(_ANIME)
    assert config.music_source == "wiki_catalog"
    assert config.block_selection == ("episode-summary", "music-releases")


def test_a_song_for_an_unregistered_anime_still_lands_without_a_config() -> None:
    # 올릴 설정 행이 없다 — 곡은 그대로 남아 나중 등록 시점에 합류한다(등재 자체는 성공).
    source = InMemoryCollectStore()
    store = InMemoryContractStore(song_catalog_source=source)

    assert store.register_song(_ANIME, "A", "x", SONG_KIND_INSERT, "1", actor_name=_ACTOR, at=_AT)
    assert [r.title for r in source.get_songs(_ANIME)] == ["A"]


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
def test_contract_function_registers_and_corrects_in_one_surface(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_song(%s,%s,%s,%s,%s,%s)",
            (_ANIME, " Bink's Sake ", " wrong ", "insert", "377", _ACTOR),
        )
        cur.execute(
            "SELECT contract.register_song(%s,%s,%s,%s,%s,%s)",
            (_ANIME, "Bink's Sake", "Brook", "insert", "377-378", _ACTOR),  # 교정 = 재등록
        )
        cur.execute(
            "SELECT title, artist, kind, start_ordinal, end_ordinal, provenance, actor_name,"
            " (updated_at >= created_at) AS touched FROM anime_song WHERE anime_id = %s",
            (_ANIME,),
        )
        rows = cur.fetchall()
    assert rows == [("Bink's Sake", "Brook", "insert", 377, 378, "manual", _ACTOR, True)]


@pytest.mark.pg
@pytest.mark.parametrize(
    "episode_range",
    ["1-47", "1-47, 1000", "1156-", "590", "1123-1136, 1138", "1-10, 20-", " 1-47 ", "1-\t"],
    ids=["range", "multi", "open", "single", "gap", "mixed-open", "padded", "tab-tail"],
)
def test_sql_range_folding_matches_the_python_authority(pg_conn, episode_range: str) -> None:
    """SQL 계약 함수와 파이썬 정본이 **같은 (시작, 끝)**을 낸다 — 갈리면 delta 회차가 갈린다."""
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_song(%s,%s,%s,%s,%s,%s)",
            (_ANIME, "Song", "A", "OP", episode_range, _ACTOR),
        )
        cur.execute(
            "SELECT start_ordinal, end_ordinal FROM anime_song WHERE anime_id = %s", (_ANIME,)
        )
        start, end = cur.fetchone()
    expected = parse_episode_range(episode_range)
    assert (start, end) == (expected.start, expected.end)


@pytest.mark.pg
@pytest.mark.parametrize(
    ("title", "kind", "episode_range", "actor_name"),
    [
        ("Song", "OP", "1-10", None),
        ("  ", "OP", "1-10", _ACTOR),
        ("\t", "OP", "1-10", _ACTOR),
        ("Song", "theme", "1-10", _ACTOR),
        ("Song", "OP", "TBA", _ACTOR),
        ("Song", "OP", "", _ACTOR),
        ("Song", "OP", "10-1", _ACTOR),
        ("Song", "OP", "0-5", _ACTOR),
        ("Song", "OP", "2147483648", _ACTOR),
    ],
    ids=[
        "no-actor", "blank-title", "tab-title", "bad-kind", "bad-range", "blank-range",
        "reversed", "zero-start", "overflow",
    ],
)
def test_contract_function_rejects_contract_violations_at_sql(
    pg_conn, title: str, kind: str, episode_range: str, actor_name: str | None
) -> None:
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        cur.execute(
            "SELECT contract.register_song(%s,%s,%s,%s,%s,%s)",
            (_ANIME, title, "A", kind, episode_range, actor_name),
        )


@pytest.mark.pg
def test_whitespace_trimming_matches_python_so_one_song_stays_one_row(pg_conn) -> None:
    """탭이 붙은 곡명이 SQL과 파이프라인에서 다른 값이 되면 같은 곡이 PK 2행이 된다."""
    from pipeline.store_pg_base import PgDatabase

    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_song(%s,%s,%s,%s,%s,%s)",
            (_ANIME, "\tBink's Sake\t", "\tBrook ", "insert", "377-378", _ACTOR),
        )
    store = PostgresCollectStore(PgDatabase(dsn=_DSN))
    rows = store.get_songs(_ANIME)
    assert [(r.title, r.artist) for r in rows] == [("Bink's Sake", "Brook")]


@pytest.mark.pg
def test_no_op_merge_does_not_touch_the_correction_timestamp(pg_conn) -> None:
    """`updated_at`은 "재등록(교정) 시각"이다 — 재수집이 못 덮은 행의 시각이 매 잡 밀리면 안 된다."""
    from pipeline.collect.music import SONG_SOURCE_COLLECTED, AnimeSong
    from pipeline.store_pg_base import PgDatabase

    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_song(%s,%s,%s,%s,%s,%s)",
            (_ANIME, "Song", "Manual", "OP", "1-10", _ACTOR),
        )
        cur.execute("SELECT updated_at FROM anime_song WHERE anime_id = %s", (_ANIME,))
        before = cur.fetchone()[0]

    PostgresCollectStore(PgDatabase(dsn=_DSN)).upsert_song(
        AnimeSong(
            anime_id=_ANIME, kind="OP", title="Song", artist="recollected",
            span=EpisodeSpan(1, 10), episode_range="1-10", provenance=SONG_SOURCE_COLLECTED,
        )
    )
    with pg_conn.cursor() as cur:
        cur.execute("SELECT updated_at, artist FROM anime_song WHERE anime_id = %s", (_ANIME,))
        after, artist = cur.fetchone()
    assert (after, artist) == (before, "Manual")


@pytest.mark.pg
def test_postgres_store_round_trips_songs_with_manual_precedence(pg_conn) -> None:
    """PG 어댑터가 인메모리와 같은 병합 의미론을 낸다(수기 우선 — 재수집이 덮지 않는다)."""
    from pipeline.store_pg_base import PgDatabase

    store = PostgresCollectStore(PgDatabase(dsn=_DSN))
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_song(%s,%s,%s,%s,%s,%s)",
            (_ANIME, "Bink's Sake", "Brook", "insert", "377-378", _ACTOR),
        )
    from pipeline.collect.music import SONG_SOURCE_COLLECTED, AnimeSong

    store.upsert_song(
        AnimeSong(
            anime_id=_ANIME,
            kind="OP",
            title="Bink's Sake",
            artist="wrong",
            span=EpisodeSpan(400, 401),
            episode_range="400-401",
            provenance=SONG_SOURCE_COLLECTED,
        )
    )
    rows = store.get_songs(_ANIME)
    assert [(r.title, r.artist, r.span, r.provenance) for r in rows] == [
        ("Bink's Sake", "Brook", EpisodeSpan(377, 378), SONG_SOURCE_MANUAL)
    ]


@pytest.mark.pg
def test_postgres_store_authoritative_recollection_replaces_a_collected_range(pg_conn) -> None:
    """위키 표 수집은 저장된 수집 행의 범위를 갈아 끼운다(인메모리와 같은 의미론) — 방영 중 곡이 닫힌다."""
    from pipeline.collect.music import SONG_SOURCE_COLLECTED, AnimeSong
    from pipeline.store_pg_base import PgDatabase

    store = PostgresCollectStore(PgDatabase(dsn=_DSN))
    song = AnimeSong(
        anime_id=_ANIME, kind="OP", title="Luminous", artist="",
        span=EpisodeSpan(1156, None), episode_range="1156-", provenance=SONG_SOURCE_COLLECTED,
    )
    store.upsert_song(song)
    store.upsert_song(
        AnimeSong(**{**song.__dict__, "span": EpisodeSpan(1156, 1180), "episode_range": "1156-1180"}),
        authoritative=True,
    )
    assert [(r.title, r.span) for r in store.get_songs(_ANIME)] == [("Luminous", EpisodeSpan(1156, 1180))]


@pytest.mark.pg
def test_postgres_store_round_trips_the_music_profile(pg_conn) -> None:
    """프로파일 음악 설정이 JSONB 왕복에서 살아남는다(절 매핑이 사라지면 수집이 조용히 꺼진다)."""
    from pipeline.collect.profile import WikiProfile
    from pipeline.store_pg_base import PgDatabase

    store = PostgresCollectStore(PgDatabase(dsn=_DSN))
    store.put_profile(
        WikiProfile(
            anime_id=_ANIME,
            plot_headings=("Short Summary", "Long Summary"),
            music_page="One Piece Music",
            music_sections=(("ED", "Endings"), ("OP", "Openings")),
        )
    )
    loaded = store.get_profile(_ANIME)
    assert loaded.music_page == "One Piece Music"
    assert loaded.music_sections == (("ED", "Endings"), ("OP", "Openings"))
    assert loaded.has_music_catalog


@pytest.mark.pg
def test_contract_function_promotes_an_undeclared_music_source(pg_conn) -> None:
    """수기 등재가 원천 선언이 되고 삽입곡 블록이 선택 집합에 합류한다(감사 스탬프 동반)."""
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO onboarding_config (anime_id, wiki_entrypoint, block_selection, music_source)"
            " VALUES (%s, 'onepiece.fandom.com', ARRAY['episode-summary'], 'none')",
            (_ANIME,),
        )
        cur.execute(
            "SELECT contract.register_song(%s,%s,%s,%s,%s,%s)",
            (_ANIME, "Bink's Sake", "Brook", "insert", "377", _ACTOR),
        )
        cur.execute(
            "SELECT music_source, block_selection, actor_name FROM onboarding_config WHERE anime_id = %s",
            (_ANIME,),
        )
        assert cur.fetchone() == ("manual", ["episode-summary", "music-releases"], _ACTOR)

        # 두 번째 등재가 블록을 중복시키지 않는다(중복 집합은 재등록이 거부한다).
        cur.execute(
            "SELECT contract.register_song(%s,%s,%s,%s,%s,%s)",
            (_ANIME, "Memories", "Maki", "ED", "1-30", _ACTOR),
        )
        cur.execute("SELECT block_selection FROM onboarding_config WHERE anime_id = %s", (_ANIME,))
        assert cur.fetchone() == (["episode-summary", "music-releases"],)


@pytest.mark.pg
def test_contract_function_leaves_a_declared_source_alone(pg_conn) -> None:
    """`wiki_catalog` 작품의 수기 등재는 현행 병합 그대로 — 원천 축이 등재로 뒤집히지 않는다."""
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO onboarding_config (anime_id, wiki_entrypoint, block_selection, music_source,"
            " actor_name) VALUES (%s, 'onepiece.fandom.com', ARRAY['music-releases'], 'wiki_catalog', %s)",
            (_ANIME, "등록담당"),
        )
        cur.execute(
            "SELECT contract.register_song(%s,%s,%s,%s,%s,%s)",
            (_ANIME, "Bink's Sake", "Brook", "insert", "377", _ACTOR),
        )
        cur.execute(
            "SELECT music_source, block_selection, actor_name FROM onboarding_config WHERE anime_id = %s",
            (_ANIME,),
        )
        assert cur.fetchone() == ("wiki_catalog", ["music-releases"], "등록담당")


@pytest.mark.pg
def test_contract_function_registers_a_song_for_an_anime_without_a_config(pg_conn) -> None:
    """등록 전 작품의 등재도 성공한다 — 올릴 설정 행이 없을 뿐이고 곡은 그대로 남는다."""
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_song(%s,%s,%s,%s,%s,%s)",
            (_ANIME, "Bink's Sake", "Brook", "insert", "377", _ACTOR),
        )
        cur.execute("SELECT count(*) FROM anime_song WHERE anime_id = %s", (_ANIME,))
        assert cur.fetchone() == (1,)
        cur.execute("SELECT count(*) FROM onboarding_config WHERE anime_id = %s", (_ANIME,))
        assert cur.fetchone() == (0,)


# ── 곡 해설 축 폐기(0126) — 라이브 왕복 ──────────────────────────────
@pytest.mark.pg
def test_retired_description_surface_is_gone_from_the_live_schema(pg_conn) -> None:
    """함수 부재·저장 열 부재·뷰 열 축소 — 폐기가 실 스키마에서 성립한다."""
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace"
            " WHERE n.nspname = 'contract' AND p.proname = 'describe_song';"
        )
        assert cur.fetchone() == (0,)
        cur.execute(
            "SELECT count(*) FROM information_schema.columns"
            " WHERE table_name = 'anime_song' AND column_name LIKE 'description%';"
        )
        assert cur.fetchone() == (0,)
        cur.execute(
            "SELECT column_name FROM information_schema.columns"
            " WHERE table_schema = 'contract' AND table_name = 'v_song_review_queue'"
            " ORDER BY ordinal_position;"
        )
        assert [r[0] for r in cur.fetchall()] == [
            # 0162가 결합 키(row_key·song_key)를 동봉한 뒤의 열 목록 — 폐기 검증의 대상은
            # description 계열 부재이지 결합 키가 아니다.
            "row_key", "anime_id", "title", "kind", "artist", "start_ordinal", "end_ordinal",
            "episode_range", "provenance", "issue", "actor_name", "song_key",
        ]


@pytest.mark.pg
def test_review_queue_still_serves_assets_and_issues_after_the_retirement(pg_conn) -> None:
    """검수 화면의 두 모수(자산 행·미해석 줄)는 폐기 후에도 그대로 선다."""
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_song(%s,%s,%s,%s,%s,%s)",
            (_ANIME, "Memories", "Maki Otsuki", "ED", "1-30", _ACTOR),
        )
        cur.execute(
            "INSERT INTO anime_song_issue (anime_id, title, kind, artist, episode_range, reason)"
            " VALUES (%s, 'Broken', 'theme', '', 'TBA', 'music_kind_unknown')",
            (_ANIME,),
        )
        cur.execute(
            "SELECT title, issue FROM contract.v_song_review_queue"
            " WHERE anime_id = %s ORDER BY title",
            (_ANIME,),
        )
        assert cur.fetchall() == [("Broken", "music_kind_unknown"), ("Memories", None)]
