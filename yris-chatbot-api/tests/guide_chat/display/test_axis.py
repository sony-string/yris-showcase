"""회차 축 캐시의 표시 번호 차이(SPEC-FDH-371-chatbot §2 「표시 번호」) — 케이스 371-1 · 371-2."""

from __future__ import annotations

from typing import Any

import httpx
import pytest
from app.guide_chat.episode_axis import EpisodeAxis

from tests.guide_chat.support import ANIME, CoreApi, episodes


def mushoku() -> dict[str, Any]:
    """무직전생 모양 — 시즌 1 = 통산 1~23, 시즌 2 = 통산 24~26이고 0화부터 적는다. 25는 가려져 목록에 없다."""
    body = episodes(seasons=2, per_season=23)
    body["seasons"][1]["episodes"] = [body["seasons"][1]["episodes"][i] for i in (0, 2)]  # 24 · 26
    for episode in body["seasons"][1]["episodes"]:
        episode["displayEpisodeNumber"] = episode["episodeNumber"] - 1
    return body


async def table_of(body: dict[str, Any]) -> Any:
    core = CoreApi()
    core.animes[ANIME] = body
    http = httpx.AsyncClient(transport=httpx.MockTransport(core), base_url="http://core")
    return await EpisodeAxis(http).table(ANIME)


@pytest.mark.case("371-1")
async def test_axis_keeps_a_display_offset_per_season_beside_the_unchanged_identity_axis() -> None:
    table = await table_of(mushoku())
    assert table.display_offset == {2: -1}  # 시즌 1은 표시 번호가 없다 — 차이 0
    assert (table.locate(24), table.by_tuple[(2, 1)], table.locate(25)) == (
        {"season": 2, "episode": 1},
        24,
        {"season": 2, "episode": 1},  # 가려진 25는 식별 축에서 그대로 앞 회차로 내린다
    )


@pytest.mark.case("371-2")
@pytest.mark.parametrize("value", ["missing", None], ids=["missing", "null"])
async def test_axis_without_display_number_has_no_offset(value: object) -> None:
    body = mushoku()
    for episode in body["seasons"][1]["episodes"]:
        if value == "missing":
            del episode["displayEpisodeNumber"]
        else:
            episode["displayEpisodeNumber"] = value
    assert (await table_of(body)).display_offset == {}
