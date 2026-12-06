"""process 프롬프트 자산 — 버전=콘텐츠 해시·정체-금지/그라운딩 가드.

프롬프트 텍스트 원문은 ai/ 재량이나, 버전 규약·가드 파생의 결정적 불변식은 코드로 강제한다.
"""

from __future__ import annotations

from llm.prompts_process import (
    GROUNDING_GUARD,
    IDENTITY_FORBIDDEN_GUARD,
    PROMPTS,
    Prompt,
)


def test_prompt_version_is_content_hash_not_manual_constant() -> None:
    # 프롬프트 버전 = 콘텐츠 해시: 편집 시 버전 자동 변경(수동 상수 없음 — 침묵 스테일 차단).
    base = Prompt(name="p", system="sys", user_template="u")
    edited = Prompt(name="p", system="sys EDITED", user_template="u")
    assert base.version != edited.version
    assert Prompt(name="p", system="sys", user_template="u").version == base.version


def test_judge_and_transliteration_prompts_carry_identity_guard() -> None:
    # 음차·심판 프롬프트에 정체-금지 가드("음성적 대응만·정체 금지").
    for name in ("glossary_judge", "glossary_transliterate"):
        assert IDENTITY_FORBIDDEN_GUARD.split(".", 1)[0] in PROMPTS[name].system


def test_summary_prompts_carry_grounding_guard() -> None:
    # 그라운딩: 요약 생성 프롬프트에 그라운딩 가드(입력 delta만·모델 기억 금지).
    for name in ("summary_rolling", "summary_reintegrate", "summary_compact"):
        assert GROUNDING_GUARD in PROMPTS[name].system


def test_render_fills_user_template() -> None:
    rendered = PROMPTS["glossary_transliterate"].render(surface_en="Levi")
    assert "Levi" in rendered

