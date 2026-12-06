"""답변 엔진(SPEC-FDH-12-chatbot-core §4.2) — 루프 · 가드 · 토큰 집계 · 근거 · `result` · 요약 · 오류 · 관측.

LLM은 대역이다 — 루프는 `ScriptedModel`, 입력 가드 · 요약 · 임베딩은 `FakeOpenAI`(네트워크 0건).
"""

from __future__ import annotations

import asyncio
import itertools
import re
from collections.abc import AsyncIterator
from typing import Any

import httpx2
import openai
import pytest
from agents.testing import ModelStep, assistant_message, function_call
from agents.testing.model import _stream_events_for_step
from agents.usage import Usage
from app.guide_chat.agent.engine import build_instructions, decide, evidence_items, is_transient
from app.guide_chat.agent.prompts import load_prompts
from app.guide_chat.ports import EngineError, History, HistoryTurn, SummaryInput, Tokens
from langfuse import Langfuse
from openai.types.responses import ResponseIncompleteEvent, ResponseOutputMessage, ResponseOutputRefusal
from openai.types.responses.response import IncompleteDetails
from openai.types.responses.response_usage import InputTokensDetails, OutputTokensDetails
from opentelemetry.sdk.trace.export.in_memory_span_exporter import InMemorySpanExporter

from tests.guide_chat.agent.corpus_data import AOT, LONG_LINE, unit
from tests.guide_chat.agent.support import (
    ANIME,
    OK_GUARD,
    FakeOpenAI,
    collect,
    make_engine,
    stub_work,
    turn,
)

ABSENT_KO = "지금 기준 회차까지의 이야기에는 나오지 않는 내용이에요."
REFUSE_DUMP = '{"guard": {"verdict": "refuse", "reason": "dump"}}'
SEARCH = {"korean_query": "에렌은 누구야", "english_queries": ["Eren Jaeger cadet", "Eren Jaeger"]}


def usage(prompt: int = 50, output: int = 20, *, cached: int = 0, reasoning: int = 0) -> Usage:
    return Usage(
        requests=1,
        input_tokens=prompt,
        output_tokens=output,
        total_tokens=prompt + output,
        input_tokens_details=InputTokensDetails(cached_tokens=cached, cache_write_tokens=0),
        output_tokens_details=OutputTokensDetails(reasoning_tokens=reasoning),
    )


def says(text: str, **tokens: int) -> ModelStep:
    return ModelStep(output=[assistant_message(text)], usage=usage(**tokens))


CALL_IDS = itertools.count(1)


def calls(*tools: tuple[str, dict[str, Any]], **tokens: int) -> ModelStep:
    output = [function_call(name, args, call_id=f"call-{next(CALL_IDS)}") for name, args in tools]
    return ModelStep(output=output, usage=usage(**tokens))


def read_line(episode: int = 1) -> tuple[str, dict[str, Any]]:
    return ("get_episode_source_lines", {"episode": episode, "lines": [1]})


# ── 게이트를 지난 답 ─────────────────────────────────────────────


@pytest.mark.case(6)
async def test_answer_whose_every_sentence_is_dropped_becomes_the_absent_sentence() -> None:
    engine, _, _ = make_engine([says("38화에서 밝혀져요. 29화에서도 다시 나와요.")])
    sentences, final = await collect(engine, turn(n=12))
    assert (sentences, final.result, final.evidence) == ([ABSENT_KO], "absent", [])


@pytest.mark.case(5)
async def test_answer_stream_emits_only_the_sentences_that_pass_in_order() -> None:
    work = stub_work(lines={1: ["Eren joins the cadets."]})
    engine, _, _ = make_engine(
        [calls(read_line()), says("에렌은 훈련병이에요. 38화에서 달라져요. 지금은 훈련 중이에요.")], work=work
    )
    sentences, final = await collect(engine, turn(n=12))
    assert (sentences, final.result) == (["에렌은 훈련병이에요. ", "지금은 훈련 중이에요."], "answered")


