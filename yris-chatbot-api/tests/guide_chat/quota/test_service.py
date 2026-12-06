"""쿼터 포트 구현(SPEC-FDH-12-chatbot-quota §2 · §3.4 · §8) — 케이스 4 · 5 · 7~9 · 11~15 · 19 · 20 · 24 · 32.

포트만 따로, 그리고 접수 · 턴 실행(앞 슬라이스)에 끼워서 본다. Redis · PostgreSQL은 실물이다.
"""

from __future__ import annotations

import asyncio
from datetime import UTC, datetime
from typing import Any
from urllib.parse import urlsplit

import pytest
from app.episode_recall.settings import load_settings
from app.guide_chat.config import CACHE_KEY
from app.guide_chat.ports import EngineError, QuotaExhausted, QuotaUnavailable, Tokens, Usage
from app.guide_chat.quota.service import QuotaService
from app.guide_chat.store import build_redis
from redis.asyncio.client import Redis
from redis.exceptions import NoPermissionError

from tests.guide_chat.conftest import REDIS_URL
from tests.guide_chat.quota.support import (
    DAY_S,
    EMBED_MODEL,
    LOOP_MODEL,
    Clock,
    add_price,
    elapse,
    priced_turn,
    quota_key,
    seconds_until,
    set_setting,
    set_tokens,
)
from tests.guide_chat.support import FakeEngine, Harness, events
from tests.test_settings import VALID

pytestmark = [pytest.mark.pg, pytest.mark.redis]

TOKENS = Tokens(prompt=10000, cached=4000, completion=500, reasoning=300, embedding=2000)
COST = 3460  # 아래 `prices` 단가로 센 `TOKENS`의 비용(SPEC §4 케이스 25)
PER_TOKEN = 1_000_000  # 100만 토큰당 100만 마이크로달러 = 토큰 하나에 1


async def prices(h: Harness) -> None:
    await add_price(h, LOOP_MODEL, input=250000, cached_input=25000, output=2000000)
    await add_price(h, EMBED_MODEL, embedding=130000)


async def used(redis: Redis, uid: str) -> int | None:
    value = await redis.hget(quota_key(uid), "used")
    return None if value is None else int(value)


async def ttl_s(redis: Redis, uid: str) -> float:
    return await redis.pttl(quota_key(uid)) / 1000


# ── 수명 ─────────────────────────────────────────────────────────


@pytest.mark.case(5)
async def test_snapshot_without_quota_is_full_and_opens_nothing(pool, redis) -> None:
    h = Harness(pool)
    assert await QuotaService(pool, redis).snapshot(h.uid) == Usage(1.0, None)
    assert await redis.keys("*") == []  # 쿼터도 설정 캐시도 만들지 않았다


async def test_admit_without_quota_opens_it_and_reports_full_until_24h_later(pool, redis) -> None:
    h, clock = Harness(pool), Clock()
    usage = await QuotaService(pool, redis, clock=clock).admit(h.uid)
    assert usage.remaining_ratio == 1.0
    assert DAY_S - 2 <= seconds_until(usage.reset_at, clock) <= DAY_S
    assert DAY_S - 2 <= await ttl_s(redis, h.uid) <= DAY_S


@pytest.mark.case(4)
async def test_after_expiry_snapshot_shows_no_quota_and_admit_opens_a_fresh_one(pool, redis) -> None:
    h = Harness(pool)
    quota = QuotaService(pool, redis)
    await prices(h)
    await quota.admit(h.uid)
    await quota.charge(h.uid, await priced_turn(h, TOKENS))
    await redis.pexpire(quota_key(h.uid), 20)
    await asyncio.sleep(0.1)  # Redis가 만료시킨다
    snapshot = await quota.snapshot(h.uid)
    exists_after_snapshot = await redis.exists(quota_key(h.uid))
    admitted = await quota.admit(h.uid)
    assert (snapshot, exists_after_snapshot) == (Usage(1.0, None), 0)
    assert (admitted.remaining_ratio, await used(redis, h.uid)) == (1.0, 0)
    assert DAY_S - 2 <= await ttl_s(redis, h.uid) <= DAY_S


# ── 한도 ─────────────────────────────────────────────────────────


@pytest.mark.case(9)
async def test_snapshot_of_open_quota_reports_remaining_ratio_and_reset_time(pool, redis) -> None:
    h, clock = Harness(pool), Clock()
    quota = QuotaService(pool, redis, clock=clock)
    await quota.admit(h.uid)
    await redis.hset(quota_key(h.uid), "used", 38000)
    await elapse(redis, clock, h.uid, 3600)
    usage = await quota.snapshot(h.uid)
    assert usage.remaining_ratio == 0.62
    assert DAY_S - 3602 <= seconds_until(usage.reset_at, clock) <= DAY_S - 3600


