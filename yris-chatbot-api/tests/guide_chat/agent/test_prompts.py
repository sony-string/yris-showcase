"""프롬프트 파일과 `prompt_version`(SPEC-FDH-12-chatbot-core §3.2, T-26)."""

from __future__ import annotations

import pytest
from agents import function_tool
from app.guide_chat.agent.prompts import load_prompts, prompt_version
from app.guide_chat.agent.tools import TOOLS


def test_prompt_version_is_twelve_hex_characters_and_stable() -> None:
    version = prompt_version(load_prompts(), TOOLS)
    assert (len(version), set(version) <= set("0123456789abcdef"), version) == (
        12,
        True,
        prompt_version(load_prompts(), TOOLS),
    )


@pytest.mark.case(26)
def test_prompt_version_changes_when_a_tool_description_or_schema_changes() -> None:
    @function_tool
    def get_episode(episode: int) -> str:
        """Get one episode."""
        return ""

    swapped = [get_episode if tool.name == "get_episode" else tool for tool in TOOLS]
    prompts = load_prompts()
    assert prompt_version(prompts, swapped) != prompt_version(prompts, TOOLS)


def test_canned_messages_exist_in_both_languages_and_carry_the_title() -> None:
    prompts = load_prompts()
    texts = [
        prompts.refusal(reason, lang, "T")
        for reason in ("dump", "abuse", "offtopic")
        for lang in ("ko", "en")
    ]
    texts += [prompts.absent("ko"), prompts.absent("en")]
    assert (all(texts), len(set(texts)), "T" in prompts.refusal("offtopic", "en", "T")) == (True, 8, True)
