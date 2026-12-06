"""회차 축 3튜플 정규화 + 갭 감지(차단형) + 정수 편입·제외 목록.

입력 = Fandom 회차 페이지 집합(`DiscoveredPage`) → 출력 = `AxisResult`(3튜플 목록 + 축 제외 목록 +
시즌 폴백 큐 + 갭)..

규칙:
  - **정수 방영 번호가 있는 페이지만** 축 편입 — 무번호(총집편·OVA·스페셜)·소수(13.5)·접미 붙은
    특별편(23β·25-OVA)은 제외 + 제외 목록 기록(축 오염 차단).
  - **통산 번호가 양수가 아니면 특별편 제외** — 통산 축은 1-기반이라 0·음수는 통산 회차가
    아니다. 극장판 연동 스페셜이 그 자리를 쓴다(실측 원피스 "Episode 0").
  - `ordinal` = 정수 방영 번호(통산 — 우리 회차번호 = 방영 회차번호).
  - `season` = 렌더된 pageprops season. 결측은 인접 단조성으로 보간, 보간 불가면 온보딩 설정 폴백 큐.
  - `in_season_no` = 시즌 내 ordinal 오름차순 순위(1부터). 시즌 미확정 항은 None(폴백 후 확정).
  - **갭 감지(차단형)**: 편입 ordinal의 [min, max] 구간에서 누락 정수 = 갭 → 다음 단계 진입 차단.

LLM 값 사용 금지(회차 좌표는 코드 스탬프) — 시즌 라벨은 이 매핑에서만 결정적으로 파생한다.
"""

from __future__ import annotations

import re

from adapters.base import AXIS_AUTHORITY, Provenance

from pipeline.collect.types import (
    EXCLUDE_DECIMAL,
    EXCLUDE_NO_NUMBER,
    EXCLUDE_SPECIAL,
    SEASON_SOURCE_FANDOM,
    AxisEntry,
    AxisResult,
    DiscoveredPage,
    ExcludedPage,
)

# 번호 바로 뒤에 붙은 특별편 표기 — 그리스 문자(「23β」 = 23화의 다른 결말판), 하이픈 + 영문
# (「25-OVA」·「24-SP」), 또는 작은따옴표·프라임(「25'」·「26′」 = 그 회차를 대신하는 다른 판). 실측 슈타인즈
# 게이트: 위키가 이런 문서에 TV 회차와 같은 번호 칸을 쓰고, 종전 번호 읽기는 앞의 숫자만 떼어 「23β」가
# 23화 자리를, 「25-SP」가 25화 자리를 다퉜다. 실측 에반게리온: 극장판 「Episode 25'」·「Episode 26'」가 TV
# 25·26화 번호를 받아 방영일이 1년 넘게 먼 문서끼리 같은 번호를 다퉜고, 작품 칸이 없는 위키라 작품 선택이
# 멈춰 축이 0행이 됐다. 따옴표 뒤에 글자가 바로 이어지면(「5's」 소유격) 이 표기가 아니다. 숫자 뒤 영문 한
# 글자(「12a」)·하이픈 + 숫자(「1-2」 합본)도 이 표기가 아니다(종전 읽기 그대로). 전송 어댑터가 같은 정의로
# 번호 토큰 끝을 잡는다.
SPECIAL_NUMBER_SUFFIX = re.compile(r"[-\u2010\u2013][A-Za-z]+|[\u0370-\u03ff]+|['\u2032](?!\w)")
_SUFFIXED_NUMBER = re.compile(r"\d+(?:\.\d+)?(?:" + SPECIAL_NUMBER_SUFFIX.pattern + ")")


def is_suffixed_special(raw: str | None) -> bool:
    """번호에 특별편 접미가 붙었는가(「23β」·「25-OVA」) — 정규 회차 번호가 아니다."""
    return raw is not None and _SUFFIXED_NUMBER.fullmatch(raw.strip()) is not None


def _parse_integer_ordinal(raw: str | None) -> int | None:
    """정수 방영 번호만 반환. 무번호(None)·소수·비정수는 None(축 제외 대상)."""
    if raw is None:
        return None
    text = raw.strip()
    if not text.isdigit():  # '13.5'·'SP'·'' 전부 비정수 → 제외
        return None
    return int(text)


