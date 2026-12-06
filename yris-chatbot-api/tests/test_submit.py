"""접수 POST(SPEC §2.3, ARCH §5 동일 순번 규칙) — 케이스 15~36·81·98·99·102·108."""

from __future__ import annotations

import asyncio
import hashlib
import time

import pytest
from app.episode_recall.api.validation import MessageRequest

from tests.support.asserts import assert_problem, assert_snapshot_keys
from tests.support.fakes import Fault, ScriptedEngine, Step, conn_error, oom_error, related, timeout_error
from tests.support.harness import Harness, base_env, chat_fields, message, new_chat_id, now_ms
from tests.support.tokens import access_token, bearer, sign

pytestmark = pytest.mark.redis


def th(text: str) -> str:
    return hashlib.sha256(text.encode()).hexdigest()


def done_seq(text: str, *, result: dict | None = None) -> dict:
    return {
        "status": "succeeded",
        "textHash": th(text),
        "traceId": "old",
        "result": result or {"status": "need_more", "candidates": [], "canSubmit": True, "turn": 1},
    }


def gated() -> tuple[ScriptedEngine, asyncio.Event]:
    gate = asyncio.Event()
    return ScriptedEngine(default=Step(outcome=related((1, 2)), gate=gate)), gate


@pytest.mark.case(15)
async def test_first_send_of_new_chat_registers_queued_and_reserves(admin, redis_url) -> None:
    engine, gate = gated()
    async with Harness(base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="45"), engine=engine) as h:
        await admin.seed_quota(h.uid, used=2)
        chat = new_chat_id()
        response = await h.post(chat, message())
        assert response.status_code == 202
        body = response.json()
        assert_snapshot_keys(body)
        accepted = int((await admin.chat(h.uid, chat))["msg:1:acceptedAt"])
        assert body["last"] == {"seq": 1, "status": "queued"}
        assert body["pollAfterMs"] == 0
        assert body["nextSeq"] == 2
        assert body["deadlineAt"] == time.strftime(
            "%Y-%m-%dT%H:%M:%SZ", time.gmtime((accepted + 45_000) // 1000)
        )
        assert [m for m, _ in await admin.resv(h.uid)] == [chat]
        gate.set()
        await h.drain()


@pytest.mark.case(16)
async def test_missing_hash_and_seq_two_is_stale(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        assert_problem(await h.post(new_chat_id(), message(seq=2)), 409, "recall-state-stale")
        assert h.engine.calls == []


@pytest.mark.case(17)
async def test_resend_same_seq_while_running_returns_snapshot_without_new_work(admin, redis_url) -> None:
    engine, gate = gated()
    async with Harness(base_env(redis_url), engine=engine) as h:
        chat = new_chat_id()
        assert (await h.post(chat, message())).status_code == 202
        await asyncio.sleep(0.05)
        slots_before = h.services.job_slots.in_use
        again = await h.post(chat, message())
        assert again.status_code == 202
        assert again.json()["last"]["seq"] == 1
        assert again.json()["last"]["status"] in ("queued", "running")
        assert len(engine.calls) == 1
        assert len(h.services.runner.tasks.jobs) == 1
        assert len(await admin.resv(h.uid)) == 1
        assert h.services.job_slots.in_use == slots_before == 1
        assert h.metrics.count("yris.recall.accept", result="duplicate") == 1
        gate.set()
        await h.drain()


@pytest.mark.case(18)
async def test_resend_same_seq_after_success_returns_same_result_without_engine(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        first = (await h.get_chat(chat)).json()
        used = (await admin.quota(h.uid))["used"]
        again = await h.post(chat, message())
        assert again.status_code == 202
        assert again.json()["last"] == first["last"]
        assert len(h.engine.calls) == 1
        assert (await admin.quota(h.uid))["used"] == used == "1"


@pytest.mark.case(19)
async def test_same_seq_other_text_is_conflict_and_record_unchanged(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[done_seq("원래")], turns=1, charged=1))
        before = await admin.chat(h.uid, chat)
        assert_problem(await h.post(chat, message(text="바뀐 글")), 409, "recall-request-conflict")
        assert await admin.chat(h.uid, chat) == before


@pytest.mark.case(20)
@pytest.mark.parametrize(
    "payload",
    [message(text="  원래 \n"), message(text="원래", lang="en"), message(text="원래", anime_id=99)],
    ids=["whitespace", "lang", "anime"],
)
async def test_same_seq_compares_only_stripped_text(admin, redis_url, payload) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[done_seq("원래")], turns=1, charged=1))
        response = await h.post(chat, payload)
        assert response.status_code == 202
        assert h.metrics.count("yris.recall.accept", result="duplicate") == 1


