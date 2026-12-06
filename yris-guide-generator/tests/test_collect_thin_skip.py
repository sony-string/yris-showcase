"""위키 줄거리 부실 건너뛰기 — 처음 부실한 회차부터 요청 구간 끝까지를 이번 잡에서 뺀다.

실측: 괴수 8호 위키는 6화부터 100자 안팎·13화부터 빈 줄거리이고, 황천의 츠가이·사카모토 데이즈는 회차
문서에 예고문만 있다. 그대로 추출하면 예고문이 줄거리로 둔갑한 delta가 정상 산출로 남는다. 건너뛴 회차는
수집 단위·메타·콜 예산·하류 노드 전부에서 빠지고, 안내문(「Fandom 내용이 부실해 N~M화를 건너뛰었다」)이
수집 판정 상세와 잡 메시지 칸에 남는다.
"""

from __future__ import annotations

import uuid
from dataclasses import dataclass, replace
from typing import Any

import pytest
from adapters.base import AdapterError, ApiResponse
from adapters.fandom import FandomAdapter
from contracts.views import job_status
from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.dag import COLLECT, EXTRACT, MATERIALIZE, topological_order
from orchestration.job import EpisodeRange, JobSpec, JobStatus, JobType
from orchestration.nodes import NodeContext
from orchestration.runner import DagRunner
from orchestration.store import ReviewCommand
from orchestration.store_memory import InMemoryJobStore
from pipeline.assembly import _plot_extracted_episodes, build_pipeline
from pipeline.collect.node import CollectAdapters, CollectNode
from pipeline.collect.settings import CollectSettings
from pipeline.collect.state import record_collection
from pipeline.collect.store import CollectionStatus, InMemoryCollectStore
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block, Lane
from pipeline.materialize.commands import RETRANSLATE
from pipeline.materialize.models import LANG_KO, ViewKey

from tests.support.assembly_support import E2E_ANIME, E2E_BLOCK, build_e2e_deps
from tests.support.builders import MutableClock, config_snapshot, make_spec, place_running_job
from tests.support.wiki_fixtures import FakeTransport, no_sleep

ANIME = 801

# 실제 줄거리 크기의 영어 본문(1,500자 기준 위) — 한 줄 한 문장.
_RICH = "\n".join(
    f"Kafka and Reno clear the kaiju remains from district {i} while the Defense Force watches."
    for i in range(30)
)
# 예고문 크기의 영어 본문(기준 아래).
_TEASER = (
    "Kafka finally faces the Defense Force exam. "
    "Will his secret stay hidden? Find out in the next episode!"
)


def _plot_transport(plots: dict[int, str], *, episodes: int = 6) -> FakeTransport:
    pages = [
        {
            "title": f"Episode {n}",
            "raw_number": n,
            "season": 1,
            "is_redirect": False,
            "revision": f"r{n}",
            "air_date": f"2024-04-{n:02d}",
        }
        for n in range(1, episodes + 1)
    ]
    return FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "profile": {"headings": ["Plot"]},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        plots={n: (plots.get(n, _RICH), f"r{n}") for n in range(1, episodes + 1)},
    )


def _node(
    transport: FakeTransport,
    *,
    store: InMemoryCollectStore | None = None,
    extracted: set[int] | None = None,
    use_subtitle: bool = False,
) -> CollectNode:
    return CollectNode(
        adapters=CollectAdapters(fandom=FandomAdapter(transport, backoff=no_sleep())),
        store=store if store is not None else InMemoryCollectStore(),
        settings=CollectSettings(use_subtitle=use_subtitle),
        extracted_episodes=(lambda _anime: extracted) if extracted is not None else None,
    )


def _job(episode_range: EpisodeRange) -> JobSpec:
    return JobSpec(
        job_id=uuid.UUID(int=801),
        job_type=JobType.ONBOARDING,
        anime_id=ANIME,
        episode_range=episode_range,
    )


def _ctx(job: JobSpec) -> NodeContext:
    return NodeContext(
        job=job,
        config=config_snapshot(),
        observer=RunObserver.for_job(job.job_id, CollectingAlertSink()),
    )


def _plan_ordinals(node: CollectNode, job: JobSpec) -> list[int]:
    return [int(u.coords["n"]) for u in node.plan(job, config_snapshot())]