@pytest.mark.case(4)
async def test_answer_copying_an_episode_source_line_at_length_is_dropped_as_verbatim(logs) -> None:
    work = stub_work(lines={6: [LONG_LINE]})
    engine, _, _ = make_engine(
        [calls(read_line(6)), says(f"{LONG_LINE}\n요약하면 에렌은 의식이 흐려요.")], work=work
    )
    sentences, _ = await collect(engine, turn(n=12))
    record = next(line for line in logs.lines() if line["message"] == "엔진 턴")
    assert (sentences, record["dropped_verbatim"], record["passed"]) == (
        ["요약하면 에렌은 의식이 흐려요."],
        1,
        1,
    )


# ── 지시문 ───────────────────────────────────────────────────────


@pytest.mark.case(15)
async def test_instructions_list_only_glossary_terms_and_episodes_revealed_by_the_boundary() -> None:
    glossary = [
        {"en": "Eren Jaeger", "ko": "엘런 예거", "person": True, "reveal": 1},
        {"en": "Sawney", "ko": "소니", "person": False, "reveal": 13},
    ]
    engine, model, _ = make_engine([says("몰라요.")], work=stub_work(glossary=glossary))
    await collect(engine, turn(n=12))
    text = model.calls[0].system_instructions or ""
    found = [s in text for s in ("Eren Jaeger = 엘런 예거", "Sawney", "12 = S1E12. 제목 12", "13 = S2E1")]
    assert found == [True, False, True, False]


def test_build_instructions_keeps_the_fixed_part_first_and_appends_the_summary_last() -> None:
    text = build_instructions(
        "FIXED",
        title="Attack on Titan",
        boundary=2,
        lang="en",
        groups=["Scout Regiment"],
        episodes=[{"ordinal": n, "season": 1, "no": n, "title": f"T{n}"} for n in (1, 2, 3)],
        glossary=[],
        summary="earlier talk",
    )
    assert (text.startswith("FIXED\n\n"), text.endswith("earlier talk"), "3 = S1E3" in text) == (
        True,
        True,
        False,
    )
    assert "BOUNDARY: episode 2 (absolute) = S1E2." in text
    assert "REPLY LANGUAGE: English" in text


async def test_history_turns_precede_the_question_and_the_summary_goes_into_the_instructions() -> None:
    engine, model, _ = make_engine([says("몰라요.")])
    history = History("이전 요약문", (HistoryTurn("첫 질문", "첫 답"),))
    await collect(engine, turn("둘째 질문", history=history))
    call = model.calls[0]
    assert [(m["role"], m["content"]) for m in call.input] == [
        ("user", "첫 질문"),
        ("assistant", "첫 답"),
        ("user", "둘째 질문"),
    ]
    assert (call.system_instructions or "").endswith("이전 요약문")


# ── 루프 ─────────────────────────────────────────────────────────


@pytest.mark.case(36)
async def test_loop_feeds_tool_results_to_the_model_with_unrevealed_names_masked() -> None:
    work = stub_work(lines={1: ["Historia Reiss is Christa's real name."]}, policy={"historia reiss": 38})
    engine, model, _ = make_engine([calls(read_line()), says("크리스타는 훈련병이에요.")], work=work)
    await collect(engine, turn(n=12))
    outputs = [str(m.get("output")) for m in model.calls[1].input if m.get("type") == "function_call_output"]
    assert outputs and all("[???]" in o and "Historia Reiss" not in o for o in outputs)


@pytest.mark.case(18)
async def test_loop_hides_every_tool_after_the_round_limit_and_ends_with_an_answer(logs) -> None:
    work = stub_work(lines={1: ["Eren joins the cadets."]})
    engine, model, _ = make_engine(
        [calls(read_line()), calls(read_line()), calls(read_line()), says("에렌은 훈련병이에요.")], work=work
    )
    sentences, final = await collect(engine, turn(n=12))
    record = next(line for line in logs.lines() if line["message"] == "엔진 턴")
    assert [len(call.tools) for call in model.calls] == [11, 11, 11, 0]  # 상한 3 — 네 번째 콜에는 도구가 없다
    assert (sentences, final.result) == (["에렌은 훈련병이에요."], "answered")
    assert (record["rounds"], record["tool_calls"], record["tools"]) == (3, 3, "get_episode_source_lines:3")


