"""기동·종료(SPEC §2.10·§2.11) — 케이스 89·90·91·106. 실제 uvicorn 하위 프로세스에 신호를 보낸다."""

from __future__ import annotations

import asyncio
import os
import signal
import socket
import subprocess
import sys
import time
from collections.abc import Iterator
from contextlib import contextmanager
from pathlib import Path

import httpx
import pytest

from tests.support.chat_env import CHAT_ENV
from tests.support.harness import DEFAULT_TEXT, Harness, base_env, engine_env, message, new_chat_id, now_ms
from tests.support.tokens import access_token, bearer

REPO = Path(__file__).resolve().parents[1]
# uvicorn은 정상 종료를 마친 뒤 받은 신호를 다시 올린다 — 종료 코드 -15(SIGTERM)도 정상 종료다.
GRACEFUL = (0, -signal.SIGTERM)


def free_port() -> int:
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


@contextmanager
def uvicorn_process(env: dict[str, str], *, factory: str) -> Iterator[tuple[subprocess.Popen[str], str]]:
    port = free_port()
    full_env = dict(
        CHAT_ENV | env,  # 가이드 챗봇(FDH-12)이 같은 프로세스에 붙는다 — 그 필수 설정
        PATH=os.environ.get("PATH", ""),
        DD_DOGSTATSD_PORT="9",
        PYTHONPATH=str(REPO),
        PYTHONUNBUFFERED="1",
    )
    proc = subprocess.Popen(
        [
            sys.executable,
            "-m",
            "uvicorn",
            "--factory",
            factory,
            "--host",
            "127.0.0.1",
            "--port",
            str(port),
            "--workers",
            "1",
            "--timeout-graceful-shutdown",
            "25",
            "--timeout-keep-alive",
            "65",
        ],
        cwd=REPO,
        env=full_env,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
    )
    base = f"http://127.0.0.1:{port}"
    try:
        deadline = time.monotonic() + 20
        while time.monotonic() < deadline:
            try:
                if httpx.get(base + "/health", timeout=0.5).status_code == 200:
                    break
            except httpx.HTTPError:
                time.sleep(0.05)
        else:
            proc.kill()
            raise AssertionError(proc.communicate()[0])
        yield proc, base
    finally:
        if proc.poll() is None:
            proc.kill()
            proc.wait()


def wait_exit(proc: subprocess.Popen[str], timeout: float) -> str:
    output, _ = proc.communicate(timeout=timeout)
    return output


@pytest.mark.redis
@pytest.mark.case(89)
async def test_sigterm_waits_for_running_job_to_finish(admin, redis_url) -> None:
    uid = "5f1d1c7e-8a3b-4b61-9a3e-1b2c3d4e5f60"
    env = base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="10", FDH256_ENGINE_DELAY_S="1.5")
    with uvicorn_process(env, factory="tests.support.slow_app:create_app") as (proc, base):
        chat = new_chat_id()
        async with httpx.AsyncClient(base_url=base) as client:
            response = await client.post(
                f"/v1/episode-recall/chats/{chat}/messages", json=message(), headers=bearer(access_token(uid))
            )
        assert response.status_code == 202
        started = time.monotonic()
        proc.send_signal(signal.SIGTERM)
        output = await asyncio.to_thread(wait_exit, proc, 30)
        elapsed = time.monotonic() - started
    assert proc.returncode in GRACEFUL, output
    assert elapsed >= 1.0
    fields = await admin.chat(uid, chat)
    assert fields["msg:1:status"] == "succeeded"
    assert (await admin.quota(uid))["used"] == "1"
    assert "종료" in output
    assert "eyJ" not in output
    assert DEFAULT_TEXT not in output


