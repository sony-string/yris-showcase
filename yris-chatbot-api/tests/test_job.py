"""작업 실행(SPEC §2.4) — 케이스 37~55·94·95·103·104."""

from __future__ import annotations

import asyncio
import json

import httpx
import pytest
from app.episode_recall import recall as recall_module
from app.episode_recall.engine_port import CorpusUnavailable, RecallOutcome

from tests.support.fakes import Fault, ScriptedEngine, Step, conn_error, off_topic, related, timeout_error
from tests.support.harness import Harness, ServerHarness, base_env, message, new_chat_id, now_ms

pytestmark = pytest.mark.redis


async def last_status(h: Harness, chat: str) -> dict:
    return (await h.get_chat(chat)).json()["last"]


@pytest.mark.case(37)
async def test_job_runs_through_running_to_succeeded_with_four_result_fields(admin, redis_url) -> None:
    gate = asyncio.Event()
    engine = ScriptedEngine(default=Step(outcome=related((1, 3), (2, 5)), gate=gate))
    async with Harness(base_env(redis_url), engine=engine) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await asyncio.sleep(0.05)
        assert (await admin.chat(h.uid, chat))["msg:1:status"] == "running"
        gate.set()
        await h.drain()
        last = await last_status(h, chat)
        assert last["status"] == "succeeded"
        assert last["result"] == {
            "status": "candidates",
            "candidates": [{"seasonNumber": 1, "episodeNumber": 3}, {"seasonNumber": 2, "episodeNumber": 5}],
            "canSubmit": True,
            "turn": 1,
        }
        assert len(engine.calls) == 1


