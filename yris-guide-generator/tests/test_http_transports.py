"""실 HTTP 트랜스포트 — 인증·엔드포인트·정규화·재시도 규율(실 네트워크 0, 페이크 클라이언트).

프로브 실증(2026-07-29)으로 고정된 인증 형태를 코드에서 유지하는지 본다: TMDB v4 Bearer · YouTube
`key=` 파라미터 · Subs 헤더(Bearer 없음) · Spotify Client Credentials 토큰 캐시. 정규화는 어댑터가
기대하는 형태(픽스처 트랜스포트가 지켜 온 계약)와 어긋나지 않는지 본다.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any

import pytest
from adapters.http import HttpSession, RateLimiter
from adapters.http_anilist import AniListTransport
from adapters.http_fandom import (
    FandomTransport,
    _clean_wiki_value,
    _infobox_fields,
    _infobox_songs,
    _is_filler_value,
    _plain_text,
    _plot_prose,
    _wikitext_infobox_fields,
)
from adapters.http_links import SpotifyTransport, YoutubeTransport
from adapters.http_roster import KoWikipediaHttpFetcher
from adapters.http_subtitle import parse_subtitle, parse_subtitle_cues, parse_subtitle_lines
from adapters.http_tmdb import TmdbTransport
from adapters.ko_wikipedia import RateLimited

from tests.support.fandom_snapshots import (
    ONEPIECE_HOST,
    SNAPSHOT,
    snapshot_page,
    snapshot_session,
)
from tests.support.multipart_wiki import (
    PART1_EP1_PLOT,
    SBR_PLOT,
    SBR_TITLE,
    MultipartWikiClient,
    multipart_wiki_session,
)
from tests.support.shared_wiki import SharedWikiClient, shared_wiki_session


@dataclass
class _Response:
    status_code: int
    payload: Any = None
    text: str = ""
    content: bytes = b""

    def json(self) -> Any:
        if self.payload is None:
            msg = "not json"
            raise ValueError(msg)
        return self.payload


@dataclass
class _FakeClient:
    """httpx.Client 대역 — (method, url) 규칙으로 응답을 고르고 요청을 기록한다."""

    routes: dict[str, _Response] = field(default_factory=dict)
    default: _Response = field(default_factory=lambda: _Response(200, {}))
    requests: list[dict[str, Any]] = field(default_factory=list)

    def request(self, method, url, *, params=None, json=None, data=None, headers=None, timeout=None):
        self.requests.append(
            {
                "method": method,
                "url": url,
                "params": params,
                "json": json,
                "data": data,
                "headers": headers,
            }
        )
        for marker, response in self.routes.items():
            if marker in url:
                return response
        return self.default

    def close(self) -> None:
        return None


class _FakeTimeout(Exception):
    """httpx 타임아웃 계열 대역 — 실 클라이언트를 만들지 않는 세션에도 같은 자격을 세운다."""


def _session(client: _FakeClient) -> HttpSession:
    return HttpSession(
        timeout_seconds=1.0,
        max_retries=2,
        retry_base_seconds=0.0,
        rate_limiter=RateLimiter(),
        sleeper=lambda _s: None,
        _client=client,
        _timeout_error=_FakeTimeout,
    )


# ── 세션 규율 ────────────────────────────────────────────────────────
def test_every_request_identifies_the_client() -> None:
    """MediaWiki는 식별 없는 클라이언트를 차단한다 — User-Agent는 선택이 아니다."""
    client = _FakeClient()
    _session(client).get("https://example.test/api.php")
    assert "yris-guide-generator" in client.requests[0]["headers"]["User-Agent"]


def test_rate_limited_get_is_retried() -> None:
    @dataclass
    class _Flaky(_FakeClient):
        def request(self, *args, **kwargs):
            super().request(*args, **kwargs)
            return _Response(200, {"ok": True}) if len(self.requests) > 1 else _Response(429, {})

    client = _Flaky()
    response = _session(client).get("https://example.test/x")
    assert response.status == 200
    assert len(client.requests) == 2


def test_read_request_that_times_out_is_retried_like_a_rate_limited_one() -> None:
    """과부하는 503으로도 오고 응답 지연으로도 온다 — 앞쪽만 재시도하면 뒤쪽이 잡을 통째로 막는다.

    실측: 회차 목록 조회가 정상일 때 20초라 30초 상한과 여유가 얇고, 한 번 넘기면 온보딩이 collect
    계획 단계에서 끝났다(연속 3회). 재시도가 없으니 「느린 한 번」이 곧 「실패한 잡」이었다.
    """

    @dataclass
    class _Slow(_FakeClient):
        def request(self, *args, **kwargs):
            super().request(*args, **kwargs)
            if len(self.requests) == 1:
                raise _FakeTimeout("read timeout")
            return _Response(200, {"ok": True})

    client = _Slow()
    response = _session(client).get("https://example.test/x")
    assert response.status == 200
    assert len(client.requests) == 2


def test_a_source_that_keeps_timing_out_is_promoted_instead_of_reported_empty() -> None:
    """잔여 횟수를 소진하면 승격한다 — 삼키면 빈 축이 성공으로 보고된다(빈 데이터 성공 금지)."""

    @dataclass
    class _Dead(_FakeClient):
        def request(self, *args, **kwargs):
            super().request(*args, **kwargs)
            raise _FakeTimeout("read timeout")

    client = _Dead()
    with pytest.raises(_FakeTimeout):
        _session(client).get("https://example.test/x")
    assert len(client.requests) == 3  # 첫 시도 + max_retries


def test_write_shaped_post_that_times_out_is_not_retried() -> None:
    """타임아웃 재시도 자격은 status 재시도와 **같은 조건**이다 — 쓰기 POST는 중복 발화하지 않는다.

    타임아웃은 「응답을 못 받았다」이지 「서버가 안 받았다」가 아니라, 여기서 다시 쏘면 토큰 발급 같은
    부작용이 두 번 일어날 수 있다.
    """

    @dataclass
    class _Slow(_FakeClient):
        def request(self, *args, **kwargs):
            super().request(*args, **kwargs)
            raise _FakeTimeout("read timeout")

    client = _Slow()
    with pytest.raises(_FakeTimeout):
        _session(client).post("https://example.test/token", form={"grant_type": "x"})
    assert len(client.requests) == 1


def test_write_shaped_post_is_not_retried() -> None:
    """쓰기 가능성이 있는 POST의 재전송은 중복 부작용이다 — opt-in한 읽기 질의만 재시도한다."""
    client = _FakeClient(default=_Response(503, {}))
    response = _session(client).post("https://example.test/token", form={"grant_type": "x"})
    assert response.status == 503
    assert len(client.requests) == 1


def test_rate_limiter_enforces_the_minimum_interval() -> None:
    slept: list[float] = []
    clock = iter([0.0, 0.1, 0.67])
    limiter = RateLimiter(
        min_interval_seconds=0.67, monotonic=lambda: next(clock), sleeper=slept.append
    )
    limiter.wait()
    limiter.wait()
    assert slept and slept[0] == pytest.approx(0.57, abs=0.01)


# ── Fandom ───────────────────────────────────────────────────────────
_EPISODE_WIKITEXT = """
{{Infobox Episode
|number = 1
|air date = 2019-04-06
|chapters = 1-3
}}
== Plot ==
[[Tanjiro]] returns home and finds his family [[File:x.png|thumb]] attacked.
<ref>note</ref>