def is_special_ordinal(ordinal: int) -> bool:
    """특별편 판별 — **통산 번호가 양수가 아닌 회차**. 규칙이 구조적이라 과차단이 불가능하다.

    통산 축은 1-기반이다(계약 ⓔ · 회차 범위 파서의 `1 <= start` 검증과 같은 축). 위키가 양수 통산
    번호를 준 페이지는 형태가 무엇이든 통산 축의 일원이므로 제목 어휘(Film·Movie·Special·OVA)로
    거르지 않는다 — 그런 규칙은 제목으로 회차를 명명하는 위키에서 **정규 회차를 통째로 제외**하는
    게시 공백을 만든다(실패 방향 = 제외 안 함). 0 이하만 걸러도 실측 오염(Episode 0)은 전부 잡힌다.
    """
    return ordinal <= 0


def _exclusion_reason(raw: str | None) -> str:
    """제외 사유 분류 — 무번호 vs 소수 vs 접미 붙은 특별편(진단·제외 목록 기록용).

    접미 특별편은 `special`이되 **통산 좌표를 싣지 않는다**: 그 숫자는 정규 회차의 번호라(「23β」의 23은
    정규 23화) 좌표로 실으면 소급 정리가 정규 회차의 산출을 지운다.
    """
    if raw is None or raw.strip() == "":
        return EXCLUDE_NO_NUMBER
    if is_suffixed_special(raw):
        return EXCLUDE_SPECIAL
    if "." in raw:
        return EXCLUDE_DECIMAL
    return EXCLUDE_NO_NUMBER


def _interpolate_seasons(pairs: list[tuple[int, int | None]]) -> tuple[dict[int, int], list[int]]:
    """인접 단조성 시즌 보간. 반환 = (ordinal→season 확정 맵, 보간 불가 ordinal 목록).

    ordinal 오름차순 `pairs`에서 결측(None) 시즌을 인접 known으로 채운다:
      - 양쪽 known 동일 → 채움 · 양쪽 known 불일치(경계 모호) → 폴백 큐
      - 한쪽만 known → 그쪽으로 단조 확장(전/후 경계 결측) · 양쪽 부재 → 폴백 큐(다중시즌 pageprops 전무)
    """
    n = len(pairs)
    resolved: dict[int, int] = {}
    fallback: list[int] = []
    for i, (ordinal, season) in enumerate(pairs):
        if season is not None:
            resolved[ordinal] = season
            continue
        prev_season = next((pairs[j][1] for j in range(i - 1, -1, -1) if pairs[j][1] is not None), None)
        next_season = next((pairs[j][1] for j in range(i + 1, n) if pairs[j][1] is not None), None)
        if prev_season is not None and next_season is not None:
            if prev_season == next_season:
                resolved[ordinal] = prev_season
            else:
                fallback.append(ordinal)  # 경계 모호(prev < next) — 온보딩 설정 폴백
        elif prev_season is not None:
            resolved[ordinal] = prev_season  # 후미 결측 → 직전 시즌 단조 확장
        elif next_season is not None:
            resolved[ordinal] = next_season  # 선두 결측 → 직후 시즌 단조 확장
        else:
            fallback.append(ordinal)  # 시즌 known 전무(다중시즌 pageprops 부재) → 폴백
    return resolved, fallback


def detect_gaps(ordinals: list[int]) -> tuple[int, ...]:
    """편입 ordinal의 [min, max]에서 누락 정수 = 갭(차단형 종료 조건 재료). 0/1개면 갭 없음.

    통산 축 연속성 검증(수집 종료 조건 — DAG ① · 케이스 9). verdict가 재산출 가능.
    """
    if len(ordinals) < 2:
        return ()
    present = set(ordinals)
    return tuple(n for n in range(min(ordinals), max(ordinals) + 1) if n not in present)


