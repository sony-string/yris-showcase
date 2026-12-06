"""한 위키에 두 작품이 사는 MediaWiki 대역 — 실 `FandomTransport`를 JSON 원형 위에서 돌린다(네트워크 0).

슈타인즈 게이트 위키를 줄인 합성 형태다: 본편 3화 + 제로 2화가 `Category:Episodes`에 함께 있고, 두 작품이
같은 번호(1·2)를 쓰며, 문서마다 인포박스 `series` 칸이 작품을 가리킨다. 본편에는 다른 결말판(「Ep.02β」 —
번호 칸 「2β」)과 OVA(「Ep.04-SP」)가 섞여 있다. 줄거리 본문은 문서마다 달라, 어느 문서에서 줄거리를
읽었는지가 결과에 그대로 드러난다.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any

from adapters.http import HttpSession, RateLimiter

MAIN = "Steins;Gate"
ZERO = "Steins;Gate 0"


def _episode(series: str, number: str, air: str, plot: str) -> str:
    return (
        "{{Episode\n"
        f"|series = [[{series} (anime)|''{series}'']]\n"
        f"|episodeNumber = {number}\n"
        f"|airDate = {air}\n"
        "}}\n"
        "==Plot==\n"
        f"{plot}\n"
    )


# 문서명 → 위키텍스트. 등록 작품(본편)은 1화 2011-04-05부터 주 1회.
PAGES: dict[str, str] = {
    "S;G (anime) - Ep.01": _episode(MAIN, "1", "April 5, 2011", "Okabe attends a lecture on time travel."),
    "S;G (anime) - Ep.02": _episode(MAIN, "2", "April 12, 2011", "The lab tests the phone microwave."),
    "S;G (anime) - Ep.03": _episode(MAIN, "3", "April 19, 2011", "Kurisu joins the lab."),
    "S;G (anime) - Ep.02β": _episode(MAIN, "2β<br><small>(alt)</small>", "December 2, 2015", "Alt end."),
    "S;G (anime) - Ep.04-SP": _episode(MAIN, "4-OVA", "February 22, 2012", "A trip to America."),
    "S;G0 (anime) - Ep.01": _episode(ZERO, "1", "April 12, 2018", "Six months after Kurisu died."),
    "S;G0 (anime) - Ep.02": _episode(ZERO, "2", "April 19, 2018", "Okabe meets Amadeus."),
}

# 카테고리 순서는 실측처럼 두 작품이 번갈아 나온다 — 첫 발견 우선이면 1화가 제로 문서에 붙는다.
CATEGORY: tuple[str, ...] = (
    "S;G0 (anime) - Ep.01",
    "S;G (anime) - Ep.01",
    "S;G0 (anime) - Ep.02",
    "S;G (anime) - Ep.02",
    "S;G (anime) - Ep.02β",
    "S;G (anime) - Ep.03",
    "S;G (anime) - Ep.04-SP",
)


@dataclass
class SharedWikiClient:
    """httpx.Client 대역 — `categorymembers`·`allpages`·`titles` 질의에 MediaWiki 형태로 응답한다."""

    pages: dict[str, str] = field(default_factory=lambda: dict(PAGES))
    category: tuple[str, ...] = CATEGORY
    # 리다이렉트 문서명 → 대상 문서명(카테고리에 리다이렉트가 끼는 위키 — 실측 강철의 연금술사).
    redirects: dict[str, str] = field(default_factory=dict)
    requests: list[dict[str, Any]] = field(default_factory=list)

    def request(self, method, url, *, params=None, json=None, data=None, headers=None, timeout=None):
        params = dict(params or {})
        self.requests.append({"method": method, "url": url, "params": params})
        if params.get("list") == "categorymembers":
            members = self.category if params.get("cmtitle") == "Category:Episodes" else ()
            return _Response(200, {"query": {"categorymembers": [{"title": t} for t in members]}})
        if params.get("list") == "allpages":
            return _Response(200, {"query": {"allpages": []}})
        if params.get("list") == "allcategories":
            return _Response(200, {"query": {"allcategories": [{"category": "Episodes"}]}})
        titles = [t for t in str(params.get("titles") or "").split("|") if t]
        resolved = list(dict.fromkeys(self.redirects.get(t, t) for t in titles))
        hops = [{"from": t, "to": self.redirects[t]} for t in titles if t in self.redirects]
        return _Response(
            200,
            {
                "query": {
                    "redirects": hops,
                    "pages": [
                        {
                            "title": t,
                            "revisions": [
                                {"revid": 1000 + index, "slots": {"main": {"content": self.pages[t]}}}
                            ],
                            "pageprops": {},
                        }
                        for index, t in enumerate(resolved)
                        if t in self.pages
                    ],
                }
            },
        )

    def close(self) -> None:
        return None


@dataclass
class _Response:
    status_code: int
    payload: Any = None
    text: str = ""

    def json(self) -> Any:
        return self.payload


def shared_wiki_session(client: SharedWikiClient) -> HttpSession:
    return HttpSession(
        timeout_seconds=1.0,
        max_retries=0,
        retry_base_seconds=0.0,
        rate_limiter=RateLimiter(),
        sleeper=lambda _s: None,
        _client=client,
        _timeout_error=TimeoutError,
    )