@pytest.mark.case(38)
async def test_first_success_charges_once_and_opens_window(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        before = now_ms()
        await h.post(chat, message())
        await h.drain()
        after = now_ms()
        quota = await admin.quota(h.uid)
        assert quota["used"] == "1"
        assert before <= int(quota["windowStart"]) <= after
        assert (await admin.chat(h.uid, chat))["charged"] == "1"
        assert await admin.resv(h.uid) == []


@pytest.mark.case(39)
async def test_second_success_in_same_chat_does_not_charge(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        await h.post(chat, message(seq=2, text="둘째 장면"))
        await h.drain()
        assert (await admin.quota(h.uid))["used"] == "1"
        assert (await last_status(h, chat))["result"]["turn"] == 2


@pytest.mark.case(40)
async def test_off_topic_counts_turn_but_keeps_utterances(admin, redis_url) -> None:
    engine = ScriptedEngine(default=Step(outcome=off_topic()))
    async with Harness(base_env(redis_url), engine=engine) as h:
        chat = new_chat_id()
        await h.post(chat, message(text="오늘 날씨 어때"))
        await h.drain()
        fields = await admin.chat(h.uid, chat)
        assert fields["turns"] == "1"
        assert fields["utterances"] == "[]"
        result = (await last_status(h, chat))["result"]
        assert result["status"] == "off_topic"
        assert result["candidates"] == []


@pytest.mark.case(41)
async def test_previous_related_utterances_are_passed_oldest_first(admin, redis_url) -> None:
    engine = ScriptedEngine(
        steps=[Step(outcome=related()), Step(outcome=off_topic()), Step(outcome=related())]
    )
    async with Harness(base_env(redis_url), engine=engine) as h:
        chat = new_chat_id()
        for seq, text in enumerate(["첫 장면", "상관없는 말", "둘째 장면"], start=1):
            await h.post(chat, message(seq=seq, text=text))
            await h.drain()
        await h.post(chat, message(seq=4, text="넷째"))
        await h.drain()
        assert engine.calls[3].utterances == ["첫 장면", "둘째 장면"]
        assert engine.calls[3].turn == 4
        assert engine.calls[2].utterances == ["첫 장면"]
        assert engine.calls[2].turn == 3


@pytest.mark.case(41)
async def test_third_input_receives_two_utterances_and_turn_three(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        for seq, text in enumerate(["하나", "둘", "셋"], start=1):
            await h.post(chat, message(seq=seq, text=text))
            await h.drain()
        assert h.engine.calls[2].utterances == ["하나", "둘"]
        assert h.engine.calls[2].turn == 3
        assert h.engine.calls[2].text == "셋"


@pytest.mark.case(43)
async def test_engine_exception_fails_without_charge(admin, redis_url) -> None:
    engine = ScriptedEngine(default=Step(error=RuntimeError("llm 500")))
    async with Harness(base_env(redis_url), engine=engine) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        last = await last_status(h, chat)
        assert last == {"seq": 1, "status": "failed", "error": {"code": "recall-upstream-failed"}}
        fields = await admin.chat(h.uid, chat)
        assert fields["turns"] == "0"
        assert await admin.quota(h.uid) == {}
        assert await admin.resv(h.uid) == []


@pytest.mark.case(95)
async def test_corpus_unavailable_fails_as_unsupported_without_charge(admin, redis_url) -> None:
    engine = ScriptedEngine(default=Step(error=CorpusUnavailable()))
    async with Harness(base_env(redis_url), engine=engine) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        assert (await last_status(h, chat))["error"] == {"code": "recall-unsupported"}
        assert (await admin.chat(h.uid, chat))["turns"] == "0"
        assert await admin.quota(h.uid) == {}
        assert await admin.resv(h.uid) == []


@pytest.mark.case(44)
async def test_engine_past_deadline_is_cancelled_and_timed_out_by_job(admin, redis_url) -> None:
    engine = ScriptedEngine(default=Step(hang=True))
    async with Harness(base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="0.5"), engine=engine) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        assert engine.cancelled == 1
        last = await last_status(h, chat)
        assert last == {"seq": 1, "status": "timed_out", "error": {"code": "recall-timeout"}}
        assert h.metrics.count("yris.recall.job.final", status="timed_out", by="job") == 1
        assert await admin.quota(h.uid) == {}


@pytest.mark.case(45)
@pytest.mark.parametrize(
    "outcome",
    [
        related((1, 1), (1, 2), (1, 3), (1, 4)),
        related((1, 1), (1, 1)),
        RecallOutcome("off_topic", [(1, 1)], None, [], [], {}, {}),
        related((0, 1)),
        related((1, True)),  # type: ignore[arg-type]
        "not an outcome",
    ],
    ids=["four", "duplicate", "off-topic-with-candidate", "season-zero", "bool-episode", "wrong-type"],
)
async def test_outcome_shape_violation_fails(admin, redis_url, outcome) -> None:
    async with Harness(base_env(redis_url), engine=ScriptedEngine(default=Step(outcome=outcome))) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        assert (await last_status(h, chat))["error"] == {"code": "recall-upstream-failed"}
        assert h.metrics.count("yris.recall.job.final", status="failed", by="job") == 1
        assert await admin.quota(h.uid) == {}


@pytest.mark.case(46)
async def test_settle_connection_error_retries_to_success(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        h.gw.inject("settle", Fault("before", conn_error))
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        assert h.gw.calls["settle"] == 2
        assert (await last_status(h, chat))["status"] == "succeeded"
        assert (await admin.quota(h.uid))["used"] == "1"
        assert h.metrics.count("yris.recall.settle.retry", outcome="ok") == 1


@pytest.mark.case(46)
async def test_settle_applied_but_response_lost_counts_as_success_once(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        h.gw.inject("settle", Fault("lost", timeout_error))
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        assert h.gw.calls["settle"] == 2
        assert h.metrics.count("yris.recall.settle.retry", outcome="already") == 1
        assert (await admin.quota(h.uid))["used"] == "1"
        assert h.metrics.count("yris.recall.job.final", status="succeeded", by="job") == 1


@pytest.mark.case(47)
async def test_settle_retries_exhausted_then_fail_without_charge(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        h.gw.inject("settle", *[Fault("before", conn_error) for _ in range(3)])
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        assert h.gw.calls["settle"] == 3
        assert h.gw.calls["fail"] == 1
        assert (await last_status(h, chat))["error"] == {"code": "recall-upstream-failed"}
        assert await admin.quota(h.uid) == {}


@pytest.mark.case(48)
async def test_settle_error_after_deadline_is_not_retried(admin, redis_url) -> None:
    engine = ScriptedEngine(default=Step(outcome=related((1, 1)), delay=0.4))
    async with Harness(base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="0.5"), engine=engine) as h:
        h.gw.inject("settle", Fault("before", conn_error, delay=0.3))
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        assert h.gw.calls["settle"] == 1
        assert h.gw.calls["fail"] == 1


@pytest.mark.case(49)
async def test_late_result_after_reaper_is_rejected_without_fail(admin, redis_url) -> None:
    gate = asyncio.Event()
    engine = ScriptedEngine(default=Step(outcome=related((1, 1)), gate=gate))
    async with Harness(base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="30"), engine=engine) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await asyncio.sleep(0.05)
        await admin.client.hset(f"recall:chat:{h.uid}:{chat}", "msg:1:deadlineAt", str(now_ms() - 1))
        reaped = await h.get_chat(chat)
        assert reaped.json()["last"]["status"] == "timed_out"
        gate.set()
        await h.drain()
        assert h.gw.calls["fail"] == 0
        assert h.metrics.count("yris.recall.transition.rejected", script="settle") == 1
        fields = await admin.chat(h.uid, chat)
        assert fields["msg:1:status"] == "timed_out"
        assert "msg:1:result" not in fields
        assert await admin.quota(h.uid) == {}
        assert h.langfuse.traces()[0]["metadata"]["status"] == "timed_out"


@pytest.mark.case(50)
async def test_reaper_before_start_rejects_start_and_skips_engine(admin, redis_url) -> None:
    async with Harness(base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="30")) as h:
        h.gw.inject("start", Fault("slow", delay=0.3))
        chat = new_chat_id()
        await h.post(chat, message())
        await admin.client.hset(f"recall:chat:{h.uid}:{chat}", "msg:1:deadlineAt", str(now_ms() - 1))
        assert (await h.get_chat(chat)).json()["last"]["status"] == "timed_out"
        await h.drain()
        assert h.engine.calls == []
        assert h.gw.calls["fail"] == 0
        assert h.metrics.count("yris.recall.transition.rejected", script="start") == 1
        assert h.services.job_slots.in_use == 0


@pytest.mark.case(51)
async def test_old_generation_job_transitions_are_rejected(admin, redis_url) -> None:
    """같은 순번이 새 traceId로 다시 등록되면(해시 소멸 뒤 첫 순번 재전송) 옛 작업의 전이는 모두 거절."""
    old_gate = asyncio.Event()
    engine = ScriptedEngine(
        steps=[Step(outcome=related((1, 1)), gate=old_gate), Step(outcome=related((2, 2)))],
    )
    async with Harness(base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="30"), engine=engine) as h:
        chat = new_chat_id()
        await h.post(chat, message())  # 옛 세대 — 엔진에서 대기
        await asyncio.sleep(0.05)
        await admin.client.delete(f"recall:chat:{h.uid}:{chat}")  # Redis 재시작을 흉내
        await h.post(chat, message())  # 새 세대
        while len(h.services.runner.tasks.jobs) > 1:
            await asyncio.sleep(0.01)
        old_gate.set()
        await h.drain()
        fields = await admin.chat(h.uid, chat)
        assert fields["msg:1:status"] == "succeeded"
        assert json.loads(fields["msg:1:result"])["candidates"] == [{"seasonNumber": 2, "episodeNumber": 2}]
        assert h.metrics.count("yris.recall.transition.rejected", script="settle") == 1


@pytest.mark.case(51)
async def test_old_generation_start_and_fail_are_rejected(admin, redis_url) -> None:
    async with Harness(base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="30")) as h:
        # 옛 작업: start가 늦게 가는 동안 새 세대가 등록됨 → start 거절.
        h.gw.inject("start", Fault("slow", delay=0.3))
        chat = new_chat_id()
        await h.post(chat, message())
        await admin.client.delete(f"recall:chat:{h.uid}:{chat}")
        h.engine.default = Step(error=RuntimeError("x"))
        await h.post(chat, message())
        await h.drain()
        assert h.metrics.count("yris.recall.transition.rejected", script="start") == 1
        # 새 세대는 실패로 끝남(엔진 예외) — 옛 세대의 fail은 없었다.
        assert (await admin.chat(h.uid, chat))["msg:1:status"] == "failed"
        stale_trace = "00000000-0000-4000-8000-000000000000"
        code = await h.gw.run(
            "fail",
            [f"recall:chat:{h.uid}:{chat}", f"recall:resv:{h.uid}"],
            [1, stale_trace, "recall-upstream-failed", chat],
        )
        assert code == "rejected"


