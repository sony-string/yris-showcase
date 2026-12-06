"""방영 중 경로 — 종전 위키 축 옆의 두 번째 회차 축(등록 AniList 항목 기준). 결정적·애매하면 붙이지 않음.

종전 회차 축은 위키 회차 문서만으로 선다. 두 경우에 그 축이 틀리거나 서지 않는다.

**한 위키에 여러 부가 사는 작품.** 죠죠 위키는 1부~6부를 한 곳에 두고, 6부(스틸 볼 런)를 따로 등록해도 위키
번호는 1부부터 센다(인포박스 「1 (191)」·시즌 6). 종전 경로는 1~13화를 TV판과 OVA가 다퉈 작품 선택에서
멈추거나, 멈추지 않으면 통산 191·시즌 6으로 세운다 — 그러면 어드민 온보딩(시작 1 고정)이 1~191화를 돌려
앞 부 190화를 새로 만든다. 그래서 이 작품 회차만 골라 **등록 순서로 1부터 다시 센다**(열거 축 —
`AXIS_RULE_ENUMERATED`).

**방영 중인 신작.** 팬 위키는 방영보다 늦게 채워진다(스틸 볼 런 2~5화는 방영됐는데 문서가 없다). 등록 AniList
항목의 방영 일정으로 그 회차가 방영됐음을 알고, 문서 없는 축 행을 세운다(축 출처 `anilist`, 꼬리 —
`AXIS_RULE_AIRING`). 그 회차의 줄거리는 자막 줄거리 단계가 만든다 — 자막 사용 작품에서만 세운다.

**표지 작품의 규칙(두 표지 공통).**

  1. 회차 좌표(시즌, 시즌 안 번호)는 등록 AniList 열거에서 온다. AniList가 방영분을 모르는 잡에서만 저장된
     좌표를 그대로 쓴다(축 고정 — 판정 상세에 사유가 남는다). 종전 시즌 채움은 타지 않는다.
  2. 위키 문서는 열거 회차에 「붙는」 것이다. 번호가 맞고 방영일이 있고 그 방영일이 AniList 방영일과 허용
     오차(±3일) 안일 때만 붙는다. 날짜가 없거나 어긋난 문서, 방영분 밖 번호의 문서, 같은 번호가 둘인 문서는
     붙이지 않고 그 이름과 사유를 판정 상세에 남긴다 — 위키 쪽 이상으로 축을 멈추거나 새 회차를 거르지 않는다.
     한 번 붙은 문서가 나중에 날짜가 어긋나게 바뀌면 붙인 채 둔다(같은 문서명일 때 — 상세에 남는다).
  3. 붙을 문서가 없는 회차는 자막 사용이면 문서 없는 행이고, 아니면 거기서 끊는다(지난 잡이 같은 좌표로 세운
     문서 없는 행은 유지한다).
  4. 멈춤은 좌표 충돌(저장된 행의 좌표가 바뀜·한 축에 같은 좌표가 둘)과 열거가 아예 불가능할 때뿐이다.

꼬리는 위키 축의 통산 번호로 문서를 찾는다(위키 행의 시즌 안 번호는 종전 정규화가 문서 순위로 매긴 값이라 쓰지
않는다). AniList 일정은 긴 작품의 앞 회차를 갖지 않는다(실측 원피스 — 1123화부터) — 꼬리는 그 회차를 위키
번호와 방영일만으로 붙인다(종전 축이 믿던 그대로). 열거 축은 위키 번호를 다시 매기는 경로라 AniList 방영일을
모르는 회차에는 문서를 붙이지 않는다.

**켜지는 때.** 저장된 축이 하나도 없는(처음 온보딩하는) 작품만 이 경로로 들어온다. 처음 온보딩의 판정은 표지
작품보다 엄격하다 — 이 경로로 갈지 자체를 정하는 자리라, 위키가 열거와 깔끔하게 맞지 않으면 들어가지 않는다.

  - 열거 축: 종전 경로가 작품 선택에서 막혔거나, 위키 축 1화 방영일이 등록 최초 시작일보다 허용 오차를 넘게
    **이를** 때(위키가 앞 부를 담고 있다는 방향 신호). 위키가 더 늦거나 오차 안이면 종전 경로다. 등록 창의
    위키 문서가 두 시즌 이상이거나, 번호가 겹치거나, 방영일이 어긋나거나, 위키가 AniList보다 앞서 있거나,
    창보다 이른 같은 위키 시즌에 창 안에 없는 번호의 문서가 있으면(선행 상영 등) 멈춘다. 방영일 신호만으로
    들어왔다가 멈추거나 붙은 위키 문서가 하나도 없으면 종전 경로 결과로 돌아간다 — 위키 축에 등록에 없는
    시즌이 있으면 돌아가지 않는다(앞 부까지 센 위키 축이 표지 없이 온보딩되면 고칠 길이 없다).
  - 방영 중 꼬리: 등록 항목 중 방영 중인 것이 있고 자막을 쓰는 작품. 방영분 안의 위키 회차가 전부 붙을 때만
    표지를 붙인다(이을 회차가 없어도 — 다음 잡에 위키가 늦으면 문서 없는 행을 세운다). 아니면 종전 경로다.

표지 없는 저장 축의 작품은 영원히 종전 경로다.
"""

from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass, replace
from datetime import date

from adapters.anilist import STATUS_CANCELLED, AniListSeasonMedia
from adapters.base import AXIS_AUTHORITY

from pipeline.collect.axis import detect_gaps
from pipeline.collect.season_fill import AIR_DATE_TOLERANCE_DAYS
from pipeline.collect.types import (
    SEASON_SOURCE_ANILIST,
    AxisEntry,
    AxisResult,
    DiscoveredPage,
    Provenance,
)

