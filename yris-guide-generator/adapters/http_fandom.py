"""Fandom(MediaWiki) 실 트랜스포트 — 회차 발견·줄거리·프로파일·필러 2채널의 논리 질의 구현.

`FandomAdapter`가 던지는 kind 6종을 MediaWiki action API 호출로 옮기고, 응답을 어댑터가 기대하는
형태로 정규화한다. **크롤링 금지** — `api.php`만 쓴다.

정규화가 이 층에 있는 이유: 어댑터는 "회차 페이지 목록"이라는 도메인 개념을 다루고, MediaWiki는
카테고리 멤버·리다이렉트·위키텍스트를 다룬다. 그 간극을 어댑터에 넣으면 픽스처 트랜스포트로 검증한
어댑터 로직이 실 배선에서 다른 코드를 타게 된다(픽스처가 지키는 계약이 얇아진다).

소싱 축(실측 확정): 방영일·시즌·회차 원제는 **렌더된 `pageprops.infoboxes` JSON**이 1순위,
위키텍스트 인포박스 파라미터가 2순위다. 위키텍스트만 읽던 구조가 실패한 이유는 문면 부재가 아니라
소스 실상이다 — 원피스 회차 틀은 `{{Episode Box}}`이고 그 틀엔 `Airdate`·`Season` 파라미터가
**아예 없다**(실측: 위키텍스트 파라미터 22종에 두 이름 모두 부재). 두 값은 틀이 렌더 시점에 만들어
`pageprops.infoboxes`에만 존재한다. 회차 원제(`Translation`)도 렌더 쪽이 정규 위치다.

한계(실측 기반 — 스펙 공백이 아니라 소스 실상):
  - **시즌**: `season` pageprop을 직접 설정한 위키는 드물다. 없으면 렌더 인포박스의 시즌 행을 읽고,
    그것도 없으면 None을 그대로 올려 축 정규화의 보간·온보딩 폴백이 받는다(추정해서 채우지 않는다 —
    오시즌은 게이팅 사고 방향이다). **위키텍스트는 시즌 소싱에서 계속 배제**한다(어댑터 문면).
  - **방영일**: 라벨·파라미터 이름이 위키마다 다르고, 한 문서에 방영일 행이 여럿이다(일본 방영·리마스터·
    영어 더빙·4Kids). 알려진 별칭을 **우선순위 순서로 정확 일치**로만 읽는다 — 부분 일치는 "English
    Air Date"를 일본 방영일로 집어 온다. 못 찾으면 None(TMDB 매핑이 제목 매칭으로 내려간다 — ⓔ 2순위).
"""

from __future__ import annotations

import html
import json
import re
from collections.abc import Callable, Mapping  # 런타임 사용(렌더 인포박스 노드 형태 검사) — 타입 전용 아님
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from pipeline.collect.axis import SPECIAL_NUMBER_SUFFIX
from pipeline.collect.profile import PLOT_HEADING_HINTS

from adapters.base import ApiResponse
from adapters.episode_numbering import resolve_absolute_numbers
from adapters.text import strip_invisible

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence

    from adapters.http import HttpSession

SOURCE_ID = "fandom"

# 회차 카테고리 후보(위키별 명명 변형). 첫 번째로 결과가 나오는 것을 채택한다.
EPISODE_CATEGORIES: tuple[str, ...] = ("Category:Episodes", "Category:Anime Episodes")

# 위 이름이 전부 비었을 때만 쓰는 2순위 — 이름이 「episodes」로 끝나는 카테고리. 게임·원작이 주인인 위키는
# 회차 카테고리에 작품명을 붙인다(실측 사이버펑크 위키 「Category:Cyberpunk Edgerunners episodes」 —
# 고정 이름 둘이 비어 축이 0행이었다). 구성원이 있는 카테고리만 본다(`acmin`).
_NAMED_EPISODE_CATEGORY = re.compile(r"\bepisodes\s*$", re.IGNORECASE)

# 필러類 카테고리 루트 후보(어댑터 재귀 순회의 시작점 — 이름 변형 대응).
FILLER_CATEGORY_ROOTS: tuple[str, ...] = (
    "Category:Filler",
    "Category:Filler Episodes",
    "Category:Anime Only",
    "Category:Anime Exclusive",
    "Category:Anime-only episodes",
)

# 인포박스 방영일 키 별칭(라벨·파라미터명 정규화값). **순서가 우선순위**이고 비교는 정확 일치다.
# 6위키 실측(원피스·귀멸·주술회전·봇치·프리렌·진격): 일본 방영일의 이름이 전부 다르다 —
# `Airdate`(원피스) · `Original Air Date`/`air_date`(귀멸) · `JP Air Date`/`jp air date`(주술회전) ·
# `Japan air date`/`jp_airdate`(봇치) · `Air Date`/`air_date`(프리렌) · `Japanese release date`/
# `Release date (JA)`(진격). 같은 문서에 영어권 방영일이 **같은 라벨로** 공존하므로(원피스는 라벨
# `Airdate`가 3개 — 일본·4Kids·Funimation) 일본 방영일을 명시하는 이름을 앞에 둔다.
_AIR_DATE_KEYS: tuple[str, ...] = (
    "jp air date",
    "jp airdate",
    "japan air date",
    "japanese air date",
    "japanese release date",
    "release date (ja)",
    "japanese airdate",
    "japan airdate",
    "japan air date",
    "japair",
    "jap air",
    "jp release date",
    "original air date",
    "original airdate",
    "airdate",
    "air date",
    "japanese",
    "japan",
    "release date",
    "first aired",
    "aired",
    "broadcast date",
    "broadcast",
)

# 시즌 키 별칭(라벨·파라미터명 정규화값). 실측: `Season`(원피스·프리렌) · `season number`(주술회전).
# ⚠️ 원피스는 라벨 `Season`이 2개다(일본 시즌 + Funimation `funiSeason`) — **source 우선 조회**가
#    이 충돌을 가른다(`funiseason`은 별칭에 없다). 위키텍스트는 시즌 소싱에서 계속 배제한다.
_SEASON_KEYS: tuple[str, ...] = ("season", "season number")
_WORDED_SEASON = re.compile(r"^season\s*(\d+)$", re.IGNORECASE)

# 회차 원제 키 별칭(렌더 title 노드가 1순위, 그 다음이 이 별칭들). 실측: 원피스 `Translation`(일본
# 원제의 영어 번역 — TMDB 회차 원제와 같은 축) · 귀멸 `title`.
_EPISODE_TITLE_KEYS: tuple[str, ...] = (
    "translation",
    "title",
    "ep title",  # 체인소맨
    "episode title",
    "name of episode",  # 하이큐
    "episode name",
    "english title",
    "eng title",
    "en title",
    "name",  # 코노스바
)

# 원작 대응 파라미터(공백·리터럴 Filler = 필러 후보 — 채널 ②). `chapter`는 원피스 틀 파라미터명(단수).
_ADAPTED_KEYS: tuple[str, ...] = ("chapters", "chapter", "manga chapters", "adapted from", "arc")
# 리터럴 필러 표기 장식(링크 마크업·따옴표) — 정규화 후 단어 "filler" 정확 일치만 필러 신호로 센다.
_FILLER_DECOR = re.compile(r"[\[\]'\"]")


def _is_filler_value(value: str) -> bool:
    """원작 대응 값 1개가 필러 신호인가 — 공백 또는 리터럴 "Filler" 표기(대소문자·장식 무시).

    "Filler Arc"·"[[Film Z]] Prologue" 같은 파생·연동 표기는 세지 않는다(정확 일치만) — 과확정은
    정규 회차를 필러로 오분류하는 방향이라, 애매한 표기는 카테고리 채널과의 불일치 큐가 받는다.
    """
    text = value.strip()
    if not text:
        return True
    return _FILLER_DECOR.sub("", text).strip().lower() == "filler"

# 회차 번호 파싱 — 제목의 "Episode 12" / 인포박스 번호 파라미터.
_TITLE_NUMBER = re.compile(r"\bEpisode\s+(\d+(?:\.\d+)?)", re.IGNORECASE)
_INFOBOX_NUMBER_KEYS: tuple[str, ...] = (
    "number",
    "episode",
    "ep",
    "no",
    "episodenumber",  # 블리치 틀 파라미터
    "episode number",
    "ep number",
    "episode no",
    "ep no",
    "no.",
)
# 번호 값이 「Episode 1」처럼 단어로 시작하는 형태 — 렌더 인포박스가 위키텍스트의 맨 숫자를 이 꼴로 바꿔
# 싣는 위키가 있다(실측 사이버펑크 엣지러너: 원문 `episode = 1`, 렌더 source `episode` = 「Episode 1」 —
# 렌더가 위키텍스트를 가려 번호가 비고 축이 0행이었다). 맨 숫자·`#N`이 어디에도 없을 때만 읽는다.
_WORDED_NUMBER = re.compile(r"^(?:episode|ep\.?)\s*(\d+(?:\.\d+)?)", re.IGNORECASE)
# 번호 값이 「#12」처럼 기호로 시작하는 형태 — 기호 뒤 숫자가 번호다. 「Naruto #116」처럼 이름이 앞에
# 붙은 값은 읽지 않는다: 한 위키에 여러 작품이 섞인 경우(실측 나루토 — 나루토·질풍전·보루토가 같은
# 칸에 각자 번호를 쓴다) 세 축이 한 좌표를 다퉈 첫 발견 문서가 남의 회차를 차지한다.
_HASH_NUMBER = re.compile(r"^#\s*(\d+(?:\.\d+)?)")

# 자연어 날짜 파서(결정적 — 지원 형식 3종). 렌더 인포박스의 방영일은 전 위키 실측에서 영어 월 이름
# 표기다("October 20, 1999"). ISO는 위키텍스트 표기·기존 픽스처 형식이라 함께 받는다.
_ISO_DATE = re.compile(r"\b(\d{4})-(\d{2})-(\d{2})\b")
_MONTH_DAY_YEAR = re.compile(r"\b([A-Za-z]{3,9})\.?\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})\b")
_DAY_MONTH_YEAR = re.compile(r"\b(\d{1,2})(?:st|nd|rd|th)?\s+([A-Za-z]{3,9})\.?,?\s+(\d{4})\b")
# 연도가 앞에 오는 표기(실측 강철의 연금술사 `japan airdate = 2009 April 5`) — 앞 세 형식이 다 실패할 때만.
_YEAR_MONTH_DAY = re.compile(r"\b(\d{4}),?\s+([A-Za-z]{3,9})\.?\s+(\d{1,2})(?:st|nd|rd|th)?\b")
_MONTHS: dict[str, int] = {
    name: number
    for number, full in enumerate(
        (
            "january",
            "february",
            "march",
            "april",
            "may",
            "june",
            "july",
            "august",
            "september",
            "october",
            "november",
            "december",
        ),
        start=1,
    )
    for name in (full, full[:3])
}

# 방영일 값 안의 후보 구간 분리자(`<br>`은 개행으로 환산된 뒤 여기서 갈린다).
_DATE_SEGMENT = re.compile(r"[\n;]+")
# HTML 조각 정리 — 렌더 값은 HTML이다(`<a href=…>1</a>`·`<small><sub>(Early Screening)</sub></small>`).
_HTML_BREAK = re.compile(r"<br\s*/?>", re.IGNORECASE)
# 블록 닫힘도 줄 경계다 — 렌더 값이 방영일 여럿을 `<div>`로 나눠 담으면(실측 마슐·체인소맨) 태그만 지운
# 문자열은 「April 7, 2023May 26, 2023」처럼 붙어 첫 날짜가 안 읽힌다.
_HTML_BLOCK_END = re.compile(r"</(?:div|p|li|tr|dd|dt|h[1-6])>", re.IGNORECASE)
_HTML_TAG = re.compile(r"<[^>]+>")

# 회차 인포박스 틀 이름 탐지(하드코딩 `{{infobox` 확장). 6위키 실측 틀 이름:
# `Episode Box`(원피스) · `Episode`(귀멸) · `Episode Infobox`(주술회전·봇치·프리렌) · 진격은 문서 머리가
# `{{Disambiguation}}`이라 **첫 틀이 인포박스가 아니다**. 그래서 문서의 모든 틀을 후보로 보고
# **티어 우선 → 등장 순서**로 고른다(티어 = 이름이 담은 단서의 강도).
_TEMPLATE_OPEN = re.compile(r"\{\{\s*([^|{}\n]+)")


def _infobox_tier(name: str) -> int | None:
    """틀 이름 → 인포박스 확신 티어(작을수록 확실). 인포박스가 아니면 None."""
    if "infobox" in name:
        return 0
    if "episode box" in name:
        return 1
    if name == "episode":
        return 2
    if _EPISODE_WORD.search(name):
        # 이름 어딘가에 「episode」가 단어로 들어간 틀(실측 블리치 `Bleach Wiki:Episode Template`·하이큐
        # `Episode Header`) — 위 세 티어가 전부 없을 때만 고른다(약한 단서 = 마지막 순위).
        return 3
    return None


_EPISODE_WORD = re.compile(r"\bepisode\b")


