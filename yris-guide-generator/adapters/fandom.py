"""Fandom 어댑터 — 회차 발견 2패턴·줄거리·프로파일·시즌 pageprops·필러 2채널.

계약 ⓐ~ⓔ(base.py)를 구현하는 회차축 **권위 소스**(ⓔ). MediaWiki API만 사용(크롤링 금지).
실 HTTP는 `Transport` 뒤에 두고, 결정적 테스트는 픽스처 트랜스포트로 검증한다.

회차 발견:
  - `Category:Episodes` 우선 + `allpages` 폴백 — **폴백 결과가 더 많을 때만** 채택.
  - **단일 수집 진입점**에서 인라인(`Episode N` 직접 명명)과 제목명명+redirect(redirect 따라가기)를
    모두 처리(글루 러너 병존 금지).
시즌: 회차 인포박스의 **렌더된 pageprops `season`**만 권위(원문 위키텍스트·TMDB/AniList 아님).
필러 카테고리 채널: **재귀 순회**(평면 조회는 하위트리 누락 — 626 오판 사례).
"""

from __future__ import annotations

from collections.abc import Iterable, Mapping
from dataclasses import dataclass
from typing import Any

from pipeline.collect.profile import learnable_plot_headings
from pipeline.collect.types import (
    DISCOVERY_INLINE,
    DISCOVERY_TITLE_REDIRECT,
    DiscoveredPage,
)

from adapters.base import AXIS_AUTHORITY, Backoff, Transport, fetch

SOURCE_ID = "fandom"


@dataclass(frozen=True)
class PlotProse:
    """줄거리 산문 — **전이 데이터**(살균 입력, 저장 안 함 — ⓐ). 리비전은 멱등 키의 축."""

    ordinal: int
    prose: str
    revision: str


@dataclass(frozen=True)
class WikiProfileLearned:
    """본문 표본에서 학습한 plot 섹션 헤딩(프로파일 병합 입력 — profile.py 소비)."""

    headings: tuple[str, ...]


@dataclass(frozen=True)
class MusicCatalogRow:
    """작품 음악 표 1행 — **원 표기 그대로**(정규화·회차 전개는 collect `music.py` 소관).

    `episodes`는 위키 표기 문자열("1-47, 1000" · "1156-")이다. 어댑터가 회차 숫자를 해석하지 않는
    이유는 회차 축 권위가 Fandom 통산(계약 ⓔ)이고 그 해석·검증이 축을 아는 층의 몫이기 때문이다.
    """

    kind: str  # 프로파일이 지정한 종류 키(OP|ED — 어휘 검증은 collect)
    title: str
    artist: str
    episodes: str


@dataclass(frozen=True)
class EpisodeSong:
    """회차 인포박스가 낸 곡 1건 — 종류(OP|ED)와 곡명뿐이다(가수 칸이 없다)."""

    kind: str
    title: str


@dataclass(frozen=True)
class MusicCatalog:
    """작품 음악 카탈로그 수집 산출 — 표 행 + 리비전 + **절 결손 목록**(관측 축).

    `missing_sections`가 비어 있지 않으면 프로파일이 지정한 절·표를 못 찾은 것이다(빈 성공 금지 —
    수집 노드가 마커로 올린다).
    """

    page: str
    revision: str
    rows: tuple[MusicCatalogRow, ...]
    missing_sections: tuple[str, ...] = ()


def _page_from_entry(entry: Mapping[str, Any]) -> DiscoveredPage:
    """트랜스포트 페이지 엔트리 → `DiscoveredPage`. redirect 여부로 발견 패턴을 진단 표기한다.

    `season`은 렌더된 pageprops season(위키텍스트 아님). redirect 엔트리는 따라간 대상의 번호로
    해석된 값이 실려 온다(단일 진입점 — 글루 러너 병존 금지).
    """
    is_redirect = bool(entry.get("is_redirect", False))
    return DiscoveredPage(
        title=str(entry["title"]),
        raw_number=(None if entry.get("raw_number") is None else str(entry["raw_number"])),
        season=entry.get("season"),
        revision=str(entry.get("revision", "r0")),
        discovery=(DISCOVERY_TITLE_REDIRECT if is_redirect else DISCOVERY_INLINE),
        air_date=entry.get("air_date"),  # 인포박스 방영일(TMDB 매핑 키)
        episode_title=entry.get("episode_title"),  # 회차 원제(TMDB 매핑 2순위 키 — 페이지 제목과 별도)
        series=entry.get("series"),  # 인포박스 series 칸(작품 선택 재료 — 칸 없는 위키는 None)
    )


