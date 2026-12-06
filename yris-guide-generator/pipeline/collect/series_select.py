"""한 위키에 여러 작품이 사는 경우 — 등록 작품의 회차 문서만 고른다(결정적 — AniList 대조, 애매하면 멈춤).

강철의 연금술사 위키는 2003판(51화)과 BROTHERHOOD(2009판, 64화)를, 슈타인즈 게이트 위키는 본편(24화)과
제로(23화)를 한 곳에 둔다. 두 작품이 같은 회차 번호를 쓰므로 번호만 보는 축 정규화는 그 번호의 **첫 발견
문서**를 고르는데, 그게 어느 작품인지는 목록 순서가 정한다 — 실측에서 강연금 1~51화가 동음이의 문서·2003판에,
슈타게 11개 화가 제로 문서에 결합됐고 수집은 조용히 통과했다. 틀린 작품의 줄거리는 다른 이야기의 사건을
그 회차의 근거로 만든다.

**언제 끼어드나**: 한 번호를 다투는 문서들이 **다른 작품**으로 보일 때다. 근거는 둘 중 하나다 — 인포박스
`series` 칸이 서로 다른 작품을 가리키거나, 두 문서의 방영일이 허용 오차(±3일)보다 멀다. 방영일 근거가 따로
있는 이유는 한쪽 작품 문서에만 `series` 칸이 있는 위키다: 칸만 보면 칸 없는 쪽(다른 작품)이 다툼에 끼지
않은 것처럼 보여 첫 발견 우선이 그대로 남는다. 같은 번호를 달고 몇 년 떨어져 방영한 두 문서는 같은 회차일 수
없다. 다툼이 같은 작품 안의 일(부속 문서 `/Gallery`·`/Transcript` — 방영일이 없다 —, 같은 회차를 가리키는
중복 문서, 시즌 재번호 리다이렉트)인 위키는 종전 그대로 둔다 — 그 경우의 첫 발견 우선은 이 모듈의 관할이
아니다. 실측 14작품 중 끼어드는 위키는 강철의 연금술사·슈타인즈 게이트 둘뿐이었고(운영 6작품은 다툼 자체가
없다), 그 뒤 어둠의 실력자가 되고 싶어서! 위키가 더해졌다(아래).

**어떻게 고르나**: `series` 값마다 문서를 묶고, 등록된 AniList 항목과 맞는 묶음을 찾는다. 맞는다는 것은
전부다 — 묶음의 정수 회차 집합이 정확히 1..N이고(N = 등록 항목 회차 수 합), 한 번호에 문서가 하나뿐이고,
1화 방영일이 등록 항목 중 가장 이른 시작일 ±3일 안이다. 정확히 한 묶음만 맞으면 그 묶음을 쓴다.

등록 항목이 하나뿐인데 AniList가 회차 수를 비워 두면(끝나지 않은 장편 — 원피스) 1..N 대조가 설 수 없다.
이때는 회차 수 대신 「1화부터 빈 번호 없이 이어지고 1화 방영일이 시작일 ±3일 안인 묶음」이 정확히 하나일 때만
고른다. 원피스 위키는 본편(「Episode N」, 1999년 시작)과 특별 편집판(「Episode N (Special Edited Version)」,
2024년 시작)이 1~21화를 다투는데, 첫 방영일이 본편만 맞는다. 첫 방영일이 같은 묶음이 둘이면 회차 수 없이는
가를 근거가 없어 멈춘다. 항목이 여럿이고 그중 일부의 회차 수를 모르면 종전대로 멈춘다(시즌 경계를 못 세운다).

`series` 칸이 아무 문서에도 없으면(방영일로만 다툼이 드러난 위키) **문서명의 회차 번호 앞부분**으로 묶고 같은
대조를 한다. 어둠의 실력자 위키가 이 꼴이다 — 본편(「Episode N」, 2기가 21화부터 이어 센다)과 꼬마 단편
(「Kagejitsu - Episode N」)을 한 회차 카테고리에 두고 1~29화를 함께 쓰는데, 어느 문서에도 작품 칸이 없다.
앞부분은 구분 기호·공백·대소문자를 접은 키라 본편은 빈 키, 단편은 「kagejitsu」다. 작품을 번호 뒤 괄호에 적는
위키(마도카 위키 「Episode 01」·「Episode 01 (Magia Record)」)가 있어 그 괄호도 키에 넣는다. 번호 토큰이
없는 문서(극장판·틀 문서)와 부속 문서(「Episode 3/Gallery」)는 어느 묶음에도 들지 않는다. 앞부분으로도
정확히 한 묶음이 맞지 않으면 종전대로 멈춘다 — 사유는 작품 칸 없음 그대로고, 묶음 요약을 상세에 남긴다.

**조용히 틀린 작품을 고를 수 없는 이유**: 선택 근거가 등록 설정(AniList 항목)이고, 회차 수와 첫 방영일을
동시에 맞춰야 한다. 틀린 작품이 뽑히려면 그 작품이 등록 작품과 회차 수·첫 방영일이 다 같아야 하는데, 그건
등록 자체가 틀렸다는 뜻이다. 문서명 앞부분은 묶는 방법일 뿐 고르는 근거가 아니다 — 앞부분 묶음도 같은
대조를 통과해야 한다. 아무 묶음도 안 맞거나 둘 이상 맞으면, AniList 시작일을 모르면(회차 수는 위 장편 규칙만),
AniList가 배선되지 않았으면 고르지 않고 멈춘다 — 노드는 축을 비운 채 verdict를 세운다(남의 작품 줄거리를
한 줄도 받지 않는다). 사유와 묶음별 요약은 verdict 상세에 남는다.

등록 필드를 새로 두지 않은 이유: 위키 카테고리·문서명 규칙을 사람이 적게 하면 등록 계약·어드민 입력이
늘고, 적힌 값이 틀려도 기계는 맞는지 알 수 없다(강연금 위키의 2009판 카테고리는 64화 중 10화만 담고 있다).
`series` 칸(없으면 문서명 앞부분) + AniList 대조는 사람 입력 없이 서고, 맞지 않으면 멈춘다.
"""

