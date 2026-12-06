"""회차 찾기 사건 — 질문 접수 · 답 확정. 케이스 36~42.

실 Redis 위의 앱 조립(엔진만 대역)이다.
"""

from __future__ import annotations

import json
import uuid
from typing import Any

import pytest
from app.episode_recall.engine_port import CorpusUnavailable

from tests.support.fakes import Fault, ScriptedEngine, Step, off_topic, related
from tests.support.harness import DEFAULT_TEXT, Harness, base_env, chat_fields, message, new_chat_id, now_ms
from tests.usage_event.support import named

pytestmark = pytest.mark.redis

V1 = str(uuid.uuid4())
ON = {"YRIS_USAGE_EVENTS_ENABLED": "true"}


def asks(logs: Any) -> list[dict[str, Any]]:
    return named(logs, "episode_finder.ask")


def answers(logs: Any) -> list[dict[str, Any]]:
    return named(logs, "episode_finder.answer")


def with_cookie(h: Harness, **extra: str) -> dict[str, str]:
    return h.headers() | {"cookie": f"yris_vid={V1}", **extra}


@pytest.mark.case(36)
async def test_first_post_is_one_ask_with_anime_turn_one_and_cookie(admin, redis_url, logs) -> None:
    async with Harness(base_env(redis_url, **ON)) as h:
        response = await h.post(new_chat_id(), message(), headers=with_cookie(h))
        await h.drain()
    [ask] = asks(logs)
    assert response.status_code == 202
    assert {k: ask[k] for k in ("anime_id", "turn", "logged_in", "visitor_id", "visitor_source")} == {
        "anime_id": 3,
        "turn": 1,
        "logged_in": True,
        "visitor_id": V1,
        "visitor_source": "cookie",
    }


@pytest.mark.case(37)
async def test_same_seq_resend_is_not_another_ask(admin, redis_url, logs) -> None:
    async with Harness(base_env(redis_url, **ON)) as h:
        chat = new_chat_id()
        for _ in range(2):
            await h.post(chat, message())
            await h.drain()
    assert (len(asks(logs)), len(answers(logs))) == (1, 1)


@pytest.mark.case(37)
async def test_turn_limit_and_unauthenticated_posts_leave_no_ask(admin, redis_url, logs) -> None:
    async with Harness(base_env(redis_url, **ON)) as h:
        chat = new_chat_id()
        done = {"status": "succeeded", "textHash": "x", "traceId": "t", "result": {"status": "exhausted"}}
        await admin.seed_chat(h.uid, chat, chat_fields(seqs=[done], turns=5, charged=1))
        limited = await h.post(chat, message(seq=2))
        anonymous = await h.post(new_chat_id(), message(), headers={})
        await h.drain()
    assert (limited.status_code, limited.json()["type"], anonymous.status_code) == (
        409,
        "recall-turn-limit",
        401,
    )
    assert (asks(logs), answers(logs)) == ([], [])


@pytest.mark.case(38)
@pytest.mark.parametrize(
    ("turns", "outcome", "expected"),
    [
        (0, related((1, 3), (2, 5)), "candidates"),
        (0, related(), "need_more"),
        (0, off_topic(), "off_topic"),
        (4, related(), "exhausted"),
    ],
    ids=["two-candidates", "turn-1-none", "off-topic", "turn-5-none"],
)
async def test_settled_answer_carries_the_result_status_and_turn(
    admin, redis_url, logs, turns: int, outcome: Any, expected: str
) -> None:
    engine = ScriptedEngine(default=Step(outcome=outcome))
    async with Harness(base_env(redis_url, **ON), engine=engine) as h:
        chat = new_chat_id()
        seq = 1
        if turns:
            prev = {"status": "succeeded", "textHash": "x", "traceId": "t", "result": {"status": "need_more"}}
            await admin.seed_chat(h.uid, chat, chat_fields(seqs=[prev], turns=turns, charged=1))
            seq = 2
        await h.post(chat, message(seq=seq))
        await h.drain()
    [ask], [answer] = asks(logs), answers(logs)
    assert (answer["outcome"], answer["turn"], ask["turn"]) == (expected, turns + 1, turns + 1)


@pytest.mark.case(39)
@pytest.mark.parametrize(
    ("step", "deadline_s", "expected"),
    [
        (Step(error=CorpusUnavailable()), "3", "unsupported"),
        (Step(error=RuntimeError("llm 500")), "3", "error"),
        (Step(hang=True), "0.5", "timed_out"),
    ],
    ids=["corpus-unavailable", "engine-exception", "deadline"],
)
async def test_failed_answer_outcomes(
    admin, redis_url, logs, step: Step, deadline_s: str, expected: str
) -> None:
    env = base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S=deadline_s, **ON)
    async with Harness(env, engine=ScriptedEngine(default=step)) as h:
        await h.post(new_chat_id(), message())
        await h.drain()
    assert [(a["outcome"], a["turn"]) for a in answers(logs)] == [(expected, 1)]


@pytest.mark.case(40)
async def test_start_rejected_after_the_reaper_has_no_answer(admin, redis_url, logs) -> None:
    async with Harness(base_env(redis_url, YRIS_RECALL_JOB_DEADLINE_S="30", **ON)) as h:
        h.gw.inject("start", Fault("slow", delay=0.3))
        chat = new_chat_id()
        await h.post(chat, message())
        await admin.client.hset(f"recall:chat:{h.uid}:{chat}", "msg:1:deadlineAt", str(now_ms() - 1))
        assert (await h.get_chat(chat)).json()["last"]["status"] == "timed_out"
        await h.drain()
    assert h.engine.calls == []
    assert (len(asks(logs)), answers(logs)) == (1, [])


@pytest.mark.case(41)
async def test_gpc_opt_out_empties_the_number_on_ask_and_answer(admin, redis_url, logs) -> None:
    async with Harness(base_env(redis_url, **ON)) as h:
        await h.post(new_chat_id(), message(), headers=with_cookie(h, **{"sec-gpc": "1"}))
        await h.drain()
    lines = asks(logs) + answers(logs)
    assert [(x["visitor_id"], x["visitor_source"]) for x in lines] == [(None, "opted_out")] * 2


@pytest.mark.case(42)
async def test_finder_lines_carry_no_utterance_candidates_chat_id_or_uid(admin, redis_url, logs) -> None:
    engine = ScriptedEngine(default=Step(outcome=related((7, 11), (8, 13))))
    async with Harness(base_env(redis_url, **ON), engine=engine) as h:
        chat = new_chat_id()
        await h.post(chat, message(), headers=with_cookie(h))
        await h.drain()
    lines = asks(logs) + answers(logs)
    raw = json.dumps(lines, ensure_ascii=False)
    assert len(lines) == 2
    assert [value for value in (DEFAULT_TEXT, chat, h.uid) if value in raw] == []
    assert {"utterances", "candidates", "season", "episode", "chat_id", "uid", "text"} & {
        key for line in lines for key in line
    } == set()
    assert not any(line.get(k) in (7, 8, 11, 13) for line in lines for k in line if k != "turn")
