"""스냅샷 조립·결과 매핑(SPEC §3.3) — 케이스 42·96·97(단위)."""

from __future__ import annotations

import json

import pytest
from app.episode_recall.snapshot import (
    ChatView,
    QuotaCounts,
    build_snapshot,
    ceil_seconds_until,
    iso_ceil,
    iso_floor,
)

from tests.support.asserts import assert_snapshot_keys
from tests.support.fakes import ScriptedEngine, Step, related
from tests.support.harness import Harness, base_env, chat_fields, message, new_chat_id, now_ms

WINDOW = 86_400_000


def view(status: str, **kwargs) -> ChatView:
    base = {
        "last_seq": 2,
        "status": status,
        "deadline_at_ms": 1_790_000_000_999 if status in ("queued", "running") else None,
        "result_json": json.dumps({"status": "need_more", "candidates": [], "canSubmit": True, "turn": 2})
        if status == "succeeded"
        else None,
        "error": "recall-timeout"
        if status == "timed_out"
        else ("recall-upstream-failed" if status == "failed" else None),
        "trace_id": "t",
        "turns": 1,
        "utterances": [],
    }
    base.update(kwargs)
    return ChatView(**base)


@pytest.mark.case(96)
@pytest.mark.parametrize("status", ["queued", "running", "succeeded", "failed", "timed_out"])
def test_build_snapshot_key_sets_per_status(status: str) -> None:
    snapshot = build_snapshot("c", view(status), QuotaCounts(1, 1_790_000_000_000), window_ms=WINDOW)
    assert_snapshot_keys(snapshot)
    assert snapshot["nextSeq"] == 3


@pytest.mark.case(97)
def test_time_rounding_floor_deadline_ceil_resets() -> None:
    assert iso_floor(1_790_000_000_999) == "2026-09-21T14:13:20Z"
    assert iso_ceil(1_790_000_000_001) == "2026-09-21T14:13:21Z"
    assert iso_ceil(1_790_000_000_000) == "2026-09-21T14:13:20Z"
    snapshot = build_snapshot(
        "c", view("running"), QuotaCounts(1, 1_790_000_000_001 - WINDOW), window_ms=WINDOW
    )
    assert snapshot["deadlineAt"] == "2026-09-21T14:13:20Z"
    assert snapshot["quota"]["resetsAt"] == "2026-09-21T14:13:21Z"


def test_retry_after_is_ceiling_seconds_min_one() -> None:
    assert ceil_seconds_until(10_001, 0) == 11
    assert ceil_seconds_until(10_000, 0) == 10
    assert ceil_seconds_until(5, 0) == 1
    assert ceil_seconds_until(0, 10) == 1


def test_overflow_poll_after_only_for_in_progress() -> None:
    running = build_snapshot("c", view("running"), QuotaCounts(None, None), window_ms=WINDOW, overflow=True)
    final = build_snapshot("c", view("failed"), QuotaCounts(None, None), window_ms=WINDOW, overflow=True)
    assert running["pollAfterMs"] == 2000
    assert final["pollAfterMs"] == 0


@pytest.mark.redis
@pytest.mark.case(96)
async def test_api_snapshots_and_quota_body_have_exact_key_sets(admin, redis_url) -> None:
    engine = ScriptedEngine(steps=[Step(outcome=related((1, 1))), Step(error=RuntimeError("x"))])
    async with Harness(base_env(redis_url, YRIS_RECALL_POLL_WAIT_S="0.3"), engine=engine) as h:
        chat = new_chat_id()
        queued = (await h.post(chat, message())).json()
        assert_snapshot_keys(queued)
        await h.drain()
        assert_snapshot_keys((await h.get_chat(chat)).json())
        await h.post(chat, message(seq=2, text="둘"))
        await h.drain()
        failed = (await h.get_chat(chat)).json()
        assert failed["last"]["status"] == "failed"
        assert_snapshot_keys(failed)
        other = new_chat_id()
        running = {"status": "running", "textHash": "x", "deadlineAt": now_ms() + 30_000, "traceId": "t"}
        await admin.seed_chat(h.uid, other, chat_fields(seqs=[running]))
        assert_snapshot_keys((await h.get_chat(other)).json())
        timed_out = {"status": "timed_out", "textHash": "x", "traceId": "t", "error": "recall-timeout"}
        await admin.seed_chat(h.uid, other, chat_fields(seqs=[timed_out]))
        assert_snapshot_keys((await h.get_chat(other)).json())
        assert set((await h.quota()).json()) == {"remaining", "limit", "resetsAt"}