from __future__ import annotations

import re
from collections.abc import Callable, Sequence
from dataclasses import dataclass, field, replace
from datetime import date
from typing import TYPE_CHECKING

from pipeline.collect.axis import is_special_ordinal
from pipeline.collect.season_fill import AIR_DATE_TOLERANCE_DAYS
from pipeline.collect.types import DISCOVERY_TITLE_REDIRECT, DiscoveredPage

if TYPE_CHECKING:
    from adapters.anilist import AniListSeasonMedia

STATUS_NOT_NEEDED = "not_needed"
STATUS_APPLIED = "applied"
STATUS_BLOCKED = "blocked"

REASON_ANILIST_UNWIRED = "anilist_unwired"
REASON_NO_REGISTERED_MEDIA = "no_registered_media"
REASON_EPISODES_UNKNOWN = "anilist_episodes_unknown"
REASON_START_UNKNOWN = "anilist_start_unknown"
REASON_NO_MATCH = "no_series_matches"
REASON_AMBIGUOUS = "several_series_match"
REASON_NO_SERIES_FIELD = "contested_without_series_field"

# 무엇으로 묶었나(판정 상세 `basis`) — 인포박스 series 칸, 또는 칸이 아무 문서에도 없을 때 문서명 앞부분.
BASIS_SERIES = "series"
BASIS_TITLE_PREFIX = "title_prefix"

# 멈춤 설명에 싣는 묶음 수 상한(동음이의·부속 문서 묶음까지 다 실으면 관측이 무겁다).
_MAX_LISTED_GROUPS = 6

# 문서명의 회차 번호 토큰 — Fandom 어댑터가 제목에서 통산 번호를 읽는 꼴(「Episode N」)과 같다. 번호를
# 인포박스에서 읽는 위키(「Beast Titan (Episode)」 꼴)는 토큰이 없어 앞부분 묶음이 서지 않는다.
_TITLE_EPISODE = re.compile(r"\bEpisode\s+\d+", re.IGNORECASE)
# 번호 뒤에서 문서명을 맺는 괄호 — 작품을 번호 뒤에 적는 위키의 자리(「Episode 01 (Magia Record)」).
_TITLE_QUALIFIER = re.compile(r"\(([^()]*)\)\s*$")


