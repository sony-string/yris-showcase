"""실 Anthropic 클라이언트 — Messages API REST 직접 호출.

**요청 형태**(공식 문서, 2026-10 확인): `POST /v1/messages`, 모델은 **본문에** 들어가고 인증은
`x-api-key` + `anthropic-version` 헤더다. 구조화 출력은 `output_config.format = {type: json_schema,
schema}`이고, 응답 JSON은 `content[]`의 `text` 블록에 문자열로 온다 — 같은 배열에 `thinking` 블록이
앞서 올 수 있어 **종류로 고른다**.

**`max_tokens`는 필수이고 사고 토큰이 그 안에 든다.** 값은 잡 설정이 준다(코드 기본값 금지).

**사고 강도는 두 갈래로 나간다.** 5.5 세대는 토큰 상한(`budget_tokens`)을 400으로 거부하고, 사고
깊이를 등급(`output_config.effort`)으로 받는다. 그래서:

  - 등급 문자열(low·medium·high·xhigh·max) → `thinking: {type: adaptive}` + 그 등급.
  - 0·`none`(사고 끔) → **모델마다 표현이 다르다**: Haiku 5.5는 `disabled`, Sonnet 5.5는 `disabled`를
    400으로 거부하고 `between_tools`(도구 없는 콜에서는 사고 없음과 같다)를 받는다. 끌 수 없는
    모델(Opus 5.5 등)에 0이 오면 거부한다 — 조용히 켜진 채 돌면 청구서에서만 드러난다.
  - 양의 정수(토큰 상한) → 거부. Gemini 경량 티어의 축이다(OpenAI 경로와 같은 규율).

**거절은 실패다.** 안전 분류기가 끼어들면 HTTP 200에 `stop_reason: refusal`이 오고, 그 응답은
스키마를 지키지 않을 수 있다. 응답 길이 상한에 걸린 `max_tokens`도 잘린 JSON이다. 둘 다 이유를
달아 실패로 올린다 — 파싱 실패로 접히면 원인이 「형식 오류」로 위장된다.

**보관**: OpenAI의 `store: false` 같은 요청 단위 보관 금지 옵션은 이 provider에 없다(표준 보관
정책을 따른다 — 자막 원문이 실리는 용도를 옮길 때는 정책 판단이 먼저다).

전송·예산·재시도·시도 관측은 provider 공용(`llm.transport`)이다. 이 모듈이 소유하는 것은 요청
형태와 응답 해석뿐이다.
"""

from __future__ import annotations

import json
import time
from collections.abc import Mapping
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from llm.anthropic_schema import to_anthropic_schema
from llm.observation import build_call_record
from llm.openai_schema import unwrap_root
from llm.transport import HttpLlmTransport, LlmCallFailed, drop_nul

if TYPE_CHECKING:
    from collections.abc import Callable

    from llm.observation import LlmObserver

BASE_URL = "https://api.anthropic.com"
API_VERSION_PATH = "v1"
# 요청 형태의 버전 고정 — provider가 이 헤더 값으로 응답 방언을 고정한다(바꾸면 응답 해석이 달라진다).
ANTHROPIC_VERSION = "2023-06-01"
# 이 provider의 호출 종류는 하나다(메시지 생성). 관측 시도 레코드의 `method` 축에도 이 값이 실린다.
METHOD_MESSAGES = "messages"

# 사고 깊이 등급 — `output_config.effort`가 받는 어휘. `none`은 등급이 아니라 「끔」이다.
EFFORT_LEVELS: frozenset[str] = frozenset({"low", "medium", "high", "xhigh", "max"})

# 사고를 끄는 표현(모델별). 표에 없는 모델에 「끔」이 오면 거부한다 — 끌 수 없는 모델(Opus 5.5·Fable)에
# 끔을 보내면 400이고, 모르는 모델에 아무 표현이나 보내면 400이거나 조용히 켜진다.
_THINKING_OFF: Mapping[str, Mapping[str, str]] = {
    "claude-haiku-5-5": {"type": "disabled"},
    "claude-sonnet-5-5": {"type": "between_tools"},
    "claude-sonnet-5": {"type": "disabled"},  # OpenAI 대체 프로파일의 채점 모델
}

# 실패로 올리는 정지 사유 — 산출이 계약을 지켰다고 볼 수 없는 경우다.
_FAILED_STOPS: frozenset[str] = frozenset({"refusal", "max_tokens", "model_context_window_exceeded"})


class UnsupportedThinkingValue(RuntimeError):
    """이 provider·모델이 받을 수 없는 사고 강도 — **조용히 무시하지 않는다**."""

    def __init__(self, purpose: str, value: object, model: str) -> None:
        where = f"용도 {purpose!r}" if purpose else "기본값"
        super().__init__(
            f"Anthropic 사고 강도 무효({where}·{model}): {value!r} — "
            f"등급({sorted(EFFORT_LEVELS)}) 또는 끔(0·none)만 받는다. 끔은 "
            f"{sorted(_THINKING_OFF)}에서만 된다. 토큰 상한(양의 정수)은 Gemini 경량 티어의 축이다."
        )