def _plot_fetches(transport: FakeTransport) -> list[int]:
    return [int(params["ordinal"]) for kind, params in transport.calls if kind == "plot"]


def test_a_thin_episode_in_the_middle_skips_it_and_every_later_episode_of_the_range() -> None:
    transport = _plot_transport({4: _TEASER})  # 5·6화는 본문이 충분해도 4화 뒤라 함께 빠진다
    node = _node(transport)
    job = _job(EpisodeRange(start=1, end=6))

    assert _plan_ordinals(node, job) == [1, 2, 3]
    assert node.effective_end(ANIME) == 3
    narrowing = node.narrowed_range(job)
    assert narrowing is not None
    assert narrowing.episode_range == EpisodeRange(start=1, end=3)
    assert narrowing.notice == "Fandom 내용이 부실해 4~6화를 건너뛰었다"
    # 처음 부실한 회차 뒤는 재지 않는다(위키 조회도 없다).
    assert sorted(set(_plot_fetches(transport))) == [1, 2, 3, 4]


def test_a_skipped_episode_gets_no_meta_title_or_collection_state() -> None:
    store = InMemoryCollectStore()
    node = _node(_plot_transport({4: _TEASER}), store=store)
    job = _job(EpisodeRange(start=1, end=6))
    ctx = _ctx(job)
    for unit in node.plan(job, ctx.config):
        node.run(unit, ctx)

    assert [r.episode_ordinal for r in store.get_anime_meta_episodes(ANIME)] == [1, 2, 3]
    assert [t.ordinal for t in store.get_episode_titles(ANIME)] == [1, 2, 3]
    assert sorted(s.episode_ordinal for s in store.get_states(ANIME)) == [1, 2, 3]
    assert store.get_source_chunk(ANIME, 4) is None
    # 축은 그대로 전 회차다(갭·축 축소 판정은 작품 전체를 본다).
    assert [e.ordinal for e in store.get_axis(ANIME)] == [1, 2, 3, 4, 5, 6]


def test_the_collect_verdict_carries_the_skipped_range_and_the_notice() -> None:
    node = _node(_plot_transport({4: _TEASER}))
    job = _job(EpisodeRange(start=1, end=6))
    ctx = _ctx(job)
    for unit in node.plan(job, ctx.config):
        node.run(unit, ctx)

    verdict = node.verdict(job)
    assert verdict.satisfied
    assert verdict.detail["thin_plot_skip"] == {
        "from": 4,
        "to": 6,
        "count": 3,
        "kept_extracted": [],
        "first_english_chars": len(_TEASER),
        "first_plot_empty": False,
        "threshold_chars": 1500,
        "notice": "Fandom 내용이 부실해 4~6화를 건너뛰었다",
    }
    assert (verdict.detail["scoped"], verdict.detail["scope_end"]) == (3, 3)


def test_the_call_budget_is_told_the_effective_count_not_the_requested_count() -> None:
    reported: list[int] = []
    node = _node(_plot_transport({4: _TEASER}))
    node.rescale_call_budget = reported.append

    node.plan(_job(EpisodeRange(start=1, end=6)), config_snapshot())
    assert reported == [3]


def test_a_thin_first_episode_leaves_nothing_and_narrows_to_an_empty_range() -> None:
    reported: list[int] = []
    node = _node(_plot_transport({4: _TEASER}))
    node.rescale_call_budget = reported.append
    job = _job(EpisodeRange(start=4, end=6))

    assert _plan_ordinals(node, job) == []
    assert reported == [0]
    assert node.effective_end(ANIME) == 0  # 곡 delta 상한도 0 — 범위 밖 산출 없음
    narrowing = node.narrowed_range(job)
    assert narrowing is not None
    assert narrowing.episode_range == EpisodeRange.empty()
    assert narrowing.notice == "Fandom 내용이 부실해 4~6화를 건너뛰었다"
    verdict = node.verdict(job)
    assert verdict.satisfied  # 수집 자체는 정상 종료(잡을 세우지 않는다 — 하류는 신규 회차 0으로 돈다)


