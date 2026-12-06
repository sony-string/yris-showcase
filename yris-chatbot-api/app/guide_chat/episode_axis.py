"""회차 축 캐시(SPEC-FDH-12-chatbot-api §2 「회차 축 캐시와 실효 기준」, ARCH LD-9 · §5.3).

core-api 공개 회차 목록을 작품당 통째로 읽어 (시즌, 회차) ↔ 통산 N 표로 프로세스에 둔다.
같은 목록에서 시즌 → 표시 번호 차이(SPEC-FDH-371-chatbot)도 담는다 — 지시문 · 게이트가 회차를 적는 번호다.
- 유효 시간 60분. 만료 뒤 다시 읽다 실패하면 낡은 표를 그대로 쓴다.
- `basis` 튜플이 표에 없으면 한 번 다시 읽고, 그래도 없으면 `EpisodeNotFound`.
- 표가 없는데 읽기가 실패하면 `AxisUnavailable`, core-api가 404면 `AnimeNotFound`(슬러그가 아니라
  상태코드로 본다).
"""

from __future__ import annotations

import bisect
import logging
import time
from collections.abc import Callable
from dataclasses import dataclass, field
from typing import Any

import httpx

logger = logging.getLogger(__name__)

TTL_S = 3600.0
TIMEOUT_S = 3.0


class AnimeNotFound(Exception):
    """core-api가 404 — 작품·게시본 없음."""


class EpisodeNotFound(Exception):
    """재적재 뒤에도 표에 없는 (시즌, 회차)."""


class AxisUnavailable(Exception):
    """표가 없고 core-api도 읽을 수 없음."""


@dataclass(frozen=True)
class AxisTable:
    by_tuple: dict[tuple[int, int], int]  # (시즌, 회차) → N
    by_n: tuple[tuple[int, int, int], ...]  # (N, 시즌, 회차) — N 오름차순
    loaded_at: float
    # 시즌 → 표시 번호 − 시즌 안 번호(시즌 안에서 일정). 목록에 없는(가려진) 회차에도 같은 차이를 더한다.
    display_offset: dict[int, int] = field(default_factory=dict)

    def locate(self, n: int | None) -> dict[str, int] | None:
        """N → `{season, episode}`. 표에 없는 N(`closed` 회차)은 그보다 작은 가장 가까운 회차."""
        if n is None or not self.by_n:
            return None
        index = max(bisect.bisect_right(self.by_n, n, key=lambda row: row[0]) - 1, 0)
        _, season, episode = self.by_n[index]
        return {"season": season, "episode": episode}


def _parse(body: Any, loaded_at: float) -> AxisTable:
    by_tuple = {
        (int(season["seasonNumber"]), int(episode["episodeNumber"])): int(episode["absoluteNumber"])
        for season in body["seasons"]
        for episode in season["episodes"]
    }
    by_n = tuple(sorted((n, s, e) for (s, e), n in by_tuple.items()))
    # 차이는 시즌 안에서 일정하다 — 표시 번호가 실린 아무 회차에서 구한다. 없으면(옛 core-api · null) 0(NFR-2)
    offset = {
        int(season["seasonNumber"]): int(episode["displayEpisodeNumber"]) - int(episode["episodeNumber"])
        for season in body["seasons"]
        for episode in season["episodes"]
        if episode.get("displayEpisodeNumber") is not None
    }
    return AxisTable(by_tuple, by_n, loaded_at, offset)


class EpisodeAxis:
    def __init__(self, http: httpx.AsyncClient, clock: Callable[[], float] = time.monotonic) -> None:
        self._http = http  # base_url = core-api 주소
        self._clock = clock
        self._tables: dict[int, AxisTable] = {}

    async def table(self, anime_id: int) -> AxisTable:
        """그 작품의 표 — 없거나 만료면 읽는다."""
        return (await self._get(anime_id))[0]

    async def absolute(self, anime_id: int, season: int, episode: int) -> int:
        """`basis` 튜플 → 통산 N. 미스면 재적재 1회(방금 읽은 표면 다시 읽지 않는다)."""
        table, just_loaded = await self._get(anime_id)
        n = table.by_tuple.get((season, episode))
        if n is None and not just_loaded:
            n = (await self._load(anime_id)).by_tuple.get((season, episode))
        if n is None:
            raise EpisodeNotFound
        return n

    async def _get(self, anime_id: int) -> tuple[AxisTable, bool]:
        cached = self._tables.get(anime_id)
        if cached is not None and self._clock() - cached.loaded_at < TTL_S:
            return cached, False
        return await self._load(anime_id), True

    async def _load(self, anime_id: int) -> AxisTable:
        try:
            response = await self._http.get(
                f"/v1/anime/{anime_id}/episodes", params={"lang": "en"}, timeout=TIMEOUT_S
            )
            if response.status_code != httpx.codes.NOT_FOUND:
                response.raise_for_status()
                table = _parse(response.json(), self._clock())
        except (httpx.HTTPError, ValueError, KeyError, TypeError) as exc:
            logger.warning(
                "회차 축 적재 실패", extra={"anime_id": anime_id, "error_class": type(exc).__name__}
            )
            cached = self._tables.get(anime_id)
            if cached is None:
                raise AxisUnavailable from None
            return cached
        if response.status_code == httpx.codes.NOT_FOUND:
            self._tables.pop(anime_id, None)
            raise AnimeNotFound
        self._tables[anime_id] = table
        return table
