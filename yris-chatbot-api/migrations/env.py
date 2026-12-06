"""Alembic 실행 환경 — 논리 DB `yris_chatbot`(ARCH-FDH-12 LD-1).

접속 값은 앱과 같은 환경변수(`DB_*` 넷 + `YRIS_CHAT_DB_NAME`)뿐이고 기본값이 없다 — 운영에서는 서비스
태스크 정의를 그대로 쓴 일회성 태스크로 돌린다. 시험은 `Config.attributes["dsn"]`으로 넘긴다.
SQL은 리비전이 `op.execute`로 직접 쓴다 — ORM 메타데이터가 없다.
로그 설정(`fileConfig`)은 부르지 않는다 — 앱·시험의 로그 핸들러를 건드리지 않게.
"""

from __future__ import annotations

import os

import psycopg
from alembic import context
from app.episode_recall.settings import SettingsError
from app.guide_chat.settings import DB_NAME_ENV
from app.guide_chat.settings import dsn as build_dsn
from sqlalchemy import create_engine
from sqlalchemy.pool import NullPool

dsn = context.config.attributes.get("dsn")
if not dsn:
    try:
        dsn = build_dsn(os.environ, DB_NAME_ENV)
    except SettingsError as exc:
        raise SystemExit(f"접속 설정이 없다: {exc.missing}") from None

# DSN 모양(URL · 키워드)을 가리지 않게 psycopg가 직접 접속한다.
engine = create_engine("postgresql+psycopg://", creator=lambda: psycopg.connect(dsn), poolclass=NullPool)
with engine.connect() as connection:
    context.configure(connection=connection, target_metadata=None)
    with context.begin_transaction():
        context.run_migrations()
