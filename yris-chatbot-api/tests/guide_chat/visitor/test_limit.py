"""비로그인 한도 창(SPEC-FDH-12-visitor §2 · §3.4) — 케이스 8~10 · 12 · 16~18.

시계는 `now()`를 쓰는 SQL이라 가짜로 바꾸지 않는다 — 시간 경과는 행의 `expires_at`을 과거로 고쳐 만든다.
"""

from __future__ import annotations

import uuid
from datetime import UTC, datetime, timedelta
from typing import Any

import pytest
from app.guide_chat.ports import IpKeys, QuotaUnavailable
from app.guide_chat.visitor.limit import VisitorLimit
from psycopg_pool import AsyncConnectionPool

from tests.guide_chat.support import Harness

pytestmark = pytest.mark.pg

IP = IpKeys("a" * 64, "b" * 64, "c" * 64)
DAY = timedelta(hours=24)
NEAR = timedelta(seconds=5)


def new_visitor() -> str:
    return str(uuid.uuid4())


async def window(h: Harness, kind: str, key: str) -> dict[str, Any] | None:
    rows = await h.rows("SELECT * FROM visitor_limit_window WHERE key_kind = %s AND key = %s", kind, key)
    return rows[0] if rows else None


async def put(
    h: Harness, kind: str, key: str, *, answered: int = 0, guard_refused: int = 0, age_h: float = 1
) -> None:
    """창 하나 — `age_h`시간 전에 열렸다(24 이상이면 만료)."""
    await h.rows(
        "INSERT INTO visitor_limit_window (key_kind, key, opened_at, expires_at, answered, guard_refused)"
        " VALUES (%s, %s, now() - make_interval(hours => %s), now() - make_interval(hours => %s) + interval"
        " '24 hours', %s, %s)",
        kind,
        key,
        age_h,
        age_h,
        answered,
        guard_refused,
    )


def broken_pool() -> AsyncConnectionPool:
    return AsyncConnectionPool("postgresql://nobody@127.0.0.1:1/none", open=False, timeout=0.2)


def now() -> datetime:
    return datetime.now(UTC)


@pytest.mark.case(8)
async def test_first_question_opens_both_windows_now_for_24_hours(pool) -> None:
    h, vid = Harness(pool), new_visitor()
    await VisitorLimit(pool).admit(vid, IP)
    visitor, ip = await window(h, "visitor", vid), await window(h, "ip", IP.limit_key)
    for row in (visitor, ip):
        assert abs(row["opened_at"] - now()) < NEAR
        assert abs(row["expires_at"] - (now() + DAY)) < NEAR
        assert (row["answered"], row["guard_refused"]) == (0, 0)
    assert (visitor["band_coarse"], ip["band_coarse"], ip["band_fine"]) == (
        None,
        IP.band_coarse,
        IP.band_fine,
    )


@pytest.mark.case(10)
async def test_expired_window_is_overwritten_with_a_fresh_one(pool) -> None:
    h, vid = Harness(pool), new_visitor()
    await put(h, "visitor", vid, answered=1, guard_refused=3, age_h=25)
    await VisitorLimit(pool).admit(vid, IP)
    row = await window(h, "visitor", vid)
    assert (row["answered"], row["guard_refused"]) == (0, 0)
    assert abs(row["opened_at"] - now()) < NEAR


@pytest.mark.case(12)
@pytest.mark.parametrize("method", ["admit", "snapshot"])
async def test_unreadable_store_is_quota_unavailable(method: str) -> None:
    with pytest.raises(QuotaUnavailable):
        await getattr(VisitorLimit(broken_pool()), method)(new_visitor(), IP)


@pytest.mark.case(17)
async def test_settle_failure_raises_for_the_caller_to_log() -> None:
    with pytest.raises(Exception):  # noqa: B017 — 종류는 저장소가 정한다. 턴 실행이 받아 로그로 남긴다
        await VisitorLimit(broken_pool()).settle(new_visitor(), IP, "answered")
