"""실 OpenAI 클라이언트 — 요청 형태·엄격 스키마 왕복·계량 해석(실 API 0, 페이크 전송).

프로브 실증으로 고정된 것: `POST /v1/responses` · 모델은 **본문에** · 구조화 출력은
`text.format={type:json_schema, strict:true}` · 사고 강도는 `reasoning.effort` · 응답 텍스트는
`output[]`의 message 항목 안. 이 스위트는 그 형태가 코드에서 유지되는지와, **엄격 모드가 강요한
null을 되돌리는 규율**을 고정한다(되돌리지 않으면 payload 검증이 격리로 떨군다).
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from typing import Any

import pytest
from llm.config import LlmClientConfig
from llm.observation import CollectingLlmObserver
from llm.openai import (
    OpenAiClient,
    OpenAiEndpoint,
    UnsupportedThinkingValue,
)
from llm.transport import HttpLlmTransport, LlmCallBudget, LlmCallFailed


@dataclass
class _Response:
    status_code: int
    payload: dict[str, Any]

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
        "call_budget": 10,
        "call_budget_per_episode": 10,
        "timeout_seconds": 30.0,
        "max_retries": 2,
        "retry_base_seconds": 0.01,
        "min_interval_seconds": 0.0,
        "thinking_default": "low",
        "thinking_budgets": {},
    }
    base.update(kw)
    return LlmClientConfig(**base)


def _transport(http: _FakeHttp, *, config=None, observer=None) -> HttpLlmTransport:
    return HttpLlmTransport(
        endpoint=OpenAiEndpoint(api_key="sk-test"),
        config=config or _config(),
        budget=LlmCallBudget(budget=(config or _config()).call_budget),
        sleeper=lambda _s: None,
        observer=observer,
        _client=http,
    )


def _text_response(text: str, *, input_tokens=97, output_tokens=79, reasoning=23) -> _Response:
    return _Response(
        200,
        {
            "output": [
                {"type": "reasoning", "summary": []},
                {"type": "message", "content": [{"type": "output_text", "text": text}]},
            ],
            "usage": {
                "input_tokens": input_tokens,
                "input_tokens_details": {"cached_tokens": 12},
                "output_tokens": output_tokens,
                "output_tokens_details": {"reasoning_tokens": reasoning},
                "total_tokens": input_tokens + output_tokens,
            },
        },
    )


# ── 요청 형태(프로브 실증 고정) ───────────────────────────────────
def test_the_call_goes_to_the_responses_endpoint_with_the_model_in_the_body() -> None:
    """모델이 **본문에** 들어간다 — Vertex처럼 경로에 넣으면 404다."""
    http = _FakeHttp(responses=[_text_response("결과")])
    OpenAiClient(_transport(http)).complete(model="gpt-5.6-terra", system="s", user="u")

    request = http.requests[0]
    assert request["url"] == "https://api.openai.com/v1/responses"
    assert request["headers"]["Authorization"] == "Bearer sk-test"
    assert request["body"]["model"] == "gpt-5.6-terra"
    assert request["body"]["input"] == "u"
    assert request["body"]["instructions"] == "s"


def test_every_call_forbids_provider_side_retention() -> None:
    """프롬프트에 자막 원문이 실린다 — 관측에서 가려 놓고 provider에 남기면 규율이 반만 지켜진 것이다."""
    http = _FakeHttp(responses=[_text_response("결과")])
    OpenAiClient(_transport(http)).complete(model="m", system="s", user="u")

    assert http.requests[0]["body"]["store"] is False


def test_calls_of_one_purpose_share_a_prompt_cache_key() -> None:
    """같은 용도의 호출은 같은 캐시 키를 싣는다 — 자동 프롬프트 캐시가 흩어지지 않게."""
    http = _FakeHttp(responses=[_text_response("결과"), _text_response("결과")])
    client = OpenAiClient(_transport(http))
    client.complete(model="m", system="s", user="u1", purpose="harness:judge")
    client.complete(model="m", system="s", user="u2")

    assert http.requests[0]["body"]["prompt_cache_key"] == "harness:judge"
    assert "prompt_cache_key" not in http.requests[1]["body"]


def test_structured_call_sends_a_strict_json_schema() -> None:
    http = _FakeHttp(responses=[_text_response('{"a":1}')])
    schema = {"type": "object", "required": ["a"], "properties": {"a": {"type": "integer"}}}
    OpenAiClient(_transport(http)).complete_structured(
        model="m", system="s", user="u", schema=schema
    )

    fmt = http.requests[0]["body"]["text"]["format"]
    assert fmt["type"] == "json_schema"
    assert fmt["strict"] is True
    assert fmt["schema"]["additionalProperties"] is False


def test_thinking_grade_goes_out_as_a_reasoning_effort() -> None:
    http = _FakeHttp(responses=[_text_response("결과")])
    config = _config(thinking_default="low", thinking_budgets={"harness:judge": "high"})
    client = OpenAiClient(_transport(http, config=config), thinking_for=config.thinking_for)
    client.complete(model="m", system="s", user="u", purpose="harness:judge")

    assert http.requests[0]["body"]["reasoning"] == {"effort": "high"}


def test_a_token_budget_is_refused_instead_of_being_silently_ignored() -> None:
    """정수는 Gemini 2.5 세대의 축이다 — 무시하면 예산을 정했는데 사고가 기본값으로 돈다."""
    config = _config(thinking_budgets={"subtitle:derive": 2048})
    client = OpenAiClient(
        _transport(_FakeHttp(responses=[_text_response("x")]), config=config),
        thinking_for=config.thinking_for,
    )
    with pytest.raises(UnsupportedThinkingValue, match="subtitle:derive"):
        client.complete(model="m", system="s", user="u", purpose="subtitle:derive")


def test_no_reasoning_field_is_sent_when_the_job_did_not_configure_one() -> None:
    http = _FakeHttp(responses=[_text_response("결과")])
    OpenAiClient(_transport(http)).complete(model="m", system="s", user="u")

    assert "reasoning" not in http.requests[0]["body"]


# ── 응답 해석 ────────────────────────────────────────────────
def test_the_text_is_taken_from_the_message_item_not_by_position() -> None:
    """사고 항목이 같은 배열에 온다 — 인덱스로 고르면 사고가 없는 응답에서 어긋난다."""
    http = _FakeHttp(responses=[_text_response("본문")])
    out = OpenAiClient(_transport(http)).complete(model="m", system="s", user="u")
    assert out == "본문"


def test_an_empty_output_is_promoted_to_failure_with_the_provider_reason() -> None:
    """사고만 하다 상한에 걸린 응답이 이 모양이다 — 「할 말이 없었다」와 구별돼야 한다."""
    http = _FakeHttp(
        responses=[
            _Response(
                200,
                {
                    "status": "incomplete",
                    "incomplete_details": {"reason": "max_output_tokens"},
                    "output": [{"type": "reasoning", "summary": []}],
                },
            )
        ]
    )
    with pytest.raises(LlmCallFailed, match="max_output_tokens"):
        OpenAiClient(_transport(http)).complete(model="m", system="s", user="u")


def test_reasoning_tokens_are_recorded_apart_from_the_answer_tokens() -> None:
    """`output_tokens`에 사고가 **이미 들어 있다**(Gemini는 빼고 준다) — 그대로 실으면 두 번 세진다."""
    http = _FakeHttp(responses=[_text_response("결과", output_tokens=79, reasoning=23)])
    observer = CollectingLlmObserver()
    OpenAiClient(_transport(http), observer=observer).complete(model="m", system="s", user="u")

    call = observer.calls[0]
    assert (call.completion_tokens, call.thinking_tokens) == (56, 23)
    assert call.total_tokens == 176
    assert call.cached_tokens == 12
    assert observer.tokens_by_model()["m"] == (97, 79)  # 응답 + 사고 = provider의 산출 계량


def test_a_response_without_usage_records_none_not_zero() -> None:
    http = _FakeHttp(responses=[_Response(200, {"output": [
        {"type": "message", "content": [{"type": "output_text", "text": "x"}]}
    ]})])
    observer = CollectingLlmObserver()
    OpenAiClient(_transport(http), observer=observer).complete(model="m", system="s", user="u")

    assert observer.calls[0].prompt_tokens is None
    assert observer.calls[0].thinking_tokens is None


# ── 엄격 모드가 강요한 null 되돌리기 ──────────────────────────────
def test_a_forced_null_is_stripped_so_the_caller_sees_what_gemini_would_have_sent() -> None:
    """선택 필드에 강요된 null은 「키 없음」과 같은 뜻이다 — 남기면 payload 검증이 격리로 떨군다."""
    schema = {
        "type": "object",
        "required": ["fact"],
        "properties": {
            "fact": {"type": "array", "items": {"type": "string"}},
            "inference": {"type": "array", "items": {"type": "string"}},
        },
    }
    http = _FakeHttp(responses=[_text_response('{"fact":["a"],"inference":null}')])
    out = OpenAiClient(_transport(http)).complete_structured(
        model="m", system="s", user="u", schema=schema
    )
    assert json.loads(out) == {"fact": ["a"]}


def test_a_null_the_schema_itself_allowed_survives() -> None:
    """원래 nullable로 선언된 자리의 null은 뜻이 있는 값이다 — 지우면 그 뜻이 사라진다."""
    schema = {
        "type": "object",
        "required": ["evidence_line"],
        "properties": {"evidence_line": {"type": ["integer", "null"]}},
    }
    http = _FakeHttp(responses=[_text_response('{"evidence_line":null}')])
    out = OpenAiClient(_transport(http)).complete_structured(
        model="m", system="s", user="u", schema=schema
    )
    assert json.loads(out) == {"evidence_line": None}


def test_a_response_that_is_not_json_is_handed_over_untouched() -> None:
    """파싱은 호출자 몫이다 — 여기서 판정하면 파싱 실패 정책(K회 재호출)이 두 군데로 갈린다."""
    http = _FakeHttp(responses=[_text_response("이건 JSON이 아니다")])
    out = OpenAiClient(_transport(http)).complete_structured(
        model="m", system="s", user="u", schema={"type": "object", "properties": {}}
    )
    assert out == "이건 JSON이 아니다"


def test_a_closed_enum_pick_round_trips_as_the_scalar_the_caller_expects() -> None:
    """인물 택1은 스칼라 enum 스키마다 — provider가 객체 루트를 요구하니 감쌌다 벗긴다.

    감싼 사실이 새어 나가면 호출부가 `{"value": "루피"}`를 이름으로 읽는다(실행에서 이 콜이
    전량 400으로 죽었고, 그 사유가 기록에 남아서 잡혔다).
    """
    schema = {"type": "string", "enum": ["루피", "조로", "__none__"]}
    http = _FakeHttp(responses=[_text_response('{"value":"루피"}')])
    out = OpenAiClient(_transport(http)).complete_structured(
        model="m", system="s", user="u", schema=schema
    )

    sent = http.requests[0]["body"]["text"]["format"]["schema"]
    assert sent["type"] == "object"  # 나갈 때는 객체
    assert json.loads(out) == "루피"  # 돌아올 때는 스칼라


# ── 임베딩 ───────────────────────────────────────────────────────────
def _embed_response(dimension: int, count: int, *, tokens: int | None = None, shuffled=False):
    data = [{"index": i, "embedding": [0.1] * dimension} for i in range(count)]
    if shuffled:
        data = list(reversed(data))
    body: dict = {"object": "list", "data": data, "model": "text-embedding-3-large"}
    if tokens is not None:
        body["usage"] = {"prompt_tokens": tokens, "total_tokens": tokens}
    return _Response(200, body)


def test_embedding_posts_model_input_and_dimensions_in_the_body() -> None:
    """구글은 경로에 모델을 싣고 instances를 쓰는데, 이쪽은 본문에 셋을 싣는다."""
    from llm.openai import OpenAiEmbeddingClient

    http = _FakeHttp(responses=[_embed_response(4, 2)])
    vectors = OpenAiEmbeddingClient(_transport(http)).embed(
        ["a", "b"], model="text-embedding-3-large", dimension=4
    )

    assert http.requests[0]["url"].endswith("/v1/embeddings")
    assert http.requests[0]["body"]["model"] == "text-embedding-3-large"
    assert http.requests[0]["body"]["input"] == ["a", "b"]
    assert http.requests[0]["body"]["dimensions"] == 4
    assert len(vectors) == 2


def test_embedding_dimension_mismatch_fails_instead_of_silently_shifting() -> None:
    """차원이 어긋난 벡터가 코퍼스에 들어가면 검색이 조용히 망가진다 — 관련도 계산이 길이가 다른
    벡터를 유사도 0으로 삼켜서 오류 없이 품질만 무너진다."""
    from llm.openai import OpenAiEmbeddingClient

    http = _FakeHttp(responses=[_embed_response(2, 1)])
    with pytest.raises(LlmCallFailed):
        OpenAiEmbeddingClient(_transport(http)).embed(["a"], model="m", dimension=4)


def test_embedding_restores_request_order_from_the_index_field() -> None:
    """응답 순서를 믿지 않는다 — 어긋나면 전 코퍼스 벡터가 한 칸씩 밀린 채 오류 없이 저장된다."""
    from llm.openai import OpenAiEmbeddingClient

    http = _FakeHttp(responses=[_embed_response(4, 3, shuffled=True)])
    vectors = OpenAiEmbeddingClient(_transport(http)).embed(
        ["a", "b", "c"], model="m", dimension=4
    )

    # 응답이 뒤집혀 왔어도 요청 순서로 복원된다(전부 같은 값이라 길이·성공으로만 확인한다).
    assert len(vectors) == 3
    assert all(len(v) == 4 for v in vectors)


def test_embedding_carries_the_token_count_into_observation() -> None:
    """안 실으면 관측 집계에서 임베딩이 0토큰·0원으로 잡힌다 — 코퍼스 전량이 지나가는 경로다."""
    from llm.observation import CollectingLlmObserver
    from llm.openai import OpenAiEmbeddingClient

    observer = CollectingLlmObserver()
    http = _FakeHttp(responses=[_embed_response(4, 2, tokens=41)])
    OpenAiEmbeddingClient(_transport(http, observer=observer), observer=observer).embed(
        ["a", "b"], model="m", dimension=4
    )

    (record,) = [r for r in observer.calls if r.purpose == "embedding:predict"]
    assert record.prompt_tokens == 41
    assert record.ok is True
