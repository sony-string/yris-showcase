"""orchestration.migrate — 시작 시 스키마 자가 적용의 결정적 부분(게이트·URL 변환).

yoyo 실 적용은 실 PG가 필요해 여기 없다 — 적용 경로는 로컬 PG 실측·운영 태스크가 검증한다.
"""

from orchestration.migrate import MIGRATIONS_DIR, _yoyo_url, should_apply_migrations


def test_yoyo_url_postgresql_scheme_converts_to_psycopg():
    dsn = "postgresql://guide_gen:pw@db.example:5432/yris_guide_gen"
    assert _yoyo_url(dsn) == "postgresql+psycopg://guide_gen:pw@db.example:5432/yris_guide_gen"


def test_yoyo_url_postgres_short_scheme_converts_to_psycopg():
    dsn = "postgres://guide_gen:pw@db.example:5432/yris_guide_gen"
    assert _yoyo_url(dsn) == "postgresql+psycopg://guide_gen:pw@db.example:5432/yris_guide_gen"


def test_yoyo_url_psycopg_scheme_passes_through():
    dsn = "postgresql+psycopg://guide_gen:pw@db.example:5432/yris_guide_gen"
    assert _yoyo_url(dsn) == dsn


def test_should_apply_migrations_accepts_common_truthy_forms():
    for value in ("1", "true", "TRUE", "yes", "on", " 1 "):
        assert should_apply_migrations({"YRIS_APPLY_MIGRATIONS": value})


def test_should_apply_migrations_rejects_falsy_and_unset():
    assert not should_apply_migrations({})
    for value in ("", "0", "false", "off", "no", "maybe"):
        assert not should_apply_migrations({"YRIS_APPLY_MIGRATIONS": value})


def test_migrations_dir_points_at_repo_migrations():
    assert MIGRATIONS_DIR.name == "migrations"
    assert (MIGRATIONS_DIR / "0001_orchestration_pipeline_job.sql").exists() or any(
        MIGRATIONS_DIR.glob("0001_*.sql")
    )
