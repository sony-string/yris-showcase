"""시험 공용 fixture.

실 Redis 시험(마커 `redis`)은 `YRIS_TEST_REDIS_URL`(관리 연결, 기본 사용자·db 0)이 있어야 돈다 —
로컬 전용이고 PR CI·태그 배포 시험은 `-m "not eval and not redis and not pg"`로 뺀다(SPEC §4·§7 작업 2).
URL이 없으면 건너뛰되, `YRIS_TEST_REQUIRE_REDIS=1`이면 실패시킨다 — 실 Redis로 돌리려던 실행이 조용히
건너뛰어 초록이 되는 것을 막는다. 시험마다 FLUSHDB로 비우고, 시험용 ACL 사용자(SPEC §4 — 키
`recall:*`와 §6 명령 표만)를 만든다.
"""

from __future__ import annotations

import io
import json
import logging
import os
from collections.abc import AsyncIterator, Iterator
from typing import Any

import pytest
from app.episode_recall.obs.logging import build_handler

from tests.support.fakes import SEARCH_QUERY
from tests.support.harness import (
    CHATBOT_PASSWORD,
    DEFAULT_TEXT,
    ENGINE_API_KEY,
    ENGINE_DB_PASSWORD,
    PG_CHATBOT_PASSWORD,
    RedisAdmin,
)
from tests.support.tokens import ACCESS_SECRET, REFRESH_SECRET

REDIS_URL = os.environ.get("YRIS_TEST_REDIS_URL")
REQUIRE_REDIS = os.environ.get("YRIS_TEST_REQUIRE_REDIS") == "1"
# 근거 뷰 PG(마커 `pg`, engine 슬라이스, 로컬 전용) — superuser DSN. 준비는 `python -m evalset.pgload`.
# Redis와 같이 URL이 없으면 건너뛰고, `YRIS_TEST_REQUIRE_PG=1`이면 실패시킨다.
PG_DSN = os.environ.get("YRIS_TEST_PG_DSN")
REQUIRE_PG = os.environ.get("YRIS_TEST_REQUIRE_PG") == "1"
# `pg` 마커를 가이드 챗봇 DB(`YRIS_TEST_CHAT_PG_DSN`)로 가르는 폴더 — 각 폴더의 conftest.py가 건너뜀을 정한다
CHAT_PG_FOLDERS = frozenset({"guide_chat", "usage_event"})


def pytest_collection_modifyitems(config: pytest.Config, items: list[pytest.Item]) -> None:
    _skip_unless(items, "redis", REDIS_URL, "YRIS_TEST_REDIS_URL", REQUIRE_REDIS, "YRIS_TEST_REQUIRE_REDIS")
    _skip_unless(items, "pg", PG_DSN, "YRIS_TEST_PG_DSN", REQUIRE_PG, "YRIS_TEST_REQUIRE_PG")
    # 모델 층 Eval(실 API·비용)은 `-m eval`로 고른 실행에서만 돈다 — 그냥 `uv run pytest`로는 건너뜀
    if "eval" not in (config.option.markexpr or "").replace("not eval", ""):
        skip = pytest.mark.skip(reason="모델 층 Eval — `-m eval`로만 실행")
        for item in items:
            # 마커로 본다 — `keywords`는 폴더 이름도 담아 `tests/guide_chat/eval/`의 유닛 시험까지 건너뛰었다
            if item.get_closest_marker("eval"):
                item.add_marker(skip)


def _skip_unless(
    items: list[pytest.Item], marker: str, value: str | None, name: str, required: bool, require_name: str
) -> None:
    if value:
        return
    if required:
        raise pytest.UsageError(f"{require_name}=1인데 {name}이 없다")
    skip = pytest.mark.skip(reason=f"{name} 미설정 — 마커 {marker} 시험 건너뜀")
    for item in items:
        # 가이드 챗봇의 `pg` 시험은 다른 DB(`YRIS_TEST_CHAT_PG_DSN`)를 쓴다 — 그쪽 conftest.py가 가른다
        # (이용 사건 시험도 가이드 챗봇 DB를 쓴다)
        chat_pg = marker == "pg" and not CHAT_PG_FOLDERS.isdisjoint(item.path.parts)
        if marker in item.keywords and not chat_pg:
            item.add_marker(skip)


@pytest.fixture
def redis_url() -> str:
    assert REDIS_URL is not None
    return REDIS_URL


@pytest.fixture
async def admin(redis_url: str) -> AsyncIterator[RedisAdmin]:
    client = RedisAdmin(redis_url)
    await client.client.flushdb()
    await client.client.config_set("maxmemory", "0")
    await client.ensure_acl_user()
    try:
        yield client
    finally:
        await client.client.config_set("maxmemory", "0")
        await client.aclose()


class LogCapture:
    def __init__(self) -> None:
        self.stream = io.StringIO()

    def lines(self) -> list[dict[str, Any]]:
        return [json.loads(line) for line in self.stream.getvalue().splitlines() if line.strip()]

    def text(self) -> str:
        return self.stream.getvalue()


# 로그에 절대 나오면 안 되는 값(케이스 86) — 모든 시험의 로그를 운영 핸들러로 받아 끝에 검사한다.
FORBIDDEN_IN_LOGS = (
    ACCESS_SECRET,
    REFRESH_SECRET,
    CHATBOT_PASSWORD,
    "sk-test",
    ENGINE_API_KEY,
    ENGINE_DB_PASSWORD,
    PG_CHATBOT_PASSWORD,
    DEFAULT_TEXT,
    SEARCH_QUERY,
    "EVIDENCE-BODY",
    "CLUE-SUMMARY",
    "eyJ",  # JWT 머리(base64 `{"`)
    "ip-hash-key-for-tests",  # 가이드 챗봇 IP 해시 키(`tests/support/chat_env.py`)
)


@pytest.fixture(autouse=True)
def forbidden_log_guard() -> Iterator[None]:
    capture = LogCapture()
    handler = build_handler(capture.stream)
    root = logging.getLogger()
    previous = root.level
    root.addHandler(handler)
    root.setLevel(logging.INFO)
    try:
        yield
    finally:
        root.removeHandler(handler)
        root.setLevel(previous)
    text = capture.text()
    leaked = [value for value in FORBIDDEN_IN_LOGS if value in text]
    assert not leaked, f"로그에 금지 내용: {leaked}"


@pytest.fixture
def logs() -> Iterator[LogCapture]:
    """운영과 같은 JSON 핸들러(금지 내용 필터 포함)로 루트 로그를 받는다."""
    capture = LogCapture()
    handler = build_handler(capture.stream)
    root = logging.getLogger()
    previous = root.level
    root.addHandler(handler)
    root.setLevel(logging.INFO)
    try:
        yield capture
    finally:
        root.removeHandler(handler)
        root.setLevel(previous)
