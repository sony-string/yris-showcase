"""TMDB 회차 제목 매핑 — 큐 적재도 요청 구간까지.

실검수 실측: 1~3화만 요청한 온보딩 잡의 교정 큐에 **58행**이 남았다. 내역은 시즌 0 스페셜 37건 +
방영일·제목이 어긋난 정규 회차 21건(그중 8건은 축에 아직 없는 미방영분)이다. 결합 규칙은 정상
동작했고 — 위치 매칭 금지·방영일·제목 축 — 남은 것은 그 규칙으로 결정적으로 못 가린 잔여였다.
문제는 그 잔여를 **전량 큐에 앉힌 것**이다: 3화까지 요청한 잡의 큐에 앉은 스페셜·미방영분은 대응할
회차가 축에 아예 없어 어드민이 영영 확정할 수 없고, 매 런 다시 생성돼 상주한다.

여기서 고정하는 계약:
  ① 요청 구간 회차가 전부 제목을 받았으면 잔여는 큐에 오르지 않는다(확정할 것이 남지 않았다).
  ② 요청 구간에 아직 빈 회차가 있어도, 그 구간의 방영일 창 밖 항목은 오르지 않는다.
  ③ 드롭은 조용하지 않다 — 건수가 관측에 남는다.
  ④ 범위 한정이 교정 채널을 죽이지 않는다 — 큐에 남은 행은 확정 → 소화 → 다음 런 결합으로 이어진다.
"""

from __future__ import annotations

import uuid
from datetime import UTC, datetime
from typing import Any

from contracts import enums
from orchestration.job import EpisodeRange, JobSpec, JobType
from pipeline.collect.commands import SOURCE_MAPPING_CORRECT, make_source_mapping_correct_digester
from pipeline.collect.node import CollectAdapters, CollectNode
from pipeline.collect.store import InMemoryCollectStore

from tests.support.publish_fixtures import make_contract_store, node_context
from tests.support.wiki_fixtures import (
    ANIME_ONEPIECE,
    SHORT_PLOT_SETTINGS,
    build_fandom_onepiece_early,
    onepiece_early_tmdb_episodes,
    tmdb_transport,
)

_ACTOR = "김검수"
_AT = datetime(2026, 8, 4, 12, 0, 0, tzinfo=UTC)


def _job(start: int, end: int) -> JobSpec:
    return JobSpec(
        job_id=uuid.UUID(int=17),
        job_type=JobType.ONBOARDING,
        anime_id=ANIME_ONEPIECE,
        episode_range=EpisodeRange(start=start, end=end),
    )


def _residue() -> list[dict[str, Any]]:
    """실측 잔여의 형상 3종 — 시즌 0 스페셜 · 축 밖 미방영분 · 방영일이 어긋난 먼 정규 회차.

    셋 다 요청 구간(1~3화)의 방영일 창 밖이고, 결합 규칙으로는 어느 회차에도 붙지 않는다.
    """
    return [
        {
            "title_ko": "지켜라! 마지막 큰 무대",
            "title_en": "Protect It! The Last Great Performance",
            "air_date": "2003-12-14",
            "season": 0,
            "number": 4,
            "revision": "tmdb-s0e4",
        },
        {
            "title_ko": "미방영분",
            "title_en": "Not Yet Aired",
            "air_date": "2026-06-01",
            "season": 23,
            "number": 1174,
            "revision": "tmdb-s23e1174",
        },
        {
            "title_ko": "39화",
            "title_en": "Luffy Submerged! Zoro vs. Hatchan the Octopus",
            "air_date": "2000-08-30",
            "season": 1,
            "number": 39,
            "revision": "tmdb-s1e39",
        },
    ]


def _mistimed_third() -> dict[str, Any]:
    """3화에 해당하지만 소스 방영일이 **이틀** 어긋나고 제목 어휘도 갈린 항목(= 실질 검수 대상).

    요청 구간 안쪽(4화 방영일 이전)이라 어드민이 확정할 수 있는 행이고, 그래서 큐에 남아야 한다.
    하루 차이는 결정적 규칙(하루 차이 단독 후보)이 스스로 결합하므로, 사람 판정이 필요한 형상은
    그 규칙 밖의 어긋남이다.
    """
    return {
        "title_ko": "3화",
        "title_en": "Morgan versus Luffy - Who's the Mysterious Pretty Girl?",
        "air_date": "1999-11-26",
        "season": 1,
        "number": 3,
        "revision": "tmdb-s1e3-alt",
    }


def _node(store: InMemoryCollectStore, episodes: list[dict[str, Any]]) -> CollectNode:
    return CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(
            fandom=build_fandom_onepiece_early(),
            tmdb=tmdb_transport(episodes, title_ko="원피스"),
        ),
        store=store,
    )


def test_a_three_episode_request_queues_no_special_or_unaired_source_row() -> None:
    """요청 구간 회차가 전부 제목을 받았으면 잔여는 큐에 오르지 않는다(58행의 직접 재현)."""
    store = InMemoryCollectStore()
    node = _node(store, [*onepiece_early_tmdb_episodes((1, 2, 3)), *_residue()])
    job = _job(1, 3)
    node.prepare(job)

    assert store.unmapped_source_queue(ANIME_ONEPIECE) == []
    assert [t.ordinal for t in store.get_episode_titles(ANIME_ONEPIECE)] == [1, 2, 3]