== Trivia ==
Nothing.
"""


def _fandom_client() -> _FakeClient:
    return _FakeClient(
        routes={
            "api.php": _Response(200, {}),
        }
    )


def test_fandom_discovery_normalizes_pages_for_the_adapter() -> None:
    """어댑터가 기대하는 엔트리 형태(번호·시즌·리비전·방영일·리다이렉트)로 정규화한다."""

    @dataclass
    class _Wiki(_FakeClient):
        def request(self, method, url, *, params=None, **kwargs):
            super().request(method, url, params=params, **kwargs)
            if params.get("list") == "categorymembers":
                return _Response(
                    200, {"query": {"categorymembers": [{"title": "Episode 1"}]}}
                )
            return _Response(
                200,
                {
                    "query": {
                        "redirects": [],
                        "pages": [
                            {
                                "title": "Episode 1",
                                "revisions": [
                                    {"revid": 4242, "slots": {"main": {"content": _EPISODE_WIKITEXT}}}
                                ],
                                "pageprops": {"season": "1"},
                            }
                        ],
                    }
                },
            )

    client = _Wiki()
    transport = FandomTransport(session=_session(client), wiki_host="kimetsu-no-yaiba.fandom.com")
    body = transport.request("episodes_category", {}).body

    assert body["pages"] == [
        {
            "title": "Episode 1",
            # 두 축을 분리해 싣는다 — 제목의 통산 후보와 인포박스 번호 후보. 어느 쪽이 그 위키의
            # 통산 축인지는 발견 캐시가 작품 전체 분포를 보고 정한다(한 페이지로는 안 갈린다).
            "raw_number": "1",
            "raw_in_season_number": "1",
            "season": 1,
            "revision": "4242",
            "is_redirect": False,
            "air_date": "2019-04-06",
            "episode_title": None,  # 이 픽스처엔 원제 필드가 없다(축은 있고 값은 결손)
            "series": None,  # series 칸 없는 위키(운영 작품 전부) — 작품 선택이 끼어들지 않는다
        }
    ]


_PER_SEASON_PAGES = [
    ("To You, in 2000 Years", "1", "1"),
    ("That Day", "2", "1"),
    ("Beast Titan (Episode)", "1", "2"),
    ("I'm Home (Episode)", "2", "2"),
]


def _per_season_wiki_client(cls_base):
    """제목에 번호가 없고 인포박스가 시즌마다 1부터 다시 세는 위키(진격의 거인 유형)."""

    @dataclass
    class _Wiki(cls_base):
        def request(self, method, url, *, params=None, **kwargs):
            super().request(method, url, params=params, **kwargs)
            if params.get("list") == "categorymembers":
                return _Response(
                    200,
                    {"query": {"categorymembers": [{"title": t} for t, _, _ in _PER_SEASON_PAGES]}},
                )
            if params.get("list") == "allpages":
                return _Response(200, {"query": {"allpages": []}})
            return _Response(
                200,
                {
                    "query": {
                        "redirects": [],
                        "pages": [
                            {
                                "title": title,
                                "revisions": [
                                    {
                                        "revid": 100 + index,
                                        "slots": {
                                            "main": {
                                                "content": (
                                                    "{{Infobox Episode\n"
                                                    f"|number = {number}\n"
                                                    "|air date = 2013-04-07\n}}\n"
                                                    "== Plot ==\nSomething happens.\n"
                                                )
                                            }
                                        },
                                    }
                                ],
                                "pageprops": {"season": season},
                            }
                            for index, (title, number, season) in enumerate(_PER_SEASON_PAGES)
                        ],
                    }
                },
            )

    return _Wiki


def test_the_axis_path_receives_absolute_numbers_not_just_title_numbers() -> None:
    """축을 만드는 경로가 번호 확정을 지나야 한다 — 캐시에만 걸면 축이 그 자리를 안 지난다.

    어댑터의 회차 발견은 `request("episodes_category")`/`request("allpages")`로 전송 핸들러를 직접
    부르고, 줄거리·필러·회차곡만 `_discover()` 캐시를 쓴다. 확정을 캐시 쪽에만 걸었더니 운영 발주에서
    시즌별로 세는 위키의 축이 **제목 번호 1건**으로 쪼그라들었다(진격의 거인 110페이지 중 109가
    무번호 제외, 축 1행). 그래서 두 요청 kind가 내보내는 엔트리를 직접 단정한다.
    """
    transport = FandomTransport(
        session=_session(_per_season_wiki_client(_FakeClient)()),
        wiki_host="attackontitan.fandom.com",
    )
    numbers = {
        page["title"]: page["raw_number"]
        for page in transport.request("episodes_category", {}).body["pages"]
    }
    # 1기 길이 2 → 2기 1화가 통산 3. 제목엔 번호가 없으므로 인포박스 축 + 시즌 오프셋이다.
    assert numbers == {
        "To You, in 2000 Years": "1",
        "That Day": "2",
        "Beast Titan (Episode)": "3",
        "I'm Home (Episode)": "4",
    }


def test_the_cache_and_the_axis_path_agree_on_every_number() -> None:
    """`_discover()` 캐시와 축 경로가 같은 엔트리를 본다 — 두 축이 갈리면 줄거리가 남의 회차로 간다."""
    transport = FandomTransport(
        session=_session(_per_season_wiki_client(_FakeClient)()),
        wiki_host="attackontitan.fandom.com",
    )
    from_axis = transport.request("episodes_category", {}).body["pages"]
    assert transport._discover() == from_axis


def test_fandom_discovery_follows_the_continue_token_across_pages() -> None:
    """500건 상한 절단 방지(원피스 실측 — 알파벳순 485건에서 잘려 회차 축 결번 687) — `continue`
    토큰 전량을 다음 요청에 되실어 카테고리 전체를 걷는다."""

    @dataclass
    class _PagedWiki(_FakeClient):
        def request(self, method, url, *, params=None, **kwargs):
            super().request(method, url, params=params, **kwargs)
            if params.get("list") == "categorymembers":
                if params.get("cmcontinue") == "page|2":
                    return _Response(
                        200, {"query": {"categorymembers": [{"title": "Episode 2"}]}}
                    )
                return _Response(
                    200,
                    {
                        "query": {"categorymembers": [{"title": "Episode 1"}]},
                        "continue": {"cmcontinue": "page|2", "continue": "-||"},
                    },
                )
            titles = (params.get("titles") or "").split("|")
            return _Response(
                200,
                {
                    "query": {
                        "redirects": [],
                        "pages": [
                            {"title": t, "revisions": [{"revid": 1, "slots": {"main": {"content": ""}}}]}
                            for t in titles
                        ],
                    }
                },
            )

    transport = FandomTransport(session=_session(_PagedWiki()), wiki_host="onepiece.fandom.com")
    body = transport.request("episodes_category", {}).body
    assert [p["title"] for p in body["pages"]] == ["Episode 1", "Episode 2"]


def _named_category_wiki(fixed: dict[str, list[str]]):
    """고정 이름 회차 카테고리 구성원을 `fixed`로 주는 위키 — 그 밖의 카테고리는 이름이 작품명이다."""

    @dataclass
    class _Wiki(_FakeClient):
        def request(self, method, url, *, params=None, **kwargs):
            super().request(method, url, params=params, **kwargs)
            if params.get("list") == "allcategories":
                return _Response(
                    200,
                    {
                        "query": {
                            "allcategories": [
                                {"category": "Characters"},
                                {"category": "Cyberpunk Edgerunners episodes"},
                                {"category": "Episodes"},
                                {"category": "Episode guides"},  # 「episodes」로 끝나지 않는다
                            ]
                        }
                    },
                )
            if params.get("list") == "categorymembers":
                members = {
                    "Category:Cyberpunk Edgerunners episodes": ["Let You Down", "Like A Boy"],
                    **fixed,
                }.get(params["cmtitle"], [])
                return _Response(200, {"query": {"categorymembers": [{"title": t} for t in members]}})
            titles = (params.get("titles") or "").split("|")
            return _Response(
                200,
                {
                    "query": {
                        "redirects": [],
                        "pages": [
                            {
                                "title": t,
                                "revisions": [
                                    {
                                        "revid": 1,
                                        "slots": {
                                            "main": {"content": f"{{{{Infobox Episode\n|episode = {n}\n}}}}"}
                                        },
                                    }
                                ],
                            }
                            for n, t in enumerate(titles, start=1)
                        ],
                    }
                },
            )

    return _Wiki()


def test_fandom_discovery_falls_back_to_a_category_named_after_the_show() -> None:
    """고정 이름 회차 카테고리가 비면 이름이 「episodes」로 끝나는 카테고리를 쓴다(엣지러너 실측 — 축 0행)."""
    client = _named_category_wiki({})
    transport = FandomTransport(session=_session(client), wiki_host="cyberpunk.fandom.com")

    pages = transport.request("episodes_category", {}).body["pages"]
    transport._discover()  # 캐시 경로도 같은 발견을 탄다

    assert [p["title"] for p in pages] == ["Let You Down", "Like A Boy"]
    scans = [r for r in client.requests if (r["params"] or {}).get("list") == "allcategories"]
    assert len(scans) == 1  # 카테고리 전수 열거는 런에서 한 번만


def test_fandom_discovery_never_scans_categories_when_a_fixed_name_has_members() -> None:
    """고정 이름이 결과를 내는 위키(운영 작품 전부)는 종전 발견 집합 그대로 — 카테고리 열거를 하지 않는다."""
    client = _named_category_wiki({"Category:Episodes": ["Episode 1"]})
    transport = FandomTransport(session=_session(client), wiki_host="x.fandom.com")

    pages = transport.request("episodes_category", {}).body["pages"]

    assert [p["title"] for p in pages] == ["Episode 1"]
    assert not [r for r in client.requests if (r["params"] or {}).get("list") == "allcategories"]


def test_fandom_unknown_kind_is_not_a_silent_empty_success() -> None:
    """미지원 kind를 빈 성공으로 돌려주면 어댑터가 '데이터 없음'으로 읽는다(조용한 0 금지)."""
    transport = FandomTransport(session=_session(_FakeClient()), wiki_host="x.fandom.com")
    assert transport.request("nope", {}).status != 200


def test_infobox_fields_are_extracted_case_insensitively() -> None:
    fields = _wikitext_infobox_fields(_EPISODE_WIKITEXT)
    assert fields["air date"] == "2019-04-06"
    assert fields["chapters"] == "1-3"


def test_infobox_fields_with_indented_params_are_extracted() -> None:
    """파라미터 줄 앞 공백·탭을 허용한다 — 블리치 위키 일부 문서(205·216화 등)가 틀을 들여 쓴다.

    `\\n|`로만 나누면 파라미터를 하나도 못 읽어 회차 번호가 빠지고, 축에 갭이 생겨 수집이 차단된다.
    """
    wikitext = (
        "{{Template:Bleach Wiki:Episode Template\n"
        "       |title           = {{PAGENAME}}\n"
        "       |episodenumber   = 205\n"
        "\t|chapters        = None\n"
        "       }}\n"
    )
    fields = _wikitext_infobox_fields(wikitext)
    assert fields["episodenumber"] == "205"
    assert fields["chapters"] == "None"


# ── Fandom 렌더 인포박스 소싱(실 응답 스냅샷) ─────────────────
def _snapshot_entries() -> dict[str, dict[str, object]]:
    transport = FandomTransport(session=snapshot_session(), wiki_host=ONEPIECE_HOST)
    body = transport.request("episodes_category", {}).body
    return {str(p["title"]): p for p in body["pages"]}


def test_onepiece_wikitext_infobox_alone_has_no_air_date_or_season() -> None:
    """실패의 원인 실증 — 원피스 회차 틀 위키텍스트엔 방영일·시즌 파라미터가 **아예 없다**.

    파서를 `{{Episode Box}}`까지 확장해도 위키텍스트만으로는 두 값이 나오지 않는다(틀이 렌더 시점에
    만든다). 이 단정이 초록인 채로 아래 소싱 테스트가 값을 얻는다 = 렌더 JSON이 유일 원천이라는 뜻.
    """
    params = _wikitext_infobox_fields(SNAPSHOT["Episode 1"]["wikitext"])
    assert params  # 틀 이름 확장으로 파라미터 자체는 잡힌다(하드코딩 '{{infobox'는 0개였다)
    assert "airdate" not in params
    assert "air date" not in params
    assert "season" not in params


def test_onepiece_render_infobox_sources_air_date_season_and_episode_title() -> None:
    """ — 렌더 `pageprops.infoboxes`에서 방영일(자연어)·시즌·회차 원제를 축에 싣는다."""
    entry = _snapshot_entries()["Episode 1"]
    assert entry["air_date"] == "1999-10-20"  # "October 20, 1999" 자연어 파싱
    assert entry["season"] == 1
    assert entry["episode_title"] == "I'm Luffy! The Man Who Will Become the Pirate King!"
    assert entry["title"] == "Episode 1"  # 페이지 제목은 별도 축으로 유지된다


def test_render_air_date_ignores_dub_and_remaster_rows_with_the_same_label() -> None:
    """같은 라벨의 영어권·리마스터 방영일을 집어 오지 않는다(정확 일치 + source 우선).

    실측 원피스 1화는 라벨 `Airdate`가 3개다 — 일본(1999-10-20)·4Kids(2004-09-18)·Funimation(2008).
    리마스터(`Airdate_RM` = 2012-04-07)도 라벨이 `Remaster Airdate`로 붙어 있다.
    """
    entry = _snapshot_entries()["Episode 1"]
    assert entry["air_date"] not in {"2004-09-18", "2008-05-27", "2012-04-07"}


def test_render_season_falls_back_to_none_instead_of_another_release_axis() -> None:
    """오시즌 차단 — 일본 시즌 행이 없는 회차는 None이다(라벨이 같은 `funiSeason`을 쓰지 않는다).

    실측 원피스 747화: 일본 시즌 행 부재 + `funiSeason`(12)의 라벨이 `Season`. 라벨 폴백을 허용하면
    그 회차 시즌이 조용히 12로 박힌다 — 결손은 축 정규화가 보간·폴백 큐로 받는다(게이팅 사고 회피).
    """
    entries = _snapshot_entries()
    assert entries["Episode 196"]["season"] == 7  # 일본 시즌 행 보유분은 그대로 확보
    assert entries["Episode 747"]["season"] is None


def test_render_infobox_revives_the_filler_adapted_from_channel() -> None:
    """필러 인포박스 채널(②)이 파라미터에 닿는다 — 위키텍스트 전용 조회에선 빈 맵이었다.

    값은 원피스에서 공백이 아니라 **리터럴 "Filler"**다(196화) — 판정식을 「공백 또는
    리터럴 Filler」로 확장해 이 표기가 필러 신호로 읽힌다(아래 채널 왕복 테스트가 그 실효).
    """
    page = snapshot_page("Episode 196")
    page["wikitext"] = SNAPSHOT["Episode 196"]["wikitext"]
    fields = _infobox_fields(page).merged()
    assert fields["chapters"] == "Filler"  # 채널이 읽는 키에 값이 실린다(이전: 키 자체가 없었다)
    assert _is_filler_value(fields["chapters"])  # — 리터럴 표기가 필러 신호다


def test_literal_filler_value_counts_but_derived_markings_do_not() -> None:
    """ 판정 경계 — 공백·리터럴 Filler(장식 무시)만 신호, 파생·연동 표기는 캐논 유지.

    과확정 방향(정규 회차를 필러로 오분류)이 게시 공백이라, 정확 일치 밖은 전부 세지 않는다 —
    "Filler Arc"류·극장판 연동("[[Film Z]] Prologue" — 원피스 575화 실측)은 카테고리 채널이
    신호를 내면 채널 불일치 큐로 간다(승자 발명 금지).
    """
    assert _is_filler_value("")
    assert _is_filler_value("   ")
    assert _is_filler_value("Filler")
    assert _is_filler_value("filler")
    assert _is_filler_value("[[Filler]]")
    assert not _is_filler_value("Filler Arc")
    assert not _is_filler_value("[[Film Z]] Prologue")
    assert not _is_filler_value("1-3")
    assert not _is_filler_value("Chapter 597")


def test_filler_channel_flags_the_literal_filler_episode_but_not_canon() -> None:
    """채널 ② 왕복(실 응답 스냅샷) — 리터럴 Filler 회차만 후보, 파라미터 없는 캐논은 비후보.

    종전 판정식(공백만)은 이 스냅샷에서 후보 0건이었다 — 원피스 필러가 전량 캐논으로 읽히던
    재검수 실측의 직접 재현·해소다.
    """
    transport = FandomTransport(session=snapshot_session(), wiki_host=ONEPIECE_HOST)
    body = transport.request("filler_infobox", {}).body
    assert body["ordinals"] == [196]  # 1화(파라미터 부재)·747화는 후보가 아니다


# 아래 곡 칸 마크업은 실측 렌더(2026-08-20)를 줄인 것이다 — 위키가 두 형태로 렌더하고
# 칸 이름도 갈린다는 사실이 이 축의 전부라서, 그 두 축을 그대로 보존한다.
_VERTICAL_SONGS = """
<section class="pi-item pi-group pi-border-color">
<h2 class="pi-item pi-header">Themes</h2>
<div class="pi-item pi-data pi-item-spacing pi-border-color" data-source="Opening">
<h3 class="pi-data-label pi-secondary-font">Opening</h3>
<div class="pi-data-value pi-font"><a href="/wiki/F">Feuerroter Pfeil und Bogen</a></div>
</div>
<div class="pi-item pi-data pi-item-spacing pi-border-color" data-source="Ending">
<h3 class="pi-data-label pi-secondary-font">Ending</h3>
<div class="pi-data-value pi-font"><a href="/wiki/U">Utsukushiki Zankoku na Sekai</a></div>
</div>
</section>
"""

_HORIZONTAL_SONGS = """
<table class="pi-horizontal-group">
<tr><th class="pi-header" data-source="Opening">Opening</th>
<th class="pi-header" data-source="Ending">Ending</th></tr>
<tr><td class="pi-horizontal-group-item" data-source="Opening">&quot; We Are! &quot;</td>
<td class="pi-horizontal-group-item" data-source="Ending">&quot; Memories &quot;</td></tr>
</table>
"""


# 구식 위키테이블(`data-source` 없음) — 실측 블리치. 라벨 셀 다음 칸이 값이다.
_LEGACY_TABLE = """
<table class="infobox">
<tr><th colspan="2">Theme Music</th></tr>
<tr><td style="background:#000"><b>Opening</b> </td> <td><a href="/wiki/R">Rolling Star</a> </td></tr>
<tr><td style="background:#000"><b>Ending</b> </td> <td><a href="/wiki/B">Baby It's You</a> </td></tr>
</table>
"""

# 두 글자 약어로 곡을 싣는 위키 — 실측 오버로드.
_ABBREVIATED = """
<div class="pi-item pi-data" data-source="OP"><div class="pi-data-value">Clattanoia</div></div>
<div class="pi-item pi-data" data-source="ED"><div class="pi-data-value">L.L.L.</div></div>
"""

# 같은 두 글자가 연출·작화감독을 뜻하는 위키 — 실측 원피스(`Ed`는 곡이 아니다).
_DIRECTOR_ABBREVIATIONS = """
<div class="pi-item pi-data" data-source="Ad"><div class="pi-data-value">Masayuki Takagi</div></div>
<div class="pi-item pi-data" data-source="Ed"><div class="pi-data-value">Munehisa Sakai</div></div>
"""


def test_infobox_songs_read_the_legacy_label_and_value_table() -> None:
    """`data-source`가 없는 구식 틀은 라벨 칸 다음이 값이다 — 실측 블리치."""
    assert _infobox_songs(_LEGACY_TABLE) == [
        {"kind": "OP", "title": "Rolling Star"},
        {"kind": "ED", "title": "Baby It's You"},
    ]


def test_infobox_songs_read_two_letter_abbreviations_when_spelled_out_fields_are_absent() -> None:
    """풀네임 칸이 없는 위키는 약어로 싣는다 — 실측 오버로드 `OP`·`ED`."""
    assert _infobox_songs(_ABBREVIATED) == [
        {"kind": "OP", "title": "Clattanoia"},
        {"kind": "ED", "title": "L.L.L."},
    ]


def test_lowercase_two_letter_fields_are_staff_credits_not_songs() -> None:
    """`Ed`·`Ad`는 곡이 아니라 연출·작화감독이다(실측 원피스) — 약어는 대문자만 곡으로 본다."""
    assert _infobox_songs(_DIRECTOR_ABBREVIATIONS) == []


def test_spelled_out_fields_win_over_the_weaker_fallbacks() -> None:
    """폴백은 풀네임 칸이 못 채운 종류만 받는다 — 문면·약어 대조가 속성 대조를 이기지 않는다."""
    assert _infobox_songs(_VERTICAL_SONGS + _LEGACY_TABLE + _ABBREVIATED) == [
        {"kind": "OP", "title": "Feuerroter Pfeil und Bogen"},
        {"kind": "ED", "title": "Utsukushiki Zankoku na Sekai"},
    ]


def test_infobox_songs_read_the_vertical_item_layout_not_just_the_table() -> None:
    """세로 항목(`pi-data` + `pi-data-value`)에서 곡을 읽는다 — 실측 진격의 거인 형태."""
    assert _infobox_songs(_VERTICAL_SONGS) == [
        {"kind": "OP", "title": "Feuerroter Pfeil und Bogen"},
        {"kind": "ED", "title": "Utsukushiki Zankoku na Sekai"},
    ]


def test_infobox_songs_never_carry_the_field_label_as_the_title() -> None:
    """라벨(`pi-data-label`·`<th>`)은 곡명이 아니다 — 두 형태 모두에서 값 칸만 싣는다."""
    for html in (_VERTICAL_SONGS, _HORIZONTAL_SONGS):
        assert [s["title"] for s in _infobox_songs(html)] != ["Opening", "Ending"]


def test_infobox_songs_strip_the_quotes_and_the_padding_inside_them() -> None:
    """따옴표로 감싼 위키(원피스·봇치 더 록)의 안쪽 공백까지 벗긴다 — 링크 질의가 그 값으로 나간다."""
    assert _infobox_songs(_HORIZONTAL_SONGS) == [
        {"kind": "OP", "title": "We Are!"},
        {"kind": "ED", "title": "Memories"},
    ]


@pytest.mark.parametrize(
    ("source_op", "source_ed"),
    [("Opening", "Ending"), ("opening", "ending"), ("opening song", "ending song")],
    ids=["attackontitan", "bocchi", "jujutsu-kaisen"],
)
def test_infobox_song_field_names_vary_by_wiki_but_mean_the_same_axis(
    source_op: str, source_ed: str
) -> None:
    """칸 이름 변형(대소문자·'song' 접미)을 같은 종류로 읽는다 — 실측 3형태."""
    html = _VERTICAL_SONGS.replace('data-source="Opening"', f'data-source="{source_op}"').replace(
        'data-source="Ending"', f'data-source="{source_ed}"'
    )
    assert [s["kind"] for s in _infobox_songs(html)] == ["OP", "ED"]


@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("great escape (modified animation)", "great escape"),
        ("Shock (partial animation)", "Shock"),
        ("Akuma no Ko (Instrumental) (music only)", "Akuma no Ko (Instrumental)"),
        ("Zankoku na Tenshi no These (TV Size)", "Zankoku na Tenshi no These (TV Size)"),
    ],
    ids=["modified", "partial", "instrumental-kept", "track-variant-kept"],
)
def test_video_notes_are_stripped_but_track_variants_are_kept(raw: str, expected: str) -> None:
    """영상만 다른 회차의 주석은 벗기고 다른 녹음을 뜻하는 표기는 남긴다.

    벗기지 않으면 같은 곡이 표기마다 다른 곡이 되어 구간이 쪼개진다(실측 진격의 거인 25화).
    반대로 다 벗기면 실제로 다른 트랙이 본곡에 흡수돼 없는 사실을 말하게 된다.
    """
    html = _VERTICAL_SONGS.replace(
        '<a href="/wiki/U">Utsukushiki Zankoku na Sekai</a>', raw
    )
    assert [s["title"] for s in _infobox_songs(html) if s["kind"] == "ED"] == [expected]


@pytest.mark.parametrize("marker", ["N/A", "None", "—", "TBA"], ids=["na", "none", "dash", "tba"])
def test_infobox_song_absence_markers_are_not_song_titles(marker: str) -> None:
    """곡 없는 회차의 부재 표기는 곡명이 아니다 — 실측 진격의 거인 38화 엔딩 `N/A`."""
    html = _VERTICAL_SONGS.replace(
        '<a href="/wiki/U">Utsukushiki Zankoku na Sekai</a>', marker
    )
    assert [s["kind"] for s in _infobox_songs(html)] == ["OP"]


def test_infobox_without_a_song_field_is_an_empty_list_not_a_failure() -> None:
    """곡 칸 없는 위키는 정상이다(실측 스파이 패밀리) — 빈 목록으로 올린다."""
    html = '<div class="pi-item pi-data" data-source="Screenplay">'
    html += '<div class="pi-data-value">Tomomi Kawaguchi</div></div>'
    assert _infobox_songs(html) == []


# 곡 칸 값을 세 경로(세로 항목·가로 그룹·구식 라벨 표)에 그대로 싣는 틀 — 곡명 정리는 경로마다 같아야 한다.
_SONG_LAYOUTS = {
    "vertical": (
        '<div class="pi-item pi-data" data-source="opening"><h3 class="pi-data-label">Opening Theme</h3>'
        '<div class="pi-data-value pi-font">{op}</div></div>'
        '<div class="pi-item pi-data" data-source="ending"><h3 class="pi-data-label">Ending Theme</h3>'
        '<div class="pi-data-value pi-font">{ed}</div></div>'
    ),
    "horizontal": (
        '<table class="pi-horizontal-group"><tr>'
        '<td class="pi-horizontal-group-item" data-source="Opening">{op}</td>'
        '<td class="pi-horizontal-group-item" data-source="Ending">{ed}</td></tr></table>'
    ),
    "legacy": (
        '<table class="infobox"><tr><td><b>Opening</b></td><td>{op}</td></tr>'
        "<tr><td><b>Ending</b></td><td>{ed}</td></tr></table>"
    ),
}

# 나 혼자만 레벨업 13화 실측 렌더(2026-10-13) 곡 칸 원문 — 위키텍스트가 깨져 칸 한가운데서 단락이 열리고
# 가수와 곡명이 `<br />`로 갈린다(13~20화 공통). 21~24화는 같은 곡을 한 줄로 싣는다(22화).
_SOLO_LEVELING_EP13_OP = (
    'LiSa ft. Felix of<p>Stray Kids<br /><a href="/wiki/ReawakeR" title="ReawakeR">ReawakeR</a></p>'
)
_SOLO_LEVELING_EP13_ED = (
    'TK from<p>Ling Tosite Sigure -<br /><a href="/wiki/UN-APEX" title="UN-APEX">UN-APEX</a></p>'
)
_SOLO_LEVELING_EP22_OP = (
    'LiSa ft. Felix of Stray Kids - <a href="/wiki/ReawakeR" title="ReawakeR">ReawakeR</a>'
)
_SOLO_LEVELING_EP22_ED = (
    'TK from Ling Tosite Sigure - <a href="/wiki/UN-APEX" title="UN-APEX">UN-APEX</a>'
)
_SOLO_LEVELING_SONGS = [
    {"kind": "OP", "title": "LiSa ft. Felix of Stray Kids - ReawakeR"},
    {"kind": "ED", "title": "TK from Ling Tosite Sigure - UN-APEX"},
]
# 같은 위키 1~12화 실측 렌더(2026-10-13) 오프닝 칸 — 칸 안에서 단락이 열리지만 줄바꿈은 없고 NBSP가 있다.
_SOLO_LEVELING_EP1_OP = (
    'SawanoHiroyuki[nZk]&#160;: <p>TOMORROW X TOGETHER - <a href="/wiki/LEveL" title="LEveL">LEveL</a></p>'
)

# 단락이 열리지 않은 칸의 `<br>` 실측 렌더(2026-10-13) — 버전 표기(원피스 특별 편집판 1화)·곡 나열
# (원피스 1028화)·곡 문서 링크 둘(리제로 85화 엔딩)·링크 뒤 주석(죠죠 「Young Caesar」 엔딩).
_ONE_PIECE_SPECIAL_EP1_OP = (
    '<a href="/wiki/We_Go!#Straw_Hat_Version" title="We Go!">We Go!<br />~Straw Hat Pirates Ver.~</a>'
)
_ONE_PIECE_EP1028_OP = (
    '<a href="/wiki/New_Genesis" title="New Genesis">New Genesis</a> (Japanese Broadcast);<br />'
    '<a href="/wiki/PAINT" title="PAINT">PAINT</a> (Simulcast)'
)
_REZERO_EP85_ED = (
    '<a href="/wiki/Redo" title="Redo">Redo</a><br />'
    '<a href="/wiki/Ender_Ember" title="Ender Ember">Ender Ember</a>'
)
_JOJO_YOUNG_CAESAR_ED = (
    '<a href="/wiki/Il_mare_eterno_nella_mia_anima_(Song)" title="Il mare eterno nella mia anima (Song)">'
    "Il mare eterno nella mia anima</a> <small> (Final scene)</small><br />"
    '<a href="/wiki/Roundabout" title="Roundabout">Roundabout</a> <small> (Ending)</small>'
)


@pytest.mark.parametrize("layout", list(_SONG_LAYOUTS), ids=list(_SONG_LAYOUTS))
def test_infobox_songs_rejoin_a_cell_broken_by_paragraph_and_line_break_into_the_one_line_spelling(
    layout: str,
) -> None:
    """깨진 회차의 곡명이 정상 회차와 글자까지 같다 — 곡명이 곡 자산의 행 정체라 한 글자만 달라도 두 행이다.

    종전엔 여는 `<p>`를 붙여 지우고 `<br>`을 개행으로 남겨 「LiSa ft. Felix ofStray Kids」 뒤에 개행과
    곡명이 붙은 값이 새 행으로 실렸다. 앞 조각이 이미 대시로 끝나면(엔딩) 대시를 겹치지 않는다.
    """
    broken = _SONG_LAYOUTS[layout].format(op=_SOLO_LEVELING_EP13_OP, ed=_SOLO_LEVELING_EP13_ED)
    one_line = _SONG_LAYOUTS[layout].format(op=_SOLO_LEVELING_EP22_OP, ed=_SOLO_LEVELING_EP22_ED)
    assert _infobox_songs(broken) == _SOLO_LEVELING_SONGS
    assert _infobox_songs(broken) == _infobox_songs(one_line)


@pytest.mark.parametrize("layout", list(_SONG_LAYOUTS), ids=list(_SONG_LAYOUTS))
def test_infobox_songs_keep_the_one_line_cell_as_before(layout: str) -> None:
    """정상 회차(21~24화) 칸은 종전 곡명 그대로다 — 운영에 쌓인 행과 같은 정체를 유지한다."""
    html = _SONG_LAYOUTS[layout].format(op=_SOLO_LEVELING_EP22_OP, ed=_SOLO_LEVELING_EP22_ED)
    assert _infobox_songs(html) == _SOLO_LEVELING_SONGS


@pytest.mark.parametrize("layout", list(_SONG_LAYOUTS), ids=list(_SONG_LAYOUTS))
def test_infobox_songs_keep_the_paragraph_cell_without_line_break_as_before(layout: str) -> None:
    """단락만 열리고 줄바꿈이 없는 칸(1~12화)은 종전 곡명과 글자까지 같다 — NBSP도 접지 않는다.

    이 칸도 깨진 칸 경로를 탄다. NBSP까지 접으면 운영에 쌓인 곡명(`[nZk]` 뒤 NBSP)과 한 글자가 달라져
    같은 곡이 새 행이 된다.
    """
    html = _SONG_LAYOUTS[layout].format(op=_SOLO_LEVELING_EP1_OP, ed="Ending Song")
    assert [s["title"] for s in _infobox_songs(html) if s["kind"] == "OP"] == [
        "SawanoHiroyuki[nZk]\u00a0: TOMORROW X TOGETHER - LEveL"
    ]


@pytest.mark.parametrize(
    ("cell", "expected"),
    [
        ("<p>Artist<br />Title</p>", "Artist - Title"),
        ("<p>Artist -<br />Title</p>", "Artist - Title"),
        ("<p>Artist<br />- Title</p>", "Artist - Title"),
        ("<p>Artist –<br />Title</p>", "Artist – Title"),
        ("<p>A<br />B<br>C</p>", "A - B - C"),
        ("<p><br />Title<br /></p>", "Title"),
        ("<p>Title</p>", "Title"),
        ('<p class="x">Artist</p>Title', "Artist Title"),
        ("<p>&quot; We Are!<br />&quot;</p>", "We Are!"),
        ("<p>great escape<br /><small>(modified animation)</small></p>", "great escape"),
        ("<p>Akuma no Ko<br />(Instrumental)</p>", "Akuma no Ko (Instrumental)"),
        ("<p>Kick&#160;Back</p>", "Kick\u00a0Back"),
    ],
    ids=[
        "line_break_joins_with_dash",
        "dash_before_break_not_doubled",
        "dash_after_break_not_doubled",
        "en_dash_before_break_not_doubled",
        "several_breaks",
        "breaks_at_edges_dropped",
        "paragraph_at_start_no_leading_space",
        "paragraph_close_is_a_space",
        "quote_pair_split_by_break_still_stripped",
        "video_note_after_break_still_stripped",
        "track_variant_after_break_kept",
        "nbsp_inside_title_kept",
    ],
)
def test_infobox_song_cell_with_an_open_paragraph_folds_line_breaks_into_one_line(
    cell: str, expected: str
) -> None:
    """단락이 열린 칸만 `<br>`을 「가수 - 곡명」 구분으로 잇는다. 따옴표·영상 주석·NBSP는 종전 규칙이다."""
    html = _SONG_LAYOUTS["vertical"].format(op="Opening Song", ed=cell)
    assert [s["title"] for s in _infobox_songs(html) if s["kind"] == "ED"] == [expected]


@pytest.mark.parametrize("layout", list(_SONG_LAYOUTS), ids=list(_SONG_LAYOUTS))
@pytest.mark.parametrize(
    ("cell", "expected"),
    [
        ("Artist<br />Title", "Artist\nTitle"),
        ("April<br />May", "April\nMay"),
        (_ONE_PIECE_SPECIAL_EP1_OP, "We Go!\n~Straw Hat Pirates Ver.~"),
        (_ONE_PIECE_EP1028_OP, "New Genesis (Japanese Broadcast);\nPAINT (Simulcast)"),
        (_REZERO_EP85_ED, "Redo\nEnder Ember"),
        (_JOJO_YOUNG_CAESAR_ED, "Il mare eterno nella mia anima (Final scene)\nRoundabout (Ending)"),
        ("&quot;Kick Back&quot;", "Kick Back"),
        ("great escape<br /><small>(modified animation)</small>", "great escape"),
        ("Shock (partial animation)", "Shock"),
        ("Kick&#160;Back", "Kick\u00a0Back"),
        ("<ul><li>Omoi Saku Toki</li><li>Hototogisu</li></ul>", "Omoi Saku Toki\nHototogisu"),
    ],
    ids=[
        "line_break_kept",
        "two_words_kept",
        "one_piece_version_note",
        "one_piece_song_list",
        "rezero_two_linked_songs",
        "jojo_notes_after_links",
        "quoted_title",
        "video_note_after_break",
        "video_note_inline",
        "nbsp_inside_title",
        "list_of_songs",
    ],
)
def test_infobox_song_cell_without_an_open_paragraph_keeps_line_breaks_as_before(
    cell: str, expected: str, layout: str
) -> None:
    """단락이 열리지 않은 칸은 종전 곡명과 글자까지 같다 — `<br>`은 개행으로 남는다.

    이 위키들은 `<br>`으로 버전 표기나 곡 여럿을 가른다. 대시로 이으면 없는 「가수 - 곡명」(「Redo」가
    가수인 곡 등)을 지어내고, 개행이 남아 있어야 곡명에 개행이 든 행으로 찾아 손볼 수 있다.
    """
    html = _SONG_LAYOUTS[layout].format(op="Opening Song", ed=cell)
    assert [s["title"] for s in _infobox_songs(html) if s["kind"] == "ED"] == [expected]


@pytest.mark.parametrize(
    "cell",
    ["N/A<br />", "<p>N/A</p>", "<br />—", "&quot;<br />&quot;", "<p>&quot;<br />&quot;</p>"],
    ids=["na", "para", "dash", "empty_quotes", "empty_quotes_in_paragraph"],
)
def test_infobox_song_absence_marker_split_by_markup_is_still_absent(cell: str) -> None:
    """줄바꿈·단락에 싸인 부재 표기와 빈 따옴표는 곡명이 아니다 — 그 종류는 비워 둔다."""
    html = _SONG_LAYOUTS["vertical"].format(op="Opening Song", ed=cell)
    assert [s["kind"] for s in _infobox_songs(html)] == ["OP"]


def test_plain_text_is_untouched_by_the_song_cell_rule() -> None:
    """깨진 칸 잇기는 곡명 경로에만 있다 — 전역 평문화는 `<br>`을 개행으로 남기고 여는 단락은 붙여 지운다."""
    assert _plain_text("April 7, 2023<br />May 26, 2023") == "April 7, 2023\nMay 26, 2023"
    assert _plain_text("of<p>Stray Kids</p>") == "ofStray Kids"


def test_plot_prose_is_sanitized_to_transient_text() -> None:
    """링크·틀·태그를 걷어낸 산문만 — 저장하지 않는 전이 데이터라도 형태는 계약이다(ⓐ)."""
    prose = _plot_prose(_EPISODE_WIKITEXT)
    assert "Tanjiro returns home" in prose
    assert "[[" not in prose and "<ref>" not in prose
    assert "Nothing." not in prose  # Trivia 섹션은 줄거리가 아니다


def test_plot_prose_unwraps_a_full_synopsis_template_under_the_synopsis_heading() -> None:
    """강철의 연금술사 실측 — 「== Synopsis ==」 한 단락 + `{{Full Synopsis|Full Synopsis = 전문}}`.

    살균은 틀을 통째로 지우므로 펼치지 않으면 도입 한 단락만 남는다. 틀 안의 링크·중첩 틀은 본문의 일부다.
    """
    wikitext = (
        "{{Episode Infobox\n|series = ''[[Fullmetal Alchemist: Brotherhood]]''\n}}\n"
        "== Synopsis ==\nShort teaser.\n"
        "{{Full Synopsis\n|Full Synopsis = Ed and [[Alphonse|Al]] reach {{Ep03|2|name}} the city.\n"
        "They meet Nina.\n}}\n"
        "== Episode Notes ==\nTrivia line.\n"
    )
    prose = _plot_prose(wikitext)
    assert "Ed and Al reach" in prose
    assert "They meet Nina." in prose
    assert "Trivia line." not in prose


def test_plot_prose_takes_a_synopsis_template_placed_before_any_heading() -> None:
    """같은 위키에서 그 틀이 절 헤딩 없이 도입부에 놓인 문서(실측 30화) — 틀 본문 자체가 후보다."""
    wikitext = (
        "The War is the 30th episode.\n\n"
        "{{Full Synopsis\n|Full Synopsis = The year is 1905. Roy stands in the laboratory.\n}}\n"
        "== Episode Notes ==\nTrivia line.\n"
    )
    assert _plot_prose(wikitext) == "The year is 1905. Roy stands in the laboratory."


def test_plot_prose_reads_a_full_synopsis_heading_over_the_short_synopsis() -> None:
    wikitext = "== Synopsis ==\nShort teaser.\n\n== Full Synopsis ==\nThe complete recap of the episode.\n"
    assert _plot_prose(wikitext) == "The complete recap of the episode."


def test_plot_prose_still_drops_templates_that_are_not_synopsis_containers() -> None:
    wikitext = "== Plot ==\nThe plot.\n{{Quote|text = A line someone said.}}\n{{Synopsis}}\n"
    assert _plot_prose(wikitext) == "The plot."


def test_restricted_discovery_reads_plots_from_the_chosen_series_pages() -> None:
    """작품을 고르면 번호 → 문서 대응도 그 작품으로 좁힌다 — 안 좁히면 1화 줄거리가 제로 문서에서 온다."""
    transport = FandomTransport(session=shared_wiki_session(SharedWikiClient()), wiki_host="sg.test")
    assert "Six months" in transport.request("plot", {"ordinal": 1}).body["prose"]  # 첫 발견 = 제로

    transport.request(
        "restrict_episodes", {"pages": [("S;G (anime) - Ep.01", "1"), ("S;G (anime) - Ep.02", "2")]}
    )

    assert "lecture on time travel" in transport.request("plot", {"ordinal": 1}).body["prose"]
    assert "phone microwave" in transport.request("plot", {"ordinal": 2}).body["prose"]
    assert transport.request("plot", {"ordinal": 3}).status == 404  # 고른 목록 밖 = 문서 없음


def test_restricted_discovery_does_not_revive_other_series_pages_by_title_number() -> None:
    """필러 카테고리에 다른 작품 문서가 있어도 제목 번호로 이 작품 회차에 찍지 않는다."""
    transport = FandomTransport(session=shared_wiki_session(SharedWikiClient()), wiki_host="sg.test")
    transport.request("restrict_episodes", {"pages": [("S;G (anime) - Ep.01", "1")]})
    assert transport._ordinal_for_title("S;G0 (anime) - Ep.01") is None
    assert transport._ordinal_for_title("Episode 7") is None
    assert transport._ordinal_for_title("S;G (anime) - Ep.01") == 1


def _multipart_transport(client: MultipartWikiClient | None = None) -> FandomTransport:
    session = multipart_wiki_session(client or MultipartWikiClient())
    return FandomTransport(session=session, wiki_host="jojo.test")


def test_infobox_template_pages_learns_the_template_from_read_episode_pages() -> None:
    """카테고리에 없는 새 부 회차 문서를 틀 사용 목록으로 찾는다 — 번호는 확정 전(시즌 안 번호를 싣는다)."""
    client = MultipartWikiClient()
    transport = _multipart_transport(client)
    transport.request("episodes_category", {})

    body = transport.request("infobox_template_pages", {}).body

    assert body["template"] == "Episode box"
    assert [r["params"]["eititle"] for r in client.embeddedin_requests()] == ["Template:Episode box"]
    sbr = next(page for page in body["pages"] if page["title"] == SBR_TITLE)
    assert (sbr["raw_in_season_number"], sbr["season"], sbr["air_date"]) == ("1", 6, "2026-03-19")
    assert len(body["pages"]) == 6


def test_infobox_template_pages_is_empty_before_any_episode_page_is_read() -> None:
    """배울 회차 문서가 없으면 틀 이름을 짐작하지 않는다 — 질의도 없다."""
    client = MultipartWikiClient()
    body = _multipart_transport(client).request("infobox_template_pages", {}).body
    assert body == {"template": None, "pages": []}
    assert client.embeddedin_requests() == []


def test_assigned_episodes_read_plots_from_the_assigned_pages_only() -> None:
    """번호를 다시 매겨 정하면 1화 자리에서 앞 부의 1화 문서를 집지 않는다 — 목록 밖 번호는 문서가 없다."""
    transport = _multipart_transport()
    assert PART1_EP1_PLOT in transport.request("plot", {"ordinal": 1}).body["prose"]

    transport.request("assign_episodes", {"pages": [(SBR_TITLE, "1")]})

    assert SBR_PLOT in transport.request("plot", {"ordinal": 1}).body["prose"]
    assert transport.request("plot", {"ordinal": 2}).status == 404
    assert transport._ordinal_for_title("Dio the Invader") is None  # 제목 번호로 되살리지 않는다
    assert transport._ordinal_for_title(SBR_TITLE) == 1


def test_restricted_discovery_drops_a_redirect_that_gives_a_chosen_page_another_number() -> None:
    """같은 문서를 다른 번호로 가리키는 리다이렉트는 문서명이 같아도 좁힌 목록 밖이다(실측 강철의 연금술사).

    문서명으로만 좁히면 「Episode 3」 → 2화 문서 별칭이 살아남아, 진짜 3화보다 먼저 나오는 한 3화 줄거리가
    2화 문서에서 온다.
    """
    client = SharedWikiClient(
        category=(
            "S;G (anime) - Ep.01",
            "S;G (anime) - Ep.02",
            "S;G (anime) - Episode 3",
            "S;G (anime) - Ep.03",
        ),
        redirects={"S;G (anime) - Episode 3": "S;G (anime) - Ep.02"},
    )
    transport = FandomTransport(session=shared_wiki_session(client), wiki_host="sg.test")
    assert "phone microwave" in transport.request("plot", {"ordinal": 3}).body["prose"]  # 별칭이 먼저

    transport.request(
        "restrict_episodes",
        {
            "pages": [
                ("S;G (anime) - Ep.01", "1"),
                ("S;G (anime) - Ep.02", "2"),
                ("S;G (anime) - Ep.03", "3"),
            ]
        },
    )

    assert "Kurisu joins the lab" in transport.request("plot", {"ordinal": 3}).body["prose"]
    assert "phone microwave" in transport.request("plot", {"ordinal": 2}).body["prose"]


def test_episode_lookup_ignores_a_special_that_shares_the_leading_number() -> None:
    """「2β」 문서가 2화보다 먼저 발견돼도 2화 줄거리는 정수 번호 문서에서 온다."""
    client = SharedWikiClient(
        category=("S;G (anime) - Ep.02β", "S;G (anime) - Ep.02", "S;G (anime) - Ep.01")
    )
    transport = FandomTransport(session=shared_wiki_session(client), wiki_host="sg.test")
    numbers = [p["raw_number"] for p in transport.request("episodes_category", {}).body["pages"]]
    assert numbers == ["2β", "2", "1"]
    assert "phone microwave" in transport.request("plot", {"ordinal": 2}).body["prose"]


def test_plot_prose_picks_the_longest_candidate_body_over_an_earlier_teaser() -> None:
    """후보 헤딩이 여럿이면 최장 살균 본문을 고른다 — 문서 순서 첫 매치가 아니다.

    회차 문서는 도입부 Synopsis(짧은 요약)와 본문 Plot(줄거리 전문)을 함께 갖는 구조가 흔하다 —
    1화 스모크 실측: 문서 순서 첫 매치가 425자 요약만 수집해 추출 근거가 빈곤해졌다.
    """
    wikitext = """
