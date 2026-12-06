"""위키/TMDB/AniList 응답 스냅샷 픽스처 + 픽스처 트랜스포트(실 소스 호출 0).

4작품 스냅샷: **주술회전**(인라인 Episode N)·**진격**(제목명명+redirect)·**봇치**(redirect)·**원피스**
(pageprops E96/400/900·필러 재귀 626~628·실버마인 747~750) + 429/503 에러 응답. S3는 로컬 대체
(LocalImageStore). 상류 산출(onboarding_config·episode_range·anime_id)은 픽스처 주입.

트랜스포트는 `adapters.base.Transport` 포트를 구현한다 — 어댑터의 계약 로직(에러 승격·백오프·발견
2패턴·재귀 순회)을 결정적으로 검증하되, MediaWiki JSON 원형이 아니라 **의미 수준 스냅샷**을 쓴다
(슬라이스 가치 = 정규화·살균·필러 로직이지 JSON 파싱이 아님 — 통합 시 실 HTTP 트랜스포트로 치환).
"""

from __future__ import annotations

from collections.abc import Mapping
from dataclasses import dataclass, field
from typing import Any

from adapters.anilist import AniListAdapter
from adapters.base import ApiResponse, Backoff
from adapters.fandom import FandomAdapter
from adapters.tmdb import TmdbAdapter
from pipeline.collect.settings import CollectSettings

# anime_id — 상류(어드민 발급 PK) 주입 픽스처 값(1차 3작품).
ANIME_JJK = 101
ANIME_AOT = 102
ANIME_BOCCHI = 103
ANIME_ONEPIECE = 104


# 위키 줄거리 부실 건너뛰기를 끈 수집 설정 — 이 픽스처들의 줄거리는 한 줄짜리라 규칙을 켜 두면 전 회차가
# 건너뛰어진다. 다른 축(축·자산·매핑·멱등)을 보는 테스트가 쓴다. 건너뛰기 자체는 전용 테스트가 본다.
SHORT_PLOT_SETTINGS = CollectSettings(thin_plot_skip_chars=0)


def no_sleep() -> Backoff:
    """백오프 지연을 즉시화(테스트 재현성·즉시성 — 지연 산식은 결정적, 대기만 0)."""
    calls: list[float] = []
    return Backoff(max_retries=4, base_seconds=0.5, sleeper=calls.append)


@dataclass
class FakeTransport:
    """결정적 픽스처 트랜스포트 — kind별 응답/에러/flaky를 주입한다.

    - `responses`: 정적 kind → body(status 200).
    - `plots`: ordinal → (prose, revision)(kind='plot').
    - `error_kinds`: kind → 에러 status(승격 검증 — 케이스 17).
    - `flaky_kinds`: kind → [status, status, ..., 200](호출별 순차 응답 — 백오프 검증, 케이스 18).
    - `calls`: (kind, params) 호출 기록(백오프 재시도 횟수 단정).
    """

    responses: dict[str, Mapping[str, Any]] = field(default_factory=dict)
    plots: dict[int, tuple[str, str]] = field(default_factory=dict)
    error_kinds: dict[str, int] = field(default_factory=dict)
    flaky_kinds: dict[str, list[int]] = field(default_factory=dict)
    calls: list[tuple[str, dict[str, Any]]] = field(default_factory=list)

    def request(self, kind: str, params: Mapping[str, Any]) -> ApiResponse:
        self.calls.append((kind, dict(params)))
        if kind in self.flaky_kinds:
            queue = self.flaky_kinds[kind]
            status = queue.pop(0) if len(queue) > 1 else queue[0]
            return ApiResponse(status=status, body=self.responses.get(kind, {}))
        if kind in self.error_kinds:
            return ApiResponse(status=self.error_kinds[kind], body={})
        if kind == "plot":
            ordinal = int(params["ordinal"])
            prose, revision = self.plots.get(ordinal, ("", "r0"))
            return ApiResponse(status=200, body={"prose": prose, "revision": revision})
        return ApiResponse(status=200, body=self.responses.get(kind, {}))


def _page(
    title: str,
    raw_number: Any,
    season: int | None,
    *,
    is_redirect: bool = False,
    revision: str = "r1",
    air_date: str | None = None,
    episode_title: str | None = None,
) -> dict[str, Any]:
    return {
        "title": title,
        "raw_number": raw_number,
        "season": season,
        "air_date": air_date,
        "is_redirect": is_redirect,
        "revision": revision,
        "episode_title": episode_title,  # 회차 원제 — 페이지 제목과 별도 축
    }


# ── 주술회전(JJK) — 인라인 패턴(Episode N 직접 명명), 시즌 1/2 연속(갭 0) ──
JJK_ORDINALS = (1, 2, 3, 4, 5, 6)  # 시즌 1 = 1~3, 시즌 2 = 4~6(통산 연속)


