"""대화 목록 · 로딩 · 질문 접수 · 인가(SPEC-FDH-12-chatbot-api §2) — 케이스 5~7 · 14~30 · 33~35 · 55.

실 PostgreSQL · Redis 위에서 HTTP로 친다. 엔진 · 쿼터 · core-api만 대역이다.
"""

from __future__ import annotations

import asyncio
import re
import uuid
from datetime import UTC, datetime
from typing import Any

import pytest
from app.guide_chat.conversation import Conversations
from app.guide_chat.ports import HistoryTurn, Usage

from tests.guide_chat.support import (
    ANIME,
    FINAL,
    QUESTION,
    SENTENCES,
    FakeEngine,
    Harness,
    events,
    member,
    message,
)

pytestmark = [pytest.mark.pg, pytest.mark.redis]

ISO_Z = re.compile(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z")
RESET_AT = datetime(2026, 9, 11, 3, 12, tzinfo=UTC)


def problem(response: Any) -> tuple[int, str]:
    assert response.headers["content-type"] == "application/problem+json"
    body = response.json()
    assert set(body) >= {"type", "title", "status", "detail", "instance"}
    assert body["instance"] == response.request.url.path
    return response.status_code, body["type"]


# ── 인가 · 격리 ──────────────────────────────────────────────────


@pytest.mark.case(5)
async def test_load_other_accounts_conversation_is_same_404_as_missing_id(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        owner = str(uuid.uuid4())
        theirs = await h.seed_conversation(uid=owner)
        await h.seed_turn(theirs, uid=owner)
        foreign = await h.load(theirs)
        missing = await h.load(str(uuid.uuid4()))
        owned = await h.load(theirs, uid=owner)
    assert problem(foreign) == problem(missing) == (404, "conversation-not-found")
    assert foreign.json() | {"instance": ""} == missing.json() | {"instance": ""}
    assert owned.status_code == 200


@pytest.mark.case(6)
async def test_send_and_reconnect_to_other_accounts_conversation_is_404_without_side_effects(
    pool, redis
) -> None:
    async with Harness(pool, redis) as h:
        owner = str(uuid.uuid4())
        theirs = await h.seed_conversation(uid=owner)
        turn_id = await h.seed_turn(theirs, uid=owner)
        sent = await h.send(theirs)
        reconnected = await h.reconnect(theirs, turn_id)
        turns = await h.count("turn")
    assert problem(sent) == problem(reconnected) == (404, "conversation-not-found")
    assert turns == 1
    assert h.engine.calls == []
    assert h.quota.admits == []


@pytest.mark.case(7)
async def test_engine_history_holds_only_that_conversations_turns(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        other = str(uuid.uuid4())
        mine = events(await h.new_chat(message("내 첫 질문")))[0]["conversationId"]
        await h.new_chat(message("남의 질문"), uid=other)
        await h.new_chat(message("내 다른 대화의 질문"))
        await h.send(mine, message("내 둘째 질문"))
    assert h.engine.calls[-1].history.turns == (HistoryTurn("내 첫 질문", "".join(SENTENCES)),)
    assert h.engine.calls[-1].history.summary == ""


# ── 실효 기준 ────────────────────────────────────────────────────


@pytest.mark.case(14)
async def test_first_turn_stores_basis_n_and_passes_it_to_engine(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        start = events(await h.new_chat(message(season=1, episode=12)))[0]
        turn = await h.turn(start["turnId"])
    assert turn["episode_cut_answer"] == 12
    assert (h.engine.calls[0].anime_id, h.engine.calls[0].episode_cut) == (ANIME, 12)
    assert (h.engine.calls[0].lang, h.engine.calls[0].question) == ("ko", QUESTION)


@pytest.mark.case(15)
async def test_lower_basis_does_not_lower_the_conversations_cut(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id = events(await h.new_chat(message(season=1, episode=12)))[0]["conversationId"]
        second = events(await h.send(conversation_id, message(season=1, episode=3)))
        turn = await h.turn(second[0]["turnId"])
        loaded = (await h.load(conversation_id)).json()
    usage = next(e for e in second if e["event"] == "usage")
    assert turn["episode_cut_answer"] == 12
    assert h.engine.calls[1].episode_cut == 12
    assert usage["answerBasis"] == {"season": 1, "episode": 12}
    assert loaded["conversation"]["answerBasis"] == {"season": 1, "episode": 12}


@pytest.mark.case(16)
async def test_higher_basis_raises_the_cut_and_usage_reports_it(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id = events(await h.new_chat(message(season=1, episode=12)))[0]["conversationId"]
        second = events(await h.send(conversation_id, message(season=2, episode=3)))
        turn = await h.turn(second[0]["turnId"])
    usage = next(e for e in second if e["event"] == "usage")
    assert turn["episode_cut_answer"] == 15
    assert h.engine.calls[1].episode_cut == 15
    assert usage["answerBasis"] == {"season": 2, "episode": 3}


@pytest.mark.case(17)
@pytest.mark.parametrize("kind", ["view", "progress", "manual"], ids=["view", "progress", "manual"])
async def test_basis_kind_is_stored_as_episode_cut_basis(pool, redis, kind: str) -> None:
    async with Harness(pool, redis) as h:
        start = events(await h.new_chat(message(kind=kind)))[0]
        turn = await h.turn(start["turnId"])
    assert turn["episode_cut_basis"] == kind


# ── 목록 ─────────────────────────────────────────────────────────


@pytest.mark.case(18)
async def test_list_returns_recent_first_and_pages_by_conversation_cursor(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        oldest = await h.seed_conversation(title="셋째", age_s=30)
        middle = await h.seed_conversation(title="둘째", age_s=20)
        newest = await h.seed_conversation(title="첫째", age_s=10)
        await h.seed_turn(newest, cut=15)
        first = (await h.list(limit=2)).json()
        second = (await h.list(limit=2, cursor=first["nextCursor"])).json()
    assert [c["conversationId"] for c in first["conversations"]] == [newest, middle]
    assert first["nextCursor"] == middle
    assert [c["conversationId"] for c in second["conversations"]] == [oldest]
    assert second["nextCursor"] is None
    assert set(first["conversations"][0]) == {
        "conversationId",
        "animeId",
        "title",
        "answerBasis",
        "lastTurnAt",
    }
    assert first["conversations"][0] | {"lastTurnAt": ""} == {
        "conversationId": newest,
        "animeId": ANIME,
        "title": "첫째",
        "answerBasis": {"season": 2, "episode": 3},
        "lastTurnAt": "",
    }
    assert ISO_Z.fullmatch(first["conversations"][0]["lastTurnAt"])
    assert first["conversations"][1]["answerBasis"] is None  # 턴이 없는 대화


@pytest.mark.case(18)
async def test_list_breaks_last_turn_at_ties_by_id_without_skipping(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        ids = {await h.seed_conversation() for _ in range(5)}
        await h.rows("UPDATE conversation SET last_turn_at = '2026-10-01T00:00:00Z'")
        seen: list[str] = []
        cursor = None
        for _ in range(3):
            page = (await h.list(limit=2, **({"cursor": cursor} if cursor else {}))).json()
            seen += [c["conversationId"] for c in page["conversations"]]
            cursor = page["nextCursor"]
    assert cursor is None
    assert seen == sorted(ids, reverse=True)


@pytest.mark.case(19)
async def test_list_excludes_other_anime_and_other_accounts(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        mine = await h.seed_conversation()
        await h.seed_conversation(anime_id=ANIME + 1)
        await h.seed_conversation(uid=str(uuid.uuid4()))
        listed = (await h.list()).json()
        blank_query = (await h.list(cursor="", limit="")).json()  # 빈 값은 없는 것으로 본다
    assert [c["conversationId"] for c in listed["conversations"]] == [mine]
    assert blank_query == listed


@pytest.mark.case(22)
async def test_list_cursor_from_other_anime_is_cursor_invalid(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        await h.seed_conversation()
        elsewhere = await h.seed_conversation(anime_id=ANIME + 1)
        responses = [await h.list(cursor=elsewhere), await h.list(cursor=str(uuid.uuid4()))]
    assert [problem(r) for r in responses] == [(422, "cursor-invalid")] * 2


# ── 로딩 ─────────────────────────────────────────────────────────


@pytest.mark.case(20, 21)
async def test_load_returns_latest_20_oldest_first_then_the_rest_by_cursor(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id = await h.seed_conversation()
        ids = [await h.seed_turn(conversation_id, question=f"질문 {i}") for i in range(25)]
        first = (await h.load(conversation_id)).json()
        second = (await h.load(conversation_id, cursor=first["nextCursor"])).json()
    assert [t["turnId"] for t in first["turns"]] == ids[5:]
    assert first["nextCursor"] == ids[5]
    assert [t["turnId"] for t in second["turns"]] == ids[:5]
    assert second["nextCursor"] is None


async def test_load_turn_and_conversation_shape(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        start = events(await h.new_chat())[0]
        loaded = (await h.load(start["conversationId"])).json()
    assert set(loaded) == {"conversation", "turns", "nextCursor", "usage"}
    assert loaded["conversation"] | {"lastTurnAt": ""} == {
        "conversationId": start["conversationId"],
        "animeId": ANIME,
        "title": QUESTION,
        "answerBasis": {"season": 1, "episode": 12},
        "lastTurnAt": "",
    }
    assert loaded["turns"][0] | {"createdAt": ""} == {
        "turnId": start["turnId"],
        "question": QUESTION,
        "answer": "".join(SENTENCES),
        "evidence": FINAL.evidence,
        "result": "answered",
        "status": "done",
        "answerBasis": {"season": 1, "episode": 12},
        "createdAt": "",
    }
    assert ISO_Z.fullmatch(loaded["turns"][0]["createdAt"])
    assert loaded["usage"] == {"remainingRatio": 1.0, "resetAt": None}


@pytest.mark.case(22)
async def test_load_cursor_from_other_conversation_is_cursor_invalid(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id = await h.seed_conversation()
        await h.seed_turn(conversation_id)
        elsewhere = await h.seed_turn(await h.seed_conversation())
        responses = [
            await h.load(conversation_id, cursor=elsewhere),
            await h.load(conversation_id, cursor=999_999),
        ]
    assert [problem(r) for r in responses] == [(422, "cursor-invalid")] * 2


@pytest.mark.case(23)
async def test_load_usage_comes_from_read_only_quota_snapshot(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        h.quota.usage = Usage(0.62, RESET_AT)
        conversation_id = await h.seed_conversation()
        loaded = (await h.load(conversation_id)).json()
    assert loaded["usage"] == {"remainingRatio": 0.62, "resetAt": "2026-09-11T03:12:00Z"}
    assert h.quota.snapshots == [h.uid]
    assert h.quota.admits == []


@pytest.mark.case(55)
async def test_load_reports_answer_basis_per_turn_and_max_for_conversation(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id = await h.seed_conversation()
        await h.seed_turn(conversation_id, cut=12)
        await h.seed_turn(conversation_id, cut=15)
        loaded = (await h.load(conversation_id)).json()
    assert [t["answerBasis"] for t in loaded["turns"]] == [
        {"season": 1, "episode": 12},
        {"season": 2, "episode": 3},
    ]
    assert loaded["conversation"]["answerBasis"] == {"season": 2, "episode": 3}


# ── 질문 접수 ────────────────────────────────────────────────────


@pytest.mark.case(24)
async def test_new_chat_creates_conversation_and_turn_and_streams_start_first(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        response = await h.new_chat(message("가" * 70))
        conversations = await h.rows("SELECT * FROM conversation")
        turns = await h.rows("SELECT * FROM turn")
    assert response.status_code == 200
    assert response.headers["content-type"] == "application/x-ndjson; charset=utf-8"
    assert (response.headers["cache-control"], response.headers["x-accel-buffering"]) == ("no-store", "no")
    assert (len(conversations), len(turns)) == (1, 1)
    assert events(response)[0] == {
        "event": "start",
        "conversationId": str(conversations[0]["id"]),
        "turnId": turns[0]["id"],
    }
    assert conversations[0]["title"] == "가" * 60
    assert (str(conversations[0]["user_uid"]), conversations[0]["anime_id"]) == (h.uid, ANIME)
    assert turns[0]["conversation_id"] == conversations[0]["id"]


@pytest.mark.case(24)
async def test_new_chat_turn_is_streaming_until_the_engine_finishes(pool, redis) -> None:
    gate = asyncio.Event()
    async with Harness(pool, redis, engine=FakeEngine([gate, *SENTENCES, FINAL])) as h:
        ref = await h.accept_new_chat()
        before = await h.turn(ref.turn_id)
        loaded = (await h.load(ref.conversation_id)).json()
        gate.set()
        await h.drain()
        after = await h.turn(ref.turn_id)
    assert (before["status"], before["result"], before["answer"]) == ("streaming", None, "")
    assert (loaded["turns"][-1]["status"], loaded["turns"][-1]["result"]) == ("streaming", None)
    assert after["status"] == "done"


def _unknown_episode(h: Harness) -> dict[str, Any]:
    return message(season=9, episode=9)


def _exhausted(h: Harness) -> dict[str, Any]:
    h.quota.exhausted_until = RESET_AT
    return message()


def _quota_down(h: Harness) -> dict[str, Any]:
    h.quota.unavailable = True
    return message()


def _closing(h: Harness) -> dict[str, Any]:
    h.runner.closing = True
    return message()


def _core_down(h: Harness) -> dict[str, Any]:
    h.core.status = 500
    return message()


def _no_anime(h: Harness) -> dict[str, Any]:
    h.core.animes.clear()
    return message()


@pytest.mark.case(9, 12, 13, 25, 34, 35)
@pytest.mark.parametrize(
    ("arrange", "expected"),
    [
        (_unknown_episode, (422, "episode-not-found")),
        (_exhausted, (429, "quota-exhausted")),
        (_quota_down, (503, "quota-unavailable")),
        (_closing, (503, "server-busy")),
        (_core_down, (503, "upstream-unavailable")),
        (_no_anime, (404, "anime-not-found")),
    ],
    ids=["episode", "quota-exhausted", "quota-unavailable", "server-busy", "core-api-down", "no-anime"],
)
async def test_new_chat_rejected_by_a_check_leaves_no_conversation_or_turn(
    pool, redis, arrange: Any, expected: tuple[int, str]
) -> None:
    async with Harness(pool, redis, max_turns=1) as h:
        response = await h.new_chat(arrange(h))
        counts = (await h.count("conversation"), await h.count("turn"))
    assert problem(response) == expected
    assert counts == (0, 0)
    assert h.engine.calls == []


@pytest.mark.case(34)
async def test_quota_exhausted_problem_carries_reset_at(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        h.quota.exhausted_until = RESET_AT
        conversation_id = await h.seed_conversation()
        response = await h.send(conversation_id)
        turns = await h.count("turn")
    assert problem(response) == (429, "quota-exhausted")
    assert response.json()["resetAt"] == "2026-09-11T03:12:00Z"
    assert turns == 0


@pytest.mark.case(35)
async def test_quota_unavailable_on_send_leaves_no_turn(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        h.quota.unavailable = True
        conversation_id = await h.seed_conversation()
        response = await h.send(conversation_id)
        turns = await h.count("turn")
    assert problem(response) == (503, "quota-unavailable")
    assert turns == 0


async def test_rejected_intake_gives_its_turn_slot_back(pool, redis) -> None:
    async with Harness(pool, redis, max_turns=1) as h:
        h.quota.exhausted_until = RESET_AT
        rejected = await h.new_chat()
        h.quota.exhausted_until = None
        accepted = await h.new_chat()
    assert (rejected.status_code, accepted.status_code) == (429, 200)


@pytest.mark.case(26)
async def test_send_adds_a_turn_and_moves_last_turn_at(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        conversation_id = await h.seed_conversation(age_s=60)
        before = (await h.rows("SELECT last_turn_at FROM conversation"))[0]["last_turn_at"]
        response = await h.send(conversation_id)
        after = (await h.rows("SELECT last_turn_at FROM conversation"))[0]["last_turn_at"]
        turns = await h.rows("SELECT conversation_id, status FROM turn")
    assert events(response)[0]["conversationId"] == conversation_id
    assert [(str(t["conversation_id"]), t["status"]) for t in turns] == [(conversation_id, "done")]
    assert after > before
    assert h.quota.admits == [h.uid]


# ── 멱등 · 동시성 ────────────────────────────────────────────────


@pytest.mark.case(27)
async def test_resend_with_same_request_id_replays_the_buffer_without_new_rows(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        body = message()
        first = events(await h.new_chat(body))
        second = events(await h.new_chat(body))
        elsewhere = events(await h.send(str(uuid.uuid4()), body | {"question": "다른 질문"}))
        counts = (await h.count("conversation"), await h.count("turn"))
    assert [e["event"] for e in first if e["event"] != "delta"] == ["start", "evidence", "usage", "done"]
    assert "".join(e["text"] for e in first if e["event"] == "delta") == "".join(SENTENCES)
    # 다시 받는 쪽은 밀린 문장을 한 이벤트로 받는다(`seq` = 마지막 문장)
    assert second == [first[0], {"event": "delta", "seq": 3, "text": "".join(SENTENCES)}, *first[-3:]]
    assert elsewhere[0] == first[0]  # 본문 · 경로를 비교하지 않는다 — 원래 턴의 id
    assert counts == (1, 1)
    assert len(h.engine.calls) == 1
    assert h.quota.admits == [h.uid]


@pytest.mark.case(27)
async def test_resend_while_the_turn_is_streaming_joins_its_stream(pool, redis) -> None:
    gate = asyncio.Event()
    engine = FakeEngine(["하나. ", "둘. ", gate, "셋.", FINAL])
    async with Harness(pool, redis, engine=engine) as h:
        body = message()
        ref = await h.accept_new_chat(body)
        await asyncio.sleep(0.05)  # 두 문장이 버퍼에 쌓이게
        resend = asyncio.create_task(h.new_chat(body))
        await asyncio.sleep(0.05)
        gate.set()
        lines = events(await resend)
        turns = await h.count("turn")
    assert lines[:3] == [
        {"event": "start", "conversationId": ref.conversation_id, "turnId": ref.turn_id},
        {"event": "delta", "seq": 2, "text": "하나. 둘. "},  # 밀린 문장은 한 이벤트로
        {"event": "delta", "seq": 3, "text": "셋."},
    ]
    assert [e["event"] for e in lines[3:]] == ["evidence", "usage", "done"]
    assert (turns, len(engine.calls)) == (1, 1)


@pytest.mark.case(28)
async def test_concurrent_resend_makes_one_turn_and_both_get_its_stream(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        body = message()
        first, second = await asyncio.gather(h.new_chat(body), h.new_chat(body))
        counts = (await h.count("conversation"), await h.count("turn"))
    assert (first.status_code, second.status_code) == (200, 200)
    assert events(first)[0] == events(second)[0]
    assert events(first)[-1]["event"] == events(second)[-1]["event"] == "done"
    assert counts == (1, 1)
    assert len(h.engine.calls) == 1


@pytest.mark.case(28)
async def test_insert_hitting_request_id_constraint_returns_the_existing_turn(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        opened: list[int] = []

        async def opener(turn_id: int) -> None:
            opened.append(turn_id)

        conversations = Conversations(pool)
        args = {"anime_id": ANIME, "question": "q", "lang": "ko", "cut": 3, "kind": "view"}
        request_id = str(uuid.uuid4())
        first = await conversations.add_turn(
            member(h.uid), conversation_id=None, request_id=request_id, before_commit=opener, **args
        )
        again = await conversations.add_turn(
            member(h.uid), conversation_id=None, request_id=request_id, before_commit=opener, **args
        )
        counts = (await h.count("conversation"), await h.count("turn"))
        await h.rows("UPDATE turn SET status = 'done'")
    assert again == (first[0], None)
    assert first[1] == 3
    assert opened == [first[0].turn_id]
    assert counts == (1, 1)


@pytest.mark.case(29)
async def test_second_question_while_a_turn_is_streaming_is_conversation_busy(pool, redis) -> None:
    gate = asyncio.Event()
    async with Harness(pool, redis, engine=FakeEngine([gate, FINAL])) as h:
        ref = await h.accept_new_chat()
        response = await h.send(ref.conversation_id)
        turns = await h.count("turn")
        gate.set()
        await h.drain()
        afterwards = await h.send(ref.conversation_id)
    assert problem(response) == (409, "conversation-busy")
    assert turns == 1
    assert afterwards.status_code == 200


@pytest.mark.case(30)
async def test_streaming_turn_blocks_the_accounts_other_conversations_too(pool, redis) -> None:
    gate = asyncio.Event()
    async with Harness(pool, redis, engine=FakeEngine([gate, FINAL])) as h:
        other = await h.seed_conversation()
        await h.accept_new_chat()
        responses = [await h.send(other), await h.new_chat()]
        counts = (await h.count("conversation"), await h.count("turn"))
        await h.accept_new_chat(uid=str(uuid.uuid4()))  # 다른 계정은 막히지 않는다
        streaming = await h.rows("SELECT 1 FROM turn WHERE status = 'streaming'")
        gate.set()
    assert [problem(r) for r in responses] == [(409, "conversation-busy")] * 2
    assert counts == (2, 1)  # 409가 빈 대화를 남기지 않는다
    assert len(streaming) == 2


@pytest.mark.case(33)
async def test_concurrent_turn_cap_answers_server_busy_before_quota(pool, redis) -> None:
    gate = asyncio.Event()
    async with Harness(pool, redis, engine=FakeEngine([gate, FINAL]), max_turns=1) as h:
        other = str(uuid.uuid4())
        await h.accept_new_chat()
        response = await h.new_chat(uid=other)
        theirs = await h.rows("SELECT 1 FROM turn WHERE user_uid = %s", other)
        admits = list(h.quota.admits)
        gate.set()
        await h.drain()
        afterwards = await h.new_chat(uid=other)
    assert problem(response) == (503, "server-busy")
    assert theirs == []
    assert admits == [h.uid]  # 거절된 요청은 쿼터 포트를 부르지 않았다
    assert afterwards.status_code == 200