# 위키텍스트 정리 — 링크·틀·태그·주석 제거(살균 입력 산출).
_COMMENT = re.compile(r"<!--.*?-->", re.DOTALL)
_REF = re.compile(r"<ref[^>]*>.*?</ref>|<ref[^>]*/>", re.DOTALL | re.IGNORECASE)
_TAG = re.compile(r"<[^>]+>")
_FILE_LINK = re.compile(r"\[\[(?:File|Image):[^\]]*\]\]", re.IGNORECASE)
_PIPED_LINK = re.compile(r"\[\[([^\]|]+)\|([^\]]+)\]\]")
_PLAIN_LINK = re.compile(r"\[\[([^\]]+)\]\]")
_BOLD_ITALIC = re.compile(r"'{2,5}")
_SECTION = re.compile(r"^==+\s*(.+?)\s*==+\s*$", re.MULTILINE)

# 줄거리 섹션 헤딩 후보의 기저(어휘 정본 = collect profile 모듈 — 학습 필터와 단일 정의).
# 위키마다 관례가 다르다 — 10개 위키 실측: Plot(귀멸·프리렌·봇치)·Plot Details(주술회전·Dr.Stone)·
# Summary(진격거·스파이패밀리·체인소맨)·Synopsis(나루토). 전역 목록 밖 변형(원피스 Short/Long
# Summary)은 작품 프로파일 학습분이 후보로 합류한다(`_plot` 파라미터 `headings`).
# 선택은 우선순위가 아니라 **최장 살균 본문**이다(`_plot_prose` — 티저와 전문의 구분은 이름이 아니라
# 길이가 가른다). `full synopsis`는 전문을 따로 둔 위키의 절 이름이다(실측 강철의 연금술사 — 「Synopsis」는
# 한 단락 도입, 「Full Synopsis」가 전문). 학습 필터 어휘(`PLOT_HEADING_HINTS`)는 이미 「synopsis」를 부분
# 일치로 잡으므로 여기(선택 후보)에만 더한다.
PLOT_HEADINGS: tuple[str, ...] = (*PLOT_HEADING_HINTS, "full synopsis")

# 배치 조회 상한(MediaWiki titles= 파라미터 — 익명 클라이언트 50개).
_TITLES_BATCH = 50

# list 연속 조회(continue)의 페이지 수 상한 — 폭주 가드(50 × 익명 500 = 25,000건: 실존 위키의 회차
# 카테고리보다 한참 위). 도달 = 명시 실패(`_paged_list` — 조용한 절단 금지).
_LIST_PAGE_CAP = 50


