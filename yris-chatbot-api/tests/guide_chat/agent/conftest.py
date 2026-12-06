"""답변 엔진 시험 fixture(SPEC-FDH-12-chatbot-core §4.2 티어).

- 마커 없는 단위: LLM · DB 없음 — 모델은 대역(`ScriptedModel` · `MockTransport`), 코퍼스는
  `support.stub_work`.
- 마커 `pg`: 합성 코퍼스를 넣은 **전용** 코퍼스 DB(`YRIS_TEST_CORPUS_DSN` — 세션에 한 번 스키마를
  바닥부터 다시 만든다)와 `YRIS_TEST_CHAT_PG_DSN`의 자막 색인. 둘 중 하나라도 없으면 건너뛰고
  `YRIS_TEST_REQUIRE_CHAT_PG=1`이면 실패.
"""

from __future__ import annotations

import os
from collections.abc import Iterator
from pathlib import Path

import psycopg
import pytest
from app.guide_chat.agent.corpus import Corpus
from app.guide_chat.store import build_read_pool

from tests.guide_chat.agent import corpus_data

CORPUS_DSN = os.environ.get("YRIS_TEST_CORPUS_DSN")
_HERE = Path(__file__).parent


def pytest_collection_modifyitems(config: pytest.Config, items: list[pytest.Item]) -> None:
    if CORPUS_DSN:
        return
    if os.environ.get("YRIS_TEST_REQUIRE_CHAT_PG") == "1":
        raise pytest.UsageError("YRIS_TEST_REQUIRE_CHAT_PG=1인데 YRIS_TEST_CORPUS_DSN이 없다")
    skip = pytest.mark.skip(reason="YRIS_TEST_CORPUS_DSN 미설정 — 합성 코퍼스 시험 건너뜀")
    for item in items:
        if "pg" in item.keywords and _HERE in item.path.parents:
            item.add_marker(skip)


@pytest.fixture(scope="session")
def corpus_dsn() -> str:
    """코퍼스 시험 DB — 세션에 한 번 최소 스키마와 합성 행을 바닥부터 다시 넣는다."""
    assert CORPUS_DSN is not None
    corpus_data.seed(CORPUS_DSN)
    return CORPUS_DSN


@pytest.fixture
def index_dsn(migrated: str) -> str:
    """자막 색인(`yris_chatbot.subtitle_embedding`)을 합성 행으로 채운 시험 DB."""
    with psycopg.connect(migrated, autocommit=True) as conn:
        corpus_data.seed_index(conn)
    return migrated


@pytest.fixture
def corpus(corpus_dsn: str, index_dsn: str) -> Iterator[Corpus]:
    """운영과 같은 읽기 전용 풀 둘 위의 `Corpus` — 시험마다 새로 만든다(캐시가 시험끼리 섞이지 않게)."""
    corpus_pool = build_read_pool(corpus_dsn, max_size=4)
    index_pool = build_read_pool(index_dsn, max_size=4)
    corpus_pool.open()
    index_pool.open()
    try:
        yield Corpus(corpus_pool, index_pool)
    finally:
        corpus_pool.close()
        index_pool.close()