== Synopsis ==
Short teaser summary.

== Plot ==
The full detailed plot of the episode with many sentences.

== Trivia ==
Nothing.
"""
    prose = _plot_prose(wikitext)
    assert "full detailed plot" in prose
    assert "Short teaser summary" not in prose


def test_plot_prose_handles_wikis_where_summary_is_the_full_recap() -> None:
    """이름 고정 우선순위는 위키 관례 차이를 못 이긴다 — 스파이패밀리·체인소맨 실측 패턴:
    Synopsis가 티저이고 Summary가 전문이다. 최장 본문 선택이 전문을 되찾는다."""
    wikitext = """
== Synopsis ==
Tiny teaser.

== Summary ==
The actual long recap of everything that happened in the episode across scenes.
"""
    prose = _plot_prose(wikitext)
    assert "actual long recap" in prose
    assert "Tiny teaser" not in prose


def test_plot_prose_matches_the_plot_details_heading() -> None:
    """주술회전·Dr.Stone 실측 — 전문 헤딩이 "Plot Details"인 위키를 후보가 받는다."""
    wikitext = """
== Summary ==
Short blurb.

== Plot Details ==
The long and detailed retelling of the episode events for this wiki convention.
"""
    assert "long and detailed retelling" in _plot_prose(wikitext)


def test_plot_prose_falls_back_to_the_next_heading_when_the_preferred_is_empty() -> None:
    """유일 비어있지 않은 후보가 선택된다 — 빈 섹션이 줄거리 부재로 오판되지 않는다."""
    wikitext = """
