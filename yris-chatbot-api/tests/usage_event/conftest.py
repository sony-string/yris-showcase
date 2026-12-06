"""이용 사건 시험 fixture.

- 기록 켜기는 모듈 상태라 시험 사이에 새지 않게 시험마다 끈다. 직접 조립하는 시험은 `usage_events_on`으로
  켜고, 앱 조립 시험은 환경변수 `YRIS_USAGE_EVENTS_ENABLED`로 켠다.
- 마커 `pg`는 가이드 챗봇 DB(`YRIS_TEST_CHAT_PG_DSN`)다 — fixture는 `tests/guide_chat/conftest.py`의 것을
  같이 쓴다.
"""

from __future__ import annotations

import os
from collections.abc import Iterator

import pytest
from app import usage_event

from tests.guide_chat.conftest import (  # noqa: F401 — 가이드 챗봇 fixture를 이 폴더에도 건다
    PG_DSN,
    core_api,
    migrated,
    no_external_network,
    pool,
    redis,
)


def pytest_collection_modifyitems(config: pytest.Config, items: list[pytest.Item]) -> None:
    if PG_DSN:
        return
    if os.environ.get("YRIS_TEST_REQUIRE_CHAT_PG") == "1":
        raise pytest.UsageError("YRIS_TEST_REQUIRE_CHAT_PG=1인데 YRIS_TEST_CHAT_PG_DSN이 없다")
    skip = pytest.mark.skip(reason="YRIS_TEST_CHAT_PG_DSN 미설정 — 마커 pg 시험 건너뜀")
    for item in items:
        if "pg" in item.keywords and "usage_event" in item.path.parts:
            item.add_marker(skip)


@pytest.fixture(autouse=True)
def usage_events_reset() -> Iterator[None]:
    yield
    usage_event.configure(False)


@pytest.fixture
def usage_events_on() -> Iterator[None]:
    usage_event.configure(True)
    yield
    usage_event.configure(False)
