"""YouTube Data API 어댑터 — search 쿼터 버킷·`videos.list` 배치 보강·생존 확인.

실 HTTP 0(픽스처 트랜스포트). 고정하는 것은 ① 자체 쿼터 버킷이 콜을 실제로 끊는가 ② 403
quotaExceeded가 이월 대상으로 분류되는가(그 밖의 403은 실패로 남는가) ③ 보강 콜이 50개 배치로
쪼개지는가 ④ 응답에 없는 ID가 사멸 신호로 나오는가다.
"""

from __future__ import annotations

from typing import Any

import pytest
from adapters.base import ApiResponse, Backoff, SourceApiError
from adapters.youtube import (
    KIND_SEARCH,
    KIND_VIDEOS,
    VIDEOS_BATCH_SIZE,
    YoutubeAdapter,
    YoutubeQuotaExceeded,
    video_id_from_url,
    video_url,
)

_NO_SLEEP = Backoff(sleeper=lambda _seconds: None)


class FixtureTransport:
    """논리 질의 종류별 고정 응답 — 실 API 0(계약 ⓒ 경로는 그대로 탄다)."""

    def __init__(self, responses: dict[str, Any]) -> None:
        self.responses = responses
        self.calls: list[tuple[str, dict]] = []

    def request(self, kind: str, params) -> ApiResponse:
        self.calls.append((kind, dict(params)))
        response = self.responses[kind]
        return response(params) if callable(response) else response


def _search_body(*video_ids: str) -> ApiResponse:
    return ApiResponse(
        status=200,
        body={
            "items": [
                {
                    "id": {"videoId": vid},
                    "snippet": {"title": f"{vid} title", "channelTitle": "Eve - Topic"},
                }
                for vid in video_ids
            ]
        },
    )


def _videos_body(*video_ids: str) -> ApiResponse:
    return ApiResponse(
        status=200,
        body={
            "items": [
                {
                    "id": vid,
                    "snippet": {"categoryId": "10", "channelTitle": "Eve - Topic"},
                    "contentDetails": {"licensedContent": True},
                }
                for vid in video_ids
            ]
        },
    )


def _adapter(transport: FixtureTransport, *, budget: int = 100) -> YoutubeAdapter:
    return YoutubeAdapter(transport, search_call_budget=budget, backoff=_NO_SLEEP)


def test_search_returns_minimal_identifiers_with_scoring_signals() -> None:
    transport = FixtureTransport({KIND_SEARCH: _search_body("vid-a", "vid-b")})
    candidates = _adapter(transport).search("Eve Kaikai Kitan", limit=5)
    assert [c.video_id for c in candidates] == ["vid-a", "vid-b"]
    assert candidates[0].url == video_url("vid-a")
    assert transport.calls[0][0] == KIND_SEARCH


def test_search_consumes_the_self_imposed_quota_bucket() -> None:
    """자체 버킷(일 100콜 = 10,000유닛 ÷ 100유닛)이 소진되면 **호출하지 않고** 끊는다."""
    transport = FixtureTransport({KIND_SEARCH: _search_body("vid-a")})
    adapter = _adapter(transport, budget=2)
    adapter.search("q1", limit=5)
    adapter.search("q2", limit=5)
    with pytest.raises(YoutubeQuotaExceeded):
        adapter.search("q3", limit=5)
    assert len(transport.calls) == 2  # 세 번째는 API를 두드리지 않는다.
    assert adapter.search_budget_left == 0


def test_api_quota_exceeded_response_is_classified_as_carryover() -> None:
    """403 quotaExceeded = 이월 대상(런 비차단) — 남은 버킷도 즉시 소진 처리한다."""
    body = {"error": {"errors": [{"reason": "quotaExceeded"}], "code": 403}}
    transport = FixtureTransport({KIND_SEARCH: ApiResponse(status=403, body=body)})
    adapter = _adapter(transport, budget=10)
    with pytest.raises(YoutubeQuotaExceeded):
        adapter.search("q1", limit=5)
    assert adapter.search_budget_left == 0
    with pytest.raises(YoutubeQuotaExceeded):
        adapter.search("q2", limit=5)
    assert len(transport.calls) == 1  # 확정 실패할 콜을 더 쏘지 않는다.


def test_other_forbidden_responses_stay_hard_failures() -> None:
    """키 무효·권한 문제(403 other)는 이월이 아니라 소스 에러다(조용한 이월 금지)."""
    body = {"error": {"errors": [{"reason": "forbidden"}]}}
    transport = FixtureTransport({KIND_SEARCH: ApiResponse(status=403, body=body)})
    with pytest.raises(SourceApiError) as exc:
        _adapter(transport).search("q1", limit=5)
    assert exc.value.reason == "forbidden"


def test_videos_list_batches_ids_by_fifty_per_call() -> None:
    """보강·재검증 공용 콜은 50개 ID 배치(콜당 1유닛) — 배치 규격이 쿼터 산식의 근거다."""
    ids = [f"vid-{i:03d}" for i in range(VIDEOS_BATCH_SIZE + 5)]
    transport = FixtureTransport(
        {KIND_VIDEOS: lambda params: _videos_body(*params["id"].split(","))}
    )
    details = _adapter(transport).videos(ids)
    assert len(transport.calls) == 2
    assert len(transport.calls[0][1]["id"].split(",")) == VIDEOS_BATCH_SIZE
    assert set(details) == set(ids)


def test_videos_list_supplies_the_two_scoring_signals() -> None:
    transport = FixtureTransport({KIND_VIDEOS: _videos_body("vid-a")})
    detail = _adapter(transport).videos(["vid-a"])["vid-a"]
    assert detail.is_music_category is True
    assert detail.licensed_content is True
    assert detail.is_topic_channel is True


def test_missing_ids_in_the_videos_response_signal_deletion() -> None:
    """응답에 없는 ID = 삭제·비공개(재검증 사멸 판정의 근거) — 빈 결과를 성공으로 두지 않는다."""
    transport = FixtureTransport({KIND_VIDEOS: _videos_body("vid-a")})
    details = _adapter(transport).videos(["vid-a", "vid-gone"])
    assert "vid-a" in details
    assert "vid-gone" not in details


def test_rate_limited_search_retries_before_succeeding() -> None:
    """429는 공통 계약 ⓒ의 백오프 재시도를 그대로 탄다(런 사망 방지)."""
    responses = [ApiResponse(status=429, body={}), _search_body("vid-a")]
    transport = FixtureTransport({KIND_SEARCH: lambda _p: responses.pop(0)})
    assert _adapter(transport).search("q", limit=5)[0].video_id == "vid-a"


@pytest.mark.parametrize(
    ("url", "expected"),
    [
        ("https://www.youtube.com/watch?v=vid-a&t=10", "vid-a"),
        ("https://youtu.be/vid-b", "vid-b"),
        ("https://www.youtube.com/shorts/vid-c", "vid-c"),
        ("https://www.youtube.com/playlist?list=PL1", None),
        ("https://www.youtube.com/results?search_query=eve", None),
    ],
    ids=["watch", "short-link", "shorts", "playlist", "search"],
)
def test_manual_url_yields_only_the_minimal_identifier(url: str, expected: str | None) -> None:
    """수기 입력 URL에서 videoId만 추출 — 곡 링크가 아닌 URL은 해석하지 않는다."""
    assert video_id_from_url(url) == expected
