"""작품·회차 메타 — 작품 타이틀 3종+KO·회차명 en/ko의 영속 정본(마이그레이션 0026 2테이블).

「작품 타이틀 수집」의 구현:

  - **작품 축**(`anime_meta`, 1행/작품): AniList `title.native/romaji/english` 3종 + TMDB(ko-KR) KO
    작품명. KO 미확보는 **비차단**(잡 실패 아님) — `title_ko`를 null로 남긴다. 미확보 표시는 영속
    컬럼이 아니라 **계약 표면 산출값 `title_ko IS NULL`**이다(수기 입력 시 자동 해소).
  - **회차 축**(`anime_meta_episode`, 1행/회차): 회차명 en/ko + **양 축 각각 provenance**.
  - **수기 우선**: provenance=`manual` 값은 재수집이 덮지 않는다(upsert가 provenance
    축으로 보호, 회차명 en 교정분도 동일). 수집 결측(None)도 기존 값을 지우지 않는다 — 소스 일시
    결측이 확보된 값을 소실시키면 재수집이 파괴적 연산이 된다.
  - **교정 마커**(대상 필드·**마지막 교정 시각**): 쓰기 = 수기 교정(쓰기 계약 ④의
    **저장 의미론** — 어드민 표면인 SQL 함수 자체는 소유) · 감지 = 증분 잡 ·
    **소화 완료 클리어는 조건부**(compare-and-clear): 잡이 읽은 교정 시각과 일치할 때만 지운다.
    소화 중 도착한 신규 교정은 시각 불일치로 마커가 남아 다음 잡이 재처리한다(유실 구조적 차단).
  - **유도 기록**(`roster_resolution`)의 쓰기 주체는 process다 — DDL 소유와 갈리는 크로스
    슬라이스 접점이라 이 모듈은 자료형·보존만 책임진다.

⚠️ **회차명 이중 영속 금지**: 회차 제목 영속의 정본은 이 모듈(`anime_meta_episode`)이다. 기존 수집
자산 경로(`assets.py` — 0007 `asset_episode_title`)에 같은 값을 이중으로 쓰지 않는다(0007엔 수기
우선 축이 없어 양쪽에 쓰면 계약 ④ 교정이 한쪽에만 반영돼 조용한 드리프트가 쌓인다 — migrations
0026 주석·README). 0007 회차 제목의 폐기는 `[미정 — 소비처 전환과 함께 확정]`.
"""

from __future__ import annotations

from collections.abc import Iterable, Mapping
from dataclasses import dataclass, replace
from datetime import datetime
from typing import Any

from adapters.anilist import AniListTitles
from adapters.tmdb import TmdbShowMeta

from pipeline.collect.assets import EpisodeTitle
from pipeline.collect.types import AxisEntry

# provenance 축(0026 CHECK) — 수집분/수기분. 수기가 수집에 우선한다.
PROVENANCE_COLLECTED = "collected"
PROVENANCE_MANUAL = "manual"
PROVENANCES = frozenset({PROVENANCE_COLLECTED, PROVENANCE_MANUAL})

# 교정 마커의 소화 축은 **마지막 교정 시각**이다(0029) — 상태 열거가 아니다. 클리어가
# "잡이 읽은 그 교정"만 지우려면 판별값이 필요하고, 소화 중 도착한 신규 교정은 시각이 달라 남는다.

# 계약 ④ `field` enum — 작품 축 1종 · 회차 축 2종.
FIELD_TITLE_KO = "title_ko"
FIELD_EPISODE_TITLE_EN = "episode_title_en"
FIELD_EPISODE_TITLE_KO = "episode_title_ko"
ANIME_CORRECTION_FIELDS = frozenset({FIELD_TITLE_KO})
EPISODE_CORRECTION_FIELDS = frozenset({FIELD_EPISODE_TITLE_EN, FIELD_EPISODE_TITLE_KO})
CORRECTION_FIELDS = ANIME_CORRECTION_FIELDS | EPISODE_CORRECTION_FIELDS


class MetaCorrectionRejected(ValueError):
    """수기 교정 입력 위반 — 계약 ④ "위반 = 예외(명시 거부)"(빈 값·enum 밖 필드·회차 부재)."""


def _clean(value: str | None) -> str | None:
    """공백-only는 미확보로 정규화한다 — 공백 문자열이 '확보'로 오판되면 미확보 잔량이 과소 보고된다."""
    if value is None:
        return None
    stripped = value.strip()
    return stripped or None


