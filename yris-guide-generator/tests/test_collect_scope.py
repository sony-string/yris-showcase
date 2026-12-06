"""수집 실효 범위 준수 — 요청한 회차까지만 수집·영속한다.

실측: 1화만 요청한 온보딩 잡이 **회차 메타 1,173행 전량**을 적재하고 미해소 매핑 큐 83건도 전량
범위 밖이었다. 곡 자산·delta는 1156화까지 깔렸다.

실효 범위 산출은 `plan`의 단위 술어와 **같은 것**이다 — 러너가 잡 종료 시 기록하는 실효 구간이
plan 단위의 min·max라, 다른 술어를 쓰면 "수집했다고 기록된 구간"과 "실제로 적재한 구간"이 갈리고
그 어긋남이 증분 시작점으로 흘러 회차 결손이 된다.
"""

from __future__ import annotations

import uuid

from adapters.fandom import FandomAdapter
from orchestration.increment import effective_range_from_units
from orchestration.job import EpisodeRange, JobSpec, JobType
from pipeline.collect.node import CollectAdapters, CollectNode
from pipeline.collect.store import InMemoryCollectStore

from tests.support.builders import config_snapshot
from tests.support.wiki_fixtures import (
    ANIME_ONEPIECE,
    SHORT_PLOT_SETTINGS,
    FakeTransport,
    build_fandom_onepiece_early,
    no_sleep,
    onepiece_early_pages,
    onepiece_early_tmdb_episodes,
    tmdb_transport,
)


def _job(episode_range: EpisodeRange) -> JobSpec:
    return JobSpec(
        job_id=uuid.UUID(int=11),
        job_type=JobType.ONBOARDING,
        anime_id=ANIME_ONEPIECE,
        episode_range=episode_range,
    )


def _node(store: InMemoryCollectStore) -> CollectNode:
    return CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(
            fandom=build_fandom_onepiece_early(),
            tmdb=tmdb_transport(onepiece_early_tmdb_episodes(), title_ko="원피스"),
        ),
        store=store,
    )


def test_episode_meta_is_persisted_only_inside_the_effective_range() -> None:
    """1화 요청 = 회차 메타 1행. 축은 전량 정규화하되(갭 판정) 산출은 범위 안이다."""
    store = InMemoryCollectStore()
    node = _node(store)
    node.prepare(_job(EpisodeRange(start=1, end=1)))
    assert [r.episode_ordinal for r in store.get_anime_meta_episodes(ANIME_ONEPIECE)] == [1]
    assert [e.ordinal for e in store.get_axis(ANIME_ONEPIECE)] == [1, 2, 3, 4, 5, 6, 7, 8]


def test_episode_title_assets_are_persisted_only_inside_the_effective_range() -> None:
    """제목 자산의 「전 회차」는 진행도 게이팅 예외지 잡 범위 예외가 아니다."""
    store = InMemoryCollectStore()
    _node(store).prepare(_job(EpisodeRange(start=1, end=3)))
    assert [t.ordinal for t in store.get_episode_titles(ANIME_ONEPIECE)] == [1, 2, 3]


def test_plan_reports_the_effective_episode_count_for_the_call_budget() -> None:
    """실효 회차 수 통지는 plan의 범위 술어와 **같은 자리**에서 나온다 — 열린 구간은 방영 전량,
    요청 구간은 그 절단이다. 범위 미지정 발주의 콜 예산이 기본값에 멈추던 결손의 재료."""
    reported: list[int] = []
    store = InMemoryCollectStore()
    node = _node(store)
    node.rescale_call_budget = reported.append

    node.plan(_job(EpisodeRange(start=None, end=None)), config_snapshot())
    assert reported == [8]  # 방영 축 전량(원피스 초반 픽스처 1~8화)

    node.plan(_job(EpisodeRange(start=1, end=3)), config_snapshot())
    assert reported == [8, 3]  # 요청 구간 절단 — plan 단위 수와 같은 값