@dataclass(frozen=True)
class AnthropicEndpoint:
    """호출 대상 좌표. 모델은 경로에 없다(본문에 실린다)."""

    api_key: str
    base_url: str = BASE_URL

    def url(self, model: str, method: str) -> str:
        del model  # 좌표 계약을 맞추느라 받되 쓰지 않는다 — 모델은 본문에 실린다.
        return f"{self.base_url}/{API_VERSION_PATH}/{method}"

    def headers(self) -> dict[str, str]:
        return {
            "x-api-key": self.api_key,
            "anthropic-version": ANTHROPIC_VERSION,
            "content-type": "application/json",
        }


@dataclass
class AnthropicClient:
    """산문 단발 + structured output 클라이언트(`LlmClient`·`StructuredExtractionClient`).

    Gemini·OpenAI 클라이언트와 **같은 경계**를 구현한다 — 호출부는 어느 provider인지 모른다.
    """

    transport: HttpLlmTransport
    # 응답 길이 상한(토큰, 사고 포함) — 잡 설정 주입(`llm.max_output_tokens`).
    max_tokens: int
    observer: LlmObserver | None = None
    role_by_model: Mapping[str, str] = field(default_factory=dict)
    # 용도 → 사고 강도 조회(잡 설정 주입). 미주입이면 사고 필드를 싣지 않는다(provider 기본값).
    thinking_for: Callable[[str], int | str] | None = None

    def complete(self, *, model: str, system: str, user: str, purpose: str = "") -> str:
        """system+user 1쌍 무상태 호출. 빈 산출은 실패로 승격한다(조용한 성공 0)."""
        return self._generate(model=model, system=system, user=user, schema=None, purpose=purpose)

    def complete_structured(
        self, *, model: str, system: str, user: str, schema: Mapping[str, Any], purpose: str = ""
    ) -> str:
        """JSON Schema 강제 호출 — JSON 문자열 반환(파싱은 호출자 몫).

        나가는 스키마는 이 provider 방언으로 좁히고(`llm.anthropic_schema`), 감싼 스칼라 루트만
        되돌린다. 호출자는 다른 provider에서 받던 것과 같은 모양을 본다.
        """
        return self._generate(model=model, system=system, user=user, schema=schema, purpose=purpose)

    def _generate(
        self,
        *,
        model: str,
        system: str,
        user: str,
        schema: Mapping[str, Any] | None,
        purpose: str = "",
    ) -> str:
        body: dict[str, Any] = {
            "model": model,
            "max_tokens": self.max_tokens,
            "messages": [{"role": "user", "content": user}],
        }
        if system:
            body["system"] = system
        output_config: dict[str, Any] = {}
        if schema is not None:
            output_config["format"] = {"type": "json_schema", "schema": to_anthropic_schema(schema)}
        if self.thinking_for is not None:
            thinking, effort = thinking_fields(model, self.thinking_for(purpose), purpose)
            body["thinking"] = thinking
            if effort is not None:
                output_config["effort"] = effort
        if output_config:
            body["output_config"] = output_config
        started = time.monotonic()
        attempts = 1
        try:
            payload, attempts = self.transport.post(model, METHOD_MESSAGES, body, purpose=purpose)
        except Exception as exc:
            self._observe(
                model,
                system,
                user,
                started,
                ok=False,
                attempts=getattr(exc, "attempts", attempts),
                error=type(exc).__name__,
                purpose=purpose,
                http_status=getattr(exc, "status", None),
                provider_code=getattr(exc, "provider_code", ""),
                provider_message=getattr(exc, "provider_message", ""),
            )
            raise
        text = _text_from(payload)
        stop = payload.get("stop_reason") if isinstance(payload, Mapping) else None
        failed_stop = stop if stop in _FAILED_STOPS else ""
        if schema is not None and text.strip() and not failed_stop:
            text = _restore(text, schema)
        prompt_tokens, completion_tokens, total_tokens, thinking_tokens, cached_tokens = _usage(
            payload
        )
        ok = bool(text.strip()) and not failed_stop
        self._observe(
            model,
            system,
            user,
            started,
            ok=ok,
            attempts=attempts,
            response_text=text,
            prompt_tokens=prompt_tokens,
            completion_tokens=completion_tokens,
            total_tokens=total_tokens,
            thinking_tokens=thinking_tokens,
            cached_tokens=cached_tokens,
            purpose=purpose,
            http_status=200,
            provider_code=_refusal_category(payload) if failed_stop == "refusal" else failed_stop,
        )
        if not ok:
            raise LlmCallFailed(
                model,
                200,
                attempts,
                reason=failed_stop or "empty_candidate",
                provider_code=_refusal_category(payload) if failed_stop == "refusal" else "",
            )
        return text

    def _observe(
        self,
        model: str,
        system: str,
        user: str,
        started: float,
        *,
        ok: bool,
        attempts: int,
        response_text: str = "",
        prompt_tokens: int | None = None,
        completion_tokens: int | None = None,
        total_tokens: int | None = None,
        thinking_tokens: int | None = None,
        cached_tokens: int | None = None,
        error: str = "",
        purpose: str = "",
        http_status: int | None = None,
        provider_code: str = "",
        provider_message: str = "",
    ) -> None:
        if self.observer is None:
            return
        self.observer.record(
            build_call_record(
                model=model,
                role=self.role_by_model.get(model, model),
                purpose=purpose,
                latency_ms=int((time.monotonic() - started) * 1000),
                ok=ok,
                system=system,
                user=user,
                response_text=response_text,
                prompt_tokens=prompt_tokens,
                completion_tokens=completion_tokens,
                total_tokens=total_tokens,
                thinking_tokens=thinking_tokens,
                cached_tokens=cached_tokens,
                attempts=attempts,
                error=error,
                http_status=http_status,
                provider_code=provider_code,
                provider_message=provider_message,
            )
        )