# ── 차감 ─────────────────────────────────────────────────────────


async def test_charge_writes_both_price_fks_and_adds_the_turns_cost(pool, redis) -> None:
    h, clock = Harness(pool), Clock()
    quota = QuotaService(pool, redis, clock=clock)
    await prices(h)
    await quota.admit(h.uid)
    turn_id = await priced_turn(h, TOKENS)
    charged = await quota.charge(h.uid, turn_id)
    turn = await h.turn(turn_id)
    assert (charged.charged, await used(redis, h.uid)) == (COST, COST)
    assert DAY_S - 2 <= seconds_until(charged.usage.reset_at, clock) <= DAY_S
    assert None not in (turn["model_price_id"], turn["embedding_model_price_id"])


@pytest.mark.case(32)
async def test_record_price_of_a_visitor_turn_writes_both_fks_and_touches_no_quota(pool, redis) -> None:
    h = Harness(pool)
    await prices(h)
    turn_id = await priced_turn(h, TOKENS, visitor="5b1c8b0e-58c4-4b5f-9a43-2f3d0f6b8f11")
    async with redis.monitor() as monitor:
        await QuotaService(pool, redis).record_price(turn_id)
        commands = await _drain(monitor)
    turn = await h.turn(turn_id)
    assert None not in (turn["model_price_id"], turn["embedding_model_price_id"])
    assert (await redis.keys("chatbot:quota:*"), commands) == ([], [])


async def _drain(monitor: Any) -> list[str]:
    """MONITOR로 본 명령들 — 앞의 OK 응답 뒤로 0.2초 동안 들어온 것."""
    seen: list[str] = []
    try:
        while True:
            seen.append((await asyncio.wait_for(monitor.next_command(), 0.2))["command"])
    except TimeoutError:
        return seen


@pytest.mark.case(24)
async def test_charge_of_a_turn_whose_models_have_no_price_adds_nothing(pool, redis) -> None:
    h = Harness(pool)
    quota = QuotaService(pool, redis)
    await quota.admit(h.uid)
    turn_id = await priced_turn(h, TOKENS)
    charged = await quota.charge(h.uid, turn_id)
    turn = await h.turn(turn_id)
    assert (charged.charged, charged.usage.remaining_ratio, await used(redis, h.uid)) == (0, 1.0, 0)
    assert (turn["model_price_id"], turn["embedding_model_price_id"]) == (None, None)


@pytest.mark.case(11)
async def test_charge_after_the_quota_expired_mid_turn_adds_nothing_and_opens_no_quota(pool, redis) -> None:
    h = Harness(pool)
    quota = QuotaService(pool, redis)
    await prices(h)
    await quota.admit(h.uid)
    turn_id = await priced_turn(h, TOKENS)
    await redis.pexpire(quota_key(h.uid), 20)
    await asyncio.sleep(0.1)  # 턴이 도는 사이 만료됐다
    charged = await quota.charge(h.uid, turn_id)
    assert charged.usage == Usage(1.0, None)
    assert await redis.exists(quota_key(h.uid)) == 0
    assert charged.charged == COST  # 못 더한 양도 총량이다 — 뒤의 요약 차감이 새 쿼터에 다시 얹지 않는다
    assert (await h.turn(turn_id))["model_price_id"] is not None  # 단가 FK는 적힌다(MON-3)


@pytest.mark.case(12)
async def test_aborted_turn_is_charged_for_the_tokens_the_engine_reported(pool, redis) -> None:
    failure = EngineError(transient=False, tokens=TOKENS, model=LOOP_MODEL, embedding_model=EMBED_MODEL)
    engine = FakeEngine(["부분 답. ", failure])
    async with Harness(pool, redis, engine=engine, quota=QuotaService(pool, redis)) as h:
        await prices(h)
        lines = events(await h.new_chat())
        turn = await h.turn(lines[0]["turnId"])
    assert (turn["status"], await used(redis, h.uid)) == ("aborted", COST)
    assert [line["event"] for line in lines[1:]] == ["delta", "usage", "error"]


@pytest.mark.case(13)
async def test_second_charge_of_a_turn_adds_only_the_difference(pool, redis) -> None:
    h = Harness(pool)
    quota = QuotaService(pool, redis)
    await add_price(h, EMBED_MODEL, embedding=PER_TOKEN)
    await quota.admit(h.uid)
    turn_id = await priced_turn(h, Tokens(embedding=1000))
    first = await quota.charge(h.uid, turn_id)
    await set_tokens(h, turn_id, Tokens(embedding=1400))  # 요약 토큰이 턴 행에 더해졌다
    second = await quota.charge(h.uid, turn_id, first.charged)
    third = await quota.charge(h.uid, turn_id, second.charged)  # 그대로면 더하지 않는다
    assert (first.charged, second.charged, third.charged) == (1000, 1400, 1400)
    assert await used(redis, h.uid) == 1400


