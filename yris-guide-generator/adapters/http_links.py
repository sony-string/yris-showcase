"""삽입곡 링크 소스 실 트랜스포트 — YouTube Data API v3 · Spotify Web API.

두 소스의 응답 형태는 어댑터(`adapters.youtube`·`adapters.spotify`)가 **공식 응답 그대로** 읽도록
쓰여 있어 정규화가 필요 없다. 이 층이 하는 일은 인증과 엔드포인트 매핑뿐이다:

  - **YouTube**: `key=` 쿼리 파라미터(`YOUTUBE_API_KEY` — 프로브 실증).
  - **Spotify**: Client Credentials로 토큰을 받아 `Authorization: Bearer`. **토큰 캐시**를 여기 둔다
    (만료 1시간) — 곡마다 토큰을 새로 받으면 곡 수만큼 인증 호출이 늘고, 그 자체가 접근 회수 리스크다.

⚠️ **AI 격리**: 이 모듈은 `llm/`을 import하지 않는다. 응답은 어댑터의 결정론 점수 함수로만
흐르고 프롬프트·임베딩 경로에 닿지 않는다 — 코드 경계로 강제한다.
"""

from __future__ import annotations

import base64
import time
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from adapters.base import ApiResponse

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping

    from adapters.http import HttpSession

YOUTUBE_BASE_URL = "https://www.googleapis.com/youtube/v3"
SPOTIFY_API_URL = "https://api.spotify.com/v1"
SPOTIFY_TOKEN_URL = "https://accounts.spotify.com/api/token"

# 토큰 만료 여유(초) — 경계에서 만료된 토큰으로 쏘지 않게 앞당겨 갱신한다.
_TOKEN_SKEW_SECONDS = 60


@dataclass
class YoutubeTransport:
    """`adapters.base.Transport` 구현 — search.list · videos.list 2종만(공식 API 단독)."""

    session: HttpSession
    api_key: str

    def request(self, kind: str, params: Mapping[str, Any]) -> ApiResponse:
        if kind == "youtube_search":
            return self.session.get(
                f"{YOUTUBE_BASE_URL}/search",
                params={
                    "part": "snippet",
                    "q": params["q"],
                    "maxResults": params.get("maxResults", 5),
                    "type": params.get("type", "video"),
                    "key": self.api_key,
                },
            )
        if kind == "youtube_videos":
            return self.session.get(
                f"{YOUTUBE_BASE_URL}/videos",
                params={
                    "part": params.get("part", "snippet,contentDetails"),
                    "id": params["id"],
                    "key": self.api_key,
                },
            )
        return ApiResponse(status=501, body={"error": {"reason": "unsupported_kind"}})


@dataclass
class SpotifyTransport:
    """`adapters.base.Transport` 구현 — search(곡 단위) · 트랙 단건 조회 2종만.

    카탈로그 열거·페이지 순회 경로를 두지 않는다 — 회수·색인화 금지 조항의 코드 형태다.
    """

    session: HttpSession
    client_id: str
    client_secret: str
    monotonic: Callable[[], float] = time.monotonic
    _token: str | None = field(default=None, repr=False)
    _expires_at: float = field(default=0.0, repr=False)

    def request(self, kind: str, params: Mapping[str, Any]) -> ApiResponse:
        token = self._access_token()
        if token is None:
            # 토큰 발급 실패 = 접근 차단 계열(401) — 어댑터가 수기 강등으로 흡수한다.
            return ApiResponse(status=401, body={"error": {"reason": "token_unavailable"}})
        headers = {"Authorization": f"Bearer {token}"}
        if kind == "spotify_search":
            return self.session.get(
                f"{SPOTIFY_API_URL}/search",
                params={
                    "q": params["q"],
                    "type": params.get("type", "track"),
                    "limit": params.get("limit", 5),
                },
                headers=headers,
            )
        if kind == "spotify_track":
            return self.session.get(
                f"{SPOTIFY_API_URL}/tracks/{params['id']}", headers=headers
            )
        return ApiResponse(status=501, body={"error": {"reason": "unsupported_kind"}})

    def _access_token(self) -> str | None:
        """Client Credentials 토큰 — 만료 전까지 재사용한다(곡마다 재발급 금지)."""
        now = self.monotonic()
        if self._token is not None and now < self._expires_at:
            return self._token
        basic = base64.b64encode(f"{self.client_id}:{self.client_secret}".encode()).decode()
        response = self.session.post(
            SPOTIFY_TOKEN_URL,
            form={"grant_type": "client_credentials"},
            headers={
                "Authorization": f"Basic {basic}",
                "Content-Type": "application/x-www-form-urlencoded",
            },
        )
        if response.status != 200:
            self._token = None
            return None
        token = response.body.get("access_token")
        if not token:
            return None
        expires_in = _as_int(response.body.get("expires_in"), default=3600)
        self._token = str(token)
        self._expires_at = now + max(0, expires_in - _TOKEN_SKEW_SECONDS)
        return self._token


def _as_int(value: Any, *, default: int) -> int:
    try:
        return int(value)
    except (TypeError, ValueError):
        return default