@pytest.mark.redis
@pytest.mark.case(90)
async def test_sigterm_grace_exceeded_cancels_job_and_finally_fails(admin, redis_url) -> None:
    uid = "6f1d1c7e-8a3b-4b61-9a3e-1b2c3d4e5f61"
    env = base_env(
        redis_url,
        YRIS_RECALL_JOB_DEADLINE_S="30",
        YRIS_SHUTDOWN_JOB_GRACE_S="0.5",
        FDH256_ENGINE_DELAY_S="20",
    )
    with uvicorn_process(env, factory="tests.support.slow_app:create_app") as (proc, base):
        chat = new_chat_id()
        async with httpx.AsyncClient(base_url=base) as client:
            response = await client.post(
                f"/v1/episode-recall/chats/{chat}/messages", json=message(), headers=bearer(access_token(uid))
            )
        assert response.status_code == 202
        await asyncio.sleep(0.2)
        started = time.monotonic()
        proc.send_signal(signal.SIGTERM)
        output = await asyncio.to_thread(wait_exit, proc, 30)
        elapsed = time.monotonic() - started
    assert proc.returncode in GRACEFUL, output
    assert elapsed < 5
    fields = await admin.chat(uid, chat)
    assert fields["msg:1:status"] == "failed"
    assert fields["msg:1:error"] == "recall-upstream-failed"
    assert await admin.quota(uid) == {}
    assert "종료 대기 초과" in output


@pytest.mark.redis
@pytest.mark.case(91)
async def test_sigkill_leaves_running_record_that_another_instance_times_out(admin, redis_url) -> None:
    uid = "7f1d1c7e-8a3b-4b61-9a3e-1b2c3d4e5f62"
    env = base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="1", FDH256_ENGINE_DELAY_S="20")
    with uvicorn_process(env, factory="tests.support.slow_app:create_app") as (proc, base):
        chat = new_chat_id()
        async with httpx.AsyncClient(base_url=base) as client:
            response = await client.post(
                f"/v1/episode-recall/chats/{chat}/messages", json=message(), headers=bearer(access_token(uid))
            )
        assert response.status_code == 202
        await asyncio.sleep(0.2)
        proc.send_signal(signal.SIGKILL)
        proc.wait(timeout=10)
    assert (await admin.chat(uid, chat))["msg:1:status"] == "running"
    deadline = int((await admin.chat(uid, chat))["msg:1:deadlineAt"])
    await asyncio.sleep(max(0.0, (deadline - now_ms()) / 1000) + 0.05)
    async with Harness(base_env(redis_url)) as other:
        snapshot = (await other.get_chat(chat, token=access_token(uid))).json()
    assert snapshot["last"] == {"seq": 1, "status": "timed_out", "error": {"code": "recall-timeout"}}
    assert await admin.quota(uid) == {}
    assert await admin.resv(uid) == []


@pytest.mark.case(106)
@pytest.mark.engine_case(32)
async def test_starts_without_redis_or_engine_db_health_ok_quota_503() -> None:
    # Redis 127.0.0.1:1·엔진 DB 127.0.0.1:1 — 둘 다 접속 거부. 엔진은 운영 팩토리(기동 때 DB 접속 없음)
    env = base_env(None) | engine_env(DB_PORT="1")
    with uvicorn_process(env, factory="app.main:create_app") as (proc, base):
        async with httpx.AsyncClient(base_url=base) as client:
            health = await client.get("/health")
            quota = await client.get("/v1/episode-recall/quota", headers=bearer(access_token()))
        proc.send_signal(signal.SIGTERM)
        output = await asyncio.to_thread(wait_exit, proc, 30)
    assert health.status_code == 200
    assert quota.status_code == 503
    assert quota.json()["type"] == "recall-unavailable"
    assert proc.returncode in GRACEFUL, output


@pytest.mark.case(106)
async def test_lifespan_starts_with_unreachable_redis_in_process() -> None:
    async with Harness(base_env(None)) as h:
        assert (await h.client.get("/health")).status_code == 200
        assert (await h.quota()).status_code == 503
