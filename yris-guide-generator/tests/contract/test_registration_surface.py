"""작품 등록 계약 표면 — `register_onboarding_config` + 소스 매핑 큐의 소스 메타.

이 표면이 서기 전에는 작품 등록이 테이블 직접 INSERT와 환경변수 주입으로 나뉘어 있었고, 그래서
「필수 재료가 갖춰진 등록」이라는 판정이 어디에도 없었다. 여기서 보는 것은 두 가지다 — SQL 계약
함수와 파이썬 검증이 **같은 거부 규칙**을 갖는가, 그리고 등록한 값이 파이프라인이 읽는 형태로
그대로 돌아오는가. 두 벌이 갈리면 어드민 폼이 받아 준 설정이 잡 조립에서 죽는다.
"""

from __future__ import annotations

import json
import os
import pathlib
import re
from datetime import UTC, datetime

import pytest
from contracts import enums
from contracts.store_memory import InMemoryContractStore
from orchestration.block_prereq import (
    MUSIC_SOURCE_MANUAL,
    MUSIC_SOURCE_NONE,
    MUSIC_SOURCE_WIKI_CATALOG,
)
from orchestration.store import SeasonMediaId
from orchestration.store_memory import InMemoryJobStore

_AT = datetime(2026, 8, 3, 12, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_ANIME = 42
_HOST = "onepiece.fandom.com"
_BLOCKS = ["episode-summary", "character-graph"]
_IDS = [{"season": 1, "media_id": 21}]

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_COLUMNS = (_MIGRATIONS / "0067_orchestration_onboarding_config_identifiers.sql").read_text(
    encoding="utf-8"
)
_QUEUE_META = (_MIGRATIONS / "0068_collect_episode_source_mapping_source_meta.sql").read_text(
    encoding="utf-8"
)
_SURFACE = (_MIGRATIONS / "0069_publish_contract_registration_surface.sql").read_text(
    encoding="utf-8"
)
# 소스 매핑 표면의 현 정의처 — 0069가 앉힌 세 열의 소비처는 이제 이 뷰다.
_MAPPING_SURFACE = (_MIGRATIONS / "0115_publish_contract_source_mapping.sql").read_text(
    encoding="utf-8"
)
_FLAT_COLUMNS = re.sub(r"\s+", " ", _COLUMNS)


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_registration_columns_are_added_idempotently() -> None:
    for column in ("anilist_media_ids JSONB", "tmdb_series_id BIGINT", "actor_id BIGINT"):
        assert f"ADD COLUMN IF NOT EXISTS {column}" in _FLAT_COLUMNS


def test_dead_registration_parameters_are_dropped() -> None:
    """소비처가 한 번도 없던 칸은 남기지 않는다 — 채운 운영자는 설정했다고 믿는다."""
    for column in ("filler_arc_groups", "season_mapping_fallback"):
        assert f"DROP COLUMN IF EXISTS {column}" in _FLAT_COLUMNS


def test_source_toggle_vocabulary_is_closed_to_two_values_in_the_schema() -> None:
    """어휘 밖 키를 받아 두면 어드민 화면에 아무것도 끄지 못하는 스위치가 생긴다."""
    assert '@.key == "subs"' in _COLUMNS
    assert '@.key == "anilist_image"' in _COLUMNS
    assert "spotify" not in _COLUMNS
    assert enums.SOURCE_TOGGLES == ("subs", "anilist_image")


def test_music_source_is_a_vocabulary_column_defaulting_to_none() -> None:
    """원천은 갈아 끼운다 — 참·거짓이면 새 원천마다 컬럼을 다시 갈아야 한다."""
    assert "music_source TEXT NOT NULL DEFAULT 'none'" in _FLAT_COLUMNS
    assert "music_source IN ('none', 'wiki_catalog', 'manual')" in _FLAT_COLUMNS


def test_anilist_list_shape_is_enforced_by_positive_element_count() -> None:
    """「위반 원소 없음」으로 쓰면 키가 통째로 빠진 원소가 통과한다(비교가 미지로 접힌다)."""
    assert "jsonb_path_query_array" in _COLUMNS
    assert "= jsonb_array_length(anilist_media_ids)" in _FLAT_COLUMNS


def test_queue_meta_columns_keep_the_source_date_as_text() -> None:
    """날짜로 캐스트하면 부분 날짜를 주는 항목에서 적재가 죽고 그 회차는 큐에도 못 오른다."""
    assert "ADD COLUMN IF NOT EXISTS source_air_date TEXT" in re.sub(r"\s+", " ", _QUEUE_META)


def test_the_source_columns_reach_the_mapping_surface() -> None:
    """소스측 제목·방영일이 표면까지 닿는가 — 이 개정이 백킹에 앉힌 세 값의 소비처다.

    표면 자체는 그 뒤 0115가 이름째 갈아 세웠으므로(매핑 상태 전체) 정의처는 그 파일이다.
    """
    body = _MAPPING_SURFACE[_MAPPING_SURFACE.index("CREATE OR REPLACE VIEW contract.v_source_mapping") :]
    for column in ("source_title_en", "source_title_ko", "source_air_date"):
        assert f"esm.{column}" in body


# ── 파이썬 계약(SQL 함수와 같은 거부 규칙) ────────────────────────────
def _store() -> tuple[InMemoryContractStore, InMemoryJobStore]:
    jobs = InMemoryJobStore()
    return InMemoryContractStore(job_store=jobs), jobs


def _register(store: InMemoryContractStore, **overrides):
    kwargs = {
        "anime_id": _ANIME,
        "wiki_entrypoint": _HOST,
        "block_selection": _BLOCKS,
        "anilist_media_ids": _IDS,
        "tmdb_series_id": None,
        "source_toggles": None,
        "music_source": MUSIC_SOURCE_NONE,
        "actor_name": _ACTOR,
    }
    kwargs.update(overrides)
    actor = kwargs.pop("actor_name")
    return store.register_onboarding_config(**kwargs, actor_name=actor, at=_AT)


def test_registration_round_trips_into_the_config_the_pipeline_reads() -> None:
    """등록이 유일한 유입 경로다 — 넣은 값이 잡 조립이 읽는 형태 그대로 나와야 한다."""
    store, jobs = _store()

    assert _register(
        store,
        anilist_media_ids=[{"season": 3, "media_id": 3456}, {"season": 1, "media_id": 16498}],
        tmdb_series_id=1429,
        source_toggles={"subs": True, "anilist_image": False},
        music_source=MUSIC_SOURCE_WIKI_CATALOG,
    )

    config = jobs.onboarding_config(_ANIME)
    assert config.wiki_entrypoint == _HOST
    assert config.block_selection == tuple(_BLOCKS)
    # 시즌 오름차순 정규형 — 목록 순서가 시즌을 뜻하지 않는다.
    assert config.anilist_media_ids == (
        SeasonMediaId(season=1, media_id=16498),
        SeasonMediaId(season=3, media_id=3456),
    )
    assert config.tmdb_series_id == 1429
    assert config.source_toggles == {"subs": True, "anilist_image": False}
    assert config.music_source == MUSIC_SOURCE_WIKI_CATALOG
    assert config.media_ids_for(3) == (3456,)
    assert config.media_ids_for(2) == ()  # 미등록 시즌을 이웃 시즌으로 메우지 않는다


def test_registration_accepts_a_season_split_across_two_media() -> None:
    """3기 Part 1·Part 2는 AniList 항목이 따로다 — 시즌 유일을 강제하면 뒷부분이 등록에서 잘린다.

    정규형은 (시즌, 미디어 id) 오름차순이다 — 같은 시즌 안의 순서가 입력 순서에 매달리면 재등록마다
    저장 형태가 흔들린다.
    """
    store, jobs = _store()

    assert _register(
        store,
        anilist_media_ids=[
            {"season": 3, "media_id": 104578},
            {"season": 1, "media_id": 16498},
            {"season": 3, "media_id": 99147},
        ],
    )

    config = jobs.onboarding_config(_ANIME)
    assert config.anilist_media_ids == (
        SeasonMediaId(season=1, media_id=16498),
        SeasonMediaId(season=3, media_id=99147),
        SeasonMediaId(season=3, media_id=104578),
    )
    assert config.media_ids_for(3) == (99147, 104578)


def test_the_pipeline_loader_keeps_every_part_of_a_split_season() -> None:
    """계약이 받아 준 둘째 항목을 로더가 버리면 그 시즌 뒷부분은 등록됐는데도 없는 것처럼 돈다.

    접는 것은 같은 (시즌, id) 쌍의 반복뿐이고, 순서는 계약 정규형과 같은 (시즌, id) 오름차순이다.
    """
    from orchestration.store_pg import _anilist_media_ids

    loaded = _anilist_media_ids(
        [
            {"season": 3, "media_id": 104578},
            {"season": 3, "media_id": 99147},
            {"season": 3, "media_id": 99147},
            {"season": 1, "media_id": 16498},
            {"season": "x", "media_id": 1},
        ]
    )

    assert loaded == (
        SeasonMediaId(season=1, media_id=16498),
        SeasonMediaId(season=3, media_id=99147),
        SeasonMediaId(season=3, media_id=104578),
    )


def test_reregistration_overwrites_every_field_instead_of_merging() -> None:
    """부분 갱신 표면을 두면 「안 넘긴 항목이 유지인가 초기화인가」가 호출자마다 달라진다."""
    store, jobs = _store()
    _register(store, tmdb_series_id=1429, source_toggles={"subs": True})

    _register(store, anilist_media_ids=[{"season": 1, "media_id": 99}])

    config = jobs.onboarding_config(_ANIME)
    assert config.anilist_media_ids == (SeasonMediaId(season=1, media_id=99),)
    assert config.tmdb_series_id is None
    assert config.source_toggles == {}


@pytest.mark.parametrize(
    "overrides",
    [
        {"actor_name": None},
        {"wiki_entrypoint": "onepiece"},
        {"wiki_entrypoint": "  "},
        {"block_selection": []},
        {"block_selection": ["episode-summary", "made-up"]},
        {"block_selection": ["timeline", "timeline"]},
        {"anilist_media_ids": []},
        {"anilist_media_ids": [{"season": 1}]},
        {"anilist_media_ids": [{"season": 0, "media_id": 21}]},
        {"anilist_media_ids": [{"season": 1, "media_id": 21}, {"season": 1, "media_id": 21}]},
        {"tmdb_series_id": 0},
        {"source_toggles": {"spotify": True}},
        {"source_toggles": {"subs": "off"}},
        {"music_source": "animethemes"},
        {"block_selection": ["music-releases"], "music_source": MUSIC_SOURCE_NONE},
    ],
    ids=[
        "no-actor", "url-host", "blank-host", "empty-blocks", "bad-block", "dup-block",
        "no-anilist-id", "missing-media-id", "zero-season", "dup-pair", "zero-tmdb",
        "toggle-outside-vocabulary", "non-boolean-toggle", "unknown-music-source",
        "music-block-without-a-source",
    ],
)
def test_registration_rejects_contract_violations(overrides: dict) -> None:
    store, _jobs = _store()
    with pytest.raises(enums.ContractEnumError):
        _register(store, **overrides)


def test_registration_without_a_config_surface_is_refused_instead_of_silently_dropped() -> None:
    store = InMemoryContractStore()
    with pytest.raises(enums.ContractEnumError):
        _register(store)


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


def _sql_register(cur, **overrides) -> None:
    args = {
        "anime_id": _ANIME,
        "wiki_entrypoint": _HOST,
        "block_selection": _BLOCKS,
        "anilist_media_ids": _IDS,
        "tmdb_series_id": None,
        "source_toggles": None,
        "music_source": MUSIC_SOURCE_NONE,
        "actor_name": _ACTOR,
    }
    args.update(overrides)
    cur.execute(
        "SELECT contract.register_onboarding_config("
        "%s::bigint, %s::text, %s::text[], %s::jsonb, %s::bigint, %s::jsonb, %s::text, %s::text)",
        (
            args["anime_id"],
            args["wiki_entrypoint"],
            args["block_selection"],
            json.dumps(args["anilist_media_ids"]) if args["anilist_media_ids"] is not None else None,
            args["tmdb_series_id"],
            json.dumps(args["source_toggles"]) if args["source_toggles"] is not None else None,
            args["music_source"],
            args["actor_name"],
        ),
    )


@pytest.mark.pg
def test_sql_registration_stores_the_normalized_form(pg_conn) -> None:
    """여분 키를 그대로 두면 읽는 쪽이 계약 밖 필드에 의존한다 — 정규형으로 접어 저장한다."""
    with pg_conn.cursor() as cur:
        _sql_register(
            cur,
            anilist_media_ids=[
                {"season": 3, "media_id": 3456, "junk": 1},
                {"season": 1, "media_id": 16498},
            ],
            tmdb_series_id=1429,
            source_toggles={"subs": True},
            music_source=MUSIC_SOURCE_MANUAL,
        )
        cur.execute(
            "SELECT wiki_entrypoint, block_selection, source_toggles, anilist_media_ids,"
            " tmdb_series_id, music_source, actor_name FROM onboarding_config WHERE anime_id = %s",
            (_ANIME,),
        )
        row = cur.fetchone()
    assert row == (
        _HOST,
        _BLOCKS,
        {"subs": True},
        [{"season": 1, "media_id": 16498}, {"season": 3, "media_id": 3456}],
        1429,
        MUSIC_SOURCE_MANUAL,
        _ACTOR,
    )


@pytest.mark.pg
def test_sql_registration_keeps_every_part_of_a_split_season_in_pair_order(pg_conn) -> None:
    """같은 시즌 두 항목은 파이썬과 같은 정규형으로 앉는다 — (시즌, 미디어 id) 오름차순."""
    with pg_conn.cursor() as cur:
        _sql_register(
            cur,
            anilist_media_ids=[
                {"season": 3, "media_id": 104578},
                {"season": 1, "media_id": 16498},
                {"season": 3, "media_id": 99147},
            ],
        )
        cur.execute("SELECT anilist_media_ids FROM onboarding_config WHERE anime_id = %s", (_ANIME,))
        stored = cur.fetchone()[0]
    assert stored == [
        {"season": 1, "media_id": 16498},
        {"season": 3, "media_id": 99147},
        {"season": 3, "media_id": 104578},
    ]


@pytest.mark.pg
def test_sql_reregistration_overwrites_and_moves_the_timestamp(pg_conn) -> None:
    """기본값은 INSERT에만 걸린다 — 명시하지 않으면 재등록 시각이 첫 등록에 머문다."""
    with pg_conn.cursor() as cur:
        _sql_register(cur, tmdb_series_id=1429)
        cur.execute("SELECT updated_at FROM onboarding_config WHERE anime_id = %s", (_ANIME,))
        first = cur.fetchone()[0]

        _sql_register(cur, anilist_media_ids=[{"season": 1, "media_id": 99}])
        cur.execute(
            "SELECT anilist_media_ids, tmdb_series_id, updated_at FROM onboarding_config"
            " WHERE anime_id = %s",
            (_ANIME,),
        )
        media_ids, tmdb_series_id, second = cur.fetchone()

    assert media_ids == [{"season": 1, "media_id": 99}]
    assert tmdb_series_id is None  # 안 넘긴 항목은 유지가 아니라 초기화다
    assert second > first


@pytest.mark.pg
@pytest.mark.parametrize(
    "overrides",
    [
        {"actor_name": None},
        {"wiki_entrypoint": "onepiece"},
        {"wiki_entrypoint": "  "},
        {"block_selection": []},
        {"block_selection": ["episode-summary", "made-up"]},
        {"block_selection": ["timeline", "timeline"]},
        {"anilist_media_ids": []},
        {"anilist_media_ids": None},
        {"anilist_media_ids": [21]},
        {"anilist_media_ids": [{"season": 1}]},
        {"anilist_media_ids": [{"season": 0, "media_id": 21}]},
        {"anilist_media_ids": [{"season": 1.5, "media_id": 21}]},
        {"anilist_media_ids": [{"season": 1, "media_id": 21}, {"season": 1, "media_id": 21}]},
        {"tmdb_series_id": 0},
        {"source_toggles": {"spotify": True}},
        {"source_toggles": {"subs": "off"}},
        {"music_source": "animethemes"},
        {"block_selection": ["music-releases"], "music_source": MUSIC_SOURCE_NONE},
    ],
    ids=[
        "no-actor", "url-host", "blank-host", "empty-blocks", "bad-block", "dup-block",
        "empty-anilist-list", "null-anilist-list", "scalar-anilist-element", "missing-media-id",
        "zero-season", "fractional-season", "dup-pair", "zero-tmdb",
        "toggle-outside-vocabulary", "non-boolean-toggle", "unknown-music-source",
        "music-block-without-a-source",
    ],
)
def test_sql_registration_rejects_the_same_violations_as_python(pg_conn, overrides: dict) -> None:
    """두 벌이 갈리면 폼이 받아 준 설정이 잡 조립에서 죽거나 그 반대가 된다."""
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        _sql_register(cur, **overrides)


@pytest.mark.pg
def test_schema_check_blocks_an_off_vocabulary_toggle_written_around_the_contract(pg_conn) -> None:
    """계약 함수를 우회한 직접 INSERT도 막힌다 — 코드 검증의 스키마측 이중 방어."""
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.CheckViolation):
        cur.execute(
            "INSERT INTO onboarding_config(anime_id, wiki_entrypoint, block_selection,"
            " source_toggles) VALUES (%s,%s,%s,%s::jsonb)",
            (_ANIME, _HOST, _BLOCKS, json.dumps({"music_catalog": True})),
        )


