"""가이드 챗봇 시험 fixture(SPEC-FDH-12-chatbot-api §4 티어).

- 마커 `pg`: `YRIS_TEST_CHAT_PG_DSN`의 **전용** PostgreSQL(근거 뷰 DB `YRIS_TEST_CHAT_PG_DSN`과 다른 DB)
  — 세션에 한 번 `alembic downgrade base → upgrade head`,
  시험마다 TRUNCATE(`setting`은 마이그레이션 초기 행만 남긴다). 마커 `redis`: `YRIS_TEST_REDIS_URL`의 전용
  Redis — 시험마다 FLUSHDB.
- 환경변수가 없으면 건너뛰고, `YRIS_TEST_REQUIRE_CHAT_PG=1` · `YRIS_TEST_REQUIRE_REDIS=1`이면 실패시킨다.
- 엔진 · 쿼터는 대역, core-api는 `httpx.MockTransport`다. PostgreSQL · Redis는 스텁하지 않는다.
"""

from __future__ import annotations

import ipaddress
import json
import os
import socket
import threading
import uuid
from collections.abc import AsyncIterator, Iterator
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

import psycopg
import pytest
import redis.asyncio as aioredis
from alembic import command
from alembic.config import Config
from app.guide_chat.store import build_pool
from psycopg import sql
from psycopg.conninfo import conninfo_to_dict, make_conninfo
from psycopg_pool import AsyncConnectionPool
from redis.asyncio.retry import Retry
from redis.backoff import NoBackoff

from tests.guide_chat.support import episodes

REPO = Path(__file__).resolve().parents[2]
PG_DSN = os.environ.get("YRIS_TEST_CHAT_PG_DSN")
REDIS_URL = os.environ.get("YRIS_TEST_REDIS_URL")
_REQUIRED = {
    "pg": (PG_DSN, "YRIS_TEST_CHAT_PG_DSN", "YRIS_TEST_REQUIRE_CHAT_PG"),
    "redis": (REDIS_URL, "YRIS_TEST_REDIS_URL", "YRIS_TEST_REQUIRE_REDIS"),
}


def pytest_collection_modifyitems(config: pytest.Config, items: list[pytest.Item]) -> None:
    for marker, (value, name, require_name) in _REQUIRED.items():
        if value:
            continue
        if os.environ.get(require_name) == "1":
            raise pytest.UsageError(f"{require_name}=1인데 {name}이 없다")
        skip = pytest.mark.skip(reason=f"{name} 미설정 — 마커 {marker} 시험 건너뜀")
        for item in items:
            if marker in item.keywords and "guide_chat" in item.path.parts:
                item.add_marker(skip)


def alembic_config(dsn: str) -> Config:
    config = Config(str(REPO / "alembic.ini"))
    config.attributes["dsn"] = dsn
    return config


@pytest.fixture(scope="session")
def migrated() -> str:
    """시험 DB를 마이그레이션 head로 — 세션에 한 번, 바닥부터 다시."""
    assert PG_DSN is not None
    config = alembic_config(PG_DSN)
    with psycopg.connect(PG_DSN, autocommit=True) as conn:
        # 지난 세션의 방문자 행이 남으면 0004 되돌리기가 실패한다(user_uid NOT NULL 복원) — 비우고 내린다.
        if conn.execute("SELECT to_regclass('turn')").fetchone()[0] is not None:
            conn.execute("TRUNCATE turn, conversation")
    command.downgrade(config, "base")
    command.upgrade(config, "head")
    return PG_DSN


@pytest.fixture
def empty_database(migrated: str) -> Iterator[str]:
    """같은 서버의 빈 DB 하나 — 마이그레이션을 바닥부터 돌려 볼 자리. 시험이 끝나면 지운다."""
    name = f"fdh12_migrate_{uuid.uuid4().hex[:8]}"
    with psycopg.connect(migrated, autocommit=True) as admin:
        admin.execute(sql.SQL("CREATE DATABASE {}").format(sql.Identifier(name)))
        try:
            yield make_conninfo(**(conninfo_to_dict(migrated) | {"dbname": name}))
        finally:
            admin.execute(sql.SQL("DROP DATABASE {} WITH (FORCE)").format(sql.Identifier(name)))