@pytest.mark.case(21)
async def test_resend_after_deadline_expires_then_returns_timed_out(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        running = {
            "status": "running",
            "textHash": th("원래"),
            "deadlineAt": now_ms() - 10,
            "traceId": "gone",
        }
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[running]))
        await admin.seed_resv(h.uid, {chat: now_ms() + 30_000})
        response = await h.post(chat, message(text="원래"))
        assert response.status_code == 202
        body = response.json()
        assert body["last"] == {"seq": 1, "status": "timed_out", "error": {"code": "recall-timeout"}}
        assert body["deadlineAt"] is None
        assert h.services.job_slots.in_use == 0
        assert await admin.resv(h.uid) == []
        assert h.metrics.count("yris.recall.job.final", status="timed_out", by="reaper") == 1


@pytest.mark.case(22)
async def test_next_seq_while_previous_running_is_in_progress(admin, redis_url) -> None:
    engine, gate = gated()
    async with Harness(base_env(redis_url), engine=engine) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await asyncio.sleep(0.05)
        assert_problem(await h.post(chat, message(seq=2, text="둘째")), 409, "recall-in-progress")
        gate.set()
        await h.drain()


@pytest.mark.case(23)
async def test_skipping_a_seq_is_stale(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[done_seq("하나")], turns=1, charged=1))
        assert_problem(await h.post(chat, message(seq=3)), 409, "recall-state-stale")


@pytest.mark.case(24)
@pytest.mark.parametrize(
    "payload", [message(seq=2, anime_id=4), message(seq=2, lang="en")], ids=["other-anime", "other-lang"]
)
async def test_new_seq_with_other_anime_or_lang_is_state_invalid(admin, redis_url, payload) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[done_seq("하나")], turns=1, charged=1))
        assert_problem(await h.post(chat, payload), 400, "recall-state-invalid")


@pytest.mark.case(28)
async def test_expired_reservations_are_cleared_then_registered(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        await admin.seed_quota(h.uid, used=3)
        await admin.seed_resv(h.uid, {"a": now_ms() - 5, "b": now_ms() - 1})
        chat = new_chat_id()
        assert (await h.post(chat, message())).status_code == 202
        assert [m for m, _ in await admin.resv(h.uid)] == [chat]
        await h.drain()


@pytest.mark.case(30)
async def test_uncharged_chat_after_first_failure_reserves_again(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        failed = {
            "status": "failed",
            "textHash": th("하나"),
            "traceId": "old",
            "error": "recall-upstream-failed",
        }
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[failed], turns=0, charged=0))
        h.engine.default = Step(outcome=related((1, 1)), gate=asyncio.Event())
        assert (await h.post(chat, message(seq=2, text="하나"))).status_code == 202
        assert [m for m, _ in await admin.resv(h.uid)] == [chat]
        for task in list(h.services.runner.tasks.jobs):
            task.cancel()