# 축 행의 규칙 표지(`AxisEntry.axis_rule`·`episode_axis.axis_rule`).
AXIS_RULE_ENUMERATED = "enumerated"  # 등록 항목 순서로 번호·시즌을 다시 매긴 축
AXIS_RULE_AIRING = "airing"  # 종전 위키 축 + 방영 중 꼬리(문서 없는 회차)

# 문서 없는 축 행의 출처·리비전. 리비전은 수집 단위 키의 축이라 위키 문서가 생기면 그 문서 리비전으로 바뀐다.
DOCLESS_SOURCE = "anilist"
DOCLESS_REVISION = "anilist-airing"

STATUS_APPLIED = "applied"
STATUS_SKIPPED = "skipped"
STATUS_BLOCKED = "blocked"

REASON_ANILIST_UNWIRED = "anilist_unwired"
REASON_NO_REGISTERED_MEDIA = "no_registered_media"
REASON_AIRED_UNKNOWN = "anilist_aired_unknown"
REASON_EARLIER_MEDIA_AIRING = "earlier_media_still_airing"
REASON_START_UNKNOWN = "anilist_start_unknown"
REASON_NO_PAGES = "no_pages_in_registered_window"
REASON_SEVERAL_SEASONS = "pages_span_several_wiki_seasons"
REASON_DUPLICATE_NUMBERS = "wiki_numbers_duplicated"
REASON_WIKI_AHEAD = "wiki_ahead_of_anilist"
REASON_AIR_DATE_MISMATCH = "air_date_disagrees_with_anilist"
REASON_STORED_MOVED = "stored_rows_moved"
REASON_TAIL_MISALIGNED = "tail_misaligned"
REASON_SUBTITLE_OFF = "subtitle_off"
REASON_DUPLICATE_COORDINATES = "duplicate_season_coordinates"

# 열거를 못 한 사유 중 AniList 쪽 결측(표지 작품은 저장된 축을 그대로 쓴다).
ENUMERATION_UNAVAILABLE = frozenset(
    {
        REASON_ANILIST_UNWIRED,
        REASON_NO_REGISTERED_MEDIA,
        REASON_AIRED_UNKNOWN,
        REASON_EARLIER_MEDIA_AIRING,
        REASON_START_UNKNOWN,
    }
)

# 위키 문서를 붙이지 않은 사유(판정 상세 `unattached_pages`).
UNATTACHED_UNDATED = "undated"  # 방영일이 없다
UNATTACHED_DATE_MISMATCH = "air_date_mismatch"  # AniList 방영일과 허용 오차보다 멀다
UNATTACHED_NO_ANILIST_DATE = "anilist_date_unknown"  # 열거 축 — AniList가 그 회차 방영일을 모른다
UNATTACHED_DUPLICATE = "duplicate_number"  # 같은 번호를 단 문서가 둘 이상
UNATTACHED_OTHER_SEASON = "other_wiki_season"  # 열거 축 — 등록 시즌에 대응하지 않는 위키 시즌의 문서
UNATTACHED_BEYOND = "beyond_registered_episodes"  # 등록 열거보다 뒤 번호(방영 전·등록에 없는 다음 시즌 문서)
UNATTACHED_AHEAD = "ahead_of_anilist"  # 등록 열거보다 뒤 번호인데 방영일은 이미 지났다(두 원천이 다르게 센다)
UNATTACHED_CUT = "earlier_episode_missing"  # 자막을 쓰지 않아 앞 회차에서 끊겼다
UNATTACHED_UNKNOWN_EPISODE = "anilist_episodes_unknown"  # 축 고정 잡 — 저장에 없는 새 회차라 좌표가 없다
# 열거 축 — 등록 창보다 이른데 창 안 위키 시즌과 같은 시즌이고 창 안에 없는 번호(선행 상영 등 이 작품 회차일
# 수 있다).
UNATTACHED_EARLY = "before_registered_window"
# 선행 상영으로 보는 거리 — 등록 시작일보다 이만큼 안쪽으로 이른 문서만(그보다 이르면 앞 부다).
EARLY_PREMIERE_DAYS = 90

# 처음 온보딩에서 이 경로로 들어가지 않을 사유(위키가 열거와 깔끔하게 맞지 않는다) → 판정 사유.
FRESH_ENUMERATED_REFUSALS = {
    UNATTACHED_OTHER_SEASON: REASON_SEVERAL_SEASONS,
    UNATTACHED_DUPLICATE: REASON_DUPLICATE_NUMBERS,
    UNATTACHED_DATE_MISMATCH: REASON_AIR_DATE_MISMATCH,
    UNATTACHED_AHEAD: REASON_WIKI_AHEAD,
    UNATTACHED_EARLY: REASON_AIR_DATE_MISMATCH,
}
FRESH_TAIL_REFUSALS = {
    UNATTACHED_DATE_MISMATCH: REASON_TAIL_MISALIGNED,
    UNATTACHED_UNDATED: REASON_TAIL_MISALIGNED,
    UNATTACHED_AHEAD: REASON_WIKI_AHEAD,
}


@dataclass(frozen=True)
class AiredEpisode:
    """등록 열거의 한 회차 — 통산 번호·등록 시즌·그 시즌 안 순번·방영일(일본 날짜, 모르면 None)."""

    ordinal: int
    season: int
    in_season_no: int
    air_date: str | None
    media_id: int


@dataclass(frozen=True)
class Enumeration:
    """등록 항목을 등록 순서로 이은 방영분. `reason`이 있으면 셀 수 없었다(그 사유)."""

    episodes: tuple[AiredEpisode, ...] = ()
    reason: str = ""
    detail: str = ""

    @property
    def refused(self) -> bool:
        return bool(self.reason)


