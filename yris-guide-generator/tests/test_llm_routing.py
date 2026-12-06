"""모델 → provider 라우팅 — 호출부가 provider를 모르는 채로 남는 경계.

파이프라인 전역은 모델 이름만 넘긴다. 갈림이 여기 한 곳이라 모델 배정을 바꾸는 일이 코드 변경이
되지 않는다. 이 스위트가 고정하는 것: 배정표대로 갈린다 · 인자가 그대로 전달된다 · **모르는 모델은
조용히 어느 한쪽으로 흐르지 않는다**.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import Any

import pytest
from llm.routing import RoutedLlmClient, UnroutedModel


@dataclass
class _Spy:
    name: str
    calls: list[dict[str, Any]] = field(default_factory=list)

    def complete(self, *, model: str, system: str, user: str, purpose: str = "") -> str:
        self.calls.append({"kind": "complete", "model": model, "purpose": purpose, "user": user})
        return f"{self.name}:{model}"

    def complete_structured(
        self, *, model: str, system: str, user: str, schema, purpose: str = ""
    ) -> str:
        self.calls.append({"kind": "structured", "model": model, "schema": schema})
        return f"{self.name}:{model}:structured"


def _router() -> tuple[RoutedLlmClient, _Spy, _Spy]:
    google, openai = _Spy("google"), _Spy("openai")
    return (
        RoutedLlmClient(
            client_by_model={"gemini-3.5-flash": google, "gpt-5.6-terra": openai}
        ),
        google,
        openai,
    )


def test_each_model_reaches_the_provider_it_was_assigned_to() -> None:
    router, google, openai = _router()

    assert router.complete(model="gemini-3.5-flash", system="s", user="u") == "google:gemini-3.5-flash"
    assert router.complete(model="gpt-5.6-terra", system="s", user="u") == "openai:gpt-5.6-terra"
    assert len(google.calls) == 1
    assert len(openai.calls) == 1


def test_the_structured_channel_routes_the_same_way_and_keeps_its_schema() -> None:
    """스키마 좁히기는 provider마다 다르다 — 스키마가 원본 그대로 도착해야 각자 자기 방언으로 좁힌다."""
    router, _google, openai = _router()
    schema = {"type": "object", "properties": {"a": {"type": "string"}}}
    router.complete_structured(model="gpt-5.6-terra", system="s", user="u", schema=schema)

    assert openai.calls[0]["schema"] is schema


def test_the_purpose_axis_survives_the_hop() -> None:
    """용도는 사고 강도·반출 판정의 축이다 — 여기서 떨어지면 두 규율이 같이 무너진다."""
    router, google, _openai = _router()
    router.complete(model="gemini-3.5-flash", system="s", user="u", purpose="extract:timeline")

    assert google.calls[0]["purpose"] == "extract:timeline"


def test_an_unassigned_model_fails_loudly_instead_of_picking_a_default() -> None:
    """기본 provider로 흘리면 방언이 어긋난 요청이 나가고, 실패가 provider 400으로만 보인다."""
    router, _google, _openai = _router()
    with pytest.raises(UnroutedModel, match=re.escape("gpt-5.6-sol")):
        router.complete(model="gpt-5.6-sol", system="s", user="u")


def test_the_error_names_the_models_it_does_know() -> None:
    """설정의 어느 줄이 빠졌는지가 메시지에서 바로 보여야 한다."""
    router, _google, _openai = _router()
    with pytest.raises(UnroutedModel) as caught:
        router.complete_structured(model="o3", system="s", user="u", schema={})

    assert "gemini-3.5-flash" in str(caught.value)
    assert "gpt-5.6-terra" in str(caught.value)


# ── 거절 대체 ─────────────────────────────────────────────────────────
_HAIKU, _SONNET = "claude-haiku-5-5", "claude-sonnet-5"


def _refusal(stop: str = "refusal", category: str | None = "general_harms"):
    from tests.test_anthropic_client import _message

    extra = {"stop_details": {"type": "refusal", "category": category}} if category else {}
    return _message("", stop=stop, **extra)


def _anthropic_router(responses, *, fallback: bool = True):
    """실 Anthropic 클라이언트(페이크 전송) 하나를 두 모델에 묶은 라우터 — 관측·계량이 콜마다 남는다."""
    from llm.observation import CollectingLlmObserver

    from tests.test_anthropic_client import _client, _FakeHttp

    observer = CollectingLlmObserver()
    http = _FakeHttp(responses=list(responses))
    client = _client(http, observer=observer)
    client.role_by_model = {_HAIKU: "generation", _SONNET: "generation_refusal_fallback"}
    router = RoutedLlmClient(
        client_by_model={_HAIKU: client, _SONNET: client},
        refusal_fallback={_HAIKU: _SONNET} if fallback else {},
    )
    return router, http, observer


def test_a_refused_generation_call_is_resent_once_to_the_fallback_model() -> None:
    """만드는 모델이 거절하면 그 콜 하나만 대체 모델로 다시 보낸다 — 두 시도가 각자 모델·역할로 관측된다."""
    from tests.test_anthropic_client import _message

    router, http, observer = _anthropic_router([_refusal(), _message("번역된 문장")])

    out = router.complete(model=_HAIKU, system="s", user="u", purpose="materialize:localize")

    assert out == "번역된 문장"
    assert [r["body"]["model"] for r in http.requests] == [_HAIKU, _SONNET]
    assert [(c.model, c.role, c.ok, c.purpose) for c in observer.calls] == [
        (_HAIKU, "generation", False, "materialize:localize"),
        (_SONNET, "generation_refusal_fallback", True, "materialize:localize"),
    ]
    assert observer.calls[0].provider_code == "general_harms"
    # 계량은 실제로 답한 모델로 잡힌다(대체 콜의 토큰이 만드는 모델 몫으로 섞이지 않는다).
    assert observer.calls[1].total_tokens is not None


def test_a_fallback_that_also_refuses_fails_like_before() -> None:
    from llm.transport import LlmCallFailed

    router, http, _ = _anthropic_router([_refusal(), _refusal()])

    with pytest.raises(LlmCallFailed) as raised:
        router.complete_structured(model=_HAIKU, system="s", user="u", schema={"type": "string"})

    assert raised.value.reason == "refusal" and raised.value.model == _SONNET
    assert len(http.requests) == 2  # 대체는 한 번뿐이다


@pytest.mark.parametrize(
    "stop", ["max_tokens", "model_context_window_exceeded"], ids=["max-tokens", "context"]
)
def test_a_non_refusal_failure_is_not_sent_to_the_fallback(stop) -> None:
    """길이 상한·문맥 초과는 대체 모델이 고칠 일이 아니다 — 종전대로 그 실패가 오른다."""
    from llm.transport import LlmCallFailed

    router, http, _ = _anthropic_router([_refusal(stop=stop, category=None)])

    with pytest.raises(LlmCallFailed) as raised:
        router.complete(model=_HAIKU, system="s", user="u")

    assert raised.value.reason == stop
    assert len(http.requests) == 1


def test_without_a_fallback_assignment_a_refusal_fails_like_before() -> None:
    from llm.transport import LlmCallFailed

    router, http, _ = _anthropic_router([_refusal()], fallback=False)

    with pytest.raises(LlmCallFailed):
        router.complete(model=_HAIKU, system="s", user="u")

    assert len(http.requests) == 1


def test_a_refusal_on_a_model_without_a_fallback_is_not_resent() -> None:
    """대체 배정은 만드는 모델에만 걸린다 — 다른 모델(채점 등)의 거절은 그대로 실패다."""
    from llm.transport import LlmCallFailed

    router, http, _ = _anthropic_router([_refusal()])

    with pytest.raises(LlmCallFailed):
        router.complete(model=_SONNET, system="s", user="u")

    assert len(http.requests) == 1
