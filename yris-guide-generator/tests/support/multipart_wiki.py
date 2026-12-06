"""한 위키에 여러 부가 사는 MediaWiki 대역 — 실 `FandomTransport`를 JSON 원형 위에서 돌린다(네트워크 0).

죠죠 위키를 줄인 합성 형태다: 1부 3화(시즌 1)·2부 2화(시즌 2)가 `Category:Episodes`에 있고, 따로
등록한 새 부(스틸 볼 런) 1화 문서는 카테고리도 「Episode」 접두도 없이 회차 인포박스 틀만 쓴다(인포박스 번호
「1 (191)」·시즌 6). 위키 번호는 1부부터 센다. 줄거리 본문은 문서마다 달라, 어느 문서에서 줄거리를 읽었는지가
결과에 그대로 드러난다.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any

from adapters.http import HttpSession, RateLimiter

from tests.support.shared_wiki import _Response

SBR_TITLE = "Steel Ball Run (episode)"
SBR_PLOT = "Johnny Joestar watches the Steel Ball Run race begin in San Diego."
PART1_EP1_PLOT = "Dio Brando arrives at the Joestar mansion."


def _episode(number: str, air: str, plot: str) -> str:
    return (
        "{{Episode box\n"
        f"|episode = {number}\n"
        f"|airdate = {air}\n"
        "}}\n"
        "==Synopsis==\n"
        f"{plot}\n"
    )


# 문서명 → (위키텍스트, pageprops 시즌 — None이면 싣지 않는다).
PAGES: dict[str, tuple[str, int | None]] = {
    "Dio the Invader": (_episode("1 (1)", "October 6, 2012", PART1_EP1_PLOT), 1),
    "A Letter from the Past": (_episode("2 (2)", "October 13, 2012", "Jonathan finds the letter."), 1),
    "Youth with Dio": (_episode("3 (3)", "October 20, 2012", "Jonathan and Dio grow up."), 1),
    "The Man from America": (_episode("1 (4)", "October 5, 2013", "Joseph arrives in New York."), 2),
    "The Gun Was Not Enough": (_episode("2 (5)", "October 12, 2013", "Joseph meets Speedwagon."), 2),
    SBR_TITLE: (_episode("1 (191)", "March 19, 2026", SBR_PLOT), 6),
}
SBR_THIRD_TITLE = "Steel Ball Run 3 (episode)"
SBR_THIRD_PAGE: tuple[str, int | None] = (
    _episode("3 (193)", "April 2, 2026", "Gyro shows his steel balls."),
    6,
)

CATEGORY: tuple[str, ...] = (
    "Dio the Invader",
    "A Letter from the Past",
    "Youth with Dio",
    "The Man from America",
    "The Gun Was Not Enough",
)


@dataclass
class MultipartWikiClient:
    """httpx.Client 대역 — 회차 발견·틀 사용 문서·문서 본문 질의에 MediaWiki 형태로 답한다."""

    pages: dict[str, tuple[str, int | None]] = field(default_factory=lambda: dict(PAGES))
    category: tuple[str, ...] = CATEGORY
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
        if params.get("list") == "embeddedin":
            template = params.get("eititle")
            using = [t for t, (text, _season) in self.pages.items() if _template(text) == template]
            return _Response(200, {"query": {"embeddedin": [{"title": t} for t in using]}})
        titles = [t for t in str(params.get("titles") or "").split("|") if t]
        return _Response(
            200,
            {
                "query": {
                    "pages": [
                        {
                            "title": t,
                            "revisions": [
                                {"revid": 1000 + index, "slots": {"main": {"content": self.pages[t][0]}}}
                            ],
                            "pageprops": _pageprops(self.pages[t][1]),
                        }
                        for index, t in enumerate(titles)
                        if t in self.pages
                    ]
                }
            },
        )

    def embeddedin_requests(self) -> list[dict[str, Any]]:
        return [r for r in self.requests if r["params"].get("list") == "embeddedin"]

    def close(self) -> None:
        return None


def _pageprops(season: int | None) -> dict[str, str]:
    return {} if season is None else {"season": str(season)}


def _template(wikitext: str) -> str:
    return "Template:" + wikitext.split("\n", 1)[0].removeprefix("{{").strip()


def multipart_wiki_session(client: MultipartWikiClient) -> HttpSession:
    return HttpSession(
        timeout_seconds=1.0,
        max_retries=0,
        retry_base_seconds=0.0,
        rate_limiter=RateLimiter(),
        sleeper=lambda _s: None,
        _client=client,
        _timeout_error=TimeoutError,
    )
