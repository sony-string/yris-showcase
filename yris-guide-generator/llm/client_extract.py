"""structured output 추출 클라이언트 경계 — extract 슬라이스 소유(scaffold `llm.client` 확장).

scaffold `llm.client.LlmClient`(무상태 단발 `complete(model, system, user)`)는 산문 호출의 골격이다.
추출은 **provider structured output**(Gemini `responseSchema` — controlled generation)으로 JSON
스키마·enum을 강제해야 하므로, 스키마를 인자로 받는 경계를 이 슬라이스가 정의한다. 계약은
scaffold와 동일한 규율을 상속한다:
  - **무상태 단발**: system+user 1쌍, 대화이력·세션 없음.
  - **모델 주입**(코드 기본값 금지): `model`은 잡 설정 주입값 — 코드 기본값 금지(러너가 config 스냅샷을 노드
    ctx로 전달, 노드가 이 클라이언트에 넘긴다).
  - **관측 마스킹**(NFR-5): 원문(줄거리·자막) 마스킹/해시는 이 경계의 관측 반출 단일 지점에서
    강제한다 — 라인 번호가 영속 앵커. 이 계약을 구현하는 프로덕션 클라이언트는 반출 전에 원문을
    남기지 않는다(테스트는 fake로 실패·에러 경로까지 재현).

⚠️ orchestration/ 은 이 모듈을 import 하지 않는다(러너 코드 경로에 llm 의존 0).
"""

from __future__ import annotations

from typing import TYPE_CHECKING, Protocol, runtime_checkable

if TYPE_CHECKING:
    from collections.abc import Mapping
    from typing import Any


@runtime_checkable
class StructuredExtractionClient(Protocol):
    """무상태 단발 structured-output 호출 경계(구현은 프로덕션 Gemini 클라이언트·테스트는 fake)."""

    def complete_structured(
        self,
        *,
        model: str,
        system: str,
        user: str,
        schema: Mapping[str, Any],
        purpose: str = "",
    ) -> str:
        """system+user 1쌍 무상태 호출 + `schema`로 응답 강제. JSON 문자열 반환.

        `model`은 잡 설정 주입값(코드 기본값 금지). 파싱은 호출자(call.py) 몫 — 이 경계는
        provider 강제까지. 호출 실패(타임아웃·API 에러)는 예외로 승격(빈 문자열 '성공' 금지).
        """
        ...
