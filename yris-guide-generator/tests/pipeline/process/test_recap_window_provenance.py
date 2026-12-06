"""recap 창 완결 판정 — **결정론 수집 delta는 시청 진행 증거가 아니다**.

곡 자산 유래 06 delta(provenance `collected`)는 회차를 수집하지 않아도 작품 음악 표만으로 첫 등장
회차에 깔린다. 그 좌표를 "다 본 시점"으로 읽으면 1화만 수집한 잡에서 창이 1156화까지 열린다 —
실측 결과가 **미시청 구간 recap 37건 + 그만큼의 LLM 콜**이었다("window:25-36 = RUN! RUN! RUN!이
ED다"). 시청 진행 증거는 추출계 delta만이다.
"""

from __future__ import annotations

from observability.trace import CollectingAlertSink, RunObserver
from orchestration.nodes import NodeContext
from pipeline.materialize.relevance import SharedRelevance
from pipeline.process.config import ProcessConfig
from pipeline.process.models import PROVENANCE_COLLECTED, SummaryKind, UnitKind
from pipeline.process.node import ProcessNode

from tests.support.builders import config_snapshot, make_spec
from tests.support.process_builders import (
    FakeEmbeddingClient,
    FakeGlossaryLlm,
    FakeRosterSource,
    FakeSummaryLlm,
    InMemoryProcessRepository,
    make_delta,
)

ANIME = 42


def _cfg() -> ProcessConfig:
    return ProcessConfig(
        embedding_dimension=8,
        embedding_char_cap=1000,
        ko_name_coverage_threshold=0.8,
        person_deterministic_stage_threshold=0.0,
        recap_window_k=3,
        rollup_interval_k=12,
        sweep_min_episodes=2,
        sweep_min_frequency=2,
        season_summary_max_sentences=3,
        season_summary_max_chars=600,
        season_summary_retry_k=2,
        topic_collision_threshold=0.7,
        cast_match_ratio_min=0.5,
    )


def _node(repo: InMemoryProcessRepository) -> ProcessNode:
    return ProcessNode(
        repository=repo,
        embedding_client=FakeEmbeddingClient(),
        glossary_llm=FakeGlossaryLlm(),
        summary_llm=FakeSummaryLlm(),
        roster_source=FakeRosterSource(),
        relevance=SharedRelevance(),
        process_config=_cfg(),
    )


def _run_summary(node: ProcessNode) -> None:
    spec = make_spec(anime_id=ANIME)
    ctx = NodeContext(
        job=spec,
        config=config_snapshot(),
        observer=RunObserver.for_job(spec.job_id, CollectingAlertSink()),
    )
    for unit in node.plan(spec, ctx.config):
        if unit.coords["kind"] == UnitKind.SUMMARY.value:
            node.run(unit, ctx)


def _recaps(repo: InMemoryProcessRepository) -> list[str]:
    return [s.unit_id for s in repo.reading_summaries(ANIME) if s.kind is SummaryKind.RECAP]


def _repo() -> InMemoryProcessRepository:
    return InMemoryProcessRepository()


def test_collected_song_delta_never_opens_a_recap_window() -> None:
    """1화만 수집했는데 곡 delta가 1156화에 앉은 상태 — 창이 열리면 미시청 구간 recap이 생긴다."""
    repo = _repo()
    repo.deltas[ANIME] = [
        make_delta("d1", block="episode-summary", text="E1.", n=1),
        make_delta(
            "song-late",
            block="music-releases",
            text="",
            n=1156,
            provenance=PROVENANCE_COLLECTED,
        ),
    ]
    _run_summary(_node(repo))
    assert _recaps(repo) == []


def test_extracted_deltas_still_open_the_window() -> None:
    """추출계 delta는 종전대로 창을 연다 — 제외가 recap 자체를 끄면 안 된다."""
    repo = _repo()
    repo.deltas[ANIME] = [
        make_delta(f"d{n}", block="episode-summary", text=f"E{n}.", n=n) for n in (1, 2, 3)
    ]
    _run_summary(_node(repo))
    assert _recaps(repo) == ["window:1-3"]


def test_collected_delta_is_not_recap_content_either() -> None:
    """모수에서만 빼면 수집 delta 하나로 선 창의 내용이 곡 한 줄뿐인 빈 recap이 된다."""
    repo = _repo()
    repo.deltas[ANIME] = [
        make_delta(f"d{n}", block="episode-summary", text=f"E{n}.", n=n) for n in (1, 2, 3, 4, 5, 6)
    ]
    repo.deltas[ANIME].append(
        make_delta("song-1", block="music-releases", text="", n=1, provenance=PROVENANCE_COLLECTED)
    )
    node = _node(repo)
    _run_summary(node)
    windows = node._recap_windows(ANIME)  # 창 구성 자체가 이 스위트의 대상
    assert [(start, end) for start, end, _ in windows] == [(1, 3), (4, 6)]
    assert all(
        d.provenance != PROVENANCE_COLLECTED for _s, _e, group in windows for d in group
    )
