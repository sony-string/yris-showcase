"""접수 → 턴 · 요약으로 가는 표시 번호(SPEC-FDH-371-chatbot §2 「표시 표」) — 케이스 371-9."""

from __future__ import annotations

import pytest

from tests.guide_chat.support import ANIME, Harness, episodes, events, message

pytestmark = [pytest.mark.pg, pytest.mark.redis]


@pytest.mark.case("371-9")
async def test_display_numbers_reach_the_turn_and_summary_while_answer_basis_stays(pool, redis) -> None:
    async with Harness(pool, redis) as h:
        body = episodes(seasons=2, per_season=23)  # 통산 24 = 시즌 2 · 1화이고 0화로 적는다
        for episode in body["seasons"][1]["episodes"]:
            episode["displayEpisodeNumber"] = episode["episodeNumber"] - 1
        h.core.animes[ANIME] = body
        conversation_id = await h.seed_conversation()
        for i in range(10):  # 열한 번째 턴이 요약을 부른다
            await h.seed_turn(conversation_id, question=f"질문 {i}", answer=f"답 {i}")
        sent = events(await h.send(conversation_id, message(season=2, episode=1)))
        await h.drain()
    usage = next(event for event in sent if event["event"] == "usage")
    assert (h.engine.calls[0].display_offset, h.engine.summaries[0].display_offset) == ({2: -1}, {2: -1})
    assert usage["answerBasis"] == {"season": 2, "episode": 1}