def normalize_axis(pages: list[DiscoveredPage]) -> AxisResult:
    """회차 페이지 집합 → 3튜플 축 + 축 제외 목록 + 시즌 폴백 큐 + 갭.

    권위 소스 검증: provenance.source != Fandom(계약 ⓔ)인 페이지는 축 정규화 입력이 아니다(TMDB 등은
    매핑 테이블 경유 — assets.py). 여기선 Fandom 산출만 받는다는 전제를 assert로 못 박는다.
    """
    included: list[DiscoveredPage] = []
    excluded: list[ExcludedPage] = []
    for page in pages:
        ordinal = _parse_integer_ordinal(page.raw_number)
        if ordinal is None:
            excluded.append(ExcludedPage(page.title, _exclusion_reason(page.raw_number), page.raw_number))
            continue
        if is_special_ordinal(ordinal):  # — 통산 밖(축·시즌 파생·메타·매핑 전부에서 제외)
            excluded.append(
                ExcludedPage(page.title, EXCLUDE_SPECIAL, page.raw_number, ordinal=ordinal)
            )
            continue
        included.append(page)

    # 중복 ordinal 방지 + 결정적 정렬(같은 번호 페이지 혼입은 첫 발견 우선 — 진단은 제외 목록에).
    included.sort(key=lambda p: _parse_integer_ordinal(p.raw_number) or 0)
    seen: set[int] = set()
    unique: list[DiscoveredPage] = []
    for page in included:
        ordinal = _parse_integer_ordinal(page.raw_number)
        assert ordinal is not None  # _parse 통과분만 included
        if ordinal in seen:
            excluded.append(ExcludedPage(page.title, EXCLUDE_NO_NUMBER, page.raw_number))
            continue
        seen.add(ordinal)
        unique.append(page)

    pairs = [(int(p.raw_number), p.season) for p in unique]  # type: ignore[arg-type]
    season_map, fallback = _interpolate_seasons(pairs)

    # in_season_no = 시즌 내 ordinal 오름차순 순위(1부터). 시즌 미확정 항은 None.
    by_season: dict[int, list[int]] = {}
    for ordinal, season in season_map.items():
        by_season.setdefault(season, []).append(ordinal)
    for ordinals in by_season.values():
        ordinals.sort()
    in_season_no: dict[int, int] = {}
    for ordinals in by_season.values():
        for rank, ordinal in enumerate(ordinals, start=1):
            in_season_no[ordinal] = rank

    entries: list[AxisEntry] = []
    for page in unique:
        ordinal = int(page.raw_number)  # type: ignore[arg-type]
        season = season_map.get(ordinal)
        entries.append(
            AxisEntry(
                ordinal=ordinal,
                season=season,
                in_season_no=in_season_no.get(ordinal),
                title=page.title,
                # 계약 ⓔ — 축 권위 소스는 Fandom 단일. revision은 페이지 리비전(멱등 키의 축).
                provenance=Provenance(source=AXIS_AUTHORITY, revision=page.revision),
                air_date=page.air_date,  # TMDB 매핑 키(제목/방영일 매칭)
                episode_title=page.episode_title,  # TMDB 매핑 2순위 키(페이지 제목과 별도 축)
                season_source=SEASON_SOURCE_FANDOM if season is not None else None,
            )
        )

    ordinals_present = [e.ordinal for e in entries]
    gaps = detect_gaps(ordinals_present)

    return AxisResult(
        entries=tuple(entries),
        excluded=tuple(excluded),
        season_fallback_ordinals=tuple(sorted(fallback)),
        gaps=gaps,
        ordinals_by_season={s: tuple(o) for s, o in sorted(by_season.items())},
    )


def build_sanitize_axis(result: AxisResult) -> dict[tuple[int, int], int]:
    """(시즌, 시즌내화) → 통산 매핑 — 살균의 3튜플 환산 근거(sanitize.py 소비).

    시즌 미확정(폴백 큐) 항은 매핑에 넣지 않는다(환산 불가 → 살균이 보수 드롭).
    """
    mapping: dict[tuple[int, int], int] = {}
    for entry in result.entries:
        if entry.season is not None and entry.in_season_no is not None:
            mapping[(entry.season, entry.in_season_no)] = entry.ordinal
    return mapping
