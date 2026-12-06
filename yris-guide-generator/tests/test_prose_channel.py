"""산문 채널의 구조 분리 — 게시 본문(`text`)과 모델의 말(`reasoning`)이 다른 필드에 앉는다.

이 스위트가 지키는 사고는 「모델이 낸 문자열 전부가 곧 게시 본문」이라는 산문 채널의 성질이다.
실검수에서 두 번 새어 나갔다 — 시즌 요약 선두의 편집 라벨, 회차 요약 안에 통째로 실린 제목 번역
숙고 과정. 둘 다 특정 문구를 금지해서는 막히지 않는다(형태가 무한하다). 여기서 고정하는 것은
**자리**다: 응답을 두 필드로 못박고 소비자는 게시 필드만 읽는다.

파싱 실패를 원문 문자열로 되돌리지 않는 것도 함께 본다 — 그 폴백이 곧 산문 채널의 복원이다.
"""

from __future__ import annotations

import json

import pytest
from llm.gemini import _to_response_schema
from llm.prose_channel import (
    PROSE_HYGIENE_RULE_EN,
    PROSE_TEXT_SCHEMA,
    prose_hygiene_rule,
    prose_text,
)

_LEAK = '[갱신된 요약]\nAnswering "이별" (or "각자의 길로"). Let\'s go with "이별".'


def _reply(reasoning: str, text: str) -> str:
    return json.dumps({"reasoning": reasoning, "text": text}, ensure_ascii=False)


# ── 스키마 형태·순서 ──────────────────────────────────────────────────
def test_the_schema_requires_both_fields_so_reasoning_cannot_be_omitted() -> None:
    """선택으로 두면 모델이 대개 생략하고, 생략된 숙고가 갈 곳은 다시 게시 필드뿐이다."""
    assert set(PROSE_TEXT_SCHEMA["required"]) == {"reasoning", "text"}
    assert set(PROSE_TEXT_SCHEMA["properties"]) == {"reasoning", "text"}


def test_reasoning_is_ordered_before_the_published_text() -> None:
    """본문을 먼저 쓰게 하면 숙고가 본문 뒤에 붙고, 그 순간 한 필드 안에서 둘이 다시 섞인다."""
    assert PROSE_TEXT_SCHEMA["propertyOrdering"] == ["reasoning", "text"]
    assert PROSE_TEXT_SCHEMA["propertyOrdering"][0] == "reasoning"


def test_the_field_set_is_declared_closed() -> None:
    """잉여 키 선언은 provider 방언 변환에서 떨어지지만 닫힌 집합의 선언으로 남는다."""
    assert PROSE_TEXT_SCHEMA["additionalProperties"] is False


def test_the_ordering_survives_the_provider_dialect_narrowing() -> None:
    """순서 강제는 provider 키워드로 나간다 — 좁히기가 걷어내면 강제가 조용히 사라진다."""
    narrowed = _to_response_schema(PROSE_TEXT_SCHEMA)
    assert narrowed["propertyOrdering"] == ["reasoning", "text"]
    assert set(narrowed["required"]) == {"reasoning", "text"}


# ── 소비 — text만 쓰고 reasoning은 폐기한다 ────────────────────────────
def test_only_the_published_text_survives_the_parse() -> None:
    """실측 유출 2건이 그대로 reasoning에 들어 있어도 본문에는 오지 않는다."""
    assert prose_text(_reply(_LEAK, "The crew sets sail.")) == "The crew sets sail."


def test_an_empty_reasoning_is_not_an_error() -> None:
    """숙고할 것이 없는 콜도 있다 — 필드가 비었다고 본문을 버리지 않는다."""
    assert prose_text(_reply("", "본문")) == "본문"


def test_surrounding_whitespace_is_trimmed_from_the_published_text() -> None:
    assert prose_text(_reply("r", "  본문  ")) == "본문"


def test_a_blank_text_is_unavailable_not_an_empty_string() -> None:
    """빈 본문을 성공으로 넘기면 상류가 그것을 정상 산출로 캐시·게시한다."""
    assert prose_text(_reply("r", "   ")) is None


@pytest.mark.parametrize(
    "raw",
    [
        "[갱신된 요약]\n본문",
        "",
        "[]",
        '"본문"',
        '{"reasoning": "r"}',
        '{"reasoning": "r", "text": 42}',
    ],
    ids=["prose", "empty", "array", "bare-string", "no-text", "text-not-a-string"],
)
def test_a_response_outside_the_contract_is_unavailable_not_a_fallback(raw: str) -> None:
    """형태 위반을 원문으로 되돌리는 폴백이 곧 차단하려던 상태(문자열 전부가 본문)의 복원이다."""
    assert prose_text(raw) is None


def test_extra_keys_are_ignored_rather_than_appended_to_the_body() -> None:
    """provider가 잉여 키를 실어도 게시분은 여전히 `text` 하나다."""
    raw = json.dumps({"reasoning": "r", "text": "본문", "note": _LEAK}, ensure_ascii=False)
    assert prose_text(raw) == "본문"


# ── 규율 문면 — 금지 열거가 아니라 자리 지정 ───────────────────────────
def test_the_english_rule_says_the_same_thing_for_prompts_written_in_english() -> None:
    """번역기 지시에 한국어 문장을 섞으면 대상 언어를 지시하는 신호로 읽힐 수 있다."""
    assert "reasoning" in PROSE_HYGIENE_RULE_EN
    assert "text" in PROSE_HYGIENE_RULE_EN
