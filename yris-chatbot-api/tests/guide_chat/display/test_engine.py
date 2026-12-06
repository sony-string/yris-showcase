"""답변 엔진의 표시 번호(SPEC-FDH-371-chatbot §2 지시문 · 도구 글 · 출력 게이트) — 케이스 371-3 ~ 8 · 10.

작품은 무직전생 모양이다 — 시즌 1 = 통산 1~23, 시즌 2 = 통산 24~26(`stub_work(season_length=23)`). 시즌 2는
0화부터 적어 차이가 −1이다. 25는 core-api 목록에서 가려졌어도 회차 축에는 있다.
"""

from __future__ import annotations

from dataclasses import replace

import pytest
from agents.testing import ModelStep, assistant_message
from app.guide_chat.agent.engine import build_instructions
from app.guide_chat.agent.tools import TOOLS
from app.guide_chat.gate import Gate
from app.guide_chat.ports import HistoryTurn, SummaryInput

from tests.guide_chat.agent.support import (
    ANIME,
    FakeOpenAI,
    call_tool,
    collect,
    make_engine,
    stub_work,
    turn,
    turn_state,
)

MUSHOKU = [
    {"ordinal": n, "season": 1 if n <= 23 else 2, "no": n if n <= 23 else n - 23, "title": f"T{n}"}
    for n in range(1, 27)
]
SHIFT = {2: -1}


def instructions(boundary: int, display_offset: dict[int, int] | None) -> str:
    return build_instructions(
        "FIXED",
        title="Mushoku Tensei",
        boundary=boundary,
        lang="ko",
        groups=[],
        episodes=MUSHOKU,
        glossary=[],
        summary="",
        display_offset=display_offset,
    )


@pytest.mark.case("371-3")
def test_instructions_write_episodes_and_boundary_with_display_numbers() -> None:
    text = instructions(25, SHIFT)
    assert ("23 = S1E23. T23" in text, "24 = S2E0. T24" in text, "25 = S2E1. T25" in text) == (True,) * 3
    assert "BOUNDARY: episode 25 (absolute) = S2E1." in text


@pytest.mark.case("371-4")
def test_instructions_without_display_numbers_keep_in_season_numbers() -> None:
    text = instructions(25, {})
    assert text == instructions(25, None)
    assert ("24 = S2E1. T24" in text, "BOUNDARY: episode 25 (absolute) = S2E2." in text) == (True, True)


@pytest.mark.case("371-5")
def test_instructions_apply_the_season_offset_to_an_episode_hidden_from_the_list() -> None:
    text = instructions(26, SHIFT)  # 25는 목록에서 가려졌다 — 같은 시즌 차이로 적어 번호가 겹치지 않는다
    assert ("24 = S2E0. T24" in text, "25 = S2E1. T25" in text, "26 = S2E2. T26" in text) == (True,) * 3


@pytest.mark.case("371-6")
def test_gate_reads_season_episode_mentions_as_display_numbers() -> None:
    work = stub_work(season_length=23)
    shown, bare = Gate(work, 24, display_offset=SHIFT), Gate(work, 24)
    sentences = [
        "시즌 2 · 0화에서 에렌은 훈련병입니다.",
        "시즌 2 · 1화에서 에렌은 훈련병입니다.",
        "In Season 2, Episode 0 Eren is a cadet.",
    ]
    assert [shown.reason(s) for s in sentences] == [None, "episode", None]
    # 표시 번호가 없으면 지금과 같다
    assert [bare.reason(s) for s in sentences] == ["episode", None, "episode"]


@pytest.mark.case("371-6")
def test_gate_reads_an_episode_hidden_from_the_list_with_the_season_offset() -> None:
    gate = Gate(stub_work(season_length=23), 25, display_offset=SHIFT)  # 「시즌 2 · 1화」 = 가려진 25
    reasons = (gate.reason("시즌 2 · 1화에서 에렌은 훈련병입니다."), gate.reason("시즌 2 · 2화예요."))
    assert reasons == (None, "episode")


@pytest.mark.case("371-7")
async def test_turn_with_display_numbers_lists_s2e0_and_lets_the_answer_name_it() -> None:
    answer = "시즌 2 · 0화 줄거리에 따르면 에렌은 훈련병이에요."
    step = ModelStep(output=[assistant_message(answer)])
    engine, model, _ = make_engine([step], work=stub_work(season_length=23))
    sentences, _ = await collect(engine, replace(turn(n=24), display_offset=SHIFT))
    text = model.calls[0].system_instructions or ""
    assert ("24 = S2E0. 제목 24" in text, "BOUNDARY: episode 24 (absolute) = S2E0." in text) == (True, True)
    assert "".join(sentences) == answer


@pytest.mark.case("371-8")
async def test_episode_tool_header_uses_the_display_number() -> None:
    work = stub_work(season_length=23, lines={24: ["Rudeus sets out."]})
    row = (2, 1, "regular", None, "제목", "Title")  # 회차 축: 통산 24 = 시즌 2 · 1화
    work.q = lambda sql, params=(): [row] if "episode_axis" in sql else []  # type: ignore[method-assign]
    tool = next(t for t in TOOLS if t.name == "get_episode")
    shown = await call_tool(tool, replace(turn_state(work, n=24), display_offset=SHIFT), episode=24)
    bare = await call_tool(tool, turn_state(work, n=24), episode=24)
    assert ("ep24 = S2 E0 (regular)" in shown, "ep24 = S2 E1 (regular)" in bare) == (True, True)


@pytest.mark.case("371-10")
async def test_summary_gate_reads_episodes_with_display_numbers() -> None:
    reply = "시즌 2 · 0화에서 에렌은 훈련병이었다."
    engine, _, _ = make_engine(openai=FakeOpenAI(reply), work=stub_work(season_length=23))
    turns = (HistoryTurn("에렌은 누구야?", "훈련병이에요."),)
    shown = await engine.summarize(SummaryInput(ANIME, 24, "ko", "", turns, SHIFT))
    bare = await engine.summarize(SummaryInput(ANIME, 24, "ko", "", turns))
    assert (shown.summary, bare.summary) == (reply, "")