def test_an_open_range_skips_through_the_last_axis_episode() -> None:
    node = _node(_plot_transport({5: _TEASER}))
    job = _job(EpisodeRange())

    assert _plan_ordinals(node, job) == [1, 2, 3, 4]
    narrowing = node.narrowed_range(job)
    assert narrowing is not None
    assert narrowing.episode_range == EpisodeRange(start=None, end=4)
    assert narrowing.notice == "Fandom 내용이 부실해 5~6화를 건너뛰었다"


def test_a_single_skipped_episode_is_named_alone_in_the_notice() -> None:
    node = _node(_plot_transport({6: _TEASER}))
    job = _job(EpisodeRange(start=1, end=6))
    node.plan(job, config_snapshot())
    narrowing = node.narrowed_range(job)
    assert narrowing is not None
    assert narrowing.notice == "Fandom 내용이 부실해 6화를 건너뛰었다"


def test_no_thin_episode_means_no_narrowing() -> None:
    node = _node(_plot_transport({}))
    job = _job(EpisodeRange(start=1, end=6))
    assert _plan_ordinals(node, job) == [1, 2, 3, 4, 5, 6]
    assert node.narrowed_range(job) is None
    assert "thin_plot_skip" not in node.verdict(job).detail


def test_subtitle_mode_keeps_thin_episodes_in_the_job_as_subtitle_basis() -> None:
    """자막 사용 작품은 건너뛰지 않는다 — 부실 회차가 자막 원천으로 판정돼 이번 잡에 남는다.

    건너뛰면 그 회차를 자막으로 만들 기회가 사라진다. 판정은 회차 단위 수집이 남기고, 이미 추출된 회차는
    부실해도 위키 원천으로 고정된다(건너뛰기와 같은 추출 이력을 본다).
    """
    store = InMemoryCollectStore()
    transport = _plot_transport({3: _TEASER, 4: _TEASER, 5: ""})
    node = _node(transport, store=store, extracted={1, 2, 3}, use_subtitle=True)
    job = _job(EpisodeRange(start=1, end=6))
    ctx = _ctx(job)

    units = node.plan(job, ctx.config)
    for unit in units:
        node.run(unit, ctx)

    assert [int(u.coords["n"]) for u in units] == [1, 2, 3, 4, 5, 6]
    assert node.narrowed_range(job) is None
    assert node.effective_end(ANIME) == 6
    assert store.plot_basis(ANIME) == {
        1: "wiki", 2: "wiki", 3: "wiki", 4: "subtitle", 5: "subtitle", 6: "wiki",
    }
    verdict = node.verdict(job)
    assert "thin_plot_skip" not in verdict.detail
    assert verdict.detail["plot_basis"]["subtitle"] == [4, 5]


def test_thin_skip_still_applies_when_subtitle_mode_is_off() -> None:
    """같은 위키라도 자막 사용이 꺼진 작품은 종전대로 처음 부실한 회차부터 건너뛰고 판정은 남기지 않는다."""
    store = InMemoryCollectStore()
    node = _node(_plot_transport({4: _TEASER, 5: ""}), store=store)
    job = _job(EpisodeRange(start=1, end=6))
    ctx = _ctx(job)

    for unit in node.plan(job, ctx.config):
        node.run(unit, ctx)

    assert node.effective_end(ANIME) == 3
    assert store.plot_basis(ANIME) == {}
    assert node.verdict(job).detail["thin_plot_skip"]["from"] == 4


def test_an_already_extracted_thin_episode_is_never_skipped() -> None:
    transport = _plot_transport({4: _TEASER, 5: _TEASER})
    node = _node(transport, extracted={1, 2, 3, 4})
    job = _job(EpisodeRange(start=1, end=6))

    assert _plan_ordinals(node, job) == [1, 2, 3, 4]  # 4화는 추출 이력이 있어 남고 5화부터 빠진다
    narrowing = node.narrowed_range(job)
    assert narrowing is not None
    assert narrowing.notice == "Fandom 내용이 부실해 5~6화를 건너뛰었다"
    # 이미 추출된 회차는 재지도 않는다.
    assert 1 not in _plot_fetches(transport)