def jjk_transport() -> FakeTransport:
    # 페이지 리비전 = 플롯 리비전(같은 위키 페이지) — plan이 키에 실은 rev로 멱등 판정(정합).
    pages = [
        _page("Ryomen Sukuna", 1, 1, air_date="2020-10-03", revision="jjk-r1"),
        _page("For Myself", 2, 1, air_date="2020-10-10", revision="jjk-r2"),
        _page("Girl of Steel", 3, 1, air_date="2020-10-17", revision="jjk-r3"),
        _page("Curse Womb Must Die", 4, 2, air_date="2020-10-24", revision="jjk-r4"),
        _page("Curse Womb Must Die II", 5, 2, air_date="2020-10-31", revision="jjk-r5"),
        _page("After Rain", 6, 2, air_date="2020-11-07", revision="jjk-r6"),
    ]
    return FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},  # 폴백이 더 많지 않음 → 카테고리 유지
            "profile": {"headings": ["Plot", "Summary"]},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        # 픽스처 추출 delta의 이름(Sukuna)이 줄거리에 실려야 이름 어휘 검사(프로덕션 조립이 켠다)를
        # 지난다 — 이름이 줄거리에 없는 delta는 사전지식 유입으로 격리되는 것이 그 검사의 목적이다.
        plots={
            n: (f"Episode {n} plot. Nothing spoilery here, Sukuna speaks.", f"jjk-r{n}")
            for n in JJK_ORDINALS
        },
    )


def build_fandom_jjk() -> FandomAdapter:
    return FandomAdapter(jjk_transport(), backoff=no_sleep())


# ── 진격(AoT) — 제목명명 + redirect, 갭 0(연속) ────────────────────────
def aot_transport() -> FakeTransport:
    # 회차 페이지가 제목으로 명명되고 redirect(Episode N)로만 도달. 통산 1~4 연속(갭 0).
    pages = [
        _page("To You, in 2000 Years", 1, 1, is_redirect=True),
        _page("That Day", 2, 1, is_redirect=True),
        _page("A Dim Light Amid Despair", 3, 1, is_redirect=True),
        _page("The Night of the Closing Ceremony", 4, 1, is_redirect=True),
    ]
    return FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "profile": {"headings": ["Synopsis"]},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        plots={n: (f"Named episode {n} plot.", f"aot-r{n}") for n in (1, 2, 3, 4)},
    )


def build_fandom_aot() -> FandomAdapter:
    return FandomAdapter(aot_transport(), backoff=no_sleep())


# ── 봇치(Bocchi) — redirect 패턴 발견 ─────────────────────────────────
def bocchi_transport() -> FakeTransport:
    pages = [
        _page("Bocchi the Rock! Episode 1", 1, 1, is_redirect=True),
        _page("Bocchi the Rock! Episode 2", 2, 1, is_redirect=True),
        _page("Bocchi the Rock! Episode 3", 3, 1, is_redirect=True),
    ]
    return FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "profile": {"headings": ["Plot"]},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        plots={n: (f"Bocchi ep {n} plot.", f"bocchi-r{n}") for n in (1, 2, 3)},
    )


def build_fandom_bocchi() -> FandomAdapter:
    return FandomAdapter(bocchi_transport(), backoff=no_sleep())


# ── 원피스(OnePiece) — pageprops season 196/400/900 + 필러 재귀 626~628 + 실버마인 747~750 ──
def onepiece_season_transport() -> FakeTransport:
    # pageprops season 실측(2026-07-08): EP196→7, EP400→11, EP900→20(위키텍스트 아님).
    pages = [
        _page("Episode 196", 196, 7),
        _page("Episode 400", 400, 11),
        _page("Episode 900", 900, 20),
    ]
    return FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "profile": {"headings": ["Long Summary", "Short Summary"]},
            "filler_category": ONEPIECE_FILLER_CATEGORY,
            "filler_infobox": {"ordinals": [626, 627, 628, 747, 748, 749, 750]},
        },
        plots={n: (f"One Piece episode {n} plot.", f"op-r{n}") for n in (196, 400, 900)},
    )


# 필러 카테고리 트리 — Caesar Retrieval 필러 아크(626~628)가 **하위 카테고리**에 있어 평면 조회는
# 626을 놓친다(재귀 순회 필수 — 원피스 626 오판 사례). 실버마인(747~750)은 루트.
ONEPIECE_FILLER_CATEGORY: dict[str, Any] = {
    "roots": ["Filler Episodes"],
    "tree": {
        "Filler Episodes": {
            "episodes": [747, 748, 749, 750],  # 실버마인(루트 직속)
            "subcategories": ["Caesar Retrieval Arc"],
        },
        "Caesar Retrieval Arc": {  # 하위트리 — 평면 조회 누락 대상
            "episodes": [626, 627, 628],
            "subcategories": [],
        },
    },
}