def _check_pair(value: str | None, provenance: str | None, label: str) -> None:
    """0026 provenance CHECK의 코드 레이어 검증 — 값↔provenance는 함께 있거나 함께 비어야 한다.

    provenance 없는 값은 재수집 upsert가 수기 여부를 판별할 수 없어 보호가 뚫린다.
    """
    if (value is None) != (provenance is None):
        msg = f"{label} 값↔provenance 불일치(둘 다 있거나 둘 다 없어야 함): {value!r}/{provenance!r}"
        raise ValueError(msg)
    if provenance is not None and provenance not in PROVENANCES:
        msg = f"{label} provenance 어휘 밖: {provenance!r}"
        raise ValueError(msg)


def _check_marker(field: str | None, corrected_at: datetime | None, allowed: frozenset[str]) -> None:
    """0029 교정 마커 CHECK — 두 컬럼은 함께 존재하거나 함께 빈다(클리어 = 둘 다 NULL)."""
    if (field is None) != (corrected_at is None):
        msg = f"교정 마커 쌍 불일치(둘 다 있거나 둘 다 없어야 함): {field!r}/{corrected_at!r}"
        raise ValueError(msg)
    if field is not None and field not in allowed:
        msg = f"교정 대상 필드가 이 축의 어휘 밖: {field!r}"
        raise ValueError(msg)


@dataclass(frozen=True)
class AnimeMeta:
    """작품 축 1행 — 타이틀 3종+KO·로스터 해소 기록·교정 마커(`anime_meta`).

    KO 미확보 마커 컬럼은 **두지 않는다** — 계약 표면이 `title_ko IS NULL`로 산출한다(0026 주석).
    """

    anime_id: int
    title_native: str | None = None
    title_romaji: str | None = None
    title_english: str | None = None
    title_ko: str | None = None
    title_ko_provenance: str | None = None
    roster_resolution: Mapping[str, Any] | None = None  # 쓰기 주체 = process
    correction_field: str | None = None
    corrected_at: datetime | None = None  # 마지막 교정 시각(compare-and-clear 판별값)

    def __post_init__(self) -> None:
        _check_pair(self.title_ko, self.title_ko_provenance, "title_ko")
        _check_marker(self.correction_field, self.corrected_at, ANIME_CORRECTION_FIELDS)


@dataclass(frozen=True)
class AnimeMetaEpisode:
    """회차 축 1행 — 회차명 en/ko(각 축 provenance)·교정 마커(`anime_meta_episode`).

    회차 식별은 `episode_axis`와 같은 논리 참조 `(anime_id, 통산 회차)`(코드 스탬프).
    """

    anime_id: int
    episode_ordinal: int
    episode_title_en: str | None = None
    episode_title_en_provenance: str | None = None
    episode_title_ko: str | None = None
    episode_title_ko_provenance: str | None = None
    correction_field: str | None = None
    corrected_at: datetime | None = None  # 마지막 교정 시각(compare-and-clear 판별값)

    def __post_init__(self) -> None:
        _check_pair(self.episode_title_en, self.episode_title_en_provenance, "episode_title_en")
        _check_pair(self.episode_title_ko, self.episode_title_ko_provenance, "episode_title_ko")
        _check_marker(self.correction_field, self.corrected_at, EPISODE_CORRECTION_FIELDS)


@dataclass(frozen=True)
class MetaCorrection:
    """미소화 교정 마커 1건(부분 인덱스 조회 대응) — 증분 잡의 감지 결과.

    `corrected_at`은 **클리어의 판별값**이다 — 소화를 마친 잡은 자기가 읽은 이 시각과 현재 값이
    같을 때만 마커를 지운다.
    """

    anime_id: int
    field: str
    corrected_at: datetime
    episode_ordinal: int | None = None  # None = 작품 축


# ── 수집(collected) ──────────────────────────────────────────────────
def build_anime_meta(
    anime_id: int,
    *,
    titles: AniListTitles | None = None,
    show: TmdbShowMeta | None = None,
) -> AnimeMeta:
    """AniList 타이틀 3종 + TMDB(ko-KR) KO 작품명 → 작품 축 1행(provenance=collected).

    KO 미확보(어댑터 부재·응답 결측)는 **비차단** — `title_ko=None`으로 남기고 잡을 실패시키지
    않는다(spec 케이스 31). 어댑터가 부재하면(None) 그 축은 통째로 미확보다.
    """
    title_ko = _clean(show.title_ko) if show is not None else None
    return AnimeMeta(
        anime_id=anime_id,
        title_native=_clean(titles.native) if titles is not None else None,
        title_romaji=_clean(titles.romaji) if titles is not None else None,
        title_english=_clean(titles.english) if titles is not None else None,
        title_ko=title_ko,
        title_ko_provenance=PROVENANCE_COLLECTED if title_ko is not None else None,
    )


