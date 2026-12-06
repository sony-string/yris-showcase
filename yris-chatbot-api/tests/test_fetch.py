"""대화 조회 GET(SPEC §2.5) — 케이스 56~70·82·100."""

from __future__ import annotations

import asyncio
import time

import pytest

from tests.support.asserts import assert_problem
from tests.support.fakes import Fault, ScriptedEngine, Step, conn_error, oom_error, related
from tests.support.harness import Harness, ServerHarness, base_env, chat_fields, message, new_chat_id, now_ms
from tests.support.tokens import access_token

pytestmark = pytest.mark.redis


def running(deadline_ms: int, trace: str = "t") -> dict:
    return {
        "status": "running",
        "textHash": "x",
        "deadlineAt": deadline_ms,
        "acceptedAt": deadline_ms - 3000,
        "traceId": trace,
    }


def succeeded() -> dict:
    return {
        "status": "succeeded",
        "textHash": "x",
        "traceId": "t",
        "result": {"status": "need_more", "candidates": [], "canSubmit": True, "turn": 1},
    }


@pytest.mark.case(56)
async def test_unknown_chat_is_404(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        assert_problem(await h.get_chat(new_chat_id()), 404, "recall-chat-not-found")


@pytest.mark.case(57)
async def test_other_account_cannot_see_chat(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[succeeded()], turns=1, charged=1))
        assert_problem(await h.get_chat(chat, token=access_token()), 404, "recall-chat-not-found")
        assert (await h.get_chat(chat)).status_code == 200


@pytest.mark.case(58)
async def test_final_chat_returns_immediately(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[succeeded()], turns=1, charged=1))
        started = time.perf_counter()
        body = (await h.get_chat(chat)).json()
        assert time.perf_counter() - started < 0.5  # 대기 없음(대기면 0.1초 간격 반복)
        assert body["pollAfterMs"] == 0
        assert body["deadlineAt"] is None
        assert h.gw.calls["hget"] == 0


@pytest.mark.case(59)
async def test_wait_returns_soon_after_completion(admin, redis_url) -> None:
    engine = ScriptedEngine(default=Step(outcome=related((1, 1)), delay=1.5))
    async with Harness(base_env(redis_url), engine=engine) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        started = time.perf_counter()
        body = (await h.get_chat(chat)).json()
        elapsed = time.perf_counter() - started
        assert body["last"]["status"] == "succeeded"
        assert 1.3 <= elapsed < 2.0  # 완료(1.5초) 뒤 간격 안, 대기 상한(2초) 전


@pytest.mark.case(60)
async def test_wait_cap_returns_running_with_zero_poll_after(admin, redis_url) -> None:
    async with Harness(base_env(redis_url, YRIS_RECALL_POLL_WAIT_S="0.6")) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[running(now_ms() + 30_000)]))
        started = time.perf_counter()
        body = (await h.get_chat(chat)).json()
        elapsed = time.perf_counter() - started
        assert 0.55 <= elapsed < 1.5
        assert body["last"] == {"seq": 1, "status": "running"}
        assert body["pollAfterMs"] == 0
        assert body["deadlineAt"] is not None


@pytest.mark.case(61)
async def test_deadline_before_wait_cap_stops_and_expires(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        deadline = now_ms() + 500
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[running(deadline)]))
        started = time.perf_counter()
        body = (await h.get_chat(chat)).json()
        elapsed = time.perf_counter() - started
        assert 0.4 <= elapsed < 1.5  # 대기 상한(2초)보다 먼저 기한에 멈춤
        assert body["last"] == {"seq": 1, "status": "timed_out", "error": {"code": "recall-timeout"}}
        assert h.metrics.count("yris.recall.job.final", status="timed_out", by="reaper") == 1


@pytest.mark.case(62)
async def test_orphan_past_deadline_is_expired_and_reservation_released(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[running(now_ms() - 1)]))
        await admin.seed_resv(h.uid, {chat: now_ms() + 30_000})
        body = (await h.get_chat(chat)).json()
        assert body["last"]["status"] == "timed_out"
        assert await admin.resv(h.uid) == []
        assert h.gw.calls["hget"] == 0


@pytest.mark.case(63)
async def test_waiter_slots_full_returns_without_waiting(admin, redis_url) -> None:
    async with Harness(base_env(redis_url, YRIS_RECALL_MAX_WAITERS="1", YRIS_RECALL_POLL_WAIT_S="1")) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[running(now_ms() + 30_000)]))
        first = asyncio.create_task(h.get_chat(chat))
        await asyncio.sleep(0.1)
        started = time.perf_counter()
        second = (await h.get_chat(chat)).json()
        assert time.perf_counter() - started < 0.5  # 대기 없음(대기면 0.1초 간격 반복)
        assert second["pollAfterMs"] == 2000
        assert second["last"]["status"] == "running"
        assert h.metrics.count("yris.recall.poll.overflow") == 1
        assert (await first).json()["pollAfterMs"] == 0