def test_an_empty_range_job_reports_zero_effective_episodes() -> None:
    """공집합(명령 소화 전용 잡)은 0이다 — 상향 산식이 기본 예산과 같아져 예산이 움직이지 않는다."""
    reported: list[int] = []
    store = InMemoryCollectStore()
    node = _node(store)
    node.rescale_call_budget = reported.append

    node.plan(_job(EpisodeRange.empty()), config_snapshot())
    assert reported == [0]


def test_mapping_queue_never_holds_episodes_outside_the_effective_range() -> None:
    """범위 밖 회차의 TMDB 항목은 큐에 넣지 않는다 — 넣으면 큐가 작품 전체 크기가 된다."""
    store = InMemoryCollectStore()
    node = _node(store)
    job = _job(EpisodeRange(start=1, end=1))
    node.prepare(job)
    assert store.unmapped_source_queue(ANIME_ONEPIECE) == []
    # 조용한 드롭이 아니다 — 건수는 관측 채널에 남는다(조용한 성공 금지).
    assert node.verdict(job).detail["mapping_out_of_scope"] == 7


def test_scope_matches_the_effective_range_the_runner_records() -> None:
    """준비 단계의 범위 = 러너가 기록하는 실효 구간(plan 단위 min·max). 갈리면 증분이 깨진다."""
    store = InMemoryCollectStore()
    node = _node(store)
    job = _job(EpisodeRange(start=2, end=5))
    node.prepare(job)
    recorded = effective_range_from_units(node.plan(job, config_snapshot()))
    assert (recorded.start, recorded.end) == (2, 5)
    assert node.effective_end(ANIME_ONEPIECE) == 5


def test_widening_the_range_appends_the_new_episodes_and_keeps_the_old_rows() -> None:
    """증분으로 범위가 늘면 이어붙인다 — 앞 잡의 산출을 지우지 않는다(경계 회귀 = 게시 소실)."""
    store = InMemoryCollectStore()
    _node(store).prepare(_job(EpisodeRange(start=1, end=2)))
    _node(store).prepare(_job(EpisodeRange(start=1, end=5)))
    assert [r.episode_ordinal for r in store.get_anime_meta_episodes(ANIME_ONEPIECE)] == [
        1,
        2,
        3,
        4,
        5,
    ]


def test_narrowing_the_range_does_not_delete_rows_from_a_wider_job() -> None:
    """좁은 범위 재실행이 넓은 범위 산출을 지우면 게시가 사라진다 — 범위는 상한이지 삭제 지시가 아니다."""
    store = InMemoryCollectStore()
    _node(store).prepare(_job(EpisodeRange(start=1, end=5)))
    _node(store).prepare(_job(EpisodeRange(start=1, end=1)))
    assert [r.episode_ordinal for r in store.get_anime_meta_episodes(ANIME_ONEPIECE)] == [
        1,
        2,
        3,
        4,
        5,
    ]


def test_rerunning_the_same_range_is_idempotent() -> None:
    """같은 범위 재실행 = 같은 행 집합(증분 잡이 매번 도는 경로다)."""
    store = InMemoryCollectStore()
    _node(store).prepare(_job(EpisodeRange(start=1, end=3)))
    first = store.get_anime_meta_episodes(ANIME_ONEPIECE)
    _node(store).prepare(_job(EpisodeRange(start=1, end=3)))
    assert store.get_anime_meta_episodes(ANIME_ONEPIECE) == first


def test_unbounded_range_still_collects_everything() -> None:
    """범위 미지정 온보딩은 종전대로 전량 수집한다(범위 준수가 기본 축소가 되면 안 된다)."""
    store = InMemoryCollectStore()
    _node(store).prepare(_job(EpisodeRange()))
    assert len(store.get_anime_meta_episodes(ANIME_ONEPIECE)) == 8


