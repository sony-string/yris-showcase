"""만료 행 주기 삭제(SPEC-FDH-12-visitor §2 「만료 행 삭제」) — 케이스 23."""

from __future__ import annotations

import asyncio

import pytest
from app.guide_chat.visitor.purge import Purger

from tests.guide_chat.support import Harness
from tests.guide_chat.visitor.test_limit import put

pytestmark = pytest.mark.pg


@pytest.mark.case(23)
async def test_purge_deletes_only_expired_windows_and_stops_with_the_lifespan(pool) -> None:
    h = Harness(pool)
    await put(h, "visitor", "expired-visitor", age_h=25)
    await put(h, "ip", "expired-ip", age_h=48)
    await put(h, "visitor", "live-visitor", age_h=1)
    purger = Purger(pool, interval_s=3600)
    purger.start()
    for _ in range(50):  # 기동 직후 한 번 지운다
        if await h.count("visitor_limit_window") == 1:
            break
        await asyncio.sleep(0.02)
    task = purger._task
    await purger.stop()
    keys = [row["key"] for row in await h.rows("SELECT key FROM visitor_limit_window")]
    assert keys == ["live-visitor"]
    assert task is not None and task.done()