@pytest.mark.pg
def test_mapping_row_carries_the_source_title_and_air_date_for_the_admin(pg_conn) -> None:
    """내부 식별 코드만 있으면 어드민이 소스 사이트를 따로 열어야 확정할 수 있다."""
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO episode_source_mapping(anime_id, source_id, episode_ordinal, source_key,"
            " provenance, provenance_revision, marker, source_title_en, source_title_ko,"
            " source_air_date) VALUES (%s,'tmdb',NULL,'s2e13','auto','r1','tmdb_no_candidate',"
            "%s,%s,%s)",
            (_ANIME, "Nightmare Luffy", "악몽의 루피", "2008-01-06"),
        )
        cur.execute(
            "SELECT source_key, marker, mapping_state, source_title_en, source_title_ko,"
            " source_air_date FROM contract.v_source_mapping WHERE anime_id = %s",
            (_ANIME,),
        )
        rows = cur.fetchall()
    assert rows == [
        ("s2e13", "tmdb_no_candidate", "review_required", "Nightmare Luffy", "악몽의 루피",
         "2008-01-06")
    ]


# ── 붙여 넣은 주소 정규화 ────────────────────────────────────────────
@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("https://onepiece.fandom.com/wiki/", "onepiece.fandom.com"),
        ("https://onepiece.fandom.com/wiki/Episode_1", "onepiece.fandom.com"),
        ("onepiece.fandom.com/Episode_1", "onepiece.fandom.com"),
        ("http://onepiece.fandom.com?x=1#frag", "onepiece.fandom.com"),
        # 포트를 스킴으로 오인하면 번호만 남는다 — 스킴은 슬래시 둘을 요구한다.
        ("onepiece.fandom.com:443/wiki", "onepiece.fandom.com"),
        ("https://user@onepiece.fandom.com/wiki", "onepiece.fandom.com"),
        ("ONEPIECE.Fandom.COM", "onepiece.fandom.com"),
        ("  onepiece.fandom.com  ", "onepiece.fandom.com"),
        ("onepiece.fandom.com", "onepiece.fandom.com"),
    ],
    ids=[
        "trailing-slash", "article-path", "path-without-scheme", "query-and-fragment",
        "host-with-port", "userinfo", "uppercase", "surrounding-space", "already-host",
    ],
)
def test_python_registration_strips_a_pasted_address_down_to_the_host(raw, expected) -> None:
    """어드민이 쥐는 것은 주소창에서 복사한 전체 주소다 — 거부 대신 벗겨 낸다."""
    assert enums.validate_wiki_entrypoint(raw) == expected


