"""모델 → provider 클라이언트 라우팅 — 호출부가 provider를 모르게 남기는 자리.

파이프라인 전역의 호출부는 `complete_structured(model=..., ...)`로 **모델 이름만** 넘긴다. 그
경계를 provider별로 갈라 놓으면 노드마다 어느 클라이언트를 주입받을지가 배선 문제로 번지고,
그때부터 모델 배정을 바꾸는 일이 코드 변경이 된다(배정은 잡 설정 소유다).

그래서 갈림은 여기 한 곳이다: 모델 이름으로 클라이언트를 고른다. **이름 규칙(`gpt-*`)으로 추측하지
않는다** — 배정표가 provider를 명시하고(`[profiles.<p>.providers]`) 이 표는 그 결과를 받는다.
추측은 모델을 새로 넣는 날 조용히 틀리고, 틀리는 방향이 「다른 provider의 방언으로 요청」이다.

모르는 모델은 **명시 실패**다. 기본 provider로 흘리면 방언이 어긋난 요청이 나가고, 그 실패는
provider 400으로만 보인다 — 배정표에 빠진 줄 하나가 원인인데 그 사실이 어디에도 안 적힌다.

**거절 대체도 여기 한 곳이다.** 만드는 모델이 안전 분류기 거절(`reason=refusal`)로 답을 내지 않으면 그
콜 하나만 배정된 대체 모델로 한 번 더 보낸다(추출·번역·요약·압축 호출부 전부가 이 경계를 지난다).
거절만 대상이다 — 길이 상한·전송 실패·파싱 실패는 대체 모델이 고칠 일이 아니다. 대체도 거절하면 그 실패를
그대로 올린다. 두 시도는 각자의 클라이언트가 관측·계량한다(대체 콜은 대체 모델 이름·역할로 남는다).
"""

from __future__ import annotations

from collections.abc import Mapping
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any, Protocol, runtime_checkable

from llm.transport import LlmCallFailed

if TYPE_CHECKING:
    from collections.abc import Callable

# 대체를 부르는 실패 사유 — Anthropic 응답의 `stop_reason: refusal`(`llm.anthropic`).
REFUSAL_REASON = "refusal"


class UnroutedModel(RuntimeError):
    """배정표에 없는 모델 — 조용히 기본 provider로 흘리지 않는다."""

    def __init__(self, model: str, known: tuple[str, ...]) -> None:
        super().__init__(
            f"provider 미배정 모델: {model!r} — 잡 설정의 provider 표에 없다(알려진 모델: {list(known)})"
        )
        self.model = model


@runtime_checkable
class ProviderClient(Protocol):
    """provider 클라이언트 경계 — 두 구현이 같은 형태를 갖는다(`GeminiClient`·`OpenAiClient`)."""

    def complete(self, *, model: str, system: str, user: str, purpose: str = "") -> str: ...

    def complete_structured(
        self, *, model: str, system: str, user: str, schema: Mapping[str, Any], purpose: str = ""
    ) -> str: ...


@dataclass(frozen=True)
class RoutedLlmClient:
    """모델별 클라이언트 디스패처(`LlmClient`·`StructuredExtractionClient` 구현).

    상태가 없다 — 라우팅표와 클라이언트 참조뿐이라 워커가 공유해도 안전하다(동시성은 각 전송이
    이미 자기 락으로 다룬다).
    """

    client_by_model: Mapping[str, ProviderClient]
    # 모델 → 거절 시 그 콜을 다시 보낼 모델(잡 설정 `generation_refusal_fallback`). 비면 대체 없음.
    refusal_fallback: Mapping[str, str] = field(default_factory=dict)

    def complete(self, *, model: str, system: str, user: str, purpose: str = "") -> str:
        return self._call(
            model, lambda m: self._for(m).complete(model=m, system=system, user=user, purpose=purpose)
        )

    def complete_structured(
        self, *, model: str, system: str, user: str, schema: Mapping[str, Any], purpose: str = ""
    ) -> str:
        return self._call(
            model,
            lambda m: self._for(m).complete_structured(
                model=m, system=system, user=user, schema=schema, purpose=purpose
            ),
        )

    def _call(self, model: str, send: Callable[[str], str]) -> str:
        try:
            return send(model)
        except LlmCallFailed as exc:
            fallback = self.refusal_fallback.get(model)
            if fallback is None or exc.reason != REFUSAL_REASON:
                raise
        return send(fallback)

    def _for(self, model: str) -> ProviderClient:
        client = self.client_by_model.get(model)
        if client is None:
            raise UnroutedModel(model, tuple(sorted(self.client_by_model)))
        return client