@dataclass
class FandomTransport:
    """`adapters.base.Transport` 구현 — Fandom 위키 1곳(`<wiki>.fandom.com`)에 붙는다.

    위키 호스트는 온보딩 설정 유래다(작품마다 다르다). 회차 페이지 위키텍스트는 여러 kind가 공유하므로
    **런 수명 캐시**를 둔다 — 같은 페이지를 발견·줄거리·필러 판정에서 각각 다시 받으면 호출 수가
    3배가 된다(원문은 캐시에도 살균 전 형태로 남지 않게 요청 단위로만 보관하고 저장하지 않는다 ⓐ).
    """

    session: HttpSession
    wiki_host: str
    _pages: dict[str, dict[str, Any]] = field(default_factory=dict, repr=False)
    _discovered: list[dict[str, Any]] | None = field(default=None, repr=False)
    _named_categories: list[str] | None = field(default=None, repr=False)
    # 수집이 고른 작품의 회차 엔트리((해소된 문서명, 번호) 짝) — None이면 좁히지 않았다(발견 결과 전부).
    _restricted: frozenset[tuple[str, str]] | None = field(default=None, repr=False)
    # 수집이 번호를 다시 매겨 정한 회차 엔트리 — 있으면 발견 결과 대신 이것만 본다(None이면 지정 없음).
    _assigned: list[dict[str, Any]] | None = field(default=None, repr=False)

    @property
    def api_url(self) -> str:
        return f"https://{self.wiki_host}/api.php"

    # ── Transport 계약 ─────────────────────────────────────────────
    def request(self, kind: str, params: Mapping[str, Any]) -> ApiResponse:
        handlers = {
            "episodes_category": self._episodes_category,
            "allpages": self._allpages,
            "plot": self._plot,
            "profile": self._profile,
            "filler_category": self._filler_category,
            "filler_infobox": self._filler_infobox,
            "music_catalog": self._music_catalog,
            "episode_songs": self._episode_songs,
            "restrict_episodes": self._restrict_episodes,
            "infobox_template_pages": self._infobox_template_pages,
            "assign_episodes": self._assign_episodes,
        }
        handler = handlers.get(kind)
        if handler is None:
            # 미지원 kind를 빈 성공으로 돌려주면 어댑터가 "데이터 없음"으로 읽는다(조용한 0 금지).
            return ApiResponse(status=501, body={"error": {"reason": "unsupported_kind"}})
        return handler(params)

    # ── 회차 발견 ──────────────────────────────────────────────────
    def _episodes_category(self, _params: Mapping[str, Any]) -> ApiResponse:
        for category in EPISODE_CATEGORIES:
            titles, failure = self._category_members(category)
            if failure is not None:
                return failure
            if titles:
                return ApiResponse(status=200, body={"pages": self._discovered_pages(titles)})
        return self._named_episode_categories()

    def _named_episode_categories(self) -> ApiResponse:
        """고정 이름 카테고리가 전부 비었을 때 — 이름이 「episodes」로 끝나는 카테고리 구성원의 합집합.

        고정 이름이 하나라도 결과를 내는 위키(운영 작품 전부)는 여기 오지 않는다 — 종전 발견 집합이 그대로다.
        여럿이면 합친다(시즌별 카테고리를 둔 위키). 다른 작품의 회차가 섞여 같은 번호를 다투면 수집의 작품
        선택이 가르고, 못 가르면 수집을 세운다(조용한 첫 발견 우선 금지 — `series_select`).
        """
        if self._named_categories is None:
            members, failure = self._paged_list(
                {
                    "action": "query",
                    "list": "allcategories",
                    "aclimit": "max",
                    "acmin": "1",
                    "format": "json",
                    "formatversion": "2",
                },
                "allcategories",
            )
            if failure is not None:
                return failure
            # 발견은 런에서 두 번 돈다(어댑터 축 경로 + `_discover` 캐시) — 카테고리 전수 열거는 한 번만.
            self._named_categories = sorted(
                f"Category:{name}"
                for name in (str(m.get("category", "")) for m in members)
                if _NAMED_EPISODE_CATEGORY.search(name) and f"Category:{name}" not in EPISODE_CATEGORIES
            )
        titles: list[str] = []
        for category in self._named_categories:
            found, failure = self._category_members(category)
            if failure is not None:
                return failure
            titles.extend(title for title in found if title not in titles)
        return ApiResponse(status=200, body={"pages": self._discovered_pages(titles) if titles else []})

    def _allpages(self, _params: Mapping[str, Any]) -> ApiResponse:
        """`allpages` 폴백 — 접두 `Episode`로 좁힌다(전 문서 열거는 위키를 통째로 긁는 짓이다)."""
        members, failure = self._paged_list(
            {
                "action": "query",
                "list": "allpages",
                "apprefix": "Episode",
                "aplimit": "max",
                "format": "json",
                "formatversion": "2",
            },
            "allpages",
        )
        if failure is not None:
            return failure
        titles = [str(p["title"]) for p in members]
        return ApiResponse(status=200, body={"pages": self._discovered_pages(titles)})

    def _category_members(self, category: str) -> tuple[list[str], ApiResponse | None]:
        members, failure = self._paged_list(
            {
                "action": "query",
                "list": "categorymembers",
                "cmtitle": category,
                "cmlimit": "max",
                "cmtype": "page",
                "format": "json",
                "formatversion": "2",
            },
            "categorymembers",
        )
        if failure is not None:
            return [], failure
        return [str(m["title"]) for m in members], None

    def _paged_list(
        self, params: dict[str, Any], list_key: str
    ) -> tuple[list[dict[str, Any]], ApiResponse | None]:
        """MediaWiki list 조회의 `continue` 관통 — 한 페이지 상한(익명 500) 너머를 전부 걷는다.

        원피스 실측: `Category:Episodes`가 **알파벳순 500건에서 절단**돼 회차 축이 0~1172 중 485행만
        남았다(결번 687 → 수집 연속성 차단 — 귀멸 44화는 상한 아래라 잠복). 서버가 돌려주는
        `continue` 토큰 전량을 다음 요청에 되싣는 것이 MediaWiki 계약이다. 페이지 수 상한은 폭주
        가드일 뿐이며, 도달 시 **명시 실패**로 끊는다(조용한 절단이 바로 이번 결함의 형태다).
        """
        collected: list[dict[str, Any]] = []
        cont: dict[str, Any] = {}
        for _ in range(_LIST_PAGE_CAP):
            response = self.session.get(self.api_url, params={**params, **cont})
            if response.status != 200:
                return [], response
            body = response.body
            collected.extend((body.get("query") or {}).get(list_key) or [])
            cont = {str(k): v for k, v in (body.get("continue") or {}).items()}
            if not cont:
                return collected, None
        return [], ApiResponse(
            status=508, body={"error": {"reason": "list_pagination_cap", "list": list_key}}
        )

    def _discovered_pages(self, titles: Sequence[str]) -> list[dict[str, Any]]:
        """발견 채널이 내보내는 엔트리 — **번호 축을 여기서 확정한다**(전 페이지 분포 기반).

        확정 자리가 여기여야 하는 이유는 소비 경로가 둘이기 때문이다. 어댑터의 회차 발견은
        `request("episodes_category")`·`request("allpages")`로 이 핸들러들을 직접 부르고, 줄거리·필러·
        회차곡 채널은 `_discover()` 캐시를 쓴다. 확정을 캐시 쪽에만 걸면 **축을 만드는 경로가 그 자리를
        지나지 않아** 시즌별로 세는 위키에서 제목 번호만 남는다 — 실측(진격의 거인 운영 발주)에서
        110페이지 중 109가 무번호로 빠지고 축이 1행이 됐다.

        `_pages_for`는 부분 집합 조회에도 쓰이므로 그 안에서 확정하지 않는다. 시즌별 축 판별은 작품
        전체의 (시즌, 번호) 분포를 봐야 갈리고, 부분 집합에서 판별하면 조회 범위마다 축이 달라진다.
        """
        return resolve_absolute_numbers(self._pages_for(titles))

    def _pages_for(self, titles: Sequence[str]) -> list[dict[str, Any]]:
        """제목 목록 → 어댑터 엔트리(번호·시즌·리비전·방영일·회차 원제·리다이렉트 여부)."""
        self._load_pages(titles)
        entries: list[dict[str, Any]] = []
        for title in titles:
            page = self._pages.get(title)
            if page is None:
                continue
            infobox = _infobox_fields(page)
            entries.append(
                {
                    "title": page.get("title", title),
                    # 두 축을 **분리해서** 싣는다 — 어느 쪽이 그 위키의 통산 축인지는 축 정규화가
                    # 작품 전체 분포를 보고 정한다(한 페이지만 봐서는 갈리지 않는다).
                    "raw_number": _title_number(title),
                    "raw_in_season_number": _infobox_number(infobox.merged()),
                    "season": _season(page, infobox),
                    "revision": str(page.get("revision", "r0")),
                    "is_redirect": bool(page.get("redirected")),
                    "air_date": _air_date(infobox),
                    # 회차 원제 — 페이지 제목과 별도 축(TMDB 매핑 2순위 키).
                    "episode_title": _episode_title(infobox, str(page.get("wikitext", ""))),
                    # 이 문서가 속한 작품(인포박스 series 칸) — 한 위키 여러 작품의 선택 재료.
                    "series": _series(infobox),
                }
            )
        return entries

    def _load_pages(self, titles: Sequence[str]) -> None:
        """위키텍스트·pageprops 배치 적재(캐시 미보유분만). 리다이렉트는 따라간다(단일 진입점)."""
        missing = [title for title in titles if title not in self._pages]
        for batch in _batched(missing, _TITLES_BATCH):
            response = self.session.get(
                self.api_url,
                params={
                    "action": "query",
                    "titles": "|".join(batch),
                    "prop": "revisions|pageprops",
                    "rvprop": "ids|content",
                    "rvslots": "main",
                    "redirects": "1",
                    "format": "json",
                    "formatversion": "2",
                },
            )
            if response.status != 200:
                continue  # 배치 실패는 그 배치만 미적재 — 앞 배치 결과를 버리지 않는다.
            query = response.body.get("query") or {}
            # redirects 맵: 요청 제목 → 실제 문서. 발견 패턴(제목명명+redirect) 판별의 근거다.
            redirected = {str(r["from"]): str(r["to"]) for r in query.get("redirects") or []}
            by_title = {str(p.get("title")): p for p in query.get("pages") or []}
            for requested in batch:
                resolved = redirected.get(requested, requested)
                page = by_title.get(resolved)
                if page is None:
                    continue
                self._pages[requested] = {
                    "title": resolved,
                    "wikitext": _revision_content(page),
                    "revision": _revision_id(page),
                    "pageprops": page.get("pageprops") or {},
                    "redirected": requested in redirected,
                }

    # ── 줄거리·프로파일 ────────────────────────────────────────────
    def _plot(self, params: Mapping[str, Any]) -> ApiResponse:
        """회차 ordinal의 줄거리 — 발견 결과에서 그 번호의 문서를 찾아 plot 섹션만 살균 추출한다."""
        ordinal = int(params["ordinal"])
        title = self._title_for_ordinal(ordinal)
        if title is None:
            # 문서 자체가 없다 = 빈 줄거리(어댑터 계약: 빈-plot은 prose="")와 구별되는 상황이지만
            # 축이 그 회차를 낸 이상 문서는 있어야 한다 — 조용한 0이 아니라 명시 실패로 올린다.
            return ApiResponse(status=404, body={"error": {"reason": "episode_page_not_found"}})
        self._load_pages([title])
        page = self._pages.get(title) or {}
        extra = tuple(str(h) for h in (params.get("headings") or ()))
        return ApiResponse(
            status=200,
            body={
                "prose": _plot_prose(page.get("wikitext", ""), extra_headings=extra),
                "revision": str(page.get("revision", "r0")),
            },
        )

    def _episode_songs(self, params: Mapping[str, Any]) -> ApiResponse:
        """회차 인포박스의 오프닝·엔딩 — **렌더된 문서**에서 읽는다.

        원문(wikitext)에는 곡 필드가 없다. 회차 문서의 인포박스 파라미터에서 `Ad`·`Ed`는 곡이 아니라
        작화감독·감독이고(실측: 원피스 1화 `Ad = {{久田和也}}`), 곡은 틀이 렌더 시점에 회차 번호로
        작품 음악 데이터를 조회해 채워 넣는다. 그래서 이 축만 렌더 결과를 본다.

        **작품 음악 표보다 나은 원천이다**: 회차별 정답이 직접 나와 범위 표기("1-47, 1000")를
        해석하고 회차 축에 전개하는 단계가 통째로 사라진다. 교체 경계도 틀이 이미 맞춰 준다
        (실측: 31화 엔딩 교체·48화 오프닝 교체가 그 회차부터 정확히 바뀐다).

        곡 필드가 없는 위키는 정상이다(귀멸 실측 — 인포박스에 그 칸 자체가 없다). 빈 산출로 올리고
        그 작품은 수기 등록 채널이 받는다 — 사람이 작품 음악 페이지와 절 이름을 찾아 등록해 두는
        선행 작업이 사라진다.

        **렌더 본문은 저장하지 않는다**: 곡명 두 개만 뽑고 버린다(원문 비저장 무저촉).
        """
        ordinal = int(params["ordinal"])
        title = self._title_for_ordinal(ordinal)
        if title is None:
            return ApiResponse(status=404, body={"error": {"reason": "episode_page_not_found"}})
        response = self.session.get(
            self.api_url,
            params={
                "action": "parse",
                "page": title,
                "prop": "text",
                # 인포박스는 도입부(0절)에 있다 — 전 문서를 렌더하면 본문까지 받아 온다.
                "section": "0",
                "disablelimitreport": "1",
                "disableeditsection": "1",
                "format": "json",
                "formatversion": "2",
            },
        )
        if response.status != 200:
            return ApiResponse(status=response.status, body={"error": {"reason": "render_failed"}})
        body = response.body or {}
        html = ((body.get("parse") or {}).get("text") or "")
        if isinstance(html, dict):  # formatversion=1 형태 수용(`{"*": ...}`).
            html = html.get("*", "")
        return ApiResponse(
            status=200,
            body={"songs": _infobox_songs(str(html)), "revision": self._revision_of(title)},
        )

    def _revision_of(self, title: str) -> str:
        self._load_pages([title])
        return str((self._pages.get(title) or {}).get("revision", "r0"))

    def _profile(self, _params: Mapping[str, Any]) -> ApiResponse:
        """본문 표본의 섹션 헤딩 — 프로파일 학습 입력(병합 보호는 profile.py 소관)."""
        entries = self._discover()
        sample = [str(entry["title"]) for entry in entries[:3]]
        self._load_pages(sample)
        headings: list[str] = []
        for title in sample:
            for heading in _SECTION.findall(self._pages.get(title, {}).get("wikitext", "")):
                if heading not in headings:
                    headings.append(heading)
        return ApiResponse(status=200, body={"headings": headings})

    # ── 음악 카탈로그(작품 레벨 표) ────────────────────────────────
    def _music_catalog(self, params: Mapping[str, Any]) -> ApiResponse:
        """작품 음악 페이지의 OP/ED 위키테이블 → (종류·곡명·가수·회차 범위) 행 목록.

        회차 페이지가 아니라 **작품 레벨 문서 1개**를 읽는다 — 음악 정보는 회차 문서에 원리적으로
        없고(인포박스 `Ed`·`Ad`는 감독·작화감독이다) 실물은 작품 음악 페이지의 표에 있다.

        페이지명·절 이름은 **작품 프로파일 설정**이다(위키마다 다르다 — 귀멸 위키엔 이 표 자체가
        없다). 절 안에서 표를 고르는 규칙은 **첫 위키테이블**이다: 실측상 OP/ED 절의 첫 표가 TV
        방영분이고 뒤따르는 표는 스페셜·극장판·얼터너티브라 회차 번호 축이 아니다.

        페이지 부재는 **명시 실패**(404)로 올린다 — 프로파일이 설정됐는데 페이지가 없으면 설정
        오류지 "곡 0건"이 아니다(조용한 성공 금지). 절 결손은 행 산출을 막지 않고
        `missing_sections`로 올린다(OP만 있고 ED가 없는 위키가 정상 형태일 수 있다).
        """
        page = str(params.get("page") or "").strip()
        sections: Mapping[str, Any] = params.get("sections") or {}
        if not page or not sections:
            return ApiResponse(status=400, body={"error": {"reason": "music_profile_incomplete"}})
        self._load_pages([page])
        loaded = self._pages.get(page)
        if loaded is None:
            return ApiResponse(status=404, body={"error": {"reason": "music_page_not_found"}})
        wikitext = str(loaded.get("wikitext", ""))
        rows: list[dict[str, Any]] = []
        missing: list[str] = []
        for kind, heading in sections.items():
            body = _section_body(wikitext, str(heading))
            table = _first_wikitable(body) if body is not None else None
            if not table:
                missing.append(str(kind))
                continue
            parsed = _music_table_rows(table)
            if not parsed:
                missing.append(str(kind))
                continue
            rows.extend({"kind": str(kind), **row} for row in parsed)
        return ApiResponse(
            status=200,
            body={
                "page": loaded.get("title", page),
                "revision": str(loaded.get("revision", "r0")),
                "rows": rows,
                "missing_sections": missing,
            },
        )

    # ── 필러 2채널 ─────────────────────────────────────────────────
    def _filler_category(self, _params: Mapping[str, Any]) -> ApiResponse:
        """필러 카테고리 트리 — 어댑터가 **재귀 순회**하므로 하위 카테고리까지 실어 보낸다.

        평면 조회로 접으면 하위트리 회차가 누락된다(원피스 626 사례) — 트리 형태 자체가 계약이다.
        """
        tree: dict[str, dict[str, Any]] = {}
        roots: list[str] = []
        pending = list(FILLER_CATEGORY_ROOTS)
        visited: set[str] = set()
        while pending:
            category = pending.pop(0)
            if category in visited:
                continue
            visited.add(category)
            members, failure = self._category_members_with_subcats(category)
            if failure is not None:
                return failure
            pages, subcats = members
            if not pages and not subcats:
                continue
            if category in FILLER_CATEGORY_ROOTS:
                roots.append(category)
            tree[category] = {
                "episodes": [n for n in (self._ordinal_for_title(t) for t in pages) if n is not None],
                "subcategories": subcats,
            }
            pending.extend(subcats)
        return ApiResponse(status=200, body={"tree": tree, "roots": roots})

    def _category_members_with_subcats(
        self, category: str
    ) -> tuple[tuple[list[str], list[str]], ApiResponse | None]:
        response = self.session.get(
            self.api_url,
            params={
                "action": "query",
                "list": "categorymembers",
                "cmtitle": category,
                "cmlimit": "max",
                "cmtype": "page|subcat",
                "format": "json",
                "formatversion": "2",
            },
        )
        if response.status != 200:
            # 존재하지 않는 카테고리는 200 + 빈 목록이다. 여기 오는 것은 실 장애라 승격시킨다.
            return ([], []), response
        pages: list[str] = []
        subcats: list[str] = []
        for member in (response.body.get("query") or {}).get("categorymembers") or []:
            title = str(member["title"])
            (subcats if title.startswith("Category:") else pages).append(title)
        return (pages, subcats), None

    def _filler_infobox(self, _params: Mapping[str, Any]) -> ApiResponse:
        """원작 대응 파라미터 공백·리터럴 "Filler" = 필러 후보(채널 ②). 파라미터 없는 위키는 공집합.

        원피스 실측(196화): 필러 회차는 공백이 아니라 `| chapter = Filler` 리터럴이고 캐논 회차는
        파라미터 자체가 없다 — 공백만 보면 이 위키의 필러 신호가 0이 된다(전량 캐논 오판). 판정은
        보수 유지: 존재하는 원작 대응 값 **전부**가 공백 또는 Filler 표기여야 후보다(실 장 번호가
        하나라도 있으면 캐논 — "Filler Arc"류 파생 표기·극장판 연동 표기는 세지 않는다. 그런 회차는
        카테고리 채널(①)이 신호를 내면 채널 불일치 큐로 간다 — 승자 발명 금지).
        """
        entries = self._discover()
        titles = [str(entry["title"]) for entry in entries]
        self._load_pages(titles)
        ordinals: list[int] = []
        has_adapted_param = False
        for entry in entries:
            # 렌더 인포박스 + 위키텍스트 병합 조회(위키텍스트 전용 조회는 틀 이름 불일치로
            # 전 위키에서 빈 맵이었다: 채널이 파라미터에 닿지도 못했다).
            infobox = _infobox_fields(self._pages.get(entry["title"], {})).merged()
            present = [key for key in _ADAPTED_KEYS if key in infobox]
            if present:
                has_adapted_param = True
            if present and all(_is_filler_value(infobox[key]) for key in present):
                ordinal = _ordinal_int(entry.get("raw_number"))
                if ordinal is not None:
                    ordinals.append(ordinal)
        # 파라미터를 아예 안 쓰는 위키에서 "전부 공백 = 전부 필러"로 뒤집히지 않게 채널을 접는다.
        return ApiResponse(status=200, body={"ordinals": ordinals if has_adapted_param else []})

    # ── 작품 선택(한 위키 여러 작품) ─────────────────────────────────
    def _restrict_episodes(self, params: Mapping[str, Any]) -> ApiResponse:
        """이후 조회가 볼 회차 문서를 수집이 고른 작품의 것으로 좁힌다(`FandomAdapter.restrict_discovery`).

        줄거리·회차곡·필러·프로파일 채널은 회차 번호로 문서를 찾는다(`_title_for_ordinal`). 두 작품이 같은
        번호를 쓰는 위키에서 그 대응을 좁히지 않으면 축은 고른 작품으로 서도 줄거리는 첫 발견 문서 — 남의
        작품 — 에서 온다. 짝 단위인 이유는 `FandomAdapter.restrict_discovery`(번호 별칭 리다이렉트).
        """
        self._restricted = frozenset(
            (str(title), str(number or "")) for title, number in (params.get("pages") or ())
        )
        return ApiResponse(status=200, body={"restricted": len(self._restricted)})

    # ── 방영 중 작품(보충 발견·번호 지정) ────────────────────────────
    def _infobox_template_pages(self, _params: Mapping[str, Any]) -> ApiResponse:
        """회차 인포박스 틀을 쓰는 문서 전부 — 카테고리·「Episode」 접두에 안 걸리는 회차 문서의 보충 발견.

        한 위키에 여러 부가 사는 작품에서 새 부의 회차 문서는 카테고리도 「Episode N」 이름도 없을 수
        있다(실측 죠죠 위키 스틸 볼 런 1화 — 카테고리 0개). 그래도 회차 인포박스 틀은 쓴다. 틀 이름은
        위키마다 달라 고정 목록을 두지 않고, 이미 발견해 읽어 둔 회차 문서들의 인포박스 틀에서 배운다(번호를
        단 문서 중 가장 많이 쓰인 틀). 배울 문서가 없으면 빈 목록이다.

        엔트리의 번호는 **확정 전**이다 — 시즌 안 번호(`raw_in_season_number`)와 제목 번호를 따로 싣고, 어느
        쪽을 어떤 번호로 쓸지는 수집이 등록 정보와 맞춰 정한다. 열거 축을 시도하는 수집만 이 조회를 부른다
        (처음 온보딩에서 위키가 앞 부를 담았다는 신호가 있을 때·열거 표지 작품).
        """
        template = self._learned_infobox_template()
        if template is None:
            return ApiResponse(status=200, body={"template": None, "pages": []})
        members: list[Any] = []
        for title in _template_titles(template):
            members, failure = self._paged_list(
                {
                    "action": "query",
                    "list": "embeddedin",
                    "eititle": title,
                    "einamespace": "0",
                    "eilimit": "max",
                    "format": "json",
                    "formatversion": "2",
                },
                "embeddedin",
            )
            if failure is not None:
                return failure
            if members:
                break
        titles = [str(m["title"]) for m in members]
        return ApiResponse(status=200, body={"template": template, "pages": self._pages_for(titles)})

    def _learned_infobox_template(self) -> str | None:
        """읽어 둔 회차 문서(인포박스에 번호가 있는 것)가 가장 많이 쓴 인포박스 틀 이름 — 동률은 이름순."""
        counts: dict[str, int] = {}
        for page in self._pages.values():
            name = _infobox_template_name(str(page.get("wikitext", "")))
            numbered = _infobox_number(_infobox_fields(page).merged()) is not None
            # 파서 함수(`{{#invoke:…}}`)는 틀 문서가 아니라 embeddedin으로 찾을 수 없다.
            if name is None or name.startswith("#") or not numbered:
                continue
            counts[name] = counts.get(name, 0) + 1
        if not counts:
            return None
        return min(counts, key=lambda name: (-counts[name], name))

    def _assign_episodes(self, params: Mapping[str, Any]) -> ApiResponse:
        """이후 조회가 볼 회차 문서를 (문서명, 번호) 목록 그대로 정한다 — 발견 결과·작품 선택과 무관하게.

        수집이 위키 번호를 다시 매긴 작품(한 위키 여러 부 중 등록 작품 회차만 1부터 센 경우)의 자리다.
        줄거리·회차곡·필러·프로파일 채널은 번호로 문서를 찾는다 — 발견 결과의 번호를 그대로 두면 다시 매긴
        1화 자리에서 앞 부의 1화 문서를 집는다. 목록에 없는 번호는 문서가 없는 것이다(제목 번호로 되살리지
        않는다).
        """
        assigned: list[dict[str, Any]] = []
        for title, number in params.get("pages") or ():
            entries = self._pages_for([str(title)])
            if entries:
                assigned.append({**entries[0], "raw_number": str(number)})
        self._assigned = assigned
        return ApiResponse(status=200, body={"assigned": len(assigned)})

    # ── 내부 ───────────────────────────────────────────────────────
    def _discover(self) -> list[dict[str, Any]]:
        """발견 결과 캐시 — 줄거리·필러 채널이 회차↔문서 대응을 다시 계산하지 않게.

        수집이 작품을 골랐으면(`_restricted`) 축에 넘긴 엔트리와 같은 (문서명, 번호) 짝만 돌려준다. 수집이
        번호를 다시 매겨 지정했으면(`_assigned`) 그 엔트리만 돌려준다.
        """
        if self._assigned is not None:
            return list(self._assigned)
        entries = self._discovered_all()
        if self._restricted is None:
            return entries
        return [
            entry
            for entry in entries
            if (str(entry["title"]), str(entry.get("raw_number") or "")) in self._restricted
        ]

    def _discovered_all(self) -> list[dict[str, Any]]:
        if self._discovered is None:
            response = self._episodes_category({})
            entries = list(response.body.get("pages") or []) if response.status == 200 else []
            # 폴백 채택 기준은 **어댑터의 회차 발견과 같아야 한다**(`FandomAdapter.discover_episodes` —
            # 엄격히 더 많을 때만). 기준이 갈리면 축은 allpages 집합으로 서고 이 캐시는 카테고리 집합을
            # 쥐게 되어, `_title_for_ordinal`이 축 행과 **다른 문서**를 돌려준다 — 그 회차의 줄거리가
            # 남의 회차에서 온다. 두 경로가 같은 엔트리를 보는 것이 이 캐시의 요건이다.
            fallback = self._allpages({})
            if fallback.status == 200:
                candidates = list(fallback.body.get("pages") or [])
                if len(candidates) > len(entries):
                    entries = candidates
            # 번호 축은 발견 핸들러가 이미 확정해 실어 보낸다(`_discovered_pages`) — 여기서 다시
            # 환산하지 않는다. 이 캐시와 어댑터의 축 경로가 **같은 엔트리**를 보는 것이 요건이다.
            self._discovered = entries
        return self._discovered

    def _title_for_ordinal(self, ordinal: int) -> str | None:
        # 번호 대조는 정수 표기만 — 앞 숫자만 떼면 「23β」·「13.5」 문서가 23·13화 자리를 집는다(축은 그
        # 문서를 이미 제외했으므로 줄거리가 축 행과 다른 문서에서 온다).
        for entry in self._discover():
            if _ordinal_int(entry.get("raw_number")) == ordinal:
                return str(entry["title"])
        return None

    def _ordinal_for_title(self, title: str) -> int | None:
        for entry in self._discover():
            if entry["title"] == title:
                return _ordinal_int(entry.get("raw_number"))
        if self._restricted is not None or self._assigned is not None:
            # 고른 작품 밖의 문서다 — 제목 번호로 되살리면 다른 작품의 필러 카테고리가 이 작품 회차에 찍힌다.
            return None
        return _ordinal_int(_title_number(title))