def thinking_fields(
    model: str, value: int | str, purpose: str = ""
) -> tuple[dict[str, str], str | None]:
    """사고 강도 → (`thinking` 필드, `output_config.effort`). 끔이면 effort를 싣지 않는다.

    끔에 effort를 함께 싣지 않는 이유: effort는 사고만이 아니라 **응답 본문 토큰 전부**를 줄인다.
    사고를 끈 만드는 계열(추출 등)에 낮은 등급을 덧붙이면 산출이 짧아져 사건이 빠진다 — 그 자리는
    모델 기본 등급으로 둔다.
    """
    if isinstance(value, bool):
        raise UnsupportedThinkingValue(purpose, value, model)
    if value in {0, "none"}:
        off = _THINKING_OFF.get(model)
        if off is None:
            raise UnsupportedThinkingValue(purpose, value, model)
        return dict(off), None
    if isinstance(value, str) and value in EFFORT_LEVELS:
        return {"type": "adaptive"}, value
    raise UnsupportedThinkingValue(purpose, value, model)


def _text_from(body: Mapping[str, Any]) -> str:
    """응답에서 텍스트만 — `content[]`의 `text` 블록을 잇는다(사고 블록은 종류로 거른다)."""
    parts: list[str] = []
    content = body.get("content") if isinstance(body, Mapping) else None
    for block in content or ():
        if isinstance(block, Mapping) and block.get("type") == "text":
            parts.append(str(block.get("text", "")))
    return drop_nul("".join(parts))


def _restore(text: str, schema: Mapping[str, Any]) -> str:
    """감싼 스칼라 루트를 벗긴다. 파싱 불가면 원문 그대로 — 판정은 호출자 몫이다."""
    try:
        parsed = json.loads(text)
    except (json.JSONDecodeError, TypeError):
        return text
    unwrapped = unwrap_root(parsed, schema)
    if unwrapped is parsed:
        return text  # 감싼 적 없는 스키마 — 문자열을 다시 직렬화하지 않는다(바이트 그대로).
    return json.dumps(unwrapped, ensure_ascii=False)


def _refusal_category(body: Mapping[str, Any]) -> str:
    """거절 범주(닫힌 어휘) — 없으면 `refusal`."""
    details = body.get("stop_details") if isinstance(body, Mapping) else None
    if isinstance(details, Mapping):
        category = details.get("category")
        if isinstance(category, str) and category:
            return category
    return "refusal"


def _usage(
    body: Mapping[str, Any],
) -> tuple[int | None, int | None, int | None, int | None, int | None]:
    """응답의 토큰 계량 — (프롬프트, 응답, 총계, 사고, 캐시 적중).

    ⚠️ 프롬프트 총량은 세 칸의 합이다(`input_tokens`는 마지막 캐시 지점 **뒤**만 센다) — 다른 provider
    레코드와 같은 뜻(「이 요청의 전체 입력」)이 되게 여기서 더한다.
    ⚠️ `output_tokens`에는 **사고 토큰이 들어 있다**(청구 기준 총계). 응답 축에 그대로 실으면 집계가
    사고를 두 번 세므로(`tokens_by_model`이 응답 + 사고를 더한다) 사고분을 빼서 넘긴다 — OpenAI
    경로와 같은 보정이다.
    """
    usage = body.get("usage") if isinstance(body, Mapping) else None
    if not isinstance(usage, Mapping):
        return None, None, None, None, None
    fresh = _int(usage.get("input_tokens"))
    written = _int(usage.get("cache_creation_input_tokens"))
    read = _int(usage.get("cache_read_input_tokens"))
    prompt = None if fresh is None else fresh + (written or 0) + (read or 0)
    output = _int(usage.get("output_tokens"))
    details = usage.get("output_tokens_details")
    thinking = _int(details.get("thinking_tokens")) if isinstance(details, Mapping) else None
    completion = output - (thinking or 0) if output is not None else None
    total = prompt + output if prompt is not None and output is not None else None
    return prompt, completion, total, thinking, read


def _int(value: Any) -> int | None:
    return value if isinstance(value, int) and not isinstance(value, bool) else None