def test_a_reorder_of_fully_extracted_thin_episodes_keeps_every_episode() -> None:
    node = _node(_plot_transport(dict.fromkeys(range(1, 7), _TEASER)), extracted=set(range(1, 7)))
    job = _job(EpisodeRange(start=1, end=6))
    assert _plan_ordinals(node, job) == [1, 2, 3, 4, 5, 6]
    assert node.narrowed_range(job) is None


def test_extracted_episodes_after_the_first_thin_one_stay_in_the_job_outside_the_narrowed_range() -> None:
    """3화만 추출된 적이 없고 부실하다 — 이미 만든 4~6화는 이번 재발주에서도 다시 수집·처리된다."""
    transport = _plot_transport({3: _TEASER, 5: _TEASER})
    node = _node(transport, extracted={1, 2, 4, 5, 6})
    job = _job(EpisodeRange(start=1, end=6))

    assert _plan_ordinals(node, job) == [1, 2, 4, 5, 6]
    narrowing = node.narrowed_range(job)
    assert narrowing is not None
    # 실효 끝은 부실 회차 직전 — 추출된 뒤 회차는 구간 밖 낱개로 하류에 간다.
    assert narrowing.episode_range == EpisodeRange(start=1, end=2, admitted=(4, 5, 6))
    assert narrowing.notice == "Fandom 내용이 부실해 3화를 건너뛰었다"
    assert sorted(set(_plot_fetches(transport))) == [3]  # 추출된 회차는 재지 않는다
    detail = node.verdict(job).detail["thin_plot_skip"]
    assert (detail["count"], detail["kept_extracted"]) == (1, [4, 5, 6])


def test_a_range_whose_only_survivors_are_extracted_episodes_narrows_to_them_alone() -> None:
    node = _node(_plot_transport({3: _TEASER}), extracted={4, 5, 6})
    job = _job(EpisodeRange(start=3, end=6))

    assert _plan_ordinals(node, job) == [4, 5, 6]
    narrowing = node.narrowed_range(job)
    assert narrowing is not None
    assert narrowing.episode_range == replace(EpisodeRange.empty(), admitted=(4, 5, 6))


def test_command_admitted_episodes_ride_along_with_the_narrowed_range() -> None:
    node = _node(_plot_transport({3: _TEASER}, episodes=10))
    job = _job(EpisodeRange(start=1, end=6, admitted=(9,)))

    assert _plan_ordinals(node, job) == [1, 2, 9]
    narrowing = node.narrowed_range(job)
    assert narrowing is not None
    assert narrowing.episode_range == EpisodeRange(start=1, end=2, admitted=(9,))


def test_an_empty_first_plot_is_reported_apart_from_a_short_one() -> None:
    """헤딩·파싱이 깨져 줄거리가 통째로 비어도 이 규칙은 「부실」로 읽는다 — 판정 상세에서는 갈라 보인다."""
    empty = _node(_plot_transport({1: ""}))
    short = _node(_plot_transport({1: _TEASER}))
    job = _job(EpisodeRange(start=1, end=6))
    for node in (empty, short):
        node.plan(job, config_snapshot())

    assert empty.verdict(job).detail["thin_plot_skip"]["first_plot_empty"] is True
    assert short.verdict(job).detail["thin_plot_skip"]["first_plot_empty"] is False


def test_a_placeholder_only_plot_counts_as_thin_however_long_it_is() -> None:
    placeholder = "\n".join(["To be added.", "TBA", "Coming soon!", "Summary needed."] * 40)
    assert len(placeholder) > 1500  # 원문 길이로는 기준을 넘는다
    node = _node(_plot_transport({3: placeholder}))
    job = _job(EpisodeRange(start=1, end=6))
    assert _plan_ordinals(node, job) == [1, 2]


def test_a_japanese_heavy_teaser_is_measured_by_its_english_only() -> None:
    japanese = "怪獣8号、ついに防衛隊の入隊試験へ！カフカの秘密は守られるのか。" * 60
    teaser = f"{_TEASER}\n{japanese}\n「次回、怪獣8号」 (Kaiju No. 8 Next Episode)"
    assert len(teaser) > 1500
    full = f"{_RICH}\n{japanese}"  # 일본어가 섞여도 영어 본문이 충분하면 부실이 아니다
    node = _node(_plot_transport({2: full, 3: teaser}))
    job = _job(EpisodeRange(start=1, end=6))
    assert _plan_ordinals(node, job) == [1, 2]
    assert node.verdict(job).detail["thin_plot_skip"]["first_english_chars"] < 300