# ── 파싱 헬퍼(순수 함수) ──────────────────────────────────────────────
def _batched(values: Sequence[str], size: int) -> Iterable[tuple[str, ...]]:
    for start in range(0, len(values), size):
        yield tuple(values[start : start + size])


def _revision_content(page: Mapping[str, Any]) -> str:
    revisions = page.get("revisions") or []
    if not revisions:
        return ""
    slots = revisions[0].get("slots") or {}
    main = slots.get("main") or {}
    return str(main.get("content", "") or revisions[0].get("content", ""))


def _revision_id(page: Mapping[str, Any]) -> str:
    revisions = page.get("revisions") or []
    if not revisions:
        return "r0"
    return str(revisions[0].get("revid", "r0"))


def _normalize_key(key: str) -> str:
    """인포박스 키 정규화 — 소문자 + `_`·연속 공백을 단일 공백으로(라벨과 파라미터명을 한 어휘로).

    실측: 같은 값의 이름이 라벨 `JP Air Date`·source `jp air date`·파라미터 `jp_airdate`로 갈린다.
    """
    return re.sub(r"[\s_]+", " ", key.strip().lower())


def _plain_text(value: Any) -> str:
    """렌더 인포박스 값(HTML) → 평문. `<br>`은 개행으로 남긴다(다중 방영일 구간 분리의 축).

    보이지 않는 서식 문자는 엔티티 해제 **뒤에** 뗀다(`&#8203;`로 실려 와도 같은 문자다). 링크 글자가
    위키 문서명을 그대로 옮기므로 문서명 끝의 U+200B가 곡명·제목에 따라 들어온다.
    """
    text = _HTML_BREAK.sub("\n", str(value))
    text = _HTML_BLOCK_END.sub("\n", text)
    text = _HTML_TAG.sub("", text)
    text = strip_invisible(html.unescape(text))
    return re.sub(r"[ \t]+", " ", text).strip()


@dataclass(frozen=True)
class _InfoboxFields:
    """회차 인포박스 필드 — 렌더 JSON 2축(source·label) + 위키텍스트 파라미터 + 렌더 title 노드.

    조회는 **별칭 우선순위 → (source, label, 위키텍스트)** 순서다. source를 label보다 먼저 보는 이유는
    라벨이 한 문서에서 중복되기 때문이다(원피스: 라벨 `Airdate` 3개·`Season` 2개 — source는 유일).
    """

    by_source: dict[str, str] = field(default_factory=dict)
    by_label: dict[str, str] = field(default_factory=dict)
    wikitext: dict[str, str] = field(default_factory=dict)
    title: str | None = None

    def pick(self, aliases: tuple[str, ...], *, sources_only: bool = False) -> str | None:
        """축 우선순위(source → label → 위키텍스트) 안에서 별칭 우선순위로 첫 비어 있지 않은 값.

        축이 별칭보다 **먼저** 갈리는 순서다: 라벨은 한 문서에서 발매 축마다 중복되므로(실측 원피스
        747화는 일본 시즌 행이 없고 `funiSeason`의 라벨이 `Season`이다), 이른 별칭의 라벨 적중이 늦은
        별칭의 source 적중을 이기면 다른 발매 축의 값이 새어 든다. 비교는 정확 일치다(부분 일치 금지 —
        "English Air Date"를 일본 방영일로 집어 온다).

        `sources_only`는 라벨·위키텍스트 축을 아예 배제한다(시즌 — 아래 `_season` 참조).
        """
        tables = (self.by_source,) if sources_only else (self.by_source, self.by_label, self.wikitext)
        for table in tables:
            for alias in aliases:
                value = table.get(alias)
                if value:
                    return value
        return None

    def pick_parsed(
        self, aliases: tuple[str, ...], parse: Callable[[str], str | None]
    ) -> str | None:
        """`pick`과 같은 순서로 돌되 **파서가 값을 인정한 첫 항목**을 돌려준다.

        별칭 하나가 이름만 맞고 내용은 다른 축인 경우가 있다(실측 나루토 — 라벨 `English`가 방영일
        칸이고, 어떤 위키의 `Japan`은 제목 칸이다). 첫 비어 있지 않은 값에서 멈추면 그 오값이 뒤에
        있는 진짜 값을 가린다 — 파서가 거부한 값은 없는 것으로 보고 다음 후보로 내려간다.
        """
        tables = (self.by_source, self.by_label, self.wikitext)
        for table in tables:
            for alias in aliases:
                value = table.get(alias)
                if not value:
                    continue
                parsed = parse(value)
                if parsed:
                    return parsed
        return None

    def merged(self) -> dict[str, str]:
        """단일 키→값 맵(원작 대응·번호 파라미터 조회용 — 렌더 우선, 위키텍스트가 빈 자리를 채운다)."""
        return {**self.wikitext, **self.by_label, **self.by_source}


def _infobox_open(text: str) -> re.Match[str] | None:
    """인포박스 틀을 여는 자리(틀 이름 티어 우선 → 등장 순서). 인포박스로 보이는 틀이 없으면 None."""
    best: tuple[int, int, re.Match[str]] | None = None
    for match in _TEMPLATE_OPEN.finditer(text):
        tier = _infobox_tier(_normalize_key(match.group(1)))
        if tier is None:
            continue
        if best is None or (tier, match.start()) < best[:2]:
            best = (tier, match.start(), match)
    return best[2] if best is not None else None


def _infobox_template_name(wikitext: str) -> str | None:
    """문서가 쓰는 회차 인포박스 틀의 이름(원문 표기 — 「Template:」 뒤에 붙여 조회한다). 없으면 None."""
    match = _infobox_open(_COMMENT.sub("", wikitext))
    return match.group(1).strip() if match is not None else None


def _infobox_block(wikitext: str) -> str:
    """회차 인포박스 틀 블록만 잘라 낸다(틀 이름 티어 우선 → 등장 순서. 하드코딩 확장).

    문서 첫 틀이 인포박스라는 보장이 없다(진격 회차 문서는 `{{Disambiguation}}`이 먼저다) — 모든 틀을
    후보로 놓고 이름이 담은 단서가 가장 강한 것을 고른다.
    """
    text = _COMMENT.sub("", wikitext)
    match = _infobox_open(text)
    if match is None:
        return ""
    start = match.start()
    depth = 0
    for index in range(start, len(text) - 1):
        pair = text[index : index + 2]
        if pair == "{{":
            depth += 1
        elif pair == "}}":
            depth -= 1
            if depth == 0:
                return text[start:index]
    return text[start:]


_PARAM_LINE_SPLIT = re.compile(r"\n[ \t]*\|")


def _wikitext_infobox_fields(wikitext: str) -> dict[str, str]:
    """인포박스 `|key = value` 파라미터 맵(정규화 키). 중첩 틀은 값에 그대로 남긴다.

    파서가 아니라 **파라미터 추출기**다: 방영일·번호·원작 대응만 읽으면 되고, 정확한 틀 파싱은
    위키마다 다른 틀 문법을 전부 흡수해야 해서 비용 대비 이득이 없다.
    """
    block = _infobox_block(wikitext)
    if not block:
        return {}
    fields: dict[str, str] = {}
    # 줄 앞 공백·탭 허용 — 틀을 들여 쓴 위키가 있다(실측 블리치 205·216화 등).
    for line in _PARAM_LINE_SPLIT.split(block)[1:]:
        if "=" not in line:
            continue
        key, _, value = line.partition("=")
        fields[_normalize_key(key)] = value.strip()
    return fields