@dataclass(frozen=True)
class Unattached:
    """붙이지 않은 위키 문서 — 문서명·붙으려던 등록 열거 번호(모르면 None)·사유."""

    title: str
    ordinal: int | None
    reason: str


@dataclass(frozen=True)
class AiringAxis:
    """방영 중 경로 판정 — `result`가 이번 축(없으면 종전 경로), 열거 축이면 `assigned`가 전송에 넘길 문서."""

    status: str
    rule: str | None = None
    reason: str = ""
    detail: str = ""
    result: AxisResult | None = None
    assigned: tuple[DiscoveredPage, ...] = ()
    docless: tuple[int, ...] = ()
    unattached: tuple[Unattached, ...] = ()
    # 한 번 붙은 문서인데 이번 잡에서 방영일이 어긋났다(붙인 채 둔다 — 문서명).
    drifted: tuple[str, ...] = ()
    # 이 판정이 기댄 등록 열거(모르면 None).
    aired: tuple[AiredEpisode, ...] | None = None
    # AniList 방영분을 몰라 저장된 좌표를 그대로 쓴 잡인가(판정 상세 최상위에 사유를 드러낸다).
    frozen: bool = False

    @property
    def applied(self) -> bool:
        return self.status == STATUS_APPLIED

    @property
    def blocked(self) -> bool:
        return self.status == STATUS_BLOCKED

    def as_detail(self) -> dict[str, object]:
        """verdict 관측용 평면 사전(붙이지 않은 문서는 앞 10건과 건수)."""
        out: dict[str, object] = {"status": self.status}
        if self.rule:
            out["rule"] = self.rule
        if self.reason:
            out["reason"] = self.reason
        if self.detail:
            out["detail"] = self.detail
        if self.docless:
            out["docless"] = list(self.docless)
        if self.unattached:
            out["unattached_pages"] = [
                {"title": u.title, "ordinal": u.ordinal, "reason": u.reason} for u in self.unattached[:10]
            ]
            out["unattached_count"] = len(self.unattached)
        if self.drifted:
            out["drifted_pages"] = list(self.drifted)
        if self.frozen:
            out["frozen"] = True
        return out

    def refusal(self, refusals: dict[str, str]) -> str | None:
        """처음 온보딩이 이 경로로 들어가지 않을 사유(없으면 None) — 붙이지 않은 문서의 사유로 가린다."""
        for item in self.unattached:
            if item.reason in refusals:
                return refusals[item.reason]
        return None


def blocked(reason: str, detail: str, *, rule: str | None = None) -> AiringAxis:
    return AiringAxis(STATUS_BLOCKED, rule=rule, reason=reason, detail=detail)


def abandoned(airing: AiringAxis) -> AiringAxis:
    """처음 온보딩에서 멈춘 열거 시도를 접는다 — 종전 경로로 돌아가고 사유만 판정 상세에 남긴다."""
    return replace(
        airing,
        status=STATUS_SKIPPED,
        detail=f"종전 경로로 돌아감 — {airing.detail}",
        result=None,
        assigned=(),
        docless=(),
    )


def stored_rule(entries: Sequence[AxisEntry]) -> str | None:
    """저장된 축이 어느 규칙으로 섰는가 — 열거 축 표지가 하나라도 있으면 열거 축, 꼬리면 꼬리, 없으면 None."""
    rules = {entry.axis_rule for entry in entries if entry.axis_rule}
    if AXIS_RULE_ENUMERATED in rules:
        return AXIS_RULE_ENUMERATED
    if AXIS_RULE_AIRING in rules:
        return AXIS_RULE_AIRING
    return None


def is_docless(entry: AxisEntry) -> bool:
    """위키 문서 없이 방영 일정으로 세운 축 행인가(줄거리를 위키에서 읽지 않는다)."""
    return entry.provenance.source == DOCLESS_SOURCE


def enumerate_aired(media: Sequence[AniListSeasonMedia]) -> Enumeration:
    """등록 항목을 등록 순서대로 이은 방영분 — 통산은 1부터, 시즌 안 순번은 등록 시즌마다 1부터.

    덜 방영된 항목(방영 중·회차 수보다 덜 나온 항목) 뒤에 이미 방영분이 있는 항목이 오면 세지 않는다 — 뒤
    항목 회차가 어느 번호에 오는지 정할 수 없다. 뒤 항목이 아직 방영 전(방영분 0)이면 앞 항목을 그대로 센다
    (다음 쿨을 미리 등록한 작품이 앞 쿨 방영 내내 멈추지 않게). 중단된 항목은 방영된 데까지가 그 항목의
    전부라 덜 방영된 항목으로 보지 않는다. 방영분을 모르는 항목이 있으면 세지 않는다(회차를 지어내지 않는다).
    """
    if not media:
        return Enumeration(reason=REASON_NO_REGISTERED_MEDIA, detail="등록된 AniList 항목이 없다")
    episodes: list[AiredEpisode] = []
    in_season: dict[int, int] = {}
    for index, item in enumerate(media):
        if item.aired_episodes is None:
            return Enumeration(
                reason=REASON_AIRED_UNKNOWN,
                detail=f"AniList 항목 {item.media_id}의 방영 회차 수를 모른다(상태 {item.status})",
            )
        unfinished = item.releasing or (
            item.status != STATUS_CANCELLED and (item.episodes or 0) > item.aired_episodes
        )
        # 뒤 항목의 방영분을 모르면(None) 방영됐을 수 있다고 본다.
        later_aired = any(later.aired_episodes != 0 for later in media[index + 1 :])
        if unfinished and later_aired:
            return Enumeration(
                reason=REASON_EARLIER_MEDIA_AIRING,
                detail=f"뒤 항목이 있는데 AniList 항목 {item.media_id}가 아직 방영 중이다",
            )
        for number in range(1, item.aired_episodes + 1):
            in_season[item.season] = in_season.get(item.season, 0) + 1
            dates = item.aired_dates
            episodes.append(
                AiredEpisode(
                    ordinal=len(episodes) + 1,
                    season=item.season,
                    in_season_no=in_season[item.season],
                    air_date=dates[number - 1] if number - 1 < len(dates) else None,
                    media_id=item.media_id,
                )
            )
    return Enumeration(episodes=tuple(episodes))