@dataclass
class _PlotErrorTransport(FakeTransport):
    failing: frozenset[int] = frozenset()

    def request(self, kind: str, params: Any) -> ApiResponse:
        if kind == "plot" and int(params["ordinal"]) in self.failing:
            self.calls.append((kind, dict(params)))
            return ApiResponse(status=404, body={"error": {"reason": "episode_page_not_found"}})
        return super().request(kind, params)


def test_an_unreadable_plot_is_not_judged_thin_and_still_fails_its_unit() -> None:
    base = _plot_transport({})
    transport = _PlotErrorTransport(responses=base.responses, plots=base.plots, failing=frozenset({3}))
    node = _node(transport)
    job = _job(EpisodeRange(start=1, end=6))

    units = node.plan(job, config_snapshot())
    assert [int(u.coords["n"]) for u in units] == [1, 2, 3, 4, 5, 6]
    assert node.narrowed_range(job) is None
    third = next(u for u in units if u.coords["n"] == 3)
    with pytest.raises(AdapterError):  # 그 회차의 실패는 종전대로 그 단위가 올린다
        node.run(third, _ctx(job))


def test_the_empty_plot_gate_ignores_skipped_episodes_left_empty_by_an_earlier_job() -> None:
    store = InMemoryCollectStore()
    # 앞선 잡이 6~8화를 빈 줄거리로 기록해 뒀다(규칙 이전 수집).
    for ordinal in (6, 7, 8):
        record_collection(store, anime_id=ANIME, ordinal=ordinal, status=CollectionStatus.EMPTY_PLOT)
    node = _node(_plot_transport({6: _TEASER, 7: "", 8: ""}, episodes=8), store=store)
    job = _job(EpisodeRange(start=1, end=8))
    ctx = _ctx(job)
    for unit in node.plan(job, ctx.config):
        node.run(unit, ctx)

    verdict = node.verdict(job)
    assert verdict.satisfied
    assert verdict.detail["empty_plot_ratio"] == 0.0


def test_the_empty_plot_gate_ignores_states_outside_the_requested_range() -> None:
    store = InMemoryCollectStore()
    for ordinal in range(6, 24):  # 괴수 8호: 앞선 1~23화 수집이 남긴 빈 줄거리
        record_collection(store, anime_id=ANIME, ordinal=ordinal, status=CollectionStatus.EMPTY_PLOT)
    node = _node(_plot_transport({}, episodes=23), store=store)
    job = _job(EpisodeRange(start=1, end=5))
    ctx = _ctx(job)
    for unit in node.plan(job, ctx.config):
        node.run(unit, ctx)

    verdict = node.verdict(job)
    assert verdict.satisfied
    assert verdict.detail["empty_plot_exceeded"] is False


def test_the_empty_plot_gate_still_trips_when_extracted_episodes_lose_their_plot() -> None:
    """케이스 19 — 이미 추출된 회차는 건너뛰지 않으므로 그 회차들이 비면 게이트가 잡는다."""
    node = _node(_plot_transport(dict.fromkeys(range(1, 7), "")), extracted=set(range(1, 7)))
    job = _job(EpisodeRange(start=1, end=6))
    ctx = _ctx(job)
    for unit in node.plan(job, ctx.config):
        node.run(unit, ctx)

    verdict = node.verdict(job)
    assert not verdict.satisfied
    assert verdict.detail["empty_plot_exceeded"] is True


def test_the_empty_plot_gate_keeps_counting_extracted_episodes_outside_a_narrow_job() -> None:
    """한 회차만 다시 수집하는 잡에서 그 회차가 비어도 이미 만든 회차들이 모수에 남는다(종전 누적과 같다)."""
    store = InMemoryCollectStore()
    for ordinal in range(1, 10):
        record_collection(store, anime_id=ANIME, ordinal=ordinal, status=CollectionStatus.SUCCESS)
    node = _node(_plot_transport({10: ""}, episodes=10), store=store, extracted=set(range(1, 11)))
    job = _job(EpisodeRange(start=10, end=10))
    ctx = _ctx(job)
    for unit in node.plan(job, ctx.config):
        node.run(unit, ctx)

    verdict = node.verdict(job)
    assert verdict.satisfied
    assert verdict.detail["empty_plot_ratio"] == 0.1


