"""AniList가 위키의 0화를 1화로 센 등록 항목 — 그 한 화를 빼고 대조한다(결정적 — 두 원천의 방영일이 한 칸
밀린 채 같이 맞을 때만).

시원찮은 그녀를 위한 육성방법 1기 위키는 「Episode 0」(2015-01-08)과 「Episode 1~12」(1화 2015-01-15)를
두는데, AniList 항목(20657)은 0화를 1화로 세어 13화·시작 2015-01-09다. 작품 선택(`series_select`)은 묶음의
회차 집합이 정확히 1..N이고 1화 방영일이 시작일 ±3일 안이기를 요구하므로 위키 1~12화는 13화·01-09와 어느
쪽으로도 맞지 않아 멈추고, 시즌 채움(`season_fill`)도 회차 수가 축 길이와 달라 건너뛴다. 0화는 축 정규화가
특별편으로 빼므로(`axis.is_special_ordinal`) 위키 쪽을 늘려 맞출 수 없다 — 등록 항목 쪽에서 그 한 화를 뺀다.
0화는 그대로 축에서 빠지고, 가이드는 위키 1화부터다.

**언제 빼나(전부)**:
  ① 항목의 회차 수(2 이상)·시작일·AniList 2화 방영일을 안다.
  ② 위키에 번호 0 문서가 있고 그 방영일이 항목 시작일 ±3일 안이다 — AniList 1화가 위키 0화다.
  ③ 그 0화와 같은 묶음(작품 칸, 아무 문서에도 없으면 문서명 앞부분 — 작품 선택과 같은 키)에 1화 문서가 하나
     있고, 그 방영일이 시작일보다 3일 넘게 늦다 — 위키 1화는 AniList 1화가 아니다.
  ④ AniList 2화 방영일이 위키 1화 방영일 ±3일 안이다 — 한 칸 밀린 대응이 두 원천에서 같이 선다.
  ⑤ ②~④를 만족하는 0화 문서가 정확히 하나다.
빼면 회차 수·방영분 수를 하나 줄이고, 시작일을 AniList 2화 방영일로, 방영일 목록을 2화부터로 옮긴다. 작품
선택·시즌 채움·방영 중 경로가 모두 뺀 값을 본다.

**조용히 틀릴 수 없는 이유**: 근거가 위키 0화·1화와 AniList 1화·2화, 네 방영일의 대응이다. 극장 특전·총집편
「Episode 0」은 방영일이 시작일과 멀어 ②에서 빠지고, AniList가 0화를 세지 않는 작품은 위키 1화가 시작일과 맞아
③에서 빠진다. 0화와 1화를 같은 날 낸 작품도 ③에서 빠진다(어느 쪽이 AniList 1화인지 가를 근거가 없다 — 종전대로
둔다). 회차 수를 모르는 장편(원피스)은 ①에서 빠진다. 뺀 항목은 판정 상세에 남는다.
"""

from __future__ import annotations

from collections.abc import Callable, Sequence
from dataclasses import dataclass, replace
from datetime import date
from typing import TYPE_CHECKING

from pipeline.collect.season_fill import AIR_DATE_TOLERANCE_DAYS
from pipeline.collect.series_select import title_prefix
from pipeline.collect.types import DISCOVERY_TITLE_REDIRECT, DiscoveredPage

if TYPE_CHECKING:
    from adapters.anilist import AniListSeasonMedia


@dataclass(frozen=True)
class LeadingZero:
    """AniList 1화로 세어진 위키 0화 하나 — 한 화를 뺀 등록 항목과 그 근거 문서."""

    season: int
    media_id: int
    page: str  # 위키 0화 문서명
    episodes: int  # 빼기 전 AniList 회차 수
    start_date: str  # 빼기 전 시작일(= AniList 1화)
    shifted_start: str  # 뺀 뒤 시작일(= AniList 2화 방영일)

    def as_detail(self) -> dict[str, object]:
        """verdict 관측용 평면 사전."""
        return {
            "season": self.season,
            "media_id": self.media_id,
            "page": self.page,
            "episodes": [self.episodes, self.episodes - 1],
            "start_date": [self.start_date, self.shifted_start],
        }


