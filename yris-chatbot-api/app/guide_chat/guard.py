"""입력 가드(FR-7 · SD-18) — 루프 앞의 분류 콜 1회(PoC `guard.py`, 구조 문서 §6 결정 11).

사유 셋(유출 `dump` · 과격 `abuse` · 범위 밖 `offtopic`)만 거절하고 나머지는 통과다. 모르면 통과, 응답을 풀 수
없어도 통과, 콜이 실패해도 통과 — 정상 질문을 막는 오탐이 미탐보다 비싸다. 스포일러 경계는 여기가 아니라
데이터 층과 출력 게이트가 지킨다(이후 회차 질문은 거절 대상이 아니다).
"""

from __future__ import annotations

import json
from typing import Any

from openai import AsyncOpenAI

REASONS = ("dump", "abuse", "offtopic")
PASS = {"verdict": "ok", "reason": None}


def parse(out: Any) -> dict[str, str | None]:
    """모델 JSON → `{verdict, reason}`. 모양이 어긋나면 통과다."""
    g = out.get("guard") if isinstance(out, dict) else None
    if not isinstance(g, dict):
        return dict(PASS)
    reason = g.get("reason") if g.get("reason") in REASONS else None
    if g.get("verdict") == "refuse" and reason:
        return {"verdict": "refuse", "reason": reason}
    return dict(PASS)


def system_prompt(template: str, title: str, n: int) -> str:
    return template.replace("{title}", title).replace("{n}", str(n))


async def classify(
    client: AsyncOpenAI, *, model: str, system: str, messages: list[dict[str, str]], max_output_tokens: int
) -> tuple[dict[str, str | None], Any]:
    """분류 콜 한 번 → (판정, usage). 응답을 풀 수 없으면 통과다. 콜 실패는 부르는 쪽이 통과로 바꾼다."""
    response = await client.chat.completions.create(
        model=model,
        response_format={"type": "json_object"},
        max_completion_tokens=max_output_tokens,
        messages=[{"role": "system", "content": system}, *messages],  # type: ignore[list-item]
    )
    try:
        verdict = parse(json.loads(response.choices[0].message.content or ""))
    except (json.JSONDecodeError, IndexError):
        verdict = dict(PASS)
    return verdict, response.usage
