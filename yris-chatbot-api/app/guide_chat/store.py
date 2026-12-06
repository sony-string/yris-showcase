"""접속 — `yris_chatbot` 비동기 풀과 공유 Redis 클라이언트(SPEC-FDH-12-chatbot-api §3.1 · §6), 답변 엔진의
읽기 전용 동기 풀(SPEC-FDH-12-chatbot-core §3.4).

전부 접속하지 않고 만든다 — 의존성이 죽어 있어도 앱은 뜬다. 조회 · 쓰기는 ORM 없이 SQL이다.
"""

from __future__ import annotations

import redis.asyncio as aioredis
from psycopg.rows import dict_row
from psycopg_pool import AsyncConnectionPool, ConnectionPool
from redis.asyncio.retry import Retry
from redis.backoff import NoBackoff

from app.episode_recall.settings import Settings as SharedSettings

# 버퍼 읽기의 대기 단위(SPEC §3.5) — 소켓 시간 제한은 이보다 길어야 한다.
STREAM_BLOCK_MS = 2000


def build_pool(dsn: str, max_size: int) -> AsyncConnectionPool:
    """`await pool.open(wait=False)`로 연다. 행은 dict로 받는다."""
    return AsyncConnectionPool(
        dsn, min_size=1, max_size=max_size, open=False, kwargs={"row_factory": dict_row}
    )


def build_read_pool(dsn: str, max_size: int) -> ConnectionPool:
    """답변 엔진의 읽기 전용 동기 풀 — 도구가 스레드에서 쓴다. `pool.open(wait=False)`로 연다.

    `yris_guide_gen`(코퍼스)과 `yris_chatbot`(자막 색인 읽기)에 하나씩 만든다. 행은 튜플이다.
    """
    return ConnectionPool(
        dsn,
        min_size=1,
        max_size=max_size,
        open=False,
        kwargs={"options": "-c default_transaction_read_only=on"},
    )


def build_redis(shared: SharedSettings) -> aioredis.Redis:
    """chatbot ACL 사용자 규칙 그대로(레포 CLAUDE.md) — db 0 · `CLIENT SETINFO`·`client_name` 없음."""
    timeout_s = shared.redis_timeout_s + STREAM_BLOCK_MS / 1000
    return aioredis.Redis(
        host=shared.redis_host,
        port=shared.redis_port,
        username=shared.redis_username,
        password=shared.redis_password,
        ssl=shared.redis_tls,
        socket_timeout=timeout_s,
        socket_connect_timeout=shared.redis_timeout_s,
        decode_responses=True,
        protocol=2,
        retry=Retry(NoBackoff(), 0),
        driver_info=None,
        client_name=None,
    )
