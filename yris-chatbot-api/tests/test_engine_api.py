"""실 엔진을 api 앱에 붙여 한 흐름을 본다(마커 `redis`) — 포트 계약(api §3.5·§3.6)과 엔진의 맞물림.

엔진은 운영 코드(`RecallEngineImpl`)이고 OpenAI는 가짜 전송, 근거는 메모리 대역이다(외부 호출 0).
"""

from __future__ import annotations

import json

import pytest

from tests.support.engine_fakes import ANIME, FakeOpenAI, build_rig, by_episode, small_source, topic_reply
from tests.support.harness import Harness, base_env, message, new_chat_id

pytestmark = pytest.mark.redis


@pytest.mark.engine_case(23)
async def test_real_engine_answers_through_api_and_exports_five_observations(admin, redis_url) -> None:
    source = small_source()
    rig = build_rig(source=source, openai=FakeOpenAI(verify_default=by_episode(source, {5: "supported"})))
    async with Harness(base_env(redis_url), engine=rig.engine) as h:  # type: ignore[arg-type]
        chat = new_chat_id()
        await h.post(chat, message(anime_id=ANIME, lang="en", text="Mira repairs the gate after the flood"))
        await h.drain()
        last = (await h.get_chat(chat)).json()["last"]
        traces = h.langfuse.traces()
    await rig.http.aclose()
    assert last["status"] == "succeeded"
    assert last["result"]["candidates"] == [{"seasonNumber": 2, "episodeNumber": 2}]
    assert (await admin.quota(h.uid))["used"] == "1"
    names = [o["body"]["name"] for o in traces[0]["observations"]]
    assert names == ["recall:topic", "recall:embed", "recall:search", "recall:verify", "recall:select"]
    exported = json.dumps(traces, ensure_ascii=False)
    assert "clueSummary" not in exported and "CLUE-SUMMARY" not in exported
    for _, _, _, tags in rig.metrics.events:  # 엔진 지표 태그에도 계정·대화 값 없음
        assert h.uid not in tags.values() and chat not in tags.values()


async def test_second_turn_passes_first_related_utterance_to_engine(admin, redis_url) -> None:
    openai = FakeOpenAI()
    rig = build_rig(openai=openai)
    async with Harness(base_env(redis_url), engine=rig.engine) as h:  # type: ignore[arg-type]
        chat = new_chat_id()
        await h.post(chat, message(anime_id=ANIME, lang="en", text="Mira fixes something"))
        await h.drain()
        await h.post(chat, message(seq=2, anime_id=ANIME, lang="en", text="it was after a flood"))
        await h.drain()
    await rig.http.aclose()
    assert openai.topic_data()["previousMessages"] == ["Mira fixes something"]
    assert openai.verify_data()["messages"] == ["Mira fixes something", "it was after a flood"]


async def test_off_topic_turn_is_not_passed_as_previous_utterance(admin, redis_url) -> None:
    openai = FakeOpenAI().script("topic", topic_reply("off_topic"))
    rig = build_rig(openai=openai)
    async with Harness(base_env(redis_url), engine=rig.engine) as h:  # type: ignore[arg-type]
        chat = new_chat_id()
        await h.post(chat, message(anime_id=ANIME, lang="en", text="How do I cook ramen?"))
        await h.drain()
        first = (await h.get_chat(chat)).json()["last"]
        await h.post(chat, message(seq=2, anime_id=ANIME, lang="en", text="Mira repairs the gate"))
        await h.drain()
    await rig.http.aclose()
    assert first["result"]["status"] == "off_topic"
    assert openai.topic_data()["previousMessages"] == []


@pytest.mark.engine_case(15)
async def test_unsupported_anime_fails_as_recall_unsupported_without_charge(admin, redis_url) -> None:
    openai = FakeOpenAI()
    rig = build_rig(openai=openai)
    async with Harness(base_env(redis_url), engine=rig.engine) as h:  # type: ignore[arg-type]
        chat = new_chat_id()
        await h.post(chat, message(anime_id=424242))
        await h.drain()
        last = (await h.get_chat(chat)).json()["last"]
    await rig.http.aclose()
    assert last["status"] == "failed"
    assert last["error"] == {"code": "recall-unsupported"}
    assert openai.requests == []
    assert await admin.quota(h.uid) == {}