def earliest_start(media: Sequence[AniListSeasonMedia]) -> date | None:
    """등록 항목 중 가장 이른 방영 시작일(하나라도 모르면 None).

    아직 방영 전(방영분 0)인 항목은 빼고 본다 — 미리 등록한 다음 쿨은 시작일이 비어 있기 쉽고, 등록 창은
    방영된 항목으로 정해진다. 전부 방영 전이면 전부를 본다.
    """
    aired = [item for item in media if item.aired_episodes != 0] or list(media)
    starts = [_parse_date(item.start_date) for item in aired]
    if not starts or any(start is None for start in starts):
        return None
    return min(start for start in starts if start is not None)


def wiki_has_unregistered_seasons(
    entries: Sequence[AxisEntry], registered_seasons: Sequence[int]
) -> bool:
    """위키 축에 등록에 없는 시즌이 있는가 — 앞 부가 함께 사는 위키의 질의 없는 신호(미주입이면 거짓)."""
    registered = set(registered_seasons)
    return bool(registered) and any(
        entry.season is not None and entry.season not in registered for entry in entries
    )


def wiki_ends_before(entries: Sequence[AxisEntry], start: date | None) -> bool:
    """위키 축의 방영일 있는 회차가 모두 등록 시작일보다 선행 상영 거리를 넘게 이른가(새 부 문서가 없다)."""
    days = [_parse_date(entry.air_date) for entry in entries]
    known = [day for day in days if day is not None]
    if start is None or not known:
        return False
    return all((start - day).days > EARLY_PREMIERE_DAYS for day in known)


def wiki_starts_early(entries: Sequence[AxisEntry], start: date | None) -> bool:
    """위키 축 1화(가장 앞 번호)의 방영일이 등록 최초 시작일보다 허용 오차를 넘게 이른가(방향 있는 신호)."""
    if start is None or not entries:
        return False
    first = min(entries, key=lambda entry: entry.ordinal)
    aired = _parse_date(first.air_date)
    return aired is not None and (start - aired).days > AIR_DATE_TOLERANCE_DAYS


def tail_candidates(result: AxisResult) -> dict[int, list[AxisEntry]]:
    """꼬리의 위키 문서 — 종전 위키 축의 통산 번호 그대로(그 번호가 곧 등록 열거 번호다)."""
    return {entry.ordinal: [entry] for entry in result.entries}


def enumerated_candidates(
    pages: Sequence[DiscoveredPage],
    aired: Sequence[AiredEpisode],
    *,
    start: date,
    stored: Sequence[AxisEntry] = (),
) -> tuple[dict[int, list[AxisEntry]], list[Unattached]]:
    """열거 축의 위키 문서 — 등록 창 안의 문서를 등록 시즌마다 맞는 위키 시즌의 시즌 안 번호로 회차에 둔다.

    `pages`의 `raw_number`는 위키 시즌 안 번호다(`FandomAdapter.discover_infobox_template_pages`). 창은 등록
    최초 시작일 −허용 오차부터다 — 그보다 이른 문서는 앞 부다.

    등록 시즌마다 위키 시즌을 등록 순서대로 하나씩 고른다(`_choose_groups`).

      - 지난 잡이 붙인 문서(`stored`의 문서 행)가 있으면 그 문서들이 가장 많이 사는 위키 시즌을 고른다. 붙인
        문서 자체는 위키 시즌·번호·창과 상관없이 저장된 그 회차의 후보로 둔다 — 붙인 문서를 위키 편집 하나로
        떼지 않는다(날짜 대조는 `place`가 다시 본다).
      - 앞 등록 시즌이 고른 위키 시즌에 그 등록 시즌 방영분보다 큰 번호의 창 안 문서가 있으면, 위키가 다음
        쿨을 같은 시즌에서 이어 센다는 뜻이다 — 다음 등록 시즌도 그 위키 시즌에 앞 방영분만큼 밀어
        대응시키고 다른 위키 시즌을 점수로 고르지 않는다(날짜만 맞는 남의 시즌을 집지 않게).
      - 그 밖에는 그 위키 시즌의 (시즌 안 번호, 방영일)이 그 등록 시즌 회차와 가장 많이 맞는 것을 고른다(동률·
        0건이면 고르지 않는다).

    고르지 못한 위키 시즌의 문서, 방영일이 없어 창을 가를 수 없는 문서, 창보다 이른데 창 안 위키 시즌과 같은
    시즌이고 창 안에 없는 번호의 문서(선행 상영 등 — 앞 부가 아니라 이 작품 회차일 수 있다)는 붙이지 않는다
    (사유를 남긴다).
    """
    by_season: dict[int, list[AiredEpisode]] = {}
    for episode in aired:
        by_season.setdefault(episode.season, []).append(episode)
    attached = {entry.title: entry for entry in stored if not is_docless(entry) and entry.title}
    groups: dict[int | None, dict[int, list[DiscoveredPage]]] = {}
    candidates: dict[int, list[AxisEntry]] = {}
    sticky_votes: dict[int, dict[tuple[int | None, int], int]] = {}
    for page in pages:
        number = _positive_int(page.raw_number)
        earlier = attached.get(page.title)
        if earlier is not None:
            if 0 < earlier.ordinal <= len(aired):
                candidates.setdefault(earlier.ordinal, []).append(_page_entry(page, earlier.ordinal))
            if earlier.season is not None:
                # 밀기는 위키 번호 − 저장된 시즌 안 번호다(다음 쿨을 이어 세는 위키면 0이 아니다).
                shift = number - earlier.in_season_no if number and earlier.in_season_no else 0
                votes = sticky_votes.setdefault(earlier.season, {})
                votes[(page.season, shift)] = votes.get((page.season, shift), 0) + 1
            continue
        if number is None or not _in_window(page, start):
            continue
        groups.setdefault(page.season, {}).setdefault(number, []).append(page)
    chosen = _choose_groups(by_season, groups, sticky_votes)
    unattached = _map_groups(groups, chosen, by_season, aired, candidates)
    unattached.extend(_stray_pages(pages, attached, groups, chosen, by_season, start=start))
    return candidates, unattached