def _render_infobox_rows(page: Mapping[str, Any]) -> tuple[dict[str, str], dict[str, str], str | None]:
    """렌더 `pageprops.infoboxes` JSON → (source 맵, label 맵, title 노드 값).

    형태(실측): pageprops의 값은 **JSON 문자열**이고, 파싱하면 `[{parser_tag_version, data:[node…]}]`인
    **중첩 트리**다. 노드는 `{type, data}`이고 `type='group'`이면 `data.value`가 자식 목록이다(평면
    `[{label,value,source}]` 배열이 아니라 재귀 순회가 필요하다). 앞선 값이 이긴다 —
    문서 앞쪽 그룹이 일본 정보고 뒤쪽이 영어권 정보다.
    """
    raw = (page.get("pageprops") or {}).get("infoboxes")
    if not raw:
        return {}, {}, None
    try:
        boxes = json.loads(raw) if isinstance(raw, str) else raw
    except (TypeError, ValueError):
        # 형태가 어긋나면 위키텍스트 경로로 내려간다(조용한 오값보다 결손이 낫다 — 축 오염 방향 회피).
        return {}, {}, None
    by_source: dict[str, str] = {}
    by_label: dict[str, str] = {}
    title: str | None = None

    def visit(nodes: Any) -> None:
        nonlocal title
        if not isinstance(nodes, list):
            return
        for node in nodes:
            if not isinstance(node, Mapping):
                continue
            kind = node.get("type")
            data = node.get("data")
            if kind == "group" and isinstance(data, Mapping):
                visit(data.get("value"))
                continue
            if not isinstance(data, Mapping):
                continue
            if kind == "title":
                if title is None:
                    title = _plain_text(data.get("value") or "") or None
                continue
            if kind != "data":
                continue
            value = _plain_text(data.get("value") or "")
            if not value:
                continue
            source = data.get("source")
            if source:
                by_source.setdefault(_normalize_key(str(source)), value)
            label = data.get("label")
            if label:
                by_label.setdefault(_normalize_key(str(label)), value)

    for box in boxes if isinstance(boxes, list) else []:
        visit(box.get("data") if isinstance(box, Mapping) else None)
    return by_source, by_label, title


def _infobox_fields(page: Mapping[str, Any]) -> _InfoboxFields:
    """회차 페이지 → 인포박스 필드(렌더 JSON 1순위 + 위키텍스트 2순위)."""
    by_source, by_label, title = _render_infobox_rows(page)
    return _InfoboxFields(
        by_source=by_source,
        by_label=by_label,
        wikitext=_wikitext_infobox_fields(str(page.get("wikitext", ""))),
        title=title,
    )


def _title_number(title: str) -> str | None:
    """페이지 제목의 `Episode N` — **통산 축 후보**.

    제목으로 회차를 명명하는 위키(원피스 "Episode 1")가 이 자리를 채운다. 그런 위키는 제목 번호가
    작품 전체를 1부터 세는 통산이다.
    """
    match = _TITLE_NUMBER.search(title)
    return _number_token(title, match.end(1), match.group(1)) if match else None


def _number_token(text: str, end: int, number: str) -> str:
    """번호 뒤에 특별편 접미(「23β」·「25-OVA」)가 붙어 있으면 접미까지 한 토큰으로 돌려준다.

    앞 숫자만 떼면 특별편 문서가 정규 회차 번호를 받아 그 자리를 다툰다(실측 슈타인즈 게이트 — 「Ep.23β」가
    23화, 「Ep.25-SP」가 25화). 토큰을 그대로 넘기면 축 정규화가 특별편으로 제외한다(정의는 axis 모듈 하나).
    """
    suffix = SPECIAL_NUMBER_SUFFIX.match(text, end)
    return number + suffix.group(0) if suffix else number


def _infobox_number(infobox: Mapping[str, str]) -> str | None:
    """인포박스 번호 파라미터 — **축이 위키마다 다른** 후보.

    어떤 위키는 여기에 통산을 적고(원피스), 어떤 위키는 시즌 안에서 다시 센 번호를 적는다
    (진격의 거인·스파이 패밀리 — 시즌마다 1부터). 어댑터는 어느 쪽인지 판정하지 않는다: 한 페이지만
    봐서는 알 수 없고, 작품 전체의 (시즌, 번호) 분포를 봐야 갈린다. 판정은 축 정규화가 한다.
    """
    for key in _INFOBOX_NUMBER_KEYS:
        raw = infobox.get(key, "").strip()
        digits = re.match(r"\d+(?:\.\d+)?", raw)
        if digits:
            return _number_token(raw, digits.end(), digits.group(0))
        hashed = _HASH_NUMBER.search(raw)
        if hashed:
            return _number_token(raw, hashed.end(1), hashed.group(1))
    # 「Episode N」 꼴은 맨 숫자·`#N`이 어느 키에도 없을 때만 — 앞의 두 꼴로 서는 위키는 종전 값 그대로다.
    for key in _INFOBOX_NUMBER_KEYS:
        raw = infobox.get(key, "").strip()
        worded = _WORDED_NUMBER.match(raw)
        if worded:
            return _number_token(raw, worded.end(1), worded.group(1))
    return None


def _season(page: Mapping[str, Any], infobox: _InfoboxFields) -> int | None:
    """시즌 — **렌더된 pageprops만 권위**(위키텍스트·타 소스 아님, 어댑터 문면 유지).

    ① `pageprops.season`(직접 설정한 위키) → ② 렌더 인포박스 JSON의 시즌 행(`pageprops.infoboxes`
    도 렌더된 pageprops다). 둘 다 없으면 None이고, 축 정규화가 인접 보간·폴백 큐로 받는다.

    **source 축만 읽는다**(`sources_only`): 라벨 축은 발매 체계별 시즌이 같은 이름으로 공존한다 —
    실측 원피스 747화는 일본 시즌 행이 없고 `funiSeason`(Funimation 시즌 12)의 라벨이 `Season`이라,
    라벨 폴백을 허용하면 그 회차의 시즌이 조용히 12로 박힌다. **위키텍스트도 계속 배제**한다: 그 값은
    위키 표기 관례에 따라 시즌·쿨·아크가 섞여 들어온다. 어느 쪽이든 오시즌은 게이팅 사고 방향이라,
    결손(None → 보간·폴백)이 추정보다 낫다.
    """
    parsed = _parse_int((page.get("pageprops") or {}).get("season"))
    if parsed is not None:
        return parsed
    value = infobox.pick(_SEASON_KEYS, sources_only=True)
    parsed = _parse_int(value)
    if parsed is not None:
        return parsed
    # 렌더가 맨 숫자를 「Season 1」로 바꿔 싣는 위키(실측 엣지러너) — 값 전체가 그 꼴일 때만 읽는다
    # (「Season 3 Part 2」처럼 다른 축이 붙은 값은 종전대로 결손).
    worded = _WORDED_SEASON.match((value or "").strip())
    return int(worded.group(1)) if worded else None


# 작품 칸(정규화 키). 실측: 강철의 연금술사 위키 `series` = 「Fullmetal Alchemist: Brotherhood」·
# 「Fullmetal Alchemist (2003 anime)」, 슈타인즈 게이트 위키 「Steins;Gate」·「Steins;Gate 0」.
# 운영 작품 위키에는 이 칸이 없다.
_SERIES_KEYS: tuple[str, ...] = ("series",)
_FIRST_LINK_TARGET = re.compile(r"\[\[\s*([^\]|#]+)")


def _series(infobox: _InfoboxFields) -> str | None:
    """이 회차 문서가 속한 작품 — 렌더 source 값 우선, 없으면 위키텍스트 값의 첫 링크 대상(정규화 키).

    키는 비교용이라 대소문자·공백·밑줄을 접는다(한 위키 안에서 같은 작품 링크가 「(2003 anime)」·「(2003
    Anime)」로 갈린다 — 실측 강철의 연금술사). 칸이 없으면 None이다.
    """
    rendered = infobox.pick(_SERIES_KEYS, sources_only=True)
    if rendered:
        return _series_key(rendered)
    raw = infobox.wikitext.get("series", "")
    link = _FIRST_LINK_TARGET.search(raw)
    return _series_key(link.group(1) if link else _sanitize(raw))


def _series_key(text: str) -> str | None:
    folded = re.sub(r"[\s_]+", " ", text).strip().casefold()
    return folded or None


# 방송 전 별도 사건을 가리키는 방영일 주석 — 시사회·선행 상영·행사 상영(「(Premiere) (Anime Expo)」·
# 「(Japan early screening)」). 같은 구간에 방송 표기가 함께 있으면(「(TV Premiere)」) 방송 첫 회를 그렇게
# 적은 것이라 방송 전 사건이 아니다.
_PRE_AIR_NOTE = re.compile(
    r"premiere|screening|preview|advance|expo|festival|convention|sneak|pre-?air", re.IGNORECASE
)
_BROADCAST_NOTE = re.compile(r"broadcast|\btv\b|television", re.IGNORECASE)


def _is_pre_air_segment(segment: str) -> bool:
    return _PRE_AIR_NOTE.search(segment) is not None and _BROADCAST_NOTE.search(segment) is None


def _air_date_from_text(value: str) -> str | None:
    """자연어·ISO 날짜 → ISO(`YYYY-MM-DD`). 지원 형식 밖이면 None.

    한 값에 날짜가 여럿인 경우(실측 주술회전 `JP Air Date` = "September 19, 2020 (Early Screening)"
    + "October 3, 2020")는 **괄호 주석이 없는 첫 구간**을 고른다 — 주석이 붙은 날짜는 선행 상영·매체별
    발매 같은 별도 사건이고, 정규 방영일은 주석 없이 적힌다.

    모든 구간에 주석이 붙은 값은 **시사회·선행 상영이 아닌 첫 구간**을 고르고, 그것도 없으면 첫 날짜로
    떨어진다(전부 방송 전 사건인 값 = 더 고를 근거가 없다). 실측 리제로 51화(3기 첫 회) = "July 5, 2024
    (Premiere) (Anime Expo)" + "August 30, 2024 (Japan early screening)" + "October 2, 2024 (Broadcast)" —
    첫 날짜를 고르면 시즌 첫 회차 방영일이 AniList 시작일과 석 달 어긋나 시즌 채움이 멈추고 축 전체가
    시즌을 잃었다. 방송 전 사건이 아닌 주석끼리는 종전대로 앞선 것을 고른다(「(Japan)」 다음 「(English
    dub)」이면 일본 방영일).
    """
    segments = [s.strip() for s in _DATE_SEGMENT.split(value) if s.strip()]
    annotated: str | None = None
    pre_air: str | None = None
    for segment in segments:
        parsed = _parse_date_segment(segment)
        if parsed is None:
            continue
        if "(" not in segment:
            return parsed
        if _is_pre_air_segment(segment):
            pre_air = pre_air or parsed
        else:
            annotated = annotated or parsed
    return annotated or pre_air


def _parse_date_segment(segment: str) -> str | None:
    """단일 구간의 날짜 — ISO → `Month D, YYYY` → `D Month YYYY` → `YYYY Month D`(형식 4종, 결정적).

    월 이름이 어휘 밖인 매치(값에 섞인 다른 단어)는 **그 매치만** 버리고 다음 후보·다음 형식으로
    내려간다 — 첫 매치에서 포기하면 형식이 뒤로 밀린 실제 날짜를 못 읽는다.
    """
    iso = _ISO_DATE.search(segment)
    if iso:
        return iso.group(0)
    for match in _MONTH_DAY_YEAR.finditer(segment):
        parsed = _iso_from(match.group(3), match.group(1), match.group(2))
        if parsed is not None:
            return parsed
    for match in _DAY_MONTH_YEAR.finditer(segment):
        parsed = _iso_from(match.group(3), match.group(2), match.group(1))
        if parsed is not None:
            return parsed
    for match in _YEAR_MONTH_DAY.finditer(segment):
        parsed = _iso_from(match.group(1), match.group(2), match.group(3))
        if parsed is not None:
            return parsed
    return None


def _iso_from(year: str, month_name: str, day: str) -> str | None:
    month = _MONTHS.get(month_name.strip().lower())
    if month is None:
        return None
    day_number = int(day)
    if not 1 <= day_number <= 31:
        return None
    return f"{int(year):04d}-{month:02d}-{day_number:02d}"


def _air_date(infobox: _InfoboxFields) -> str | None:
    """방영일 — 별칭 우선순위로 정확 일치 조회 + 자연어 날짜 파싱. 날짜로 안 읽히는 값은 건너뛴다."""
    return infobox.pick_parsed(_AIR_DATE_KEYS, _air_date_from_text)


def _episode_title(infobox: _InfoboxFields, wikitext: str = "") -> str | None:
    """회차 원제 — 렌더 title 노드 → 원제 별칭 → 본문 첫 굵은 글씨, 순서대로 첫 **진짜 이름**.

    페이지 제목과 **별도 축**이다: 원피스 회차 문서 제목은 "Episode 1"이라 TMDB 회차 원제와 영구
    불일치인데, 원제("I'm Luffy! The Man Who Will Become the Pirate King!")는 여기에 있다.

    title 노드가 「Episode 1」처럼 문서명을 되풀이하는 위키가 많다(실측 체인소맨·마슐). 그 값은 이름이
    아니라 자리표시라 원제 축에 아무 정보도 주지 않으므로 다음 후보로 내려간다 — 위키텍스트 파라미터
    (`ep title`·`name of episode`)와 본문 첫 굵은 글씨(「Dog & Chainsaw is the first episode…」의 굵은
    부분 — Fandom 회차 문서의 관례적 도입부). 별칭 값 중 날짜로 읽히는 것은 제목이 아니다(라벨 이름이
    겹친 다른 축의 값 — 파서 거부로 걸러 다음 후보로 간다).
    """
    rendered = _clean_title(infobox.title) if infobox.title else None
    if rendered and not _EPISODE_ONLY_TITLE.match(rendered):
        return rendered
    value = infobox.pick_parsed(_EPISODE_TITLE_KEYS, _title_value)
    if value:
        return value
    return _lead_bold_title(wikitext) or rendered


