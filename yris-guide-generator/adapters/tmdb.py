"""TMDB 어댑터 — 한글 회차 제목 + 회차 매핑 테이블(제목/방영일 매칭).

계약 ⓔ 준수: TMDB 산출은 회차축 권위가 **아니다** — 회차 매핑 테이블(제목/방영일 매칭 + 수동 교정)을
거쳐 Fandom 통산화에 결합한다. 매핑 불가 항목은 **fail-loud 마커 + 수동 교정 큐**(격리-진행, Fandom
축 권위 유지 — 쿨 분할·스페셜·리캡에서 소스 간 번호 체계가 흔히 어긋남). 한글 제목 흡수는 글로서리
경로로 이어지나, 이 슬라이스는 **흡수 지점**(전 회차 제목 산출)까지다.
"""

from __future__ import annotations

from collections.abc import Mapping
from dataclasses import dataclass
from typing import Any

from adapters.base import Backoff, Transport, fetch

SOURCE_ID = "tmdb"


@dataclass(frozen=True)
class TmdbShowMeta:
    """TMDB 쇼 메타(language=ko-KR) — KO 작품명.

    `title_ko=None` = **미확보**. 잡을 실패시키지 않는다(비차단 — 어드민 수기 입력 대상이고, 미확보
    표시는 계약 표면 산출값 `title_ko IS NULL`이다).
    """

    title_ko: str | None
    revision: str


@dataclass(frozen=True)
class TmdbEpisode:
    """TMDB 회차 엔트리 — Fandom 통산화에 결합하기 전의 원소(제목/방영일 매칭 키 보유)."""

    title_ko: str | None
    title_en: str | None
    air_date: str | None
    tmdb_season: int | None
    tmdb_number: int | None
    revision: str


class TmdbAdapter:
    """TMDB 어댑터 — 한글 회차 제목 소스(축 권위 아님 — 매핑 경유)."""

    source_id = SOURCE_ID

    def __init__(self, transport: Transport, *, backoff: Backoff | None = None) -> None:
        self._transport = transport
        self._backoff = backoff or Backoff()

    def fetch_show_meta(self) -> TmdbShowMeta:
        """KO 작품명(쇼 메타 — `language=ko-KR`). 에러는 예외 승격(ⓒ), 미확보는 None(비차단)."""
        body: Mapping[str, Any] = fetch(
            self._transport,
            "tmdb_show",
            {"language": "ko-KR"},  # KO 작품명 소싱 조건 — 질의 파라미터로 명시.
            source=SOURCE_ID,
            backoff=self._backoff,
        )
        return TmdbShowMeta(
            title_ko=body.get("title_ko"), revision=str(body.get("revision", "r0"))
        )

    def fetch_episodes(self) -> list[TmdbEpisode]:
        """TMDB 회차 목록(한글 제목·방영일 — 매핑 입력). 에러는 예외 승격(ⓒ)."""
        body: Mapping[str, Any] = fetch(
            self._transport, "tmdb_episodes", {}, source=SOURCE_ID, backoff=self._backoff
        )
        episodes: list[TmdbEpisode] = []
        for entry in body.get("episodes", []):
            episodes.append(
                TmdbEpisode(
                    title_ko=entry.get("title_ko"),
                    title_en=entry.get("title_en"),
                    air_date=entry.get("air_date"),
                    tmdb_season=entry.get("season"),
                    tmdb_number=entry.get("number"),
                    revision=str(entry.get("revision", "r0")),
                )
            )
        return episodes
