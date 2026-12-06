"""소스 어댑터 공통 계약 ⓐ~ⓔ + 백오프 — 이 코드가 어댑터 공통 계약의 **코드 정본**이다.

계약의 코드화(문서 정본은 그쪽). subs·ko.wikipedia 어댑터가
같은 계약을 따른다. 계약:
  ⓐ 원문 비저장 — 어댑터는 파생·정규화 결과만 산출한다. 이미지 바이트만 S3 키로 대체.
  ⓑ 모든 산출 레코드에 `episode_ordinal`(통산, 코드 스탬프) + `provenance{source, revision}` 필수.
  ⓒ 소스 API 에러는 **예외로 승격**(빈 데이터를 성공으로 처리 금지). rate limit(429/503)은
     백오프 재시도 후에도 실패면 예외(런 사망 방지).
  ⓓ 저작권 리스크 소스(이미지)는 어댑터 단위 토글로 비활성 가능 — 비활성 = 산출·S3 적재 정지.
  ⓔ 회차축 권위 소스는 **Fandom 단일** — 타 소스 산출은 회차 매핑 테이블 경유만 통산화에 결합.

파이프라인은 HTTP 서버를 노출하지 않으므로 "오류 코드"는 **어댑터 예외 유형**으로
표현한다. 실 소스 호출은 `Transport` 경계 뒤에 두고, 결정적 테스트는 픽스처 트랜스포트로 전 경로를
검증한다(실 위키/TMDB/AniList 호출 0 — 통합 시 실 HTTP 트랜스포트로 치환).
"""

from __future__ import annotations

import time
from collections.abc import Callable, Mapping
from dataclasses import dataclass, field
from typing import Any, Protocol, runtime_checkable

# ⓔ — 회차축 권위 소스(계약 상수). 축 정규화(axis.py)가 이 값으로 provenance를 검증한다.
AXIS_AUTHORITY = "fandom"

# ⓒ — rate limit 계열(백오프 재시도 대상). 그 외 4xx/5xx는 재시도 없이 즉시 예외 승격.
RETRYABLE_STATUSES = frozenset({429, 503})


@dataclass(frozen=True)
class Provenance:
    """ⓑ — 산출 출처. 모든 어댑터 산출 레코드에 필수(어느 소스·어느 리비전)."""

    source: str
    revision: str


@dataclass(frozen=True)
class ApiResponse:
    """트랜스포트 응답(계약 표면) — status로 성공/에러를 가른다(HTTP 무노출이라 status만 계약).

    `body`는 파싱된 응답(원문 바이트 아님 — ⓐ). 에러 응답도 빈 데이터가 아니라 status로 구별한다
    (ⓒ — 빈 데이터를 성공으로 처리 금지의 구조적 전제).
    """

    status: int
    body: Mapping[str, Any]


@runtime_checkable
class Transport(Protocol):
    """소스 호출 경계 — 어댑터는 이 포트로만 원천에 닿는다(실 HTTP는 통합 시 치환).

    구현은 결정적 픽스처 트랜스포트(테스트)·실 MediaWiki/TMDB/AniList HTTP 클라이언트(프로덕션).
    포트가 `ApiResponse`(status 포함)를 돌려주고, 승격/백오프는 어댑터가 결정한다(ⓒ 단일 지점).
    """

    def request(self, kind: str, params: Mapping[str, Any]) -> ApiResponse:
        """`kind`(논리 질의 종류) + `params`로 원천을 조회. status로 성공/에러를 표현."""
        ...


class AdapterError(Exception):
    """어댑터 예외 루트(ⓒ — 빈 데이터 성공 금지). 러너가 종료 조건으로 승격·집행한다."""


class SourceApiError(AdapterError):
    """재시도 불가 소스 API 에러(4xx/5xx non-retryable) → 예외 승격(케이스 17).

    `reason` = 에러 응답의 **기계 판독 사유 코드**(없으면 빈 문자열). 같은 status가 서로 다른
    처리를 요구하는 소스가 있어(YouTube 403 = 쿼터 소진이면 이월·키 무효면 실패) 어댑터가 status
    하나로는 갈 수 없다. 사유 코드만 실어 나르고 응답 본문은 보관하지 않는다(저장 규정).
    """

    def __init__(self, source: str, status: int, kind: str = "", reason: str = "") -> None:
        detail = f" reason={reason!r}" if reason else ""
        super().__init__(f"{source} API 에러: status={status} kind={kind!r}{detail}")
        self.source = source
        self.status = status
        self.kind = kind
        self.reason = reason