@dataclass(frozen=True)
class SeriesGroup:
    """묶음 키(`series` 값 또는 문서명 앞부분) 하나의 문서 묶음 요약 — 정수 회차 집합·번호 다툼·1화 방영일."""

    series: str
    ordinals: tuple[int, ...]
    contested: tuple[int, ...]
    first_air: str | None

    def render(self) -> str:
        span = f"{self.ordinals[0]}~{self.ordinals[-1]}" if self.ordinals else "-"
        contested = f"·번호 다툼 {list(self.contested[:5])}" if self.contested else ""
        first = self.first_air or "방영일 없음"
        return f"{self.series!r} {len(self.ordinals)}화({span})·1화 {first}{contested}"


@dataclass(frozen=True)
class SeriesSelection:
    """작품 선택 판정. `pages`는 적용(applied) 판정에만 — 고른 작품의 발견 엔트리(순서 보존, 별칭 제외)."""

    status: str
    reason: str = ""
    detail: str = ""
    series: str | None = None
    pages: tuple[DiscoveredPage, ...] = ()
    groups: tuple[SeriesGroup, ...] = field(default_factory=tuple)
    # 묶은 근거(BASIS_*) — 묶음을 세운 판정에만. 문서명 앞부분이면 `series`·묶음 키가 그 앞부분이다.
    basis: str = ""

    @property
    def blocked(self) -> bool:
        return self.status == STATUS_BLOCKED

    def as_detail(self) -> dict[str, object]:
        """verdict 관측용 평면 사전."""
        out: dict[str, object] = {"status": self.status}
        if self.reason:
            out["reason"] = self.reason
        if self.detail:
            out["detail"] = self.detail
        if self.basis:
            out["basis"] = self.basis
        if self.series is not None:
            out["series"] = self.series
        if self.groups:
            out["groups"] = {g.series: len(g.ordinals) for g in self.groups}
        return out


NOT_NEEDED = SeriesSelection(STATUS_NOT_NEEDED)


def _ordinal(page: DiscoveredPage) -> int | None:
    """축 정규화와 같은 편입 규칙의 통산 번호(정수 표기·양수만) — 그 밖은 다툼에 끼지 않는다."""
    raw = (page.raw_number or "").strip()
    if not raw.isdigit():
        return None
    ordinal = int(raw)
    return None if is_special_ordinal(ordinal) else ordinal


def _own_ordinals(pages: Sequence[DiscoveredPage]) -> dict[str, set[int]]:
    """문서명 → 그 문서가 **자기 이름으로** 발견됐을 때의 번호들(리다이렉트 경유 번호 제외)."""
    own: dict[str, set[int]] = {}
    for page in pages:
        ordinal = _ordinal(page)
        if ordinal is not None and page.discovery != DISCOVERY_TITLE_REDIRECT:
            own.setdefault(page.title, set()).add(ordinal)
    return own


def _is_alias(page: DiscoveredPage, own: dict[str, set[int]]) -> bool:
    """같은 문서의 **다른 번호** 리다이렉트인가 — 그 문서가 자기 이름으로는 다른 번호를 갖는다.

    시즌마다 다시 센 번호로 만든 리다이렉트(「Episode 1 (Season 2)」 → 「Episode 29」)나 번호를 잘못 단
    리다이렉트(실측 강연금 「Episode 14 …」 → 12화 문서)가 이 꼴이다. 다른 작품이 아니라 같은 문서의 별칭이다.
    """
    ordinal = _ordinal(page)
    if ordinal is None or page.discovery != DISCOVERY_TITLE_REDIRECT:
        return False
    return bool(own.get(page.title, {ordinal}) - {ordinal})