@pytest.mark.pg
@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("https://onepiece.fandom.com/wiki/", "onepiece.fandom.com"),
        ("onepiece.fandom.com:443/wiki", "onepiece.fandom.com"),
        ("ONEPIECE.Fandom.COM", "onepiece.fandom.com"),
    ],
    ids=["trailing-slash", "host-with-port", "uppercase"],
)
def test_sql_registration_stores_the_same_host_python_would(pg_conn, raw, expected) -> None:
    """두 벌이 갈리면 폼이 받아 준 주소가 조립에서 다른 호스트가 된다."""
    with pg_conn.cursor() as cur:
        _sql_register(cur, wiki_entrypoint=raw)
        cur.execute("SELECT wiki_entrypoint FROM onboarding_config WHERE anime_id = %s", (_ANIME,))
        assert cur.fetchone()[0] == expected


# ── 시즌 구성 표면 ───────────────────────────────────────────────────
@pytest.mark.pg
def test_the_season_axis_view_counts_only_the_episodes_the_pipeline_processed(pg_conn) -> None:
    """축에는 위키가 아는 전 시즌이 실린다 — 그대로 내면 「요청 구간까지」가 아니라 「전부」가 나온다."""
    with pg_conn.cursor() as cur:
        for ordinal, season, in_season, status, kind in [
            (1, 1, 1, "success", "canon"),
            (2, 1, 2, "success", "filler"),
            (3, 1, 3, "pending", "canon"),   # 미처리 — 모수 밖
            (60, 2, 1, "success", "canon"),
            (61, None, None, "success", "canon"),  # 시즌 보간 실패분
        ]:
            cur.execute(
                "INSERT INTO episode_axis(anime_id, episode_ordinal, season, in_season_no,"
                " collection_status, classification, source_revision)"
                " VALUES (%s,%s,%s,%s,%s,%s,'r1')",
                (_ANIME, ordinal, season, in_season, status, kind),
            )
        cur.execute(
            "SELECT season, episode_count, first_in_season_no, last_in_season_no,"
            " first_ordinal, last_ordinal, canon_count, filler_count, season_fallback_count"
            " FROM contract.v_anime_season_axis WHERE anime_id = %s"
            " ORDER BY season NULLS LAST",
            (_ANIME,),
        )
        rows = cur.fetchall()
    assert rows[0] == (1, 2, 1, 2, 1, 2, 1, 1, 0)  # 3화는 미처리라 빠진다
    assert rows[1] == (2, 1, 1, 1, 60, 60, 1, 0, 0)
    # 시즌 미확정분도 묶음으로 낸다 — 빼면 시즌 합과 회차 합이 어긋나는데 그 차이를 볼 자리가 없다.
    assert rows[2] == (None, 1, None, None, 61, 61, 1, 0, 1)


