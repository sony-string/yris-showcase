"""턴 실행 · 대기열 · 생존 키 · 죽은 턴 · 요약 · 종료(SPEC-FDH-12-chatbot-api §2 · §8).

케이스 36~43 · 47~52 · 56~62.
"""

from __future__ import annotations

import asyncio
import json
import uuid
from typing import Any

import psycopg
import pytest
from app.guide_chat import stream as stream_module
from app.guide_chat import turn_runner as runner_module
from app.guide_chat.api import intake as intake_module
from app.guide_chat.conversation import Conversations, TurnRef
from app.guide_chat.ports import (
    AlwaysAdmitQuota,
    EngineError,
    HistoryTurn,
    NotReadyEngine,
    Tokens,
)
from app.guide_chat.stream import EventBuffer
from app.guide_chat.turn_runner import BUSY_PAYLOAD, ERROR_PAYLOAD

from tests.guide_chat.conftest import PG_DSN
from tests.guide_chat.support import ANIME, FINAL, SENTENCES, FakeEngine, Harness, events, member, message

pytestmark = [pytest.mark.pg, pytest.mark.redis]

ANSWER = "".join(SENTENCES)
USAGE = {"remainingRatio": 1.0, "resetAt": None, "answerBasis": {"season": 1, "episode": 12}}
TOKEN_COLUMNS = (
    "prompt_tokens",
    "cached_tokens",
    "completion_tokens",
    "reasoning_tokens",
    "embedding_tokens",
)


def transient(**tokens: int) -> EngineError:
    return EngineError(
        transient=True, tokens=Tokens(**tokens), model="loop-model", embedding_model="embed-model"
    )


def alive_key(turn_id: int) -> str:
    return f"chatbot:turn:{turn_id}:alive"


def names(buffer: list[dict[str, Any]]) -> list[str]:
    return [event["event"] for event in buffer]


async def run_turn(h: Harness) -> tuple[dict[str, Any], list[dict[str, Any]]]:
    """새 대화로 질문 하나를 끝까지 돌리고 (턴 행, 버퍼)를 돌려준다."""
    ref = await h.accept_new_chat()
    await h.drain()
    return await h.turn(ref.turn_id), await h.buffer(ref.turn_id)


# ── 정상 ─────────────────────────────────────────────────────────