@pytest.mark.case(13)
async def test_summary_tokens_are_charged_as_the_difference_after_the_turn_ends(pool, redis) -> None:
    """앞 슬라이스의 요약 경로 그대로 — 턴 종료 때 한 번, 요약 저장 뒤 한 번 더."""
    engine = FakeEngine()  # 턴 토큰 (100, 40, 20, 5, 7) · 요약 토큰 prompt 30 + completion 9
    async with Harness(pool, redis, engine=engine, quota=QuotaService(pool, redis)) as h:
        await add_price(h, LOOP_MODEL, input=PER_TOKEN, output=PER_TOKEN)
        await add_price(h, EMBED_MODEL, embedding=PER_TOKEN)
        conversation_id = await h.seed_conversation()
        for _ in range(10):
            await h.seed_turn(conversation_id)
        events(await h.send(conversation_id))
        await h.drain()
    assert len(engine.summaries) == 1
    assert await used(redis, h.uid) == 132 + 39  # 두 번 다 통째로 얹었다면 303이다


# ── 한도 단위 ────────────────────────────────────────────────────


@pytest.mark.case(14)
async def test_turns_kind_counts_one_per_turn_and_is_exhausted_after_the_limit(pool, redis) -> None:
    h = Harness(pool)
    await prices(h)
    await set_setting(h, "quota.kind", "turns")
    await set_setting(h, "quota.limit", "20")
    quota = QuotaService(pool, redis)
    counted = []
    for _ in range(20):
        await quota.admit(h.uid)
        await quota.charge(h.uid, await priced_turn(h, TOKENS))
        counted.append(await used(redis, h.uid))
    with pytest.raises(QuotaExhausted):
        await quota.admit(h.uid)
    assert counted == list(range(1, 21))


@pytest.mark.case(14)
async def test_turns_kind_second_charge_of_the_same_turn_adds_nothing(pool, redis) -> None:
    h = Harness(pool)
    await set_setting(h, "quota.kind", "turns")
    quota = QuotaService(pool, redis)
    await quota.admit(h.uid)
    turn_id = await priced_turn(h, TOKENS)
    first = await quota.charge(h.uid, turn_id)
    second = await quota.charge(h.uid, turn_id, first.charged)
    assert (first.charged, second.charged, await used(redis, h.uid)) == (1, 1, 1)


async def lifetime(quota: QuotaService, redis: Redis, clock: Clock, h: Harness) -> list[Any]:
    """케이스 1~3의 순서 — 열기 · 100초 뒤 다시 접수 · 차감 — 를 돌며 본 것."""
    opened = await quota.admit(h.uid)
    ttl_opened = await ttl_s(redis, h.uid)
    await elapse(redis, clock, h.uid, 100)
    again = await quota.admit(h.uid)
    ttl_again = await ttl_s(redis, h.uid)
    charged = await quota.charge(h.uid, await priced_turn(h, TOKENS))
    ttl_charged = await ttl_s(redis, h.uid)
    return [
        DAY_S - 2 <= ttl_opened <= DAY_S,  # 첫 질문이 24시간으로 연다
        DAY_S - 102 <= ttl_again <= DAY_S - 100,  # 두 번째 질문은 연장하지 않는다
        ttl_again - 2 <= ttl_charged <= ttl_again,  # 차감은 만료를 건드리지 않는다
        abs((again.reset_at - opened.reset_at).total_seconds()) <= 2,
        abs((charged.usage.reset_at - opened.reset_at).total_seconds()) <= 2,
    ]


@pytest.mark.case(15)
async def test_switching_kind_from_cost_to_turns_leaves_the_quota_lifetime_unchanged(pool, redis) -> None:
    clock = Clock()
    quota = QuotaService(pool, redis, clock=clock)
    by_cost, by_turns = Harness(pool), Harness(pool)
    await prices(by_cost)
    cost_lifetime = await lifetime(quota, redis, clock, by_cost)
    await set_setting(by_cost, "quota.kind", "turns")
    await redis.delete(CACHE_KEY)
    turns_lifetime = await lifetime(quota, redis, clock, by_turns)
    assert cost_lifetime == turns_lifetime == [True] * 5
    assert (await used(redis, by_cost.uid), await used(redis, by_turns.uid)) == (COST, 1)


# ── 설정 ─────────────────────────────────────────────────────────