def test_the_dropped_residue_is_counted_instead_of_disappearing() -> None:
    """조용한 드롭 금지 — 큐가 0인 것과 소스가 아무 말도 안 한 것이 구별돼야 한다."""
    store = InMemoryCollectStore()
    node = _node(store, [*onepiece_early_tmdb_episodes((1, 2, 3)), *_residue()])
    job = _job(1, 3)
    node.prepare(job)
    assert node.verdict(job).detail["mapping_out_of_range"] == 3
    assert node.verdict(job).detail["mapping_queued"] == 0


def test_only_the_real_review_target_survives_inside_the_requested_window() -> None:
    """구간 안에서 결정적으로 못 가린 항목 하나만 남는다 — 큐가 0이거나 실질 검수 대상만이다."""
    store = InMemoryCollectStore()
    node = _node(store, [*onepiece_early_tmdb_episodes((1, 2)), _mistimed_third(), *_residue()])
    job = _job(1, 3)
    node.prepare(job)

    queued = store.unmapped_source_queue(ANIME_ONEPIECE)
    assert [m.source_key for m in queued] == ["s1e3"]
    # 어드민이 확정할 재료가 그 행에 실려 있다(내부 식별 코드만 보고 판단하지 않는다).
    assert queued[0].source_air_date == "1999-11-26"
    assert queued[0].source_title_en == "Morgan versus Luffy - Who's the Mysterious Pretty Girl?"
    assert node.verdict(job).detail["mapping_out_of_range"] == 3


def test_a_whole_series_job_still_queues_every_unresolved_source_row() -> None:
    """전 범위 잡의 요청 구간은 축 전체다 — 구간 관문이 그 잡의 큐를 깎으면 안 된다."""
    store = InMemoryCollectStore()
    node = _node(store, [*onepiece_early_tmdb_episodes((1, 2)), *_residue()])
    job = _job(1, 8)
    node.prepare(job)
    assert sorted(m.source_key for m in store.unmapped_source_queue(ANIME_ONEPIECE)) == [
        "s0e4",
        "s1e39",
        "s23e1174",
    ]


def test_a_command_only_job_does_not_regenerate_the_queue() -> None:
    """요청 회차가 0인 잡(명령 소화 전용)은 확보할 회차명이 없다 — 큐를 다시 만들지 않는다."""
    store = InMemoryCollectStore()
    node = _node(store, [*onepiece_early_tmdb_episodes((1, 2, 3)), *_residue()])
    job = JobSpec(
        job_id=uuid.UUID(int=18),
        job_type=JobType.INCREMENTAL,
        anime_id=ANIME_ONEPIECE,
        episode_range=EpisodeRange.empty(),
    )
    node.prepare(job)
    assert store.unmapped_source_queue(ANIME_ONEPIECE) == []


def test_the_surviving_queue_row_still_confirms_and_binds_on_the_next_run() -> None:
    """범위 한정이 교정 채널을 죽이지 않는다 — 확정 → 소화 → 다음 런 결합이 그대로 이어진다."""
    store = InMemoryCollectStore()
    episodes = [*onepiece_early_tmdb_episodes((1, 2)), _mistimed_third(), *_residue()]
    _node(store, episodes).prepare(_job(1, 3))

    row = store.unmapped_source_queue(ANIME_ONEPIECE)[0]
    contract, job_store = make_contract_store(source_mapping_source=store)
    contract.enqueue_review_command(
        SOURCE_MAPPING_CORRECT,
        {"anime_id": ANIME_ONEPIECE, "source": row.source, "source_key": row.source_key},
        {"ordinal": 3},
        actor_name=_ACTOR,
        at=_AT,
    )
    command = job_store.unfulfilled_commands(ANIME_ONEPIECE)[0]
    assert make_source_mapping_correct_digester(store)(command, node_context(ANIME_ONEPIECE)) is True

    _node(store, episodes).prepare(_job(1, 3))
    bound = store.get_anime_meta_episode(ANIME_ONEPIECE, 3)
    assert bound.episode_title_en == "Morgan versus Luffy - Who's the Mysterious Pretty Girl?"
    assert store.unmapped_source_queue(ANIME_ONEPIECE) == []  # 확정분은 큐를 떠난다


def test_the_pending_row_and_the_confirm_command_share_one_target_shape() -> None:
    """검수 대상 행의 키가 곧 확정 명령의 target_key다 — 갈리면 교정이 그 행에 닿지 않는다."""
    store = InMemoryCollectStore()
    _node(store, [*onepiece_early_tmdb_episodes((1, 2)), _mistimed_third()]).prepare(_job(1, 3))
    contract, _ = make_contract_store(source_mapping_source=store)
    row = next(
        r for r in contract.source_mappings(ANIME_ONEPIECE) if r.mapping_state == "review_required"
    )
    assert row.command_type == SOURCE_MAPPING_CORRECT
    assert enums.COMMAND_TARGET_KEY_FIELDS[row.command_type] == (
        ("anime_id", "source", "source_key"),
    )