def build_fandom_onepiece() -> FandomAdapter:
    return FandomAdapter(onepiece_season_transport(), backoff=no_sleep())


# ── 원피스 초기 회차(실물 형태) — 특별편 통산 0번 + 같은 방영일 3회차 그룹 ──────
# 실측(2026-07-31 재검수): 원피스는 같은 날 2~3화 연속 방영이 **22그룹** 실재하고 1999-12-29에
# 6·7·8화가 함께 나갔다. 방영일→회차 dict가 1:1을 전제하면 그 그룹에서 마지막 회차만 남아 TMDB
# 6화가 통산 8화에 결합된다. 같은 위키에 극장판 연동 "Episode 0"(2010)이 통산 0번으로 있어
# 시즌 파생을 한 칸씩 민다. 두 결함이 같은 초기 구간에 겹쳐 있어 한 픽스처로 재현한다.
ONEPIECE_EARLY_AIR_DATES: dict[int, str] = {
    1: "1999-10-20",
    2: "1999-11-17",
    3: "1999-11-24",
    4: "1999-12-08",
    5: "1999-12-15",
    6: "1999-12-29",  # ← 같은 날 3회차(6·7·8) — 방영일 축 단독으로는 판정 불가
    7: "1999-12-29",
    8: "1999-12-29",
}
# 회차 원제(TMDB 매핑 2순위 키) — **실 위키 인포박스 값 그대로**(2026-07-31 조회). 위키 페이지 제목은
# "Episode N"이라 이 축이 없으면 제목 매칭이 구조적으로 죽는다. 8화의 줄바꿈도 원문 그대로다
# (정규화가 구두점·공백을 접는지가 이 축의 전제라 손대지 않는다).
ONEPIECE_EARLY_TITLES: dict[int, str] = {
    1: "I'm Luffy! The Man Who Will Become the Pirate King!",
    2: "The Great Swordsman Appears! Pirate Hunter Roronoa Zoro",
    3: "Morgan vs. Luffy! Who's This Mysterious Beautiful Young Girl?",
    4: "Luffy's Past! The Red-Haired Shanks Appears",
    5: "Fear, Mysterious Power! Pirate Clown Captain Buggy!",
    6: "Desperate Situation! Beast Tamer Mohji vs. Luffy!",
    7: "Grand Duel! Zoro the Swordsman vs. Cabaji the Acrobat!",
    8: "Who Will Win?\nShowdown Between the True Powers of the Devil Fruit!",
}


# 통산 0번으로 파싱되는 실측 페이지 3종(위키 메인 네임스페이스 8,097쪽 전수 조회 — 이 셋이 전부고
# 그 밖에 0 이하로 파싱되는 페이지는 없다. 판별 규칙 `통산 ≤ 0`의 과차단 여지가 실물에서 0인 근거).
ONEPIECE_SPECIAL_TITLES: tuple[str, ...] = (
    "One Piece Film Strong World: Episode 0",
    "One Piece Film: Gold Episode 0",
    "One Piece Film: Gold Episode 0: 711 ver.",
)


def onepiece_early_pages(*, with_special: bool = True) -> list[dict[str, Any]]:
    """통산 1~8 회차 페이지(+ 통산 0번 극장판 연동 특별편 3종)."""
    pages = [
        _page(
            f"Episode {n}",
            n,
            1,
            air_date=ONEPIECE_EARLY_AIR_DATES[n],
            revision=f"op-r{n}",
            episode_title=ONEPIECE_EARLY_TITLES[n],
        )
        for n in sorted(ONEPIECE_EARLY_AIR_DATES)
    ]
    if with_special:
        # 실측(2026-07-31 위키 전수 조회): 통산 0번으로 파싱되는 페이지가 **3개** 있다(전부 극장판
        # 연동). 종전 축은 그중 하나만 통산 0으로 싣고 나머지 둘은 중복 번호로 떨어뜨렸다 — 셋 다
        # 같은 사유로 빠져야 제외 목록이 "왜 빠졌는지"를 잃지 않는다.
        for offset, title in enumerate(ONEPIECE_SPECIAL_TITLES):
            pages.insert(
                offset,
                _page(
                    title,
                    0,  # 통산 0번 — 축 권위가 준 번호지만 통산 축(1-기반) 밖이다
                    1,
                    air_date="2010-04-24",
                    revision=f"op-r0-{offset}",
                    episode_title="Episode 0",
                ),
            )
    return pages


