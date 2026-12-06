"""쿼터 수명(SPEC-FDH-12-chatbot-quota §2 「쿼터 수명」 · §3.2) — 케이스 1~5 · 11 · 22 · 31."""

from __future__ import annotations

import ast
import asyncio
import uuid
from pathlib import Path

import pytest
from app.guide_chat.quota import window as window_module
from app.guide_chat.quota.window import QuotaWindow

from tests.guide_chat.quota.support import DAY_S, Clock, elapse, quota_key, seconds_until

UID = str(uuid.uuid4())
KEY = quota_key(UID)


@pytest.mark.redis
@pytest.mark.case(1)
async def test_open_or_get_without_key_opens_the_quota_with_24h_expiry(redis) -> None:
    clock = Clock()
    window = await QuotaWindow(redis, clock).open_or_get(UID)
    assert window.used == 0
    assert await redis.hgetall(KEY) == {"opened_at": "2026-09-11T03:12:00+00:00", "used": "0"}
    assert DAY_S - 2 <= await redis.pttl(KEY) / 1000 <= DAY_S
    assert DAY_S - 2 <= seconds_until(window.reset_at, clock) <= DAY_S


@pytest.mark.redis
@pytest.mark.case(2)
async def test_open_or_get_on_open_quota_does_not_extend_the_expiry(redis) -> None:
    clock = Clock()
    window = QuotaWindow(redis, clock)
    opened = await window.open_or_get(UID)
    await elapse(redis, clock, UID, 100)
    again = await window.open_or_get(UID)
    assert DAY_S - 102 <= await redis.pttl(KEY) / 1000 <= DAY_S - 100
    assert await redis.hget(KEY, "opened_at") == "2026-09-11T03:12:00+00:00"
    assert abs((again.reset_at - opened.reset_at).total_seconds()) <= 2  # 만료 시각이 그대로다


@pytest.mark.redis
@pytest.mark.case(3)
async def test_charge_adds_to_used_and_leaves_the_expiry_alone(redis) -> None:
    clock = Clock()
    window = QuotaWindow(redis, clock)
    await window.open_or_get(UID)
    await elapse(redis, clock, UID, 100)
    before = await redis.pttl(KEY)
    charged = await window.charge(UID, 5000)
    after = await redis.pttl(KEY)
    assert (charged.used, await redis.hget(KEY, "used")) == (5000, "5000")
    assert before - 2000 <= after <= before
    assert DAY_S - 102 <= seconds_until(charged.reset_at, clock) <= DAY_S - 100


@pytest.mark.redis
@pytest.mark.case(4)
async def test_expired_quota_reads_as_none_and_next_open_starts_from_zero(redis) -> None:
    clock = Clock()
    window = QuotaWindow(redis, clock)
    await window.open_or_get(UID)
    await window.charge(UID, 500)
    await redis.pexpire(KEY, 20)
    await asyncio.sleep(0.1)  # Redis가 만료시킨다
    peeked = await window.peek(UID)
    exists_after_peek = await redis.exists(KEY)
    reopened = await window.open_or_get(UID)
    assert (peeked, exists_after_peek) == (None, 0)
    assert reopened.used == 0
    assert DAY_S - 2 <= await redis.pttl(KEY) / 1000 <= DAY_S


@pytest.mark.redis
@pytest.mark.case(5)
async def test_peek_without_key_opens_nothing(redis) -> None:
    assert await QuotaWindow(redis).peek(UID) is None
    assert await redis.keys("*") == []


@pytest.mark.redis
async def test_peek_on_open_quota_reads_used_and_reset_time_without_touching_expiry(redis) -> None:
    clock = Clock()
    window = QuotaWindow(redis, clock)
    await window.open_or_get(UID)
    await window.charge(UID, 38000)
    await elapse(redis, clock, UID, 100)
    peeked = await window.peek(UID)
    assert peeked.used == 38000
    assert DAY_S - 102 <= seconds_until(peeked.reset_at, clock) <= DAY_S - 100
    assert DAY_S - 102 <= await redis.pttl(KEY) / 1000 <= DAY_S - 100


@pytest.mark.redis
@pytest.mark.case(11)
async def test_charge_after_the_quota_expired_adds_nothing_and_creates_no_key(redis) -> None:
    window = QuotaWindow(redis)
    await window.open_or_get(UID)
    await redis.pexpire(KEY, 20)
    await asyncio.sleep(0.1)  # 턴이 도는 사이 만료됐다
    assert await window.charge(UID, 5000) is None
    assert await redis.keys("*") == []


@pytest.mark.redis
@pytest.mark.case(31)
async def test_concurrent_open_or_get_creates_one_key_and_sets_expiry_once(redis) -> None:
    window = QuotaWindow(redis)
    await redis.config_resetstat()
    opened = await asyncio.gather(*(window.open_or_get(UID) for _ in range(2)))
    stats = await redis.info("commandstats")  # 스크립트 안에서 부른 명령도 센다
    assert [w.used for w in opened] == [0, 0]
    assert await redis.keys("*") == [KEY]
    assert (stats["cmdstat_hset"]["calls"], stats["cmdstat_expire"]["calls"]) == (1, 1)


@pytest.mark.redis
async def test_scripts_run_again_after_the_script_cache_is_flushed(redis) -> None:
    window = QuotaWindow(redis)
    await window.open_or_get(UID)
    await redis.script_flush()  # Redis 재시작과 같다 — `EVALSHA`가 NOSCRIPT를 받는다
    opened = await window.open_or_get(UID)
    charged = await window.charge(UID, 7)
    assert (opened.used, charged.used) == (0, 7)


@pytest.mark.case(22)
def test_window_module_does_not_import_limit_config_or_pricing() -> None:
    tree = ast.parse(Path(window_module.__file__).read_text(encoding="utf-8"))
    imported = {
        name
        for node in ast.walk(tree)
        if isinstance(node, (ast.Import, ast.ImportFrom))
        for name in ([node.module or ""] if isinstance(node, ast.ImportFrom) else [])
        + [alias.name for alias in node.names]
    }
    assert [name for name in sorted(imported) if name.split(".")[-1] in ("limit", "config", "pricing")] == []
