"""회차 축 캐시(SPEC-FDH-12-chatbot-api §2 「회차 축 캐시와 실효 기준」) — 케이스 8~13."""

from __future__ import annotations

import httpx
import pytest
from app.guide_chat.episode_axis import (
    TTL_S,
    AnimeNotFound,
    AxisUnavailable,
    EpisodeAxis,
    EpisodeNotFound,
)

from tests.guide_chat.support import ANIME, CoreApi, episodes


class Clock:
    def __init__(self) -> None:
        self.now = 1000.0

    def __call__(self) -> float:
        return self.now


def axis(core: CoreApi, clock: Clock | None = None) -> EpisodeAxis:
    http = httpx.AsyncClient(transport=httpx.MockTransport(core), base_url="http://core")
    return EpisodeAxis(http, clock or Clock())


@pytest.mark.case(8)
async def test_axis_first_use_loads_once_then_serves_from_cache() -> None:
    core = CoreApi()
    cache = axis(core)
    first = await cache.absolute(ANIME, 2, 3)
    second = await cache.absolute(ANIME, 1, 12)
    table = await cache.table(ANIME)
    assert (first, second, core.calls) == (15, 12, 1)
    assert table.locate(15) == {"season": 2, "episode": 3}


async def test_axis_requests_public_episode_list_with_lang() -> None:
    seen: list[httpx.Request] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json=episodes())

    http = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://core")
    await EpisodeAxis(http).table(ANIME)
    assert str(seen[0].url) == f"http://core/v1/anime/{ANIME}/episodes?lang=en"
    assert "authorization" not in seen[0].headers


@pytest.mark.case(9)
async def test_axis_unknown_tuple_reloads_once_then_raises_not_found() -> None:
    core = CoreApi()
    cache = axis(core)
    await cache.table(ANIME)
    with pytest.raises(EpisodeNotFound):
        await cache.absolute(ANIME, 3, 1)
    assert core.calls == 2


@pytest.mark.case(9)
async def test_axis_unknown_tuple_right_after_first_load_does_not_reload_again() -> None:
    core = CoreApi()
    with pytest.raises(EpisodeNotFound):
        await axis(core).absolute(ANIME, 3, 1)
    assert core.calls == 1


@pytest.mark.case(10)
async def test_axis_new_episode_only_in_core_api_resolves_after_reload() -> None:
    core = CoreApi()
    cache = axis(core)
    await cache.table(ANIME)
    core.animes[ANIME] = episodes(seasons=3)
    assert await cache.absolute(ANIME, 3, 1) == 25
    assert core.calls == 2


@pytest.mark.case(11)
async def test_axis_expired_cache_survives_failed_reload() -> None:
    core, clock = CoreApi(), Clock()
    cache = axis(core, clock)
    await cache.table(ANIME)
    clock.now += TTL_S + 1
    core.status = 503
    assert await cache.absolute(ANIME, 1, 12) == 12
    assert core.calls == 2


async def test_axis_expired_cache_reloads_when_core_api_is_up() -> None:
    core, clock = CoreApi(), Clock()
    cache = axis(core, clock)
    await cache.table(ANIME)
    clock.now += TTL_S - 1
    await cache.table(ANIME)
    assert core.calls == 1
    clock.now += 2
    await cache.table(ANIME)
    assert core.calls == 2


@pytest.mark.case(12)
@pytest.mark.parametrize("status", [500, 503], ids=["500", "503"])
async def test_axis_without_cache_and_failing_core_api_is_unavailable(status: int) -> None:
    core = CoreApi()
    core.status = status
    with pytest.raises(AxisUnavailable):
        await axis(core).absolute(ANIME, 1, 1)


@pytest.mark.case(12)
async def test_axis_response_without_absolute_number_counts_as_load_failure() -> None:
    core = CoreApi()
    core.animes[ANIME] = {"seasons": [{"seasonNumber": 1, "episodes": [{"episodeNumber": 1, "title": "t"}]}]}
    with pytest.raises(AxisUnavailable):
        await axis(core).table(ANIME)


@pytest.mark.case(13)
async def test_axis_core_api_404_is_anime_not_found() -> None:
    with pytest.raises(AnimeNotFound):
        await axis(CoreApi()).absolute(999, 1, 1)


async def test_axis_locate_gap_uses_nearest_lower_episode() -> None:
    core = CoreApi()
    body = episodes(seasons=1)
    del body["seasons"][0]["episodes"][4]  # 5화가 `closed` — 통산 5가 비어 있다
    core.animes[ANIME] = body
    table = await axis(core).table(ANIME)
    assert table.locate(5) == {"season": 1, "episode": 4}
    assert table.locate(None) is None