@pytest.mark.pg
def test_the_season_axis_view_counts_empty_plot_episodes_only_when_subtitles_sourced_them(pg_conn) -> None:
    """위키 줄거리가 빈 회차도 자막 원천으로 처리됐으면 처리 회차다 — 빠지면 시즌 합이 처리분과 어긋난다."""
    with pg_conn.cursor() as cur:
        for ordinal, in_season, status in [
            (1, 1, "success"),
            (2, 2, "empty_plot"),  # 자막 원천 — 모수 안
            (3, 3, "empty_plot"),  # 판정 행 없음(자막 미사용 작품) — 모수 밖
            (4, 4, "empty_plot"),  # 위키로 이미 추출된 뒤 줄거리가 비었다 — 자막 원천이 아니라 모수 밖
        ]:
            cur.execute(
                "INSERT INTO episode_axis(anime_id, episode_ordinal, season, in_season_no,"
                " collection_status, classification, source_revision)"
                " VALUES (%s,%s,1,%s,%s,'canon','r1')",
                (_ANIME, ordinal, in_season, status),
            )
        for ordinal, basis, reason in [
            (2, "subtitle", "thin_wiki_plot"),
            (4, "wiki", "already_extracted"),
        ]:
            cur.execute(
                "INSERT INTO episode_plot_basis(anime_id, episode_ordinal, basis, reason,"
                " wiki_english_chars, threshold_chars) VALUES (%s,%s,%s,%s,0,600)",
                (_ANIME, ordinal, basis, reason),
            )
        cur.execute(
            "SELECT season, episode_count, first_ordinal, last_ordinal"
            " FROM contract.v_anime_season_axis WHERE anime_id = %s",
            (_ANIME,),
        )
        assert cur.fetchall() == [(1, 2, 1, 2)]


