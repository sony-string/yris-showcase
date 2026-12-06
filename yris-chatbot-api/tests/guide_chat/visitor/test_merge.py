"""대화 옮기기(SPEC-FDH-12-visitor §2 「대화 옮기기」 · §3.4) — 케이스 5~7."""

from __future__ import annotations

import uuid

import pytest
from app.guide_chat.visitor.merge import Merge

from tests.guide_chat.support import ANIME, Harness

pytestmark = [pytest.mark.pg, pytest.mark.redis]


async def owners(h: Harness, table: str) -> set[tuple[str | None, str | None]]:
    rows = await h.rows(f"SELECT user_uid::text AS u, visitor_id::text AS v FROM {table}")
    return {(row["u"], row["v"]) for row in rows}


@pytest.mark.case(5)
async def test_member_request_with_visitor_cookie_moves_its_conversations_and_turns(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        vid = str(uuid.uuid4())
        first = await h.seed_conversation(visitor=vid, title="하나")
        second = await h.seed_conversation(visitor=vid, title="둘")
        for conversation, n in ((first, 2), (second, 1)):
            for _ in range(n):
                await h.seed_turn(conversation, visitor=vid)
        listed = await h.client.get(
            "/v1/chat/conversation/42", headers=h.auth() | {"cookie": f"yris_vid={vid}"}
        )
        as_visitor = await h.list(visitor=vid)
        moved_away = await h.load(first, visitor=vid)
        conversation_owners, turn_owners = await owners(h, "conversation"), await owners(h, "turn")
    assert sorted(c["title"] for c in listed.json()["conversations"]) == ["둘", "하나"]
    assert conversation_owners == turn_owners == {(h.uid, None)}
    assert await h.count("turn") == 3
    # 번호는 그대로 유효하다(SD-25) — 옮긴 대화만 안 보인다
    assert (as_visitor.status_code, as_visitor.json()["conversations"]) == (200, [])
    assert moved_away.status_code == 404


@pytest.mark.case(5)
async def test_merge_without_visitor_rows_changes_nothing(pool) -> None:
    h = Harness(pool)
    other = str(uuid.uuid4())
    await h.seed_turn(await h.seed_conversation(visitor=other), visitor=other)
    assert await Merge(pool).run(h.uid, str(uuid.uuid4())) == 0
    assert await owners(h, "conversation") == {(None, other)}


@pytest.mark.case(6)
async def test_conversation_with_a_streaming_turn_waits_for_the_next_member_request(pool) -> None:
    h, vid = Harness(pool), str(uuid.uuid4())
    busy = await h.seed_conversation(visitor=vid)
    running = await h.seed_turn(busy, visitor=vid, status="streaming")
    idle = await h.seed_conversation(visitor=vid)
    await h.seed_turn(idle, visitor=vid)
    merge = Merge(pool)
    assert await merge.run(h.uid, vid) == 1
    first = {
        row["id"]: row["visitor_id"]
        for row in await h.rows("SELECT id::text, visitor_id::text FROM conversation")
    }
    await h.rows("UPDATE turn SET status = 'done' WHERE id = %s", running)
    assert await merge.run(h.uid, vid) == 1
    assert first == {busy: vid, idle: None}
    assert await owners(h, "conversation") == await owners(h, "turn") == {(h.uid, None)}


@pytest.mark.case(7)
async def test_merge_failure_is_rolled_back_logged_once_and_the_request_goes_on(pool, redis, logs) -> None:
    async with Harness(pool, redis) as h:
        vid = str(uuid.uuid4())
        conversation = await h.seed_conversation(visitor=vid)
        clash = await h.seed_turn(conversation, visitor=vid)
        # 회원에게 같은 request_id 턴이 이미 있다 — 옮기기의 턴 UPDATE가 유일 제약에 걸린다(SPEC §8)
        request_id = (await h.turn(clash))["request_id"]
        mine = await h.seed_conversation()
        await h.rows(
            "INSERT INTO turn (conversation_id, anime_id, user_uid, question, episode_cut_answer,"
            " episode_cut_basis, lang, status, request_id)"
            " VALUES (%s, %s, %s, 'q', 1, 'view', 'ko', 'done', %s)",
            mine,
            ANIME,
            h.uid,
            request_id,
        )
        response = await h.client.get(
            "/v1/chat/conversation/42", headers=h.auth() | {"cookie": f"yris_vid={vid}"}
        )
        conversation_owners = await owners(h, "conversation")
    failures = [line for line in logs.lines() if line["message"].startswith("대화 옮기기 실패")]
    assert (response.status_code, len(response.json()["conversations"])) == (200, 1)
    assert len(failures) == 1
    assert conversation_owners == {(None, vid), (h.uid, None)}
    assert vid not in logs.text()