@pytest.mark.case(31)
async def test_ninth_concurrent_job_is_busy_without_redis(admin, redis_url) -> None:
    engine, gate = gated()
    async with Harness(base_env(redis_url), engine=engine) as h:
        for _ in range(8):  # 계정당 대화 한도에 걸리지 않게 계정을 나눈다
            assert (await h.post(new_chat_id(), message(), token=access_token())).status_code == 202
        calls_before = sum(h.gw.calls.values())
        response = await h.post(new_chat_id(), message(), token=access_token())
        assert_problem(response, 429, "recall-busy")
        assert response.headers["retry-after"] == "2"
        assert sum(h.gw.calls.values()) == calls_before
        assert h.services.job_slots.in_use == 8
        gate.set()
        await h.drain()
        assert h.services.job_slots.in_use == 0


@pytest.mark.case(32)
async def test_same_post_on_two_instances_registers_once(admin, redis_url) -> None:
    engine_a, gate_a = gated()
    engine_b, gate_b = gated()
    async with (
        Harness(base_env(redis_url), engine=engine_a) as a,
        Harness(base_env(redis_url), engine=engine_b) as b,
    ):
        b.uid, b.token = a.uid, a.token
        chat = new_chat_id()
        ra, rb = await asyncio.gather(a.post(chat, message()), b.post(chat, message()))
        assert (ra.status_code, rb.status_code) == (202, 202)
        await asyncio.sleep(0.05)
        assert len(engine_a.calls) + len(engine_b.calls) == 1
        assert (
            a.metrics.count("yris.recall.accept", result="registered")
            + b.metrics.count("yris.recall.accept", result="registered")
            == 1
        )
        assert a.services.job_slots.in_use + b.services.job_slots.in_use == 1
        gate_a.set()
        gate_b.set()
        await a.drain()
        await b.drain()
        assert (await admin.quota(a.uid))["used"] == "1"


@pytest.mark.case(34)
async def test_redis_connection_refused_returns_503_and_returns_slot() -> None:
    async with Harness(base_env(None)) as h:
        post = await h.post(new_chat_id(), message())
        quota = await h.quota()
        assert_problem(post, 503, "recall-unavailable")
        assert_problem(quota, 503, "recall-unavailable")
        assert post.headers["retry-after"] == quota.headers["retry-after"] == "5"
        assert h.services.job_slots.in_use == 0
        assert h.metrics.count("yris.recall.accept", result="unavailable") == 1


