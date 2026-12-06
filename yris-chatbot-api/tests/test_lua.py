"""Lua 전이(SPEC §5.2) — 실 Redis·시험용 ACL 사용자(SPEC §4). 케이스 107(스크립트 캐시 비움).

각 전이의 조건·쓰기·반환을 한 줄씩 못 박는다. 앱 흐름 시험(test_submit·test_job·test_fetch)은 이
위에서 HTTP 계약을 본다.
"""

from __future__ import annotations

import hashlib
import json
import uuid
from collections.abc import AsyncIterator

import pytest
from app.episode_recall.settings import load_settings
from app.episode_recall.store import RedisGateway, build_client

from tests.support.fakes import RecordingMetrics
from tests.support.harness import RedisAdmin, base_env, chat_fields, now_ms

pytestmark = pytest.mark.redis

TTL_S = 86400
RESV_MS = 60_000
WINDOW_MS = 86_400_000


def h(text: str) -> str:
    return hashlib.sha256(text.encode()).hexdigest()


@pytest.fixture
async def gw(admin: RedisAdmin, redis_url: str) -> AsyncIterator[RedisGateway]:
    settings = load_settings(base_env(redis_url))
    gateway = RedisGateway(build_client(settings), RecordingMetrics())
    try:
        yield gateway
    finally:
        await gateway.aclose()


class Keys:
    def __init__(self) -> None:
        self.uid = str(uuid.uuid4())
        self.chat_id = str(uuid.uuid4())

    @property
    def chat(self) -> str:
        return f"recall:chat:{self.uid}:{self.chat_id}"

    @property
    def quota(self) -> str:
        return f"recall:quota:{self.uid}"

    @property
    def resv(self) -> str:
        return f"recall:resv:{self.uid}"


async def accept(
    gw: RedisGateway,
    k: Keys,
    *,
    seq: int = 1,
    text: str = "장면",
    anime: int = 3,
    lang: str = "ko",
    now: int | None = None,
    trace: str = "trace-1",
) -> list:
    now = now if now is not None else now_ms()
    return await gw.run(
        "accept",
        [k.chat, k.quota, k.resv],
        [seq, anime, lang, h(text), now, now + 45_000, trace, k.chat_id, TTL_S, RESV_MS, 5, 5],
    )


# ── accept ───────────────────────────────────────────────────────


async def test_accept_new_chat_registers_and_reserves(gw, admin) -> None:
    k = Keys()
    now = now_ms()
    reply = await accept(gw, k, now=now)
    assert reply[0] == "registered"
    assert reply[1] == "1"
    assert reply[2] == "queued"
    assert reply[3] == str(now + 45_000)
    assert reply[7] == "0"
    assert reply[8] == "[]"
    fields = await admin.client.hgetall(k.chat)
    assert fields == {
        "animeId": "3",
        "lang": "ko",
        "turns": "0",
        "charged": "0",
        "utterances": "[]",
        "lastSeq": "1",
        "msg:1:textHash": h("장면"),
        "msg:1:status": "queued",
        "msg:1:acceptedAt": str(now),
        "msg:1:deadlineAt": str(now + 45_000),
        "msg:1:traceId": "trace-1",
    }
    assert await admin.client.zrange(k.resv, 0, -1, withscores=True) == [(k.chat_id, float(now + RESV_MS))]
    assert 0 < await admin.client.pttl(k.resv) <= RESV_MS
    assert TTL_S - 5 <= await admin.client.ttl(k.chat) <= TTL_S


async def test_accept_missing_hash_and_not_first_seq_is_stale_without_writes(gw, admin) -> None:
    k = Keys()
    reply = await accept(gw, k, seq=2)
    assert reply[0] == "stale"
    assert reply[1] is None
    assert await admin.client.exists(k.chat, k.resv, k.quota) == 0


async def seed(admin: RedisAdmin, k: Keys, **kwargs) -> None:
    await admin.seed_chat(k.uid, k.chat_id, chat_fields(**kwargs), ttl_s=100)


def done(text: str = "장면", status: str = "succeeded") -> dict:
    rec: dict = {"status": status, "textHash": h(text), "traceId": "old"}
    if status == "succeeded":
        rec["result"] = {"status": "need_more", "candidates": [], "canSubmit": True, "turn": 1}
    else:
        rec["error"] = "recall-upstream-failed"
    return rec


async def test_accept_same_seq_same_text_is_duplicate_regardless_of_anime_lang(gw, admin) -> None:
    k = Keys()
    await seed(admin, k, seqs=[done("원문")], turns=1, charged=1)
    reply = await accept(gw, k, seq=1, text="원문", anime=99, lang="en")
    assert reply[0] == "duplicate"
    assert reply[2] == "succeeded"
    assert json.loads(reply[4])["status"] == "need_more"