def _choose_groups(
    by_season: dict[int, list[AiredEpisode]],
    groups: dict[int | None, dict[int, list[DiscoveredPage]]],
    sticky_votes: dict[int, dict[tuple[int | None, int], int]],
) -> dict[int, tuple[int | None, int]]:
    """등록 시즌 → (위키 시즌, 밀기) — 고르는 규칙은 `enumerated_candidates` 문면."""
    chosen: dict[int, tuple[int | None, int]] = {}
    for season, votes in sticky_votes.items():
        if season in by_season:  # 등록에서 빠지거나 다시 라벨링된 시즌의 붙은 문서는 고르는 근거가 아니다
            chosen[season] = sorted(votes.items(), key=lambda item: (-item[1], str(item[0])))[0][0]
    order = list(by_season)
    for index, season in enumerate(order):
        if season in chosen:
            continue
        previous = order[index - 1] if index else None
        episodes = by_season[season]
        taken = {group for group, _shift in chosen.values()}
        scores = {
            group: _date_matches(numbers, episodes, 0)
            for group, numbers in groups.items()
            if group not in taken
        }
        best = max(scores.values(), default=0)
        if previous is not None and previous in chosen:
            group, shift = chosen[previous]
            reach = shift + len(by_season[previous])
            continued = _date_matches(groups.get(group, {}), episodes, reach)
            if continued > 0 and continued >= best:
                chosen[season] = (group, reach)
                continue
        if any(earlier in chosen for earlier in order[:index]):
            # 앞 등록 시즌이 이미 위키 시즌을 골랐다 — 그 위키 시즌을 이어 세지 않는 다음 쿨을 날짜 점수만으로
            # 다른 위키 시즌에 대응시키지 않는다(위키가 다음 쿨 문서를 아직 안 만들었을 때 같은 주에 방영한
            # 다른 작품의 시즌이 점수로 뽑힌다). 그 쿨은 문서 없는 행(자막)으로 간다.
            continue
        winners = [group for group, score in scores.items() if score == best]
        if best > 0 and len(winners) == 1:
            chosen[season] = (winners[0], 0)
    return chosen


def _date_matches(
    numbers: dict[int, list[DiscoveredPage]], episodes: Sequence[AiredEpisode], shift: int
) -> int:
    """위키 시즌의 (밀린) 번호 중 그 등록 시즌 회차와 방영일까지 맞는 번호 수."""
    return sum(
        1
        for number, found in numbers.items()
        if shift < number <= shift + len(episodes)
        and any(
            _attach_problem(page.air_date, episodes[number - shift - 1].air_date, strict=True) is None
            for page in found
        )
    )


def _map_groups(
    groups: dict[int | None, dict[int, list[DiscoveredPage]]],
    chosen: dict[int, tuple[int | None, int]],
    by_season: dict[int, list[AiredEpisode]],
    aired: Sequence[AiredEpisode],
    candidates: dict[int, list[AxisEntry]],
) -> list[Unattached]:
    """창 안 문서를 고른 위키 시즌의 (밀린) 시즌 안 번호로 열거 회차 후보에 둔다 — 못 둔 문서를 돌려준다."""
    unattached: list[Unattached] = []
    last_season = list(by_season)[-1] if by_season else None
    for group, numbers in groups.items():
        spans = sorted((shift, season) for season, (picked, shift) in chosen.items() if picked == group)
        for number, found in sorted(numbers.items()):
            if not spans:
                unattached.extend(Unattached(p.title, None, UNATTACHED_OTHER_SEASON) for p in found)
                continue
            ordinal = _undated_target(group, number, chosen, by_season)
            if ordinal is None:
                # 대응시킨 등록 시즌들보다 긴 위키 시즌의 번호 — 마지막 등록 시즌까지 대응시켰으면 방영분 밖,
                # 아니면 두 원천이 다르게 센다.
                reaches_last = spans[-1][1] == last_season
                reason = _beyond_reason(found[0].air_date, aired) if reaches_last else UNATTACHED_AHEAD
                unattached.extend(Unattached(p.title, None, reason) for p in found)
                continue
            candidates.setdefault(ordinal, []).extend(_page_entry(p, ordinal) for p in found)
    return unattached


def _stray_pages(
    pages: Sequence[DiscoveredPage],
    attached: dict[str, AxisEntry],
    groups: dict[int | None, dict[int, list[DiscoveredPage]]],
    chosen: dict[int, tuple[int | None, int]],
    by_season: dict[int, list[AiredEpisode]],
    *,
    start: date,
) -> list[Unattached]:
    """창 판정에서 빠진 문서 중 이 작품 회차일 수 있는 것 — 방영일 없는 문서·창 안 시즌의 이른 문서."""
    unattached: list[Unattached] = []
    in_window = window_seasons(pages, start=start)
    window_numbers = {(group, number) for group, numbers in groups.items() for number in numbers}
    for page in pages:
        number = _positive_int(page.raw_number)
        if number is None or page.title in attached:
            continue  # 이미 붙은 문서는 후보로 들었다
        target = _undated_target(page.season, number, chosen, by_season)
        if _parse_date(page.air_date) is None:
            if target is not None:
                unattached.append(Unattached(page.title, target, UNATTACHED_UNDATED))
            continue
        early = (
            not _in_window(page, start)
            and page.season in in_window
            and target is not None
            and _days_before(page.air_date, start) <= EARLY_PREMIERE_DAYS
        )
        if early and (page.season, number) not in window_numbers:
            unattached.append(Unattached(page.title, target, UNATTACHED_EARLY))
    return unattached