def build_episode_meta(
    anime_id: int,
    entries: Iterable[AxisEntry],
    titles_by_ordinal: Mapping[int, EpisodeTitle],
) -> tuple[AnimeMetaEpisode, ...]:
    """받은 축 회차마다 1행 — 확보분은 값+provenance=collected, 미확보분은 값·provenance 둘 다 null.

    미확보 회차도 행을 남기는 이유: 계약 표면(`v_anime_meta`)의 회차 목록이자 수기 교정(계약 ④
    `episode_title_*`)의 대상 행이라, 행이 없으면 어드민이 '무엇이 미확보인지'를 볼 수 없다.
    """
    rows: list[AnimeMetaEpisode] = []
    for entry in entries:
        title = titles_by_ordinal.get(entry.ordinal)
        title_en = _clean(title.title_en) if title is not None else None
        title_ko = _clean(title.title_ko) if title is not None else None
        rows.append(
            AnimeMetaEpisode(
                anime_id=anime_id,
                episode_ordinal=entry.ordinal,
                episode_title_en=title_en,
                episode_title_en_provenance=PROVENANCE_COLLECTED if title_en else None,
                episode_title_ko=title_ko,
                episode_title_ko_provenance=PROVENANCE_COLLECTED if title_ko else None,
            )
        )
    return tuple(rows)


# ── 재수집 upsert(수기 우선 보호) ─────────────────────────────────────
def _merge_axis(
    existing_value: str | None,
    existing_provenance: str | None,
    incoming_value: str | None,
    *,
    authoritative: bool = False,
) -> tuple[str | None, str | None]:
    """값 1축의 재수집 병합 — 수기 우선 + 결측 비파괴(권위적 결측은 예외).

    - 기존이 `manual`이면 그대로 둔다(재수집 비덮어쓰기, spec 케이스 32).
    - 수집값이 결측이면 기존 값을 유지한다(소스 일시 결측이 확보분을 지우지 않는다).
    - **권위적 결측**(`authoritative` + 값 없음)만 기존 수집값을 지운다: 소스가 응답했고 그 안에
      이 회차에 결합할 항목이 없다고 판정된 경우다. 남겨 두면 이전에 **잘못 결합된 제목이 영구히
      게시된다** — 오제목 게시가 결손보다 무겁다. 결손은 큐·빈칸으로 드러나지만 오제목은
      마커조차 없다.
    - 그 외에는 수집값으로 갱신하고 provenance=`collected`.
    """
    if existing_provenance == PROVENANCE_MANUAL:
        return existing_value, existing_provenance
    if incoming_value is None:
        if authoritative:
            return None, None  # 권위적 결측 — 미확보 행으로 되돌린다(어드민 교정 대상)
        return existing_value, existing_provenance
    return incoming_value, PROVENANCE_COLLECTED


def merge_anime_meta(existing: AnimeMeta | None, incoming: AnimeMeta) -> AnimeMeta:
    """작품 축 재수집 병합. 교정 마커·유도 기록은 수집이 건드리지 않는다(각 소화·쓰기 대상)."""
    if existing is None:
        return incoming
    title_ko, title_ko_provenance = _merge_axis(
        existing.title_ko, existing.title_ko_provenance, incoming.title_ko
    )
    return replace(
        existing,
        # AniList 3종은 계약 ④ 교정 대상이 아니라 provenance 축이 없다 — 수집값으로 갱신하되
        # 결측은 기존 유지(같은 비파괴 규칙).
        title_native=incoming.title_native or existing.title_native,
        title_romaji=incoming.title_romaji or existing.title_romaji,
        title_english=incoming.title_english or existing.title_english,
        title_ko=title_ko,
        title_ko_provenance=title_ko_provenance,
    )


