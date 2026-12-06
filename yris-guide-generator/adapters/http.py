"""실 HTTP 세션 — 소스 트랜스포트 공통 기반(타임아웃·재시도·User-Agent·레이트리밋).

`adapters.base.Transport`는 **논리 질의**(kind + params) 경계다. 이 모듈은 그 아래층 — 실제 HTTP를
쏘고 status/JSON을 돌려주는 부분 — 만 담당하고, kind→엔드포인트 매핑과 응답 정규화는 소스별
트랜스포트(`http_*.py`)가 한다. 둘을 갈라 두는 이유는 정규화가 소스마다 완전히 다른 반면 전송 규율
(재시도 대상·백오프·식별)은 전 소스가 같아야 하기 때문이다.

규율:
  - **재시도는 읽기 요청만**(GET, 그리고 명시적으로 읽기라고 표시한 POST — GraphQL 질의). 쓰기
    가능성이 있는 POST는 재시도하지 않는다(중복 부작용 금지).
  - **재시도 대상 status는 429/503뿐**(`adapters.base.RETRYABLE_STATUSES`와 같은 어휘). 그 외
    4xx/5xx는 즉시 돌려보내 어댑터가 예외로 승격한다(ⓒ — 빈 데이터 성공 금지).
  - **전송 타임아웃도 같은 어휘로 재시도한다**. 과부하는 503으로 오기도 하고 응답 지연으로 오기도
    하는데 종전에는 앞쪽만 재시도 대상이었다 — 뒤쪽은 예외라 루프를 그대로 빠져나갔다. 실측: 원피스
    회차 목록 조회가 정상일 때 20초라 30초 상한과 여유가 얇고, 한 번 넘기면 온보딩이 collect 계획
    단계에서 통째로 막혔다(연속 3회). 재시도 자격은 status와 **같은 조건**(읽기 요청 + 잔여 횟수)이라
    쓰기 POST가 중복 발화하지 않는다.
  - **User-Agent 필수**: MediaWiki(Fandom·ko.wikipedia)는 식별 없는 클라이언트를 차단한다. 연락
    가능한 식별자를 싣는 것이 그쪽 정책이다.
  - **레이트리밋**: 소스별 최소 호출 간격을 세션이 강제한다(AniList 90/min = 0.67초 간격).
    호출측이 잊어도 세션이 지킨다 — 규율이 아니라 구조로.

`httpx`는 optional extra `http`다(결정적 스위트는 픽스처 트랜스포트라 미설치여도 돈다) — 지연 import.
"""

from __future__ import annotations

import time
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from adapters.base import RETRYABLE_STATUSES, ApiResponse

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping

# 소스에 실어 보내는 식별자(MediaWiki 정책 — 식별 없는 접근 차단). 연락 경로 포함이 관례다.
DEFAULT_USER_AGENT = "yris-guide-generator/0.1 (+https://example.com)"

# UTF-16 바이트 순서 표시(리틀·빅 엔디언) — 텍스트 본문을 UTF-16으로 읽는 유일한 신호다.
_UTF16_BOMS = (b"\xff\xfe", b"\xfe\xff")


@dataclass
class RateLimiter:
    """소스별 최소 호출 간격 강제 — 세션이 들고 있어 호출측이 잊어도 지켜진다.

    `monotonic`·`sleeper`는 주입(결정적 테스트가 실시간을 기다리지 않게). 간격 0 = 무제한.
    """

    min_interval_seconds: float = 0.0
    monotonic: Callable[[], float] = time.monotonic
    sleeper: Callable[[float], None] = time.sleep
    _last_call: float | None = field(default=None, repr=False)

    def wait(self) -> None:
        if self.min_interval_seconds <= 0:
            return
        now = self.monotonic()
        if self._last_call is not None:
            remaining = self.min_interval_seconds - (now - self._last_call)
            if remaining > 0:
                self.sleeper(remaining)
                now = self.monotonic()
        self._last_call = now


