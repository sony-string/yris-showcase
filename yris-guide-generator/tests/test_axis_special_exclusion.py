"""특별편 축 제외 — 통산 0번이 축에 앉아 전 회차를 한 칸씩 밀던 결함.

실측: 원피스 위키의 "Episode 0"(극장판 Strong World 연동, 2010)이 통산 0번으로 축에 편입되고 시즌
파생이 그 행을 S1의 1번째로 세면서 **통산 1화가 S1·2화로 표기**됐다. 연쇄로 시즌요약 뷰 구간이
`startEpNum=0`이 되어 FE 스키마(최소 1) 위반 → 시즌요약 ko/en 격리.

판별 규칙은 **구조적**이다(통산 번호 ≤ 0). 제목 어휘(Film·Special·OVA)로 거르지 않는 이유는 과차단
때문이다 — 제목으로 회차를 명명하는 위키에서 정규 회차를 통째로 빼면 그건 게시 공백이 된다.
"""

from __future__ import annotations

import uuid

from adapters.base import Provenance
from adapters.fandom import FandomAdapter
from orchestration.job import EpisodeRange, JobSpec, JobType
from pipeline.collect.assets import EpisodeTitle
from pipeline.collect.axis import normalize_axis
from pipeline.collect.node import CollectAdapters, CollectNode
from pipeline.collect.store import InMemoryCollectStore
from pipeline.collect.types import EXCLUDE_SPECIAL, AxisEntry, DiscoveredPage
from pipeline.materialize.project import ProjectionContext

from tests.support.wiki_fixtures import (
    ANIME_ONEPIECE,
    ONEPIECE_SPECIAL_TITLES,
    build_fandom_onepiece_early,
    onepiece_early_transport,
)


def _pages() -> list[DiscoveredPage]:
    return FandomAdapter(onepiece_early_transport()).discover_episodes()


def _job(*, episode_range: EpisodeRange | None = None) -> JobSpec:
    return JobSpec(
        job_id=uuid.UUID(int=7),
        job_type=JobType.ONBOARDING,
        anime_id=ANIME_ONEPIECE,
        episode_range=episode_range or EpisodeRange(),
    )


def test_zero_ordinal_special_is_routed_out_of_the_absolute_axis() -> None:
    """통산 0번은 축에 없고 제외 목록에 사유·좌표와 함께 남는다(조용한 드롭 아님).

    실측 3종이 전부 같은 사유로 빠져야 한다 — 하나만 특별편으로 보고 나머지를 「중복 번호」로
    떨어뜨리면 제외 목록이 "왜 빠졌는지"를 잃는다(종전 축이 그랬다).
    """
    result = normalize_axis(_pages())
    assert 0 not in [e.ordinal for e in result.entries]
    specials = [x for x in result.excluded if x.reason == EXCLUDE_SPECIAL]
    assert sorted(x.title for x in specials) == sorted(ONEPIECE_SPECIAL_TITLES)
    assert {(x.ordinal, x.raw_number) for x in specials} == {(0, "0")}
    assert [x for x in result.excluded if x.reason != EXCLUDE_SPECIAL] == []


def test_excluding_the_special_restores_the_in_season_numbering() -> None:
    """통산 1화 = 시즌 1의 1번째 — 특별편이 축에 있으면 이 값이 2가 된다(사용자 실검수 지적)."""
    with_special = normalize_axis(_pages())
    first = next(e for e in with_special.entries if e.ordinal == 1)
    assert (first.season, first.in_season_no) == (1, 1)


def test_regular_episodes_are_never_classified_as_specials() -> None:
    """과차단 금지 — 양수 통산 번호를 가진 페이지는 제목이 무엇이든 통산 축의 일원이다."""
    pages = [
        DiscoveredPage(title="One Piece Film: Red Special Episode", raw_number="1", season=1, revision="r1"),
        DiscoveredPage(title="Episode 2", raw_number="2", season=1, revision="r2"),
    ]
    result = normalize_axis(pages)
    assert [e.ordinal for e in result.entries] == [1, 2]
    assert result.excluded == ()


def test_season_summary_span_lower_bound_is_one_after_the_exclusion() -> None:
    """시즌 구간 하한 = 1(FE 스키마 최소값) — 축에 0이 남아 있으면 `startEpNum=0`으로 격리된다."""
    result = normalize_axis(_pages())
    axis = tuple(
        (e.ordinal, e.season or 1, e.in_season_no or e.ordinal) for e in result.entries
    )
    span = ProjectionContext(episode_axis=axis).season_span(1, boundary_n=8)
    assert span == (1, 8)


def test_prepare_purges_a_special_that_a_previous_job_left_in_the_axis() -> None:
    """소급 정리 — 제외 규칙만 고치면 이미 적재된 0번 행이 남아 시즌 파생을 계속 민다.

    좌표 키 upsert는 사라진 좌표를 덮지 못하므로 준비 단계가 명시적으로 지운다.
    """
    store = InMemoryCollectStore()
    node = CollectNode(adapters=CollectAdapters(fandom=build_fandom_onepiece_early()), store=store)
    # 이전 잡이 남긴 오염 행(정상화 전 DB 형태) — 축의 통산 0번 + 그 좌표의 제목 자산.
    store.put_axis(
        ANIME_ONEPIECE,
        (
            AxisEntry(
                ordinal=0,
                season=1,
                in_season_no=1,
                title="One Piece Film: Strong World - Episode 0",
                provenance=Provenance(source="fandom", revision="op-r0"),
            ),
        ),
    )
    store.put_episode_title(
        ANIME_ONEPIECE,
        EpisodeTitle(
            ordinal=0,
            title_en="Episode 0",
            title_ko=None,
            provenance=Provenance(source="tmdb", revision="r0"),
        ),
    )

    node.prepare(_job())

    assert 0 not in [e.ordinal for e in store.get_axis(ANIME_ONEPIECE)]
    assert 0 not in [t.ordinal for t in store.get_episode_titles(ANIME_ONEPIECE)]
    reasons = [x.reason for x in store.get_axis_exclusions(ANIME_ONEPIECE)]
    assert reasons == [EXCLUDE_SPECIAL] * len(ONEPIECE_SPECIAL_TITLES)


def test_verdict_reports_the_exclusion_counts() -> None:
    """조용한 성공 금지 — 파이프라인이 스킵한 회차는 관측 채널에 건수로 남는다(빈 성공 금지)."""
    store = InMemoryCollectStore()
    node = CollectNode(adapters=CollectAdapters(fandom=build_fandom_onepiece_early()), store=store)
    job = _job()
    node.prepare(job)
    detail = node.verdict(job).detail
    assert detail["axis_excluded"] == {EXCLUDE_SPECIAL: len(ONEPIECE_SPECIAL_TITLES)}
    assert detail["axis_total"] == 8


def test_axis_normalization_stays_deterministic_with_the_exclusion() -> None:
    """같은 입력 = 같은 축·같은 제외 목록(순서 포함) — 재실행 진단이 흔들리지 않게."""
    assert normalize_axis(_pages()) == normalize_axis(_pages())