class SourceUnavailable(AdapterError):
    """rate limit(429/503) 백오프 재시도 소진 후에도 실패 → 예외 승격(케이스 18)."""

    def __init__(self, source: str, status: int, attempts: int) -> None:
        super().__init__(f"{source} rate limit 지속: status={status} attempts={attempts}")
        self.source = source
        self.status = status
        self.attempts = attempts


@dataclass(frozen=True)
class Backoff:
    """rate limit 백오프 정책 — 지연은 결정적으로 계산하되 **sleep은 주입**(테스트 즉시성·재현성).

    `sleeper`는 지연(초)을 받는 콜러블. **기본값 = `time.sleep`(실 대기 — fail-safe)**: 인자 없이
    구성한 프로덕션 어댑터가 조용히 지연 0으로 재시도해 rate limit를 못 견디고 런이 죽는 사고를 막는다
    ("재시도 없으면 온보딩 런이 통째로 죽는다"). 테스트는 no-op sleeper를
    **명시 주입**해 즉시화한다(위험한 쪽이 아니라 안전한 쪽이 기본 — 리뷰 confirmed). 지연 산식은
    지수(`base * 2**attempt`)로 결정적이다.
    """

    max_retries: int = 4
    base_seconds: float = 0.5
    sleeper: Callable[[float], None] = field(default=time.sleep)

    def delay_for(self, attempt: int) -> float:
        """attempt(0-based) 재시도의 지연(초) — 지수 백오프."""
        return self.base_seconds * (2**attempt)

    def sleep(self, attempt: int) -> None:
        self.sleeper(self.delay_for(attempt))


def error_reason(body: Mapping[str, Any]) -> str:
    """에러 응답에서 기계 판독 사유 코드만 뽑는다(없으면 빈 문자열).

    Google API 계열 형태(`{"error": {"errors": [{"reason": ...}]}}` · `{"error": {"reason": ...}}`)와
    평면 `{"reason": ...}`를 받는다. 사유는 **분류에만** 쓰고(쿼터 소진 ↔ 키 무효) 응답 본문은
    보관하지 않는다 — 저장 규정·원문 비저장.
    """
    error = body.get("error")
    if isinstance(error, Mapping):
        errors = error.get("errors")
        if isinstance(errors, (list, tuple)) and errors:
            first = errors[0]
            if isinstance(first, Mapping) and first.get("reason"):
                return str(first["reason"])
        if error.get("reason"):
            return str(error["reason"])
    if body.get("reason"):
        return str(body["reason"])
    return ""


def fetch(
    transport: Transport,
    kind: str,
    params: Mapping[str, Any],
    *,
    source: str,
    backoff: Backoff,
) -> Mapping[str, Any]:
    """ⓒ 단일 지점 — 트랜스포트 조회 + status 승격 + 429/503 백오프 재시도.

    - status 200: `body` 반환.
    - status 429/503: `backoff.max_retries`까지 재시도, 소진 후에도 실패면 `SourceUnavailable`.
    - 그 외 에러: 즉시 `SourceApiError`(빈 데이터 성공 금지 — 케이스 17).

    전 어댑터의 조회는 이 함수를 거친다(에러 규약을 어댑터마다 재구현하지 않는다 — 계약 정본).
    """
    attempt = 0
    while True:
        response = transport.request(kind, params)
        if response.status == 200:
            return response.body
        if response.status in RETRYABLE_STATUSES:
            if attempt < backoff.max_retries:
                backoff.sleep(attempt)
                attempt += 1
                continue
            raise SourceUnavailable(source, response.status, attempt)
        raise SourceApiError(source, response.status, kind, reason=error_reason(response.body))


def resolve_active(source_id: str, toggles: Mapping[str, bool], *, default: bool = True) -> bool:
    """ⓓ — 어댑터 활성 여부. RunTask `source_toggles` 우선, 미지정 시 `default`(온보딩 설정 기본).

    비활성 어댑터는 산출·S3 적재를 건너뛴다(assets.py가 이 값으로 이미지 수집을 게이트).
    """
    return toggles.get(source_id, default)