def test_the_empty_plot_gate_still_counts_extracted_episodes_that_read_empty_outside_the_job() -> None:
    store = InMemoryCollectStore()
    for ordinal in range(1, 6):
        record_collection(store, anime_id=ANIME, ordinal=ordinal, status=CollectionStatus.EMPTY_PLOT)
    node = _node(_plot_transport({}, episodes=6), store=store, extracted=set(range(1, 6)))
    job = _job(EpisodeRange(start=6, end=6))
    ctx = _ctx(job)
    for unit in node.plan(job, ctx.config):
        node.run(unit, ctx)

    verdict = node.verdict(job)
    assert not verdict.satisfied  # 만든 회차 다섯이 빈 채로 남아 있다 — 범위 밖이라고 눈감지 않는다
    assert verdict.detail["empty_plot_exceeded"] is True


def test_only_plot_reading_blocks_count_as_already_extracted() -> None:
    """곡 delta(수집이 넣는다)·시즌 카드(코드가 만든다)만 있는 회차는 줄거리로 추출된 증거가 아니다."""
    delta = InMemoryDeltaStore()
    for ordinal, block in ((1, Block.EPISODE_SUMMARY), (2, Block.MUSIC_RELEASES), (3, Block.SEASON_SUMMARY)):
        delta.append_version(
            anime_id=ANIME,
            episode_ordinal=ordinal,
            block=block,
            lane=Lane.CANON,
            filler_arc_id=None,
            facts=(),
        )
    assert _plot_extracted_episodes(delta)(ANIME) == {1}


def test_the_rule_is_on_by_default_with_the_shared_threshold() -> None:
    from pipeline.collect.plot_basis import THIN_WIKI_PLOT_CHARS

    assert CollectSettings().thin_plot_skip_chars == THIN_WIKI_PLOT_CHARS == 1500


# ── 조립 파이프라인 관통 — 좁힌 구간이 하류 노드 전부에 닿는다 ─────────────
def _run_assembled(episode_range: EpisodeRange, thin: dict[int, str], *, with_store: bool = False):
    deps, handles = build_e2e_deps()
    # 픽스처 줄거리(한 줄)에 맞춰 기준을 낮춰 켠다 — 규칙의 전파를 보는 것이지 기준 값을 보는 게 아니다.
    deps = replace(deps, settings=replace(deps.settings, collect=CollectSettings(thin_plot_skip_chars=20)))
    for ordinal, prose in thin.items():
        deps.sources.fandom._transport.plots[ordinal] = (prose, f"jjk-r{ordinal}")
    assembly = build_pipeline(deps)
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(anime_id=E2E_ANIME, episode_range=episode_range)
    place_running_job(store, spec, clock)
    sink = CollectingAlertSink()
    runner = DagRunner(store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock)
    outcome = runner.run(
        spec, config_snapshot(ratios={"default": 1.0}), RunObserver.for_job(spec.job_id, sink)
    )
    if with_store:
        return outcome, store.get_job(spec.job_id), assembly, handles, sink, store
    return outcome, store.get_job(spec.job_id), assembly, handles, sink


def test_skipped_episodes_reach_no_downstream_node_of_the_assembled_pipeline() -> None:
    outcome, job, assembly, handles, sink = _run_assembled(
        EpisodeRange(start=1, end=4), {3: "To be added."}
    )
    stores = handles["stores"]

    assert outcome.final_status is JobStatus.SUCCEEDED, outcome.reason
    assert job.effective_range == EpisodeRange(start=1, end=2)
    assert job.failure_reason == "Fandom 내용이 부실해 3~4화를 건너뛰었다"
    assert [m.detail for m in sink.of_kind(MarkerKind.RANGE_NARROWED)] == [job.failure_reason]
    by_node = {trace.node: trace for trace in outcome.traces}
    assert by_node[COLLECT].planned == 2
    assert stores.delta.active_version(E2E_ANIME, 2, E2E_BLOCK) is not None
    assert stores.delta.active_version(E2E_ANIME, 3, E2E_BLOCK) is None
    assert by_node[EXTRACT].planned == 2  # 블록 1종 × 1~2화

    def view_at(n: int):
        return assembly.view_repository.get_view(
            ViewKey(anime_id=E2E_ANIME, boundary_n=n, lang="en", block_type=E2E_BLOCK.value)
        )

    assert view_at(2) is not None
    assert view_at(3) is None
    assert by_node[MATERIALIZE].stage_status.value == "done"