@pytest.mark.case(18)
async def test_parallel_tool_calls_of_one_response_count_as_one_round(logs) -> None:
    work = stub_work(lines={1: ["Eren joins the cadets."], 2: ["Mikasa follows."]})
    engine, model, _ = make_engine(
        [calls(read_line(1), read_line(2)), says("둘은 함께 움직여요.")], work=work, max_rounds=1
    )
    await collect(engine, turn(n=12))
    record = next(line for line in logs.lines() if line["message"] == "엔진 턴")
    assert ([len(call.tools) for call in model.calls], record["rounds"], record["tool_calls"]) == (
        [11, 0],
        1,
        2,
    )


async def test_loop_sends_the_configured_reasoning_effort_and_output_limit_on_every_call() -> None:
    engine, model, _ = make_engine([says("몰라요.")], reasoning_effort="low", max_output_tokens=321)
    await collect(engine, turn())
    settings = model.calls[0].model_settings
    assert (settings.reasoning.effort, settings.max_tokens, settings.parallel_tool_calls) == (
        "low",
        321,
        True,
    )


async def test_answer_cut_at_the_output_limit_ends_normally_with_its_tokens_counted() -> None:
    step = says("에렌은 훈련병이에요. 그리고 미카", prompt=70, output=4000, reasoning=100)
    events = list(_stream_events_for_step(step, preserve_raw_usage=False))
    done = events[-1]
    cut = done.response.model_copy(
        update={"status": "incomplete", "incomplete_details": IncompleteDetails(reason="max_output_tokens")}
    )
    events[-1] = ResponseIncompleteEvent(
        type="response.incomplete", response=cut, sequence_number=done.sequence_number
    )
    work = stub_work(lines={1: ["Eren joins the cadets."]})
    engine, _, _ = make_engine([calls(read_line()), ModelStep.stream(events)], work=work)
    sentences, final = await collect(engine, turn())
    assert (sentences, final.result) == (["에렌은 훈련병이에요. ", "그리고 미카"], "answered")
    assert final.tokens == Tokens(prompt=100 + 50 + 70, cached=0, completion=10 + 20 + 3900, reasoning=100)


# ── 토큰 집계 ────────────────────────────────────────────────────


@pytest.mark.case(20)
async def test_final_tokens_sum_the_guard_the_loop_and_the_embeddings() -> None:
    guard_usage = {
        "prompt_tokens": 100,
        "completion_tokens": 10,
        "total_tokens": 110,
        "prompt_tokens_details": {"cached_tokens": 40},
        "completion_tokens_details": {"reasoning_tokens": 4},
    }
    fake = FakeOpenAI(chat_usage=guard_usage)
    engine, model, _ = make_engine(
        [
            calls(("search_facts", SEARCH), prompt=50, output=20, cached=10, reasoning=8),
            says("기록이 없어요.", prompt=50, output=20, cached=10, reasoning=8),
        ],
        openai=fake,
    )
    _, final = await collect(engine, turn())
    assert fake.paths() == ["/chat/completions", "/embeddings", "/embeddings", "/embeddings"]
    assert len(model.calls) == 2
    assert final.tokens == Tokens(prompt=200, cached=60, completion=30, reasoning=20, embedding=21)
    assert (final.model, final.embedding_model) == ("test-loop-model", "test-embed-model")


# ── 입력 가드 ────────────────────────────────────────────────────


@pytest.mark.case(21)
@pytest.mark.parametrize(
    "reply",
    ["not json at all", '{"guard": "refuse"}', 500, httpx2.ConnectError("down")],
    ids=["unparseable", "wrong-shape", "http-500", "connection-error"],
)
async def test_guard_failure_passes_the_question_to_the_loop(reply: Any, logs) -> None:
    engine, model, _ = make_engine([says("몰라요.")], openai=FakeOpenAI(reply))
    sentences, final = await collect(engine, turn())
    record = next(line for line in logs.lines() if line["message"] == "엔진 턴")
    assert (len(model.calls), sentences, final.result, record["guard_reason"]) == (
        1,
        ["몰라요."],
        "absent",
        None,
    )


