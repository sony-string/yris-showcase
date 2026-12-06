"""파이프라인 스테이징 스토어 `-m pg` 적합성용 전용 DB 픽스처 — 마이그레이션 **전량** 적용.

기존 `pg_fixtures.MIGRATION_FILES`(계약 뷰가 원천으로 삼는 8+개 선별)로는 부족하다: 이 스위트는
7슬롯 전 테이블(pgvector 포함)을 왕복시키므로 0001~마지막까지가 전제다. 그래서 구조 E2E와 같은
관례를 쓴다 — **시나리오 전용 신규 DB**를 만들고 전량을 순번대로 적용한다.

전용 DB인 이유도 같다: 0023이 **전역** `contract` 스키마를 만들고 그 함수가 search_path를 고정해,
같은 DB의 다른 스키마로는 격리가 성립하지 않는다(다른 라이브 스위트와 서로를 덮어쓴다).

테스트 간 격리는 DB 재생성이 아니라 `TRUNCATE ... CASCADE`다(재생성은 테스트당 수 초). append-only
트리거(0010)는 TRUNCATE에 걸리지 않는다 — 트리거는 UPDATE/DELETE 대상이다.
"""

from __future__ import annotations

import pathlib

_REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
MIGRATIONS_DIR = _REPO_ROOT / "migrations"

# 전용 DB 이름(구조 E2E의 시나리오 DB와 겹치지 않게 별도 이름).
STORE_DATABASE = "yris_store_conformance"
_ADMIN_DATABASE = "postgres"

# 테스트마다 비우는 파이프라인 스테이징 테이블 전량(7슬롯이 쓰는 것 + 0036~0038 신설분).
TRUNCATE_TABLES = (
    "episode_axis",
    "episode_axis_exclusion",
    "episode_source_mapping",
    "filler_list",
    "filler_summary",
    "wiki_profile",
    "source_chunk",
    # 회차 줄거리 원천 판정(0189) — 행이 곧 고정이라 남으면 다음 테스트의 판정이 바뀌지 않는다.
    "episode_plot_basis",
    "asset_episode_title",
    "asset_character_image",
    "anime_meta",
    "anime_meta_episode",
    "delta_fact",
    "delta_version",
    "delta_active_pointer",
    "entity_split",
    "entity_name",
    "entity",
    "embedding",
    "glossary_entry",
    "name_exposure_policy",
    # 공개 회차 변경 기록(0209) — 번호 열(BIGSERIAL)이라 남으면 다음 테스트의 변경 번호가 이어진다.
    "name_reveal_change",
    "name_reveal_rebuild_pending",
    "reading_summary",
    "reading_summary_isolation",
    "process_input_hash",
    "subtitle_fact",
    "reliability_score",
    "enrichment_candidate",
    "subtitle_mapping_issue",
    "subtitle_derive_status",
    "subtitle_name_fragment",
    # 자막 줄거리 판·문장(0191) — 판 번호가 회차 안 최대 + 1이라 남으면 다음 테스트의 판 번호가 이어진다.
    "subtitle_synopsis_sentence",
    "subtitle_synopsis",
    "subtitle_absence_issue",
    "subtitle_source_entry",
    "anime_song",
    "anime_song_issue",
    "song_link",
    "song_search_attempt",
    "translation_cache",
    # 억제 장부가 남으면 다음 테스트의 게시 마킹이 거부된다(억제 중인 뷰는 마킹도 못 받는다) —
    # 뷰 행만 비우고 장부를 두면 같은 4튜플을 쓰는 스위트가 서로를 막는다.
    "view_suppression",
    # 되돌림 장부·활성 포인터 — 뷰 행과 같은 4튜플 축이라 남으면 다음 테스트의 판 번호가 이어진다.
    "view_rollback",
    # 전이 이력 — 뷰 행과 같은 4튜플 축이라 남으면 다음 테스트가 지난 사건까지 센다. TRUNCATE는
    # 추가 전용 트리거에 걸리지 않는다(트리거 대상은 UPDATE/DELETE다 — 0010과 같은 자리).
    "view_status_transition",
    "materialized_view_active",
    "materialized_view",
    "cast_gate_outcome",
    # 등장인물 정체 검수(FDH-355) — 인물별 대조 결과·사람이 정한 초상 공개 회차·출연 목록.
    "cast_gate_entity",
    "portrait_reveal_override",
    "character_cast",
    # 검수 신호 기록부 — 뷰 행과 같은 4튜플을 쓰므로 남으면 다음 테스트의 사유·자문이 섞인다.
    "view_review_reason",
    "semantic_review",
    "quality_review",
    # 다시 만들어질 뷰 기록(0200) — 뷰 4튜플 키라 남으면 다음 테스트의 기록 교체·지우기가 섞인다.
    "view_rebuild_pending",
    # 잡 행 — 기록 교체의 실행 중 가드가 읽는다.
    "pipeline_job",
)


