"""ko.wikipedia 실 페처 — `PageFetcher` 구현(MediaWiki action API, 크롤링 금지).

로스터 파싱·정체 확인·위임 union은 `adapters.ko_wikipedia.KoWikipediaRoster`가 이미 오케스트레이션
하므로 이 모듈은 **문서 1건 fetch**만 한다. 429/503은 그쪽 백오프가 받도록 `RateLimited`로 승격한다
(재시도 정책이 두 군데로 갈리지 않게 — 그 어댑터가 정책 소유자다).

문서 부재는 예외가 아니라 `exists=False`다: ko.wikipedia에 문서가 없는 작품은 정상 상황이고(음차
유지 + 수기 사전 폴백), 그 구별을 예외로 하면 정상 경로가 장애로 보고된다.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING

from adapters.ko_wikipedia import Page, RateLimited

if TYPE_CHECKING:
    from adapters.http import HttpSession

API_URL = "https://ko.wikipedia.org/w/api.php"

_BACKOFF_STATUSES = frozenset({429, 503})


@dataclass
class KoWikipediaHttpFetcher:
    """`adapters.ko_wikipedia.PageFetcher` 구현 — 문서 위키텍스트 조회(리다이렉트 따라감)."""

    session: HttpSession

    def fetch(self, title: str) -> Page:
        response = self.session.get(
            API_URL,
            params={
                "action": "query",
                "titles": title,
                "prop": "revisions",
                "rvprop": "content",
                "rvslots": "main",
                "redirects": "1",
                "format": "json",
                "formatversion": "2",
            },
        )
        if response.status in _BACKOFF_STATUSES:
            # 정책 소유자(KoWikipediaRoster)의 백오프가 받는다 — 여기서 자체 재시도하지 않는다.
            raise RateLimited(response.status)
        if response.status != 200:
            return Page(title=title, wikitext="", exists=False)
        pages = (response.body.get("query") or {}).get("pages") or []
        if not pages:
            return Page(title=title, wikitext="", exists=False)
        page = pages[0]
        if page.get("missing"):
            return Page(title=str(page.get("title", title)), wikitext="", exists=False)
        revisions = page.get("revisions") or []
        content = ""
        if revisions:
            content = str(((revisions[0].get("slots") or {}).get("main") or {}).get("content", ""))
        return Page(title=str(page.get("title", title)), wikitext=content, exists=bool(content))
