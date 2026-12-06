"""LLM 클라이언트 경계 — 인터페이스 골격(자리 확보). 구현은 타 슬라이스 소유.

계약의 자리만 표시한다:
  - **무상태 단발**(LLM 호출은 무상태 단발): 모든 호출은 system+user 1쌍, 대화이력·세션 없음.
  - **모델 주입**: 모델은 잡 설정(config)에서 주입 — 코드 기본값 금지.
    러너가 config 스냅샷을 노드 ctx로 전달하고, 노드가 이 클라이언트에 모델을 넘긴다.
  - **관측 마스킹 미들웨어**(NFR-5): 원문(자막 등) 마스킹/해시는 이 경계의 관측 반출 단일
    지점에서 강제한다 — 어댑터·프롬프트 조립부가 아니라 여기. 조립부가 하는 일은 "여기부터
    여기까지가 자막 블록"이라는 **표시**뿐이고(구간을 아는 곳이 표시한다), 가릴지 말지와 어떻게
    가릴지는 여전히 이 경계가 정한다. 표시는 호출 인자가 아니라 관측 채널로 전달돼 발신 계약
    (아래 시그니처)을 건드리지 않는다.

⚠️ orchestration/ 은 이 모듈을 import 하지 않는다(케이스 23).

⚠️ **파이프라인 배선에는 이 경계의 주입 자리가 없다**(`pipeline.assembly.PipelineClients`에 산문
슬롯 없음). 게시되는 문자열을 내는 콜은 전부 구조화 채널(`llm.prose_channel`)을 타므로, 여기에
소비처를 새로 붙이는 것은 게시 본문과 모델의 말을 가르는 강제를 그 콜에서만 푸는 일이다.
"""

from __future__ import annotations

from typing import Protocol, runtime_checkable


@runtime_checkable
class LlmClient(Protocol):
    """무상태 단발 LLM 호출 경계(자리 확보 — 구현은 타 슬라이스)."""

    def complete(self, *, model: str, system: str, user: str, purpose: str = "") -> str:
        """system+user 1쌍 무상태 호출. `model`은 잡 설정 주입값(코드 기본값 금지).

        `purpose` = 관측용 콜 목적 식별자(비원문 — Langfuse generation 이름·input 메타). 선택.
        """
        ...