== Plot ==

== Synopsis ==
Only this section has prose.
"""
    assert "Only this section has prose" in _plot_prose(wikitext)


def test_plot_prose_keeps_the_subsections_of_a_two_story_episode() -> None:
    """스파이패밀리 실측 — 한 회차가 두 이야기라 Summary 본문이 하위 절 둘로만 이루어진다.

    첫 하위 헤딩에서 본문을 끊으면 줄거리가 있는 회차가 빈-plot으로 찍힌다(25화 중 7화 → 수집
    차단). 하위 절 본문은 절의 일부이고 하위 절 제목은 산문이 아니다. 같은 레벨의 다음 절에서 끝난다.
    """
    wikitext = """
== Synopsis ==
=== YOR'S KITCHEN ===
Yor is worried teaser.

== Summary ==
=== YOR'S KITCHEN ===
Loid notices that Yor has been coming home late and worries about her cooking.
=== THE INFORMANT'S GREAT ROMANCE PLAN ===
Franky asks Loid for help with a woman he likes.

== Characters ==
* Loid Forger
"""
    prose = _plot_prose(wikitext)
    assert "coming home late" in prose
    assert "Franky asks Loid" in prose
    assert "YOR'S KITCHEN" not in prose  # 하위 절 제목 줄은 산문이 아니다
    assert "worried teaser" not in prose  # 최장 본문 선택은 그대로다
    assert "Loid Forger" not in prose  # 같은 레벨의 다음 절에서 끝난다


def test_plot_prose_of_a_nested_candidate_ends_at_its_own_level() -> None:
    """후보 헤딩이 하위 절이면 그 절의 형제 헤딩에서 끝난다 — 부모 절의 나머지를 끌어들이지 않는다."""
    wikitext = """