def merge_episode_meta(
    existing: AnimeMetaEpisode | None, incoming: AnimeMetaEpisode, *, authoritative: bool = False
) -> AnimeMetaEpisode:
    """회차 축 재수집 병합 — en/ko **각 축 독립**으로 수기 우선(en 교정분도 동일 보호).

    `authoritative`는 이번 수집이 그 회차의 제목을 **확정적으로 판정했는가**다(소스가 회차 목록을
    돌려줬고 결합할 항목이 없었다). 참이면 결측이 기존 수집값을 지운다 — 잘못 결합돼 이미 적재된
    제목의 유일한 정정 경로다. 기본이 거짓인 이유: 소스 미조회·부분 응답의 결측이 확보분을
    지우면 게시 표면에서 제목이 사라진다(케이스 32).
    """
    if existing is None:
        return incoming
    title_en, title_en_provenance = _merge_axis(
        existing.episode_title_en,
        existing.episode_title_en_provenance,
        incoming.episode_title_en,
        authoritative=authoritative,
    )
    title_ko, title_ko_provenance = _merge_axis(
        existing.episode_title_ko,
        existing.episode_title_ko_provenance,
        incoming.episode_title_ko,
        authoritative=authoritative,
    )
    return replace(
        existing,
        episode_title_en=title_en,
        episode_title_en_provenance=title_en_provenance,
        episode_title_ko=title_ko,
        episode_title_ko_provenance=title_ko_provenance,
    )


# ── 수기 교정(계약 ④의 저장 의미론) · 마커 소화 ────────────────────────
def apply_anime_correction(meta: AnimeMeta, field: str, value: str, *, at: datetime) -> AnimeMeta:
    """작품 축 수기 교정 — **즉시 반영** + provenance=`manual` + 교정 시각 기록.

    잡 실행을 기다리지 않는다(검수 리드타임). 파급(로스터 재유도)은 다음 증분 잡이
    이 마커를 감지해 수행하고, 소화 완료 시 **조건부**로 클리어한다.
    """
    cleaned = _clean(value)
    if cleaned is None:
        raise MetaCorrectionRejected("교정 값이 비어 있다(비공백 필수 — 계약 ④ 검증)")
    if field not in ANIME_CORRECTION_FIELDS:
        raise MetaCorrectionRejected(f"작품 축 교정 대상이 아니다: {field!r}")
    return replace(
        meta,
        title_ko=cleaned,
        title_ko_provenance=PROVENANCE_MANUAL,
        correction_field=field,
        corrected_at=at,
    )


def apply_episode_correction(
    row: AnimeMetaEpisode, field: str, value: str, *, at: datetime
) -> AnimeMetaEpisode:
    """회차 축 수기 교정 — 즉시 반영 + provenance=`manual` + 교정 시각 기록."""
    cleaned = _clean(value)
    if cleaned is None:
        raise MetaCorrectionRejected("교정 값이 비어 있다(비공백 필수 — 계약 ④ 검증)")
    if field not in EPISODE_CORRECTION_FIELDS:
        raise MetaCorrectionRejected(f"회차 축 교정 대상이 아니다: {field!r}")
    if field == FIELD_EPISODE_TITLE_EN:
        updated = replace(
            row, episode_title_en=cleaned, episode_title_en_provenance=PROVENANCE_MANUAL
        )
    else:
        updated = replace(
            row, episode_title_ko=cleaned, episode_title_ko_provenance=PROVENANCE_MANUAL
        )
    return replace(updated, correction_field=field, corrected_at=at)


def clear_anime_correction(meta: AnimeMeta, *, corrected_at: datetime) -> tuple[AnimeMeta, bool]:
    """마커 **조건부 클리어**(compare-and-clear). 반환 = (행, 실제로 지웠는가).

    잡이 소화 시작 시 읽은 교정 시각과 현재 값이 같을 때만 지운다. 소화 중 새 교정이 도착했으면
    시각이 달라 마커가 남고 다음 잡이 재처리한다 — 무조건 클리어는 그 교정을 조용히 유실시킨다.
    """
    if meta.correction_field is None or meta.corrected_at != corrected_at:
        return meta, False
    return replace(meta, correction_field=None, corrected_at=None), True


def clear_episode_correction(
    row: AnimeMetaEpisode, *, corrected_at: datetime
) -> tuple[AnimeMetaEpisode, bool]:
    """회차 축 마커 조건부 클리어(compare-and-clear). 반환 = (행, 실제로 지웠는가)."""
    if row.correction_field is None or row.corrected_at != corrected_at:
        return row, False
    return replace(row, correction_field=None, corrected_at=None), True