def onepiece_early_transport(*, with_special: bool = True) -> FakeTransport:
    pages = onepiece_early_pages(with_special=with_special)
    return FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "profile": {"headings": ["Long Summary", "Short Summary"]},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        plots={
            n: (f"One Piece episode {n} plot.", f"op-r{n}")
            for n in (0, *sorted(ONEPIECE_EARLY_AIR_DATES))
        },
    )


def build_fandom_onepiece_early(*, with_special: bool = True) -> FandomAdapter:
    return FandomAdapter(onepiece_early_transport(with_special=with_special), backoff=no_sleep())


# TMDB 쪽 EN 제목 — **위키 원제와 문자열이 늘 같지는 않다**(배급 표기 차이). 6화는 같은 문면이고
# 7·8화는 어휘가 갈린다(실물 형태) — 그래서 방영일 축이 죽으면 제목 축이 그룹의 일부만 건진다.
ONEPIECE_EARLY_TMDB_TITLES: dict[int, str] = {
    1: "I'm Luffy! The Man Who Will Become the Pirate King!",
    2: "The Great Swordsman Appears! Pirate Hunter Roronoa Zoro",
    3: "Morgan vs. Luffy! Who's This Mysterious Beautiful Young Girl?",
    4: "Luffy's Past! The Red-Haired Shanks Appears",
    5: "Fear, Mysterious Power! Pirate Clown Captain Buggy!",
    6: "Desperate Situation! Beast Tamer Mohji vs. Luffy!",
    7: "Epic Showdown! Swordsman Zoro vs. Acrobat Cabaji!",
    8: "Who Is the Victor? Devil Fruit Power Showdown!",
}


def onepiece_early_tmdb_episodes(ordinals: tuple[int, ...] = ()) -> list[dict[str, Any]]:
    """TMDB 회차 목록(실물 형태) — 시즌 1 안에서 통산과 번호가 같은 초기 구간.

    `ordinals` 미지정 = 1~8 전량.
    """
    picked = ordinals or tuple(sorted(ONEPIECE_EARLY_AIR_DATES))
    return [
        {
            "title_ko": f"{n}화",
            "title_en": ONEPIECE_EARLY_TMDB_TITLES[n],
            "air_date": ONEPIECE_EARLY_AIR_DATES[n],
            "season": 1,
            "number": n,
            "revision": f"tmdb-r{n}",
        }
        for n in picked
    ]


# ── 에러/rate limit 트랜스포트(케이스 17·18) ──────────────────────────
def error_plot_transport(status: int = 500) -> FakeTransport:
    """줄거리 조회가 재시도 불가 에러(4xx/5xx)를 반환 → 예외 승격(케이스 17)."""
    return FakeTransport(
        responses={
            "episodes_category": {"pages": [_page("Episode 1", 1, 1)]},
            "allpages": {"pages": [_page("Episode 1", 1, 1)]},
            "profile": {"headings": []},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        error_kinds={"plot": status},
    )


def rate_limited_transport(fail_times: int = 2, status: int = 429) -> FakeTransport:
    """줄거리 조회가 429/503을 `fail_times`회 반환 후 200(백오프 재시도 성공 — 케이스 18)."""
    transport = FakeTransport(
        responses={
            "episodes_category": {"pages": [_page("Episode 1", 1, 1)]},
            "allpages": {"pages": [_page("Episode 1", 1, 1)]},
            "profile": {"headings": []},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        plots={1: ("Recovered plot.", "op-rate-r1")},
    )
    # plot: [429, 429, 200] — pop 순차 응답(마지막 200 유지).
    transport.flaky_kinds["plot"] = [status] * fail_times + [200]
    return transport


# ── TMDB / AniList 픽스처 ──────────────────────────────────────────────
def tmdb_transport(
    episodes: list[dict[str, Any]],
    *,
    title_ko: str | None = None,
    revision: str = "r1",
) -> TmdbAdapter:
    """TMDB 픽스처 — 회차 목록 + (선택) 쇼 메타 KO 작품명. `title_ko=None` = KO 미확보(비차단)."""
    return TmdbAdapter(
        FakeTransport(
            responses={
                "tmdb_episodes": {"episodes": episodes},
                "tmdb_show": {"title_ko": title_ko, "revision": revision},
            }
        ),
        backoff=no_sleep(),
    )


def anilist_transport(
    characters: list[dict[str, Any]],
    *,
    titles: dict[str, Any] | None = None,
    revision: str = "r1",
) -> AniListAdapter:
    """AniList 픽스처 — 캐릭터 이미지 + (선택) 작품 타이틀 3종(`native`/`romaji`/`english`)."""
    return AniListAdapter(
        FakeTransport(
            responses={
                "anilist_characters": {"characters": characters},
                "anilist_titles": {"title": titles or {}, "revision": revision},
            }
        ),
        backoff=no_sleep(),
    )