== Episode ==
=== Plot ===
The nested plot body.
=== Trivia ===
Nothing.
"""
    prose = _plot_prose(wikitext)
    assert "nested plot body" in prose
    assert "Nothing." not in prose


def test_plot_prose_with_its_own_prose_does_not_absorb_trailing_subsections() -> None:
    """자기 본문이 있는 절은 종전 그대로다 — 줄거리 아래 딸린 비줄거리 하위 절을 끌어오지 않는다."""
    wikitext = """
== Plot ==
The plot itself in prose.
=== Trivia ===
Nothing.

== Characters ==
* Someone
"""
    prose = _plot_prose(wikitext)
    assert prose == "The plot itself in prose."


def test_plot_prose_accepts_profile_headings_beyond_the_global_list() -> None:
    """원피스 실측 패턴 — Short/Long Summary는 전역 목록 밖이라 프로파일 합류가 없으면
    수집 0(전 블록 barren). 프로파일 헤딩이 후보로 합류하고 최장 본문(Long)이 선택된다."""
    wikitext = """
== Short Summary ==
Tiny teaser.

== Long Summary ==
The full detailed recap of the first episode with every scene described at length.

== Characters in Order of Appearance ==
Luffy, Coby.
"""
    assert _plot_prose(wikitext) == ""  # 전역 목록만으로는 어느 헤딩도 안 걸린다
    prose = _plot_prose(wikitext, extra_headings=("Short Summary", "Long Summary"))
    assert "full detailed recap" in prose
    assert "Tiny teaser" not in prose
    assert "Luffy" not in prose  # 프로파일이 비줄거리 헤딩을 실어도 정확 일치라 등장인물 섹션은 불변


def test_plot_route_passes_profile_headings_into_candidate_selection() -> None:
    """전송 `plot` 파라미터 `headings` — 어댑터가 실은 프로파일 학습분이 선택까지 관통한다."""
    one_piece_wikitext = """