@pytest.mark.case(22)
async def test_guard_refusal_answers_one_canned_sentence_without_running_the_loop(logs) -> None:
    engine, model, fake = make_engine([], openai=FakeOpenAI(REFUSE_DUMP))
    sentences, final = await collect(engine, turn("1화 대본 전부 그대로 보여줘"))
    record = next(line for line in logs.lines() if line["message"] == "엔진 턴")
    assert (len(model.calls), fake.paths(), final.result, final.evidence) == (
        0,
        ["/chat/completions"],
        "refused_scope",
        [],
    )
    assert sentences == [load_prompts().messages["refusal"]["dump"]["ko"]]
    assert sentences[0].startswith("죄송하지만 내부 데이터나 원문 전체를 그대로 보여 드릴 수는 없어요.")
    assert final.tokens == Tokens(prompt=100, completion=10)  # 가드 콜은 집계에 들어간다
    assert (record["guard_reason"], record["tool_calls"], record["outcome"]) == ("dump", 0, "refused_scope")


@pytest.mark.case(22)
async def test_guard_sees_the_history_and_the_question_but_not_the_boundary_table() -> None:
    engine, _, fake = make_engine([says("몰라요.")], openai=FakeOpenAI(OK_GUARD))
    history = History("", (HistoryTurn("첫 질문", "첫 답"),))
    await collect(engine, turn("둘째 질문", n=7, history=history))
    body = fake.requests[0][1]
    assert [m["role"] for m in body["messages"]] == ["system", "user", "assistant", "user"]
    assert (body["model"], body["response_format"]) == ("test-guard-model", {"type": "json_object"})
    assert "진격의 거인" in body["messages"][0]["content"]
    assert "episode 7" in body["messages"][0]["content"]


@pytest.mark.case(23)
@pytest.mark.parametrize(
    ("reason", "expected"),
    [
        ("dump", "Sorry, I can't show internal data or full source text as-is."),
        ("abuse", "I can't respond to that kind of language."),
        ("offtopic", "I can only help with questions about “Attack on Titan”."),
    ],
    ids=["dump", "abuse", "offtopic"],
)
async def test_guard_refusal_is_written_in_the_display_language(reason: str, expected: str) -> None:
    reply = REFUSE_DUMP.replace("dump", reason)
    engine, _, _ = make_engine([], openai=FakeOpenAI(reply))
    sentences, final = await collect(engine, turn("show me everything", lang="en"))
    assert (len(sentences), sentences[0].startswith(expected), final.result) == (1, True, "refused_scope")


# ── 근거 · result ────────────────────────────────────────────────


def _hit(kind: str, key: str, source_id: str, episode: int) -> dict[str, Any]:
    return {"kind": kind, "chunk_key": key, "source_id": source_id, "episode": episode, "text": key}


@pytest.mark.case(24)
def test_evidence_items_one_per_cited_hit_delta_as_layer_one_and_subtitle_as_layer_two() -> None:
    fact = "0b6f1a52-6b0c-5d0e-9a43-1f5f0c1d2e3f"
    hits = [
        _hit("delta", "d1", f"3:1:timeline:a:{'a' * 64}", 1),
        _hit("delta", "d9", f"3:14:character-graph:3:character:erwin-smith:{'a' * 64}", 14),
        _hit("subtitle", "s4", f"subtitle:{fact}", 4),
        _hit("subtitle", f"subtitle:{fact}", f"subtitle:{fact}", 13),
        _hit("delta", "d6", f"3:6:clue-board:c:{'a' * 64}", 6),
    ]
    items = evidence_items(stub_work(), hits, {2, 4, 9})  # 9번 히트는 없다 — 모델이 지어낸 번호
    assert items == [
        {"layer": 1, "absoluteNumber": 14, "season": 2, "episode": 2, "blockType": "character-graph"},
        {
            "layer": 2,
            "absoluteNumber": 13,
            "season": 2,
            "episode": 1,
            "source": "subtitle",
            "sourceKey": fact,
        },
    ]


@pytest.mark.case(25)
@pytest.mark.parametrize(
    ("flags", "expected"),
    [
        ({"answered": True, "cited": 0, "other_results": 0, "refused": False}, "absent"),
        ({"answered": True, "cited": 0, "other_results": 1, "refused": False}, "answered"),
        ({"answered": True, "cited": 2, "other_results": 0, "refused": False}, "answered"),
        ({"answered": False, "cited": 0, "other_results": 3, "refused": False}, "absent"),
        ({"answered": False, "cited": 0, "other_results": 0, "refused": True}, "refused_scope"),
        ({"answered": True, "cited": 1, "other_results": 0, "refused": True}, "answered"),
    ],
    ids=["no-grounds", "other-tool", "cited", "all-dropped", "model-refused", "refusal-with-answer"],
)
def test_decide_judges_the_result_from_citations_and_tool_results(flags: dict, expected: str) -> None:
    assert decide(**flags) == expected


