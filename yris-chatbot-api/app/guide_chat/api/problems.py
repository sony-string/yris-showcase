"""ProblemDetail 오류 본문(RFC 9457 — SPEC-FDH-12-chatbot-api §3.3, 코드 표의 정본은 ARCH §5.1).

필드는 `type`(슬러그) · `title`(HTTP 사유 구) · `status` · `detail` · `instance`(요청 경로).
`detail`에 내부 사유 · 예외 메시지 · 입력 값을 넣지 않는다 — 화면은 `type`만 본다.
"""

from __future__ import annotations

from http import HTTPStatus
from typing import Any

from fastapi import Request
from fastapi.responses import JSONResponse

PROBLEM_MEDIA_TYPE = "application/problem+json"

# 코드 → (HTTP 상태, detail).
CATALOG: dict[str, tuple[int, str]] = {
    "invalid-request": (400, "요청 형식이 올바르지 않습니다."),
    "visitor-unidentified": (400, "방문자를 확인할 수 없습니다."),
    "unauthenticated": (401, "로그인이 필요합니다."),
    "anime-not-found": (404, "작품을 찾을 수 없습니다."),
    "conversation-not-found": (404, "대화를 찾을 수 없습니다."),
    "turn-not-found": (404, "턴을 찾을 수 없습니다."),
    "conversation-busy": (409, "앞선 질문에 아직 답하고 있습니다."),
    "episode-not-found": (422, "기준 회차를 찾을 수 없습니다."),
    "question-too-long": (422, "질문이 너무 깁니다."),
    "cursor-invalid": (422, "커서가 올바르지 않습니다."),
    "quota-exhausted": (429, "지금 쓸 수 있는 질문을 모두 썼습니다."),
    "visitor-limit-reached": (429, "로그인하면 더 질문할 수 있습니다."),
    "quota-unavailable": (503, "잠시 질문을 받을 수 없습니다."),
    "server-busy": (503, "요청이 많습니다. 잠시 뒤 다시 보내 주세요."),
    "upstream-unavailable": (503, "잠시 서비스를 쓸 수 없습니다."),
}


class ApiProblem(Exception):
    """카탈로그 코드로 끝나는 오류 — 예외 처리기가 problem+json으로 바꾼다."""

    def __init__(self, code: str, **extensions: Any) -> None:
        self.code = code
        self.status, self.detail = CATALOG[code]
        self.extensions = extensions
        super().__init__(code)


async def problem_handler(request: Request, exc: ApiProblem) -> JSONResponse:
    body = {
        "type": exc.code,
        "title": HTTPStatus(exc.status).phrase,
        "status": exc.status,
        "detail": exc.detail,
        "instance": request.url.path,
        **exc.extensions,
    }
    return JSONResponse(body, status_code=exc.status, media_type=PROBLEM_MEDIA_TYPE)