@pytest.fixture
async def pool(migrated: str) -> AsyncIterator[AsyncConnectionPool]:
    pool = build_pool(migrated, max_size=8)
    await pool.open()
    async with pool.connection() as conn:
        await conn.execute("TRUNCATE turn, conversation, model_price, visitor_limit_window RESTART IDENTITY")
        await conn.execute("DELETE FROM setting WHERE updated_by <> 'migration'")
    try:
        yield pool
    finally:
        await pool.close()


@pytest.fixture
async def redis() -> AsyncIterator[aioredis.Redis]:
    assert REDIS_URL is not None
    client = aioredis.Redis.from_url(REDIS_URL, decode_responses=True, protocol=2)
    await client.flushdb()
    try:
        yield client
    finally:
        await client.aclose()


@pytest.fixture
def dead_redis() -> aioredis.Redis:
    """접속할 수 없는 Redis — 버퍼 쓰기 실패를 실제 연결 오류로 만든다."""
    return aioredis.Redis(
        host="127.0.0.1",
        port=1,
        decode_responses=True,
        socket_connect_timeout=0.2,
        retry=Retry(NoBackoff(), 0),  # 운영 클라이언트(`store.build_redis`)처럼 재시도 없이
    )


@pytest.fixture
def core_api() -> Iterator[str]:
    """회차 목록만 주는 로컬 HTTP 서버 — 운영 조립은 core-api에 실제 HTTP로 붙는다."""

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self) -> None:
            body = json.dumps(episodes()).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *args: object) -> None:
            pass

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        yield f"http://127.0.0.1:{server.server_port}"
    finally:
        server.shutdown()
        server.server_close()


def _is_loopback(host: object) -> bool:
    if not isinstance(host, str):
        return True  # 유닉스 소켓 경로(bytes) 등 — 네트워크가 아니다
    if host == "localhost":
        return True
    try:
        return ipaddress.ip_address(host.split("%")[0]).is_loopback
    except ValueError:
        return False


@pytest.fixture(autouse=True)
def no_external_network(request: pytest.FixtureRequest, monkeypatch: pytest.MonkeyPatch) -> Iterator[None]:
    """시험은 루프백 밖으로 나가지 않는다 — 실 OpenAI · Langfuse · 운영 저장소 호출 0건.

    - OpenAI 클라이언트의 기본 주소를 죽은 루프백 포트로 돌린다(주소를 따로 주지 않은 클라이언트가
      실 API로 가지 않게). Langfuse는 끈다(`LANGFUSE_TRACING_ENABLED=false` — 켜는 시험은 메모리
      반출기를 쓴다).
    - 그래도 루프백 밖으로 이름을 풀거나 접속하려 하면 그 자리에서 막고, 시험이 끝날 때 실패시킨다.
      (PostgreSQL 접속은 libpq가 직접 해서 여기 걸리지 않는다 — 시험 DSN은 전부 로컬이다.)
    - 마커 `eval`(실 LLM Eval — 키와 코퍼스가 있을 때만 돈다)은 예외다.
    """
    if request.node.get_closest_marker("eval"):
        yield
        return
    monkeypatch.setenv("OPENAI_BASE_URL", "http://127.0.0.1:1/v1")
    monkeypatch.setenv("LANGFUSE_TRACING_ENABLED", "false")
    blocked: list[str] = []
    connect, getaddrinfo = socket.socket.connect, socket.getaddrinfo

    def guarded_connect(self: socket.socket, address: Any) -> Any:
        host = address[0] if isinstance(address, tuple) else None
        if not _is_loopback(host):
            blocked.append(str(host))
            raise OSError(f"시험에서 외부 접속 차단: {host}")
        return connect(self, address)

    def guarded_getaddrinfo(host: Any, *args: Any, **kwargs: Any) -> Any:
        name = host.decode() if isinstance(host, bytes) else host
        if name is not None and not _is_loopback(name):
            blocked.append(str(name))
            raise socket.gaierror(f"시험에서 외부 이름 풀이 차단: {name}")
        return getaddrinfo(host, *args, **kwargs)

    monkeypatch.setattr(socket.socket, "connect", guarded_connect)
    monkeypatch.setattr(socket, "getaddrinfo", guarded_getaddrinfo)
    yield
    assert blocked == []
