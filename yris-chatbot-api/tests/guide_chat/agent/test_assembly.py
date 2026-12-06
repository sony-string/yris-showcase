"""운영 조립에 실제 답변 엔진이 끼워져 도는지 — 질문 1건이 버퍼 · 턴 행 · 쿼터까지 간다.

LLM은 대역이다(루프백 HTTP 서버 · `ScriptedModel`) — PostgreSQL · Redis · 코퍼스는 실물(합성)이다.
"""

from __future__ import annotations

import asyncio
import re
from collections.abc import AsyncIterator
from typing import Any

import httpx
import pytest
from agents.testing import ModelStep, assistant_message, function_call
from agents.usage import Usage
from app.guide_chat.quota.service import QuotaService

from tests.guide_chat.agent.conftest import CORPUS_DSN
from tests.guide_chat.agent.corpus_data import AOT
from tests.guide_chat.agent.support import FakeOpenAI, OpenAIServer, make_engine, stub_work
from tests.guide_chat.conftest import PG_DSN, REDIS_URL
from tests.guide_chat.quota.support import add_price
from tests.guide_chat.support import ANIME, Harness, events, message, production_app, production_env

QUESTION = "실험용 거인은 누가 죽였어?"
SEARCH = {"korean_query": "실험용 거인은 누가 죽였어", "english_queries": ["test Titans killed"]}
USAGE = Usage(requests=1, input_tokens=1000, output_tokens=200, total_tokens=1200)
TOKENS = "prompt_tokens, cached_tokens, completion_tokens, reasoning_tokens, embedding_tokens"


def answer(body: dict[str, Any]) -> ModelStep:
    """검색 결과에서 6화 델타와 4화 자막의 인용 번호를 찾아 답한다."""
    shown = str(body["input"])
    delta = re.search(r"\[(\d+)\] \(ep 6, delta\)", shown)
    subtitle = re.search(r"\[(\d+)\] \(ep 4, subtitle\)", shown)
    assert delta is not None
    assert subtitle is not None
    text = f"실험용 거인 둘이 죽었고 범인은 아직 몰라요 [{delta[1]}]. 해산식도 있었어요 [{subtitle[1]}]."
    return ModelStep(output=[assistant_message(text)], usage=USAGE)


@pytest.mark.pg
@pytest.mark.redis
@pytest.mark.usefixtures("corpus_dsn", "index_dsn", "redis")  # 합성 코퍼스 · 자막 색인 · 빈 Redis
async def test_production_assembly_answers_a_question_through_the_real_engine_and_charges_it(
    pool, core_api, monkeypatch: pytest.MonkeyPatch
) -> None:
    assert PG_DSN is not None
    assert REDIS_URL is not None
    assert CORPUS_DSN is not None
    h = Harness(pool)
    await add_price(h, "test-loop-model", input=2_000_000, cached_input=200_000, output=8_000_000)
    await add_price(h, "test-embed-model", embedding=100_000)
    search = ModelStep(output=[function_call("search_facts", SEARCH, call_id="call-1")], usage=USAGE)
    fake = FakeOpenAI(embedding=lambda text: [1.0] + [0.0] * 3071)
    with OpenAIServer([search, answer], fake) as server:
        monkeypatch.setenv("OPENAI_BASE_URL", server.url)
        app = production_app(production_env(core_api, PG_DSN, REDIS_URL, CORPUS_DSN))
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://t") as c,
        ):
            sent = await c.post(f"/v1/chat/newChat/{AOT}/send", json=message(QUESTION), headers=h.auth())
    stream = events(sent)
    turn = await h.turn(stream[0]["turnId"])
    usage = next(e for e in stream if e["event"] == "usage")
    assert [e["event"] for e in stream] == ["start", "delta", "delta", "evidence", "usage", "done"]
    assert [e["text"] for e in stream[1:3]] == [
        "실험용 거인 둘이 죽었고 범인은 아직 몰라요. ",
        "해산식도 있었어요.",
    ]
    assert stream[3]["items"] == turn["evidence"]
    assert sorted(turn["evidence"], key=lambda e: e["layer"]) == [
        {"layer": 1, "absoluteNumber": 6, "season": 1, "episode": 6, "blockType": "clue-board"},
        {
            "layer": 2,
            "absoluteNumber": 4,
            "season": 1,
            "episode": 4,
            "source": "subtitle",
            "sourceKey": turn["evidence"][-1]["sourceKey"],
        },
    ]
    assert (turn["status"], turn["result"], turn["answer"]) == (
        "done",
        "answered",
        "실험용 거인 둘이 죽었고 범인은 아직 몰라요. 해산식도 있었어요.",
    )
    assert (turn["model"], turn["embedding_model"], len(turn["prompt_version"])) == (
        "test-loop-model",
        "test-embed-model",
        12,
    )
    # 가드 1콜(100 · 10) + 루프 2콜(1000 · 200씩) + 임베딩 2콜(7씩)
    assert [turn[column] for column in TOKENS.split(", ")] == [2100, 0, 410, 0, 14]
    assert (turn["model_price_id"] is not None, turn["embedding_model_price_id"] is not None) == (True, True)
    assert 0 < usage["remainingRatio"] < 1  # 단가 행이 있어 비용이 차감됐다
    assert stream[-1] == {"event": "done", "seq": stream[-1]["seq"], "result": "answered"}
    assert [r["model"] for r in server.responses] == ["test-loop-model"] * 2
    assert fake.paths() == ["/chat/completions", "/embeddings", "/embeddings"]


@pytest.mark.pg
@pytest.mark.redis
async def test_turn_cut_by_the_time_limit_inside_the_engine_is_aborted_with_its_tokens_and_charged(
    pool, redis
) -> None:
    async def hang(call: Any) -> AsyncIterator[Any]:
        await asyncio.Event().wait()
        yield  # 비동기 제너레이터로 만든다

    read = function_call("get_episode_source_lines", {"episode": 1, "lines": [1]}, call_id="call-1")
    engine, _, _ = make_engine(
        [ModelStep(output=[read], usage=USAGE), ModelStep.stream(hang)],
        work=stub_work(anime_id=ANIME, lines={1: ["Eren joins the cadets."]}),
    )
    async with Harness(pool, redis, engine=engine, quota=QuotaService(pool, redis), time_limit_s=0.5) as h:
        await add_price(h, "test-loop-model", input=2_000_000, cached_input=200_000, output=8_000_000)
        sent = await h.new_chat()
        stream = events(sent)
        turn = await h.turn(stream[0]["turnId"])
    usage = next(e for e in stream if e["event"] == "usage")
    assert [e["event"] for e in stream] == ["start", "usage", "error"]
    assert (turn["status"], turn["result"], turn["model"]) == ("aborted", "aborted", "test-loop-model")
    # 가드 콜(100 · 10) + 끝난 루프 콜(1000 · 200) — 끊긴 콜은 usage를 받지 못했다
    assert (turn["prompt_tokens"], turn["completion_tokens"], turn["model_price_id"] is not None) == (
        1100,
        210,
        True,
    )
    assert 0 < usage["remainingRatio"] < 1  # 끊긴 턴도 그때까지 쓴 만큼 차감된다