def _claimants(pages: Sequence[DiscoveredPage]) -> dict[int, dict[str, DiscoveredPage]]:
    """통산 번호 → {해소된 문서명: 첫 발견 엔트리}. 같은 문서의 다른 번호 리다이렉트(별칭)는 뺀다."""
    own = _own_ordinals(pages)
    claims: dict[int, dict[str, DiscoveredPage]] = {}
    for page in pages:
        ordinal = _ordinal(page)
        if ordinal is None or _is_alias(page, own):
            continue
        claims.setdefault(ordinal, {}).setdefault(page.title, page)
    return claims


def _claims(pages: Sequence[DiscoveredPage]) -> dict[int, dict[str, str | None]]:
    """통산 번호 → {해소된 문서명: series}. 같은 문서의 다른 번호 리다이렉트(별칭)는 다툼으로 세지 않는다."""
    return {
        ordinal: {title: page.series for title, page in titles.items()}
        for ordinal, titles in _claimants(pages).items()
    }


def _contested_by_other_work(titles: dict[str, DiscoveredPage]) -> bool:
    """한 번호의 문서들이 다른 작품으로 보이는가 — `series` 값이 둘 이상이거나 방영일이 허용 오차보다 멀다."""
    if len({page.series for page in titles.values() if page.series is not None}) > 1:
        return True
    airs = [air for air in (_parse_date(page.air_date) for page in titles.values()) if air is not None]
    return len(airs) > 1 and (max(airs) - min(airs)).days > AIR_DATE_TOLERANCE_DAYS


def contested_ordinals(pages: Sequence[DiscoveredPage]) -> tuple[int, ...]:
    """다른 작품으로 보이는 문서들이 다투는 통산 번호(오름차순) — 판정·관측 공용."""
    return tuple(
        sorted(o for o, titles in _claimants(pages).items() if _contested_by_other_work(titles))
    )


def needs_selection(pages: Sequence[DiscoveredPage]) -> bool:
    """같은 번호를 다투는 문서들이 **다른 작품**으로 보이는가(근거는 모듈 문면 — series 칸 또는 방영일)."""
    return bool(contested_ordinals(pages))


def unwired() -> SeriesSelection:
    """AniList 미배선 — 대조할 등록 근거가 없어 고르지 않는다."""
    return SeriesSelection(
        STATUS_BLOCKED,
        REASON_ANILIST_UNWIRED,
        "한 위키에 여러 작품이 같은 회차 번호를 쓰는데 AniList 어댑터가 없어 등록 작품을 가릴 근거가 없다",
    )


def title_prefix(title: str) -> str | None:
    """문서명에서 회차 번호 토큰 앞부분(구분 기호·공백·대소문자를 접은 키) — 앞부분 묶음의 키.

    「Episode 3」은 빈 키, 「Kagejitsu - Episode 3」은 「kagejitsu」다. 번호 뒤 괄호도 키에 든다 — 「Episode 3
    (Magia Record)」은 「magia record」다. 토큰이 없거나(극장판·틀 문서·인포박스
    번호 위키) 토큰 뒤에 하위 문서 경로가 붙으면(「Episode 3/Gallery」) None — 어느 묶음에도 들지 않는다.
    리다이렉트 엔트리의 문서명은 해소된 문서명이라 그 대상 문서와 같은 묶음에 든다.
    """
    match = _TITLE_EPISODE.search(title)
    if match is None or "/" in title[match.end() :]:
        return None
    qualifier = _TITLE_QUALIFIER.search(title, match.end())
    key = f"{title[: match.start()]} {qualifier.group(1) if qualifier else ''}"
    return re.sub(r"[\W_]+", " ", key).strip().casefold()


def _series_key(page: DiscoveredPage) -> str | None:
    return page.series


def _prefix_key(page: DiscoveredPage) -> str | None:
    return title_prefix(page.title)