# 렌더 title 노드의 장식 — 따옴표와 편집 링크 잔재(실측 나루토 `"Enter: Naruto Uzumaki!"edit`).
_TITLE_EDIT_SUFFIX = re.compile(r"\s*\[?edit\]?\s*$", re.IGNORECASE)
# 제목 전체를 감싼 따옴표만 벗긴다(여는 쪽·닫는 쪽이 짝일 때). 한쪽에만 있는 따옴표는 제목의 일부다
# (실측 원피스 「The Legendary Family! 'Liar Noland'」 — 끝 따옴표를 깎으면 제목이 훼손된다).
_TITLE_QUOTE_PAIRS: tuple[tuple[str, str], ...] = (
    ('"', '"'),
    ("'", "'"),
    ("“", "”"),
    ("‘", "’"),
    ("「", "」"),
    ("『", "』"),
)
# 문서명 되풀이 — 이름이 아니라 번호 자리표시다.
_EPISODE_ONLY_TITLE = re.compile(r"^(?:episode|session|ep\.?)\s*\d+(?:\.\d+)?$", re.IGNORECASE)
_LEAD_BOLD = re.compile(r"'''(.+?)'''")
_LEAD_BOLD_MAX_CHARS = 150


def _clean_title(text: str) -> str | None:
    cleaned = _unwrap_quotes(_TITLE_EDIT_SUFFIX.sub("", _plain_text(text)).strip())
    return cleaned or None


def _unwrap_quotes(text: str) -> str:
    """양끝이 짝인 따옴표를 겹겹이 벗긴다 — 한쪽만 있는 따옴표는 그대로 둔다."""
    while len(text) >= 2:
        for left, right in _TITLE_QUOTE_PAIRS:
            if text[0] == left and text[-1] == right:
                text = text[1:-1].strip()
                break
        else:
            return text
    return text


def _title_value(value: str) -> str | None:
    """별칭 값이 제목으로 쓸 만한가 — 미전개 틀·문서명 되풀이·날짜는 제목이 아니다."""
    if "{{" in value:
        return None  # `{{PAGENAME}}` 같은 미전개 틀 — 페이지 제목 축이 이미 그 값을 담는다.
    cleaned = _clean_title(value)
    if cleaned is None or _EPISODE_ONLY_TITLE.match(cleaned):
        return None
    if _air_date_from_text(cleaned):
        return None
    return cleaned


def _lead_bold_title(wikitext: str) -> str | None:
    """본문 도입부의 첫 굵은 글씨 — 인포박스 밖·첫 절 제목 앞, 링크는 표시 문구로 접는다."""
    if not wikitext:
        return None
    block = _infobox_block(wikitext)
    lead = wikitext.replace(block, "", 1) if block else wikitext
    heading = _SECTION.search(lead)
    if heading:
        lead = lead[: heading.start()]
    for match in _LEAD_BOLD.finditer(lead):
        raw = match.group(1)
        if "{{" in raw or "\n" in raw:
            continue
        text = _PIPED_LINK.sub(r"\2", raw)
        text = _PLAIN_LINK.sub(r"\1", text)
        cleaned = _clean_title(text)
        if cleaned is None or len(cleaned) > _LEAD_BOLD_MAX_CHARS:
            continue
        if _EPISODE_ONLY_TITLE.match(cleaned):
            continue
        return cleaned
    return None


# 인포박스의 곡 칸 — 렌더 HTML의 `data-source` 표기가 칸의 신원이다(라벨 문면이 아니라).
# 표기는 위키마다 갈린다(실측: 진격의 거인·원피스 `Opening` · 봇치 더 록 `opening` · 주술회전
# `opening song`) — 대소문자와 사이 공백을 지운 뒤 대조한다. 위키별 설정이 아니라 전역 목록으로
# 덮는 이유는 이 축이 작품 프로파일 없이 도는 원천이라서다(설정을 요구하면 그 이점이 사라진다).
_SONG_SOURCE_KEYS: tuple[tuple[str, frozenset[str]], ...] = (
    ("OP", frozenset({"opening", "openingsong", "openingtheme"})),
    ("ED", frozenset({"ending", "endingsong", "endingtheme"})),
)

_INFOBOX_CELL = re.compile(r'<(td|div)\b([^>]*?)data-source="([^"]+)"([^>]*)>', re.I)
_DATA_VALUE = re.compile(
    r'<div[^>]*class="[^"]*\bpi-data-value\b[^"]*"[^>]*>(.*?)</div>', re.S | re.I
)
_CLASS_ATTR = re.compile(r'class="([^"]*)"', re.I)
_LABEL_CELL = re.compile(r"<t[dh][^>]*>(.*?)</t[dh]>", re.S | re.I)
_NEXT_VALUE_CELL = re.compile(r"\s*<td[^>]*>(.*?)</td>", re.S | re.I)

# 곡이 없는 회차를 위키는 빈 칸이 아니라 부재 표기로 적는다(실측: 진격의 거인 38화 엔딩 `N/A`).
# 거르지 않으면 「N/A」가 곡명이 되어 그 회차 구간을 차지하고, 링크 질의까지 그 값으로 나간다.
_ABSENT_SONG = frozenset({"n/a", "na", "none", "-", "—", "–", "tba", "tbd"})


def _is_absent_song(title: str) -> bool:
    """곡 부재 표기인가 — 곡명이 아니라 「그 회차엔 이 곡이 없다」는 뜻이다."""
    return title.strip().lower() in _ABSENT_SONG


# 곡은 그대로인데 그 회차 영상만 다를 때 위키는 곡명 뒤에 주석을 단다(실측: 진격의 거인 25화
# `great escape (modified animation)` · 60화 `Shock (partial animation)` · 82화
# `Akuma no Ko (Instrumental) (music only)`). 벗기지 않으면 같은 곡이 표기마다 다른 곡이 되어
# 구간이 쪼개지고, 곡 목록에 같은 곡이 두 줄로 실린다. 트랙 자체가 다른 표기(`(Instrumental)`)는
# 남긴다 — 그건 실제로 다른 녹음이라 합치면 없는 사실을 말하게 된다.
_TRAILING_NOTE = re.compile(r"\s*\(([^()]*)\)\s*$")


def _strip_video_notes(title: str) -> str:
    """곡명 끝의 영상 주석만 벗긴다 — 뒤에서부터 보다가 어휘 밖 괄호를 만나면 멈춘다."""
    while (match := _TRAILING_NOTE.search(title)) is not None:
        note = " ".join(match.group(1).lower().split())
        if not (note.endswith("animation") or note == "music only"):
            break
        title = title[: match.start()].rstrip()
    return title


def _song_kind(source: str) -> str | None:
    """칸 이름·라벨 문면 → 곡 종류(OP|ED). 어휘 밖이면 None.

    대소문자와 사이 기호를 지운 뒤 대조한다 — 같은 뜻을 `Opening Song`·`opening song`·
    `opening_theme`로 쓰는 위키가 섞여 있다.
    """
    key = re.sub(r"[^a-z]", "", source.lower())
    for kind, names in _SONG_SOURCE_KEYS:
        if key in names:
            return kind
    return None


def _abbreviated_song_kind(source: str) -> str | None:
    """두 글자 약어 칸 → 곡 종류. **대문자 정확 일치만** 본다.

    약어는 다른 뜻과 정면으로 충돌한다 — 원피스 인포박스의 `Ed`는 곡이 아니라 연출이고 `Ad`는
    작화감독이다(실측). 그래서 이 경로는 풀네임 칸이 그 종류를 못 채웠을 때만 돌고, 표기도
    전부 대문자여야 한다(실측: 오버로드가 `OP`·`ED`로 곡을 싣는다).
    """
    return source if source in {"OP", "ED"} else None


_SONG_QUOTES = '"“”'
# 곡 칸 한가운데서 열리는 단락 — 위키텍스트가 깨진 회차는 칸 안에서 단락이 열린다(실측 나 혼자만
# 레벨업 13~20화 `LiSa ft. Felix of<p>Stray Kids<br />…`). 태그만 지우면 앞뒤 낱말이 「ofStray」로 붙는다.
# 단락만 본다 — 목록(`<ul><li>곡 A</li><li>곡 B</li></ul>`)은 곡 여럿을 가르는 표기라 이 경로로 들이면
# 두 곡이 한 줄로 붙는다(실측 약사의 혼잣말 삽입곡 칸).
_SONG_PARAGRAPH_OPEN = re.compile(r"<p\b[^>]*>", re.IGNORECASE)
# 깨진 칸 안의 개행·연속 공백 — NBSP는 남긴다. 같은 위키 1~12화 칸(`SawanoHiroyuki[nZk]&#160;: <p>…`)도
# 단락이 열린 칸이라, NBSP까지 접으면 운영에 쌓인 곡명과 한 글자가 달라져 같은 곡이 새 행이 된다.
_SONG_LINE_SPACE = re.compile(r"[ \t\n]+")


def _broken_song_cell_text(raw: str) -> str:
    """칸 안에서 단락이 열린 곡 칸 → 한 줄 평문. 칸 안의 `<br>`은 「가수 - 곡명」 구분으로 잇는다.

    실측 나 혼자만 레벨업은 13~20화만 `가수<p>…<br>곡명`으로 깨져 있고 21~24화는 같은 곡을
    `가수 - 곡명` 한 줄로 싣는다. 곡명이 곡 자산의 행 정체라 깨진 회차를 정상 회차의 표기로 다시 이어야
    같은 곡이 한 행이 된다.

    단락이 열리지 않은 칸은 이 경로를 타지 않는다 — 다른 위키는 `<br>`으로 버전 표기(원피스
    `We Go!<br />~Straw Hat Pirates Ver.~`)나 곡 여럿(원피스 `New Genesis (Japanese Broadcast);<br />PAINT
    (Simulcast)`·리제로 85화 `Redo<br />Ender Ember`)을 가른다. 대시로 이으면 없는 「가수 - 곡명」을
    지어내므로 그 칸들은 종전대로 개행을 남긴다.
    """
    pieces: list[str] = []
    for fragment in _HTML_BREAK.split(_SONG_PARAGRAPH_OPEN.sub(" ", raw)):
        piece = _SONG_LINE_SPACE.sub(" ", _plain_text(fragment))
        if not piece:
            continue
        if pieces:
            pieces.append(_song_piece_joint(pieces[-1], piece))
        pieces.append(piece)
    return "".join(pieces)


def _song_piece_joint(before: str, after: str) -> str:
    """깨진 칸의 `<br>` 앞뒤 조각(가수·곡명)을 잇는 문자열.

    이미 구분이 있는 쪽(「Ling Tosite Sigure -<br>UN-APEX」)은 대시를 겹치지 않는다. 괄호로 시작하는
    조각은 곡명에 딸린 주석이라 공백으로 붙여야 영상 주석 벗기기가 종전처럼 먹고, 따옴표만 남은 조각은
    곡명을 감싸던 짝이라 그대로 붙여야 뒤에서 벗겨진다.
    """
    if not before.strip(_SONG_QUOTES) or not after.strip(_SONG_QUOTES):
        return ""
    if before[-1] in "-–—" or after[0] in "-–—(":
        return " "
    return " - "


def _clean_song_title(raw: str) -> str:
    """값 HTML → 곡명. 부재 표기는 빈 문자열로 떨어뜨린다."""
    # 칸 안에서 단락이 열린 칸만 따로 잇는다. 그 밖의 칸은 전역 평문화 그대로라 `<br>`이 개행으로
    # 남는다 — 곡명에 개행이 든 행으로 찾아 손볼 수 있게 둔다.
    text = _broken_song_cell_text(raw) if _SONG_PARAGRAPH_OPEN.search(raw) else _plain_text(raw)
    # 값을 따옴표로 감싼 위키가 있고(원피스·봇치 더 록) 그 안쪽에 공백이 남는다 — 곡명에
    # 공백이 붙은 채 저장되면 링크 질의도 그 값으로 나간다.
    title = _strip_video_notes(text.strip(_SONG_QUOTES).strip())
    return "" if _is_absent_song(title) else title


def _infobox_songs(html: str) -> list[dict[str, str]]:
    """렌더된 인포박스에서 (종류·곡명) 목록. 칸이 없으면 빈 목록이다(그 위키엔 그 축이 없다).

    **위키가 곡을 싣는 형태가 셋이다.** 넓게 훑은 실측(24개 위키)이 낸 분포다:

    ① `data-source` + Portable Infobox 세로 항목 — 진격의 거인·주술회전·봇치 더 록·나루토 등
       다수. 값은 `<div class="pi-data-value">`에 있다.
    ② `data-source` + 가로 그룹 표 — 원피스. 값이 `<td>`에 있다. 종전 코드는 이 형태만 봐서
       곡 칸을 가진 위키 대부분에서 곡이 0건이었다.
    ③ `data-source`가 아예 없는 구식 위키테이블 — 블리치. 라벨 셀(`<b>Opening</b>`) 다음 칸이
       값이다. 이 위키들은 Portable Infobox로 옮기지 않아 속성 축이 통째로 없다.

    **라벨은 싣지 않는다**: ①은 라벨을 항목 안의 `<h3 class="pi-data-label">`에, ②는 머리
    칸(`<th>`)에 같은 `data-source`를 달고 둔다. 구분하지 않으면 곡명 자리에 "Opening"이 들어앉는다.

    우선순위는 **풀네임 → 약어 → 라벨 문면**이다. 뒤로 갈수록 다른 뜻과 충돌할 여지가 커서,
    앞 단계가 채우지 못한 종류만 넘겨받는다. 같은 종류가 한 형태 안에서 여러 번 나오면 처음
    것을 쓴다(뒤따르는 것은 재방송·리마스터 축이다).
    """
    found: dict[str, str] = {}
    _take_source_songs(html, found, _song_kind)
    _take_source_songs(html, found, _abbreviated_song_kind)
    _take_labelled_songs(html, found)
    return [{"kind": kind, "title": found[kind]} for kind, _ in _SONG_SOURCE_KEYS if kind in found]