def _days_before(raw: str | None, start: date) -> int:
    aired = _parse_date(raw)
    return (start - aired).days if aired is not None else 0


def _undated_target(
    group: int | None,
    number: int,
    chosen: dict[int, tuple[int | None, int]],
    by_season: dict[int, list[AiredEpisode]],
) -> int | None:
    """위키 시즌·시즌 안 번호가 대응하는 등록 열거 번호(대응이 없으면 None)."""
    for season, (picked, shift) in chosen.items():
        if season in by_season and picked == group and shift < number <= shift + len(by_season[season]):
            return by_season[season][number - shift - 1].ordinal
    return None


def window_seasons(pages: Sequence[DiscoveredPage], *, start: date) -> set[int | None]:
    """등록 창 안(방영일 있는 회차 문서)의 위키 시즌 — 처음 온보딩은 이게 하나일 때만 열거 축으로 간다."""
    return {page.season for page in pages if _positive_int(page.raw_number) and _in_window(page, start)}


def place(
    rule: str,
    aired: Sequence[AiredEpisode],
    candidates: dict[int, list[AxisEntry]],
    *,
    strict_dates: bool,
    allow_docless: bool,
    stored: Sequence[AxisEntry] = (),
    unattached: Sequence[Unattached] = (),
    excluded: Sequence = (),
) -> AiringAxis:
    """등록 열거 회차마다 좌표를 열거에서 매기고 위키 문서를 붙인다(붙을 문서가 없으면 문서 없는 행·끊음).

    `strict_dates`면 AniList가 방영일을 모르는 회차에 문서를 붙이지 않는다(열거 축 — 위키 번호를 다시 매기는
    경로라 날짜 대조 없이는 번호를 믿지 않는다). 아니면 그런 회차는 위키 번호와 위키 방영일만으로 붙인다
    (꼬리 — 위키 번호가 종전 축 그대로다). 지난 잡이 붙인 문서(같은 번호·같은 문서명)는 이번에 날짜가
    어긋나도 붙인 채 둔다 — 게시된 회차의 근거를 위키 날짜 수정 하나로 바꾸지 않는다(상세에 남는다).
    """
    stored_by = {entry.ordinal: entry for entry in stored}
    bounds = _known_bounds(aired)
    shifted: list[int] = []
    notes: list[Unattached] = list(unattached)
    drifted: list[str] = []
    entries: list[AxisEntry] = []
    docless: list[int] = []
    for ordinal, found in sorted(candidates.items()):
        if ordinal > len(aired):
            notes.extend(Unattached(c.title, None, _beyond_reason(c.air_date, aired)) for c in found)
    cut = False
    for episode in aired:
        found = candidates.get(episode.ordinal, [])
        page: AxisEntry | None = None
        earlier = stored_by.get(episode.ordinal)
        if len(found) > 1 and earlier is not None and not is_docless(earlier):
            # 같은 번호의 새 문서가 생겨도 지난 잡이 붙인 문서는 그 회차에 남는다(새 문서는 상세에만).
            kept = [c for c in found if c.title == earlier.title]
            if kept:
                notes.extend(
                    Unattached(c.title, episode.ordinal, UNATTACHED_DUPLICATE) for c in found if c not in kept
                )
                found = kept[:1]
        if len(found) > 1:
            notes.extend(Unattached(c.title, episode.ordinal, UNATTACHED_DUPLICATE) for c in found)
        elif found:
            problem = _attach_problem(
                found[0].air_date, episode.air_date, strict=strict_dates, bounds=bounds[episode.ordinal - 1]
            )
            earlier = stored_by.get(episode.ordinal)
            if problem is None:
                page = found[0]
            elif earlier is not None and not is_docless(earlier) and earlier.title == found[0].title:
                page = found[0]
                drifted.append(found[0].title)
                if found[0].air_date == earlier.air_date and problem == UNATTACHED_DATE_MISMATCH:
                    # 위키 방영일은 그대로인데 이번 열거의 그 번호와 어긋난다 — 등록·AniList 쪽에서 회차가
                    # 옮겨졌다.
                    shifted.append(episode.ordinal)
            else:
                notes.append(Unattached(found[0].title, episode.ordinal, problem))
        if cut:
            if page is not None:
                notes.append(Unattached(page.title, episode.ordinal, UNATTACHED_CUT))
            continue
        if page is not None:
            entries.append(_placed(page, episode, rule))
            continue
        earlier = stored_by.get(episode.ordinal)
        if allow_docless or (earlier is not None and is_docless(earlier) and _same_position(earlier, aired)):
            entries.append(docless_entry(episode, rule))
            docless.append(episode.ordinal)
        else:
            cut = True
    if shifted:
        return blocked(
            REASON_STORED_MOVED,
            f"저장된 회차 문서가 이번 열거의 같은 번호와 방영일이 어긋난다(등록·일정 이동): {shifted[:10]}",
            rule=rule,
        )
    result = AxisResult(
        entries=tuple(entries),
        excluded=tuple(excluded),
        gaps=detect_gaps([entry.ordinal for entry in entries]),
        ordinals_by_season=_by_season(entries),
    )
    assigned = tuple(
        DiscoveredPage(
            title=entry.title,
            raw_number=str(entry.ordinal),
            season=entry.season,
            revision=entry.provenance.revision,
            air_date=entry.air_date,
        )
        for entry in entries
        if not is_docless(entry)
    )
    attached = len(assigned)
    return AiringAxis(
        STATUS_APPLIED,
        rule=rule,
        reason="" if allow_docless else REASON_SUBTITLE_OFF,
        detail=(
            f"등록 열거 {len(aired)}화 중 {len(entries)}화(위키 문서 {attached}화·문서 없음 {len(docless)}화)"
        ),
        result=result,
        assigned=assigned,
        docless=tuple(docless),
        unattached=tuple(notes),
        drifted=tuple(drifted),
        aired=tuple(aired),
    )


