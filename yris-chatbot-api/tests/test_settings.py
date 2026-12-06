"""설정 로더(SPEC §2.11·§3.7) — 케이스 92·92b."""

from __future__ import annotations

import asyncio
import subprocess
import sys
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from pathlib import Path

import pytest
from app.episode_recall.settings import OPTIONAL_ENV, REQUIRED_ENV, SettingsError, load_settings
from app.episode_recall.store import build_client
from app.main import create_app

from tests.support.chat_env import CHAT_ENV
from tests.support.harness import Harness, base_env

REPO = Path(__file__).resolve().parents[1]

VALID = {
    "YRIS_AUTH_ACCESS_SIGNING_SECRET": "super-secret-value",
    "REDIS_HOST": "127.0.0.1",
    "REDIS_PORT": "6379",
    "YRIS_REDIS_TLS": "false",
    "YRIS_REDIS_USERNAME": "chatbot-api",
    "YRIS_REDIS_PASSWORD": "redis-password-value",
    "LANGFUSE_BASE_URL": "https://jp.cloud.langfuse.com",
    "LANGFUSE_PUBLIC_KEY": "pk-lf-value",
    "LANGFUSE_SECRET_KEY": "sk-lf-value",
    "YRIS_CORS_ALLOWED_ORIGINS": "https://yris.live",
    "YRIS_RECALL_JOB_DEADLINE_S": "45",
    "YRIS_RECALL_POLL_WAIT_S": "20",
    "YRIS_RECALL_POLL_INTERVAL_S": "1",
    "YRIS_RECALL_MAX_JOBS": "8",
    "YRIS_RECALL_MAX_WAITERS": "200",
    "YRIS_RECALL_RESERVATION_S": "60",
    "YRIS_RECALL_CHAT_TTL_S": "86400",
    "YRIS_RECALL_QUOTA_WINDOW_S": "86400",
    "YRIS_SHUTDOWN_JOB_GRACE_S": "45",
    "YRIS_SHUTDOWN_POST_GRACE_S": "5",
    "YRIS_REDIS_TIMEOUT_S": "2",
    "YRIS_TRACE_TIMEOUT_S": "5",
    "DD_AGENT_HOST": "localhost",
    "DD_DOGSTATSD_PORT": "8125",
    "DD_SERVICE": "chatbot-api",
    "DD_ENV": "prod",
}
SECRET_VALUES = ("super-secret-value", "redis-password-value", "pk-lf-value", "sk-lf-value")


REDIS_USER_ENV = ("YRIS_REDIS_USERNAME", "YRIS_REDIS_PASSWORD")
WITHOUT_REDIS_USER = {k: v for k, v in VALID.items() if k not in REDIS_USER_ENV}


def test_load_settings_reads_every_spec_variable_without_defaults() -> None:
    settings = load_settings(VALID)
    assert set(REQUIRED_ENV) | set(OPTIONAL_ENV) == set(VALID)
    assert set(OPTIONAL_ENV) == set(REDIS_USER_ENV)
    assert (settings.redis_username, settings.redis_password) == ("chatbot-api", "redis-password-value")
    assert settings.job_deadline_ms == 45000
    assert settings.reservation_ms == 60000
    assert settings.quota_window_ms == 86400000
    assert settings.cors_allowed_origins == ("https://yris.live",)
    assert settings.redis_tls is False


def test_settings_repr_hides_values() -> None:
    text = repr(load_settings(VALID))
    assert all(secret not in text for secret in SECRET_VALUES)


@pytest.mark.case(92)
@pytest.mark.parametrize("name", sorted(REQUIRED_ENV), ids=sorted(REQUIRED_ENV))
def test_load_settings_missing_variable_raises_with_name_only(name: str) -> None:
    env = {k: v for k, v in VALID.items() if k != name}
    with pytest.raises(SettingsError) as info:
        load_settings(env)
    assert info.value.missing == [name]


@pytest.mark.case(92)
def test_load_settings_blank_value_counts_as_missing() -> None:
    env = dict(VALID, LANGFUSE_SECRET_KEY="   ")
    with pytest.raises(SettingsError) as info:
        load_settings(env)
    assert info.value.missing == ["LANGFUSE_SECRET_KEY"]


@pytest.mark.parametrize(
    ("name", "value"),
    [
        ("REDIS_PORT", "abc"),
        ("YRIS_REDIS_TLS", "yes"),
        ("YRIS_RECALL_MAX_JOBS", "0"),
        ("YRIS_TRACE_TIMEOUT_S", "-1"),
    ],
    ids=["port", "tls", "max-jobs", "trace-timeout"],
)
def test_load_settings_malformed_value_reported_as_invalid(name: str, value: str) -> None:
    with pytest.raises(SettingsError) as info:
        load_settings(dict(VALID, **{name: value}))
    assert info.value.invalid == [name]
    assert value not in str(info.value)