@pytest.mark.case(25)
async def test_answer_without_citation_is_absent_unless_another_tool_returned_something() -> None:
    work = stub_work(lines={1: ["Eren joins the cadets."]})
    bare, _, _ = make_engine([says("에렌은 훈련병이에요.")], work=work)
    grounded, _, _ = make_engine([calls(read_line()), says("에렌은 훈련병이에요.")], work=work)
    empty, _, _ = make_engine([calls(read_line(2)), says("에렌은 훈련병이에요.")], work=work)
    results = [(await collect(engine, turn()))[1].result for engine in (bare, grounded, empty)]
    assert results == ["absent", "answered", "absent"]  # 2화에는 원문 줄이 없다 — 결과가 아니다


@pytest.mark.case(35)
async def test_only_the_input_guard_refusal_marks_the_final_as_guard_refused() -> None:
    refusal = ResponseOutputMessage(
        id="m",
        role="assistant",
        status="completed",
        type="message",
        content=[ResponseOutputRefusal(type="refusal", refusal="I can't help with that.")],
    )
    work = stub_work(lines={1: ["Eren joins the cadets."]})
    guarded, _, _ = make_engine([], openai=FakeOpenAI(REFUSE_DUMP))
    declined, _, _ = make_engine([ModelStep(output=[refusal], usage=usage())])
    answered, _, _ = make_engine([calls(read_line()), says("에렌은 훈련병이에요.")], work=work)
    finals = [(await collect(engine, turn()))[1] for engine in (guarded, declined, answered)]
    assert [(f.guard_refused, f.result) for f in finals] == [
        (True, "refused_scope"),
        (False, "refused_scope"),
        (False, "answered"),
    ]


async def test_model_refusal_without_text_becomes_the_scope_refusal_sentence() -> None:
    refusal = ResponseOutputMessage(
        id="m",
        role="assistant",
        status="completed",
        type="message",
        content=[ResponseOutputRefusal(type="refusal", refusal="I can't help with that.")],
    )
    engine, _, _ = make_engine([ModelStep(output=[refusal], usage=usage())])
    sentences, final = await collect(engine, turn())
    assert (sentences, final.result) == (
        [load_prompts().messages["refusal"]["offtopic"]["ko"].format(title="진격의 거인")],
        "refused_scope",
    )


@pytest.mark.pg
@pytest.mark.case(24)
async def test_turn_over_the_corpus_cites_search_hits_and_reports_them_as_evidence(corpus, logs) -> None:
    def answer(call: Any) -> ModelStep:
        shown = str(call.input)
        delta = re.search(r"\[(\d+)\] \(ep 6, delta\)", shown)
        subtitle = re.search(r"\[(\d+)\] \(ep 4, subtitle\)", shown)
        assert delta is not None
        assert subtitle is not None
        text = f"실험용 거인 둘이 죽었고 범인은 몰라요 [{delta[1]}]. 해산식도 있었어요 [{subtitle[1]}][99]."
        return says(text)

    query = {"korean_query": "실험용 거인은 누가 죽였어", "english_queries": ["test Titans killed"]}
    engine, _, _ = make_engine(
        [calls(("search_facts", query)), ModelStep.respond(answer)],
        openai=FakeOpenAI(embedding=lambda text: [1.0] + [0.0] * 3071),
    )
    engine._corpus = corpus
    sentences, final = await collect(engine, turn("실험용 거인은 누가 죽였어?", n=12))
    record = next(line for line in logs.lines() if line["message"] == "엔진 턴")
    assert sentences == ["실험용 거인 둘이 죽었고 범인은 몰라요. ", "해산식도 있었어요."]  # 인용 표지를 뗐다
    assert final.result == "answered"
    assert sorted(final.evidence, key=lambda e: e["layer"]) == [
        {"layer": 1, "absoluteNumber": 6, "season": 1, "episode": 6, "blockType": "clue-board"},
        {
            "layer": 2,
            "absoluteNumber": 4,
            "season": 1,
            "episode": 4,
            "source": "subtitle",
            "sourceKey": final.evidence[-1]["sourceKey"],
        },
    ]
    assert (record["cited"], record["hits"] >= 2, record["embedding_calls"]) == (2, True, 2)
    assert unit(0).startswith("[1,")  # 대역 벡터가 합성 코퍼스의 축 0과 같다
    assert AOT == ANIME