# ── 자막 파일 주소 직접 매핑 ─────────────────────────────────────────
def _axis_row(cur, ordinal: int) -> None:
    cur.execute(
        "INSERT INTO episode_axis(anime_id, episode_ordinal, season, in_season_no,"
        " collection_status, classification, source_revision)"
        " VALUES (%s,%s,1,%s,'success','canon','r1')",
        (_ANIME, ordinal, ordinal),
    )


@pytest.mark.pg
def test_mapping_a_subtitle_url_lands_on_the_episode_and_shows_up_as_manual(pg_conn) -> None:
    """소스 목록에 없는 파일을 붙이는 유일한 통로 — 주소가 매핑 행에 남아 어댑터가 그대로 가져온다."""
    url = "https://subs.example/entry/1001/files/manual.srt"
    with pg_conn.cursor() as cur:
        _axis_row(cur, 2)
        cur.execute("SELECT contract.map_subtitle_file(%s, 2, %s, NULL, '김민우')", (_ANIME, url))
        cur.execute(
            "SELECT episode_ordinal, mapping_state, correction_channel, file_url"
            " FROM contract.v_subtitle_mapping WHERE anime_id = %s",
            (_ANIME,),
        )
        assert cur.fetchall() == [(2, "auto_mapped", "manual", url)]


