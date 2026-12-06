"""`-m pg` 적합성 — 자막 줄거리 노드가 실 PostgreSQL 저장소(수집 판정 장부 0189 + 줄거리 0191) 위에서 돈다.

인메모리 기판에서는 판정 시각과 판의 `basis_decided_at`이 같은 파이썬 객체라 늘 같다. PG에서는 두 표가
시각을 따로 저장·복원하므로, 왕복에서 정밀도·시간대가 어긋나면 활성 판이 「다른 판정의 판」으로 읽혀 매 잡
다시 만든다(재지출). 같은 입력 실패의 시도 수 올리기와 해석기의 줄거리 읽기도 같은 표 위에서 잰다.

YRIS_TEST_PG_DSN 미설정 시 전량 skip.
"""

from __future__ import annotations

import json
import os
import re
from dataclasses import replace

import pytest
from adapters.base import Provenance
from llm.prompts_synopsis import SynopsisPromptStore
from orchestration.job import EpisodeRange
from pipeline.collect.plot_basis import PLOT_BASIS_SUBTITLE, REASON_THIN_WIKI_PLOT, PlotBasisDecision
from pipeline.collect.store import SourceChunk
from pipeline.collect.store_pg import PostgresCollectStore
from pipeline.plot_source import PlotSourceResolver
from pipeline.store_pg_base import PgDatabase
from pipeline.subtitle.synopsis.config import SynopsisConfig
from pipeline.subtitle.synopsis.node import SubtitleSynopsisNode
from pipeline.subtitle.synopsis.store import STATUS_ISOLATED
from pipeline.subtitle.synopsis.store_pg import PostgresSynopsisStore

from tests.support.builders import config_snapshot, make_spec
from tests.support.pg_store_fixtures import (
    create_store_database,
    drop_store_database,
    live_precondition,
    truncate_all,
)
from tests.support.subtitle_support import FakeEpisodeAxis, FakeSubtitleSource, node_context, subtitle_doc

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
ANIME = 153288
_SENTENCES = [f"Someone spoke about the plan in scene {k}." for k in range(6)]


@pytest.fixture(scope="module")
def store_dsn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    pytest.importorskip("psycopg")
    reason = live_precondition(_DSN)
    if reason:
        pytest.skip(reason)
    dsn = create_store_database(_DSN)
    yield dsn
    drop_store_database(_DSN)


@pytest.fixture
def db(store_dsn):
    truncate_all(store_dsn)
    database = PgDatabase(dsn=store_dsn)
    yield database
    database.close()


class _Names:
    def character_cast(self, anime_id):
        return []

    def registered_names(self, anime_id):
        return []

    def policy_surfaces(self, anime_id):
        return []

    def is_forward_vocab(self, term):
        return False

    def work_title(self, anime_id):
        return "Test Work"


class _Llm:
    def __init__(self, sentences) -> None:
        self._sentences = sentences
        self.calls = 0

    def complete_structured(self, *, model, system, user, schema, purpose=""):
        self.calls += 1
        if purpose == "subtitle:synopsis":
            return json.dumps({"sentences": [{"text": t, "lines": [1]} for t in self._sentences]})
        ids = re.findall(r"^### (s\d+)$", user, flags=re.MULTILINE)
        return json.dumps({"verdicts": [{"id": i, "verdict": "supported", "reason": "ok"} for i in ids]})


def _node(db, llm) -> tuple[SubtitleSynopsisNode, PostgresCollectStore, PostgresSynopsisStore]:
    collect = PostgresCollectStore(db)
    collect.record_plot_basis(
        PlotBasisDecision(ANIME, 1, PLOT_BASIS_SUBTITLE, REASON_THIN_WIKI_PLOT, 300, 1500)
    )
    store = PostgresSynopsisStore(db)
    node = SubtitleSynopsisNode(
        store=store,
        plot_basis=collect,
        adapter=FakeSubtitleSource(docs={1: subtitle_doc([f"大事な話がある{n}" for n in range(12)])}),
        axis=FakeEpisodeAxis([1]),
        names=_Names(),
        llm=llm,
        prompts=SynopsisPromptStore(),
        config=SynopsisConfig(
            rewrite_rounds=1, min_sentences=5, drop_signal_ratio=0.3, max_attempts_per_input=2,
            call_retry_k=0, context_rows=2,
        ),
    )
    return node, collect, store


def _run(node):
    job = make_spec(anime_id=ANIME, episode_range=EpisodeRange(start=1, end=1))
    base = config_snapshot()
    models = {**base.models, "subtitle_synopsis": "fake-sol", "subtitle_verify": "fake-flash"}
    snap = replace(base, models=models)
    ctx, _ = node_context(job, snap)
    for unit in node.plan(job, snap):
        if not node.exists(unit):
            node.run(unit, ctx)
    return node.plan(job, snap)


def test_pg_an_accepted_version_stays_current_across_the_basis_stamp_round_trip(db) -> None:
    llm = _Llm(_SENTENCES)
    node, collect, store = _node(db, llm)

    (unit,) = _run(node)
    calls = llm.calls
    _run(node)

    assert node.exists(unit)  # 판정 시각 ↔ 판 시각이 PG 왕복 뒤에도 같다
    assert llm.calls == calls  # 두 번째 잡은 재지출 0
    assert store.active(ANIME, 1).basis_decided_at == collect.get_plot_basis(ANIME, 1).decided_at


def test_pg_the_resolver_reads_the_stored_synopsis_and_the_union(db) -> None:
    node, collect, store = _node(db, _Llm(_SENTENCES))
    collect.write_source_chunk(
        SourceChunk(ANIME, 1, "r1", "Next time: a plan.", (), (), Provenance(source="fandom", revision="r1"))
    )
    _run(node)
    resolver = PlotSourceResolver(collect=collect, synopsis=store)

    assert resolver.lines(ANIME, 1) == tuple(_SENTENCES)
    assert resolver.prose_by_episode(ANIME, [1]) == [(1, "\n".join([*_SENTENCES, "Next time: a plan."]))]
    assert resolver.fandom_lines(ANIME, 1) == ["Next time: a plan."]


def test_pg_repeated_failures_with_the_same_input_bump_one_version_and_then_stop(db) -> None:
    llm = _Llm(_SENTENCES[:2])  # 최소 문장 미만 — 격리
    node, _collect, store = _node(db, llm)

    _run(node)
    _run(node)
    calls = llm.calls
    _run(node)

    latest = store.latest(ANIME, 1)
    assert latest.status == STATUS_ISOLATED and latest.version == 1 and latest.attempt_count == 2
    assert llm.calls == calls
