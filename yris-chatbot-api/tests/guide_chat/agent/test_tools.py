"""도구 11개(SPEC-FDH-12-chatbot-core §4.2 T-4 · T-9 · T-10 · T-19 · T-36) — 회차 상한 · 인자 · 결과 상한 ·
이름 가림."""

from __future__ import annotations

import pytest
from app.guide_chat.agent.tools import BUDGET_SPENT, EPISODE_TOOLS, TOOLS, TRUNCATED
from app.guide_chat.gate import Gate

from tests.guide_chat.agent.corpus_data import AOT, EP6_LINES, unit
from tests.guide_chat.agent.support import call_tool, stub_work, turn_state

BY_NAME = {tool.name: tool for tool in TOOLS}
READ_LINE = BY_NAME["get_episode_source_lines"]
EPISODE_ARGS = {
    "list_subtitle_facts": {},
    "get_episode": {},
    "list_episode_changes": {},
    "search_episode_source": {"query": "titan"},
    "get_episode_source_lines": {"lines": [1]},
}


@pytest.mark.case(9)
@pytest.mark.parametrize("name", EPISODE_TOOLS, ids=EPISODE_TOOLS)
async def test_episode_tool_beyond_the_boundary_returns_a_sentence_without_reading_or_raising(
    name: str,
) -> None:
    work = stub_work()
    state = turn_state(work, n=12)
    out = await call_tool(BY_NAME[name], state, episode=13, **EPISODE_ARGS[name])
    assert (out, work.queries, state.other_results, state.sources) == (
        "episode 13 is beyond the user's watched range (up to episode 12); not available.",
        [],
        0,
        [],
    )


@pytest.mark.case(9)
async def test_episode_tool_at_the_boundary_is_served() -> None:
    state = turn_state(stub_work(lines={12: ["Eren seals the breach."]}), n=12)
    out = await call_tool(BY_NAME["get_episode_source_lines"], state, episode=12, lines=[1])
    assert "Eren seals the breach." in out


@pytest.mark.case(10)
def test_tool_schemas_carry_no_boundary_or_work_id_argument() -> None:
    schemas = {tool.name: sorted(tool.params_json_schema["properties"]) for tool in TOOLS}
    assert schemas == {
        "search_facts": ["english_queries", "korean_query"],
        "grep_facts": [
            "english_all_of",
            "english_any_of",
            "korean_all_of",
            "korean_any_of",
            "none_of",
            "sources",
        ],
        "list_subtitle_facts": ["episode"],
        "get_episode": ["episode"],
        "list_episode_changes": ["block", "episode"],
        "search_episode_source": ["episode", "query"],
        "get_episode_source_lines": ["episode", "lines"],
        "list_group_members": ["group"],
        "get_character": ["name"],
        "get_character_relations": ["name", "with_name"],
        "list_character_events": ["kinds", "name", "since"],
    }


@pytest.mark.case(36)
async def test_tool_result_reaches_the_model_with_unrevealed_names_masked() -> None:
    work = stub_work(lines={1: ["Historia Reiss is Christa's real name."]}, policy={"historia reiss": 38})
    state = turn_state(work, n=12)
    state.mask = Gate(work, 12).mask
    out = await call_tool(READ_LINE, state, episode=1, lines=[1])
    assert "[???] is Christa's real name." in out
    assert "Historia Reiss" not in out and state.results == [out]
    assert state.sources == ["Historia Reiss is Christa's real name."]  # 축자 검사의 원천은 원문 그대로다


@pytest.mark.case(19)
async def test_tool_result_over_the_limit_is_cut_and_marked_truncated() -> None:
    state = turn_state(stub_work(lines={1: ["x" * 12001]}), n=12)
    out = await call_tool(READ_LINE, state, episode=1, lines=[1])
    assert (len(out), out.endswith(TRUNCATED), state.truncated, state.spent) == (
        12000 + len(TRUNCATED),
        True,
        1,
        12000,
    )


@pytest.mark.case(19)
async def test_tool_calls_after_the_turn_budget_is_spent_return_the_budget_sentence_without_working() -> None:
    work = stub_work(lines={1: ["x" * 12001]})
    state = turn_state(work, n=12)
    for _ in range(5):  # 12000자 × 5 = 누적 상한 60000자
        await call_tool(READ_LINE, state, episode=1, lines=[1])
    reads = len(work.queries)
    out = await call_tool(BY_NAME["search_facts"], state, korean_query="에렌", english_queries=["Eren"])
    assert (out, state.exhausted, state.spent, len(work.queries) - reads, len(state.hits)) == (
        BUDGET_SPENT,
        1,
        60000,
        0,
        0,
    )


@pytest.mark.case(19)
async def test_tool_result_is_cut_to_the_room_left_in_the_turn_budget() -> None:
    state = turn_state(stub_work(lines={1: ["x" * 12001]}), n=12, max_total_chars=15000)
    await call_tool(READ_LINE, state, episode=1, lines=[1])
    out = await call_tool(READ_LINE, state, episode=1, lines=[1])
    assert (len(out) - len(TRUNCATED), state.spent, state.truncated) == (3000, 15000, 2)


@pytest.mark.pg
@pytest.mark.case(4)
async def test_cited_source_lines_of_search_and_episode_changes_feed_the_verbatim_check(corpus) -> None:
    work = corpus.work(AOT)
    searched = turn_state(work, n=12)

    async def embed(text: str) -> str:
        return unit(0)

    searched.embed = embed
    out = await call_tool(
        BY_NAME["search_facts"], searched, korean_query="실험용 거인", english_queries=["x"]
    )
    changes, whole = turn_state(work, n=12), turn_state(work, n=12)
    await call_tool(BY_NAME["list_episode_changes"], changes, episode=6)
    await call_tool(BY_NAME["get_episode"], whole, episode=6)
    lines = ["Two test Titans are found dead.", "The culprit is unknown."]
    assert ("▸ source L2: Two test Titans are found dead." in out, searched.sources, changes.sources) == (
        True,
        lines,
        lines,
    )
    assert whole.sources == EP6_LINES  # 회차 원문 전체
