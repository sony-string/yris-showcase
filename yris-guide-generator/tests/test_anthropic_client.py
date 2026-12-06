"""실 Anthropic 클라이언트 — 요청 형태·사고 매핑·정지 사유·계량 해석(실 API 0, 페이크 전송).

공식 문서로 고정된 것: `POST /v1/messages` · 모델은 **본문에** · `x-api-key`+`anthropic-version` 헤더 ·
구조화 출력은 `output_config.format={type:json_schema, schema}` · 사고 깊이는 `output_config.effort` ·
응답 텍스트는 `content[]`의 text 블록(사고 블록이 앞설 수 있다) · `output_tokens`는 사고를 포함한다.
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from typing import Any

import pytest
from llm.anthropic import AnthropicClient, AnthropicEndpoint, UnsupportedThinkingValue, thinking_fields
from llm.config import LlmClientConfig
from llm.observation import CollectingLlmObserver
from llm.transport import HttpLlmTransport, LlmAccountBlocked, LlmCallBudget, LlmCallFailed


@dataclass
class _Response:
    status_code: int
    payload: dict[str, Any]
    headers: dict[str, str] = field(default_factory=dict)

    def json(self) -> dict[str, Any]:
        return self.payload


@dataclass
class _FakeHttp:
    responses: list[_Response] = field(default_factory=list)
    requests: list[dict[str, Any]] = field(default_factory=list)

    def post(self, url, *, headers, json, timeout):  # httpx 시그니처 그대로
        self.requests.append({"url": url, "headers": headers, "body": json, "timeout": timeout})
        return self.responses[min(len(self.requests) - 1, len(self.responses) - 1)]

    def close(self) -> None:
        return None


def _config(**kw) -> LlmClientConfig:
    base = {
        "call_budget": 20,
        "call_budget_per_episode": 10,
        "timeout_seconds": 30.0,
        "max_retries": 2,
        "retry_base_seconds": 0.01,
        "min_interval_seconds": 0.0,
        "thinking_default": 0,
        "thinking_budgets": {},
        "max_output_tokens": 16000,
    }
    base.update(kw)
    return LlmClientConfig(**base)


def _transport(http: _FakeHttp, *, config=None, observer=None, sleeps=None) -> HttpLlmTransport:
    cfg = config or _config()
    return HttpLlmTransport(
        endpoint=AnthropicEndpoint(api_key="sk-ant-test"),
        config=cfg,
        budget=LlmCallBudget(budget=cfg.call_budget),
        sleeper=(sleeps.append if sleeps is not None else (lambda _s: None)),
        observer=observer,
        _client=http,
    )


def _client(http: _FakeHttp, *, config=None, observer=None, thinking=True) -> AnthropicClient:
    cfg = config or _config()
    return AnthropicClient(
        _transport(http, config=cfg, observer=observer),
        max_tokens=cfg.max_output_tokens,
        observer=observer,
        thinking_for=cfg.thinking_for if thinking else None,
    )


def _message(text: str, *, stop="end_turn", usage=None, thinking_block=True, **extra) -> _Response:
    content = ([{"type": "thinking", "thinking": "", "signature": "sig"}] if thinking_block else []) + [
        {"type": "text", "text": text}
    ]
    return _Response(
        200,
        {
            "type": "message",
            "content": content,
            "stop_reason": stop,
            "usage": usage
            or {
                "input_tokens": 50,
                "cache_creation_input_tokens": 0,
                "cache_read_input_tokens": 30,
                "output_tokens": 120,
                "output_tokens_details": {"thinking_tokens": 70},
            },
            **extra,
        },
    )


_OBJ_SCHEMA = {
    "type": "object",
    "additionalProperties": False,
    "required": ["reasoning", "text"],
    "propertyOrdering": ["reasoning", "text"],
    "properties": {"reasoning": {"type": "string"}, "text": {"type": "string"}},
}


# ── 요청 형태 ────────────────────────────────────────────────────
def test_the_call_goes_to_the_messages_endpoint_with_the_model_and_length_cap_in_the_body() -> None:
    http = _FakeHttp(responses=[_message("결과")])
    _client(http).complete(model="claude-haiku-5-5", system="s", user="u")

    request = http.requests[0]
    assert request["url"] == "https://api.anthropic.com/v1/messages"
    assert request["headers"]["x-api-key"] == "sk-ant-test"
    assert request["headers"]["anthropic-version"] == "2023-06-01"
    body = request["body"]
    assert body["model"] == "claude-haiku-5-5"
    assert body["max_tokens"] == 16000
    assert body["system"] == "s"
    assert body["messages"] == [{"role": "user", "content": "u"}]
    # 5.5 세대가 400으로 거부하는 키는 어느 경로에서도 싣지 않는다.
    assert not {"temperature", "top_p", "top_k"} & set(body)


def test_a_structured_call_sends_the_narrowed_schema_under_output_config() -> None:
    http = _FakeHttp(responses=[_message(json.dumps({"reasoning": "r", "text": "t"}))])
    out = _client(http).complete_structured(
        model="claude-haiku-5-5", system="s", user="u", schema=_OBJ_SCHEMA
    )

    fmt = http.requests[0]["body"]["output_config"]["format"]
    assert fmt["type"] == "json_schema"
    assert "propertyOrdering" not in fmt["schema"]
    assert list(fmt["schema"]["properties"]) == ["reasoning", "text"]
    assert json.loads(out) == {"reasoning": "r", "text": "t"}


def test_a_scalar_root_schema_is_wrapped_on_the_way_out_and_unwrapped_on_the_way_back() -> None:
    """인물 택1은 닫힌 enum 스칼라 루트다 — 감싸 보내고 돌아온 값에서 벗겨 호출자는 같은 모양을 본다."""
    schema = {"enum": ["A", "B", "NONE"]}
    http = _FakeHttp(responses=[_message(json.dumps({"value": "B"}))])
    out = _client(http).complete_structured(model="claude-haiku-5-5", system="", user="u", schema=schema)

    sent = http.requests[0]["body"]["output_config"]["format"]["schema"]
    assert sent["type"] == "object" and sent["properties"]["value"] == schema
    assert json.loads(out) == "B"
    assert "system" not in http.requests[0]["body"]  # 빈 system은 싣지 않는다


# ── 사고 매핑 ────────────────────────────────────────────────────
@pytest.mark.parametrize(
    ("model", "value", "thinking", "effort"),
    [
        ("claude-haiku-5-5", 0, {"type": "disabled"}, None),
        ("claude-haiku-5-5", "none", {"type": "disabled"}, None),
        ("claude-sonnet-5-5", 0, {"type": "between_tools"}, None),
        ("claude-haiku-5-5", "low", {"type": "adaptive"}, "low"),
        ("claude-sonnet-5-5", "medium", {"type": "adaptive"}, "medium"),
        ("claude-opus-5-5", "high", {"type": "adaptive"}, "high"),
        ("claude-sonnet-5", 0, {"type": "disabled"}, None),
        ("claude-sonnet-5", "low", {"type": "adaptive"}, "low"),
    ],
    ids=["haiku-off", "haiku-none", "sonnet-off", "haiku-low", "sonnet-medium", "opus-high", "sonnet5-off",
         "sonnet5-low"],
)
def test_thinking_values_map_to_the_per_model_request_fields(model, value, thinking, effort) -> None:
    assert thinking_fields(model, value) == (thinking, effort)


@pytest.mark.parametrize(
    ("model", "value"),
    [
        ("claude-haiku-5-5", 512),  # 토큰 상한은 5.5 세대가 400으로 거부한다
        ("claude-opus-5-5", 0),  # 사고를 끌 수 없는 모델
        ("claude-unknown-9", 0),  # 끄는 표현을 모르는 모델 — 아무 표현이나 보내지 않는다
        ("claude-haiku-5-5", True),
        ("claude-haiku-5-5", "dynamic"),
    ],
    ids=["budget", "opus-off", "unknown-off", "bool", "unknown-grade"],
)
def test_thinking_values_the_model_cannot_take_are_refused_not_ignored(model, value) -> None:
    with pytest.raises(UnsupportedThinkingValue):
        thinking_fields(model, value)


def test_the_thinking_lookup_goes_by_purpose_and_off_carries_no_effort() -> None:
    """끔에는 effort를 싣지 않는다 — effort는 본문 토큰까지 줄여 추출 산출을 깎는다."""
    cfg = _config(thinking_default=0, thinking_budgets={"materialize:localize": "low"})
    http = _FakeHttp(responses=[_message("a"), _message("b")])
    client = _client(http, config=cfg)
    client.complete(model="claude-haiku-5-5", system="s", user="u", purpose="extract:timeline")
    client.complete(model="claude-haiku-5-5", system="s", user="u", purpose="materialize:localize")

    first, second = (r["body"] for r in http.requests)
    assert first["thinking"] == {"type": "disabled"} and "output_config" not in first
    assert second["thinking"] == {"type": "adaptive"}
    assert second["output_config"] == {"effort": "low"}


def test_without_a_thinking_lookup_no_thinking_field_is_sent() -> None:
    http = _FakeHttp(responses=[_message("a")])
    _client(http, thinking=False).complete(model="claude-haiku-5-5", system="s", user="u")
    assert "thinking" not in http.requests[0]["body"]


# ── 응답 해석·정지 사유 ───────────────────────────────────────────
def test_text_is_taken_from_text_blocks_only_by_type() -> None:
    http = _FakeHttp(
        responses=[
            _Response(
                200,
                {
                    "content": [
                        {"type": "thinking", "thinking": "숙고", "signature": "s"},
                        {"type": "text", "text": "앞"},
                        {"type": "redacted_thinking", "data": "x"},
                        {"type": "text", "text": "뒤\u0000"},
                    ],
                    "stop_reason": "end_turn",
                    "usage": {"input_tokens": 1, "output_tokens": 1},
                },
            )
        ]
    )
    assert _client(http).complete(model="claude-haiku-5-5", system="s", user="u") == "앞뒤"


@pytest.mark.parametrize(
    ("stop", "details", "code"),
    [
        ("refusal", {"type": "refusal", "category": "general_harms"}, "general_harms"),
        ("refusal", None, "refusal"),
        ("max_tokens", None, ""),
        ("model_context_window_exceeded", None, ""),
    ],
    ids=["refusal-category", "refusal-bare", "max-tokens", "context"],
)
def test_a_stop_that_breaks_the_output_contract_is_a_failure_with_its_reason(stop, details, code) -> None:
    """거절·길이 상한은 스키마를 못 지킨 응답이다 — 파싱 실패로 접히면 원인이 형식 오류로 위장된다."""
    observer = CollectingLlmObserver()
    extra = {"stop_details": details} if details else {}
    http = _FakeHttp(responses=[_message('{"reasoning": "r", "te', stop=stop, **extra)])
    with pytest.raises(LlmCallFailed) as raised:
        _client(http, observer=observer).complete_structured(
            model="claude-haiku-5-5", system="s", user="u", schema=_OBJ_SCHEMA
        )
    assert raised.value.reason == stop
    assert raised.value.provider_code == code
    assert observer.calls[-1].ok is False


def test_an_empty_answer_is_a_failure_not_a_silent_success() -> None:
    http = _FakeHttp(responses=[_message("   ")])
    with pytest.raises(LlmCallFailed) as raised:
        _client(http).complete(model="claude-haiku-5-5", system="s", user="u")
    assert raised.value.reason == "empty_candidate"


# ── 계량 ─────────────────────────────────────────────────────────
def test_usage_sums_the_three_input_slots_and_splits_thinking_out_of_output() -> None:
    """프롬프트 = 세 칸 합(input_tokens는 캐시 지점 뒤만 센다), 응답 = 출력 − 사고(두 번 세지 않게)."""
    observer = CollectingLlmObserver()
    usage = {
        "input_tokens": 50,
        "cache_creation_input_tokens": 20,
        "cache_read_input_tokens": 30,
        "output_tokens": 120,
        "output_tokens_details": {"thinking_tokens": 70},
    }
    http = _FakeHttp(responses=[_message("결과", usage=usage)])
    _client(http, observer=observer).complete(
        model="claude-haiku-5-5", system="s", user="u", purpose="materialize:localize"
    )

    record = observer.calls[-1]
    assert record.prompt_tokens == 100
    assert record.cached_tokens == 30
    assert record.thinking_tokens == 70
    assert record.completion_tokens == 50
    assert record.total_tokens == 220


def test_usage_without_a_thinking_breakdown_keeps_output_whole() -> None:
    observer = CollectingLlmObserver()
    http = _FakeHttp(responses=[_message("결과", usage={"input_tokens": 9, "output_tokens": 4})])
    _client(http, observer=observer).complete(model="claude-haiku-5-5", system="s", user="u")

    record = observer.calls[-1]
    assert (record.prompt_tokens, record.completion_tokens, record.thinking_tokens) == (9, 4, None)


# ── 전송: 과부하·대기 힌트·계정 차단 ──────────────────────────────
def test_an_overloaded_529_is_retried_like_a_503() -> None:
    http = _FakeHttp(
        responses=[
            _Response(529, {"type": "error", "error": {"type": "overloaded_error", "message": "busy"}}),
            _message("결과"),
        ]
    )
    assert _client(http).complete(model="claude-haiku-5-5", system="s", user="u") == "결과"
    assert len(http.requests) == 2


def test_a_retry_after_hint_is_a_floor_on_the_backoff() -> None:
    sleeps: list[float] = []
    http = _FakeHttp(
        responses=[
            _Response(
                429,
                {"type": "error", "error": {"type": "rate_limit_error", "message": "slow down"}},
                headers={"retry-after": "7"},
            ),
            _message("결과"),
        ]
    )
    transport = _transport(http, sleeps=sleeps)
    AnthropicClient(transport, max_tokens=100).complete(model="claude-haiku-5-5", system="s", user="u")
    assert 7.0 in sleeps


def test_the_tier_spend_cap_aborts_the_run_without_retrying() -> None:
    """월 지출 상한은 다음 달까지 같은 답이다 — 재시도·격리로 흡수하지 않고 런을 멈춘다."""
    cap = _Response(
        429,
        {
            "type": "error",
            "error": {
                "type": "rate_limit_error",
                "message": "You have reached your API usage limits",
                "details": {"error_code": "enforced_spend_limit_reached"},
            },
        },
    )
    http = _FakeHttp(responses=[cap, _message("결과")])
    with pytest.raises(LlmAccountBlocked) as raised:
        _client(http).complete(model="claude-haiku-5-5", system="s", user="u")
    assert raised.value.aborts_run is True
    assert raised.value.provider_code == "enforced_spend_limit_reached"
    assert len(http.requests) == 1


@pytest.mark.parametrize(
    ("status", "message"),
    [
        (400, "Your credit balance is too low to access the Anthropic API."),
        (400, "You have reached your specified API usage limits. You will regain access on 2026-11-01."),
        (402, "There is an issue with your billing."),
    ],
    ids=["credit-low", "own-spend-limit", "billing"],
)
def test_an_account_level_block_aborts_the_run(status, message) -> None:
    error_type = "billing_error" if status == 402 else "invalid_request_error"
    http = _FakeHttp(
        responses=[_Response(status, {"type": "error", "error": {"type": error_type, "message": message}})]
    )
    with pytest.raises(LlmAccountBlocked):
        _client(http).complete(model="claude-haiku-5-5", system="s", user="u")


def test_an_ordinary_bad_request_is_still_a_plain_failure() -> None:
    """계정 차단 문구가 없는 400은 그 요청 하나의 실패다 — 런을 멈추지 않는다."""
    http = _FakeHttp(
        responses=[
            _Response(
                400,
                {"type": "error", "error": {"type": "invalid_request_error", "message": "bad schema"}},
            )
        ]
    )
    with pytest.raises(LlmCallFailed) as raised:
        _client(http).complete(model="claude-haiku-5-5", system="s", user="u")
    assert not isinstance(raised.value, LlmAccountBlocked)
    assert raised.value.provider_code == "invalid_request_error"