== Long Summary ==
The one piece wiki style full recap body.
"""

    @dataclass
    class _Wiki(_FakeClient):
        def request(self, method, url, *, params=None, **kwargs):
            super().request(method, url, params=params, **kwargs)
            if params.get("list") == "categorymembers":
                return _Response(200, {"query": {"categorymembers": [{"title": "Episode 1"}]}})
            return _Response(
                200,
                {
                    "query": {
                        "redirects": [],
                        "pages": [
                            {
                                "title": "Episode 1",
                                "revisions": [
                                    {"revid": 7, "slots": {"main": {"content": one_piece_wikitext}}}
                                ],
                            }
                        ],
                    }
                },
            )

    transport = FandomTransport(session=_session(_Wiki()), wiki_host="onepiece.fandom.com")
    bare = transport.request("plot", {"ordinal": 1})
    assert bare.status == 200 and bare.body["prose"] == ""  # 전역 목록만으로는 미매칭
    response = transport.request("plot", {"ordinal": 1, "headings": ["Long Summary"]})
    assert response.status == 200
    assert "full recap body" in response.body["prose"]


# ── TMDB ─────────────────────────────────────────────────────────────
def test_tmdb_uses_the_v4_bearer_token() -> None:
    """키가 v4 Read Access Token이라 `api_key=` 쿼리가 아니라 Authorization 헤더다(프로브 실증)."""
    client = _FakeClient(default=_Response(200, {"name": "귀멸의 칼날"}))
    TmdbTransport(session=_session(client), series_id=85937, access_token="tok").request(
        "tmdb_show", {}
    )
    assert client.requests[0]["headers"]["Authorization"] == "Bearer tok"
    assert "api_key" not in (client.requests[0]["params"] or {})


def test_tmdb_untranslated_title_is_reported_as_unavailable() -> None:
    """KO 요청에 EN 값이 되돌아오면 KO 미확보다 — 미확보 신호가 수기 교정 큐의 근거다."""
    client = _FakeClient(default=_Response(200, {"name": "Demon Slayer"}))
    body = TmdbTransport(session=_session(client), series_id=1, access_token="t").request(
        "tmdb_show", {}
    ).body
    assert body["title_ko"] is None


def test_tmdb_episodes_response_overview_is_not_carried() -> None:
    """TMDB 회차 개요는 AI 입력으로 쓰지 않는다(TMDB 약관) — 응답에 실려 와도 회차 원소로 옮기지 않는다."""

    @dataclass
    class _ByLanguage(_FakeClient):
        def request(self, method, url, *, params=None, json=None, data=None, headers=None, timeout=None):
            super().request(method, url, params=params, headers=headers)
            language = (params or {}).get("language")
            if url.endswith("/tv/7"):
                return _Response(200, {"name": "Show", "seasons": [{"season_number": 1}]})
            episode = {"episode_number": 1, "season_number": 1, "id": 99, "air_date": "2026-01-01"}
            if language == "en-US":
                episode = {**episode, "name": "Gate", "overview": "  The gate closes.  "}
            else:
                episode = {**episode, "name": "문", "overview": "문이 닫힌다."}
            return _Response(200, {"episodes": [episode]})

    client = _ByLanguage()
    body = TmdbTransport(session=_session(client), series_id=7, access_token="t").request(
        "tmdb_episodes", {}
    ).body

    episode = body["episodes"][0]
    assert "overview_en" not in episode
    assert all("gate closes" not in str(value) for value in episode.values())
    assert episode["title_en"] == "Gate"
    assert len(client.requests) == 3  # 쇼 메타 1 + 시즌 KO·EN 2


# ── AniList ──────────────────────────────────────────────────────────
def test_anilist_graphql_errors_are_promoted_from_a_200() -> None:
    """GraphQL은 오류도 200으로 준다 — 빈 데이터를 성공으로 넘기지 않는다(ⓒ)."""
    client = _FakeClient(default=_Response(200, {"errors": [{"message": "x"}]}))
    transport = AniListTransport(session=_session(client), media_ids=(101922,), anime_id=1)
    assert transport.request("anilist_titles", {}).status != 200


def test_anilist_titles_are_normalized_to_the_adapter_shape() -> None:
    client = _FakeClient(
        default=_Response(
            200,
            {
                "data": {
                    "Media": {
                        "id": 101922,
                        "title": {"native": "鬼滅の刃", "romaji": "Kimetsu no Yaiba", "english": None},
                    }
                }
            },
        )
    )
    body = AniListTransport(session=_session(client), media_ids=(101922,), anime_id=1).request(
        "anilist_titles", {}
    ).body
    assert body["title"]["romaji"] == "Kimetsu no Yaiba"
    assert body["title"]["english"] is None


@dataclass
class _AniListClient:
    """AniList 미디어 id별 GraphQL 응답 대역(질의 변수의 id로 갈린다)."""

    media: dict[int, dict[str, Any]] = field(default_factory=dict)
    queried: list[int] = field(default_factory=list)

    def request(self, method, url, *, params=None, json=None, data=None, headers=None, timeout=None):
        media_id = int(json["variables"]["id"])
        self.queried.append(media_id)
        return _Response(200, {"data": {"Media": self.media.get(media_id, {})}})

    def close(self) -> None:
        return None


def _character(
    name: str,
    *,
    image: str,
    spoiler: list[str] | None = None,
    native: str | None = None,
    role: str = "SUPPORTING",
    alternative: list[str] | None = None,
    first: str | None = None,
    last: str | None = None,
) -> dict[str, Any]:
    return {
        "role": role,
        "node": {
            "id": abs(hash(name)) % 1000,
            "name": {
                "first": first,
                "last": last,
                "full": name,
                "native": native,
                "alternative": alternative or [],
                "alternativeSpoiler": spoiler or [],
            },
            "image": {"large": image},
        },
    }


def _characters_page(*edges: dict[str, Any]) -> dict[str, Any]:
    return {"characters": {"pageInfo": {"hasNextPage": False}, "edges": list(edges)}}


def test_anilist_titles_come_from_the_first_season_entry_only() -> None:
    """뒤 시즌 항목의 이름은 「... Season 2」라 작품명 자리에 그대로 쓸 수 없다."""
    client = _AniListClient(
        media={
            16498: {
                "id": 16498,
                "title": {"native": "進撃の巨人", "romaji": "Shingeki", "english": "AoT"},
            },
            25777: {
                "id": 25777,
                "title": {"native": "進撃の巨人2", "romaji": "Shingeki S2", "english": "AoT S2"},
            },
        }
    )
    transport = AniListTransport(session=_session(client), media_ids=(16498, 25777), anime_id=1)

    body = transport.request("anilist_titles", {}).body

    assert body["title"]["english"] == "AoT"
    assert client.queried == [16498]  # 뒤 시즌은 타이틀 축에서 조회하지 않는다


def test_anilist_characters_cover_every_season_and_merge_the_repeats() -> None:
    """항목 하나만 보면 뒤 시즌에서 처음 등장하는 인물은 이미지가 영영 없다."""
    client = _AniListClient(
        media={
            16498: _characters_page(_character("Eren", image="https://img.test/eren.jpg")),
            25777: _characters_page(
                _character("Eren", image="https://img.test/eren2.jpg", spoiler=["Founding Titan"]),
                _character("Zeke", image="https://img.test/zeke.jpg"),
            ),
        }
    )
    transport = AniListTransport(session=_session(client), media_ids=(16498, 25777), anime_id=42)

    entries = transport.request("anilist_characters", {}).body["characters"]
    by_ref = {e["entity_ref"]: e for e in entries}

    assert set(by_ref) == {"42:character:eren", "42:character:zeke"}
    # 이미지는 먼저 만난 시즌 것(같은 인물의 이미지가 시즌마다 갈리지 않게).
    assert by_ref["42:character:eren"]["image_url"] == "https://img.test/eren.jpg"
    # 스포일러 이름 신호는 한 시즌에만 달려 있어도 참으로 접는다(합치며 의심을 지우지 않는다).
    assert by_ref["42:character:eren"]["has_alt_spoiler"] is True


def test_anilist_characters_carry_the_native_writing_and_fill_it_from_a_later_season() -> None:
    """원어 표기는 인물 속성이지 시즌 속성이 아니다 — 결측이면 뒤 시즌 값으로 채우되 덮지 않는다.

    이 표기가 로스터 로마자 병기와 가나 자막을 잇는 축이라, 먼저 만난 항목이 칸을 비워 뒀다는
    사정으로 버리면 이미 공개된 이름이 전 회차 마스킹으로 남는다.
    """
    client = _AniListClient(
        media={
            16498: _characters_page(
                _character("Eren", image="https://img.test/eren.jpg"),  # 원어 표기 결측
                _character("Mikasa", image="https://img.test/mikasa.jpg", native="ミカサ"),
            ),
            25777: _characters_page(
                _character("Eren", image="https://img.test/eren2.jpg", native="エレン"),
                _character("Mikasa", image="https://img.test/mikasa2.jpg", native="三笠"),
            ),
        }
    )
    transport = AniListTransport(session=_session(client), media_ids=(16498, 25777), anime_id=42)

    by_ref = {e["entity_ref"]: e for e in transport.request("anilist_characters", {}).body["characters"]}
    assert by_ref["42:character:eren"]["name_native"] == "エレン"  # 결측 칸만 채운다
    assert by_ref["42:character:mikasa"]["name_native"] == "ミカサ"  # 먼저 만난 값을 덮지 않는다
    assert by_ref["42:character:eren"]["name_full"] == "Eren"


def test_anilist_characters_carry_name_parts_and_fill_them_from_a_later_season() -> None:
    """이름·성 조각은 인물 속성이다 — 결측이면 뒤 시즌 값으로 채우되 먼저 만난 값을 덮지 않는다.

    비어 있는 조각은 None으로 남긴다(외자 이름·통칭만 있는 인물 — 전체 표기를 갈라 채우지 않는다).
    """
    client = _AniListClient(
        media={
            16498: _characters_page(
                _character("Eren Yeager", image="https://img.test/e.jpg"),  # 조각 결측
                _character(
                    "Mikasa Ackerman", image="https://img.test/m.jpg", first="Mikasa", last="Ackerman"
                ),
                _character("Ymir", image="https://img.test/y.jpg", first="Ymir", last=" "),
            ),
            25777: _characters_page(
                _character("Eren Yeager", image="https://img.test/e2.jpg", first="Eren", last="Yeager"),
                _character("Mikasa Ackerman", image="https://img.test/m2.jpg", first="M.", last="A."),
            ),
        }
    )
    transport = AniListTransport(session=_session(client), media_ids=(16498, 25777), anime_id=42)

    by_ref = {e["entity_ref"]: e for e in transport.request("anilist_characters", {}).body["characters"]}

    def parts(slug: str) -> tuple[str | None, str | None]:
        entry = by_ref[f"42:character:{slug}"]
        return entry["name_first"], entry["name_last"]

    assert parts("eren-yeager") == ("Eren", "Yeager")  # 결측 칸만 뒤 시즌으로 채운다
    assert parts("mikasa-ackerman") == ("Mikasa", "Ackerman")  # 먼저 만난 값을 덮지 않는다
    assert parts("ymir") == ("Ymir", None)  # 빈 조각은 None


def test_anilist_adapter_reads_the_name_parts_into_the_character_record() -> None:
    from adapters.anilist import AniListAdapter

    client = _AniListClient(
        media={16498: _characters_page(_character("Kafka Hibino", image="u", first="Kafka", last="Hibino"))}
    )
    adapter = AniListAdapter(AniListTransport(session=_session(client), media_ids=(16498,), anime_id=42))
    (character,) = adapter.fetch_characters()
    assert (character.name_first, character.name_last) == ("Kafka", "Hibino")


def test_anilist_characters_leave_a_missing_native_writing_empty() -> None:
    """원어 표기가 없는 인물은 라틴 표기로 대신 채우지 않는다 — 자기 자신과 맞는 시늉만 남는다."""
    client = _AniListClient(
        media={16498: _characters_page(_character("Zeke", image="https://img.test/zeke.jpg"))}
    )
    transport = AniListTransport(session=_session(client), media_ids=(16498,), anime_id=42)
    entry = transport.request("anilist_characters", {}).body["characters"][0]
    assert entry["name_native"] is None


def test_anilist_characters_keep_the_highest_role_across_seasons() -> None:
    """비중 분류는 시즌 항목마다 따로 온다 — 첫 시즌 값으로 굳히면 뒤 시즌 주역이 단역으로 남는다.

    실측: 라이너 S1 SUPPORTING → S2 MAIN(승격 유지), 닉 S1 SUPPORTING → S2 BACKGROUND(강등 안 함).
    """
    client = _AniListClient(
        media={
            16498: _characters_page(
                _character("Reiner", image="https://img.test/r.jpg", role="SUPPORTING"),
                _character("Nick", image="https://img.test/n.jpg", role="SUPPORTING"),
            ),
            25777: _characters_page(
                _character("Reiner", image="https://img.test/r2.jpg", role="MAIN"),
                _character("Nick", image="https://img.test/n2.jpg", role="BACKGROUND"),
            ),
        }
    )
    transport = AniListTransport(session=_session(client), media_ids=(16498, 25777), anime_id=42)

    by_ref = {e["entity_ref"]: e for e in transport.request("anilist_characters", {}).body["characters"]}
    assert by_ref["42:character:reiner"]["role"] == "MAIN"
    assert by_ref["42:character:nick"]["role"] == "SUPPORTING"


def test_anilist_characters_union_the_alias_arrays_across_seasons() -> None:
    """별칭은 시즌마다 다른 것이 달릴 수 있다 — 잃는 방향이 대조 실패 방향이라 합집합으로 접는다."""
    client = _AniListClient(
        media={
            16498: _characters_page(
                _character(
                    "Annie",
                    image="https://img.test/a.jpg",
                    alternative=["Annie Leonhardt"],
                    spoiler=["Female Titan"],
                )
            ),
            25777: _characters_page(
                _character(
                    "Annie",
                    image="https://img.test/a2.jpg",
                    alternative=["Annie Leonhardt", "Crystal Girl"],
                )
            ),
        }
    )
    transport = AniListTransport(session=_session(client), media_ids=(16498, 25777), anime_id=42)

    entry = transport.request("anilist_characters", {}).body["characters"][0]
    assert entry["alt_names"] == ["Annie Leonhardt", "Crystal Girl"]  # 중복 없이, 순서 유지
    assert entry["alt_spoiler_names"] == ["Female Titan"]
    assert entry["has_alt_spoiler"] is True


def test_anilist_transport_refuses_an_empty_media_id_list() -> None:
    """빈 목록으로 조립하면 타이틀도 캐릭터도 조용히 0건이 된다."""
    with pytest.raises(ValueError, match="AniList 미디어 id 목록이 비었다"):
        AniListTransport(session=_session(_AniListClient()), media_ids=(), anime_id=1)


def test_anilist_characters_never_fabricate_a_missing_signal() -> None:
    """가면↔본명 링크에 대응 필드가 없다 — 없는 신호를 채우면 '의심 아님'을 지어내는 방향이다."""
    client = _FakeClient(
        default=_Response(
            200,
            {
                "data": {
                    "Media": {
                        "characters": {
                            "pageInfo": {"hasNextPage": False},
                            "edges": [
                                {
                                    "node": {
                                        "id": 7,
                                        "name": {"full": "Tanjiro Kamado", "alternativeSpoiler": []},
                                        "image": {"large": "https://img.test/a.jpg"},
                                    }
                                }
                            ],
                        }
                    }
                }
            },
        )
    )
    body = AniListTransport(session=_session(client), media_ids=(1,), anime_id=42).request(
        "anilist_characters", {}
    ).body
    entry = body["characters"][0]
    assert entry["entity_ref"] == "42:character:tanjiro-kamado"
    assert entry["has_mask_realname_link"] is False
    assert entry["first_seen_ordinal"] is None
    assert entry["role"] == ""  # 간선에 분류가 없으면 지어내지 않는다(빈 값)


def test_anilist_season_media_reports_every_registered_entry_in_registration_order() -> None:
    """시즌 채움 재료 — 등록 (시즌, 항목)마다 한 줄. 응답에 없는 항목·일자 결손은 지어내지 않는다."""
    client = _FakeClient(
        default=_Response(
            200,
            {
                "data": {
                    "Page": {
                        "media": [
                            {"id": 102, "episodes": 12, "startDate": {"year": 2024, "month": 7, "day": 6}},
                            {"id": 101, "episodes": 12, "startDate": {"year": 2024, "month": 4, "day": 13}},
                            {"id": 201, "episodes": None, "startDate": {"year": 2025, "month": 7}},
                        ]
                    }
                }
            },
        )
    )
    transport = AniListTransport(
        session=_session(client),
        media_ids=(101, 102, 201, 999),
        anime_id=1,
        season_media_ids=((1, 101), (1, 102), (2, 201), (2, 999)),
    )

    body = transport.request("anilist_season_media", {}).body

    assert client.requests[0]["json"]["variables"] == {"ids": [101, 102, 201, 999]}  # 한 번에 묻는다
    # 방영 상태·일정 미응답(일정은 받을 쪽이 없으니 다 받은 것이다)
    unknown = {"status": None, "next_airing_episode": None, "aired": [], "schedule_complete": True}
    assert body["media"] == [
        {"season": 1, "media_id": 101, "episodes": 12, "start_date": "2024-04-13", **unknown},
        {"season": 1, "media_id": 102, "episodes": 12, "start_date": "2024-07-06", **unknown},
        {"season": 2, "media_id": 201, "episodes": None, "start_date": None, **unknown},  # 방영 중·일자 결손
        {"season": 2, "media_id": 999, "episodes": None, "start_date": None, **unknown},  # 응답에 없는 항목
    ]


# 2026-04-02 12:00 JST — 일정 시험의 「지금」(1·2화는 방영됐고 3화부터는 예정이다).
_SCHEDULE_NOW = 1775098800.0


def _schedule_client(media: dict[str, Any]) -> _FakeClient:
    return _FakeClient(default=_Response(200, {"data": {"Page": {"media": [media]}}}))


def _releasing_media(**extra: Any) -> dict[str, Any]:
    return {
        "id": 210482,
        "episodes": 11,
        "status": "RELEASING",
        "startDate": {"year": 2026, "month": 3, "day": 26},
        "airingSchedule": {
            "nodes": [
                # 2026-03-26 00:30 JST = 03-25 15:30 UTC — 날짜는 26일이다.
                {"episode": 1, "airingAt": 1774452600},
                {"episode": 2, "airingAt": 1775057400},
                {"episode": "x", "airingAt": 1775057400},  # 형태가 어긋난 노드
                {"episode": 3, "airingAt": 1775662200},  # 방영 예정(지금보다 뒤)
                {"episode": 4, "airingAt": 1776267000},
            ]
        },
        **extra,
    }


def _schedule_transport(client: _FakeClient) -> AniListTransport:
    return AniListTransport(
        session=_session(client),
        media_ids=(210482,),
        anime_id=1,
        season_media_ids=((1, 210482),),
        now=lambda: _SCHEDULE_NOW,
    )


def test_anilist_season_media_carries_status_and_aired_schedule_in_japan_dates() -> None:
    """방영 중 항목의 상태·다음 회차·방영된 일정 — 방영일은 일본 날짜로 자른다(심야 방영분이 앞서지 않게)."""
    client = _schedule_client(_releasing_media(nextAiringEpisode={"episode": 3}))

    body = _schedule_transport(client).request("anilist_season_media", {}).body

    assert "airingSchedule(perPage: 50)" in client.requests[0]["json"]["query"]
    assert body["media"] == [
        {
            "season": 1,
            "media_id": 210482,
            "episodes": 11,
            "start_date": "2026-03-26",
            "status": "RELEASING",
            "next_airing_episode": 3,
            "aired": [[1, "2026-03-26"], [2, "2026-04-02"]],
            "schedule_complete": True,
        }
    ]


@pytest.mark.parametrize(
    "extra",
    [
        {},  # 방영 중인데 다음 회차가 비었다 — 일정으로 센다
        {"status": "HIATUS"},
        {"status": "FINISHED", "episodes": None},  # 끝났는데 회차 수가 비었다 — 일정으로 센다
    ],
    ids=["releasing_without_next", "hiatus_without_next", "finished_without_count"],
)
def test_anilist_season_media_does_not_count_episodes_scheduled_after_now(extra: dict[str, Any]) -> None:
    """AniList 일정에는 방영 예정 회차가 섞여 온다 — 일정으로 세는 갈래가 그 회차까지 세지 않는다."""
    from adapters.anilist import AniListAdapter

    from tests.support.wiki_fixtures import no_sleep

    transport = _schedule_transport(_schedule_client(_releasing_media(**extra)))
    adapter = AniListAdapter(transport, backoff=no_sleep())

    [media] = adapter.fetch_season_media()

    assert media.aired_episodes == 2
    assert media.aired_dates == ("2026-03-26", "2026-04-02")


@dataclass
class _ScheduleClient(_FakeClient):
    """일정을 쪽으로 나눠 주는 AniList 대역 — 첫 질의는 항목 묶음, 그 뒤는 쪽 질의(page 변수)."""

    pages: dict[int, list[dict[str, Any]]] = field(default_factory=dict)

    def request(self, method, url, *, params=None, json=None, data=None, headers=None, timeout=None):
        super().request(method, url, params=params, json=json, headers=headers)
        page = (json or {}).get("variables", {}).get("page")
        has_next = (page or 1) < max(self.pages)
        schedule = {"pageInfo": {"hasNextPage": has_next}, "nodes": self.pages[page or 1]}
        if page is None:
            media = {"id": 7, "episodes": None, "status": "CANCELLED", "airingSchedule": schedule}
            return _Response(200, {"data": {"Page": {"media": [media]}}})
        return _Response(200, {"data": {"Media": {"airingSchedule": schedule}}})


def _nodes(*episodes: int) -> list[dict[str, Any]]:
    return [{"episode": n, "airingAt": 1774452600 + 604800 * (n - 1)} for n in episodes]


def test_anilist_season_media_pages_through_a_long_schedule() -> None:
    """일정은 한 번에 한 쪽만 온다 — 다음 쪽이 있으면 넘겨 받아 끝까지 센다(중단된 항목은 일정으로 센다)."""
    from adapters.anilist import AniListAdapter

    from tests.support.wiki_fixtures import no_sleep

    client = _ScheduleClient(pages={1: _nodes(1, 2), 2: _nodes(3, 4)})
    transport = AniListTransport(
        session=_session(client), media_ids=(7,), anime_id=1, season_media_ids=((1, 7),), now=lambda: 1.8e9
    )

    [media] = AniListAdapter(transport, backoff=no_sleep()).fetch_season_media()

    assert media.aired_episodes == 4
    assert [r["json"]["variables"].get("page") for r in client.requests] == [None, 2]


def test_anilist_season_media_stops_paging_once_the_schedule_reaches_the_future() -> None:
    """일정은 시각 순이다 — 받은 쪽의 마지막 회차가 방영 전이면 뒤 쪽은 더 늦으니 받지 않는다."""
    client = _ScheduleClient(pages={1: _nodes(1, 2, 3), 2: _nodes(4, 5)})
    transport = AniListTransport(
        session=_session(client),
        media_ids=(7,),
        anime_id=1,
        season_media_ids=((1, 7),),
        now=lambda: _SCHEDULE_NOW,
    )

    body = transport.request("anilist_season_media", {}).body

    assert len(client.requests) == 1
    assert body["media"][0]["aired"] == [[1, "2026-03-26"], [2, "2026-04-02"]]


@dataclass
class _FailingScheduleClient(_ScheduleClient):
    """두 번째 쪽부터 실패하는 일정 대역 — 첫 질의(항목 묶음)는 정상이다."""

    failure: _Response = field(default_factory=lambda: _Response(500, {}))

    def request(self, method, url, *, params=None, json=None, data=None, headers=None, timeout=None):
        if (json or {}).get("variables", {}).get("page"):
            _FakeClient.request(self, method, url, params=params, json=json, headers=headers)
            return self.failure
        response = super().request(method, url, params=params, json=json, headers=headers)
        media = response.payload["data"]["Page"]["media"][0]
        start = {"year": 2017, "month": 7, "day": 1}
        media.update({"episodes": 30, "status": "FINISHED", "startDate": start})
        return response


@pytest.mark.parametrize(
    "failure",
    [_Response(500, {}), _Response(200, {"errors": [{"message": "boom"}]})],
    ids=["http_500", "graphql_error"],
)
def test_anilist_season_media_keeps_counts_when_a_schedule_page_fails(failure: _Response) -> None:
    """일정 쪽 넘김 실패는 일정만 「다 못 받음」이다 — 회차 수·시작일은 살아 종전 경로가 그대로 돈다."""
    from adapters.anilist import AniListAdapter

    from tests.support.wiki_fixtures import no_sleep

    client = _FailingScheduleClient(pages={1: _nodes(1, 2), 2: _nodes(3, 4)}, failure=failure)
    transport = AniListTransport(
        session=_session(client), media_ids=(7,), anime_id=1, season_media_ids=((1, 7),), now=lambda: 1.8e9
    )

    [media] = AniListAdapter(transport, backoff=no_sleep()).fetch_season_media()

    assert (media.episodes, media.start_date, media.status) == (30, "2017-07-01", "FINISHED")
    assert media.aired_episodes is None  # 덜 받은 일정으로 방영분을 세지 않는다
    assert media.aired_dates == ()


def test_anilist_season_media_is_unsupported_without_registered_seasons() -> None:
    """시즌 축을 모르는 조립에서 빈 목록으로 답하면 「등록 시즌 0개」로 읽혀 채움이 조용히 건너뛴다."""
    client = _FakeClient(default=_Response(200, {"data": {"Page": {"media": []}}}))
    transport = AniListTransport(session=_session(client), media_ids=(101,), anime_id=1)
    assert transport.request("anilist_season_media", {}).status == 501
    assert client.requests == []


def test_anilist_adapter_season_media_drops_non_positive_episode_counts() -> None:
    """회차 수 0은 「모름」이다 — 0으로 경계를 끊으면 시즌 하나가 통째로 사라진다."""
    from adapters.anilist import AniListAdapter, AniListSeasonMedia

    from tests.support.wiki_fixtures import FakeTransport, no_sleep

    adapter = AniListAdapter(
        FakeTransport(
            responses={
                "anilist_season_media": {
                    "media": [
                        {"season": 1, "media_id": 7, "episodes": 0, "start_date": "2024-01-07"},
                        {"season": 2, "media_id": 8, "episodes": 13, "start_date": None},
                    ]
                }
            }
        ),
        backoff=no_sleep(),
    )
    assert adapter.fetch_season_media() == [
        AniListSeasonMedia(season=1, media_id=7, episodes=None, start_date="2024-01-07"),
        AniListSeasonMedia(season=2, media_id=8, episodes=13, start_date=None),
    ]


# ── 링크 소스 ────────────────────────────────────────────────────────
def test_youtube_authenticates_with_a_query_key() -> None:
    client = _FakeClient(default=_Response(200, {"items": []}))
    YoutubeTransport(session=_session(client), api_key="yt-key").request(
        "youtube_search", {"q": "Eve Kaikai Kitan", "maxResults": 5}
    )
    assert client.requests[0]["params"]["key"] == "yt-key"


def test_spotify_reuses_the_client_credentials_token() -> None:
    """곡마다 토큰을 새로 받으면 곡 수만큼 인증 호출이 늘고 그 자체가 회수 리스크다."""

    @dataclass
    class _Spotify(_FakeClient):
        def request(self, method, url, **kwargs):
            super().request(method, url, **kwargs)
            if "accounts.spotify.com" in url:
                return _Response(200, {"access_token": "tok", "expires_in": 3600})
            return _Response(200, {"tracks": {"items": []}})

    client = _Spotify()
    transport = SpotifyTransport(
        session=_session(client), client_id="id", client_secret="secret", monotonic=lambda: 0.0
    )
    transport.request("spotify_search", {"q": "a", "limit": 5})
    transport.request("spotify_search", {"q": "b", "limit": 5})

    token_calls = [r for r in client.requests if "accounts.spotify.com" in r["url"]]
    assert len(token_calls) == 1
    assert client.requests[-1]["headers"]["Authorization"] == "Bearer tok"


def test_spotify_token_failure_surfaces_as_access_denial() -> None:
    """토큰 발급 실패는 접근 차단 계열이다 — 어댑터의 수기 강등 경로로 흘러야 한다."""
    client = _FakeClient(default=_Response(400, {}))
    transport = SpotifyTransport(session=_session(client), client_id="i", client_secret="s")
    assert transport.request("spotify_search", {"q": "a"}).status == 401


# ── 자막 파싱 · ko.wikipedia ────────────────────────────────────────────
def test_srt_lines_drop_indices_and_timings() -> None:
    text = (
        "1\n00:00:01,000 --> 00:00:03,000\nTanjiro speaks.\n\n"
        "2\n00:00:04,000 --> 00:00:05,000\nNezuko growls.\n"
    )
    assert parse_subtitle_lines(text) == ["Tanjiro speaks.", "Nezuko growls."]


def test_ass_dialogue_lines_drop_style_overrides() -> None:
    text = (
        "[Events]\n"
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
        "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,{\\i1}Tanjiro{\\i0} speaks.\n"
    )
    assert parse_subtitle_lines(text) == ["Tanjiro speaks."]


@pytest.mark.parametrize(
    "raw",
    [
        "1\n00:00:01,000 --> 00:00:03,000\n本編の台詞\n".encode("utf-16"),
        b"\xfe\xff" + "1\n00:00:01,000 --> 00:00:03,000\n本編の台詞\n".encode("utf-16-be"),
    ],
    ids=["little-endian", "big-endian"],
)
def test_a_subtitle_body_with_a_utf16_mark_is_read_as_utf16(raw: bytes) -> None:
    """httpx 기본 해독은 헤더 문자셋이나 UTF-8을 쓴다 — UTF-16 자막을 그대로 두면 글자가 깨진다."""
    client = _FakeClient(default=_Response(200, text="\ufffd\ufffd", content=raw))

    status, text = _session(client).get_text("https://subs.test/a.srt")

    assert status == 200
    assert parse_subtitle_lines(text) == ["本編の台詞"]


def test_a_text_body_without_a_utf16_mark_keeps_the_client_decoding() -> None:
    client = _FakeClient(default=_Response(200, text="本編の台詞", content="本編の台詞".encode()))

    assert _session(client).get_text("https://subs.test/a.srt") == (200, "本編の台詞")


def test_ass_header_and_comment_lines_are_not_dialogue() -> None:
    """BOM 붙은 [Script Info]·머리말·; 주석·Comment: 줄은 대사가 아니다 — Dialogue: 줄만 남는다."""
    text = (
        "\N{ZERO WIDTH NO-BREAK SPACE}[Script Info]\n; Script generated by Aegisub\n"
        "Title: Default Aegisub file\n"
        "ScriptType: v4.00+\nPlayResX: 1280\n\n[Events]\n"
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
        "Comment: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,note\n"
        "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,{\\an8}Tanjiro speaks.\\NNezuko growls.\n"
    )
    assert parse_subtitle_lines(text) == ["Tanjiro speaks. Nezuko growls."]


# ── 자막 큐(표시 시각·스타일) — 줄 목록과 1:1 ─────────────────────────────
def test_srt_cues_align_with_lines_and_a_two_line_cue_shares_its_time_and_group() -> None:
    text = (
        "1\n00:00:01,000 --> 00:00:03,500\n（タロウ）\n行くぞ\n\n"
        "2\n00:01:02,250 --> 00:01:04,000\n待って\n"
    )

    lines, cues = parse_subtitle(text)

    assert lines == parse_subtitle_lines(text) == ["（タロウ）", "行くぞ", "待って"]
    assert [(c.start, c.end) for c in cues] == [(1.0, 3.5), (1.0, 3.5), (62.25, 64.0)]
    assert cues[0].group == cues[1].group != cues[2].group
    assert parse_subtitle_cues(text) == cues


def test_ass_cues_carry_time_style_and_karaoke_one_per_dialogue_event() -> None:
    """Comment·머리말은 줄이 아니라 큐도 없다 — `\\N`으로 이은 이벤트는 줄 하나, 큐 하나다."""
    text = (
        "\N{ZERO WIDTH NO-BREAK SPACE}[Script Info]\nScriptType: v4.00+\n\n[Events]\n"
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
        "Comment: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,note\n"
        "Dialogue: 0,0:00:01.00,0:00:03.00,Default,Taro,0,0,0,,{\\an8}行くぞ\\N待って\n"
        "Dialogue: 0,0:22:10.50,0:22:14.00,ED-JP,,0,0,0,,{\\k20}空に{\\k30}歌う\n"
    )

    lines, cues = parse_subtitle(text)

    assert lines == parse_subtitle_lines(text) == ["行くぞ 待って", "空に歌う"]
    assert [(c.start, c.end, c.style, c.karaoke) for c in cues] == [
        (1.0, 3.0, "Default", False),
        (1330.5, 1334.0, "ED-JP", True),
    ]
    assert cues[0].group != cues[1].group


def test_webvtt_cue_times_without_hours_are_read() -> None:
    lines, cues = parse_subtitle("WEBVTT\n\n01:02.500 --> 01:04.000\n行くぞ\n")

    assert lines == ["行くぞ"]
    assert (cues[0].start, cues[0].end) == (62.5, 64.0)


def test_an_unreadable_cue_time_leaves_the_time_empty_but_keeps_the_line() -> None:
    srt_lines, srt_cues = parse_subtitle("1\n00:00:01 --> 00:00:02\n行くぞ\n")
    ass_lines, ass_cues = parse_subtitle(
        "[Events]\nDialogue: 0,bad,0:00:02.00,Default,,0,0,0,,行くぞ\n"
    )

    assert (srt_lines, ass_lines) == (["行くぞ"], ["行くぞ"])
    assert (srt_cues[0].start, srt_cues[0].end) == (None, None)
    assert (ass_cues[0].start, ass_cues[0].end) == (None, 2.0)


def test_ko_wikipedia_missing_page_is_not_an_error() -> None:
    """문서 부재는 정상 상황이다(음차 유지 폴백) — 예외로 올리면 정상 경로가 장애로 보고된다."""
    client = _FakeClient(default=_Response(200, {"query": {"pages": [{"missing": True}]}}))
    page = KoWikipediaHttpFetcher(session=_session(client)).fetch("없는 문서")
    assert page.exists is False


def test_ko_wikipedia_rate_limit_is_delegated_to_the_policy_owner() -> None:
    """재시도 정책 소유자는 로스터 어댑터다 — 여기서 자체 재시도하면 정책이 두 군데로 갈린다."""
    client = _FakeClient(default=_Response(429, {}))
    with pytest.raises(RateLimited):
        KoWikipediaHttpFetcher(session=_session(client)).fetch("문서")


# ── 수집 입구의 보이지 않는 서식 문자 ────────────────────────────────────
_ZWSP = "\u200b"


def test_infobox_song_title_drops_a_trailing_zero_width_space_from_the_page_name() -> None:
    """체인소 맨 위키 문서명이 「Rendezvous」+U+200B라 링크 글자에 그대로 실려 왔다 — 곡명에서 뗀다.

    파이썬 strip()은 U+200B를 공백으로 보지 않아 곡명과 링크 검색 질의에 보이지 않는 문자가 남았다.
    엔티티로 실려 온 같은 문자(`&#8203;`)도 해제 뒤 같은 문자라 함께 빠진다.
    """
    html = _VERTICAL_SONGS.replace(
        "Feuerroter Pfeil und Bogen", "Kick Back&#8203;"
    ).replace("Utsukushiki Zankoku na Sekai", f"Rendezvous{_ZWSP}")
    assert _infobox_songs(html) == [
        {"kind": "OP", "title": "Kick Back"},
        {"kind": "ED", "title": "Rendezvous"},
    ]


@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        (f"\ufeffRendez{_ZWSP}vous\u00ad\u200e", "Rendezvous"),
        ("\u00a0Kick\u00a0Back\u00a0", "Kick\u00a0Back"),
        ("Kick   \t Back ", "Kick Back"),
        ("悪魔の\u2060契約", "悪魔の契約"),
    ],
    ids=[
        "format_chars_dropped",
        "nbsp_kept_inside_trimmed_at_ends",
        "ascii_spaces_collapsed",
        "word_joiner_in_cjk",
    ],
)
def test_plain_text_drops_invisible_format_chars_but_keeps_whitespace_rules(raw, expected) -> None:
    """서식 문자(BOM·폭 없는 공백·소프트 하이픈·방향 표식·단어 결합자)만 지운다.

    NBSP·일반 공백 처리는 종전 그대로다.
    """
    assert _plain_text(raw) == expected


def test_wiki_table_song_cell_drops_the_zero_width_space_of_a_linked_page_name() -> None:
    """곡 목록 표의 위키 링크도 문서명을 그대로 옮긴다 — 표 경로 곡명에서도 같은 문자가 빠진다."""
    assert _clean_wiki_value(f"[[Rendezvous{_ZWSP}]]") == "Rendezvous"
    assert _clean_wiki_value(f"[[Rendezvous{_ZWSP}|Rendez{_ZWSP}vous]]") == "Rendezvous"


@pytest.mark.parametrize(
    ("number", "ko_name", "title_ko"),
    [
        (12, "에피소드 12", None),  # 미번역 자리 채움 — 회차 번호와 같은 숫자
        (5, "에피소드 #05 '부호촌'", "에피소드 #05 '부호촌'"),  # 그 말로 시작하는 진짜 제목(실측 키시베 로한)
        (5, "에피소드 3", "에피소드 3"),  # 숫자가 회차 번호가 아니다 — 자리 채움 꼴이 아니다
        (12, "에피소드 12 — 귀향", "에피소드 12 — 귀향"),
        (12, "Gate", None),  # 영어 원문과 같다(종전 판정)
        (12, "문", "문"),
    ],
    ids=[
        "placeholder",
        "real_title_with_prefix",
        "other_number",
        "suffixed",
        "same_as_english",
        "translated",
    ],
)
def test_tmdb_korean_episode_title_drops_only_the_untranslated_placeholder(
    number: int, ko_name: str, title_ko: str | None
) -> None:
    """한국어 미번역 회차에 TMDB가 붙이는 「에피소드 N」은 미확보다 — 꼴 전체와 회차 번호가 맞을 때만."""

    @dataclass
    class _ByLanguage(_FakeClient):
        def request(self, method, url, *, params=None, json=None, data=None, headers=None, timeout=None):
            super().request(method, url, params=params, headers=headers)
            if url.endswith("/tv/7"):
                return _Response(200, {"name": "Show", "seasons": [{"season_number": 6}]})
            name = "Gate" if (params or {}).get("language") == "en-US" else ko_name
            episode = {"episode_number": number, "season_number": 6, "id": 99, "name": name}
            return _Response(200, {"episodes": [episode]})

    body = TmdbTransport(session=_session(_ByLanguage()), series_id=7, access_token="t").request(
        "tmdb_episodes", {}
    ).body
    assert (body["episodes"][0]["title_en"], body["episodes"][0]["title_ko"]) == ("Gate", title_ko)


def test_tmdb_episode_titles_drop_invisible_format_chars() -> None:
    """회차 제목 입구도 같은 정규화를 받는다 — 위키 회차 제목과의 대조·표시가 같은 문자열을 본다."""

    @dataclass
    class _ByLanguage(_FakeClient):
        def request(self, method, url, *, params=None, json=None, data=None, headers=None, timeout=None):
            super().request(method, url, params=params, headers=headers)
            language = (params or {}).get("language")
            if url.endswith("/tv/7"):
                return _Response(200, {"name": "Show", "seasons": [{"season_number": 1}]})
            episode = {"episode_number": 1, "season_number": 1, "id": 99, "air_date": "2026-01-01"}
            name = f"Gate{_ZWSP}" if language == "en-US" else f"\ufeff문{_ZWSP}"
            return _Response(200, {"episodes": [{**episode, "name": name}]})

    body = TmdbTransport(session=_session(_ByLanguage()), series_id=7, access_token="t").request(
        "tmdb_episodes", {}
    ).body
    assert (body["episodes"][0]["title_en"], body["episodes"][0]["title_ko"]) == ("Gate", "문")


def test_anilist_character_names_drop_invisible_format_chars() -> None:
    """인물 이름 입구도 같은 정규화를 받는다 — 엔티티 참조 slug와 별칭이 보이지 않는 문자로 갈리지 않는다."""
    edge = _character(
        f"Makima{_ZWSP}",
        image="https://img.test/m.jpg",
        native=f"マキマ{_ZWSP}",
        alternative=[f"Control{_ZWSP} Devil", "Control Devil"],
        first="\ufeffMakima",
    )
    client = _FakeClient(
        default=_Response(
            200,
            {
                "data": {
                    "Media": {
                        "characters": {"pageInfo": {"hasNextPage": False}, "edges": [edge]}
                    }
                }
            },
        )
    )
    body = AniListTransport(session=_session(client), media_ids=(1,), anime_id=4).request(
        "anilist_characters", {}
    ).body
    entry = body["characters"][0]
    assert entry["entity_ref"] == "4:character:makima"
    assert (entry["name_full"], entry["name_native"], entry["name_first"]) == ("Makima", "マキマ", "Makima")
    assert entry["alt_names"] == ["Control Devil"]


@pytest.mark.parametrize(
    ("name", "expected"),
    [
        ("Episode box", ["Template:Episode box"]),
        ("Template:Episode box", ["Template:Episode box", "Template:Template:Episode box"]),
        (
            "Bleach Wiki:Episode Template",
            ["Bleach Wiki:Episode Template", "Template:Bleach Wiki:Episode Template"],
        ),
        ("Infobox:Episode", ["Infobox:Episode", "Template:Infobox:Episode"]),
        (":Episode box", ["Episode box"]),
    ],
    ids=["bare", "template_namespace", "project_namespace", "colon_in_name", "main_namespace"],
)
def test_fandom_infobox_template_titles_try_the_name_as_written_then_as_a_template(
    name: str, expected: list[str]
) -> None:
    """이름공간이 붙은 이름은 그대로 먼저 묻는다 — 쌍점이 든 틀 이름은 「Template:」를 붙인 쪽이 맞다."""
    from adapters.http_fandom import _template_titles

    assert _template_titles(name) == expected
