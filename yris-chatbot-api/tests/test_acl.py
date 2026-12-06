"""Redis 키·명령 범위(SPEC §4 시험용 ACL 사용자·§6 명령 표) — 케이스 93.

모든 실 Redis 시험이 이미 시험용 ACL 사용자로 돈다. 여기서는 흐름 전체를 한 번에 돌린 뒤 Redis
`ACL LOG`에 이 사용자의 거절이 하나도 없음을 확인한다(`CLIENT SETINFO` 시도도 거절로 남는다).
"""

from __future__ import annotations

import asyncio

import pytest

from tests.support.fakes import ScriptedEngine, Step, related
from tests.support.harness import CHATBOT_USER, Harness, base_env, message, new_chat_id, now_ms

pytestmark = pytest.mark.redis


@pytest.mark.case(93)
async def test_chatbot_acl_user_needs_no_other_commands(admin, redis_url) -> None:
    await admin.client.execute_command("ACL", "LOG", "RESET")
    engine = ScriptedEngine(default=Step(outcome=related((1, 1)), delay=0.3))
    async with Harness(base_env(redis_url), engine=engine) as h:
        chat = new_chat_id()
        assert (await h.post(chat, message())).status_code == 202
        waited = await h.get_chat(chat)  # 대기 GET(HGET 반복)
        assert waited.json()["last"]["status"] == "succeeded"
        assert (await h.post(chat, message())).status_code == 202  # 같은 순번(중복)
        assert (await h.post(chat, message(seq=2, text="둘"))).status_code == 202
        await h.drain()
        assert (await h.quota()).status_code == 200
        orphan = new_chat_id()
        await admin.seed_chat(
            h.uid,
            orphan,
            {
                "lastSeq": 1,
                "msg:1:status": "running",
                "msg:1:deadlineAt": now_ms() - 1,
                "turns": 0,
                "charged": 0,
                "animeId": 3,
                "lang": "ko",
                "utterances": "[]",
            },
        )
        assert (await h.get_chat(orphan)).json()["last"]["status"] == "timed_out"  # 조회가 부르는 만료
        await admin.client.script_flush()
        assert (await h.quota()).status_code == 200  # NOSCRIPT → SCRIPT LOAD
        await asyncio.sleep(0)
    entries = await admin.client.execute_command("ACL", "LOG")
    denied = [e for e in entries if _field(e, "username") == CHATBOT_USER]
    assert denied == [], denied


def _field(entry, name: str):
    if isinstance(entry, dict):
        return entry.get(name)
    pairs = dict(zip(entry[::2], entry[1::2], strict=False))
    return pairs.get(name)