@pytest.mark.case(64)
async def test_repeated_get_changes_nothing(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        key = f"recall:chat:{h.uid}:{chat}"
        before = await admin.chat(h.uid, chat)
        quota = await admin.quota(h.uid)
        ttl_before = await admin.client.pttl(key)
        for _ in range(10):
            assert (await h.get_chat(chat)).status_code == 200
        assert await admin.chat(h.uid, chat) == before
        assert await admin.quota(h.uid) == quota
        assert await admin.client.pttl(key) <= ttl_before
        assert len(h.engine.calls) == 1


@pytest.mark.case(65)
async def test_new_seq_registered_during_wait_is_reported_after_fixed_seq_finishes(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        deadline = now_ms() + 30_000
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[running(deadline)], charged=1))
        waiting = asyncio.create_task(h.get_chat(chat))
        await asyncio.sleep(0.25)
        # 다른 탭: 1번이 끝나고 곧바로 2번 등록 — 대기 GET의 다음 확인 전에 한 번에 반영
        await admin.client.hset(
            f"recall:chat:{h.uid}:{chat}",
            mapping={
                "msg:1:status": "succeeded",
                "msg:1:result": '{"status":"need_more","candidates":[],"canSubmit":true,"turn":1}',
                "turns": "1",
                "lastSeq": "2",
                "msg:2:status": "queued",
                "msg:2:textHash": "y",
                "msg:2:deadlineAt": str(deadline),
                "msg:2:traceId": "t2",
            },
        )
        body = (await waiting).json()
        assert body["last"] == {"seq": 2, "status": "queued"}
        assert body["nextSeq"] == 3


@pytest.mark.case(66)
async def test_client_disconnect_during_wait_stops_waiting(admin, redis_url) -> None:
    async with ServerHarness(base_env(redis_url, YRIS_RECALL_POLL_WAIT_S="5")) as s:
        chat = new_chat_id()
        await admin.seed_chat(s.uid, chat, chat_fields(seqs=[running(now_ms() + 30_000)]))
        _, writer = await asyncio.open_connection("127.0.0.1", int(s.base_url.rsplit(":", 1)[1]))
        token = s.headers()["Authorization"]
        request = f"GET /v1/episode-recall/chats/{chat} HTTP/1.1\r\nHost: t\r\nAuthorization: {token}\r\n\r\n"
        writer.write(request.encode())
        await writer.drain()
        await asyncio.sleep(0.3)
        assert s.services.waiter_slots.in_use == 1
        writer.close()
        await writer.wait_closed()
        for _ in range(50):
            if s.services.waiter_slots.in_use == 0:
                break
            await asyncio.sleep(0.02)
        assert s.services.waiter_slots.in_use == 0


@pytest.mark.case(67)
async def test_redis_error_during_wait_is_503_and_slot_restored(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[running(now_ms() + 30_000)]))
        h.gw.inject("hget", Fault("before", conn_error))
        response = await h.get_chat(chat)
        assert_problem(response, 503, "recall-unavailable")
        assert response.headers["retry-after"] == "5"
        assert h.services.waiter_slots.in_use == 0


@pytest.mark.case(68)
async def test_chat_gone_after_ttl_is_404(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[succeeded()], turns=1, charged=1), ttl_s=1)
        assert (await h.get_chat(chat)).status_code == 200
        await asyncio.sleep(1.1)
        assert_problem(await h.get_chat(chat), 404, "recall-chat-not-found")


@pytest.mark.case(69)
async def test_failed_snapshot_has_error_code_without_result(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        failed = {"status": "failed", "textHash": "x", "traceId": "t", "error": "recall-upstream-failed"}
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[failed]))
        last = (await h.get_chat(chat)).json()["last"]
        assert last == {"seq": 1, "status": "failed", "error": {"code": "recall-upstream-failed"}}


@pytest.mark.case(70)
async def test_waiting_to_the_cap_reads_redis_a_bounded_number_of_times(admin, redis_url) -> None:
    async with Harness(
        base_env(redis_url, YRIS_RECALL_POLL_WAIT_S="1", YRIS_RECALL_POLL_INTERVAL_S="0.1")
    ) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[running(now_ms() + 30_000)]))
        await h.get_chat(chat)
        assert h.gw.calls["read_chat"] == 2  # HGETALL + quota_read 파이프라인, 진입·끝 각 1
        assert 8 <= h.gw.calls["hget"] <= 10  # 간격(0.1초)당 1
        assert h.gw.calls["expire"] == 0


@pytest.mark.case(82)
@pytest.mark.parametrize(
    "ending", ["final", "cap", "deadline", "error"], ids=["final", "cap", "deadline", "error"]
)
async def test_waiter_slot_restored_on_every_ending(admin, redis_url, ending) -> None:
    async with Harness(base_env(redis_url, YRIS_RECALL_POLL_WAIT_S="0.4")) as h:
        chat = new_chat_id()
        deadline = now_ms() + (300 if ending == "deadline" else 30_000)
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[running(deadline)]))
        if ending == "error":
            h.gw.inject("hget", Fault("before", conn_error))
        waiting = asyncio.create_task(h.get_chat(chat))
        await asyncio.sleep(0.1)
        assert h.services.waiter_slots.in_use == 1
        if ending == "final":
            await admin.client.hset(f"recall:chat:{h.uid}:{chat}", "msg:1:status", "failed")
        await waiting
        assert h.services.waiter_slots.in_use == 0
        gauges = [v for kind, name, v, _ in h.metrics.events if name == "yris.recall.poll.waiters"]
        assert gauges[-1] == 0


@pytest.mark.case(100)
async def test_entry_read_connection_error_is_503(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        h.gw.inject("read_chat", Fault("before", conn_error))
        response = await h.get_chat(new_chat_id())
        assert_problem(response, 503, "recall-unavailable")
        assert response.headers["retry-after"] == "5"


@pytest.mark.case(100)
async def test_reaper_expire_out_of_memory_is_503(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[running(now_ms() - 1)]))
        h.gw.inject("expire", Fault("before", oom_error))
        response = await h.get_chat(chat)
        assert_problem(response, 503, "recall-unavailable")
        assert h.services.waiter_slots.in_use == 0


@pytest.mark.case(100)
async def test_reaper_expire_under_real_oom_is_503(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[running(now_ms() - 1)]))
        await admin.client.config_set("maxmemory", "1")
        try:
            response = await h.get_chat(chat)
        finally:
            await admin.client.config_set("maxmemory", "0")
        assert_problem(response, 503, "recall-unavailable")