def select_series(
    pages: Sequence[DiscoveredPage], media: Sequence[AniListSeasonMedia]
) -> SeriesSelection:
    """등록 AniList 항목(회차 수 합·가장 이른 시작일)과 정확히 한 묶음이 맞을 때만 고른다.

    묶음은 `series` 값마다다. 그 칸이 아무 문서에도 없으면 문서명 앞부분마다 묶어 같은 대조를 하고, 못 고르면
    작품 칸 없음 사유로 멈춘다(근거는 모듈 문면).
    """
    if any(page.series is not None for page in pages):
        return _select(pages, media, BASIS_SERIES, _series_key)
    contests = _render_contests(pages)
    if not _groups(pages, _prefix_key):
        # 묶을 근거 자체가 없다 — 작품 칸도, 문서명의 번호 토큰도 없다. AniList 값과 무관하게 멈추고, 다툼의
        # 모양을 남긴다.
        return SeriesSelection(
            STATUS_BLOCKED,
            REASON_NO_SERIES_FIELD,
            "같은 번호를 방영일이 먼 문서들이 다투는데 어느 문서에도 작품(series) 칸이 없어 가를 근거가 "
            "없다 — " + contests,
        )
    selection = _select(pages, media, BASIS_TITLE_PREFIX, _prefix_key)
    if not selection.blocked:
        return selection
    # 앞부분 묶음으로도 못 골랐다 — 사유는 종전 그대로 두고, 왜 못 골랐는지(AniList 결손·묶음 대조)를 붙인다.
    return replace(
        selection,
        reason=REASON_NO_SERIES_FIELD,
        basis=BASIS_TITLE_PREFIX,
        detail="같은 번호를 방영일이 먼 문서들이 다투는데 어느 문서에도 작품(series) 칸이 없고, 문서명 "
        f"앞부분으로 묶어도 등록 작품을 하나로 가리지 못한다 — {contests} / {selection.detail}",
    )


def _select(
    pages: Sequence[DiscoveredPage],
    media: Sequence[AniListSeasonMedia],
    basis: str,
    key: Callable[[DiscoveredPage], str | None],
) -> SeriesSelection:
    """`key` 값마다 묶어 등록 AniList 항목과 대조한다 — 정확히 한 묶음이 맞을 때만 그 묶음의 문서를 고른다."""
    if not media:
        return SeriesSelection(STATUS_BLOCKED, REASON_NO_REGISTERED_MEDIA, "등록된 AniList 항목이 없다")
    unknown = [item.media_id for item in media if item.episodes is None]
    if unknown and len(media) > 1:
        # 시즌이 여럿인데 일부 회차 수를 모르면 합 N도, 시즌 경계도 못 세운다.
        return SeriesSelection(
            STATUS_BLOCKED, REASON_EPISODES_UNKNOWN, f"AniList 회차 수를 모르는 항목이 있다: {unknown}"
        )
    starts = [_parse_date(item.start_date) for item in media]
    if any(start is None for start in starts):
        ids = [item.media_id for item, start in zip(media, starts, strict=True) if start is None]
        return SeriesSelection(
            STATUS_BLOCKED, REASON_START_UNKNOWN, f"AniList 방영 시작일을 모르는 항목이 있다: {ids}"
        )
    start = min(s for s in starts if s is not None)
    groups = _groups(pages, key)
    listed = " · ".join(group.render() for group in groups[:_MAX_LISTED_GROUPS])

    if unknown:
        # 항목 하나의 회차 수가 비었다 = 아직 끝나지 않은 장편(원피스 — AniList가 회차 수를 비워 둔다). 1..N
        # 대조가 설 수 없으니 회차 수 대신 「1화부터 빈 번호 없이 이어지고 1화 방영일이 시작일과 맞는 묶음」이
        # 정확히 하나일 때만 고른다. 첫 방영일이 같은 묶음이 둘이면 회차 수 없이는 가를 근거가 없어 멈춘다.
        matches = [group for group in groups if _matches_open_ended(group, start)]
        summary = f"등록 AniList 회차 수 미정(방영 중)·시작 {start} / 묶음: {listed}"
        if len(matches) != 1:
            return SeriesSelection(
                STATUS_BLOCKED,
                REASON_EPISODES_UNKNOWN,
                f"AniList 회차 수를 모르는 항목이 있다: {unknown} — 1화부터 이어지고 첫 방영일이 맞는 묶음이 "
                + ("없다" if not matches else "둘 이상이다")
                + f" — {summary}",
                groups=tuple(groups),
                basis=basis,
            )
    else:
        total = sum(item.episodes or 0 for item in media)
        expected = tuple(range(1, total + 1))
        matches = [group for group in groups if _matches(group, expected, start)]
        summary = f"등록 AniList 합 {total}화·시작 {start} / 묶음: {listed}"
        if len(matches) != 1:
            return SeriesSelection(
                STATUS_BLOCKED,
                REASON_NO_MATCH if not matches else REASON_AMBIGUOUS,
                (
                    "등록 작품과 맞는 묶음이 없다 — "
                    if not matches
                    else "등록 작품과 맞는 묶음이 둘 이상이다 — "
                )
                + summary,
                groups=tuple(groups),
                basis=basis,
            )
    chosen = matches[0].series
    members = [page for page in pages if key(page) == chosen]
    own = _own_ordinals(members)
    return SeriesSelection(
        STATUS_APPLIED,
        series=chosen,
        detail=summary,
        # 별칭 리다이렉트는 넘기지 않는다 — 축 정규화는 같은 번호의 첫 발견 문서를 고르므로, 별칭이 목록에서
        # 먼저 나오면 그 번호 자리에 다른 회차 문서가 앉는다(판정에서 뺀 것과 같은 기준으로 축에서도 뺀다).
        pages=tuple(page for page in members if not _is_alias(page, own)),
        groups=tuple(groups),
        basis=basis,
    )


