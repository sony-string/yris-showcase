"""턴 하나의 토큰 장부(구조 문서 §5, SPEC-FDH-12-chatbot-core §3.1).

입력 가드 · 루프 · 임베딩(· 요약)의 usage를 한 장부에 더해 `Tokens` 5종으로 낸다. 벤더가 usage를 알려 준 콜만
들어간다 — 응답이 끊겨 usage를 못 받은 콜은 0이다(ARCH §5.2). 비용 환산은 장부 밖이다(LD-6).
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any

from app.guide_chat.ports import Tokens


def _detail(usage: Any, group: str, name: str) -> int:
    return getattr(getattr(usage, group, None), name, 0) or 0


@dataclass
class Ledger:
    prompt: int = 0
    cached: int = 0  # ⊂ prompt
    output: int = 0  # 추론 포함
    reasoning: int = 0  # ⊂ output
    embedding: int = 0
    chat_calls: int = 0
    embedding_calls: int = 0
    loop: Any = None  # Agents SDK가 턴 동안 합쳐 가는 루프 usage — 읽을 때 접는다

    def add_chat(self, usage: Any) -> None:
        """Chat Completions 콜 하나(입력 가드 · 요약)."""
        if usage is None:
            return
        self.chat_calls += 1
        self.prompt += usage.prompt_tokens or 0
        self.cached += _detail(usage, "prompt_tokens_details", "cached_tokens")
        self.output += usage.completion_tokens or 0
        self.reasoning += _detail(usage, "completion_tokens_details", "reasoning_tokens")

    def add_response(self, usage: Any) -> None:
        """Responses 콜 하나 — SDK가 접지 못한 것(길이 상한에 잘린 응답)."""
        if usage is None:
            return
        self.chat_calls += 1
        self.prompt += usage.input_tokens or 0
        self.cached += _detail(usage, "input_tokens_details", "cached_tokens")
        self.output += usage.output_tokens or 0
        self.reasoning += _detail(usage, "output_tokens_details", "reasoning_tokens")

    def add_embedding(self, usage: Any) -> None:
        if usage is None:
            return
        self.embedding_calls += 1
        self.embedding += usage.prompt_tokens or 0

    def tokens(self) -> Tokens:
        """`cached` ⊂ `prompt`, `completion` = 출력 − 추론(가시 출력)."""
        prompt, cached, output, reasoning = self.prompt, self.cached, self.output, self.reasoning
        if self.loop is not None:
            prompt += self.loop.input_tokens or 0
            cached += _detail(self.loop, "input_tokens_details", "cached_tokens")
            output += self.loop.output_tokens or 0
            reasoning += _detail(self.loop, "output_tokens_details", "reasoning_tokens")
        return Tokens(prompt, cached, max(output - reasoning, 0), reasoning, self.embedding)

    def calls(self) -> int:
        """LLM 콜 수(임베딩 제외)."""
        return self.chat_calls + (self.loop.requests if self.loop is not None else 0)