@pytest.mark.case(19)
async def test_admit_judges_by_the_new_limit_once_the_cache_is_deleted(pool, redis) -> None:
    h = Harness(pool)
    quota = QuotaService(pool, redis)
    await quota.admit(h.uid)
    await redis.hset(quota_key(h.uid), "used", 50)
    await set_setting(h, "quota.limit", "50")
    await quota.admit(h.uid)  # 캐시가 아직 옛 한도다 — 통과
    await redis.delete(CACHE_KEY)
    with pytest.raises(QuotaExhausted):
        await quota.admit(h.uid)


@pytest.mark.case(20)
@pytest.mark.parametrize(
    ("key", "value"),
    [("quota.limit", "abc"), ("quota.limit", "0"), ("quota.kind", "tokens")],
    ids=["limit-word", "limit-zero", "kind-unknown"],
)
async def test_admit_with_a_malformed_setting_is_unavailable_and_opens_no_quota(
    pool, redis, key: str, value: str
) -> None:
    h = Harness(pool)
    await set_setting(h, key, value)
    with pytest.raises(QuotaUnavailable):
        await QuotaService(pool, redis).admit(h.uid)
    assert await redis.exists(quota_key(h.uid)) == 0


@pytest.mark.case(20)
async def test_snapshot_of_open_quota_with_a_malformed_setting_is_unavailable(pool, redis) -> None:
    h = Harness(pool)
    quota = QuotaService(pool, redis)
    await quota.admit(h.uid)
    await set_setting(h, "quota.limit", "abc")
    await redis.delete(CACHE_KEY)
    with pytest.raises(QuotaUnavailable):
        await quota.snapshot(h.uid)


# ── 접수 · 조회에 끼워서(앞 슬라이스의 호출 지점) ────────────────


async def test_question_after_the_quota_is_used_up_gets_429_with_reset_at_and_no_turn_row(
    pool, redis
) -> None:
    async with Harness(pool, redis, quota=QuotaService(pool, redis)) as h:
        await set_setting(h, "quota.kind", "turns")
        await set_setting(h, "quota.limit", "1")
        first = events(await h.new_chat())
        loaded = (await h.load(first[0]["conversationId"])).json()
        rejected = await h.new_chat()
        turns = await h.count("turn")
    usage = next(line for line in first if line["event"] == "usage")
    body = rejected.json()
    reset_at = datetime.fromisoformat(usage["resetAt"])
    assert (rejected.status_code, body["type"], turns) == (429, "quota-exhausted", 1)
    assert (usage["remainingRatio"], loaded["usage"]["remainingRatio"]) == (0.0, 0.0)
    assert DAY_S - 10 <= (reset_at - datetime.now(UTC)).total_seconds() <= DAY_S
    assert [
        abs((datetime.fromisoformat(value) - reset_at).total_seconds()) <= 1
        for value in (body["resetAt"], loaded["usage"]["resetAt"])
    ] == [True, True]


# ── Redis 명령 범위(SPEC §6) ─────────────────────────────────────

ACL_USER = "fdh12-quota-spec"
ACL_COMMANDS = ("evalsha", "eval", "hget", "hgetall", "hset", "hincrby", "pttl", "expire")


async def test_quota_runs_under_an_acl_user_limited_to_the_spec_commands(pool, redis) -> None:
    """SPEC §6의 명령만 허용한 ACL 사용자 + 운영 클라이언트 — 명령을 더하면 여기서 NOPERM으로 터진다."""
    assert REDIS_URL is not None
    h = Harness(pool)
    await prices(h)
    await redis.script_flush()  # `EVALSHA` → NOSCRIPT → `EVAL` 경로까지
    await redis.acl_setuser(
        ACL_USER,
        enabled=True,
        reset=True,
        passwords=["+acl-password"],
        keys=["chatbot:*"],
        commands=[f"+{name}" for name in ACL_COMMANDS],
    )
    target = urlsplit(REDIS_URL)
    env = VALID | {
        "REDIS_HOST": target.hostname,
        "REDIS_PORT": str(target.port),
        "YRIS_REDIS_USERNAME": ACL_USER,
        "YRIS_REDIS_PASSWORD": "acl-password",
    }
    limited = build_redis(load_settings(env))  # 운영 클라이언트 그대로(`CLIENT SETINFO` 없음)
    try:
        quota = QuotaService(pool, limited)
        before = await quota.snapshot(h.uid)
        await quota.admit(h.uid)
        charged = await quota.charge(h.uid, await priced_turn(h, TOKENS))
        await quota.snapshot(h.uid)
        with pytest.raises(NoPermissionError):  # 목록 밖 명령은 막힌다 — 위 통과가 빈 검사가 아니다
            await limited.exists(quota_key(h.uid))
    finally:
        await limited.aclose()
        await redis.acl_deluser(ACL_USER)
    assert (before, charged.charged) == (Usage(1.0, None), COST)