def _take_source_songs(html: str, found: dict[str, str], kind_of) -> None:
    """`data-source` 축의 곡 칸을 훑어 아직 안 채워진 종류를 채운다."""
    for match in _INFOBOX_CELL.finditer(html):
        kind = kind_of(match.group(3))
        if kind is None or kind in found:
            continue
        raw = _cell_value(html, match)
        if raw is None:
            continue
        if title := _clean_song_title(raw):
            found[kind] = title


def _take_labelled_songs(html: str, found: dict[str, str]) -> None:
    """구식 위키테이블의 라벨-값 인접 칸 — `data-source`가 없는 위키의 유일한 통로.

    문면 대조라 속성 대조보다 무르다(표의 다른 곳에 같은 낱말이 있을 수 있다). 그래서 약어는
    보지 않고 풀네임 어휘만 쓰며, 앞선 두 경로가 못 채운 종류에만 적용한다.
    """
    if len(found) == len(_SONG_SOURCE_KEYS):
        return
    # 라벨 셀을 먼저 고르고 그 **바로 다음** 칸을 값으로 읽는다. 라벨·값 쌍을 한 정규식으로
    # 잡으면 겹치지 않는 매치 규칙 때문에 앞선 쌍이 라벨 셀을 값 자리로 삼켜 버린다(실측:
    # 블리치에서 오프닝이 통째로 빠졌다).
    for match in _LABEL_CELL.finditer(html):
        kind = _song_kind(_plain_text(match.group(1)))
        if kind is None or kind in found:
            continue
        value = _NEXT_VALUE_CELL.match(html, match.end())
        if value is None:
            continue
        if title := _clean_song_title(value.group(1)):
            found[kind] = title


def _cell_value(html: str, match: re.Match[str]) -> str | None:
    """곡 칸의 값 HTML — 가로 그룹은 `<td>` 내용, 세로 항목은 그 안의 첫 값 칸."""
    if match.group(1).lower() == "td":
        end = html.find("</td>", match.end())
        return html[match.end() : end] if end > 0 else None
    classes = set(" ".join(_CLASS_ATTR.findall(match.group(2) + match.group(4))).split())
    if "pi-data" not in classes:  # 값 칸(`pi-data-value`)·꾸밈 div는 항목이 아니다.
        return None
    value = _DATA_VALUE.search(html, match.end())
    return value.group(1) if value else None


def _plot_prose(wikitext: str, *, extra_headings: tuple[str, ...] = ()) -> str:
    """줄거리 섹션 본문만 살균 추출 — 링크·틀·태그 제거(원문 저장 아님, 전이 데이터 ⓐ).

    후보 = 전역 목록(`PLOT_HEADINGS`) + 작품 프로파일 학습분(`extra_headings`). 매칭은
    **정확 일치**를 유지한다(부분 일치 선택은 "Plot Differences"류 비줄거리 섹션을 끌어들인다 —
    관대함은 프로파일 학습 쪽에만 둔다).

    후보 헤딩이 여럿이면 **살균 본문이 가장 긴 것**을 고른다. 고정 우선순위는
    위키별 관례 차이를 못 이긴다 — 실측: 귀멸(짧은 Synopsis + 긴 Plot)·스파이패밀리(짧은
    Synopsis + 긴 Summary)·주술회전(짧은 Summary + 긴 Plot Details)이 서로 반대 순서를 요구한다.
    후보는 전부 줄거리 계열 헤딩이라 최장 본문 = 전문이고, 티저·도입 요약은 자연 탈락한다.

    절의 자기 본문(첫 하위 헤딩 앞)이 비어 있으면 **하위 절(`=== … ===`)의 본문을 그 절의 본문으로**
    쓴다 — 같거나 높은 레벨의 다음 헤딩까지. 한 회차가 두 이야기로 나뉘는 위키(스파이패밀리 16화
    「== Summary ==」 아래 「=== YOR'S KITCHEN ===」)에서 첫 하위 헤딩에서 끊으면 본문이 통째로 비어,
    줄거리가 있는 회차가 빈-plot으로 찍힌다(실측: 25화 중 7화 → 수집 차단). 자기 본문이 있는 절은
    종전대로 그 본문만이다(하위 절을 무조건 합치면 줄거리 아래 딸린 비줄거리 하위 절까지 끌려온다).
    하위 절의 제목 줄은 산문이 아니라 뺀다.

    줄거리 전문을 틀 인자로 감싼 위키가 있다(실측 강철의 연금술사 「== Synopsis ==」 아래 한 단락 +
    `{{Full Synopsis|Full Synopsis = 전문}}`). 살균은 틀을 통째로 지우므로 전문이 사라지고 도입 한 단락만
    남는다(2009판 64화 중 대부분이 수백 자). 이름에 「synopsis」가 든 틀은 인자 본문으로 펼친 뒤 절을 가르고,
    틀 본문 자체도 후보로 넣는다 — 같은 위키에서 그 틀이 절 헤딩 없이 도입부에 놓인 문서가 있다(실측 30화).
    """
    candidates = set(PLOT_HEADINGS) | {h.strip().lower() for h in extra_headings if h.strip()}
    text, template_bodies = _unwrap_synopsis_templates(_COMMENT.sub("", wikitext))
    sections = list(_SECTION.finditer(text))
    bodies: dict[str, str] = {}
    for index, match in enumerate(sections):
        heading = match.group(1).strip().lower()
        if heading not in candidates or heading in bodies:
            continue
        start = match.end()
        own_end = sections[index + 1].start() if index + 1 < len(sections) else len(text)
        own = text[start:own_end]
        if _sanitize(own):
            bodies[heading] = own
            continue
        level = _heading_level(text, match.start())
        end = len(text)
        for following in sections[index + 1 :]:
            if _heading_level(text, following.start()) <= level:
                end = following.start()
                break
        bodies[heading] = _SECTION.sub("", text[start:end])
    candidates = (_sanitize(body) for body in (*bodies.values(), *template_bodies))
    return max((c for c in candidates if c), key=len, default="")


# 줄거리를 인자로 감싼 틀 — 이름에 「synopsis」가 든 틀(인자가 하나 이상). 인자 없는 틀은 종전대로 지워진다.
_SYNOPSIS_TEMPLATE = re.compile(r"\{\{\s*([^|{}\n]*synopsis[^|{}\n]*?)\s*\|", re.IGNORECASE)
# 펼칠 인자 — 이름 없는 인자 또는 이름에 줄거리 계열 단어가 든 인자(이미지·캡션 같은 인자는 산문이 아니다).
_SYNOPSIS_PARAM_WORDS: tuple[str, ...] = ("synopsis", "summary", "plot")


def _unwrap_synopsis_templates(text: str) -> tuple[str, tuple[str, ...]]:
    """`{{… Synopsis …|이름 = 본문}}` → 본문으로 펼친 문서 + 펼친 본문들(줄거리 후보).

    닫는 괄호를 못 찾는 틀은 그대로 둔다(살균이 종전대로 처리). 그런 틀이 없는 문서는 입력 그대로다.
    """
    out: list[str] = []
    bodies: list[str] = []
    position = 0
    for match in _SYNOPSIS_TEMPLATE.finditer(text):
        if match.start() < position:
            continue  # 앞서 펼친 틀 안에 든 같은 이름의 틀 — 바깥 틀의 인자로 이미 넘어갔다
        close = _template_close(text, match.start())
        if close is None:
            continue
        values = [
            value
            for name, value in _template_params(text[match.end() : close])
            if name is None or any(word in name.casefold() for word in _SYNOPSIS_PARAM_WORDS)
        ]
        body = "\n".join(values)
        bodies.append(body)
        out.append(text[position : match.start()])
        out.append("\n" + body + "\n")
        position = close + 2
    if not bodies:
        return text, ()
    out.append(text[position:])
    return "".join(out), tuple(bodies)


def _template_close(text: str, start: int) -> int | None:
    """`start`의 `{{`와 짝인 `}}`의 위치(중첩 틀 포함) — 못 찾으면 None."""
    depth = 0
    index = start
    while index < len(text) - 1:
        pair = text[index : index + 2]
        if pair == "{{":
            depth += 1
            index += 2
            continue
        if pair == "}}":
            depth -= 1
            if depth == 0:
                return index
            index += 2
            continue
        index += 1
    return None


def _template_params(body: str) -> list[tuple[str | None, str]]:
    """틀 인자 본문 → (이름|None, 값). 최상위 `|`에서만 가른다(링크 `[[a|b]]`·중첩 틀 안의 `|`는 값이다)."""
    parts: list[str] = []
    depth = 0
    current: list[str] = []
    index = 0
    while index < len(body):
        pair = body[index : index + 2]
        if pair in ("{{", "[["):
            depth += 1
            current.append(pair)
            index += 2
            continue
        if pair in ("}}", "]]") and depth > 0:
            depth -= 1
            current.append(pair)
            index += 2
            continue
        if body[index] == "|" and depth == 0:
            parts.append("".join(current))
            current = []
            index += 1
            continue
        current.append(body[index])
        index += 1
    parts.append("".join(current))
    params: list[tuple[str | None, str]] = []
    for part in parts:
        name, sep, value = part.partition("=")
        if sep and "\n" not in name and "[[" not in name and "{{" not in name:
            params.append((name.strip(), value.strip()))
        else:
            params.append((None, part.strip()))
    return params


# ── 음악 카탈로그 표 파싱(순수 함수) ────────────────────────────────
# 열 이름 별칭(정규화 키 — 헤더 행에서 열 위치를 찾는다). 순서가 우선순위이고 비교는 정확 일치다.
# 실측(원피스 "One Piece Music"): `#` · `Title` · `Original Artist` · `English Artist` · `Episodes` ·
# `Episode Count`. **가수는 `Original Artist`가 앞**이다 — 뒤엣것을 먼저 보면 더빙 가수(`English
# Artist`)가 원가수 자리에 들어온다.
_MUSIC_TITLE_KEYS: tuple[str, ...] = ("title", "song", "song title", "theme")
_MUSIC_ARTIST_KEYS: tuple[str, ...] = ("original artist", "artist", "performer", "singer")
_MUSIC_EPISODE_KEYS: tuple[str, ...] = ("episodes", "episode")

_TABLE_OPEN = "{|"
_TABLE_CLOSE = "|}"
# 줄 단위 표 여닫이 — 중첩 표는 셀 안에서도 열린다(`| {|`). 닫힘은 `|}}`(틀 닫힘이 이어진 셀 값)와
# 구별해야 한다: 그걸 표 종료로 세면 표가 조용히 끊긴다.
_TABLE_OPEN_LINE = re.compile(r"^[|!]?\s*\{\|")
_TABLE_CLOSE_LINE = re.compile(r"^\|\}(?!\})")
# 셀 속성부 판별 — 첫 `|` 앞이 `key="value"` 꼴이면 속성이다. 링크·틀(`[[A|B]]`·`{{W|X}}`)의 `|`가
# 속성 분리자로 오인되지 않게 대괄호·중괄호가 섞인 앞부분은 배제한다.
_CELL_ATTRS = re.compile(r'^[^\[\]{}|]*=[^\[\]{}|]*$')
_ROWSPAN = re.compile(r'rowspan\s*=\s*"?(\d+)', re.IGNORECASE)
_COLSPAN = re.compile(r'colspan\s*=\s*"?(\d+)', re.IGNORECASE)
_EXTERNAL_LINK = re.compile(r"\[(?:https?:)?//\S+?(?:\s+([^\]]*))?\]")
_TEMPLATE = re.compile(r"\{\{([^{}]*)\}\}")


def _section_body(wikitext: str, heading: str) -> str | None:
    """그 헤딩 절의 본문(같은 레벨 이하 헤딩이 나올 때까지). 헤딩이 없으면 None.

    하위 절(`====TV Episodes====`)은 본문에 포함된다 — 절 선택 프로파일을 헤딩 하나로 두고 표
    선택을 "절의 첫 표"로 잡기 위해서다(위키마다 하위 절 이름이 갈리는데 순서는 안 갈린다).
    """
    wanted = heading.strip().lower()
    for match in _SECTION.finditer(wikitext):
        if match.group(1).strip().lower() != wanted:
            continue
        level = _heading_level(wikitext, match.start())
        start = match.end()
        for following in _SECTION.finditer(wikitext, start):
            if _heading_level(wikitext, following.start()) <= level:
                return wikitext[start : following.start()]
        return wikitext[start:]
    return None