@dataclass
class HttpSession:
    """실 HTTP 전송 — status + 파싱된 JSON을 `ApiResponse`로 돌려준다.

    **예외를 던지지 않는다**(연결 실패 제외): 에러 status는 그대로 실려 나가고 승격은 어댑터의
    단일 지점(`adapters.base.fetch`)이 한다 — 에러 규약이 두 군데로 갈리지 않게.
    """

    user_agent: str = DEFAULT_USER_AGENT
    timeout_seconds: float = 30.0
    max_retries: int = 3
    retry_base_seconds: float = 0.5
    rate_limiter: RateLimiter = field(default_factory=RateLimiter)
    sleeper: Callable[[float], None] = time.sleep
    _client: Any = field(default=None, repr=False)
    # 재시도 대상 전송 예외(httpx 타임아웃 계열) — 클라이언트와 함께 지연 해소한다. 기본값은
    # **아무것도 잡지 않는 형태**라, 클라이언트를 만들기 전 경로에서 조용히 넓게 삼키지 않는다.
    _timeout_error: Any = field(default=(), repr=False)
    # 진단 축(스모크 실측) — 소스 호출 수. 원문·URL 쿼리는 담지 않는다.
    calls: int = 0

    def get(
        self,
        url: str,
        *,
        params: Mapping[str, Any] | None = None,
        headers: Mapping[str, str] | None = None,
    ) -> ApiResponse:
        return self._request("GET", url, params=params, headers=headers, retryable=True)

    def get_text(self, url: str, *, headers: Mapping[str, str] | None = None) -> tuple[int, str]:
        """텍스트 본문 GET(자막 파일 등) — JSON 파싱 경로를 타지 않는다. (status, 본문).

        본문이 UTF-16 바이트 순서 표시로 시작하면 UTF-16으로 읽는다. httpx 기본 해독은 응답 헤더의
        문자셋이나 UTF-8을 쓰므로 UTF-16 자막을 깨진 글자로 돌려준다(실측: 자막 .ass 24파일). 그 밖의
        본문은 종전대로 httpx 해독을 그대로 쓴다.
        """
        client = self._http()
        merged = {"User-Agent": self.user_agent, **(dict(headers) if headers else {})}
        self.rate_limiter.wait()
        self.calls += 1
        response = client.request("GET", url, headers=merged, timeout=self.timeout_seconds)
        raw = getattr(response, "content", b"") or b""
        if raw[:2] in _UTF16_BOMS:
            return response.status_code, raw.decode("utf-16", errors="replace")
        return response.status_code, response.text

    def get_bytes(self, url: str, *, headers: Mapping[str, str] | None = None) -> tuple[int, bytes]:
        """바이너리 본문 GET(이미지 등) — S3 적재 원천 조회. (status, 바이트)."""
        client = self._http()
        merged = {"User-Agent": self.user_agent, **(dict(headers) if headers else {})}
        self.rate_limiter.wait()
        self.calls += 1
        response = client.request("GET", url, headers=merged, timeout=self.timeout_seconds)
        return response.status_code, response.content

    def post(
        self,
        url: str,
        *,
        json_body: Mapping[str, Any] | None = None,
        form: Mapping[str, str] | None = None,
        headers: Mapping[str, str] | None = None,
        retryable: bool = False,
    ) -> ApiResponse:
        """POST — 기본은 **재시도 없음**. 읽기 전용 POST(GraphQL 질의)만 호출측이 opt-in한다."""
        return self._request(
            "POST", url, json_body=json_body, form=form, headers=headers, retryable=retryable
        )

    def _request(
        self,
        method: str,
        url: str,
        *,
        params: Mapping[str, Any] | None = None,
        json_body: Mapping[str, Any] | None = None,
        form: Mapping[str, str] | None = None,
        headers: Mapping[str, str] | None = None,
        retryable: bool,
    ) -> ApiResponse:
        client = self._http()
        merged = {"User-Agent": self.user_agent, **(dict(headers) if headers else {})}
        attempt = 0
        while True:
            self.rate_limiter.wait()
            self.calls += 1
            try:
                response = client.request(
                    method,
                    url,
                    params=dict(params) if params else None,
                    json=dict(json_body) if json_body is not None else None,
                    data=dict(form) if form is not None else None,
                    headers=merged,
                    timeout=self.timeout_seconds,
                )
            except self._timeout_error:
                # 상한을 넘긴 것은 「이 시도가 느렸다」이지 「이 소스가 죽었다」가 아니다. 잔여 횟수를
                # 다 쓰고도 넘기면 그때 승격한다 — 소진 없이 삼키면 빈 축이 성공으로 보고된다.
                if not (retryable and attempt < self.max_retries):
                    raise
                self.sleeper(self.retry_base_seconds * (2**attempt))
                attempt += 1
                continue
            if response.status_code in RETRYABLE_STATUSES and retryable and attempt < self.max_retries:
                self.sleeper(self.retry_base_seconds * (2**attempt))
                attempt += 1
                continue
            return ApiResponse(status=response.status_code, body=_json_body(response))

    def _http(self) -> Any:
        if self._client is None:
            import httpx  # 지연 import — optional extra `http`.

            self._client = httpx.Client(follow_redirects=True)
            # 타임아웃 계열의 **기저 클래스**를 잡아 둔다(연결·읽기·쓰기·풀). 이름으로 거르면 httpx가
            # 계열을 늘릴 때 조용히 새는데, 새는 방향이 「재시도 없이 잡 차단」이라 값이 크다.
            self._timeout_error = httpx.TimeoutException
        return self._client

    def close(self) -> None:
        if self._client is not None:
            self._client.close()
            self._client = None


def _json_body(response: Any) -> dict[str, Any]:
    """JSON 본문 파싱 — 비JSON 응답(HTML 에러 페이지 등)은 빈 매핑.

    본문을 예외 메시지·로그로 옮기지 않는다(원문 비저장): 파싱 실패는 status로 이미 드러나고, 에러 페이지
    본문에는 질의 원문이 되돌아 실려 오는 경우가 있다.
    """
    try:
        parsed = response.json()
    except Exception:
        return {}
    return parsed if isinstance(parsed, dict) else {"items": parsed}


def text_body(response: Any) -> str:
    """텍스트 본문(자막 파일 등) — JSON이 아닌 응답 전용."""
    return response.text
