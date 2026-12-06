"""collect 공통 도메인 타입 — 슬라이스 전 모듈이 공유하는 자료형.

명명 규약(전역 확정):
  - 통산 필드 = `episode_ordinal`(계약 ⓑ — 멱등 키 `(anime_id, episode_ordinal, source_revision)`의 축).
    `episodeAbsolute`는 FE view payload 전용이라 이 슬라이스에서 쓰지 않는다.
  - 3튜플 = `(season, in_season_no, ordinal)`. 시즌 값 = 렌더된 pageprops season만(위키텍스트·TMDB 아님).
"""

from __future__ import annotations

from dataclasses import dataclass, field

from adapters.base import Provenance

__all__ = [
    "AxisEntry",
    "AxisResult",
    "DiscoveredPage",
    "ExcludedPage",
    "Provenance",
]

# 축 제외 사유(무번호·소수, 14위키 실측상 Episodes 카테고리 혼입).
EXCLUDE_NO_NUMBER = "no_number"  # 총집편·OVA·스페셜(무번호)
EXCLUDE_DECIMAL = "decimal"  # 소수 번호(13.5 삽입)
# 특별편 — **통산 번호가 양수가 아닌** 회차. 실측: 원피스 "Episode 0"(극장판 Strong World
# 연동, 2010)이 통산 0번으로 축에 앉아 시즌 파생이 한 칸씩 밀렸다(통산 1화 = S1·2화 표기).
EXCLUDE_SPECIAL = "special"

# 시즌 라벨의 출처(`AxisEntry.season_source`). 축 권위(통산 번호·회차 집합)는 언제나 Fandom이고, 이 값은
# 시즌 라벨만의 출처다 — Fandom이 회차마다 시즌을 싣지 않는 위키에서는 등록된 AniList 시즌별 회차 수로
# 채운다(`season_fill`). 어느 쪽인지 남겨야 경계가 틀렸을 때 원인을 따라갈 수 있다.
SEASON_SOURCE_FANDOM = "fandom"
SEASON_SOURCE_ANILIST = "anilist"

# 회차 발견 패턴(진단 — 단일 수집 진입점, "글루 러너 병존 금지").
DISCOVERY_INLINE = "inline"  # `Episode N` 직접 명명(주술회전 유형)
DISCOVERY_TITLE_REDIRECT = "title_redirect"  # 제목 명명 + redirect 따라가기(진격·봇치 유형)


@dataclass(frozen=True)
class DiscoveredPage:
    """어댑터가 발견한 회차 페이지 후보 — 축 정규화(axis.py)의 입력.

    `raw_number`는 페이지에서 파싱한 방영 번호 문자열(정수/소수/무번호 — 무번호는 None). `season`은
    렌더된 pageprops season(결측 가능 → 보간 대상). 원문(줄거리 산문)은 여기 담지 않는다(ⓐ — 별도
    plot 조회로 전달·살균 후 폐기).
    """

    title: str
    raw_number: str | None
    season: int | None
    revision: str
    discovery: str = DISCOVERY_INLINE
    air_date: str | None = None  # 인포박스 방영일(ISO) — TMDB 매핑 키(제목/방영일 매칭, 계약 ⓔ)
    # 회차 원제 — **페이지 제목과 별도 축**. 원피스 회차 문서 제목은 "Episode 1"이라 TMDB
    # 회차 원제와 영구 불일치인데, 원제는 렌더 인포박스에 있다(어댑터가 싣는다).
    episode_title: str | None = None
    # 이 문서가 속한 작품 — 인포박스 series 칸(정규화 키). 한 위키에 여러 작품이 살 때(강철의 연금술사
    # 2003·2009, 슈타인즈 게이트·제로) 같은 번호를 다투는 문서를 가르는 재료다(`series_select`). 칸이
    # 없는 위키(운영 작품 전부)는 None이고 이 값은 축 정규화에 쓰이지 않는다.
    series: str | None = None


@dataclass(frozen=True)
class AxisEntry:
    """회차축 3튜플 정규화 결과 1행 — `episode_axis` 소유 테이블의 축 표현.

    `season`·`in_season_no`가 None인 항은 시즌 보간 불가로 온보딩 설정 폴백 큐에 오른 회차다(ordinal은
    항상 확정 — 축 연속성·게이팅의 권위). `canon|filler`·`filler_arc_id`는 필러 스탬프(filler.py) 이후
    채워진다.
    """

    ordinal: int
    season: int | None
    in_season_no: int | None
    title: str
    provenance: Provenance
    classification: str = "canon"  # 'canon' | 'filler' (필러 스탬프가 확정)
    filler_arc_id: str | None = None
    air_date: str | None = None  # 방영일(TMDB 매핑 키 — 제목/방영일 매칭, 계약 ⓔ)
    # 회차 원제(TMDB 매핑 2순위 키) — `title`(위키 페이지 제목)과 별도 축. 축 권위는 그대로 Fandom
    # 단일이고 이 값도 Fandom 산출이다(TMDB 제목을 여기 싣지 않는다 — 매핑 테이블 경유, ⓔ).
    episode_title: str | None = None
    # 시즌 라벨의 출처 — SEASON_SOURCE_FANDOM(pageprops·인접 보간) | SEASON_SOURCE_ANILIST(시즌 채움).
    # 시즌이 없으면 None이다.
    season_source: str | None = None
    # 이 축을 세운 규칙 — None이면 종전 위키 축이다. 방영 중 경로(`pipeline.collect.airing`)가
    # 세운 축의 행에만 값이 있고, 다음 잡이 이 값을 보고 같은 경로를 탄다.
    axis_rule: str | None = None


@dataclass(frozen=True)
class ExcludedPage:
    """축 제외 목록 1행 — 축 편입 제외 사유(무번호·소수 · 특별편).

    `ordinal`은 **특별편 제외분에만** 실린다(무번호·소수는 통산 번호 자체가 없다). 이 값이 있어야
    이미 축에 앉아 있던 오염 행을 소급 정리할 수 있다 — 제외 규칙만 고치면 신규 수집분만 깨끗해지고
    기존 DB의 통산 0번 행은 영원히 남는다.
    """

    title: str
    reason: str  # EXCLUDE_NO_NUMBER | EXCLUDE_DECIMAL | EXCLUDE_SPECIAL
    raw_number: str | None
    ordinal: int | None = None  # 특별편 제외분의 통산 번호(소급 정리 대상 좌표)


@dataclass(frozen=True)
class AxisResult:
    """회차축 정규화 산출 — 3튜플 목록 + 축 제외 목록 + 시즌 폴백 큐 + 갭(차단형 종료 조건 재료).

    갭은 통산 축 연속성 위반(누락 ordinal). 비어 있지 않으면 수집 종료 조건 미달(차단형 — 케이스 9).
    """

    entries: tuple[AxisEntry, ...]
    excluded: tuple[ExcludedPage, ...] = ()
    season_fallback_ordinals: tuple[int, ...] = ()  # 보간 불가 → 온보딩 설정 폴백 큐(케이스 8)
    gaps: tuple[int, ...] = ()  # 누락 ordinal(차단형 — 케이스 9)
    ordinals_by_season: dict[int, tuple[int, ...]] = field(default_factory=dict)

    @property
    def has_gap(self) -> bool:
        return len(self.gaps) > 0
