"""RFC 9457 오류 본문(SPEC §3.4) — core-api `GlobalExceptionHandler`와 같은 모양.

필드는 `type`(ARCH §5 코드 슬러그, URI 아님)·`title`(HTTP 사유 구)·`status`·`detail`(한 줄 한국어)·
`instance`(요청 경로). `detail`에 내부 사유·예외 메시지·입력 값을 넣지 않는다 — 화면은 `type`만 본다
(`decisions.md D-43`). 정의 없는 경로·메서드와 처리 못 한 예외는 `about:blank`, 500은 `detail`이 없다.
"""

from __future__ import annotations

from collections.abc import Mapping
from http import HTTPStatus
from typing import Any

from fastapi.responses import JSONResponse

PROBLEM_MEDIA_TYPE = "application/problem+json"

# 코드 → (HTTP 상태, detail). 화면 분기는 코드만 본다.
CATALOG: dict[str, tuple[int, str]] = {
    "invalid-request": (400, "요청 형식이 올바르지 않습니다."),
    "recall-state-invalid": (400, "대화의 작품·언어와 다른 요청입니다."),
    "unauthenticated": (401, "로그인이 필요합니다."),
    "recall-chat-not-found": (404, "대화를 찾을 수 없습니다."),
    "recall-state-stale": (409, "대화 순번이 맞지 않습니다."),
    "recall-request-conflict": (409, "같은 순번에 다른 입력이 있습니다."),
    "recall-in-progress": (409, "앞선 요청을 아직 처리하고 있습니다."),
    "recall-turn-limit": (409, "이 대화의 입력 횟수를 모두 썼습니다."),
    "recall-quota-exhausted": (429, "오늘 쓸 수 있는 대화를 모두 썼습니다."),
    "recall-busy": (429, "요청이 많습니다. 잠시 뒤 다시 보내 주세요."),
    "recall-unavailable": (503, "잠시 서비스를 쓸 수 없습니다."),
}

# 코드 상수(SPEC §3.2): `Retry-After` 초.
RETRY_AFTER_BUSY_S = 2
RETRY_AFTER_UNAVAILABLE_S = 5


class ApiProblem(Exception):
    """카탈로그 코드로 끝나는 오류 — 예외 처리기가 problem+json으로 바꾼다."""

    def __init__(
        self,
        code: str,
        *,
        headers: Mapping[str, str] | None = None,
        extensions: Mapping[str, Any] | None = None,
    ) -> None:
        if code not in CATALOG:
            raise ValueError(code)
        self.code = code
        self.status = CATALOG[code][0]
        self.headers = dict(headers or {})
        self.extensions = dict(extensions or {})
        super().__init__(code)


def invalid_request() -> ApiProblem:
    return ApiProblem("invalid-request")


def unauthenticated() -> ApiProblem:
    return ApiProblem("unauthenticated")


def unavailable() -> ApiProblem:
    return ApiProblem("recall-unavailable", headers={"Retry-After": str(RETRY_AFTER_UNAVAILABLE_S)})


def busy() -> ApiProblem:
    return ApiProblem("recall-busy", headers={"Retry-After": str(RETRY_AFTER_BUSY_S)})


def problem_body(
    *, type_: str, status: int, instance: str, detail: str | None, extensions: Mapping[str, Any] | None = None
) -> dict[str, Any]:
    body: dict[str, Any] = {
        "type": type_,
        "title": HTTPStatus(status).phrase,
        "status": status,
    }
    if detail is not None:
        body["detail"] = detail
    body["instance"] = instance
    if extensions:
        body.update(extensions)
    return body


def problem_response(problem: ApiProblem, instance: str) -> JSONResponse:
    body = problem_body(
        type_=problem.code,
        status=problem.status,
        instance=instance,
        detail=CATALOG[problem.code][1],
        extensions=problem.extensions,
    )
    return JSONResponse(
        body, status_code=problem.status, headers=problem.headers, media_type=PROBLEM_MEDIA_TYPE
    )


# 정의 없는 경로·메서드(404·405) — `about:blank`.
_BLANK_DETAIL = {404: "요청한 경로가 없습니다.", 405: "허용하지 않는 메서드입니다."}


def blank_response(status: int, instance: str, headers: Mapping[str, str] | None = None) -> JSONResponse:
    detail = None if status >= 500 else _BLANK_DETAIL.get(status, HTTPStatus(status).phrase)
    body = problem_body(type_="about:blank", status=status, instance=instance, detail=detail)
    return JSONResponse(body, status_code=status, headers=dict(headers or {}), media_type=PROBLEM_MEDIA_TYPE)
