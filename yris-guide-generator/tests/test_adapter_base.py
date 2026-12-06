"""소스 어댑터 공통 계약 ⓐ~ⓔ + 백오프 — 어댑터 공통 계약 코드 정본(1).

케이스 17(에러 예외 승격)·18(rate limit 백오프)의 어댑터층 단정. ⓓ 토글·ⓔ 축 권위 상수도 여기서.
"""

from __future__ import annotations

import pytest
from adapters.base import (
    AXIS_AUTHORITY,
    ApiResponse,
    Backoff,
    SourceApiError,
    SourceUnavailable,
    fetch,
    resolve_active,
)

from tests.support.wiki_fixtures import FakeTransport


def test_fetch_promotes_non_retryable_error_to_exception() -> None:
    """ⓒ — 재시도 불가 소스 API 에러는 예외 승격(빈 데이터 성공 금지, 케이스 17)."""
    transport = FakeTransport(error_kinds={"plot": 500})
    with pytest.raises(SourceApiError) as exc:
        fetch(transport, "plot", {"ordinal": 1}, source="fandom", backoff=_no_sleep())
    assert exc.value.status == 500


def test_fetch_does_not_treat_error_response_as_empty_success() -> None:
    """ⓒ — 에러 응답을 빈 데이터 성공으로 반환하지 않는다(예외로만 종료)."""
    transport = FakeTransport(error_kinds={"episodes_category": 404})
    with pytest.raises(SourceApiError):
        fetch(transport, "episodes_category", {}, source="fandom", backoff=_no_sleep())


@pytest.mark.parametrize("status", [429, 503], ids=["status=429", "status=503"])
def test_fetch_retries_rate_limit_then_succeeds(status: int) -> None:
    """ⓒ — 429/503은 백오프 재시도, 재시도 후 성공하면 정상 반환(런 사망 방지, 케이스 18)."""
    transport = FakeTransport(
        responses={"plot": {"prose": "ok", "revision": "r1"}},
        flaky_kinds={"plot": [status, status, 200]},
    )
    body = fetch(transport, "plot", {"ordinal": 1}, source="fandom", backoff=_no_sleep())
    assert body["prose"] == "ok"
    assert len(transport.calls) == 3  # 429·429·200 — 2회 재시도 후 성공


def test_fetch_raises_source_unavailable_when_backoff_exhausted() -> None:
    """ⓒ — 재시도 소진 후에도 429면 SourceUnavailable(재시도 후 실패만 예외)."""
    transport = FakeTransport(error_kinds={"plot": 503})
    backoff = Backoff(max_retries=3, sleeper=lambda _s: None)
    with pytest.raises(SourceUnavailable) as exc:
        fetch(transport, "plot", {"ordinal": 1}, source="fandom", backoff=backoff)
    assert exc.value.attempts == 3


def test_backoff_delay_is_deterministic_exponential() -> None:
    """백오프 지연은 결정적 지수(대기 자체는 주입 sleeper — 테스트 즉시성)."""
    recorded: list[float] = []
    backoff = Backoff(max_retries=3, base_seconds=0.5, sleeper=recorded.append)
    for attempt in range(3):
        backoff.sleep(attempt)
    assert recorded == [0.5, 1.0, 2.0]


def test_backoff_default_sleeper_is_real_time_sleep() -> None:
    """기본 백오프는 실 대기(time.sleep) — 인자 없이 구성한 프로덕션 어댑터가 지연 0으로 재시도하는
    사고 방지(안전한 쪽이 기본). 테스트는 no-op sleeper를 명시 주입한다."""
    import time

    assert Backoff().sleeper is time.sleep
    assert Backoff().delay_for(0) > 0  # 지연이 계산되어 실제로 대기됨(0이 아님)


@pytest.mark.parametrize(
    ("toggles", "expected"),
    [({}, True), ({"anilist_image": False}, False), ({"anilist_image": True}, True)],
    ids=["default_on", "toggle_off", "toggle_on"],
)
def test_resolve_active_honors_toggle_with_default_on(toggles: dict[str, bool], expected: bool) -> None:
    """ⓓ — 어댑터 활성은 source_toggles 우선, 미지정 시 기본 활성(온보딩 설정 기본)."""
    assert resolve_active("anilist_image", toggles) is expected


def test_axis_authority_is_fandom_single() -> None:
    """ⓔ — 회차축 권위 소스는 Fandom 단일(계약 상수)."""
    assert AXIS_AUTHORITY == "fandom"


def test_api_response_carries_status_and_body_not_raw_bytes() -> None:
    """계약 표면 — 응답은 status로 성공/에러를 가르고 body는 파싱본(원문 바이트 아님 — ⓐ)."""
    response = ApiResponse(status=200, body={"prose": "x"})
    assert response.status == 200
    assert response.body == {"prose": "x"}


def _no_sleep() -> Backoff:
    return Backoff(max_retries=4, base_seconds=0.5, sleeper=lambda _s: None)
