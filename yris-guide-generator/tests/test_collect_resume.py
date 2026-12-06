"""collect 재수집 멱등·덮어쓰기 — **러너 경유 통합 경로**(거짓 초록 제거, 케이스 26·27).

결함 6 회귀: 멱등 단위가 content-addressed by (anime_id, episode_ordinal, source_revision)로 성립해,
러너의 2단 스킵(`latest_completed_unit`가 unit_key 단위)이 원본 리비전 변경 회차를 **새 단위로 보고
`run`에 도달**시키는지 실제 DagRunner로 검증한다. store 직접 호출이 아니라 러너 경유라 "덮어쓰기+재추출
표시" 경로가 통합 시스템에서 도달 가능함을 단정(store 직접 테스트의 은폐 제거).
"""

from __future__ import annotations

import uuid

from observability.trace import CollectingAlertSink, RunObserver
from orchestration.dag import COLLECT
from orchestration.job import EpisodeRange, JobSpec, JobType
from orchestration.runner import DagRunner
from orchestration.store_memory import InMemoryJobStore
from pipeline.collect.node import CollectAdapters, CollectNode
from pipeline.collect.store import InMemoryCollectStore

from tests.support.builders import (
    MutableClock,
    OutputStore,
    config_snapshot,
    full_registry,
    place_running_job,
)
from tests.support.wiki_fixtures import ANIME_JJK, SHORT_PLOT_SETTINGS, FandomAdapter, jjk_transport, no_sleep

_EPISODES = [1, 2, 3, 4, 5, 6]


def _collect_node(transport: object, store: InMemoryCollectStore) -> CollectNode:
    fandom = FandomAdapter(transport, backoff=no_sleep())
    return CollectNode(settings=SHORT_PLOT_SETTINGS, adapters=CollectAdapters(fandom=fandom), store=store)


def _onboarding_spec(job_id: int) -> JobSpec:
    return JobSpec(
        job_id=uuid.UUID(int=job_id),
        job_type=JobType.ONBOARDING,
        anime_id=ANIME_JJK,
        episode_range=EpisodeRange(),  # 전체
    )


def _run_through_runner(job_store: InMemoryJobStore, collect_node: CollectNode, spec: JobSpec) -> None:
    """실제 DagRunner로 온보딩 잡 1회 실행(collect 오버라이드, 나머지 8노드는 픽스처 통과)."""
    clock = MutableClock()
    place_running_job(job_store, spec, clock, snapshot=config_snapshot().as_snapshot())
    registry = full_registry(
        episodes=_EPISODES, outputs=OutputStore(), overrides={COLLECT: collect_node}
    )
    observer = RunObserver.for_job(spec.job_id, CollectingAlertSink())
    DagRunner(store=job_store, nodes=registry, digesters={}, clock=clock).run(
        spec, config_snapshot(), observer
    )


def test_revision_change_reaches_run_and_overwrites_via_runner() -> None:
    """케이스 27(러너 경유) — 원본 리비전 변경 회차는 2단 스킵을 통과해 run 도달 → 덮어쓰기+재추출 표시.

    리비전 무변경 회차는 스킵(중복 산출 0 — 케이스 26). 러너의 `latest_completed_unit`가 unit_key(리비전
    포함) 단위라 변경 회차는 새 키 = 미완료 = 실행된다.
    """
    collect_store = InMemoryCollectStore()
    job_store = InMemoryJobStore()

    # 온보딩 1회 — 전 회차 수집(리비전 jjk-r{n}).
    node_v1 = _collect_node(jjk_transport(), collect_store)
    _run_through_runner(job_store, node_v1, _onboarding_spec(1001))
    assert collect_store.get_source_chunk(ANIME_JJK, 1).source_revision == "jjk-r1"
    assert not collect_store.get_source_chunk(ANIME_JJK, 1).needs_reextract

    # 위키 원본 리비전 변경(회차 1만 사후 보강) — 새 프로세스(새 노드) + 같은 DB(collect_store·job_store).
    transport_v2 = jjk_transport()
    transport_v2.responses["episodes_category"]["pages"][0]["revision"] = "jjk-r1b"  # 회차 1 리비전 변경
    transport_v2.responses["allpages"]["pages"][0]["revision"] = "jjk-r1b"
    transport_v2.plots[1] = ("Episode 1 revised plot. Nothing spoilery.", "jjk-r1b")
    node_v2 = _collect_node(transport_v2, collect_store)
    _run_through_runner(job_store, node_v2, _onboarding_spec(1002))

    # 회차 1: run 도달 → 덮어쓰기 + 재추출 표시(러너 스킵 우회).
    chunk1 = collect_store.get_source_chunk(ANIME_JJK, 1)
    assert chunk1.source_revision == "jjk-r1b"  # 최신본으로 덮어쓰기
    assert chunk1.needs_reextract  # 재추출 대상 표시(도달 가능 — 거짓 초록 아님)
    # 회차 2: 리비전 무변경 → 러너 2단 스킵(중복 산출 0), 재추출 표시 없음.
    chunk2 = collect_store.get_source_chunk(ANIME_JJK, 2)
    assert chunk2.source_revision == "jjk-r2"
    assert not chunk2.needs_reextract


def test_unchanged_revision_resubmit_is_fully_skipped_via_runner() -> None:
    """케이스 26(러너 경유) — 리비전 전 회차 무변경 재제출은 전량 2단 스킵(덮어쓰기·재추출 표시 0)."""
    collect_store = InMemoryCollectStore()
    job_store = InMemoryJobStore()

    node_v1 = _collect_node(jjk_transport(), collect_store)
    _run_through_runner(job_store, node_v1, _onboarding_spec(2001))

    node_v2 = _collect_node(jjk_transport(), collect_store)
    _run_through_runner(job_store, node_v2, _onboarding_spec(2002))

    # 전 회차 리비전 무변경 → 어느 회차도 재추출 표시 없음(멱등 스킵 — 중복 산출 0).
    assert all(not collect_store.get_source_chunk(ANIME_JJK, n).needs_reextract for n in _EPISODES)