def test_a_short_tmdb_response_never_erases_already_collected_titles() -> None:
    """권위적 결측은 **오결합이 났던 좌표**에만 걸린다 — 잡 전역 플래그면 응답 하나가 전부 지운다.

    실패 시나리오: 1~5화를 정상 수집한 뒤 TMDB가 1화만 돌려주는 런이 한 번 돌면 2~5화 제목이
    게시 표면에서 사라진다(방영일 단독 후보라 오결합 여지가 없던 회차들이다).
    """
    store = InMemoryCollectStore()
    _node(store).prepare(_job(EpisodeRange(start=1, end=5)))
    before = [(r.episode_ordinal, r.episode_title_en) for r in store.get_anime_meta_episodes(ANIME_ONEPIECE)]

    partial = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(
            fandom=build_fandom_onepiece_early(),
            tmdb=tmdb_transport(onepiece_early_tmdb_episodes((1,)), title_ko="원피스"),
        ),
        store=store,
    )
    partial.prepare(_job(EpisodeRange(start=1, end=5)))
    assert [
        (r.episode_ordinal, r.episode_title_en) for r in store.get_anime_meta_episodes(ANIME_ONEPIECE)
    ] == before


def test_a_degraded_wiki_axis_never_erases_already_collected_titles() -> None:
    """TMDB가 멀쩡해도 위키 축이 방영일·원제를 잃으면 아무것도 결합되지 않는다 — 그 런은 "이 회차에
    붙일 게 없다"를 판정한 것이 아니므로 기존 값을 지우면 안 된다."""
    store = InMemoryCollectStore()
    _node(store).prepare(_job(EpisodeRange(start=1, end=3)))
    before = [(r.episode_ordinal, r.episode_title_en) for r in store.get_anime_meta_episodes(ANIME_ONEPIECE)]
    assert all(title for _, title in before)

    blind_pages = [
        dict(page, air_date=None, episode_title=None)
        for page in onepiece_early_pages(with_special=False)
    ]
    blind = FakeTransport(
        responses={
            "episodes_category": {"pages": blind_pages},
            "allpages": {"pages": blind_pages},
            "profile": {"headings": []},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        }
    )
    degraded = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(
            fandom=FandomAdapter(blind, backoff=no_sleep()),
            tmdb=tmdb_transport(onepiece_early_tmdb_episodes(), title_ko="원피스"),
        ),
        store=store,
    )
    degraded.prepare(_job(EpisodeRange(start=1, end=3)))
    assert [
        (r.episode_ordinal, r.episode_title_en) for r in store.get_anime_meta_episodes(ANIME_ONEPIECE)
    ] == before


def test_a_range_ending_inside_an_air_date_group_binds_no_title_by_date() -> None:
    """잡 경계가 같은 날 방영 그룹 한가운데를 끊어도 방영일 축이 되살아나면 안 된다(재발 차단).

    TMDB 6화가 없는 상태에서 7화가 통산 6에 결합되면 그게 종전 사고의 형태 그대로다.
    """
    store = InMemoryCollectStore()
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(
            fandom=build_fandom_onepiece_early(),
            tmdb=tmdb_transport(onepiece_early_tmdb_episodes((1, 2, 3, 4, 5, 7)), title_ko="원피스"),
        ),
        store=store,
    )
    node.prepare(_job(EpisodeRange(start=1, end=6)))
    assert store.get_anime_meta_episode(ANIME_ONEPIECE, 6).episode_title_en is None


def test_an_air_date_group_fully_outside_the_range_is_dropped_not_queued() -> None:
    """범위 밖 그룹은 큐가 아니라 드롭이다 — 어드민이 확정할 수 없는 행으로 큐를 채우지 않는다."""
    store = InMemoryCollectStore()
    node = _node(store)
    job = _job(EpisodeRange(start=1, end=5))
    node.prepare(job)
    assert store.unmapped_source_queue(ANIME_ONEPIECE) == []
    assert node.verdict(job).detail["mapping_out_of_scope"] == 3


def test_a_short_tmdb_response_never_erases_a_title_inside_an_air_date_group() -> None:
    """권위적 결측은 **다툼이 실제로 붙었을 때만** 발동한다 — 축의 그룹 구성만으로는 안 된다.

    실패 시나리오: 1~8화를 정상 수집해 통산 6이 원제 일치로 결합된 뒤, TMDB가 1화만 돌려주는 런이
    한 번 돌면 6화 제목이 사라진다(그 날짜에 대해 소스가 아무 말도 안 했는데 지운 것이다). 게다가
    큐에도 안 남는다 — 큐 행은 TMDB 쪽 항목이 있어야 생기기 때문이다.
    """
    store = InMemoryCollectStore()
    _node(store).prepare(_job(EpisodeRange(start=1, end=8)))
    bound = store.get_anime_meta_episode(ANIME_ONEPIECE, 6).episode_title_en
    assert bound  # 원제 일치로 결합된 상태

    partial = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(
            fandom=build_fandom_onepiece_early(),
            tmdb=tmdb_transport(onepiece_early_tmdb_episodes((1,)), title_ko="원피스"),
        ),
        store=store,
    )
    partial.prepare(_job(EpisodeRange(start=1, end=8)))
    assert store.get_anime_meta_episode(ANIME_ONEPIECE, 6).episode_title_en == bound


