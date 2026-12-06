"""상태 지표(SPEC §3.8, MON-7) — 케이스 88."""

from __future__ import annotations

import asyncio

import pytest

from tests.support.fakes import ScriptedEngine, Step, related
from tests.support.harness import Harness, base_env, message, new_chat_id, now_ms

pytestmark = pytest.mark.redis


@pytest.mark.case(88)
async def test_final_and_rejected_transition_metrics_count_once_per_outcome(admin, redis_url) -> None:
    late_gate = asyncio.Event()
    engine = ScriptedEngine(
        steps=[
            Step(outcome=related((1, 1))),
            Step(error=RuntimeError("x")),
            Step(hang=True),
            Step(outcome=related((1, 1)), gate=late_gate),
        ]
    )
    async with Harness(base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="0.5"), engine=engine) as h:
        for _ in range(3):
            await h.post(new_chat_id(), message())
            await h.drain()
        late = new_chat_id()
        await h.post(late, message())
        await asyncio.sleep(0.05)
        await admin.client.hset(f"recall:chat:{h.uid}:{late}", "msg:1:deadlineAt", str(now_ms() - 1))
        await h.get_chat(late)
        late_gate.set()
        await h.drain()
        m = h.metrics
        assert m.count("yris.recall.job.final", status="succeeded", by="job") == 1
        assert m.count("yris.recall.job.final", status="failed", by="job") == 1
        assert m.count("yris.recall.job.final", status="timed_out", by="job") == 1
        assert m.count("yris.recall.job.final", status="timed_out", by="reaper") == 1
        assert m.count("yris.recall.transition.rejected", script="settle") == 1
        assert m.count("yris.recall.transition.rejected") == 1
        durations = {tags["status"] for kind, name, _, tags in m.events if name == "yris.recall.job.duration"}
        assert durations == {"succeeded", "failed", "timed_out"}
        assert m.count("yris.recall.accept", result="registered") == 4