def test_a_thin_first_episode_ends_the_assembled_job_cleanly_with_the_notice() -> None:
    outcome, job, _assembly, handles, _sink, store = _run_assembled(
        EpisodeRange(start=3, end=4), {3: "To be added."}, with_store=True
    )

    assert outcome.final_status is JobStatus.SUCCEEDED, outcome.reason
    assert outcome.reason == "Fandom 내용이 부실해 3~4화를 건너뛰었다"
    assert job.failure_reason == outcome.reason
    assert job.effective_range is not None and job.effective_range.is_empty
    # 하류는 신규 회차 0 경로로 끝까지 돈다 — 단계 표면도 성공 잡에 걸맞게 전부 done이다.
    assert [trace.node for trace in outcome.traces] == topological_order()
    by_node = {trace.node: trace for trace in outcome.traces}
    assert by_node[EXTRACT].planned == 0
    assert handles["stores"].delta.active_version(E2E_ANIME, 3, E2E_BLOCK) is None
    row = job_status(store, job.job_id)
    assert row is not None and row.current_stage == "done"


def test_a_command_job_whose_next_episode_is_thin_still_applies_the_command() -> None:
    """증분 잡의 다음 회차가 부실해 구간이 통째로 비어도, 물질화를 기다리는 어드민 명령은 그 잡에서 끝난다.

    수집 뒤에서 잡을 끝내면 재번역의 앞 절반(캐시 비우기·재생성 예약)만 돈 채 뷰는 그대로이고 명령은 미소화로
    남는다 — 위키가 채워질 때까지 매 잡이 같은 자리에서 끝나 그 명령은 영영 뷰에 닿지 않는다.
    """
    deps, _handles = build_e2e_deps()
    deps = replace(deps, settings=replace(deps.settings, collect=CollectSettings(thin_plot_skip_chars=20)))
    deps.sources.fandom._transport.plots[3] = ("To be added.", "jjk-r3")
    assembly = build_pipeline(deps)
    store = InMemoryJobStore()
    clock = MutableClock()
    config = config_snapshot(ratios={"default": 1.0})

    def run(spec: JobSpec):
        place_running_job(store, spec, clock)
        runner = DagRunner(store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock)
        return runner.run(spec, config, RunObserver.for_job(spec.job_id, CollectingAlertSink()))

    run(make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2)))
    key = ViewKey(anime_id=E2E_ANIME, boundary_n=2, lang=LANG_KO, block_type=E2E_BLOCK.value)
    store.put_command(
        ReviewCommand(
            command_id=uuid.uuid4(), anime_id=E2E_ANIME, command_type=RETRANSLATE, target_key=key.as_dict()
        )
    )

    outcome = run(
        JobSpec(
            job_id=uuid.uuid4(),
            job_type=JobType.INCREMENTAL,
            anime_id=E2E_ANIME,
            episode_range=EpisodeRange(start=3, end=None),  # 어드민 기본 발주 — 다음 회차부터 열린 끝
        )
    )

    assert outcome.final_status is JobStatus.SUCCEEDED, outcome.reason
    assert outcome.reason is not None and outcome.reason.startswith("Fandom 내용이 부실해 3~")
    assert store.unfulfilled_commands(E2E_ANIME) == []
    assert assembly.view_repository.stored_input_hash(key) is not None  # 예약된 뷰가 다시 만들어졌다
    skipped_view = ViewKey(anime_id=E2E_ANIME, boundary_n=3, lang="en", block_type=E2E_BLOCK.value)
    assert assembly.view_repository.get_view(skipped_view) is None  # 건너뛴 회차의 뷰는 생기지 않는다