def _render_contests(pages: Sequence[DiscoveredPage]) -> str:
    """멈춤 설명용 — 다투는 번호 몇 개와 그 문서·방영일."""
    claimants = _claimants(pages)
    contested = contested_ordinals(pages)
    rendered = []
    for ordinal in contested[:3]:
        listed = ", ".join(f"{t}({p.air_date or '방영일 없음'})" for t, p in claimants[ordinal].items())
        rendered.append(f"{ordinal}화: {listed}")
    more = f" 외 {len(contested) - 3}개 번호" if len(contested) > 3 else ""
    return " · ".join(rendered) + more


def _groups(
    pages: Sequence[DiscoveredPage], key: Callable[[DiscoveredPage], str | None]
) -> list[SeriesGroup]:
    """`key` 값마다 묶음 요약(값 없는 문서 — 동음이의·부속 문서 — 는 어느 작품의 회차도 아니다)."""
    by_series: dict[str, list[DiscoveredPage]] = {}
    for page in pages:
        value = key(page)
        if value is not None:
            by_series.setdefault(value, []).append(page)
    groups: list[SeriesGroup] = []
    for series, members in sorted(by_series.items()):
        claims = _claims(members)
        contested = tuple(sorted(o for o, titles in claims.items() if len(titles) > 1))
        first_air = None
        if 1 in claims and 1 not in contested:
            (first_title,) = claims[1]
            first_air = next((p.air_date for p in members if p.title == first_title and p.air_date), None)
        groups.append(
            SeriesGroup(
                series=series, ordinals=tuple(sorted(claims)), contested=contested, first_air=first_air
            )
        )
    return groups


def _matches(group: SeriesGroup, expected: tuple[int, ...], start: date) -> bool:
    """회차 집합이 정확히 1..N이고, 번호 다툼이 없고, 1화 방영일이 시작일 ±허용 오차 안이다."""
    first = _parse_date(group.first_air)
    if group.ordinals != expected or group.contested or first is None:
        return False
    return abs((first - start).days) <= AIR_DATE_TOLERANCE_DAYS


def _matches_open_ended(group: SeriesGroup, start: date) -> bool:
    """회차 수를 모를 때의 대조 — 1화부터 빈 번호 없이 이어지고, 번호 다툼이 없고, 1화 방영일이 시작일
    ±허용 오차 안이다."""
    if not group.ordinals:
        return False
    return _matches(group, tuple(range(1, group.ordinals[-1] + 1)), start)


def _parse_date(raw: str | None) -> date | None:
    if not raw:
        return None
    try:
        return date.fromisoformat(str(raw)[:10])
    except ValueError:
        return None
