"""실 Gemini 클라이언트 — 경로·인증·콜 예산·재시도·관측 마스킹(실 API 0, 페이크 전송).

프로브 실증(2026-07-29)으로 고정된 것: aiplatform publishers 경로 · `x-goog-api-key` 헤더 ·
`contents[].role` 필수. 이 스위트는 그 형태가 코드에서 유지되는지와, **과금에 직결되는 규율**
(시도마다 예산 차감 · 초과 시 명시 실패 · 빈 산출 실패 승격)을 고정한다.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any

import pytest
from llm.config import LlmClientConfig
from llm.gemini import (
    GeminiClient,
    GeminiEmbeddingClient,
    GeminiEndpoint,
    _to_response_schema,
)
from llm.observation import CollectingLlmObserver, ObservedRedaction, observed_redactions
from llm.transport import (
    HttpLlmTransport,
    LlmCallBudget,
    LlmCallBudgetExceeded,
    LlmCallFailed,
)


@dataclass
class _Response:
    status_code: int
    payload: dict[str, Any]

    def json(self) -> dict[str, Any]:
        return self.payload


@dataclass
class _FakeHttp:
    """httpx.Client 대역 — 요청을 기록하고 큐에서 응답을 꺼낸다(마지막 응답 반복)."""

    responses: list[_Response] = field(default_factory=list)
    requests: list[dict[str, Any]] = field(default_factory=list)
    # 전송 예외 대역(읽기 타임아웃 등) — 세팅 시 매 요청이 이 예외로 죽는다.
    raises: BaseException | None = None
    # 앞 몇 번만 죽일지(None = 매번). 「느린 한 번 뒤 정상 응답」을 만드는 자리다.
    raises_first: int | None = None

    def post(self, url, *, headers, json, timeout):  # httpx 시그니처 그대로
        self.requests.append({"url": url, "headers": headers, "body": json, "timeout": timeout})
        if self.raises is not None and (
            self.raises_first is None or len(self.requests) <= self.raises_first
        ):
            raise self.raises
        index = min(len(self.requests) - 1, len(self.responses) - 1)
        return self.responses[index]

    def close(self) -> None:
        return None


class _ReadTimeout(Exception):
    """httpx.ReadTimeout 대역 — 응답을 못 받았지만 서버는 완료했을 수 있는 구간."""


def _config(**kw) -> LlmClientConfig:
    base = {
        "call_budget": 10,
        "call_budget_per_episode": 10,
        "timeout_seconds": 30.0,
        "max_retries": 2,
        "retry_base_seconds": 0.01,
        "min_interval_seconds": 0.0,
        "thinking_default": 512,
        "thinking_budgets": {},
    }
    base.update(kw)
    return LlmClientConfig(**base)


def _text_response(text: str, *, prompt_tokens: int = 11, completion_tokens: int = 7) -> _Response:
    return _Response(
        200,
        {
            "candidates": [{"content": {"parts": [{"text": text}]}}],
            "usageMetadata": {
                "promptTokenCount": prompt_tokens,
                "candidatesTokenCount": completion_tokens,
                "totalTokenCount": prompt_tokens + completion_tokens,
            },
        },
    )


def _transport(
    http: _FakeHttp,
    *,
    config: LlmClientConfig | None = None,
    observer: CollectingLlmObserver | None = None,
    timeout_error: Any = (),
) -> HttpLlmTransport:
    """페이크 전송을 문 트랜스포트.

    `timeout_error`는 실 클라이언트를 만들 때 httpx 계열로 해소되는 자리다 — 페이크를 주입하는
    경로는 그 해소를 지나지 않으므로(아무것도 잡지 않는 기본값) 재시도를 보려면 여기서 준다.
    """
    return HttpLlmTransport(
        endpoint=GeminiEndpoint(api_key="key-1"),
        config=config or _config(),
        budget=LlmCallBudget(budget=(config or _config()).call_budget),
        sleeper=lambda _seconds: None,
        observer=observer,
        _timeout_error=timeout_error,
        _client=http,
    )


def test_generate_call_uses_the_probed_path_and_header() -> None:
    """403으로 막힌 generativelanguage 경로가 아니라 aiplatform publishers 경로다."""
    http = _FakeHttp(responses=[_text_response("결과")])
    GeminiClient(_transport(http)).complete(model="gemini-3.5-flash", system="s", user="u")

    request = http.requests[0]
    assert request["url"] == (
        "https://aiplatform.googleapis.com/v1"
        "/publishers/google/models/gemini-3.5-flash:generateContent"
    )
    assert request["headers"]["x-goog-api-key"] == "key-1"


def test_generate_body_always_carries_a_content_role() -> None:
    """`contents[].role` 누락은 400이다(프로브 실증) — 형태를 코드에서 고정한다."""
    http = _FakeHttp(responses=[_text_response("결과")])
    GeminiClient(_transport(http)).complete(model="m", system="s", user="u")

    body = http.requests[0]["body"]
    assert body["contents"][0]["role"] == "user"
    assert body["systemInstruction"]["parts"][0]["text"] == "s"


def test_structured_call_forces_a_response_schema() -> None:
    http = _FakeHttp(responses=[_text_response('{"a": 1}')])
    schema = {"type": "object", "properties": {"a": {"type": "integer"}}}
    out = GeminiClient(_transport(http)).complete_structured(
        model="m", system="s", user="u", schema=schema
    )

    generation = http.requests[0]["body"]["generationConfig"]
    assert generation["responseMimeType"] == "application/json"
    assert generation["responseSchema"] == schema
    assert out == '{"a": 1}'


def test_a_json_escaped_nul_in_a_structured_answer_is_dropped_before_parsing() -> None:
    """모델이 「Zoë」의 ë 자리에 `\\u0000`을 냈다 — 파싱 뒤 NUL로 살아나 요약 교체 전체가 롤백됐다(실측)."""
    import json

    http = _FakeHttp(responses=[_text_response('{"text": "Hange Zo\\u0000 appoints Armin"}')])
    out = GeminiClient(_transport(http)).complete_structured(
        model="m", system="s", user="u", schema={"type": "object"}
    )

    assert json.loads(out)["text"] == "Hange Zo appoints Armin"


def test_response_schema_drops_keywords_the_provider_rejects() -> None:
    """controlled generation은 OpenAPI 부분집합만 받는다 — 남기면 400으로 전 추출이 죽는다."""
    cleaned = _to_response_schema(
        {
            "$schema": "https://json-schema.org/draft/2020-12/schema",
            "type": "object",
            "additionalProperties": False,
            "properties": {"a": {"type": "string", "additionalProperties": False}},
        }
    )
    assert cleaned == {"type": "object", "properties": {"a": {"type": "string"}}}


def test_enum_only_nodes_gain_a_type(_probe_note="2026-07-29 실측 400") -> None:
    """Gemini는 `type` 없는 노드를 거부한다 — JSON Schema의 enum-only 표현이 그대로 가면 400이다."""
    cleaned = _to_response_schema(
        {
            "type": "object",
            "properties": {
                "kind": {"enum": ["new", "update"]},
                "level": {"enum": [1, 2]},
                "flag": {"enum": [True, False]},
            },
        }
    )
    assert cleaned["properties"]["kind"] == {"enum": ["new", "update"], "type": "string"}
    assert cleaned["properties"]["level"]["type"] == "integer"
    assert cleaned["properties"]["flag"]["type"] == "boolean"


def test_free_form_object_is_left_unconstrained() -> None:
    """properties 없는 object는 provider가 구조를 못 만들어 거부한다 — 강제 대상에서 뺀다."""
    cleaned = _to_response_schema(
        {"type": "object", "properties": {"payload": {"type": "object"}}}
    )
    assert cleaned["properties"]["payload"] == {}


def test_extraction_schema_survives_the_provider_narrowing() -> None:
    """실제 추출 스키마가 좁히기를 통과한다 — 이 경로가 막히면 추출 전량이 400으로 죽는다."""
    from pipeline.extract.schema import delta_output_schema
    from pipeline.extract.vocab import Block

    cleaned = _to_response_schema(delta_output_schema(Block.CHARACTER_GRAPH))
    deltas = cleaned["properties"]["deltas"]["items"]
    assert deltas["properties"]["kind"]["type"] == "string"
    assert "additionalProperties" not in cleaned


def test_block_payload_slot_keeps_its_shape_through_the_narrowing() -> None:
    """블록 payload가 좁히기에서 **형태 없는 자유 object로 빠지지 않는다**(강제 소멸 회귀).

    properties 없는 object는 강제 대상에서 제외되는데, payload가 그 자리였을 때 모델 자유 어휘가
    그대로 나와 뷰 전량이 계약 불통과로 격리됐다. 유도 스키마는 properties를 가지므로 좁히기를
    지나도 필드 강제가 남아야 한다.
    """
    from pipeline.extract.schema import delta_output_schema
    from pipeline.extract.vocab import Block

    for block in (Block.CHARACTER_GRAPH, Block.MUSIC_RELEASES, Block.DEDUCTION_BOARD):
        cleaned = _to_response_schema(delta_output_schema(block))
        payload = cleaned["properties"]["deltas"]["items"]["properties"]["payload"]
        assert payload != {}, f"{block.value} payload 강제 소멸"
        assert payload["type"] == "object"
        assert payload["properties"], f"{block.value} payload properties 소멸"
        assert payload["required"]
        # 방언이 받지 못하는 키워드는 남지 않는다(400 2종 실측 대응).
        assert "additionalProperties" not in payload
        assert "$defs" not in payload


def test_empty_candidate_is_promoted_to_failure() -> None:
    """빈 산출을 성공으로 넘기면 상류가 그것을 정상 결과로 캐시·게시한다."""
    http = _FakeHttp(responses=[_Response(200, {"candidates": []})])
    with pytest.raises(LlmCallFailed):
        GeminiClient(_transport(http)).complete(model="m", system="s", user="u")


def test_rate_limited_call_is_retried_with_backoff() -> None:
    http = _FakeHttp(responses=[_Response(429, {}), _text_response("결과")])
    out = GeminiClient(_transport(http)).complete(model="m", system="s", user="u")
    assert out == "결과"
    assert len(http.requests) == 2


def test_non_retryable_status_fails_immediately() -> None:
    """4xx는 재시도해도 같은 결과 + 과금이다 — 즉시 끊는다."""
    http = _FakeHttp(responses=[_Response(400, {})])
    with pytest.raises(LlmCallFailed):
        GeminiClient(_transport(http)).complete(model="m", system="s", user="u")
    assert len(http.requests) == 1


def test_every_attempt_spends_the_call_budget() -> None:
    """재시도도 청구 대상이다 — '성공만 센다'로 두면 재시도 폭주가 상한을 우회한다."""
    http = _FakeHttp(responses=[_Response(429, {}), _text_response("결과")])
    transport = _transport(http)
    GeminiClient(transport).complete(model="m", system="s", user="u")
    assert transport.budget.spent == 2


def test_budget_exhaustion_fails_loudly_instead_of_silently_stopping() -> None:
    """조용한 과금 금지의 반대편 — 상한 초과는 잡을 죽인다(재제출 멱등 재개가 이어받는다)."""
    http = _FakeHttp(responses=[_text_response("결과")])
    transport = _transport(http, config=_config(call_budget=1))
    client = GeminiClient(transport)
    client.complete(model="m", system="s", user="u")
    with pytest.raises(LlmCallBudgetExceeded):
        client.complete(model="m", system="s", user="u")


def test_concurrent_spend_never_exceeds_the_budget() -> None:
    """여러 스레드가 동시에 태워도 통과 수는 정확히 상한이다(검사·증가가 한 원자 구간).

    러너가 유닛을 병렬 디스패치하면 이 카운터를 여러 워커가 함께 만진다 — 검사와 증가가 갈리면
    상한 근처에서 전부 통과해 관측 없는 과금이 나간다.
    """
    import threading

    budget = LlmCallBudget(budget=50)
    start = threading.Barrier(8)
    granted: list[int] = []
    lock = threading.Lock()

    def _burn() -> None:
        start.wait()
        taken = 0
        for _ in range(20):
            try:
                budget.spend()
            except LlmCallBudgetExceeded:
                break
            taken += 1
        with lock:
            granted.append(taken)

    threads = [threading.Thread(target=_burn) for _ in range(8)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()

    assert sum(granted) == 50
    assert budget.spent == 50


def test_observation_record_carries_no_prompt_text() -> None:
    """미등재 purpose(빈 값 포함)는 마스킹이다(fail-closed) — 해시·길이만 나간다."""
    http = _FakeHttp(responses=[_text_response("응답")])
    observer = CollectingLlmObserver()
    GeminiClient(_transport(http), observer=observer, role_by_model={"m": "generation"}).complete(
        model="m", system="비밀 시스템", user="자막 원문 라인"
    )

    call = observer.calls[0]
    assert call.role == "generation"
    assert call.prompt_tokens == 11
    assert call.completion_tokens == 7
    serialized = repr(call)
    assert "자막 원문 라인" not in serialized
    assert "비밀 시스템" not in serialized
    assert "응답" not in serialized


def test_subtitle_purpose_record_never_carries_bodies() -> None:
    """자막 원문 계열 콜(derive)은 본문이 레코드 생산 시점부터 비어 있다(C-2의 관측 저장 금지).

    채점(subtitle:score)은 이 계열이 아니다 — 프롬프트가 파생·저장물 조립이라 전문 반출로 옮겼고,
    마스킹 잠금은 원문이 실제로 실리는 derive에 건다."""
    http = _FakeHttp(responses=[_text_response("파생 사실")])
    observer = CollectingLlmObserver()
    GeminiClient(_transport(http), observer=observer).complete(
        model="m", system="파생 지시", user="자막 원문 라인", purpose="subtitle:derive"
    )

    call = observer.calls[0]
    assert call.purpose == "subtitle:derive"
    assert call.system_body == "" and call.user_body == "" and call.response_body == ""
    assert call.prompt_chars == len("파생 지시") + len("자막 원문 라인")  # 해시·길이 축은 유지


def test_full_export_purpose_record_carries_bodies() -> None:
    """전문 반출 계열(extract: 등)은 프롬프트·응답 본문이 레코드에 실린다(차등 반출)."""
    http = _FakeHttp(responses=[_text_response('{"reasoning": "…"}')])
    observer = CollectingLlmObserver()
    GeminiClient(_transport(http), observer=observer).complete(
        model="m", system="추출 지시", user="위키 산문", purpose="extract:episode-summary"
    )

    call = observer.calls[0]
    assert call.system_body == "추출 지시"
    assert call.user_body == "위키 산문"
    assert call.response_body == '{"reasoning": "…"}'
    assert call.response_chars == len(call.response_body)


def test_marked_block_goes_out_verbatim_but_never_lands_in_the_observation() -> None:
    """마스킹은 관측 사본에만 작용한다 — 모델에 나가는 프롬프트는 표시와 무관하게 원문 그대로다.

    품질 축(모델이 보는 것)과 관측 축(우리가 저장하는 것)이 갈리는 지점이라, 둘을 한 호출에서
    같이 본다. 발신이 바뀌면 그건 마스킹이 아니라 프롬프트 변경이다.
    """
    subtitle = "1: 그 이름을 말하지 마\n2: 이미 늦었어"
    http = _FakeHttp(responses=[_text_response('{"citations": []}')])
    observer = CollectingLlmObserver()
    user = f"[coverage-gap]\n결손\n\n[자막 — 줄 번호]\n{subtitle}"
    with observed_redactions(ObservedRedaction(text=subtitle, label="자막", lines=2)):
        GeminiClient(_transport(http), observer=observer).complete_structured(
            model="m", system="보강 지시", user=user, schema={"type": "object"}, purpose="enrich:structure"
        )

    sent = http.requests[0]["body"]["contents"][0]["parts"][0]["text"]
    assert sent == user  # 발신 불변
    call = observer.calls[0]
    assert "그 이름을 말하지 마" not in call.user_body
    assert "자막 2줄 마스킹" in call.user_body
    assert call.redacted_blocks == 1


def test_masking_does_not_move_the_prompt_digest() -> None:
    """같은 호출은 표시 유무와 무관하게 같은 프롬프트 해시를 남긴다(재현·중복 판별 축 불변)."""
    subtitle = "1: 그 이름을 말하지 마"
    user = f"[자막]\n{subtitle}"
    observer = CollectingLlmObserver()
    for redact in (True, False):
        http = _FakeHttp(responses=[_text_response("{}")])
        client = GeminiClient(_transport(http), observer=observer)
        if redact:
            with observed_redactions(ObservedRedaction(text=subtitle, label="자막", lines=1)):
                client.complete(model="m", system="s", user=user, purpose="enrich:structure")
        else:
            client.complete(model="m", system="s", user=user, purpose="enrich:structure")

    masked, plain = observer.calls
    assert masked.prompt_digest == plain.prompt_digest
    assert masked.prompt_chars == plain.prompt_chars


def test_generation_records_the_thinking_tokens_it_was_billed_for() -> None:
    """추론 모델의 사고 토큰은 응답 본문에 안 보이지만 청구된다 — 별 축으로 기록한다."""
    http = _FakeHttp(
        responses=[
            _Response(
                200,
                {
                    "candidates": [{"content": {"parts": [{"text": "결과"}]}}],
                    "usageMetadata": {
                        "promptTokenCount": 100,
                        "candidatesTokenCount": 20,
                        "thoughtsTokenCount": 450,
                        "totalTokenCount": 570,
                    },
                },
            )
        ]
    )
    observer = CollectingLlmObserver()
    GeminiClient(_transport(http), observer=observer).complete(model="m", system="s", user="u")

    call = observer.calls[0]
    assert call.completion_tokens == 20
    assert call.thinking_tokens == 450
    assert call.total_tokens == 570


def test_usage_without_a_thinking_field_records_none_not_zero() -> None:
    """사고 토큰 없는 모델을 0으로 적으면 '쟀는데 0'과 '축 없음'이 구별되지 않는다."""
    http = _FakeHttp(responses=[_text_response("결과")])
    observer = CollectingLlmObserver()
    GeminiClient(_transport(http), observer=observer).complete(model="m", system="s", user="u")
    assert observer.calls[0].thinking_tokens is None


def test_failed_call_is_still_observed() -> None:
    """실패도 레코드로 남는다 — 예외 종류만(메시지에 본문이 되돌아 실려 오는 경우가 있다)."""
    http = _FakeHttp(responses=[_Response(500, {})])
    observer = CollectingLlmObserver()
    with pytest.raises(LlmCallFailed):
        GeminiClient(_transport(http), observer=observer).complete(model="m", system="s", user="u")
    assert observer.calls[0].ok is False
    assert observer.calls[0].error == "LlmCallFailed"


# ── 시도 실패 관측(청구 가능 구간의 무기록 금지) ─────────────────────
def test_a_retried_attempt_leaves_an_observation_even_when_the_call_succeeds() -> None:
    """재시도로 살아난 호출의 첫 시도도 청구된다 — 콜 레코드 하나로는 그 지출이 안 보인다."""
    http = _FakeHttp(responses=[_Response(429, {}), _text_response("결과")])
    observer = CollectingLlmObserver()
    GeminiClient(_transport(http, observer=observer), observer=observer).complete(
        model="m", system="s", user="u"
    )

    assert observer.total_calls() == 1
    assert observer.failed_attempts() == 1
    attempt = observer.attempt_failures[0]
    assert (attempt.status, attempt.attempt, attempt.retrying) == (429, 1, True)
    assert attempt.method == "generateContent"


def test_retry_exhaustion_records_every_attempt_and_marks_the_last_as_terminal() -> None:
    """429 소진 = 상한만큼 태우고 죽은 호출 — 몇 번 태웠는지가 관측에 남는다."""
    http = _FakeHttp(responses=[_Response(429, {})])
    observer = CollectingLlmObserver()
    with pytest.raises(LlmCallFailed):
        GeminiClient(_transport(http, config=_config(max_retries=2), observer=observer)).complete(
            model="m", system="s", user="u"
        )

    assert [a.attempt for a in observer.attempt_failures] == [1, 2, 3]
    assert [a.retrying for a in observer.attempt_failures] == [True, True, False]


def test_a_read_timeout_is_recorded_before_it_propagates() -> None:
    """응답을 못 받아도 서버는 완료했을 수 있다 — 이 구간이 무기록이면 청구서와 관측이 갈린다."""
    http = _FakeHttp(raises=_ReadTimeout("read timeout"))
    observer = CollectingLlmObserver()
    with pytest.raises(_ReadTimeout):
        GeminiClient(
            _transport(
                http,
                config=_config(max_retries=0),
                observer=observer,
                timeout_error=_ReadTimeout,
            )
        ).complete(model="m", system="s", user="u")

    attempt = observer.attempt_failures[0]
    assert attempt.status == 0  # 응답 없음
    assert attempt.error == "_ReadTimeout"
    assert attempt.retrying is False


# ── 전송 타임아웃 재시도(과부하는 status로도 오고 지연으로도 온다) ─────────
def test_a_read_timeout_is_retried_with_the_same_eligibility_as_a_status() -> None:
    """「느린 한 번」이 「죽은 호출」이 되면 안 된다 — 잔여 횟수가 있으면 다시 쏜다."""
    http = _FakeHttp(raises=_ReadTimeout("read timeout"), raises_first=1, responses=[_text_response("결과")])
    observer = CollectingLlmObserver()
    out = GeminiClient(
        _transport(http, observer=observer, timeout_error=_ReadTimeout), observer=observer
    ).complete(model="m", system="s", user="u")

    assert out == "결과"
    assert len(http.requests) == 2
    assert observer.attempt_failures[0].retrying is True


def test_a_timeout_that_exhausts_the_retries_still_propagates() -> None:
    """소진 없이 삼키면 빈 축이 성공으로 보고된다 — 다 태우고도 못 받으면 승격한다."""
    http = _FakeHttp(raises=_ReadTimeout("read timeout"))
    observer = CollectingLlmObserver()
    transport = _transport(
        http, config=_config(max_retries=2), observer=observer, timeout_error=_ReadTimeout
    )
    with pytest.raises(_ReadTimeout):
        GeminiClient(transport, observer=observer).complete(model="m", system="s", user="u")

    assert [a.retrying for a in observer.attempt_failures] == [True, True, False]
    assert transport.budget.spent == 3  # 재시도도 청구 대상이다


def test_a_timeout_that_exhausts_the_retries_records_every_attempt_it_burned() -> None:
    """타임아웃을 다 태운 실패의 콜 기록은 실제 시도 수다.

    종전에는 원래 예외가 시도 수 없이 올라와 1로 찍혔다.

    주술회전 29화 추출은 75초 타임아웃을 6번(636초) 태우고 죽었는데 관측에는 시도 1회로 남았다.
    """
    http = _FakeHttp(raises=_ReadTimeout("read timeout"))
    observer = CollectingLlmObserver()
    transport = _transport(
        http, config=_config(max_retries=2), observer=observer, timeout_error=_ReadTimeout
    )
    with pytest.raises(_ReadTimeout) as raised:
        GeminiClient(transport, observer=observer).complete(model="m", system="s", user="u")

    assert raised.value.attempts == 3
    assert observer.calls[0].attempts == 3


def test_a_transport_error_that_is_not_a_timeout_is_not_retried() -> None:
    """다시 쏴서 나아지는 실패가 아니면 즉시 끊는다(재시도해도 같은 결과 + 과금)."""

    class _ConnectionRefused(Exception):
        pass

    http = _FakeHttp(raises=_ConnectionRefused("refused"))
    with pytest.raises(_ConnectionRefused):
        GeminiClient(_transport(http, timeout_error=_ReadTimeout)).complete(
            model="m", system="s", user="u"
        )

    assert len(http.requests) == 1


def test_a_server_error_is_retried_then_recorded_as_terminal() -> None:
    """500(provider 내부 오류)은 재시도 대상이다 — 상한 소진 뒤에야 종결 시도로 남는다.

    실측(진격거 38~94): Vertex INTERNAL 500이 즉시 실패로 접혀 그 뷰가 번역 실패 격리로 남았다.
    """
    http = _FakeHttp(responses=[_Response(500, {})])
    observer = CollectingLlmObserver()
    cfg = _config()
    with pytest.raises(LlmCallFailed):
        GeminiClient(_transport(http, observer=observer), observer=observer).complete(
            model="m", system="s", user="u"
        )

    assert len(http.requests) == cfg.max_retries + 1
    assert observer.attempt_failures[0].error == "http_500"
    assert observer.attempt_failures[0].retrying is True
    assert observer.attempt_failures[-1].retrying is False
    assert observer.calls[0].ok is False  # 콜 축은 종전대로 실패 레코드를 남긴다


def test_a_400_is_not_retried() -> None:
    """클라이언트 오류(400)는 재시도하지 않는다 — 같은 요청을 다시 보내도 같은 답이다."""
    http = _FakeHttp(responses=[_Response(400, {})])
    with pytest.raises(LlmCallFailed):
        GeminiClient(_transport(http)).complete(model="m", system="s", user="u")
    assert len(http.requests) == 1


# ── provider가 적어 보낸 실패 이유(400이 왜 400인지) ────────────────
def _error_response(status: int, message: str, code: str = "INVALID_ARGUMENT") -> _Response:
    return _Response(status, {"error": {"code": status, "message": message, "status": code}})


def test_a_failed_call_records_the_reason_the_provider_gave() -> None:
    """상태 코드만 남기면 원인을 손으로 다시 재현해야 안다 — 응답에 적혀 온 문장을 싣는다."""
    http = _FakeHttp(responses=[_error_response(400, "thinking_level is not supported by this model")])
    observer = CollectingLlmObserver()
    with pytest.raises(LlmCallFailed):
        GeminiClient(_transport(http, observer=observer), observer=observer).complete(
            model="m", system="s", user="u", purpose="harness:score"
        )

    call = observer.calls[0]
    assert (call.ok, call.http_status, call.provider_code) == (False, 400, "INVALID_ARGUMENT")
    assert call.provider_message == "thinking_level is not supported by this model"
    assert observer.attempt_failures[0].provider_message == call.provider_message


def test_an_empty_candidate_is_distinguishable_from_a_rejected_request() -> None:
    """둘 다 실패지만 고칠 자리가 다르다 — 응답이 온 200인지 거부된 4xx인지가 기록에서 갈린다."""
    http = _FakeHttp(responses=[_Response(200, {"candidates": []})])
    observer = CollectingLlmObserver()
    with pytest.raises(LlmCallFailed):
        GeminiClient(_transport(http), observer=observer).complete(
            model="m", system="s", user="u", purpose="harness:score"
        )

    assert (observer.calls[0].ok, observer.calls[0].http_status) == (False, 200)


@pytest.mark.parametrize(
    ("body", "expected"),
    [
        ({"promptFeedback": {"blockReason": "PROHIBITED_CONTENT"}}, "PROHIBITED_CONTENT"),
        ({"candidates": [{"finishReason": "SAFETY", "content": {}}]}, "SAFETY"),
        (
            {
                "promptFeedback": {"blockReason": "SAFETY"},
                "candidates": [{"finishReason": "OTHER"}],
            },
            "SAFETY",
        ),
        ({"candidates": []}, ""),
        ({"promptFeedback": {"blockReason": "blocked because the prompt said ..."}}, ""),
    ],
    ids=["prompt_block", "finish_reason", "prompt_block_wins", "no_reason", "free_text_dropped"],
)
def test_an_empty_candidate_records_the_block_reason_the_provider_gave(body, expected) -> None:
    """빈 응답의 차단·종료 사유가 관측과 예외에 남는다 — 안전 설정으로 풀릴 차단인지 가르는 재료다.

    체인소 맨 8화 전투 기록은 200 응답에 빈 후보가 1초 안에 두 번 왔고, 사유가 어디에도 남지 않아
    처방을 고를 수 없었다. 사유는 닫힌 어휘(대문자 enum 이름) 꼴만 싣고 자유 문면은 버린다.
    """
    http = _FakeHttp(responses=[_Response(200, body)])
    observer = CollectingLlmObserver()
    with pytest.raises(LlmCallFailed) as raised:
        GeminiClient(_transport(http), observer=observer).complete(
            model="m", system="s", user="u", purpose="extract:battle-record"
        )

    assert raised.value.reason == "empty_candidate"
    assert raised.value.provider_code == expected
    assert (observer.calls[0].ok, observer.calls[0].provider_code) == (False, expected)


def test_a_masked_purpose_keeps_the_provider_code_but_not_its_free_text() -> None:
    """설명은 자유 문면이라 요청 일부가 되돌아 실려 올 수 있다 — 본문과 같은 반출 정책을 받는다."""
    http = _FakeHttp(responses=[_error_response(400, "invalid content at line 3: 자막 원문 라인")])
    observer = CollectingLlmObserver()
    with pytest.raises(LlmCallFailed):
        GeminiClient(_transport(http, observer=observer), observer=observer).complete(
            model="m", system="s", user="자막 원문 라인", purpose="subtitle:derive"
        )

    assert observer.calls[0].provider_code == "INVALID_ARGUMENT"  # 닫힌 어휘는 계열과 무관
    assert observer.calls[0].provider_message == ""
    assert "자막 원문 라인" not in repr(observer.attempt_failures)


def test_a_marked_block_echoed_back_by_the_provider_is_masked_in_the_reason() -> None:
    """반출 허용 콜에도 표시된 원문 구간이 섞인다 — 설명도 사본에서 가려진다."""
    block = "01:12 루피가 웃는다\n01:15 조로가 돌아본다"
    http = _FakeHttp(responses=[_error_response(400, f"rejected near: {block}")])
    observer = CollectingLlmObserver()
    with (
        observed_redactions(ObservedRedaction(text=block, lines=2)),
        pytest.raises(LlmCallFailed),
    ):
        GeminiClient(_transport(http, observer=observer), observer=observer).complete(
            model="m", system="s", user=f"보강하라\n{block}", purpose="enrich:structure"
        )

    assert block not in observer.calls[0].provider_message
    assert "마스킹" in observer.calls[0].provider_message


def test_an_unreadable_error_body_leaves_the_failure_path_intact() -> None:
    """오류 응답이 늘 JSON은 아니다(게이트웨이 HTML·빈 본문) — 진단을 건지려다 실패가 바뀌면 안 된다."""

    @dataclass
    class _BrokenBody:
        status_code: int = 502

        def json(self) -> dict[str, Any]:
            raise ValueError("Expecting value: line 1 column 1 (char 0)")

    observer = CollectingLlmObserver()
    with pytest.raises(LlmCallFailed):
        GeminiClient(
            _transport(_FakeHttp(responses=[_BrokenBody()]), observer=observer), observer=observer
        ).complete(model="m", system="s", user="u", purpose="harness:score")

    assert (observer.calls[0].http_status, observer.calls[0].provider_code) == (502, "")


def test_the_failure_message_carries_the_code_but_never_the_provider_text() -> None:
    """예외 메시지는 로그로 샌다 — 닫힌 어휘까지만 싣고 자유 문면은 속성으로만 들고 있는다."""
    http = _FakeHttp(responses=[_error_response(400, "payload echoed: 자막 원문 라인")])
    with pytest.raises(LlmCallFailed) as caught:
        GeminiClient(_transport(http)).complete(model="m", system="s", user="자막 원문 라인")

    assert "INVALID_ARGUMENT" in str(caught.value)
    assert "자막 원문 라인" not in str(caught.value)
    assert caught.value.provider_message == "payload echoed: 자막 원문 라인"


def test_a_failed_call_records_how_many_attempts_it_actually_burned() -> None:
    """재시도도 청구된다 — 세 번 태우고 죽은 호출이 콜 축에 1로 남으면 지출이 안 보인다."""
    http = _FakeHttp(responses=[_Response(429, {})])
    observer = CollectingLlmObserver()
    with pytest.raises(LlmCallFailed):
        GeminiClient(
            _transport(http, config=_config(max_retries=2), observer=observer), observer=observer
        ).complete(model="m", system="s", user="u")

    assert observer.calls[0].attempts == 3
    assert observer.failed_attempts() == 3


def test_an_attempt_failure_carries_no_prompt_or_response_text() -> None:
    """시도 레코드는 진단 축이다 — 예외 종류명만(메시지에 본문이 되돌아 실려 온다)."""
    http = _FakeHttp(responses=[_Response(503, {})])
    observer = CollectingLlmObserver()
    with pytest.raises(LlmCallFailed):
        GeminiClient(_transport(http, config=_config(max_retries=0), observer=observer)).complete(
            model="m", system="비밀 시스템", user="자막 원문 라인"
        )

    serialized = repr(observer.attempt_failures)
    assert "자막 원문 라인" not in serialized
    assert "비밀 시스템" not in serialized


# ── 임베딩 ───────────────────────────────────────────────────────────
def _embed_response(dimension: int, count: int, *, token_count: int | None = None) -> _Response:
    embeddings: dict[str, Any] = {"values": [0.1] * dimension}
    if token_count is not None:
        embeddings["statistics"] = {"truncated": False, "token_count": token_count}
    return _Response(
        200,
        {"predictions": [{"embeddings": dict(embeddings)} for _ in range(count)]},
    )


def test_embedding_uses_the_predict_method_with_instances() -> None:
    http = _FakeHttp(responses=[_embed_response(4, 2)])
    vectors = GeminiEmbeddingClient(_transport(http)).embed(
        ["a", "b"], model="gemini-embedding-001", dimension=4
    )

    assert http.requests[0]["url"].endswith("gemini-embedding-001:predict")
    assert http.requests[0]["body"]["instances"] == [{"content": "a"}, {"content": "b"}]
    assert http.requests[0]["body"]["parameters"]["outputDimensionality"] == 4
    assert len(vectors) == 2


def test_embedding_dimension_mismatch_fails_instead_of_silently_shifting() -> None:
    """차원이 어긋난 벡터가 코퍼스에 들어가면 검색이 조용히 망가진다."""
    http = _FakeHttp(responses=[_embed_response(2, 1)])
    with pytest.raises(LlmCallFailed):
        GeminiEmbeddingClient(_transport(http)).embed(["a"], model="m", dimension=4)


def test_embedding_batches_are_counted_as_one_call_each() -> None:
    """배치 1건 = 콜 1회 — 예산 산정의 단위를 고정한다."""
    http = _FakeHttp(responses=[_embed_response(4, 2)])
    transport = _transport(http)
    GeminiEmbeddingClient(transport, batch_size=2).embed(
        ["a", "b", "c", "d"], model="m", dimension=4
    )
    assert transport.budget.spent == 2


def test_embedding_call_records_the_tokens_it_was_billed_for() -> None:
    """임베딩은 응답 항목마다 통계를 달고 온다 — 안 실으면 집계에서 0토큰·0원으로 잡힌다."""
    http = _FakeHttp(responses=[_embed_response(4, 2, token_count=9)])
    observer = CollectingLlmObserver()
    GeminiEmbeddingClient(_transport(http), observer=observer).embed(
        ["a", "b"], model="gemini-embedding-001", dimension=4
    )

    call = observer.calls[0]
    assert call.role == "embedding"
    assert call.prompt_tokens == 18  # 항목 2건 × 9
    assert call.total_tokens == 18
    assert observer.tokens_by_model()["gemini-embedding-001"] == (18, 0)


def test_embedding_record_carries_no_corpus_text() -> None:
    """임베딩 입력은 코퍼스 전량이다 — 미등재 purpose라 본문이 애초에 안 실린다(fail-closed)."""
    http = _FakeHttp(responses=[_embed_response(4, 1, token_count=3)])
    observer = CollectingLlmObserver()
    GeminiEmbeddingClient(_transport(http), observer=observer).embed(
        ["코퍼스 문장"], model="m", dimension=4
    )

    call = observer.calls[0]
    assert call.user_body == "" and call.system_body == ""
    assert "코퍼스 문장" not in repr(call)
    assert call.prompt_chars == len("코퍼스 문장")  # 규모 축은 유지


def test_embedding_response_without_statistics_records_no_fabricated_zero() -> None:
    """계량이 없는 응답에 0을 적으면 '쟀는데 0'과 '못 쟀다'가 구별되지 않는다."""
    http = _FakeHttp(responses=[_embed_response(4, 1)])
    observer = CollectingLlmObserver()
    GeminiEmbeddingClient(_transport(http), observer=observer).embed(["a"], model="m", dimension=4)
    assert observer.calls[0].prompt_tokens is None


def test_embedding_failure_is_observed_with_the_usage_it_did_receive() -> None:
    """차원 위반은 실패지만 그 콜은 이미 청구됐다 — 받은 계량은 실어 남긴다."""
    http = _FakeHttp(responses=[_embed_response(2, 1, token_count=5)])
    observer = CollectingLlmObserver()
    with pytest.raises(LlmCallFailed):
        GeminiEmbeddingClient(_transport(http), observer=observer).embed(
            ["a"], model="m", dimension=4
        )

    call = observer.calls[0]
    assert call.ok is False and call.error == "dimension"
    assert call.prompt_tokens == 5


def test_thinking_budget_is_sent_per_purpose() -> None:
    """사고 예산은 **용도별**로 요청에 실린다 — 같은 모델이 채점도 하고 번역도 한다.

    이 축이 없던 동안 전 호출이 provider 기본 예산을 공유했고, 실측에서 사고 토큰이 청구 산출의
    86%를 먹었다. 사고는 응답 본문에 안 보이면서 산출 단가로 청구되므로 상한을 명시해야 한다.
    """
    config = _config(thinking_default=1024, thinking_budgets={"materialize:localize": 0})
    http = _FakeHttp(responses=[_text_response("번역")])
    client = GeminiClient(
        _transport(http, config=config), thinking_for=config.thinking_for
    )

    client.complete_structured(
        model="m", system="s", user="u", schema={"type": "string"}, purpose="materialize:localize"
    )
    client.complete_structured(
        model="m", system="s", user="u", schema={"type": "string"}, purpose="harness:judge"
    )

    sent = [r["body"]["generationConfig"]["thinkingConfig"]["thinkingBudget"] for r in http.requests]
    assert sent == [0, 1024]


def test_a_grade_goes_out_as_a_level_not_a_budget() -> None:
    """등급과 토큰 상한은 **다른 파라미터**다 — 한 키로 접으면 한쪽 모델에서 값이 조용히 무시된다.

    경량 티어는 토큰 상한(0 = 완전히 끔)을 받고 상위 추론 티어는 등급을 받는다. 상위 티어에
    상한을 보내면 예산을 정했는데 사고가 그대로 도는 상태가 되고, 그건 지표에서만 드러난다.
    """
    config = _config(thinking_default=0, thinking_budgets={"harness:judge": "low"})
    http = _FakeHttp(responses=[_text_response("판정")])
    client = GeminiClient(
        _transport(http, config=config), thinking_for=config.thinking_for
    )

    client.complete_structured(
        model="pro", system="s", user="u", schema={"type": "string"}, purpose="harness:judge"
    )

    assert http.requests[0]["body"]["generationConfig"]["thinkingConfig"] == {"thinkingLevel": "low"}


def test_no_thinking_budget_is_sent_when_the_job_did_not_configure_one() -> None:
    """미주입이면 예산을 안 싣는다 — provider 기본값으로 도는 종전 거동(테스트·단발 경로 보존)."""
    http = _FakeHttp(responses=[_text_response("응답")])

    GeminiClient(_transport(http)).complete_structured(
        model="m", system="s", user="u", schema={"type": "string"}
    )

    assert "thinkingConfig" not in http.requests[0]["body"]["generationConfig"]


def test_the_transport_paces_calls_when_an_interval_is_configured() -> None:
    """외부 소스에는 속도 제한기가 있는데 LLM 전송에는 없었다 — 워커 넷이 제한 없이 쏜다.

    실측: 수리 라운드가 실제로 돌기 시작하자 동시 호출이 늘어 429가 46 → 78건으로 배가했고,
    그 압박이 서버 지연으로 돌아와 단일 요청이 상한까지 매달렸다(번역 타임아웃 9건).
    """
    slept: list[float] = []
    # `_pace`가 소비하는 순서: 1콜 now(0.0) → 2콜 now(0.1) → 대기 후 now(0.6).
    clock = iter([0.0, 0.1, 0.6])
    http = _FakeHttp(responses=[_text_response("a"), _text_response("b")])
    transport = HttpLlmTransport(
        endpoint=GeminiEndpoint(api_key="k"),
        config=_config(min_interval_seconds=0.6),
        budget=LlmCallBudget(budget=10),
        sleeper=slept.append,
        monotonic=lambda: next(clock),
        min_interval_seconds=0.6,
        _client=http,
    )

    transport.post("m", "generateContent", {})
    transport.post("m", "generateContent", {})

    assert slept and abs(slept[0] - 0.5) < 1e-6


def test_no_pacing_when_the_interval_is_zero() -> None:
    """간격 0은 무제한이다 — 종전 거동을 그대로 둔다(테스트·단발 경로)."""
    slept: list[float] = []
    http = _FakeHttp(responses=[_text_response("a"), _text_response("b")])
    transport = HttpLlmTransport(
        endpoint=GeminiEndpoint(api_key="k"),
        config=_config(), budget=LlmCallBudget(budget=10),
        sleeper=slept.append, min_interval_seconds=0.0, _client=http,
    )

    transport.post("m", "generateContent", {})
    transport.post("m", "generateContent", {})

    assert slept == []


def test_capacity_rejection_cools_down_every_following_request() -> None:
    """429 뒤의 백오프는 **공유 냉각**이다 — 다른 요청도 그 시각까지 기다린다(워커별 백오프가 아니다).

    실측(진격거 38~94 번역 구간): 워커마다 따로 백오프해 한 워커가 쉬는 동안 나머지가 같은 포화
    구간에 계속 쏴 429가 354건 쌓였다. 500(내부 오류)은 재시도만 하고 냉각은 걸지 않는다.
    """
    sleeps: list[float] = []
    cfg = _config()
    http = _FakeHttp(responses=[_Response(429, {}), _text_response("결과")])
    transport = HttpLlmTransport(
        endpoint=GeminiEndpoint(api_key="k"),
        config=cfg,
        budget=LlmCallBudget(budget=10),
        sleeper=sleeps.append,
        monotonic=lambda: 100.0,
        _client=http,
    )
    client = GeminiClient(transport)
    client.complete(model="m", system="s", user="u")
    client.complete(model="m", system="s", user="u")
    backoff = cfg.retry_base_seconds
    # 재시도 백오프 → 재시도 전 냉각 대기 → 다음 요청의 냉각 대기(시계가 멈춰 있어 세 번 다 기다린다).
    assert [round(s, 6) for s in sleeps] == [backoff, backoff, backoff]

    sleeps.clear()
    http = _FakeHttp(responses=[_Response(500, {}), _text_response("결과")])
    transport = HttpLlmTransport(
        endpoint=GeminiEndpoint(api_key="k"),
        config=cfg,
        budget=LlmCallBudget(budget=10),
        sleeper=sleeps.append,
        monotonic=lambda: 100.0,
        _client=http,
    )
    GeminiClient(transport).complete(model="m", system="s", user="u")
    assert sleeps == [backoff]  # 재시도 백오프뿐 — 냉각 없음.


def test_timeout_follows_the_call_purpose() -> None:
    """응답 대기 상한은 용도별이다 — 표의 가장 긴 접두가 이기고, 없는 용도는 기본값이다."""
    http = _FakeHttp(responses=[_text_response("결과")])
    cfg = _config(
        timeout_by_purpose={"extract": 60.0, "materialize": 40.0, "materialize:localize": 90.0}
    )
    client = GeminiClient(_transport(http, config=cfg))
    for purpose in ("extract:delta", "materialize:localize", "materialize:ability-compress", "summary:roll"):
        client.complete(model="m", system="s", user="u", purpose=purpose)
    assert [r["timeout"] for r in http.requests] == [60.0, 90.0, 40.0, 30.0]


def test_null_characters_are_stripped_at_the_response_boundary() -> None:
    """NUL(U+0000)은 어떤 산출에도 내용이 아니고 PostgreSQL이 싣지 못한다 — 경계에서 뗀다.

    실측(진격거 84화 추론 보드): 산출 속 NUL이 jsonb 적재에서 `UntranslatableCharacter`로 거부돼
    그 단위가 통째로 실패했다.
    """
    http = _FakeHttp(responses=[_text_response("결\x00과")])
    assert GeminiClient(_transport(http)).complete(model="m", system="s", user="u") == "결과"