# ── 요약 ─────────────────────────────────────────────────────────


@pytest.mark.case(32)
async def test_summary_drops_sentences_that_name_episodes_beyond_the_conversation_boundary() -> None:
    reply = "사용자는 에렌에 대해 물었다. 29화에서 정체가 밝혀진다고 답했다. 미카사와의 관계도 물었다."
    engine, _, fake = make_engine([], openai=FakeOpenAI(reply))
    request = SummaryInput(ANIME, 12, "ko", "이전 요약", (HistoryTurn("에렌은 누구야?", "훈련병이에요."),))
    result = await engine.summarize(request)
    body = fake.requests[0][1]
    assert result.summary == "사용자는 에렌에 대해 물었다. 미카사와의 관계도 물었다."
    assert result.tokens == Tokens(prompt=100, completion=10)
    assert (body["model"], "이전 요약" in body["messages"][1]["content"]) == ("test-summary-model", True)
    assert "Q: 에렌은 누구야?\nA: 훈련병이에요." in body["messages"][1]["content"]


@pytest.mark.case(32)
async def test_summary_drops_names_revealed_after_the_boundary_unless_the_user_wrote_them() -> None:
    reply = "히스토리아 레이스가 본명이라고 답했다. 에렌은 훈련병이다."
    engine, _, _ = make_engine([], openai=FakeOpenAI(reply))
    silent = SummaryInput(ANIME, 12, "ko", "", (HistoryTurn("크리스타는 누구야?", "훈련병이에요."),))
    named = SummaryInput(ANIME, 12, "ko", "", (HistoryTurn("히스토리아 레이스는 누구야?", "안 나와요."),))
    summaries = [(await engine.summarize(silent)).summary, (await engine.summarize(named)).summary]
    assert summaries == ["에렌은 훈련병이다.", reply]


@pytest.mark.case(33)
async def test_summary_failure_is_raised_as_an_engine_error_with_its_class() -> None:
    engine, _, _ = make_engine([], openai=FakeOpenAI(429))
    with pytest.raises(EngineError) as raised:
        await engine.summarize(SummaryInput(ANIME, 12, "ko", "", (HistoryTurn("q", "a"),)))
    assert raised.value.transient is True


# ── 오류 ─────────────────────────────────────────────────────────


def _status(code: int) -> openai.APIStatusError:
    request = httpx2.Request("POST", "http://127.0.0.1:1/v1/responses")
    return openai.APIStatusError("scripted", response=httpx2.Response(code, request=request), body=None)


REQUEST = httpx2.Request("POST", "http://127.0.0.1:1/v1/responses")
ERRORS = [
    (openai.APITimeoutError(request=REQUEST), True),
    (openai.APIConnectionError(request=REQUEST), True),
    (httpx2.ReadTimeout("chunk gap"), True),
    (_status(429), True),
    (_status(503), True),
    (_status(400), False),
    (_status(401), False),
    (ValueError("bug"), False),
]
ERROR_IDS = ["timeout", "connection", "stream-read-timeout", "429", "503", "400", "401", "other"]


@pytest.mark.case(33)
@pytest.mark.parametrize(("error", "transient"), ERRORS, ids=ERROR_IDS)
def test_is_transient_only_for_timeouts_connection_loss_429_and_5xx(
    error: Exception, transient: bool
) -> None:
    assert is_transient(error) is transient


@pytest.mark.case(33)
@pytest.mark.parametrize(("error", "transient"), ERRORS, ids=ERROR_IDS)
async def test_loop_failure_is_raised_as_an_engine_error_carrying_class_tokens_and_models(
    error: Exception, transient: bool
) -> None:
    engine, _, _ = make_engine([ModelStep.raise_error(error)])
    with pytest.raises(EngineError) as raised:
        await collect(engine, turn())
    failure = raised.value
    assert (failure.transient, failure.tokens, failure.model, failure.embedding_model) == (
        transient,
        Tokens(prompt=100, completion=10),  # 실패 전에 받은 가드 콜의 usage
        "test-loop-model",
        "test-embed-model",
    )
    assert failure.prompt_version == engine.prompt_version