def discount(
    media: Sequence[AniListSeasonMedia], pages: Sequence[DiscoveredPage]
) -> tuple[list[AniListSeasonMedia], tuple[LeadingZero, ...]]:
    """등록 항목마다 위키 0화를 1화로 셌는지 보고, 셌으면 그 한 화를 뺀 항목으로 바꾼다(순서 보존)."""
    zeros = _zero_pages(pages)
    if not zeros:
        return list(media), ()
    key = _group_key(pages)
    adjusted: list[AniListSeasonMedia] = []
    found: list[LeadingZero] = []
    for item in media:
        hit = _leading_zero(item, zeros, pages, key)
        if hit is None:
            adjusted.append(item)
            continue
        adjusted.append(_without_first(item))
        found.append(hit)
    return adjusted, tuple(found)


def _leading_zero(
    item: AniListSeasonMedia,
    zeros: Sequence[DiscoveredPage],
    pages: Sequence[DiscoveredPage],
    key: Callable[[DiscoveredPage], str | None],
) -> LeadingZero | None:
    start = _parse_date(item.start_date)
    second = _parse_date(item.aired_dates[1]) if len(item.aired_dates) > 1 else None
    if item.episodes is None or item.episodes < 2 or start is None or second is None:
        return None
    hits: list[DiscoveredPage] = []
    for zero in zeros:
        air = _parse_date(zero.air_date)
        group = key(zero)
        if air is None or group is None or abs((air - start).days) > AIR_DATE_TOLERANCE_DAYS:
            continue
        first = _first_episode_air(pages, key, group)
        if first is None or (first - start).days <= AIR_DATE_TOLERANCE_DAYS:
            continue
        if abs((first - second).days) > AIR_DATE_TOLERANCE_DAYS:
            continue
        hits.append(zero)
    if len(hits) != 1:
        return None
    return LeadingZero(
        season=item.season,
        media_id=item.media_id,
        page=hits[0].title,
        episodes=item.episodes,
        start_date=start.isoformat(),
        shifted_start=second.isoformat(),
    )


def _without_first(item: AniListSeasonMedia) -> AniListSeasonMedia:
    """AniList 1화(= 위키 0화)를 뺀 항목 — 회차 수·방영분 수 하나 줄이고, 시작일·방영일 목록을 2화부터로."""
    episodes = item.episodes
    aired = item.aired_episodes
    return replace(
        item,
        episodes=episodes - 1 if episodes is not None else None,
        start_date=item.aired_dates[1],
        aired_episodes=max(aired - 1, 0) if aired is not None else None,
        aired_dates=item.aired_dates[1:],
    )


def _ordinal(page: DiscoveredPage) -> int | None:
    """자기 이름으로 발견된 문서의 정수 번호 — 리다이렉트 경유 번호(시즌 재번호 별칭 등)는 세지 않는다."""
    raw = (page.raw_number or "").strip()
    if not raw.isdigit() or page.discovery == DISCOVERY_TITLE_REDIRECT:
        return None
    return int(raw)


def _zero_pages(pages: Sequence[DiscoveredPage]) -> list[DiscoveredPage]:
    """번호 0 문서(문서명마다 첫 발견 엔트리)."""
    seen: dict[str, DiscoveredPage] = {}
    for page in pages:
        if _ordinal(page) == 0:
            seen.setdefault(page.title, page)
    return list(seen.values())


def _group_key(pages: Sequence[DiscoveredPage]) -> Callable[[DiscoveredPage], str | None]:
    """작품 선택과 같은 묶음 키 — 작품 칸이 한 문서에라도 있으면 그 칸, 아니면 문서명 앞부분."""
    if any(page.series is not None for page in pages):
        return lambda page: page.series
    return lambda page: title_prefix(page.title)


def _first_episode_air(
    pages: Sequence[DiscoveredPage], key: Callable[[DiscoveredPage], str | None], group: str
) -> date | None:
    """묶음의 1화 방영일 — 1화 문서가 정확히 하나일 때만(둘이면 어느 것이 1화인지 모른다)."""
    firsts = [page for page in pages if key(page) == group and _ordinal(page) == 1]
    if len({page.title for page in firsts}) != 1:
        return None
    return next((air for air in (_parse_date(p.air_date) for p in firsts) if air is not None), None)


def _parse_date(raw: str | None) -> date | None:
    if not raw:
        return None
    try:
        return date.fromisoformat(str(raw)[:10])
    except ValueError:
        return None
