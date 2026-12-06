"""provider 오류 응답 → 진단 축(코드·설명) — 전송 계층 공통.

실패한 호출에서 **provider가 이유를 적어 보내는데 우리가 버리는** 자리를 막는다. 상태 코드만
남기면 400이 왜 400인지가 기록에 없어, 원인을 손으로 다시 재현해야 알 수 있다(모델을 바꾼 날
`thinking_level is not supported by this model`이 응답에 그대로 적혀 왔는데도 그랬다).

**provider 방언을 함께 읽는다.** 오류 봉투는 provider마다 다르고, 낯선 방식으로 실패하는 쪽일수록 이
축이 필요하다:

  - Google: ``{"error": {"code": 400, "message": "...", "status": "INVALID_ARGUMENT"}}``
  - OpenAI: ``{"error": {"message": "...", "type": "invalid_request_error",
    "code": "unsupported_parameter"}}``
  - Vertex는 같은 봉투를 리스트 한 겹에 싸 보내기도 한다: ``[{"error": {...}}]``.
  - Anthropic: ``{"type": "error", "error": {"type": "rate_limit_error", "message": "...",
    "details": {"error_code": "enforced_spend_limit_reached"}}}``.

**코드와 설명을 가른다**: 코드(`status`·`code`·`type`)는 provider가 정한 닫힌 어휘라 요청 내용이
섞일 수 없고, 설명은 자유 문면이라 요청의 일부가 되돌아 실려 올 수 있다. 관측 반출 정책
(`llm.observation`)이 이 둘을 다르게 다루므로 여기서부터 갈라 돌려준다.
"""

from __future__ import annotations

from collections.abc import Mapping as MappingABC
from typing import Any

# 코드 후보 키 — 앞에서부터 **문자열인 첫 값**을 쓴다. Google의 `code`는 정수(400)라 걸러지고,
# OpenAI는 `code`(`unsupported_parameter`)가 `type`(`invalid_request_error`)보다 구체적이다.
_CODE_KEYS: tuple[str, ...] = ("status", "code", "type")


def read_provider_error(payload: Any) -> tuple[str, str]:
    """오류 응답 본문 → (코드, 설명). 모르는 형태는 `("", "")`.

    **설명은 손대지 않고 그대로 돌려준다.** 읽기 좋게 접거나 자르는 것은 관측 레코드 생산의 몫이다 —
    그쪽이 표시된 원문 구간을 **정확 일치**로 가리는데, 여기서 먼저 줄바꿈을 접으면 대조할 문자열이
    달라져 마스킹이 통째로 헛돈다(가려야 할 구간이 그대로 남는다).
    """
    error = _error_object(payload)
    if error is None:
        return "", ""
    code = ""
    # Anthropic은 같은 `type`(`rate_limit_error`) 아래 뜻이 다른 응답을 `details.error_code`로 가른다
    # (분당 한도와 월 지출 상한). 더 구체적인 쪽을 코드로 쓴다 — Google의 `details`는 배열이라 걸리지 않는다.
    details = error.get("details")
    if isinstance(details, MappingABC):
        detail_code = details.get("error_code")
        if isinstance(detail_code, str) and detail_code.strip():
            return detail_code.strip(), _message(error)
    for key in _CODE_KEYS:
        value = error.get(key)
        if isinstance(value, str) and value.strip():
            code = value.strip()
            break
    return code, _message(error)


def _message(error: MappingABC) -> str:
    message = error.get("message")
    return message.strip() if isinstance(message, str) else ""


def _error_object(payload: Any) -> MappingABC | None:
    """봉투에서 오류 객체를 꺼낸다 — 리스트 한 겹(Vertex)까지만 벗긴다."""
    if isinstance(payload, list):
        payload = payload[0] if payload else None
    if not isinstance(payload, MappingABC):
        return None
    error = payload.get("error")
    if isinstance(error, MappingABC):
        return error
    # 봉투 없이 평면으로 오는 형태(`{"message": ..., "status": ...}`)도 받는다.
    return payload if any(key in payload for key in ("message", *_CODE_KEYS)) else None
