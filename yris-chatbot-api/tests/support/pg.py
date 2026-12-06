"""근거 뷰 PG 시험 공용(마커 `pg`) — 관리 접속·`chatbot_api` 접속 설정·시험용 작품 할당.

로컬 전용(PR CI·태그 배포 시험 제외). DB 준비(role → 마이그레이션 → 픽스처)는 `python -m evalset.pgload`.
시험은 시험마다 새 작품 번호를 받아 원천 행을 넣고, 끝나면 그 작품 행만 지운다(픽스처 작품은 건드리지 않음).
엔진은 운영과 같은 `chatbot_api` 계정으로 뷰만 읽는다 — TLS 없는 로컬 PG라 `sslmode=disable`만 다르다.
"""

from __future__ import annotations

import itertools
import os
import random
from collections.abc import Iterator
from urllib.parse import urlsplit

import psycopg
from app.episode_recall.engine.config import DbConfig
from app.episode_recall.engine.db import PgCorpusSource
from app.episode_recall.obs.metrics import Metrics

from tests.support.harness import PG_CHATBOT_PASSWORD

CHATBOT_PG_PASSWORD = PG_CHATBOT_PASSWORD
# 시험 작품 번호 — 픽스처 작품(evalset/fixtures)과 겹치지 않는 대역
_ANIME_IDS: Iterator[int] = itertools.count(random.Random().randrange(800_000, 890_000, 100))


def admin_dsn() -> str:
    dsn = os.environ.get("YRIS_TEST_PG_DSN")
    assert dsn, "마커 pg 시험은 YRIS_TEST_PG_DSN이 있어야 돈다(tests/conftest.py가 건너뜀)"
    return dsn


def admin_conn() -> psycopg.Connection:
    return psycopg.connect(admin_dsn(), autocommit=True)


def chatbot_db_config(
    *, pool_size: int = 8, pool_timeout_s: float = 5.0, statement_timeout_s: float = 5.0
) -> DbConfig:
    parts = urlsplit(admin_dsn())
    return DbConfig(
        host=parts.hostname or "127.0.0.1",
        port=parts.port or 5432,
        name=parts.path.lstrip("/"),
        username="chatbot_api",
        password=CHATBOT_PG_PASSWORD,
        pool_size=pool_size,
        pool_timeout_s=pool_timeout_s,
        statement_timeout_s=statement_timeout_s,
    )


async def open_source(metrics: Metrics, **config: float) -> PgCorpusSource:
    source = PgCorpusSource(chatbot_db_config(**config), metrics, sslmode="disable")  # type: ignore[arg-type]
    await source.open()
    return source


def next_anime_id() -> int:
    return next(_ANIME_IDS)