@pytest.mark.case(34)
async def test_redis_out_of_memory_on_post_returns_503(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        await admin.client.config_set("maxmemory", "1")
        try:
            response = await h.post(new_chat_id(), message())
        finally:
            await admin.client.config_set("maxmemory", "0")
        assert_problem(response, 503, "recall-unavailable")
        assert response.headers["retry-after"] == "5"
        assert h.services.job_slots.in_use == 0
        assert h.engine.calls == []


@pytest.mark.case(34)
async def test_redis_out_of_memory_on_quota_read_returns_503(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        h.gw.inject("quota_read", Fault("before", oom_error))
        assert_problem(await h.quota(), 503, "recall-unavailable")


@pytest.mark.case(35)
async def test_cancelled_request_after_accept_still_runs_job_to_final(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        h.gw.inject("accept", Fault("slow", delay=0.2))
        chat = new_chat_id()
        msg = MessageRequest(seq=1, anime_id=3, lang="ko", text="장면")
        request = asyncio.create_task(h.services.intake.submit(h.uid, chat, msg))
        await asyncio.sleep(0.05)
        request.cancel()
        with pytest.raises(asyncio.CancelledError):
            await request
        await asyncio.sleep(0.3)
        await h.drain()
        assert (await admin.chat(h.uid, chat))["msg:1:status"] == "succeeded"
        assert h.services.job_slots.in_use == 0


@pytest.mark.case(36)
@pytest.mark.parametrize(
    ("payload", "status"),
    [(message(seq=2, text="새 글"), 202), (message(seq=1, text="하나"), 202), (message(seq=3), 409)],
    ids=["new-seq", "same-seq", "rejected"],
)
async def test_every_accept_resets_chat_ttl(admin, redis_url, payload, status) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(
            h.uid, chat, chat_fields(seqs=[done_seq("하나")], turns=1, charged=1), ttl_s=100
        )
        assert (await h.post(chat, payload)).status_code == status
        assert await admin.client.ttl(f"recall:chat:{h.uid}:{chat}") > 86_390
        await h.drain()


@pytest.mark.case(81)
@pytest.mark.parametrize("scenario", ["conflict", "exception"], ids=["409", "exception"])
async def test_job_slot_restored_after_non_registered_paths(admin, redis_url, scenario) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        if scenario == "conflict":
            await admin.seed_chat(h.uid, chat, chat_fields(seqs=[done_seq("하나")], turns=1, charged=1))
            expected = 409
        else:
            h.gw.inject("accept", Fault("before", lambda: RuntimeError("bug")))
            expected = 500
        before = h.services.job_slots.in_use
        response = await h.post(chat, message(text="다른"))
        assert response.status_code == expected
        assert h.services.job_slots.in_use == before == 0


@pytest.mark.case(98)
async def test_resend_of_older_seq_returns_current_snapshot_or_conflict(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(
            h.uid, chat, chat_fields(seqs=[done_seq("하나"), done_seq("둘")], turns=2, charged=1)
        )
        same = await h.post(chat, message(seq=1, text="하나"))
        assert same.status_code == 202
        assert same.json()["last"]["seq"] == 2
        assert_problem(await h.post(chat, message(seq=1, text="다른")), 409, "recall-request-conflict")


@pytest.mark.case(99)
async def test_other_account_post_to_same_chat_id_is_isolated(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[done_seq("A의 글")], turns=1, charged=1))
        before = await admin.chat(h.uid, chat)
        other = access_token()
        first = await h.post(chat, message(seq=1, text="B의 글"), token=other)
        assert first.status_code == 202
        assert first.json()["last"] == {"seq": 1, "status": "queued"}
        assert_problem(await h.post(chat, message(seq=2), token=access_token()), 409, "recall-state-stale")
        await h.drain()
        assert await admin.chat(h.uid, chat) == before


@pytest.mark.case(102)
async def test_accept_response_lost_but_applied_recovers_by_rereading(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        h.gw.inject("accept", Fault("lost", timeout_error))
        chat = new_chat_id()
        response = await h.post(chat, message())
        assert response.status_code == 202
        assert response.json()["last"]["seq"] == 1
        await h.drain()
        assert len(h.engine.calls) == 1
        assert (await admin.chat(h.uid, chat))["msg:1:status"] == "succeeded"


@pytest.mark.case(102)
async def test_accept_response_lost_and_reread_fails_is_503_then_reaped(admin, redis_url) -> None:
    async with Harness(base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="1")) as h:
        h.gw.inject("accept", Fault("lost", timeout_error))
        h.gw.inject("read_chat", Fault("before", conn_error))
        chat = new_chat_id()
        response = await h.post(chat, message())
        assert_problem(response, 503, "recall-unavailable")
        assert h.services.job_slots.in_use == 0
        assert h.engine.calls == []
        await asyncio.sleep(1.1)
        later = await h.get_chat(chat)
        assert later.json()["last"]["status"] == "timed_out"
        assert (await admin.client.hget(f"recall:quota:{h.uid}", "used")) is None


@pytest.mark.case(108)
async def test_after_relogin_same_account_recovers_same_chat(admin, redis_url) -> None:
    async with Harness(base_env(redis_url)) as h:
        chat = new_chat_id()
        await h.post(chat, message())
        await h.drain()
        expired = sign({"sub": h.uid, "exp": int(time.time()) - 1})
        assert_problem(await h.get_chat(chat, headers=bearer(expired)), 401, "unauthenticated")
        fresh = access_token(h.uid)
        snapshot = await h.get_chat(chat, token=fresh)
        assert snapshot.status_code == 200
        assert snapshot.json()["last"]["status"] == "succeeded"
        again = await h.post(chat, message(), token=fresh)
        assert again.status_code == 202
        assert again.json()["last"] == snapshot.json()["last"]
        assert len(h.engine.calls) == 1
        assert (await admin.quota(h.uid))["used"] == "1"