def test_plan_refreshes_the_scope_when_the_axis_comes_from_the_cache() -> None:
    """같은 프로세스가 같은 작품의 두 잡을 돌면 준비를 건너뛴다 — 그때도 상한이 새 잡을 따라야 한다.

    갈리면 러너가 기록하는 실효 구간과 곡 delta 상한이 어긋난다(불가능하다고 못 박은 어긋남이다).
    """
    store = InMemoryCollectStore()
    node = _node(store)
    node.prepare(_job(EpisodeRange(start=1, end=5)))
    assert node.effective_end(ANIME_ONEPIECE) == 5

    second = _job(EpisodeRange(start=1, end=2))
    units = node.plan(second, config_snapshot())
    assert effective_range_from_units(units).end == 2
    assert node.effective_end(ANIME_ONEPIECE) == 2


def test_a_shrunken_axis_blocks_instead_of_passing_with_stale_ordinals_left_behind() -> None:
    """축이 쪼그라들면 세운다 — 갭만 보면 이 런이 성공으로 통과한다.

    갭은 이번에 만든 축 **안에서만** 재므로, 축이 1행으로 줄면 잴 갭이 없어 조건을 만족한다. 실측(진격의
    거인 운영 발주)이 그 상태였다: 축이 1행이 됐는데 collect가 통과했고, `put_axis`가 upsert라 종전 좌표
    35개가 그대로 남아 하류(매핑 검증)가 옛 좌표를 읽고 17회차를 매핑 못 했다.

    여기서 지우지 않는 이유는 `_load_pages`가 실패한 배치를 조용히 건너뛰기 때문이다 — 부실 조회 한 번이
    축과 파생을 통째로 날린다. 세우고 무엇이 빠졌는지 남긴다.
    """
    store = InMemoryCollectStore()
    _node(store).prepare(_job(EpisodeRange(start=1, end=1)))
    assert [e.ordinal for e in store.get_axis(ANIME_ONEPIECE)] == [1, 2, 3, 4, 5, 6, 7, 8]

    # 같은 작품을 회차 1개만 내놓는 위키로 다시 수집 — 종전 좌표 2~8이 축에서 사라진다.
    one_page = onepiece_early_pages(with_special=False)[:1]
    shrunk = FakeTransport(
        responses={
            "episodes_category": {"pages": one_page},
            "allpages": {"pages": one_page},
            "profile": {"headings": []},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        }
    )
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(
            fandom=FandomAdapter(shrunk, backoff=no_sleep()),
            tmdb=tmdb_transport(onepiece_early_tmdb_episodes(), title_ko="원피스"),
        ),
        store=store,
    )
    job = _job(EpisodeRange(start=1, end=1))
    node.prepare(job)
    verdict = node.verdict(job)

    assert verdict.detail["gaps"] == []  # 갭 채널은 이 상태를 못 본다
    assert verdict.detail["axis_dropped_stored_ordinals"] == [2, 3, 4, 5, 6, 7, 8]
    assert verdict.satisfied is False


def test_a_healthy_recollection_reports_no_dropped_ordinals() -> None:
    """정상 런에서는 방금 전량을 쓰고 갔으니 빈 목록이다(거짓 차단 금지)."""
    store = InMemoryCollectStore()
    node = _node(store)
    node.prepare(_job(EpisodeRange(start=1, end=1)))
    job = _job(EpisodeRange(start=1, end=1))
    node.prepare(job)
    verdict = node.verdict(job)
    assert verdict.detail["axis_dropped_stored_ordinals"] == []
    assert verdict.satisfied is True
