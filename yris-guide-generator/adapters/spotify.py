"""Spotify Web API 어댑터 — 삽입곡 링크 후보 검색 + 트랙 생존 확인(Client Credentials).

준수 설계를 코드 형태로 지킨다:
  ① **곡 단위 조회만** — `search`(곡명+아티스트)·트랙 단건 조회 2종뿐이다. 카탈로그 열거·페이지
     순회·색인화 경로를 두지 않는다(회수·색인화 금지 조항).
  ② **최소 저장** — 산출은 trackId·URL + 점수 입력 신호(ISRC·앨범명)뿐이고 응답 본문은 어디에도
     영속되지 않는다. ISRC·앨범명은 점수 계산에서만 쓰고 버린다(`song_link` DDL에 컬럼 자체가 없다).
  ③ **AI 격리** — 이 모듈은 `llm/`을 import하지 않는다(응답의 LLM·임베딩·프롬프트 투입 금지).
  ④ 접근 차단(401/403)은 조용히 멈추지 않는다 — `SpotifyAccessDenied`로 승격해 호출측이 수기
     입력 강등 + 관측 마커를 남기게 한다(약관 재량 회수 리스크의 흡수 경로).

토큰 발급·갱신(Client Credentials)은 트랜스포트 뒤다 — 어댑터는 논리 질의만 안다.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING, Any

from adapters.base import AdapterError, Backoff, SourceApiError, Transport, fetch

if TYPE_CHECKING:
    from collections.abc import Mapping

SOURCE_ID = "spotify"

KIND_SEARCH = "spotify_search"
KIND_TRACK = "spotify_track"

# 접근 차단 계열 status(수기 강등 축) — 401 토큰 거부·403 앱 정지·권한 회수.
ACCESS_DENIED_STATUSES = frozenset({401, 403})
# 트랙 부재 status(재검증 사멸 판정 축).
NOT_FOUND_STATUS = 404

_TRACK_URL = "https://open.spotify.com/track/"


class SpotifyAccessDenied(AdapterError):
    """접근 차단(401/403) — 수집 스킵 + 수기 입력 강등(관측 마커, 조용한 수집 중단 금지)."""

    def __init__(self, status: int, kind: str = "") -> None:
        super().__init__(f"spotify 접근 차단: status={status} kind={kind!r}")
        self.status = status
        self.kind = kind


@dataclass(frozen=True)
class SpotifyCandidate:
    """search 후보 — **비영속**(점수 계산 입력). 영속되는 것은 trackId·URL뿐이다."""

    track_id: str
    name: str
    artists: tuple[str, ...] = ()
    album_name: str = ""
    isrc: str = ""

    @property
    def url(self) -> str:
        """식별자 유래 URL(결정적 파생 — 응답의 URL 문자열을 저장하지 않는다)."""
        return track_url(self.track_id)


def track_url(track_id: str) -> str:
    return f"{_TRACK_URL}{track_id}"


def track_id_from_url(url: str) -> str | None:
    """수기 입력 URL에서 **최소 식별자만** 추출(소화 시 식별자 추출·영속).

    `open.spotify.com/track/<id>`(로케일 접두 `/intl-ko/` 포함)와 `spotify:track:<id>` URI만
    받는다. 앨범·아티스트·재생목록 URL은 곡 링크가 아니라서 None(임의 해석 금지).
    """
    text = url.strip()
    for marker in ("/track/", "spotify:track:"):
        if marker in text:
            tail = text.split(marker, 1)[1]
            token = tail.split("?", 1)[0].split("/", 1)[0]
            return token or None
    return None


class SpotifyAdapter:
    """Spotify Web API 어댑터 — 곡 단위 검색·트랙 생존 확인."""

    source_id = SOURCE_ID

    def __init__(self, transport: Transport, *, backoff: Backoff | None = None) -> None:
        self._transport = transport
        self._backoff = backoff or Backoff()

    def search(self, query: str, *, limit: int) -> list[SpotifyCandidate]:
        """곡 1건의 후보 검색(`type=track`). 접근 차단은 `SpotifyAccessDenied`로 승격."""
        body = self._fetch(KIND_SEARCH, {"q": query, "type": "track", "limit": limit})
        tracks = body.get("tracks") or {}
        candidates: list[SpotifyCandidate] = []
        for item in tracks.get("items", []):
            track_id = str(item.get("id", ""))
            if not track_id:
                continue
            external = item.get("external_ids") or {}
            album = item.get("album") or {}
            candidates.append(
                SpotifyCandidate(
                    track_id=track_id,
                    name=str(item.get("name", "")),
                    artists=tuple(
                        str(a.get("name", "")) for a in item.get("artists", []) if a.get("name")
                    ),
                    album_name=str(album.get("name", "")),
                    isrc=str(external.get("isrc", "")),
                )
            )
        return candidates

    def track_alive(self, track_id: str) -> bool:
        """재검증 단건 GET — 404 = 사멸(삭제·비공개). 그 외 에러는 승격(빈 데이터 성공 금지 ⓒ)."""
        try:
            self._fetch(KIND_TRACK, {"id": track_id})
        except SourceApiError as exc:
            if exc.status == NOT_FOUND_STATUS:
                return False
            raise
        return True

    def _fetch(self, kind: str, params: Mapping[str, Any]) -> Mapping[str, Any]:
        try:
            return fetch(self._transport, kind, params, source=SOURCE_ID, backoff=self._backoff)
        except SourceApiError as exc:
            if exc.status in ACCESS_DENIED_STATUSES:
                raise SpotifyAccessDenied(exc.status, kind) from exc
            raise