async def test_accept_same_seq_other_text_is_conflict(gw, admin) -> None:
    k = Keys()
    await seed(admin, k, seqs=[done("원문")], turns=1, charged=1)
    before = await admin.client.hgetall(k.chat)
    assert (await accept(gw, k, seq=1, text="다른 글"))[0] == "conflict"
    assert await admin.client.hgetall(k.chat) == before


async def test_accept_older_seq_same_text_is_duplicate_other_is_conflict(gw, admin) -> None:
    k = Keys()
    await seed(admin, k, seqs=[done("하나"), done("둘")], turns=2, charged=1)
    dup = await accept(gw, k, seq=1, text="하나")
    assert dup[0] == "duplicate"
    assert dup[1] == "2"
    assert (await accept(gw, k, seq=1, text="둘"))[0] == "conflict"


async def test_accept_skipped_seq_is_stale(gw, admin) -> None:
    k = Keys()
    await seed(admin, k, seqs=[done()], turns=1, charged=1)
    assert (await accept(gw, k, seq=3))[0] == "stale"


@pytest.mark.parametrize(("anime", "lang"), [(4, "ko"), (3, "en")], ids=["anime", "lang"])
async def test_accept_new_seq_other_anime_or_lang_is_state_invalid(gw, admin, anime, lang) -> None:
    k = Keys()
    await seed(admin, k, seqs=[done()], turns=1, charged=1)
    assert (await accept(gw, k, seq=2, anime=anime, lang=lang))[0] == "state_invalid"


@pytest.mark.parametrize("status", ["queued", "running"], ids=["queued", "running"])
async def test_accept_previous_in_progress_is_in_progress(gw, admin, status) -> None:
    k = Keys()
    await seed(
        admin, k, seqs=[{"status": status, "textHash": "x", "deadlineAt": now_ms() + 1000, "traceId": "t"}]
    )
    assert (await accept(gw, k, seq=2))[0] == "in_progress"


async def test_accept_removes_expired_reservations_before_counting(gw, admin) -> None:
    k = Keys()
    now = now_ms()
    await admin.seed_quota(k.uid, used=3)
    await admin.seed_resv(k.uid, {"old-a": now - 1, "old-b": now})
    assert (await accept(gw, k, now=now))[0] == "registered"
    members = [m for m, _ in await admin.client.zrange(k.resv, 0, -1, withscores=True)]
    assert members == [k.chat_id]


async def test_accept_uncharged_existing_chat_reserves_again(gw, admin) -> None:
    k = Keys()
    await seed(admin, k, seqs=[done(status="failed")], turns=0, charged=0)
    assert (await accept(gw, k, seq=2))[0] == "registered"
    assert [m for m, _ in await admin.client.zrange(k.resv, 0, -1, withscores=True)] == [k.chat_id]


@pytest.mark.parametrize(
    ("seq", "text", "code"),
    [(2, "새 글", "registered"), (1, "장면", "duplicate"), (1, "다른", "conflict"), (3, "x", "stale")],
    ids=["registered", "duplicate", "conflict", "stale"],
)
async def test_accept_resets_chat_ttl_whenever_hash_exists(gw, admin, seq, text, code) -> None:
    k = Keys()
    await seed(admin, k, seqs=[done()], turns=1, charged=1)
    assert await admin.client.ttl(k.chat) <= 100
    assert (await accept(gw, k, seq=seq, text=text))[0] == code
    assert await admin.client.ttl(k.chat) > TTL_S - 5


# ── start ────────────────────────────────────────────────────────


async def test_start_queued_with_matching_trace_becomes_running(gw, admin) -> None:
    k = Keys()
    await accept(gw, k, trace="T1")
    assert await gw.run("start", [k.chat], [1, "T1"]) == "ok"
    assert await admin.client.hget(k.chat, "msg:1:status") == "running"


@pytest.mark.parametrize(
    ("trace", "status"), [("OTHER", "queued"), ("T1", "running")], ids=["trace", "not-queued"]
)
async def test_start_rejected_on_trace_mismatch_or_not_queued(gw, admin, trace, status) -> None:
    k = Keys()
    await accept(gw, k, trace="T1")
    await admin.client.hset(k.chat, "msg:1:status", status)
    assert await gw.run("start", [k.chat], [1, trace]) == "rejected"
    assert await admin.client.hget(k.chat, "msg:1:status") == status


async def test_start_on_missing_hash_rejected_without_creating_it(gw, admin) -> None:
    k = Keys()
    assert await gw.run("start", [k.chat], [1, "T1"]) == "rejected"
    assert await admin.client.exists(k.chat) == 0


# ── settle ───────────────────────────────────────────────────────


async def running(gw, k: Keys, trace: str = "T1", **kwargs) -> None:
    await accept(gw, k, trace=trace, **kwargs)
    assert await gw.run("start", [k.chat], [kwargs.get("seq", 1), trace]) == "ok"


