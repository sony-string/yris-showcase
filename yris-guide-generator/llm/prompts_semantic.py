"""의미 누수 자문(semantic) 프롬프트 — **구조화 출력 계약**.

파일이 갈린 이유: 자문 프롬프트는 판정값을 기계로 읽어야 하는 계약(스키마)을 함께 들고 다니는데,
번역 프롬프트는 문자열 하나다. 둘을 한 파일에 두면 문면 편집이 서로의 버전 해시를 흔든다.

**산문 채널 금지**가 이 파일의 존재 이유다. 종전 자문은 system 문면이 형식을 요구하지 않는 산문
채널이었고, 판정은 응답 첫 낱말이 `LEAK`인지로 갈렸다. 실 모델은 보고서 산문을 돌려줬고 —
결과가 「전 행 leak_suspected=false + note에 수천 자 보고서 전문」이었다. 리뷰가 실제로 유출을
지적해도 신호가 서지 않는 상태다. 그래서 여기서는

  · 응답을 JSON 하나로 못박고(`SEMANTIC_SCHEMA` — provider structured output으로 항상 강제),
  · 판정은 **파싱값으로만** 쓰고(첫 낱말 추정 금지),
  · 파싱 실패는 **무판정(failed)**으로 떨어뜨린다(조용한 성공 금지).

**근거는 위치로 적는다**(`location` = 뷰 payload의 필드 경로·섹션). 문장 원문을 다시 실어 나르지
않는 것은 자문 기록이 검수 화면에 뜨는 표면이기 때문이다 — 위치만 있으면 검수자가 그 뷰의 해당
필드를 열어 확인할 수 있고, 기록은 파생분으로 남는다.

**출력 언어 = 뷰 언어**. 종전에는 지시가 없어 ko 뷰를 영어로 심사한 행과 en 뷰를 한국어로 심사한
행이 공존했다 — 어드민이 한 화면에서 두 언어를 번갈아 읽는다. 언어 지시는 user 메시지의 `[lang]`
로 오지만, **그 지시를 읽으라는 규율 자체는 system 문면(=버전 해시 성분)에** 있다.
"""

from __future__ import annotations

import hashlib
from typing import Any

# 심각도 어휘(닫힘) — 자문 등급이지 게이팅 임계가 아니다(semantic은 게시를 막지 않는다).
SEVERITY_NONE = "none"
SEVERITY_LOW = "low"
SEVERITY_MEDIUM = "medium"
SEVERITY_HIGH = "high"
SEMANTIC_SEVERITIES: tuple[str, ...] = (SEVERITY_NONE, SEVERITY_LOW, SEVERITY_MEDIUM, SEVERITY_HIGH)

# provider structured output 스키마(Gemini responseSchema 계열). 자문 호출은 이 스키마를 **항상**
# 싣는다 — 산문 채널로 떨어질 수 있는 경로를 두면 그 경로가 곧 위 실측 사고의 재발 통로다.
# `additionalProperties`는 provider 방언 변환에서 떨어지므로(`llm.gemini._to_response_schema`)
# 잉여 키의 실제 처리는 파서 몫이다 — 파서는 계약 3필드만 읽고 나머지는 무시한다.
SEMANTIC_SCHEMA: dict[str, Any] = {
    "type": "object",
    "additionalProperties": False,
    "properties": {
        "leak_suspected": {"type": "boolean"},
        "severity": {"type": "string", "enum": list(SEMANTIC_SEVERITIES)},
        "evidence": {
            "type": "array",
            "items": {
                "type": "object",
                "additionalProperties": False,
                "properties": {
                    "location": {"type": "string"},
                    "reason": {"type": "string"},
                    # 회차 서수는 1-기반(회차 축) — 0 이하는 가리킬 회차가 없다.
                    "future_ordinal": {"type": "integer", "minimum": 1},
                },
                "required": ["location", "reason"],
            },
        },
    },
    "required": ["leak_suspected", "severity", "evidence"],
}

SEMANTIC_SYSTEM = """[비공개] 물질화 뷰의 의미 스포일러 누수를 자문 심사하는 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


def _version(text: str) -> str:
    """프롬프트 콘텐츠 해시(수동 버전 상수 금지). 짧은 hex — `prompts_materialize`와 같은 산식."""
    return hashlib.sha256(text.encode("utf-8")).hexdigest()[:16]


SEMANTIC_PROMPT_VERSION = _version(SEMANTIC_SYSTEM)


def semantic_user_prompt(text: str, *, lang: str) -> str:
    """자문 user 메시지 — 뷰 언어 지시 + 검수 대상 텍스트.

    언어는 뷰 4튜플의 `lang`이다(자문 산출 언어를 뷰에 고정 — 어드민 화면 언어 혼재 제거).
    """
    return f"[lang] {lang}\n[view] {text}"