@pytest.mark.case(36)
async def test_turn_writes_deltas_evidence_usage_done_and_saves_the_row(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        turn, buffer = await run_turn(h)
    assert buffer == [
        {"event": "delta", "seq": 1, "text": SENTENCES[0]},
        {"event": "delta", "seq": 2, "text": SENTENCES[1]},
        {"event": "delta", "seq": 3, "text": SENTENCES[2]},
        {"event": "evidence", "seq": 4, "items": FINAL.evidence},
        {"event": "usage", "seq": 5, **USAGE},
        {"event": "done", "seq": 6, "result": "answered"},
    ]
    assert (turn["status"], turn["result"], turn["answer"]) == ("done", "answered", ANSWER)
    assert turn["evidence"] == FINAL.evidence
    assert [turn[c] for c in TOKEN_COLUMNS] == [100, 40, 20, 5, 7]
    assert (turn["model"], turn["embedding_model"], turn["prompt_version"]) == (
        "loop-model",
        "embed-model",
        "pv-1",
    )
    assert h.quota.charges == [(h.uid, turn["id"], 0)]


@pytest.mark.case(37)
async def test_turn_end_order_is_row_update_then_charge_then_terminal_events(pool, redis) -> None:
    seen: dict[str, Any] = {}
    async with Harness(pool, redis) as h:

        async def on_charge(turn_id: int) -> None:
            seen["status"] = (await h.turn(turn_id))["status"]
            seen["buffer"] = names(await h.buffer(turn_id))

        h.quota.on_charge = on_charge
        _, buffer = await run_turn(h)
    assert seen == {"status": "done", "buffer": ["delta", "delta", "delta"]}
    assert names(buffer)[3:] == ["evidence", "usage", "done"]


@pytest.mark.case(38)
async def test_client_leaving_after_start_does_not_stop_the_turn(pool, redis) -> None:
    gate = asyncio.Event()
    async with Harness(pool, redis, engine=FakeEngine([gate, *SENTENCES, FINAL])) as h:
        ref = await h.accept_new_chat()
        received: list[bytes] = []

        async def client() -> None:
            async for line in h.intake.stream(ref):
                received.append(line)

        connection = asyncio.create_task(client())
        await asyncio.sleep(0.05)
        connection.cancel()  # 연결이 끊기면 응답 쪽 읽기가 취소된다
        await asyncio.gather(connection, return_exceptions=True)
        gate.set()
        await h.drain()
        turn = await h.turn(ref.turn_id)
    assert len(received) == 1  # `start`만 받고 떠났다
    assert (turn["status"], turn["answer"]) == ("done", ANSWER)
    assert h.quota.charges == [(h.uid, ref.turn_id, 0)]


async def test_default_ports_admit_every_question_and_end_the_turn_as_aborted(pool, redis) -> None:
    async with Harness(pool, redis, engine=NotReadyEngine(), quota=AlwaysAdmitQuota()) as h:
        lines = events(await h.new_chat())
        turn = await h.turn(lines[0]["turnId"])
        loaded = (await h.load(lines[0]["conversationId"])).json()
    assert lines[1:] == [
        {"event": "usage", "seq": 1, **USAGE},
        {"event": "error", "seq": 2, **ERROR_PAYLOAD},
    ]
    assert (turn["status"], turn["result"], turn["answer"]) == ("aborted", "aborted", "")
    assert loaded["usage"] == {"remainingRatio": 1.0, "resetAt": None}


# ── 실패 ─────────────────────────────────────────────────────────


@pytest.mark.case(39)
async def test_transient_error_before_any_sentence_reruns_the_engine_once(pool, redis) -> None:
    engine = FakeEngine([transient(prompt=10, embedding=3)], [*SENTENCES, FINAL])
    async with Harness(pool, redis, engine=engine) as h:
        turn, buffer = await run_turn(h)
    assert len(engine.calls) == 2
    assert (turn["status"], turn["answer"]) == ("done", ANSWER)
    assert [turn[c] for c in TOKEN_COLUMNS] == [110, 40, 20, 5, 10]  # 실패한 실행의 토큰도 더한다
    assert [e["seq"] for e in buffer] == [1, 2, 3, 4, 5, 6]


@pytest.mark.case(40)
async def test_transient_errors_past_the_retry_limit_abort_with_empty_answer(pool, redis) -> None:
    engine = FakeEngine([transient(prompt=10)])
    async with Harness(pool, redis, engine=engine, retry_max=1) as h:
        turn, buffer = await run_turn(h)
    assert len(engine.calls) == 2
    assert (turn["status"], turn["result"], turn["answer"]) == ("aborted", "aborted", "")
    assert (turn["prompt_tokens"], turn["model"]) == (20, "loop-model")
    assert buffer == [
        {"event": "usage", "seq": 1, **USAGE},
        {"event": "error", "seq": 2, **ERROR_PAYLOAD},
    ]
    assert ERROR_PAYLOAD["type"] == "upstream-unavailable"
    assert h.quota.charges == [(h.uid, turn["id"], 0)]


@pytest.mark.case(40)
@pytest.mark.parametrize(
    ("script", "retry_max"),
    [
        ([transient()], 0),
        ([EngineError(transient=False)], 3),
        ([ValueError("QUESTION-BODY")], 3),
        ([], 3),
    ],
    ids=["retry-max-0", "not-transient", "unexpected-exception", "no-final"],
)
async def test_engine_failure_without_retry_runs_once_and_aborts(
    pool, redis, script: list[Any], retry_max: int
) -> None:
    engine = FakeEngine(script)
    async with Harness(pool, redis, engine=engine, retry_max=retry_max) as h:
        turn, buffer = await run_turn(h)
    assert len(engine.calls) == 1
    assert turn["status"] == "aborted"
    assert names(buffer) == ["usage", "error"]


@pytest.mark.case(41)
async def test_error_after_two_sentences_keeps_them_and_does_not_rerun(pool, redis) -> None:
    engine = FakeEngine(["하나. ", "둘.", transient(prompt=50, completion=8)])
    async with Harness(pool, redis, engine=engine, retry_max=3) as h:
        turn, buffer = await run_turn(h)
    assert len(engine.calls) == 1
    assert (turn["status"], turn["result"], turn["answer"]) == ("aborted", "aborted", "하나. 둘.")
    assert [turn[c] for c in TOKEN_COLUMNS] == [50, 0, 8, 0, 0]  # 받은 usage만큼
    assert h.quota.charges == [(h.uid, turn["id"], 0)]
    assert names(buffer) == ["delta", "delta", "usage", "error"]


@pytest.mark.case(42)
async def test_turn_over_the_time_limit_is_aborted_with_error(pool, redis) -> None:
    async with Harness(pool, redis, engine=FakeEngine(["하나. ", 30, FINAL]), time_limit_s=0.2) as h:
        turn, buffer = await run_turn(h)
    assert (turn["status"], turn["result"], turn["answer"]) == ("aborted", "aborted", "하나. ")
    assert names(buffer) == ["delta", "usage", "error"]


@pytest.mark.case(42)
async def test_time_spent_waiting_for_a_slot_does_not_count_against_the_time_limit(pool, redis) -> None:
    # 한 턴이 0.3초 — 뒤 턴은 접수 뒤 0.6초에 끝나지만 제한 시간(0.5초)은 자리를 얻은 뒤부터 센다
    engine = FakeEngine([0.3, FINAL])
    async with Harness(pool, redis, engine=engine, max_turns=1, max_queued=1, time_limit_s=0.5) as h:
        first = await h.accept_new_chat()
        waited = await h.accept_new_chat(uid=str(uuid.uuid4()))
        await h.drain()
        statuses = [(await h.turn(ref.turn_id))["status"] for ref in (first, waited)]
    assert statuses == ["done", "done"]


@pytest.mark.case(43)
async def test_buffer_write_failure_does_not_stop_the_turn(pool, redis, dead_redis) -> None:
    gate = asyncio.Event()
    async with Harness(pool, redis, engine=FakeEngine([gate, *SENTENCES, FINAL])) as h:
        ref = await h.accept_new_chat()
        h.runner._buffer._redis = dead_redis  # 접수 뒤 Redis가 죽는다
        gate.set()
        await h.drain()
        turn = await h.turn(ref.turn_id)
    assert (turn["status"], turn["result"], turn["answer"]) == ("done", "answered", ANSWER)
    assert h.quota.charges == [(h.uid, ref.turn_id, 0)]


async def test_charge_failure_leaves_turn_done_and_skips_usage_event(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        h.quota.charge_error = RuntimeError("redis down")
        turn, buffer = await run_turn(h)
    assert turn["status"] == "done"
    assert names(buffer) == ["delta", "delta", "delta", "evidence", "done"]


async def test_turn_row_update_failure_writes_error_and_leaves_row_streaming(pool, redis) -> None:
    gate = asyncio.Event()
    async with Harness(pool, redis, engine=FakeEngine([gate, *SENTENCES, FINAL])) as h:
        ref = await h.accept_new_chat()
        await asyncio.sleep(0.05)  # 엔진이 이력을 읽고 대기에 들어가게
        await pool.close()  # DB 장애
        gate.set()
        await h.drain()
        buffer = await h.buffer(ref.turn_id)
    with psycopg.connect(PG_DSN) as conn:
        status = conn.execute("SELECT status FROM turn WHERE id = %s", (ref.turn_id,)).fetchone()
    assert names(buffer) == ["delta", "delta", "delta", "error"]
    assert status == ("streaming",)
    assert h.quota.charges == []


# ── 죽은 턴 ──────────────────────────────────────────────────────


async def seed_streaming(
    h: Harness, redis: Any, sentences: tuple[str, ...] | None, *, alive: bool = False
) -> tuple[str, int]:
    """`streaming` 턴 — `alive`가 아니면 생존 키가 없는 죽은 턴. `sentences`가 None이면 버퍼도 만료된 것."""
    conversation_id = await h.seed_conversation()
    turn_id = await h.seed_turn(conversation_id, status="streaming", answer="")
    if sentences is not None:
        buffer = EventBuffer(redis)
        await buffer.open(turn_id, "running")
        for seq, text in enumerate(sentences, 1):
            await buffer.append(turn_id, seq, "delta", {"text": text})
    if not alive:
        await redis.delete(alive_key(turn_id))
    return conversation_id, turn_id


@pytest.mark.case(47)
async def test_new_question_cleans_up_the_accounts_dead_turn_first(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id, stale_id = await seed_streaming(h, redis, ("하나. ", "둘."))
        response = await h.send(conversation_id)
        stale = await h.turn(stale_id)
        buffer = await h.buffer(stale_id)
    assert (stale["status"], stale["result"], stale["answer"]) == ("aborted", "aborted", "하나. 둘.")
    assert buffer[-1] == {"event": "error", "seq": 3, **ERROR_PAYLOAD}
    assert response.status_code == 200
    assert events(response)[-1]["event"] == "done"
    assert [turn_id for _, turn_id, _ in h.quota.charges] == [
        events(response)[0]["turnId"]
    ]  # 죽은 턴은 차감 0


@pytest.mark.case(47)
async def test_dead_turn_with_expired_buffer_is_aborted_with_empty_answer(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id, stale_id = await seed_streaming(h, redis, None)
        response = await h.send(conversation_id)
        stale = await h.turn(stale_id)
    assert (stale["status"], stale["answer"]) == ("aborted", "")
    assert await redis.exists(f"chatbot:turn:{stale_id}") == 0  # 만료된 버퍼를 다시 만들지 않는다
    assert response.status_code == 200


@pytest.mark.case(48)
async def test_reconnect_cleans_up_the_dead_turn_and_streams_error(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id, stale_id = await seed_streaming(h, redis, ("하나. ", "둘."))
        response = await h.reconnect(conversation_id, stale_id)
        stale = await h.turn(stale_id)
    assert events(response)[1:] == [
        {"event": "delta", "seq": 2, "text": "하나. 둘."},
        {"event": "error", "seq": 3, **ERROR_PAYLOAD},
    ]
    assert (stale["status"], stale["answer"]) == ("aborted", "하나. 둘.")
    assert h.quota.charges == []


async def test_resend_of_a_dead_turns_request_id_cleans_it_up_too(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id, stale_id = await seed_streaming(h, redis, ("하나. ",))
        request_id = (await h.turn(stale_id))["request_id"]
        response = await h.send(conversation_id, message(requestId=str(request_id)))
        turns = await h.count("turn")
    assert [e["event"] for e in events(response)] == ["start", "delta", "error"]
    assert turns == 1


@pytest.mark.case(61)
async def test_streaming_turn_with_an_alive_key_is_left_alone(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id, turn_id = await seed_streaming(h, redis, ("하나. ",), alive=True)
        response = await h.send(conversation_id)
        turn = await h.turn(turn_id)
        await h.rows("UPDATE turn SET status = 'aborted'")
    assert (response.status_code, response.json()["type"]) == (409, "conversation-busy")
    assert turn["status"] == "streaming"


# ── 이력 · 롤링 요약 ─────────────────────────────────────────────


@pytest.mark.case(49)
async def test_eleventh_unsummarized_turn_folds_the_oldest_into_summary(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id = await h.seed_conversation()
        seeded = [
            await h.seed_turn(conversation_id, question=f"질문 {i}", answer=f"답 {i}") for i in range(10)
        ]
        start = events(await h.send(conversation_id))[0]
        await h.drain()
        conversation = (await h.rows("SELECT summary, summary_through_turn_id FROM conversation"))[0]
        turn = await h.turn(start["turnId"])
    assert len(h.engine.summaries) == 1
    request = h.engine.summaries[0]
    assert (request.anime_id, request.episode_cut, request.lang, request.summary) == (ANIME, 12, "ko", "")
    assert request.turns == (HistoryTurn("질문 0", "답 0"),)
    assert conversation == {"summary": "SUMMARY-BODY", "summary_through_turn_id": seeded[0]}
    assert [turn[c] for c in TOKEN_COLUMNS] == [130, 40, 29, 5, 7]  # 요약 토큰을 그 턴에 더한다
    assert h.quota.charges == [
        (h.uid, turn["id"], 0),
        (h.uid, turn["id"], 100),
    ]  # 차액만 — 첫 차감 총량을 넘긴다


@pytest.mark.case(49)
async def test_ten_unsummarized_turns_do_not_trigger_summary(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id = await h.seed_conversation()
        for _ in range(9):
            await h.seed_turn(conversation_id)
        await h.send(conversation_id)
        await h.drain()
    assert h.engine.summaries == []
    assert len(h.quota.charges) == 1


@pytest.mark.case(50)
async def test_failed_summary_changes_nothing_and_is_retried_on_the_next_turn(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        h.engine.summary = EngineError(transient=True)
        conversation_id = await h.seed_conversation()
        for _ in range(10):
            await h.seed_turn(conversation_id)
        await h.send(conversation_id)
        await h.drain()
        after_failure = (await h.rows("SELECT summary, summary_through_turn_id FROM conversation"))[0]
        await h.send(conversation_id)
        await h.drain()
    assert after_failure == {"summary": None, "summary_through_turn_id": None}
    assert [len(request.turns) for request in h.engine.summaries] == [1, 2]
    assert [already for _, _, already in h.quota.charges] == [0, 0]  # 실패한 요약은 차감하지 않는다


async def test_summary_that_lost_the_race_is_discarded_without_adding_tokens(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id = await h.seed_conversation()
        turn_id = await h.seed_turn(conversation_id)
        save = {"summary": "요약", "through": turn_id, "previous_through": None, "turn_id": turn_id}
        conversations = Conversations(pool)
        first = await conversations.save_summary(
            member(h.uid), conversation_id, tokens=Tokens(prompt=30), **save
        )
        second = await conversations.save_summary(
            member(h.uid), conversation_id, tokens=Tokens(prompt=30), **save
        )
        foreign = await conversations.save_summary(
            member(str(uuid.uuid4())), conversation_id, tokens=Tokens(), **save
        )
        turn = await h.turn(turn_id)
    assert (first, second, foreign) == (True, False, False)  # 포인터가 이미 옮겨졌으면 버린다
    assert turn["prompt_tokens"] == 30


@pytest.mark.case(51)
async def test_engine_history_is_summary_plus_last_ten_done_turns(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id = await h.seed_conversation()
        summarized = await h.seed_turn(conversation_id, question="요약에 들어간 질문")
        await h.rows(
            "UPDATE conversation SET summary = '지금까지의 요약', summary_through_turn_id = %s", summarized
        )
        for i in range(12):
            await h.seed_turn(conversation_id, question=f"질문 {i}", answer=f"답 {i}")
            if i in (3, 8):
                await h.seed_turn(
                    conversation_id, question=f"끊긴 질문 {i}", answer="부분 답", status="aborted"
                )
        await h.send(conversation_id)
    history = h.engine.calls[0].history
    assert history.summary == "지금까지의 요약"
    assert history.turns == tuple(HistoryTurn(f"질문 {i}", f"답 {i}") for i in range(2, 12))


# ── 종료 ─────────────────────────────────────────────────────────


@pytest.mark.case(52)
async def test_shutdown_refuses_new_questions_and_lets_the_running_turn_finish(pool, redis) -> None:
    gate = asyncio.Event()
    async with Harness(pool, redis, engine=FakeEngine([gate, *SENTENCES, FINAL])) as h:
        ref = await h.accept_new_chat()
        stopping = asyncio.create_task(h.runner.shutdown())
        await asyncio.sleep(0.05)
        refused = await h.new_chat(uid=str(uuid.uuid4()))
        still_running = not stopping.done()
        gate.set()
        await stopping
        turn = await h.turn(ref.turn_id)
    assert (refused.status_code, refused.json()["type"]) == (503, "server-busy")
    assert still_running
    assert (turn["status"], turn["answer"]) == ("done", ANSWER)
    assert h.quota.charges == [(h.uid, ref.turn_id, 0)]


@pytest.mark.case(52)
async def test_shutdown_ends_waiting_turns_at_once_with_server_busy(pool, redis) -> None:
    gate = asyncio.Event()
    engine = FakeEngine([gate, *SENTENCES, FINAL])
    async with Harness(pool, redis, engine=engine, max_turns=1, max_queued=1) as h:
        running = await h.accept_new_chat()
        queued = await h.accept_new_chat(uid=str(uuid.uuid4()))
        stopping = asyncio.create_task(h.runner.shutdown())
        await asyncio.sleep(0.1)
        waiting_turn = await h.turn(queued.turn_id)
        buffer = await h.buffer(queued.turn_id)
        gate.set()
        await stopping
        ran = await h.turn(running.turn_id)
    assert (waiting_turn["status"], waiting_turn["result"], waiting_turn["answer"]) == (
        "aborted",
        "aborted",
        "",
    )
    assert buffer == [{"event": "error", "seq": 1, **BUSY_PAYLOAD}]
    assert ran["status"] == "done"
    assert len(engine.calls) == 1  # 기다리던 턴은 엔진을 돌리지 않았다
    assert h.quota.charges == [(h.uid, running.turn_id, 0)]


@pytest.mark.case(52)
async def test_shutdown_past_the_grace_aborts_the_running_turn_and_keeps_its_partial_answer(
    pool, redis
) -> None:
    gate = asyncio.Event()  # 끝내 열리지 않는다 — 턴 제한 시간(5초)은 한참 남았다
    engine = FakeEngine(["하나. ", gate, FINAL])
    async with Harness(pool, redis, engine=engine, shutdown_grace_s=0.1) as h:
        ref = await h.accept_new_chat()
        await asyncio.sleep(0.05)
        await asyncio.wait_for(h.runner.shutdown(), 3)
        turn = await h.turn(ref.turn_id)
        buffer = await h.buffer(ref.turn_id)
    assert (turn["status"], turn["result"], turn["answer"]) == ("aborted", "aborted", "하나. ")
    assert names(buffer) == ["delta", "usage", "error"]
    assert h.quota.charges == [(h.uid, ref.turn_id, 0)]


@pytest.mark.case(52)
async def test_shutdown_waits_no_longer_than_the_turn_time_limit(pool, redis) -> None:
    gate = asyncio.Event()  # 끝내 열리지 않는다
    async with Harness(pool, redis, engine=FakeEngine([gate, FINAL]), time_limit_s=0.2) as h:
        ref = await h.accept_new_chat()
        await asyncio.wait_for(h.runner.shutdown(), 2)
        turn = await h.turn(ref.turn_id)
    assert turn["status"] in ("aborted", "streaming")


# ── 대기열(LD-24) ────────────────────────────────────────────────


@pytest.mark.case(56)
async def test_turn_without_a_free_slot_waits_in_arrival_order_and_streams_queued_progress(
    pool, redis
) -> None:
    gate = asyncio.Event()
    engine = FakeEngine([gate, *SENTENCES, FINAL])
    second_uid, third_uid = str(uuid.uuid4()), str(uuid.uuid4())
    async with Harness(pool, redis, engine=engine, max_turns=1, max_queued=2) as h:
        first = await h.accept_new_chat(message("질문 하나"))
        waiting = asyncio.create_task(
            h.new_chat(message("질문 둘"), uid=second_uid)
        )  # 스트림을 끝까지 읽는다
        await asyncio.sleep(0.1)
        await h.accept_new_chat(message("질문 셋"), uid=third_uid)
        second_id = (await h.rows("SELECT id FROM turn WHERE user_uid = %s", second_uid))[0]["id"]
        states = (await redis.get(alive_key(first.turn_id)), await redis.get(alive_key(second_id)))
        started_while_waiting = len(engine.calls)
        gate.set()
        lines = events(await waiting)
        await h.drain()
        second = await h.turn(second_id)
    assert states == ("running", "queued")
    assert started_while_waiting == 1
    assert lines[1] == {"event": "progress", "state": "queued"}  # `start` 바로 뒤 · `seq` 없음
    assert lines[-1]["event"] == "done"
    assert second["status"] == "done"
    assert [call.question for call in engine.calls] == ["질문 하나", "질문 둘", "질문 셋"]


@pytest.mark.case(57)
async def test_turn_that_waits_past_the_limit_is_aborted_without_running_or_charging(pool, redis) -> None:
    gate = asyncio.Event()
    engine = FakeEngine([gate, FINAL])
    other = str(uuid.uuid4())
    async with Harness(pool, redis, engine=engine, max_turns=1, max_queued=1, queue_wait_s=0.1) as h:
        await h.accept_new_chat()
        lines = events(await h.new_chat(uid=other))
        turn = (await h.rows("SELECT * FROM turn WHERE user_uid = %s", other))[0]
        buffer = await h.buffer(turn["id"])
        started, charges = len(engine.calls), list(h.quota.charges)
        alive = await redis.exists(alive_key(turn["id"]))
        gate.set()
    assert [line["event"] for line in lines] == ["start", "progress", "error"]
    assert lines[-1] == {"event": "error", "seq": 1, **BUSY_PAYLOAD}
    assert BUSY_PAYLOAD["type"] == "server-busy"
    assert (turn["status"], turn["result"], turn["answer"]) == ("aborted", "aborted", "")
    assert buffer == [{"event": "error", "seq": 1, **BUSY_PAYLOAD}]
    assert (started, charges, alive) == (1, [], 0)


async def test_slot_freed_by_a_turn_that_gave_up_waiting_goes_to_the_next_one(pool, redis) -> None:
    gate = asyncio.Event()
    engine = FakeEngine([gate, FINAL])
    async with Harness(pool, redis, engine=engine, max_turns=1, max_queued=1, queue_wait_s=0.1) as h:
        await h.accept_new_chat()
        gave_up = await h.accept_new_chat(uid=str(uuid.uuid4()))
        await asyncio.sleep(0.2)  # 대기 시간 상한을 넘겨 포기
        later = await h.accept_new_chat(uid=str(uuid.uuid4()))  # 대기 자리가 다시 비었다
        gate.set()
        await h.drain()
        statuses = [(await h.turn(ref.turn_id))["status"] for ref in (gave_up, later)]
    assert statuses == ["aborted", "done"]


# ── 진행 신호 · 생존 키(LD-11 · LD-23) ───────────────────────────


@pytest.mark.case(58)
async def test_stream_sends_progress_without_seq_while_no_event_comes(pool, redis, monkeypatch) -> None:
    monkeypatch.setattr(intake_module, "PROGRESS_EVERY_S", 0.05)
    monkeypatch.setattr(stream_module, "STREAM_BLOCK_MS", 20)
    async with Harness(pool, redis, engine=FakeEngine([0.3, *SENTENCES, FINAL])) as h:
        lines = events(await h.new_chat())
        buffer = await h.buffer(lines[0]["turnId"])
    progress = [line for line in lines if line["event"] == "progress"]
    assert progress
    assert all(line == {"event": "progress", "state": "running"} for line in progress)
    assert lines[1]["event"] == "progress"  # 첫 문장이 오기 전
    assert "progress" not in names(buffer)  # 버퍼에는 쓰지 않는다
    assert [line["event"] for line in lines if line["event"] != "progress"] == [
        "start",
        "delta",
        "delta",
        "delta",
        "evidence",
        "usage",
        "done",
    ]


@pytest.mark.case(59)
async def test_alive_key_is_renewed_while_the_turn_runs_and_dropped_when_it_ends(
    pool, redis, monkeypatch
) -> None:
    monkeypatch.setattr(runner_module, "ALIVE_BEAT_S", 0.05)
    gate = asyncio.Event()
    async with Harness(pool, redis, engine=FakeEngine([gate, *SENTENCES, FINAL])) as h:
        ref = await h.accept_new_chat()
        alive, buffer_key = alive_key(ref.turn_id), f"chatbot:turn:{ref.turn_id}"
        at_intake = await redis.get(alive)
        await redis.expire(alive, 5)
        await redis.expire(buffer_key, 100)
        await asyncio.sleep(0.2)
        renewed = (await redis.get(alive), await redis.ttl(alive), await redis.ttl(buffer_key))
        gate.set()
        await h.drain()
        ended = (await redis.exists(alive), await redis.ttl(buffer_key))
    assert at_intake == "running"  # 자리가 비어 있어 바로 실행된다
    assert (renewed[0], 20 < renewed[1] <= 30, 590 < renewed[2] <= 600) == ("running", True, True)
    assert (ended[0], 50 < ended[1] <= 60) == (0, True)


@pytest.mark.case(60)
async def test_stream_aborts_the_turn_when_its_alive_key_disappears(pool, redis, monkeypatch) -> None:
    monkeypatch.setattr(intake_module, "PROGRESS_EVERY_S", 0.05)
    monkeypatch.setattr(stream_module, "STREAM_BLOCK_MS", 20)
    async with Harness(pool, redis) as h:
        conversation_id, turn_id = await seed_streaming(h, redis, ("하나. ",), alive=True)
        got: list[dict[str, Any]] = []
        async for line in h.intake.stream(TurnRef(conversation_id, turn_id)):
            got.append(json.loads(line))
            if got[-1]["event"] == "progress":
                await redis.delete(alive_key(turn_id))  # 그 턴을 돌리던 서버가 죽었다
        turn = await h.turn(turn_id)
    assert [event["event"] for event in got] == ["start", "delta", "progress", "error"]
    assert got[-1] == {"event": "error", "seq": 2, **ERROR_PAYLOAD}
    assert (turn["status"], turn["result"], turn["answer"]) == ("aborted", "aborted", "하나. ")
    assert h.quota.charges == []


async def test_stream_closes_when_the_alive_key_stays_gone_and_no_terminal_event_comes(
    pool, redis, monkeypatch
) -> None:
    monkeypatch.setattr(intake_module, "PROGRESS_EVERY_S", 0.05)
    monkeypatch.setattr(stream_module, "STREAM_BLOCK_MS", 20)
    async with Harness(pool, redis) as h:
        # 끝난 턴인데 버퍼 쓰기가 중간에 실패해 종료 이벤트가 없다
        conversation_id = await h.seed_conversation()
        turn_id = await h.seed_turn(conversation_id, status="done", answer="하나. 둘.")
        buffer = EventBuffer(redis)
        await buffer.open(turn_id, "running")
        await buffer.append(turn_id, 1, "delta", {"text": "하나. "})
        await redis.delete(alive_key(turn_id))
        lines = [json.loads(line) async for line in h.intake.stream(TurnRef(conversation_id, turn_id))]
        turn = await h.turn(turn_id)
    assert [line["event"] for line in lines] == ["start", "delta"]
    assert (turn["status"], turn["answer"]) == ("done", "하나. 둘.")  # 끝난 턴은 건드리지 않는다


@pytest.mark.case(62)
async def test_intake_is_refused_when_the_alive_key_cannot_be_written(pool, dead_redis) -> None:
    async with Harness(pool, dead_redis) as h:
        response = await h.new_chat()
        counts = (await h.count("conversation"), await h.count("turn"))
        again = await h.new_chat()  # 자리를 돌려줬다 — 또 받는다(또 실패하지만 503 `server-busy`가 아니다)
    assert (response.status_code, response.json()["type"]) == (503, "quota-unavailable")
    assert counts == (0, 0)
    assert again.json()["type"] == "quota-unavailable"
    assert h.engine.calls == []
