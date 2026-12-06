"""Fandom 실 응답 스냅샷 픽스처 — `onepiece.fandom.com/api.php` 응답을 그대로 재생하는 HTTP 대역.

`wiki_fixtures`의 **의미 수준** 픽스처(어댑터 계약 검증용)와 층이 다르다: 여기는 실 트랜스포트
(`adapters.http_fandom.FandomTransport`)를 MediaWiki JSON 원형 위에서 돌린다. 이 층이 없어서
실패가 가려졌다 — 수제 위키텍스트 픽스처는 `{{Infobox Episode}}`·ISO 방영일이라 파서가 통과했지만,
실 원피스 회차 틀은 `{{Episode Box}}`에 **`Airdate`·`Season` 파라미터가 아예 없고**(두 값은 렌더
시점에 만들어져 `pageprops.infoboxes`에만 있다) 날짜는 자연어다. 결과가 방영일·시즌 전량 NULL이었다.

스냅샷 원문·가공 범위는 `fandom_render_snapshot.json`의 `__note__`에 적혀 있다(무관 그룹만 제거,
남긴 값·라벨·source는 원문 그대로). 테스트는 네트워크를 타지 않는다.
"""

from __future__ import annotations

import json
import pathlib
from dataclasses import dataclass, field
from typing import Any

from adapters.http import HttpSession, RateLimiter

_SNAPSHOT_PATH = pathlib.Path(__file__).with_name("fandom_render_snapshot.json")

# 스냅샷 회차(원피스). 각 값 = {revid, infoboxes(JSON 문자열), wikitext(회차 틀 블록)}.
#   Episode 1   — 라벨 `Airdate` 3개(일본·4Kids·Funimation)·라벨 `Season` 2개(일본·funiSeason)·
#                 라벨 `Title` 3개 + 원제(`Translation`) 보유. 별칭 정확 일치·source 우선의 시험대.
#   Episode 196 — 시즌 7 + 원작 대응(`chapter`) 값이 리터럴 "Filler"인 필러 회차.
#   Episode 747 — **일본 시즌 행 부재**에 `funiSeason`(12)의 라벨이 `Season`인 회차(오시즌 함정).
SNAPSHOT: dict[str, dict[str, str]] = {
    title: row
    for title, row in json.loads(_SNAPSHOT_PATH.read_text(encoding="utf-8")).items()
    if not title.startswith("__")
}

ONEPIECE_HOST = "onepiece.fandom.com"

# 작품 음악 페이지 스냅샷(카탈로그 수집 축의 골든 픽스처). 회차 스냅샷과 별도 파일인 이유는
# 층이 다르기 때문이다 — 이건 **작품 레벨 문서 1개**이고 렌더 인포박스가 관여하지 않는다(표는
# 위키텍스트에 있다). 가공 범위는 `fandom_music_snapshot.json`의 `__note__`에 적혀 있다.
_MUSIC_SNAPSHOT_PATH = pathlib.Path(__file__).with_name("fandom_music_snapshot.json")
MUSIC_SNAPSHOT: dict[str, Any] = json.loads(_MUSIC_SNAPSHOT_PATH.read_text(encoding="utf-8"))
MUSIC_PAGE: str = MUSIC_SNAPSHOT["page"]
# 작품 프로파일 설정값(실물) — 페이지 이름 + 곡 종류별 절 헤딩.
MUSIC_SECTIONS: dict[str, str] = {"OP": "Openings", "ED": "Endings"}


def music_snapshot_page() -> dict[str, Any]:
    """작품 음악 페이지를 MediaWiki `query.pages` 원소 형태로(트랜스포트 정규화 입력)."""
    return {
        "title": MUSIC_PAGE,
        "revisions": [
            {"revid": MUSIC_SNAPSHOT["revid"], "slots": {"main": {"content": MUSIC_SNAPSHOT["wikitext"]}}}
        ],
        "pageprops": {},
    }


def snapshot_page(title: str) -> dict[str, Any]:
    """스냅샷 1회차를 MediaWiki `query.pages` 원소 형태로(트랜스포트 정규화 입력)."""
    row = SNAPSHOT[title]
    return {
        "title": title,
        "revisions": [{"revid": row["revid"], "slots": {"main": {"content": row["wikitext"]}}}],
        "pageprops": {"infoboxes": row["infoboxes"]},
    }


@dataclass
class SnapshotWikiClient:
    """httpx.Client 대역 — 스냅샷 회차로 `categorymembers`·`titles` 질의에 응답한다.

    실 응답과 같은 형태(`formatversion=2`)만 돌려준다: 카테고리 멤버는 제목 목록, 페이지 질의는
    `revisions`(위키텍스트) + `pageprops`(렌더 인포박스 JSON 문자열).
    """

    titles: tuple[str, ...] = tuple(SNAPSHOT)
    requests: list[dict[str, Any]] = field(default_factory=list)

    def request(self, method, url, *, params=None, json=None, data=None, headers=None, timeout=None):
        self.requests.append({"method": method, "url": url, "params": dict(params or {})})
        params = params or {}
        if params.get("list") == "categorymembers":
            body = {"query": {"categorymembers": [{"title": t} for t in self.titles]}}
        elif params.get("list") == "allpages":
            body = {"query": {"allpages": []}}  # 폴백 미채택(카테고리가 더 많다)
        elif params.get("titles"):
            requested = str(params["titles"]).split("|")
            pages = [snapshot_page(t) for t in requested if t in SNAPSHOT]
            if MUSIC_PAGE in requested:
                pages.append(music_snapshot_page())
            body = {"query": {"redirects": [], "pages": pages}}
        else:
            body = {}
        return _FakeHttpxResponse(200, body)

    def close(self) -> None:
        return None


@dataclass
class _FakeHttpxResponse:
    status_code: int
    payload: Any

    def json(self) -> Any:
        return self.payload

    @property
    def text(self) -> str:
        return ""


def snapshot_session(client: SnapshotWikiClient | None = None) -> HttpSession:
    """스냅샷 클라이언트를 물린 `HttpSession`(지연·재시도 대기 0)."""
    return HttpSession(
        timeout_seconds=1.0,
        max_retries=2,
        retry_base_seconds=0.0,
        rate_limiter=RateLimiter(),
        sleeper=lambda _s: None,
        _client=client or SnapshotWikiClient(),
    )