@pytest.mark.case(92)
def test_create_app_missing_variable_exits_and_logs_name_only(logs) -> None:
    env = {k: v for k, v in VALID.items() if k != "LANGFUSE_PUBLIC_KEY"}
    with pytest.raises(SystemExit) as info:
        create_app(env, configure_logs=False)
    assert info.value.code == 1
    record = next(line for line in logs.lines() if line["message"].startswith("필수 설정"))
    assert record["missing"] == "['LANGFUSE_PUBLIC_KEY']"
    assert all(secret not in logs.text() for secret in SECRET_VALUES)


@pytest.mark.case(92)
def test_uvicorn_factory_missing_variable_does_not_start() -> None:
    env = {k: v for k, v in VALID.items() if k != "LANGFUSE_SECRET_KEY"}
    env["PATH"] = "/usr/bin:/bin"
    proc = subprocess.run(
        [sys.executable, "-m", "uvicorn", "--factory", "app.main:create_app", "--port", "0"],
        cwd=REPO,
        env=env,
        capture_output=True,
        text=True,
        timeout=30,
        check=False,
    )
    assert proc.returncode != 0
    output = proc.stdout + proc.stderr
    assert "LANGFUSE_SECRET_KEY" in output
    assert all(secret not in output for secret in SECRET_VALUES)


# ── 케이스 92b: Redis 사용자는 선택(SPEC §2.11 2, SD-20) ─────────────────


class RespRecorder:
    """받은 Redis 명령을 적어 두는 RESP2 가짜 서버 — PING엔 PONG, 나머지엔 OK."""

    def __init__(self) -> None:
        self.commands: list[list[str]] = []
        self.port = 0

    async def _handle(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        try:
            while header := await reader.readline():
                args = []
                for _ in range(int(header[1:])):
                    size = int((await reader.readline())[1:])
                    args.append((await reader.readexactly(size + 2))[:-2].decode())
                self.commands.append(args)
                writer.write(b"+PONG\r\n" if args[0].upper() == "PING" else b"+OK\r\n")
                await writer.drain()
        finally:
            writer.close()

    @asynccontextmanager
    async def serve(self) -> AsyncIterator[RespRecorder]:
        server = await asyncio.start_server(self._handle, "127.0.0.1", 0)
        self.port = server.sockets[0].getsockname()[1]
        try:
            yield self
        finally:
            server.close()
            await server.wait_closed()


async def commands_sent_on_connect(env: dict[str, str]) -> list[list[str]]:
    async with RespRecorder().serve() as recorder:
        settings = load_settings(dict(env, REDIS_HOST="127.0.0.1", REDIS_PORT=str(recorder.port)))
        client = build_client(settings)
        try:
            assert await client.ping() is True
        finally:
            await client.aclose()
        return recorder.commands


@pytest.mark.case("92b")
@pytest.mark.parametrize(
    "env",
    [WITHOUT_REDIS_USER, dict(VALID, YRIS_REDIS_USERNAME="", YRIS_REDIS_PASSWORD="  ")],
    ids=["absent", "blank"],
)
async def test_redis_user_absent_or_blank_starts_and_sends_no_auth(env: dict[str, str]) -> None:
    settings = load_settings(env)
    assert (settings.redis_username, settings.redis_password) == (None, None)
    assert create_app(env | CHAT_ENV, configure_logs=False) is not None
    assert await commands_sent_on_connect(env) == [["PING"]]


async def test_redis_user_and_password_both_set_authenticate_as_that_user() -> None:
    assert await commands_sent_on_connect(VALID) == [
        ["AUTH", "chatbot-api", "redis-password-value"],
        ["PING"],
    ]


@pytest.mark.case("92b")
@pytest.mark.parametrize(
    ("present", "missing"),
    [("YRIS_REDIS_USERNAME", "YRIS_REDIS_PASSWORD"), ("YRIS_REDIS_PASSWORD", "YRIS_REDIS_USERNAME")],
    ids=["username-only", "password-only"],
)
def test_redis_user_only_one_set_exits_and_logs_name_only(present: str, missing: str, logs) -> None:
    env = dict(WITHOUT_REDIS_USER, **{present: "only-one-redis-value"})
    with pytest.raises(SettingsError) as error:
        load_settings(env)
    assert (error.value.missing, error.value.invalid) == ([missing], [])
    with pytest.raises(SystemExit) as info:
        create_app(env, configure_logs=False)
    assert info.value.code == 1
    record = next(line for line in logs.lines() if line["message"].startswith("필수 설정"))
    assert record["missing"] == f"['{missing}']"
    assert all(secret not in logs.text() for secret in (*SECRET_VALUES, "only-one-redis-value"))


@pytest.mark.redis
@pytest.mark.case("92b")
async def test_without_redis_user_app_serves_from_unauthenticated_redis(admin, redis_url) -> None:
    env = {k: v for k, v in base_env(redis_url).items() if k not in REDIS_USER_ENV}
    async with Harness(env) as h:
        response = await h.quota()
    assert response.status_code == 200