def frozen_tail(
    result: AxisResult, stored: Sequence[AxisEntry], *, reason: str, detail: str
) -> AiringAxis:
    """꼬리 표지 작품인데 AniList 방영분을 모른다 — 저장된 좌표를 그대로 쓰고 새 회차는 붙이지 않는다.

    저장된 문서 행은 같은 문서명의 위키 행으로 갱신하고(리비전 반영), 저장된 문서 없는 행에는 방영일이 그 행의
    방영일(지난 잡의 AniList 일정)과 맞는 위키 문서만 붙인다. 저장에 없는 위키 회차는 좌표를 매길 근거가 없어
    붙이지 않는다(사유를 남긴다).
    """
    wiki = {entry.ordinal: entry for entry in result.entries}
    rows: list[AxisEntry] = []
    notes: list[Unattached] = []
    for known in sorted(stored, key=lambda entry: entry.ordinal):
        page = wiki.get(known.ordinal)
        if page is None:
            rows.append(known)
            continue
        problem = _attach_problem(page.air_date, known.air_date, strict=True)
        same_page = not is_docless(known) and page.title == known.title
        if same_page or (is_docless(known) and problem is None):
            rows.append(_restamped(page, known))
        else:
            rows.append(known)
            notes.append(Unattached(page.title, known.ordinal, problem or UNATTACHED_DATE_MISMATCH))
    stored_ordinals = {entry.ordinal for entry in stored}
    notes.extend(
        Unattached(entry.title, entry.ordinal, UNATTACHED_UNKNOWN_EPISODE)
        for entry in result.entries
        if entry.ordinal not in stored_ordinals
    )
    entries = tuple(rows)
    return AiringAxis(
        STATUS_SKIPPED,
        rule=AXIS_RULE_AIRING,
        reason=reason,
        detail=f"저장된 축 {len(entries)}화를 그대로 쓴다 — {detail}",
        result=AxisResult(
            entries=entries,
            excluded=result.excluded,
            gaps=detect_gaps([entry.ordinal for entry in entries]),
            ordinals_by_season=_by_season(entries),
        ),
        docless=tuple(entry.ordinal for entry in entries if is_docless(entry)),
        unattached=tuple(notes),
        frozen=True,
    )


def stored_enumerated_axis(stored: Sequence[AxisEntry], *, reason: str, detail: str) -> AiringAxis:
    """열거 표지 작품인데 이번 잡이 열거를 못 했다(AniList 방영분 모름 등) — 저장된 축을 그대로 쓴다.

    좌표는 지난 잡이 세운 그대로라 바뀌는 것이 없고, 새 방영분만 이번 잡에 붙지 않는다. 문서 행은 저장된
    문서명 그대로 전송에 지정한다(다시 매긴 번호 자리에서 위키 번호의 문서를 집지 않게).
    """
    entries = tuple(sorted(stored, key=lambda entry: entry.ordinal))
    assigned = tuple(
        DiscoveredPage(
            title=entry.title,
            raw_number=str(entry.ordinal),
            season=entry.season,
            revision=entry.provenance.revision,
            air_date=entry.air_date,
        )
        for entry in entries
        if not is_docless(entry)
    )
    return AiringAxis(
        STATUS_SKIPPED,
        rule=AXIS_RULE_ENUMERATED,
        reason=reason,
        detail=f"저장된 축 {len(entries)}화를 그대로 쓴다 — {detail}",
        result=_result(entries),
        assigned=assigned,
        docless=tuple(entry.ordinal for entry in entries if is_docless(entry)),
        frozen=True,
    )


def duplicate_coordinates(entries: Sequence[AxisEntry]) -> list[tuple[int, int]]:
    """한 축 안에서 두 회차 이상이 같은 (시즌, 시즌 안 번호)를 가진 좌표 — 있으면 축을 세우지 않는다."""
    seen: dict[tuple[int, int], int] = {}
    for entry in entries:
        if entry.season is not None and entry.in_season_no is not None:
            key = (entry.season, entry.in_season_no)
            seen[key] = seen.get(key, 0) + 1
    return sorted(key for key, count in seen.items() if count > 1)


def docless_entry(episode: AiredEpisode, rule: str) -> AxisEntry:
    """문서 없는 축 행 — 제목은 비우고(위키 문서명이 없다) 방영일은 AniList 일정에서."""
    return AxisEntry(
        ordinal=episode.ordinal,
        season=episode.season,
        in_season_no=episode.in_season_no,
        title="",
        provenance=Provenance(source=DOCLESS_SOURCE, revision=DOCLESS_REVISION),
        air_date=episode.air_date,
        season_source=SEASON_SOURCE_ANILIST,
        axis_rule=rule,
    )


def moved_rows(stored: Sequence[AxisEntry], entries: Sequence[AxisEntry]) -> list[int]:
    """저장된 행 중 이번 축에서 (시즌, 시즌 안 번호)가 바뀐 번호 — 게시 좌표를 다시 매기는 축은 안 세운다."""
    built = {entry.ordinal: (entry.season, entry.in_season_no) for entry in entries}
    return sorted(
        entry.ordinal
        for entry in stored
        if entry.ordinal in built
        and entry.season is not None
        and built[entry.ordinal] != (entry.season, entry.in_season_no)
    )