def _heading_level(wikitext: str, index: int) -> int:
    """그 위치에서 시작하는 헤딩의 `=` 개수(절 레벨)."""
    level = 0
    while index + level < len(wikitext) and wikitext[index + level] == "=":
        level += 1
    return level


def _first_wikitable(body: str) -> str:
    """절 본문의 첫 위키테이블 블록(중첩 표 대응 — 깊이 0으로 닫히는 지점까지). 없으면 빈 문자열.

    ⚠️ **틀 안의 `|}`는 표 종료가 아니다**: 마지막 파라미터가 빈 틀(`{{W|Tackey & Tsubasa|}}`)은
    문자열로 보면 `|}`를 품는다. 틀 깊이를 세지 않으면 거기서 표가 끊겨 **뒤 행이 마커 없이
    사라진다**(실측형: 그 한 줄 때문에 OP 29행 → 7행). 곡 0건은 마커로 잡히지만 부분 소실은
    아무 데도 안 잡힌다 — 이번 수술이 막으려는 것과 정확히 같은 방향의 조용한 결손이다.
    """
    start = body.find(_TABLE_OPEN)
    if start < 0:
        return ""
    depth = 0
    braces = 0  # 틀 중첩 깊이 — 틀 안의 `|}`·`{|`는 표 구조가 아니다.
    index = start
    while index < len(body) - 1:
        pair = body[index : index + 2]
        if pair == "{{":
            braces += 1
            index += 2
            continue
        if pair == "}}":
            braces = max(0, braces - 1)
            index += 2
            continue
        if braces == 0 and pair == _TABLE_OPEN:
            depth += 1
            index += 2
            continue
        if braces == 0 and pair == _TABLE_CLOSE:
            depth -= 1
            index += 2
            if depth == 0:
                return body[start:index]
            continue
        index += 1
    return body[start:]


def _raw_rows(table: str) -> list[list[str]]:
    """위키테이블 → 행별 **원 셀**(속성부 포함) 목록. `|-` 가 행 분리자다.

    셀은 줄머리 `|`(데이터)·`!`(헤더)이고 인라인 `||`·`!!`도 분리자다. 줄머리가 아닌 줄은 직전
    셀의 이어진 본문으로 붙인다(다중 줄 셀 — 실측 영어가수 열의 `<br />` 병기).

    ⚠️ **중첩 표의 줄은 건너뛴다**: 안쪽 표의 `|-`·`|셀`을 바깥 행으로 읽으면 없는 곡 행이 생기고
    (곡명 자리에 회차 문자열이 들어온다) 원 행은 사라진다 — 결손이 아니라 **오값** 방향이다.
    안쪽 셀 본문을 바깥 셀에 이어 붙이지도 않는다(셀 값은 곡명·가수·범위 세 축뿐이고, 표 안 표를
    그 값에 섞으면 링크 질의까지 오염된다).
    """
    rows: list[list[str]] = []
    current: list[str] | None = None
    nested = 0  # 표 깊이(1 = 바깥 표 본문, 2+ = 중첩 표 본문)
    for line in table.split("\n"):
        text = line.strip()
        if _TABLE_OPEN_LINE.match(text):  # `{|` 또는 셀 안에서 여는 `| {|`
            nested += 1
            continue
        if _TABLE_CLOSE_LINE.match(text):  # `|}`(틀 닫힘 `|}}`는 제외 — 셀 값이다)
            nested = max(0, nested - 1)
            continue
        if nested > 1:
            continue  # 안쪽 표 본문 — 바깥 격자에 섞지 않는다
        if text.startswith("|-"):
            if current is not None:
                rows.append(current)
            current = []
            continue
        if current is None:
            continue
        if text.startswith("!"):
            current.extend(re.split(r"!!", text[1:]))
        elif text.startswith("||"):
            current.extend(text[2:].split("||"))
        elif text.startswith("|"):
            current.extend(text[1:].split("||"))
        elif current:
            current[-1] = f"{current[-1]}\n{text}"
    if current:
        rows.append(current)
    return rows


def _cell_attrs(raw: str) -> tuple[str, str]:
    """원 셀 → (속성부, 값). 속성부가 없으면 빈 문자열."""
    index = raw.find("|")
    if index >= 0 and _CELL_ATTRS.match(raw[:index]):
        return raw[:index], raw[index + 1 :]
    return "", raw


def _expand_spans(rows: list[list[str]]) -> list[list[str]]:
    """rowspan·colspan을 펼쳐 **직사각 격자**로 만든다(열 위치 = 열 의미의 전제).

    실측 없이는 못 지나가는 지점이다: 원피스 OP 표는 영어가수 열이 `rowspan="25"`라 06행부터 셀이
    하나 적고, ED 표는 원가수 열이 `rowspan="2"`다. 펼치지 않으면 06행 이후 회차 범위가 한 칸씩
    밀려 **가수 열에서 범위를 읽는다**(전 위키 통틀어 조용한 오값 방향).

    ⚠️ 자기 셀이 먼저 떨어져도 **오른쪽에 남은 캐리는 이 행에서 소진한다**: 중간에 빈 행이 끼면
    캐리가 한 행 더 살아남아 다음 행 전체가 오른쪽으로 밀린다(마커 없는 오값 — 곡의 delta 좌표가
    틀린 회차에 찍힌다).
    """
    grid: list[list[str]] = []
    pending: dict[int, list[Any]] = {}  # 열 → [남은 행 수, 값]
    for raw_row in rows:
        queue = list(raw_row)
        placed: dict[int, str] = {}
        column = 0
        while queue or any(state[0] > 0 for state in pending.values()):
            carried = pending.get(column)
            if carried is not None and carried[0] > 0:
                placed[column] = carried[1]
                carried[0] -= 1
                column += 1
                continue
            if not queue:
                # 자기 셀 소진 — 오른쪽에 남은 캐리 열로 건너뛴다(없으면 이 행 끝).
                remaining = [c for c, state in pending.items() if c > column and state[0] > 0]
                if not remaining:
                    break
                column = min(remaining)
                continue
            attrs, value = _cell_attrs(queue.pop(0))
            row_span = _span_of(_ROWSPAN, attrs)
            col_span = _span_of(_COLSPAN, attrs)
            for offset in range(col_span):
                placed[column + offset] = value
                if row_span > 1:
                    pending[column + offset] = [row_span - 1, value]
            column += col_span
        width = max(placed) + 1 if placed else 0
        grid.append([placed.get(index, "") for index in range(width)])
    return grid


def _span_of(pattern: re.Pattern[str], attrs: str) -> int:
    match = pattern.search(attrs)
    if match is None:
        return 1
    return max(1, int(match.group(1)))


def _clean_wiki_value(value: str) -> str:
    """셀 값 → 평문(링크·틀·외부링크·태그·강조 제거 + HTML 엔티티 해제).

    틀은 **마지막 위치 파라미터**로 접는다(`{{W|카메레온…|Chameleon Lime Whoopiepie|lang=ja}}` →
    영문 표기). 명명 파라미터(`lang=ja`)를 위치 파라미터로 세면 그 값이 가수 이름이 된다(실측).
    """
    text = _COMMENT.sub("", value)
    text = _REF.sub("", text)
    text = _HTML_BREAK.sub(" / ", text)
    for _ in range(4):  # 중첩 틀 — 안쪽부터 접는다(고정점 도달 시 중단).
        folded = _TEMPLATE.sub(_fold_template, text)
        if folded == text:
            break
        text = folded
    text = _PIPED_LINK.sub(r"\2", text)
    text = _PLAIN_LINK.sub(r"\1", text)
    text = _EXTERNAL_LINK.sub(lambda m: m.group(1) or "", text)
    text = _TAG.sub("", text)
    text = _BOLD_ITALIC.sub("", text)
    text = strip_invisible(html.unescape(text))  # 위키 링크 `[[Rendezvous\u200b]]`의 문서명 꼬리.
    return re.sub(r"\s+", " ", text).strip()


# 표기가 **첫 위치 파라미터**인 틀. 기본 규칙(마지막)은 파이프 링크 관례(`[[대상|표기]]`)를 따른
# 링크류 틀에 맞고(`{{W|문서|표기}}`), 원어 병기·서식 틀은 반대로 첫 파라미터가 표기다
# (`{{nihongo|Song Name|曲名|romaji}}` → 렌더는 `Song Name`). 단일 규칙으로는 한쪽이 반드시 틀린다.
# 실 픽스처(원피스)에는 `W`·`Broken`뿐이라, 여기 목록은 다른 위키 프로파일이 붙을 때의 최소 대비다.
_TEMPLATE_FIRST_POSITIONAL: frozenset[str] = frozenset(
    {"nihongo", "nihongo foot", "ill", "nowrap", "small", "sortname"}
)


def _fold_template(match: re.Match[str]) -> str:
    """`{{이름|위치1|위치2|명명=값}}` → 표기 파라미터(기본 = 마지막 위치, 목록은 첫 위치).

    명명 파라미터(`lang=ja`)를 위치 파라미터로 세면 그 값이 곡명·가수가 된다(실측 형태).
    """
    parts = match.group(1).split("|")
    positional = [part for part in parts[1:] if "=" not in part]
    if not positional:
        return ""
    name = _normalize_key(parts[0])
    return (positional[0] if name in _TEMPLATE_FIRST_POSITIONAL else positional[-1]).strip()


def _music_table_rows(table: str) -> list[dict[str, str]]:
    """음악 표 → `{title, artist, episodes}` 행 목록(헤더로 열을 찾는다).

    헤더에 곡명·회차 열이 없으면 빈 목록이다 — 열 위치를 추측하지 않는다(추측은 가수 열을 곡명으로
    싣는 방향이고, 그 오값은 링크 질의까지 흘러 조용히 틀린 곡을 붙인다).
    """
    grid = _expand_spans(_raw_rows(table))
    if not grid:
        return []
    header = [_normalize_key(_clean_wiki_value(cell)) for cell in grid[0]]
    title_at = _column_of(header, _MUSIC_TITLE_KEYS)
    artist_at = _column_of(header, _MUSIC_ARTIST_KEYS)
    episodes_at = _column_of(header, _MUSIC_EPISODE_KEYS)
    if title_at is None or episodes_at is None:
        return []
    rows: list[dict[str, str]] = []
    for cells in grid[1:]:
        title = _clean_wiki_value(_at(cells, title_at)).strip("\"'“”「」")
        episodes = _clean_wiki_value(_at(cells, episodes_at))
        if not title or not episodes:
            continue  # 곡명·범위 없는 행(구분 행·합계 행)은 표 항목이 아니다.
        rows.append(
            {
                "title": title,
                "artist": _clean_wiki_value(_at(cells, artist_at)) if artist_at is not None else "",
                "episodes": episodes,
            }
        )
    return rows


def _column_of(header: Sequence[str], aliases: tuple[str, ...]) -> int | None:
    """별칭 우선순위로 열 위치(정확 일치). 못 찾으면 None."""
    for alias in aliases:
        if alias in header:
            return header.index(alias)
    return None


def _at(cells: Sequence[str], index: int) -> str:
    return cells[index] if 0 <= index < len(cells) else ""


def _sanitize(text: str) -> str:
    text = _REF.sub("", text)
    text = _FILE_LINK.sub("", text)
    text = _PIPED_LINK.sub(r"\2", text)
    text = _PLAIN_LINK.sub(r"\1", text)
    text = re.sub(r"\{\{[^{}]*\}\}", "", text)
    text = _TAG.sub("", text)
    text = _BOLD_ITALIC.sub("", text)
    lines = [line.strip() for line in text.split("\n")]
    return "\n".join(line for line in lines if line and not line.startswith(("*", "#", "|", "!")))


def _ordinal_int(value: Any) -> int | None:
    """회차 번호 대조용 정수 — 정수 표기만(「13.5」·「23β」는 None). 축 정규화의 정수 편입 규칙과 같다."""
    if value is None:
        return None
    text = str(value).strip()
    return int(text) if text.isdigit() else None


def _parse_int(value: Any) -> int | None:
    if value is None:
        return None
    match = re.match(r"\d+", str(value).strip())
    return int(match.group(0)) if match else None


def _template_titles(name: str) -> list[str]:
    """인포박스 틀 이름 → embeddedin이 받을 문서명 후보(앞에서부터 묻고 결과가 있는 쪽을 쓴다).

    `{{:Foo}}`(앞 쌍점)는 본 이름공간 문서를 틀처럼 끼운 것이라 쌍점만 뗀다. 쌍점 앞이 비지 않은 이름은
    이름공간이 붙은 것(`{{Template:Foo}}`·`{{Bleach Wiki:Foo}}`)일 수도, 이름에 쌍점이 든 틀
    (`{{Infobox:Episode}}` → Template:Infobox:Episode)일 수도 있다 — 그대로 먼저 묻고, 0건이면
    「Template:」를 붙여 다시 묻는다.
    """
    text = name.strip()
    if text.startswith(":"):
        return [text[1:]]
    prefix, sep, _rest = text.partition(":")
    if sep and prefix.strip():
        return [text, f"Template:{text}"]
    return [f"Template:{text}"]