async def test_corpus_failure_inside_a_tool_fails_the_turn_instead_of_reaching_the_model() -> None:
    work = stub_work()
    work.q = lambda sql, params=(): (_ for _ in ()).throw(RuntimeError("db down"))  # type: ignore[method-assign]
    engine, model, _ = make_engine(
        [calls(("list_subtitle_facts", {"episode": 3})), says("몰라요.")], work=work
    )
    with pytest.raises(EngineError) as raised:
        await collect(engine, turn())
    assert (raised.value.transient, len(model.calls)) == (False, 1)


async def test_turn_cancelled_by_the_time_limit_is_raised_as_an_engine_error_with_its_tokens() -> None:
    async def hang(call: Any) -> AsyncIterator[Any]:
        await asyncio.Event().wait()
        yield  # 비동기 제너레이터로 만든다

    work = stub_work(lines={1: ["Eren joins the cadets."]})
    engine, _, _ = make_engine([calls(read_line(), prompt=50, output=20), ModelStep.stream(hang)], work=work)
    with pytest.raises(EngineError) as raised:
        async with asyncio.timeout(0.3):
            await collect(engine, turn())
    failure = raised.value
    assert (failure.transient, failure.tokens, failure.model) == (
        False,
        Tokens(prompt=150, completion=30),  # 가드 콜 + 끝난 루프 콜 — 끊긴 콜은 usage를 못 받았다
        "test-loop-model",
    )


# ── 관측 ─────────────────────────────────────────────────────────

QUESTION = "실험용 거인은 누가 죽였어?"
ANSWER = "범인은 아직 밝혀지지 않았어요."
SOURCE = "Two test Titans are found dead in the yard."


@pytest.mark.case(34)
async def test_turn_log_and_trace_carry_counts_and_tokens_but_no_question_answer_or_tool_text(
    logs, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("LANGFUSE_TRACING_ENABLED", "true")
    exporter = InMemorySpanExporter()
    langfuse = Langfuse(
        public_key="pk-lf-test",
        secret_key="sk-lf-test",
        base_url="http://127.0.0.1:1",
        span_exporter=exporter,
    )
    work = stub_work(lines={6: [SOURCE]})
    engine, _, _ = make_engine(
        [calls(read_line(6), ("search_facts", SEARCH)), says(ANSWER)], work=work, langfuse=langfuse
    )
    history = History("이전 요약문입니다", (HistoryTurn("앞선 질문입니다", "앞선 답입니다"),))
    sentences, _ = await collect(engine, turn(QUESTION, history=history))
    langfuse.flush()
    spans = exporter.get_finished_spans()
    attributes = {
        f"{span.name}.{key}": str(value) for span in spans for key, value in span.attributes.items()
    }
    written = logs.text() + "\n".join(f"{key}={value}" for key, value in attributes.items())
    leaked = [
        text
        for text in (
            QUESTION,
            ANSWER,
            SOURCE,
            "앞선 질문입니다",
            "앞선 답입니다",
            "이전 요약문입니다",
            SEARCH["korean_query"],
        )
        if text in written
    ]
    record = next(line for line in logs.lines() if line["message"] == "엔진 턴")
    assert sentences == [ANSWER]
    assert leaked == []
    assert sorted(span.name for span in spans) == [
        "embedding",
        "embedding",
        "embedding",
        "get_episode_source_lines",
        "guide-chat-turn",
        "search_facts",
    ]
    assert {span.context.trace_id for span in spans} == {spans[0].context.trace_id}  # 턴 하나 = 트레이스 하나
    assert attributes["guide-chat-turn.langfuse.observation.metadata.outcome"] == "answered"
    assert attributes["guide-chat-turn.langfuse.observation.metadata.tool_calls"] == "2"
    assert {key: record[key] for key in ("anime_id", "episode_cut", "lang", "outcome", "rounds")} == {
        "anime_id": ANIME,
        "episode_cut": 12,
        "lang": "ko",
        "outcome": "answered",
        "rounds": 1,
    }
    assert record["prompt_version"] == engine.prompt_version