def _result(entries: tuple[AxisEntry, ...]) -> AxisResult:
    return AxisResult(
        entries=entries,
        gaps=detect_gaps([entry.ordinal for entry in entries]),
        ordinals_by_season=_by_season(entries),
    )


def _by_season(entries: Sequence[AxisEntry]) -> dict[int, tuple[int, ...]]:
    by_season: dict[int, list[int]] = {}
    for entry in entries:
        if entry.season is not None:
            by_season.setdefault(entry.season, []).append(entry.ordinal)
    return {season: tuple(sorted(ordinals)) for season, ordinals in sorted(by_season.items())}


def _same_position(entry: AxisEntry, aired: Sequence[AiredEpisode]) -> bool:
    """저장 행의 좌표가 열거의 같은 번호 좌표와 같은가(방영분 밖이면 거짓)."""
    if not 0 < entry.ordinal <= len(aired):
        return False
    position = aired[entry.ordinal - 1]
    return (entry.season, entry.in_season_no) == (position.season, position.in_season_no)


def _placed(page: AxisEntry, episode: AiredEpisode, rule: str) -> AxisEntry:
    return replace(
        page,
        ordinal=episode.ordinal,
        season=episode.season,
        in_season_no=episode.in_season_no,
        season_source=SEASON_SOURCE_ANILIST,
        axis_rule=rule,
    )


def _restamped(page: AxisEntry, known: AxisEntry) -> AxisEntry:
    """저장된 좌표·출처·표지를 그대로 단 위키 행(축 고정 잡)."""
    return replace(
        page,
        season=known.season,
        in_season_no=known.in_season_no,
        season_source=known.season_source,
        axis_rule=known.axis_rule or AXIS_RULE_AIRING,
    )


def _page_entry(page: DiscoveredPage, ordinal: int) -> AxisEntry:
    """열거 축 후보 — 좌표는 붙일 때 열거에서 매긴다."""
    return AxisEntry(
        ordinal=ordinal,
        season=None,
        in_season_no=None,
        title=page.title,
        provenance=Provenance(source=AXIS_AUTHORITY, revision=page.revision),
        air_date=page.air_date,
        episode_title=page.episode_title,
    )


def _attach_problem(
    wiki: str | None,
    anilist: str | None,
    *,
    strict: bool,
    bounds: tuple[date | None, date | None] = (None, None),
) -> str | None:
    """위키 문서를 그 회차에 붙일 수 없는 사유(붙일 수 있으면 None).

    AniList가 그 회차 방영일을 모르면(일정이 없는 앞 회차 등) 엄격하면 붙이지 않고, 아니면 위키 방영일이
    앞뒤로 알려진 AniList 방영일 사이(허용 오차 포함)에 들 때 붙인다 — 회차 순서와 어긋나는 날짜만 걸러진다.
    """
    wiki_date = _parse_date(wiki)
    if wiki_date is None:
        return UNATTACHED_UNDATED
    anilist_date = _parse_date(anilist)
    if anilist_date is None:
        if strict:
            return UNATTACHED_NO_ANILIST_DATE
        earliest, latest = bounds
        if earliest is not None and (earliest - wiki_date).days > AIR_DATE_TOLERANCE_DAYS:
            return UNATTACHED_DATE_MISMATCH
        if latest is not None and (wiki_date - latest).days > AIR_DATE_TOLERANCE_DAYS:
            return UNATTACHED_DATE_MISMATCH
        return None
    if abs((wiki_date - anilist_date).days) > AIR_DATE_TOLERANCE_DAYS:
        return UNATTACHED_DATE_MISMATCH
    return None


def _beyond_reason(wiki: str | None, aired: Sequence[AiredEpisode]) -> str:
    """등록 열거보다 뒤 번호인 문서 — 방영일이 없거나 마지막 방영일보다 뒤면 방영분 밖, 이미 지났으면 앞섬."""
    wiki_date = _parse_date(wiki)
    last_known = _last_known_date(aired)
    if wiki_date is None or last_known is None or wiki_date > last_known:
        return UNATTACHED_BEYOND
    return UNATTACHED_AHEAD


def _known_bounds(aired: Sequence[AiredEpisode]) -> list[tuple[date | None, date | None]]:
    """회차마다 그 앞·뒤로 가장 가까운 AniList 방영일(없으면 None) — 방영일 모르는 회차의 날짜 범위."""
    days = [_parse_date(episode.air_date) for episode in aired]
    before: list[date | None] = []
    latest: date | None = None
    for day in days:
        before.append(latest)
        latest = day if day is not None else latest
    after: list[date | None] = [None] * len(days)
    upcoming: date | None = None
    for index in range(len(days) - 1, -1, -1):
        after[index] = upcoming
        upcoming = days[index] if days[index] is not None else upcoming
    return list(zip(before, after, strict=True))


def _last_known_date(aired: Sequence[AiredEpisode]) -> date | None:
    known = [day for day in (_parse_date(episode.air_date) for episode in aired) if day is not None]
    return max(known) if known else None


def _in_window(page: DiscoveredPage, start: date) -> bool:
    aired = _parse_date(page.air_date)
    return aired is not None and (aired - start).days >= -AIR_DATE_TOLERANCE_DAYS


def _positive_int(raw: str | None) -> int | None:
    text = (raw or "").strip()
    return int(text) if text.isdigit() and int(text) > 0 else None


def _parse_date(raw: str | None) -> date | None:
    if not raw:
        return None
    try:
        return date.fromisoformat(str(raw)[:10])
    except ValueError:
        return None