async def settle(gw, k: Keys, *, seq=1, trace="T1", turn=1, related=True, text="장면", now=None):
    result = {
        "status": "candidates",
        "candidates": [{"seasonNumber": 1, "episodeNumber": 2}],
        "canSubmit": True,
        "turn": turn,
    }
    return await gw.run(
        "settle",
        [k.chat, k.quota, k.resv],
        [
            seq,
            trace,
            json.dumps(result),
            turn,
            "1" if related else "0",
            json.dumps(text, ensure_ascii=False),
            now or now_ms(),
            WINDOW_MS,
            k.chat_id,
        ],
    )


async def test_settle_first_success_charges_and_opens_window(gw, admin) -> None:
    k = Keys()
    await running(gw, k)
    now = now_ms()
    reply = await settle(gw, k, now=now)
    assert reply == ["ok", "1", str(now)]
    fields = await admin.client.hgetall(k.chat)
    assert fields["msg:1:status"] == "succeeded"
    assert json.loads(fields["msg:1:result"])["turn"] == 1
    assert fields["msg:1:turn"] == "1"
    assert fields["turns"] == "1"
    assert fields["charged"] == "1"
    assert json.loads(fields["utterances"]) == ["장면"]
    assert await admin.client.hgetall(k.quota) == {"windowStart": str(now), "used": "1"}
    assert abs(await admin.client.pexpiretime(k.quota) - (now + WINDOW_MS)) <= 1
    assert await admin.client.exists(k.resv) == 0


async def test_settle_increments_existing_window(gw, admin) -> None:
    k = Keys()
    start = await admin.seed_quota(k.uid, used=2)
    await running(gw, k)
    reply = await settle(gw, k)
    assert reply == ["ok", "3", str(start)]


async def test_settle_second_success_same_chat_does_not_charge(gw, admin) -> None:
    k = Keys()
    await running(gw, k)
    await settle(gw, k)
    await running(gw, k, trace="T2", seq=2, text="둘째")
    reply = await settle(gw, k, seq=2, trace="T2", turn=2, text="둘째")
    assert reply[0:2] == ["ok", "1"]
    fields = await admin.client.hgetall(k.chat)
    assert json.loads(fields["utterances"]) == ["장면", "둘째"]
    assert fields["turns"] == "2"


async def test_settle_off_topic_keeps_utterances(gw, admin) -> None:
    k = Keys()
    await running(gw, k)
    await settle(gw, k, related=False)
    assert await admin.client.hget(k.chat, "utterances") == "[]"
    assert await admin.client.hget(k.chat, "turns") == "1"


@pytest.mark.parametrize(
    "text",
    ['따옴표 " 와 \\ 백슬래시', "😀🏽 이모지 </script> / 슬래시", "줄\n바꿈\t탭"],
    ids=["quote-backslash", "emoji-slash", "control"],
)
async def test_settle_appends_utterance_as_valid_json(gw, admin, text) -> None:
    k = Keys()
    await running(gw, k, text=text)
    await settle(gw, k, text=text)
    await running(gw, k, trace="T2", seq=2, text="둘")
    await settle(gw, k, seq=2, trace="T2", turn=2, text="둘")
    assert json.loads(await admin.client.hget(k.chat, "utterances")) == [text, "둘"]


async def test_settle_repeat_after_success_is_already_and_charges_once(gw, admin) -> None:
    k = Keys()
    await running(gw, k)
    assert (await settle(gw, k))[0] == "ok"
    assert (await settle(gw, k))[0] == "already"
    assert await admin.client.hget(k.quota, "used") == "1"


@pytest.mark.parametrize(
    ("trace", "status"),
    [("OTHER", "running"), ("T1", "timed_out"), ("T1", "queued")],
    ids=["trace", "timed-out", "queued"],
)
async def test_settle_rejected_without_writes(gw, admin, trace, status) -> None:
    k = Keys()
    await running(gw, k)
    await admin.client.hset(k.chat, "msg:1:status", status)
    before = await admin.client.hgetall(k.chat)
    assert (await settle(gw, k, trace=trace))[0] == "rejected"
    assert await admin.client.hgetall(k.chat) == before
    assert await admin.client.exists(k.quota) == 0


# ── fail · expire ─────────────────────────────────────────────────


@pytest.mark.parametrize("status", ["queued", "running"], ids=["queued", "running"])
async def test_fail_in_progress_sets_error_and_releases_reservation(gw, admin, status) -> None:
    k = Keys()
    await accept(gw, k, trace="T1")
    await admin.client.hset(k.chat, "msg:1:status", status)
    assert await gw.run("fail", [k.chat, k.resv], [1, "T1", "recall-unsupported", k.chat_id]) == "ok"
    fields = await admin.client.hgetall(k.chat)
    assert fields["msg:1:status"] == "failed"
    assert fields["msg:1:error"] == "recall-unsupported"
    assert await admin.client.exists(k.resv, k.quota) == 0