def migration_files() -> list[pathlib.Path]:
    """`migrations/` 전량(번호 오름차순 — 전역 단조)."""
    return sorted(MIGRATIONS_DIR.glob("[0-9][0-9][0-9][0-9]_*.sql"))


def live_precondition(dsn: str) -> str | None:
    """이 스위트의 추가 전제 선검사 — 미충족 사유(→ skip) 또는 None.

    ⓐ 서버측 pgvector(0011) ⓑ 관리 DB 접속 + CREATEDB. 환경 결손을 30건 ERROR로 터뜨리면 결손이
    제품 결함처럼 읽히므로 명시 skip으로 환산한다(DSN 접속 실패 자체는 삼키지 않는다).
    """
    import psycopg
    from psycopg.conninfo import conninfo_to_dict, make_conninfo

    with psycopg.connect(dsn, autocommit=True) as conn, conn.cursor() as cur:
        cur.execute("SELECT 1 FROM pg_available_extensions WHERE name = 'vector'")
        if cur.fetchone() is None:
            return "pgvector 미설치 — migrations 0011이 CREATE EXTENSION vector를 요구한다"

    info = conninfo_to_dict(dsn)
    admin = make_conninfo(**{**info, "dbname": _ADMIN_DATABASE})
    try:
        with psycopg.connect(admin, autocommit=True) as conn, conn.cursor() as cur:
            cur.execute("SELECT rolsuper OR rolcreatedb FROM pg_roles WHERE rolname = current_user")
            row = cur.fetchone()
    except psycopg.OperationalError as exc:
        return f"관리 DB({_ADMIN_DATABASE}) 접속 불가 — 전용 DB 생성 불가: {type(exc).__name__}"
    if not row or not row[0]:
        return "CREATEDB 권한 부재 — 전용 DB 생성 불가"
    return None


def create_store_database(dsn: str) -> str:
    """전용 신규 DB 생성 + 마이그레이션 전량 적용. 반환 = 그 DB의 DSN."""
    import psycopg
    from psycopg.conninfo import conninfo_to_dict, make_conninfo

    info = conninfo_to_dict(dsn)
    admin = make_conninfo(**{**info, "dbname": _ADMIN_DATABASE})
    with psycopg.connect(admin, autocommit=True) as conn, conn.cursor() as cur:
        cur.execute(f'DROP DATABASE IF EXISTS "{STORE_DATABASE}" WITH (FORCE)')
        cur.execute(f'CREATE DATABASE "{STORE_DATABASE}"')

    target = make_conninfo(**{**info, "dbname": STORE_DATABASE})
    with psycopg.connect(target, autocommit=True) as conn, conn.cursor() as cur:
        for path in migration_files():
            cur.execute(path.read_text(encoding="utf-8"))
    return target


def drop_store_database(dsn: str) -> None:
    import psycopg
    from psycopg.conninfo import conninfo_to_dict, make_conninfo

    info = conninfo_to_dict(dsn)
    admin = make_conninfo(**{**info, "dbname": _ADMIN_DATABASE})
    with psycopg.connect(admin, autocommit=True) as conn, conn.cursor() as cur:
        cur.execute(f'DROP DATABASE IF EXISTS "{STORE_DATABASE}" WITH (FORCE)')


def truncate_all(dsn: str) -> None:
    import psycopg

    with psycopg.connect(dsn, autocommit=True) as conn, conn.cursor() as cur:
        cur.execute(f"TRUNCATE {', '.join(TRUNCATE_TABLES)} RESTART IDENTITY CASCADE")