@pytest.mark.pg
def test_remapping_the_same_file_replaces_the_row_instead_of_stacking(pg_conn) -> None:
    """같은 키의 재매핑이 행을 갈아 끼우지 못하면 회차 하나에 주소가 여럿 쌓인다."""
    with pg_conn.cursor() as cur:
        _axis_row(cur, 2)
        _axis_row(cur, 3)
        for ordinal in (2, 3):
            cur.execute(
                "SELECT contract.map_subtitle_file(%s, %s, %s, 'same-key', '김민우')",
                (_ANIME, ordinal, f"https://subs.example/f/{ordinal}.srt"),
            )
        cur.execute(
            "SELECT episode_ordinal, file_url FROM contract.v_subtitle_mapping WHERE anime_id = %s",
            (_ANIME,),
        )
        assert cur.fetchall() == [(3, "https://subs.example/f/3.srt")]


@pytest.mark.pg
@pytest.mark.parametrize(
    ("ordinal", "url", "actor"),
    [
        (2, "ftp://subs.example/f.srt", "김민우"),
        (2, "  ", "김민우"),
        (999, "https://subs.example/f.srt", "김민우"),
        (2, "https://subs.example/f.srt", None),
    ],
    ids=["not-https", "blank-url", "episode-outside-the-axis", "no-actor"],
)
def test_the_subtitle_url_contract_rejects_what_would_read_as_resolved(
    pg_conn, ordinal, url, actor
) -> None:
    """조용히 받아 주면 매핑 행은 「붙었다」로 남는데 조회는 계속 실패한다."""
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        _axis_row(cur, 2)
        with pytest.raises(psycopg.errors.RaiseException):
            cur.execute(
                "SELECT contract.map_subtitle_file(%s, %s, %s, NULL, %s)",
                (_ANIME, ordinal, url, actor),
            )