@pytest.mark.parametrize(
    ("trace", "status"), [("OTHER", "running"), ("T1", "succeeded")], ids=["trace", "final"]
)
async def test_fail_rejected_on_mismatch_or_final(gw, admin, trace, status) -> None:
    k = Keys()
    await accept(gw, k, trace="T1")
    await admin.client.hset(k.chat, "msg:1:status", status)
    assert (
        await gw.run("fail", [k.chat, k.resv], [1, trace, "recall-upstream-failed", k.chat_id]) == "rejected"
    )
    assert await admin.client.hget(k.chat, "msg:1:status") == status


async def test_expire_job_mode_requires_matching_trace(gw, admin) -> None:
    k = Keys()
    await running(gw, k)
    assert await gw.run("expire", [k.chat, k.resv], [1, "job", "OTHER", now_ms(), k.chat_id]) == "rejected"
    assert await gw.run("expire", [k.chat, k.resv], [1, "job", "T1", now_ms(), k.chat_id]) == "ok"
    fields = await admin.client.hgetall(k.chat)
    assert fields["msg:1:status"] == "timed_out"
    assert fields["msg:1:error"] == "recall-timeout"
    assert await admin.client.exists(k.resv) == 0


async def test_expire_reaper_mode_requires_deadline_passed(gw, admin) -> None:
    k = Keys()
    now = now_ms()
    await accept(gw, k, trace="T1", now=now)
    deadline = now + 45_000
    assert await gw.run("expire", [k.chat, k.resv], [1, "reaper", "", deadline - 1, k.chat_id]) == "rejected"
    assert await gw.run("expire", [k.chat, k.resv], [1, "reaper", "", deadline, k.chat_id]) == "ok"
    assert await gw.run("expire", [k.chat, k.resv], [1, "reaper", "", deadline + 5, k.chat_id]) == "rejected"


# ── quota_read ───────────────────────────────────────────────────


async def test_quota_read_returns_counts_or_nils(gw, admin) -> None:
    k = Keys()
    assert await gw.run("quota_read", [k.quota], []) == [None, None]
    start = await admin.seed_quota(k.uid, used=2)
    assert await gw.run("quota_read", [k.quota], []) == ["2", str(start)]


# ── 케이스 107 ───────────────────────────────────────────────────


async def command_calls(admin: RedisAdmin, name: str) -> int:
    stats = await admin.client.info("commandstats")
    return int(stats.get(f"cmdstat_{name}", {}).get("calls", 0))


@pytest.mark.case(107)
async def test_script_flush_then_accept_loads_script_and_retries_once(gw, admin) -> None:
    k = Keys()
    await accept(gw, k)  # 캐시에 적재된 상태
    await admin.client.script_flush()
    loads_before = await command_calls(admin, "script|load")
    evalsha_before = await command_calls(admin, "evalsha")
    reply = await accept(gw, Keys())
    assert reply[0] == "registered"
    assert await command_calls(admin, "script|load") - loads_before == 1
    assert await command_calls(admin, "evalsha") - evalsha_before == 2


@pytest.mark.case(107)
async def test_script_flush_then_pipeline_read_reloads_quota_read(gw, admin) -> None:
    k = Keys()
    await accept(gw, k)
    await admin.client.script_flush()
    fields, quota = await gw.read_chat(k.chat, k.quota)
    assert fields["lastSeq"] == "1"
    assert quota == [None, None]


# ── 메모리 가득(LD-4) ─────────────────────────────────────────────


@pytest.mark.case(34)
async def test_accept_under_oom_is_refused_before_any_write(gw, admin) -> None:
    """셔뱅이 없으면 앞선 ZREMRANGEBYSCORE가 「첫 쓰기」가 돼 뒤의 HSET이 OOM 검사를 비껴간다."""
    from app.episode_recall.store import RedisUnavailable

    k = Keys()
    await admin.seed_resv(k.uid, {"stale": 1})
    await admin.client.config_set("maxmemory", "1")
    try:
        with pytest.raises(RedisUnavailable):
            await accept(gw, k)
    finally:
        await admin.client.config_set("maxmemory", "0")
    assert await admin.client.exists(k.chat) == 0
    assert await admin.client.zcard(k.resv) == 1


async def test_quota_read_still_reads_under_oom(gw, admin) -> None:
    k = Keys()
    start = await admin.seed_quota(k.uid, used=1)
    await admin.client.config_set("maxmemory", "1")
    try:
        assert await gw.run("quota_read", [k.quota], []) == ["1", str(start)]
    finally:
        await admin.client.config_set("maxmemory", "0")