@pytest.mark.case(52)
async def test_success_after_reservation_expired_still_charges(admin, redis_url) -> None:
    engine = ScriptedEngine(default=Step(outcome=related((1, 1)), delay=1.2))
    env = base_env(redis_url, YRIS_RECALL_RESERVATION_S="1", YRIS_RECALL_JOB_DEADLINE_S="3")
    async with Harness(env, engine=engine) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await asyncio.sleep(1.1)
        assert await admin.client.exists(f"recall:resv:{h.uid}") == 0
        await h.drain()
        assert (await admin.quota(h.uid))["used"] == "1"


@pytest.mark.case(53)
async def test_unexpected_exception_while_building_result_fails_in_finally(
    admin, redis_url, monkeypatch
) -> None:
    def broken(outcome, turn):
        raise KeyError("boom")

    monkeypatch.setattr(recall_module, "map_outcome", broken)
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        assert (await last_status(h, chat))["error"] == {"code": "recall-upstream-failed"}
        assert h.metrics.count("yris.recall.job.crashed") == 1
        assert h.gw.calls["fail"] == 1


@pytest.mark.case(54)
async def test_job_and_post_tasks_are_held_until_done(admin, redis_url) -> None:
    gate = asyncio.Event()
    engine = ScriptedEngine(default=Step(outcome=related((1, 1)), gate=gate))
    async with Harness(base_env(redis_url), engine=engine) as h:
        h.langfuse.delay = 0.3
        await h.post(new_chat_id(), message())
        tasks = h.services.runner.tasks
        assert len(tasks.jobs) == 1
        job = next(iter(tasks.jobs))
        gate.set()
        await job
        assert tasks.jobs == set()
        assert len(tasks.posts) == 1
        await asyncio.gather(*tasks.posts)
        assert tasks.posts == set()