class FandomAdapter:
    """Fandom MediaWiki 어댑터 — 축 권위 소스(source_id=fandom, ⓔ)."""

    source_id = SOURCE_ID

    def __init__(self, transport: Transport, *, backoff: Backoff | None = None) -> None:
        self._transport = transport
        self._backoff = backoff or Backoff()

    def _fetch(self, kind: str, params: Mapping[str, Any] | None = None) -> Mapping[str, Any]:
        return fetch(self._transport, kind, params or {}, source=SOURCE_ID, backoff=self._backoff)

    def discover_episodes(self) -> list[DiscoveredPage]:
        """회차 페이지 발견 — Category:Episodes 우선 + allpages 폴백(더 많을 때만).

        두 패턴(인라인·제목명명+redirect)을 단일 진입점에서 처리한다. 폴백 채택 기준 = **엄격히 더 많은
        결과일 때만**(같거나 적으면 카테고리 유지).
        """
        category = [_page_from_entry(e) for e in self._fetch("episodes_category").get("pages", [])]
        allpages = [_page_from_entry(e) for e in self._fetch("allpages").get("pages", [])]
        return allpages if len(allpages) > len(category) else category

    def discover_infobox_template_pages(self) -> list[DiscoveredPage]:
        """회차 인포박스 틀을 쓰는 문서(보충 발견) — `raw_number`에 **위키 시즌 안 번호**를 싣는다.

        회차 카테고리·「Episode」 접두로는 안 잡히는 회차 문서를 찾는 자리다(방영 중 작품의 수집만 부른다).
        번호는 통산으로 확정하지 않는다 — 한 위키에 여러 부가 살면 통산이 앞 부까지 세어 버린다. 어떤 번호로
        축에 앉힐지는 수집이 등록 정보로 정한다.
        """
        body = self._fetch("infobox_template_pages")
        return [
            _page_from_entry({**entry, "raw_number": entry.get("raw_in_season_number")})
            for entry in body.get("pages", [])
        ]

    def assign_episodes(self, pages: Iterable[DiscoveredPage]) -> None:
        """이후 줄거리·필러·프로파일·회차곡 조회가 볼 회차를 이 (문서명, 번호) 목록으로 **정한다**.

        수집이 번호를 다시 매겼을 때 쓴다 — 전송은 번호로 문서를 찾으므로, 발견 결과의 번호를 두면 다시 매긴
        번호 자리에서 다른 문서를 집는다. 목록 밖 번호는 문서가 없는 것으로 본다.
        """
        self._fetch(
            "assign_episodes",
            {"pages": [(str(page.title), page.raw_number or "") for page in pages]},
        )

    def restrict_discovery(self, pages: Iterable[DiscoveredPage]) -> None:
        """이후 줄거리·필러·프로파일·회차곡 조회가 볼 회차 엔트리를 이 발견 엔트리들로 좁힌다.

        한 위키에 여러 작품이 살 때 수집이 고른 작품의 문서만 남기는 자리다(`series_select`). 축만 좁히고
        전송의 회차↔문서 대응을 그대로 두면 줄거리 조회가 같은 번호의 **남의 작품 문서**를 집는다 —
        전송은 번호로 문서를 찾고, 그 번호를 두 작품이 함께 쓴다. 빈 목록은 「아무 문서도 아님」이다.

        좁히는 단위는 (해소된 문서명, 번호) 짝이다. 문서명만으로 좁히면 같은 문서를 **다른 번호로** 가리키는
        리다이렉트(실측 강철의 연금술사 「Episode 13 …」·「Episode 14 …」 → 12화 문서)가 살아남는다. 축은 그
        별칭을 뺐는데 전송은 번호로 첫 엔트리를 집으므로, 별칭이 목록에서 먼저 나오면 13화 줄거리가 12화
        문서에서 온다 — 축은 13화라고 말하는 채로.
        """
        self._fetch(
            "restrict_episodes",
            {"pages": sorted({(str(page.title), page.raw_number or "") for page in pages})},
        )

    def fetch_plot(self, ordinal: int, *, extra_headings: tuple[str, ...] = ()) -> PlotProse:
        """회차 ordinal의 줄거리 산문(전이 — 살균 입력, 저장 안 함). 빈-plot이면 prose=''.

        `extra_headings` = 작품 프로파일 학습 헤딩 — 전송의 줄거리 선택 후보에 합류한다.
        """
        body = self._fetch("plot", {"ordinal": ordinal, "headings": list(extra_headings)})
        return PlotProse(
            ordinal=ordinal,
            prose=str(body.get("prose", "")),
            revision=str(body.get("revision", "r0")),
        )

    def learn_profile(self) -> WikiProfileLearned:
        """본문 표본으로 plot 섹션 헤딩을 학습 — **줄거리 계열만**(전역 힌트 부분 일치).

        전송은 표본의 전 헤딩을 돌려주고 필터는 여기서 건다(전송 구현마다 필터가 갈리지 않게).
        무필터 저장은 프로파일의 데이터 의미를 깨뜨린다 — 등장인물·내비게이션 헤딩이 실리면
        프로파일 소비(선택 후보 합류) 순간 비줄거리 섹션이 후보가 된다. 병합 보호는 profile.py 소관.
        """
        body = self._fetch("profile")
        raw = tuple(str(h) for h in body.get("headings", []))
        return WikiProfileLearned(headings=learnable_plot_headings(raw))

    def fetch_episode_songs(self, ordinal: int) -> tuple[EpisodeSong, ...]:
        """그 회차 문서 인포박스의 오프닝·엔딩 — **선행 설정이 필요 없는 곡 원천**.

        작품 음악 표(`fetch_music_catalog`)와 다른 점은 사람이 먼저 설정할 것이 없다는 점이다. 그리고
        회차별 정답이 직접 나와 범위 표기를 해석하고 축에 전개하는 단계가 사라진다 — 교체 경계도
        위키 틀이 이미 맞춰 준다(실측: 31화 엔딩 교체·48화 오프닝 교체가 그 회차부터 정확히 바뀐다).

        곡 칸이 없는 위키는 **빈 튜플이 정상**이다(실측 귀멸) — 그 작품은 수기 등록 채널이 받는다.
        가수는 이 표면에 없다(인포박스가 곡명만 싣는다) — 링크 질의는 곡명만으로 만든다.
        """
        body = self._fetch("episode_songs", {"ordinal": int(ordinal)})
        return tuple(
            EpisodeSong(kind=str(row.get("kind", "")), title=str(row.get("title", "")))
            for row in body.get("songs", [])
            if str(row.get("title", "")).strip()
        )

    def fetch_music_catalog(self, page: str, sections: Mapping[str, str]) -> MusicCatalog:
        """작품 음악 페이지의 OP/ED 표(회차 페이지가 아니라 **작품 레벨 문서 1개**).

        `page`·`sections`는 작품 프로파일 설정이다(`wiki_profile.music_page`·`music_sections` —
        plot 헤딩 프로파일과 동형 패턴). 위키별 편차가 커서 전역 목록으로는 못 덮는다:
        실측상 원피스는 "One Piece Music"의 `Openings`·`Endings` 절이고, 귀멸 위키엔 이 표 자체가
        없다(그 작품은 수기 등록 채널이 폴백).
        """
        body = self._fetch("music_catalog", {"page": page, "sections": dict(sections)})
        rows = tuple(
            MusicCatalogRow(
                kind=str(row.get("kind", "")),
                title=str(row.get("title", "")),
                artist=str(row.get("artist", "")),
                episodes=str(row.get("episodes", "")),
            )
            for row in body.get("rows", [])
        )
        return MusicCatalog(
            page=str(body.get("page", page)),
            revision=str(body.get("revision", "r0")),
            rows=rows,
            missing_sections=tuple(str(s) for s in body.get("missing_sections", [])),
        )

    def filler_category_ordinals(self) -> frozenset[int]:
        """필러類 카테고리 채널 — **재귀 순회**로 하위트리까지 훑는다(평면 조회 누락 방지).

        트랜스포트는 카테고리 트리(`{name: {episodes, subcategories}}`)를 준다. 루트 필러 카테고리
        후보(이름 변형 대응)에서 시작해 하위 카테고리를 재귀로 따라가며 회차 ordinal을 모은다 —
        원피스 626(Caesar Retrieval 필러 아크 하위트리)이 평면 조회에서 누락되는 사례를 막는다.
        """
        body = self._fetch("filler_category")
        tree: Mapping[str, Any] = body.get("tree", {})
        roots = body.get("roots", [])  # 이름 변형 대응(Filler / Anime Only / Anime Exclusive ...)
        collected: set[int] = set()
        visited: set[str] = set()

        def walk(name: str) -> None:
            if name in visited or name not in tree:
                return
            visited.add(name)
            node = tree[name]
            for ordinal in node.get("episodes", []):
                collected.add(int(ordinal))
            for sub in node.get("subcategories", []):
                walk(str(sub))  # 재귀 순회 — 하위트리 누락 방지

        for root in roots:
            walk(str(root))
        return frozenset(collected)

    def filler_infobox_ordinals(self) -> frozenset[int]:
        """회차 인포박스 원작-대응 파라미터 채널 — chapters/adapted-from 공백 = 필러 후보."""
        body = self._fetch("filler_infobox")
        return frozenset(int(o) for o in body.get("ordinals", []))

    @property
    def axis_authority(self) -> str:
        return AXIS_AUTHORITY
