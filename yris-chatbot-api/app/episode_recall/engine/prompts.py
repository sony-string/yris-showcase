"""프롬프트 `TOPIC`(①)·`VERIFY`(④)와 버전(SPEC-FDH-112-engine §3.7, PRD §6, ARCH P12).

- 버전은 본문의 SHA-256 16진이다. 수동 상수가 없다 — 한 글자만 바뀌어도 해시가 바뀌고, 결과
  `prompt_hashes`·트레이스·녹화 키(§4.1)에 그대로 실린다. 녹화가 옛 해시면 규칙 층이 실패한다.
- 사용자 입력·근거는 프롬프트 본문에 넣지 않는다. 호출 입력의 JSON 데이터 필드로만 넘긴다.
- 이 파일을 바꾸는 PR은 모델 층 Eval 결과 첨부가 머지 조건이다(§4.4).
"""

from __future__ import annotations

import hashlib
from typing import Any

VERDICTS: tuple[str, ...] = ("supported", "partial", "contradicted", "insufficient")
TOPICS: tuple[str, ...] = ("related", "off_topic")

TOPIC = """[비공개] ① 시청자 메시지의 주제(related · off_topic)를 가르고 단서를 영어 검색 질의로 바꾸는 지시문. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""

VERIFY = """[비공개] ④ 후보 회차마다 근거가 기억한 장면을 뒷받침하는지(supported · partial · contradicted · insufficient) 판정하는 지시문. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


def prompt_hash(text: str) -> str:
    """프롬프트 버전 = 본문 SHA-256 16진(P12)."""
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


TOPIC_HASH = prompt_hash(TOPIC)
VERIFY_HASH = prompt_hash(VERIFY)

TOPIC_SCHEMA_NAME = "recall_topic"
VERIFY_SCHEMA_NAME = "recall_verify"

# ① 출력 스키마(구조화 출력 strict — 모든 키 required·추가 키 금지).
TOPIC_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "topic": {"type": "string", "enum": list(TOPICS)},
        "searchQuery": {"type": "string"},
        "clueSummary": {"type": "string"},
    },
    "required": ["topic", "searchQuery", "clueSummary"],
    "additionalProperties": False,
}


def verify_schema(labels: list[str]) -> dict[str, Any]:
    """④ 출력 스키마 — `label`은 이번 호출에 보낸 라벨만 담은 enum(§3.5)."""
    return {
        "type": "object",
        "properties": {
            "episodes": {
                "type": "array",
                "items": {
                    "type": "object",
                    "properties": {
                        "label": {"type": "string", "enum": list(labels)},
                        "verdict": {"type": "string", "enum": list(VERDICTS)},
                    },
                    "required": ["label", "verdict"],
                    "additionalProperties": False,
                },
            }
        },
        "required": ["episodes"],
        "additionalProperties": False,
    }
