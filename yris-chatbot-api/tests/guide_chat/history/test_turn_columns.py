"""턴의 작품 번호 · 추적 ID · 응답 시간 저장(SPEC-FDH-356-chatbot §2 · §3) — 케이스 356-7 ~ 356-13."""

from __future__ import annotations

import asyncio
import uuid
from collections.abc import Iterator
from types import SimpleNamespace

import httpx
import pytest
from app.guide_chat import turn_runner as runner_module
from app.guide_chat.conversation import Conversations
from app.guide_chat.ports import EngineError, Tokens

from tests.guide_chat.conftest import PG_DSN, REDIS_URL
from tests.guide_chat.support import (
    ANIME,
    FINAL,
    SENTENCES,
    FakeEngine,
    Harness,
    events,
    member,
    message,
    production_app,
    production_env,
)
from tests.support.tokens import access_token, bearer

pytestmark = pytest.mark.pg

TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736"


async def _no_buffer(turn_id: int) -> None:
    pass


async def _add_turn(h: Harness, conversation_id: str, *, anime_id: int) -> int:
    ref, _ = await Conversations(h.pool).add_turn(  # type: ignore[arg-type]
        member(h.uid),
        conversation_id=conversation_id,
        anime_id=anime_id,
        question="q",
        lang="ko",
        cut=1,
        kind="view",
        request_id=str(uuid.uuid4()),
        before_commit=_no_buffer,
    )
    return ref.turn_id


@pytest.mark.case("356-7")
async def test_new_turn_takes_anime_id_from_its_conversation_not_the_request(pool) -> None:
    h = Harness(pool)
    conversation = await h.seed_conversation(anime_id=21)
    await h.seed_turn(conversation)
    turn_id = await _add_turn(h, conversation, anime_id=63)
    assert (await h.turn(turn_id))["anime_id"] == 21


@pytest.mark.case("356-9")
async def test_turn_added_outside_a_request_saves_with_null_trace_id(pool) -> None:
    h = Harness(pool)
    turn_id = await _add_turn(h, await h.seed_conversation(), anime_id=ANIME)
    assert (await h.turn(turn_id))["trace_id"] is None


@pytest.mark.redis
@pytest.mark.case("356-8")
async def test_turn_keeps_the_trace_id_of_the_request_traceparent(pool, redis, core_api) -> None:
    assert PG_DSN is not None
    assert REDIS_URL is not None
    app = production_app(production_env(core_api, PG_DSN, REDIS_URL))
    headers = bearer(access_token()) | {"traceparent": f"00-{TRACE_ID}-00f067aa0ba902b7-01"}
    async with (
        app.router.lifespan_context(app),
        httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://t") as c,
    ):
        sent = await c.post(f"/v1/chat/newChat/{ANIME}/send", json=message(), headers=headers)
    turn = await Harness(pool).turn(events(sent)[0]["turnId"])
    assert turn["trace_id"] == TRACE_ID


# ── 응답 시간 — 가짜 단조 시계 ───────────────────────────────────


@pytest.fixture
def clock(monkeypatch: pytest.MonkeyPatch) -> Iterator[list[float]]:
    """턴 실행 모듈의 `time.monotonic`을 바꿔 끼운다 — 읽을 때마다 앞에서 하나씩, 시험 끝에 다 읽혀야 한다."""
    ticks: list[float] = []
    monkeypatch.setattr(runner_module, "time", SimpleNamespace(monotonic=lambda: ticks.pop(0)))
    yield ticks
    assert ticks == []


async def _timed_turn(
    pool, redis, engine: FakeEngine, **harness: float
) -> tuple[str, int | None, int | None]:
    async with Harness(pool, redis, engine=engine, **harness) as h:
        ref = await h.accept_new_chat()
        await h.drain()
        turn = await h.turn(ref.turn_id)
    return turn["status"], turn["first_sentence_ms"], turn["duration_ms"]


@pytest.mark.redis
@pytest.mark.case("356-10")
async def test_done_turn_saves_first_sentence_and_duration_ms(pool, redis, clock) -> None:
    clock += [100.0, 101.8, 106.4]  # 접수 · 첫 문장 · 저장 직전
    assert await _timed_turn(pool, redis, FakeEngine()) == ("done", 1800, 6400)


@pytest.mark.redis
@pytest.mark.case("356-11")
async def test_retried_turn_measures_from_acceptance_not_from_the_retry(pool, redis, clock) -> None:
    clock += [100.0, 102.5, 105.0]  # 문장 0개로 실패한 첫 시도는 시계를 읽지 않는다
    engine = FakeEngine([0.01, EngineError(transient=True, tokens=Tokens())], [*SENTENCES, FINAL])
    assert await _timed_turn(pool, redis, engine) == ("done", 2500, 5000)
    assert len(engine.calls) == 2


@pytest.mark.redis
@pytest.mark.case("356-12")
async def test_turn_aborted_after_a_sentence_saves_only_first_sentence_ms(pool, redis, clock) -> None:
    clock += [100.0, 101.2]
    engine = FakeEngine([SENTENCES[0], asyncio.Event()])  # 첫 문장 뒤 멈춘다 — 턴 제한 시간에 끊긴다
    assert await _timed_turn(pool, redis, engine, time_limit_s=0.2) == ("aborted", 1200, None)


@pytest.mark.redis
@pytest.mark.case("356-13")
async def test_turn_aborted_without_a_sentence_saves_neither_time(pool, redis, clock) -> None:
    clock += [100.0]
    engine = FakeEngine([EngineError(transient=False)])
    assert await _timed_turn(pool, redis, engine) == ("aborted", None, None)
