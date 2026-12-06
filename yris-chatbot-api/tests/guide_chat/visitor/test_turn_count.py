"""턴 종료 셈과 라우트를 거치는 경로(SPEC-FDH-12-visitor §2 「셈」 · 작업 7) — 케이스 11 · 13~15 · 22.

비로그인 한도 포트는 실제 구현(`VisitorLimit`), 엔진 · 쿼터 · core-api만 대역이다. 시험 클라이언트의 접속
주소는 `X-Forwarded-For`로 준다.
"""

from __future__ import annotations

import asyncio
import dataclasses
import uuid
from typing import Any

import pytest
from app.guide_chat.ports import EngineError
from app.guide_chat.visitor.limit import VisitorLimit
from app.guide_chat.visitor.purge import purge_once

from tests.guide_chat.support import FINAL, SENTENCES, FakeEngine, Harness, events, message

pytestmark = [pytest.mark.pg, pytest.mark.redis]

CLIENT_IP = "198.51.100.77"
GUARD_FINAL = dataclasses.replace(FINAL, result="refused_scope", guard_refused=True, evidence=[])


class CountingLimit(VisitorLimit):
    """실제 구현 + 호출 수 — 회원 경로가 한도 창을 안 보는지 센다."""

    def __init__(self, pool: Any) -> None:
        super().__init__(pool)
        self.calls = 0

    async def snapshot(self, *args: Any) -> bool:
        self.calls += 1
        return await super().snapshot(*args)

    async def admit(self, *args: Any) -> None:
        self.calls += 1
        await super().admit(*args)

    async def settle(self, *args: Any) -> bool:
        self.calls += 1
        return await super().settle(*args)


def harness(pool: Any, redis: Any, engine: FakeEngine | None = None, **kwargs: Any) -> Harness:
    return Harness(pool, redis, engine=engine, visitor_limit=CountingLimit(pool), **kwargs)


async def ask(h: Harness, vid: str | None = None) -> list[dict[str, Any]]:
    """새 대화로 질문 하나 — `vid`면 방문자, 아니면 회원. 스트림을 끝까지 읽는다."""
    headers = {"x-forwarded-for": CLIENT_IP} | h.auth(visitor=vid)
    response = await h.client.post("/v1/chat/newChat/42/send", json=message(), headers=headers)
    assert response.status_code == 200, response.text
    await h.drain()
    return events(response)


async def counts(h: Harness) -> dict[str, tuple[int, int]]:
    rows = await h.rows("SELECT key_kind, answered, guard_refused FROM visitor_limit_window")
    return {row["key_kind"]: (row["answered"], row["guard_refused"]) for row in rows}


def usage(lines: list[dict[str, Any]]) -> dict[str, Any] | None:
    return next((line for line in lines if line["event"] == "usage"), None)


@pytest.mark.case(13)
async def test_answer_whose_sentences_the_gate_dropped_still_counts_as_answered(pool, redis) -> None:
    """게이트가 걷어낸 답도 엔진은 `guard_refused = false`로 낸다 — 정형 문장 하나여도 답이 나간 턴이다."""
    absent = dataclasses.replace(FINAL, result="absent", evidence=[])
    async with harness(pool, redis, FakeEngine(["지금 기준 회차까지는 나오지 않아요.", absent])) as h:
        await ask(h, str(uuid.uuid4()))
        after = await counts(h)
    assert after == {"visitor": (1, 0), "ip": (1, 0)}


@pytest.mark.case(15)
async def test_failed_turns_count_nothing(pool, redis) -> None:
    gate = asyncio.Event()
    engine = FakeEngine([EngineError(transient=False)], [gate, FINAL])
    async with harness(pool, redis, engine, max_turns=1, max_queued=1, queue_wait_s=0.1) as h:
        failed = await ask(h, str(uuid.uuid4()))  # 엔진 오류
        await h.accept_new_chat()  # 회원 턴이 자리를 쥔다
        gave_up = await ask(h, str(uuid.uuid4()))  # 대기 시간 상한
        gate.set()
        await h.drain()
        dead_vid = str(uuid.uuid4())  # 죽은 턴 — 생존 키 없는 `streaming`
        dead = await h.seed_turn(
            await h.seed_conversation(visitor=dead_vid), visitor=dead_vid, status="streaming"
        )
        await h.reconnect((await h.turn(dead))["conversation_id"], dead, visitor=dead_vid)
        after = await counts(h)
        statuses = [
            row["status"] for row in await h.rows("SELECT status FROM turn WHERE visitor_id IS NOT NULL")
        ]
    assert [failed[-1]["event"], gave_up[-1]["event"], usage(failed), usage(gave_up)] == [
        "error",
        "error",
        None,
        None,
    ]
    assert sorted(statuses) == ["aborted", "aborted", "aborted"]
    assert after == {"visitor": (0, 0), "ip": (0, 0)}


@pytest.mark.case(22)
async def test_ip_text_is_nowhere_in_the_database_or_the_logs(pool, redis, logs) -> None:
    async with harness(pool, redis, FakeEngine(["거절문.", GUARD_FINAL], [*SENTENCES, FINAL])) as h:
        await ask(h, str(uuid.uuid4()))
        await ask(h, str(uuid.uuid4()))
        await h.rows("UPDATE visitor_limit_window SET expires_at = now() - interval '1 second'")
        await purge_once(pool)
        await ask(h, str(uuid.uuid4()))
        dump = await h.rows(
            "SELECT (SELECT coalesce(json_agg(w), '[]') FROM visitor_limit_window w)::text"
            " || (SELECT json_agg(c) FROM conversation c)::text"
            " || (SELECT json_agg(t) FROM turn t)::text AS text"
        )
    assert await h.count("visitor_limit_window") == 2
    assert CLIENT_IP not in dump[0]["text"]
    assert CLIENT_IP not in logs.text()
