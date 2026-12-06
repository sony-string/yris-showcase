"""Spotify Web API 어댑터 — 곡 단위 검색·트랙 생존 확인·접근 차단 승격.

실 HTTP 0(픽스처 트랜스포트). 고정하는 것은 ① 조회가 곡 단위 2종뿐인가(카탈로그 회수 경로 부재)
② 404가 사멸 신호인가 ③ 401/403이 **조용한 중단이 아니라** 수기 강등 예외로 올라오는가다.
"""

from __future__ import annotations

from typing import Any

import pytest
from adapters.base import ApiResponse, Backoff, SourceApiError
from adapters.spotify import (
    KIND_SEARCH,
    KIND_TRACK,
    SpotifyAccessDenied,
    SpotifyAdapter,
    track_id_from_url,
    track_url,
)

_NO_SLEEP = Backoff(sleeper=lambda _seconds: None)


class FixtureTransport:
    def __init__(self, responses: dict[str, Any]) -> None:
        self.responses = responses
        self.calls: list[tuple[str, dict]] = []

    def request(self, kind: str, params) -> ApiResponse:
        self.calls.append((kind, dict(params)))
        response = self.responses[kind]
        return response(params) if callable(response) else response


def _search_body() -> ApiResponse:
    return ApiResponse(
        status=200,
        body={
            "tracks": {
                "items": [
                    {
                        "id": "track-a",
                        "name": "Kaikai Kitan",
                        "artists": [{"name": "Eve"}],
                        "album": {"name": "Jujutsu Kaisen Opening"},
                        "external_ids": {"isrc": "JPX1234"},
                    }
                ]
            }
        },
    )


def _adapter(transport: FixtureTransport) -> SpotifyAdapter:
    return SpotifyAdapter(transport, backoff=_NO_SLEEP)


def test_search_returns_identifier_and_scoring_signals_only() -> None:
    transport = FixtureTransport({KIND_SEARCH: _search_body()})
    candidate = _adapter(transport).search("Eve Kaikai Kitan", limit=5)[0]
    assert candidate.track_id == "track-a"
    assert candidate.url == track_url("track-a")
    assert candidate.isrc == "JPX1234"
    assert candidate.album_name == "Jujutsu Kaisen Opening"
    assert transport.calls[0][1]["type"] == "track"  # 곡 단위 조회 경계(카탈로그 회수 금지)


def test_track_alive_is_true_for_an_existing_track() -> None:
    transport = FixtureTransport({KIND_TRACK: ApiResponse(status=200, body={"id": "track-a"})})
    assert _adapter(transport).track_alive("track-a") is True


def test_missing_track_is_reported_dead_not_raised() -> None:
    """404 = 사멸(삭제·비공개) — 재검증이 상태 전이로 처리할 신호다."""
    transport = FixtureTransport({KIND_TRACK: ApiResponse(status=404, body={})})
    assert _adapter(transport).track_alive("track-gone") is False


def test_server_error_on_track_stays_an_exception() -> None:
    """5xx를 사멸로 오인하면 살아 있는 링크를 파기한다 — 승격해서 재검증을 미룬다."""
    transport = FixtureTransport({KIND_TRACK: ApiResponse(status=500, body={})})
    with pytest.raises(SourceApiError):
        _adapter(transport).track_alive("track-a")


@pytest.mark.parametrize("status", [401, 403], ids=["unauthorized", "forbidden"])
def test_access_denied_is_escalated_for_manual_degradation(status: int) -> None:
    """접근 차단은 조용한 수집 중단이 아니라 수기 강등 경로로 올린다(조용한 성공 금지)."""
    transport = FixtureTransport({KIND_SEARCH: ApiResponse(status=status, body={})})
    with pytest.raises(SpotifyAccessDenied) as exc:
        _adapter(transport).search("q", limit=5)
    assert exc.value.status == status


def test_access_denied_on_track_lookup_is_escalated_too() -> None:
    transport = FixtureTransport({KIND_TRACK: ApiResponse(status=403, body={})})
    with pytest.raises(SpotifyAccessDenied):
        _adapter(transport).track_alive("track-a")


def test_rate_limited_search_retries_before_succeeding() -> None:
    responses = [ApiResponse(status=429, body={}), _search_body()]
    transport = FixtureTransport({KIND_SEARCH: lambda _p: responses.pop(0)})
    assert _adapter(transport).search("q", limit=5)[0].track_id == "track-a"


@pytest.mark.parametrize(
    ("url", "expected"),
    [
        ("https://open.spotify.com/track/track-a", "track-a"),
        ("https://open.spotify.com/intl-ko/track/track-b?si=xyz", "track-b"),
        ("spotify:track:track-c", "track-c"),
        ("https://open.spotify.com/album/album-a", None),
        ("https://open.spotify.com/search/eve", None),
    ],
    ids=["track", "locale-track", "uri", "album", "search"],
)
def test_manual_url_yields_only_the_minimal_identifier(url: str, expected: str | None) -> None:
    assert track_id_from_url(url) == expected
