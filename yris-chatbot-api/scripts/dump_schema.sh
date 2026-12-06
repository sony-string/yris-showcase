#!/usr/bin/env bash
# 스키마 스냅샷(ARCH-FDH-356 §7, SPEC-FDH-356-chatbot §2) — 마이그레이션 head의 스키마를 migrations/schema.sql로 뜬다.
# 빈 임시 DB에 `alembic upgrade head`를 적용하고, 같은 Postgres 컨테이너 안의 pg_dump로 떠서 서버와 판을 맞춘다.
# admin-api 통합 테스트가 이 파일을 적재한다 — 마이그레이션을 더하거나 바꾸면 다시 돌려 같은 PR에 커밋한다
# (PR CI `schema-snapshot` 잡이 한 글자라도 다르면 실패시킨다).
#
#   PG_CONTAINER=<pgvector/pgvector:pg16 컨테이너> DB_PORT=<호스트 포트> DB_PASSWORD=<암호> scripts/dump_schema.sh
#
# DB_HOST 기본 127.0.0.1 · DB_USERNAME 기본 postgres(컨테이너의 superuser — DB를 만들고 지운다).
set -euo pipefail
cd "$(dirname "$0")/.."

: "${PG_CONTAINER:?PG_CONTAINER(컨테이너 이름 · id)가 없다}"
: "${DB_PORT:?DB_PORT(호스트에서 붙는 포트)가 없다}"
: "${DB_PASSWORD:?DB_PASSWORD가 없다}"
export DB_HOST="${DB_HOST:-127.0.0.1}" DB_USERNAME="${DB_USERNAME:-postgres}" DB_PORT DB_PASSWORD
export YRIS_CHAT_DB_NAME="schema_dump_$$"

in_container() { docker exec "$PG_CONTAINER" "$@"; }

in_container psql -U "$DB_USERNAME" -v ON_ERROR_STOP=1 -q -c "CREATE DATABASE $YRIS_CHAT_DB_NAME"
trap 'in_container psql -U "$DB_USERNAME" -q -c "DROP DATABASE IF EXISTS $YRIS_CHAT_DB_NAME WITH (FORCE)"' EXIT

uv run alembic upgrade head
# 판 줄(`Dumped from/by`)과 psql 전용 `\restrict` 줄(실행마다 다른 키)을 빼야 결과가 실행마다 같다.
in_container pg_dump -U "$DB_USERNAME" --schema-only --no-owner --no-privileges "$YRIS_CHAT_DB_NAME" \
  | grep -Ev '^-- Dumped (from|by) |^\\(un)?restrict ' > migrations/schema.sql