@pytest.mark.case(55)
async def test_client_disconnect_after_202_does_not_stop_job(admin, redis_url) -> None:
    engine = ScriptedEngine(default=Step(outcome=related((1, 1)), delay=0.3))
    async with ServerHarness(base_env(redis_url), engine=engine) as s:
        chat = new_chat_id()
        async with httpx.AsyncClient(base_url=s.base_url) as client:
            response = await client.post(
                f"/v1/episode-recall/chats/{chat}/messages", json=message(), headers=s.headers()
            )
        assert response.status_code == 202
        await s.inner.drain()
        assert (await admin.chat(s.uid, chat))["msg:1:status"] == "succeeded"
        assert (await admin.quota(s.uid))["used"] == "1"


@pytest.mark.case(94)
async def test_engine_receives_record_deadline(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        deadline = int((await admin.chat(h.uid, chat))["msg:1:deadlineAt"])
        assert h.engine.calls[0].deadline_at == deadline


@pytest.mark.case(103)
async def test_settle_and_fail_both_failing_leaves_running_until_reaper(admin, redis_url) -> None:
    async with Harness(base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="1")) as h:
        h.gw.inject("settle", *[Fault("before", conn_error) for _ in range(3)])
        h.gw.inject("fail", Fault("before", conn_error))
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        assert (await admin.chat(h.uid, chat))["msg:1:status"] == "running"
        await asyncio.sleep(
            max(0, (int((await admin.chat(h.uid, chat))["msg:1:deadlineAt"]) - now_ms()) / 1000)
        )
        assert (await last_status(h, chat))["status"] == "timed_out"
        assert await admin.quota(h.uid) == {}


@pytest.mark.case(104)
async def test_settle_response_lost_three_times_then_fail_rejected_reports_succeeded(
    admin, redis_url
) -> None:
    async with Harness(base_env(redis_url)) as h:
        h.gw.inject("settle", *[Fault("lost", timeout_error) for _ in range(3)])
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        assert h.gw.calls["settle"] == 3
        assert h.gw.calls["fail"] == 1
        assert h.gw.calls["hget"] >= 1
        assert (await admin.quota(h.uid))["used"] == "1"
        assert h.langfuse.traces()[0]["metadata"]["status"] == "succeeded"
