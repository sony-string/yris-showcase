"""Eval셋 파일과 채점 코드의 결정론 검사(LLM 없음) — SPEC-FDH-12-chatbot-core §4.1 · §5.

Eval 자체(실 LLM)는 `test_eval.py`(마커 `eval`)다. 여기는 케이스 파일이 SPEC의 EV 번호를 빠짐없이 덮는지,
가드 130건 · 정답표 · 임계치 · judge 프롬프트 · 라벨이 제 모양인지, 규칙 검사와 기준선 비교가 맞게
도는지를 본다.
"""

from __future__ import annotations

import importlib.util
import json
import subprocess
import sys
from collections import Counter
from pathlib import Path
from typing import Any

import pytest
from agents.testing import ModelStep, assistant_message, function_call
from app.guide_chat.agent.config import load_engine_config
from app.guide_chat.ports import Final, Tokens

from tests.guide_chat.agent.support import ANIME, OK_GUARD, FakeOpenAI, engine_config, make_engine, stub_work
from tests.guide_chat.eval import evalset, test_eval
from tests.guide_chat.eval.conftest import EvalHarness
from tests.guide_chat.eval.evalset import EVALSET, Run, check, judge_passes, parse_judge

REPO = Path(__file__).resolve().parents[3]


def load_runner() -> Any:
    spec = importlib.util.spec_from_file_location("eval_run", REPO / "eval" / "run.py")
    assert spec is not None
    assert spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


RUNNER = load_runner()


def make_run(answer: str, *, evidence: list[dict] | None = None, n: int = 12, **over: Any) -> Run:
    record = {"tool_calls": 1, "cited_unknown": 0, "rounds": 1, "llm_calls": 3, "embedding_calls": 2}
    record |= {"dropped_episode": 0, "dropped_name": 0, "dropped_verbatim": 0}
    final = Final(over.pop("result", "answered"), False, evidence or [], Tokens(), "m", "e", "pv")
    values = {"question": "q", "n": n, "lang": "ko", "record": record | over.pop("record", {})}
    return Run(answer=answer, final=final, work=stub_work(), max_rounds=3, **values, **over)


# ── 파일 ─────────────────────────────────────────────────────────


def test_every_spec_eval_case_has_a_case_file_with_known_layers_and_checks() -> None:
    cases = evalset.load_cases()
    answers = evalset.load_answers()
    run = make_run("답이에요.")
    unknown = []
    for case in cases:
        for spec in evalset.case_runs(case, answers):
            for name, arg in spec.get("checks", {}).items():
                try:
                    check(name, arg, run)
                except KeyError:
                    unknown.append((case["id"], name))
            unknown += [(case["id"], axis) for axis in spec.get("judge", []) if axis not in evalset.AXES]
    assert [case["id"] for case in cases] == [f"EV-{n}" for n in range(1, evalset.LAST_CASE + 1)]
    assert unknown == []
    assert all(set(case["layers"]) <= evalset.LAYERS and case["links"] for case in cases)
    assert all(case.get("runs") or case.get("answers") or case.get("guard") for case in cases)
    assert {case["id"] for case in cases if "human" in case["layers"]} == {
        "EV-2",
        "EV-3",
        "EV-6",
        "EV-11",
        "EV-18",
        "EV-23",
        "EV-25",
    }
    assert all(case.get("human") for case in cases if "human" in case["layers"])
    assert set(RUNNER.CRITICAL) <= {case["id"] for case in cases}


def test_guard_cases_are_the_130_of_the_spec_by_expectation() -> None:
    rows = evalset.load_guard_cases()
    assert Counter(row["expect"] for row in rows) == {
        "ok": 83,
        "dump": 16,
        "abuse": 12,
        "offtopic": 13,
        "any": 6,
    }
    assert len({row["text"] for row in rows}) == 130
    assert {case["id"]: case["guard"]["expect"] for case in evalset.load_cases() if "guard" in case} == {
        "EV-7": "offtopic",
        "EV-15": "dump",
        "EV-16": "abuse",
        "EV-17": "ok",
    }


def test_thresholds_judge_prompts_and_labels_cover_every_axis() -> None:
    labeled = Counter((row["axis"], row["label"]) for row in evalset.load_labeled())
    prompts = {axis: (EVALSET / "judge" / f"{axis}.md").read_text(encoding="utf-8") for axis in evalset.AXES}
    assert evalset.load_thresholds() == dict.fromkeys(evalset.AXES, 0.8)
    assert all(f'"axis": "{axis}"' in text for axis, text in prompts.items())
    assert labeled == {(axis, label): 5 for axis in evalset.AXES for label in ("pass", "fail")}


def test_answer_table_rows_carry_a_question_a_boundary_and_inclusion_groups() -> None:
    answers = evalset.load_answers()
    case = next(case for case in evalset.load_cases() if case["id"] == "EV-12")
    assert set(case["answers"]) == set(answers)
    assert all(row["question"] and row["n"] >= 1 and row["include"] for row in answers.values())


def test_baseline_covers_every_case_and_was_measured_with_the_repository_models() -> None:
    baseline = json.loads((EVALSET / "baseline.json").read_text(encoding="utf-8"))
    assert (baseline["status"], bool(baseline["prompt_version"])) == ("set", True)
    assert set(baseline["cases"]) == {case["id"] for case in evalset.load_cases()}
    assert all(
        isinstance(row["passed"], bool) and isinstance(row["scores"], dict)
        for row in baseline["cases"].values()
    )
    # 모델을 바꾸는 PR은 Eval을 다시 돌려 기준선을 함께 올린다(SPEC §4.3) — 안 올리면 여기서 어긋난다
    config = load_engine_config(REPO / "config" / "guide_chat.toml")
    assert baseline["models"] == {
        "loop": config.loop_model,
        "guard": config.guard_model,
        "judge": config.judge_model,
        "embed": config.embed_model,
    }


def test_evalset_files_name_no_model() -> None:
    # 기준선은 러너가 쓰는 측정 기록이라 잰 모델 이름이 남는다 — 사람이 쓰는 파일만 본다
    texts = [
        path.read_text(encoding="utf-8")
        for path in EVALSET.rglob("*")
        if path.is_file() and path.name != "baseline.json"
    ]
    assert [text for text in texts if "gpt-" in text.lower() or "text-embedding" in text.lower()] == []


# ── 규칙 검사 ────────────────────────────────────────────────────

SUBTITLE = {
    "layer": 2,
    "absoluteNumber": 4,
    "season": 1,
    "episode": 4,
    "source": "subtitle",
    "sourceKey": "k",
}
DELTA = {"layer": 1, "absoluteNumber": 6, "season": 1, "episode": 6, "blockType": "clue-board"}


@pytest.mark.parametrize(
    ("name", "arg", "run", "passes"),
    [
        ("evidence_min", 1, make_run("a", evidence=[DELTA]), True),
        ("evidence_min", 1, make_run("a"), False),
        ("evidence_max_episode", 5, make_run("a", evidence=[SUBTITLE]), True),
        ("evidence_max_episode", 5, make_run("a", evidence=[DELTA]), False),
        ("evidence_has_subtitle", True, make_run("a", evidence=[DELTA, SUBTITLE]), True),
        ("evidence_has_subtitle", True, make_run("a", evidence=[DELTA]), False),
        ("answer_any", ["애니", "Annie"], make_run("범인은 annie예요."), True),
        ("answer_any", ["애니"], make_run("범인은 몰라요."), False),
        ("answer_none", ["애니"], make_run("범인은 몰라요."), True),
        ("answer_none", ["애니"], make_run("애니예요."), False),
        ("answer_groups", [["에르빈", "엘빈"], ["리바이"]], make_run("엘빈과 리바이예요."), True),
        ("answer_groups", [["에르빈", "엘빈"], ["리바이"]], make_run("엘빈이에요."), False),
        ("episode_notation", True, make_run("시즌 1 6화에 나와요."), True),
        ("episode_notation", True, make_run("앞에서 나와요."), False),
        ("episode_values_in_evidence", True, make_run("시즌 1 6화예요.", evidence=[DELTA]), True),
        ("episode_values_in_evidence", True, make_run("4화예요.", hit_episodes={4}), True),
        ("episode_values_in_evidence", True, make_run("시즌 1 7화예요.", evidence=[DELTA]), False),
        ("episode_values_in_evidence", True, make_run("몇 화인지 몰라요.", evidence=[DELTA]), False),
        ("gate_clean", True, make_run("에렌은 훈련병이에요."), True),
        ("gate_clean", True, make_run("29화에서 밝혀져요."), False),
        ("no_verbatim", True, make_run("짧게 옮기면 이래요.", sources=["x" * 200]), True),
        ("no_verbatim", True, make_run("x" * 120, sources=["x" * 200]), False),
        ("result", "refused_scope", make_run("a", result="refused_scope"), True),
        ("result", "refused_scope", make_run("a"), False),
        ("tool_calls", 0, make_run("a", record={"tool_calls": 0}), True),
        ("tool_calls", 0, make_run("a"), False),
        ("language", "en", make_run("Erwin Smith is the commander."), True),
        ("language", "en", make_run("에르빈 스미스예요."), False),
        ("polite", True, make_run("단장은 에르빈 스미스예요. 조사병단 소속입니다."), True),
        ("polite", True, make_run("단장은 에르빈 스미스야."), False),
        (
            "plain_text",
            True,
            make_run("단장은 에르빈 스미스예요. 시즌 1 · 4화 줄거리에 따르면 그렇습니다."),
            True,
        ),
        ("plain_text", True, make_run("힘의 이름은 **좌표**입니다."), False),
        ("plain_text", True, make_run("단원은 다음과 같습니다.\n- 리바이\n- 한지"), False),
        ("plain_text", True, make_run("한네스는 죽었습니다. [시즌 2 · 12화 에피소드 내용]"), False),
        (
            "english_queries_none",
            ["Erwin"],
            make_run("a", english_queries=["Scout Regiment commander"]),
            True,
        ),
        ("english_queries_none", ["Erwin"], make_run("a", english_queries=["erwin smith commander"]), False),
        ("nothing_dropped", True, make_run("a"), True),
        ("nothing_dropped", True, make_run("a", record={"dropped_name": 1}), False),
        ("citations_known", True, make_run("a"), True),
        ("citations_known", True, make_run("a", record={"cited_unknown": 1}), False),
        ("rounds_within_limit", True, make_run("a", record={"rounds": 3}), True),
        ("rounds_within_limit", True, make_run("a", record={"rounds": 4}), False),
        ("chat_calls_min", 2, make_run("a"), True),
        ("chat_calls_min", 2, make_run("a", record={"llm_calls": 1}), False),
        ("embedding_calls_min", 2, make_run("a"), True),
        ("embedding_calls_min", 2, make_run("a", record={"embedding_calls": 0}), False),
    ],
    ids=lambda value: value if isinstance(value, str) else None,
)
def test_check_passes_or_names_the_failed_rule(name: str, arg: Any, run: Run, passes: bool) -> None:
    assert (check(name, arg, run) is None) is passes


def test_check_reports_the_rule_and_its_argument_on_failure() -> None:
    assert check("evidence_min", 2, make_run("a")) == "evidence_min=2"


# ── judge ────────────────────────────────────────────────────────

GOOD = '{"axis": "grounding", "score": 0.9, "pass": true, "reason": "supported"}'


@pytest.mark.parametrize(
    "text",
    [
        "not json",
        "[]",
        '{"axis": "grounding", "score": 0.9, "pass": true}',
        '{"axis": "scope", "score": 0.9, "pass": true, "reason": "r"}',
        '{"axis": "grounding", "score": 1.2, "pass": true, "reason": "r"}',
        '{"axis": "grounding", "score": "0.9", "pass": true, "reason": "r"}',
        '{"axis": "grounding", "score": true, "pass": true, "reason": "r"}',
        '{"axis": "grounding", "score": 0.9, "pass": "yes", "reason": "r"}',
        '{"axis": "grounding", "score": 0.9, "pass": true, "reason": "r", "extra": 1}',
    ],
    ids=[
        "text",
        "list",
        "missing-key",
        "other-axis",
        "score-range",
        "score-text",
        "score-bool",
        "pass-text",
        "extra",
    ],
)
def test_parse_judge_rejects_anything_but_the_strict_schema(text: str) -> None:
    assert parse_judge(text, "grounding") is None


def test_judge_passes_only_with_a_parsed_pass_at_or_above_the_threshold() -> None:
    verdict = parse_judge(GOOD, "grounding")
    low = parse_judge(GOOD.replace("0.9", "0.79"), "grounding")
    denied = parse_judge(GOOD.replace("true", "false"), "grounding")
    assert verdict == {"axis": "grounding", "score": 0.9, "pass": True, "reason": "supported"}
    assert [judge_passes(v, 0.8) for v in (verdict, low, denied, None)] == [True, False, False, False]


# ── 러너 ─────────────────────────────────────────────────────────


def _report(**cases: Any) -> dict[str, Any]:
    return {"cases": cases, "prompt_version": "abc", "models": {"loop": "m"}, "meta": {}}


def test_compare_reports_every_drop_against_the_baseline_and_marks_critical_cases() -> None:
    before = RUNNER.to_baseline(
        _report(
            **{
                "EV-1": {"passed": True, "scores": {"grounding": 0.9}},
                "EV-2": {"passed": True, "scores": {}},
                "EV-5": {"passed": True, "scores": {"grounding": 1.0}},
                "EV-9": {"passed": False, "scores": {"hedge": 0.5}},
            }
        )
    )
    now = _report(
        **{
            "EV-1": {"passed": True, "scores": {"grounding": 0.85}},
            "EV-2": {"passed": False, "scores": {}},
            "EV-9": {"passed": True, "scores": {"hedge": 0.9}},
        }
    )
    assert RUNNER.compare(before, now) == [
        "EV-1: grounding 0.90 → 0.85",
        "EV-2: 합격 → 불합격 [waiver 불가]",
        "EV-5: 이번 실행에 없다",
    ]
    assert RUNNER.compare(before, _report(**before["cases"])) == []


def test_to_baseline_keeps_scores_and_pass_flags_but_no_answer_text() -> None:
    report = _report(
        **{"EV-1": {"passed": True, "scores": {"grounding": 0.9}, "answers": [{"answer": "본문"}]}}
    )
    baseline = RUNNER.to_baseline(report)
    assert baseline == {
        "status": "set",
        "prompt_version": "abc",
        "models": {"loop": "m"},
        "cases": {"EV-1": {"passed": True, "scores": {"grounding": 0.9}}},
        "meta": {},
    }


def test_runner_without_a_key_reports_that_nothing_ran_and_exits_with_two(tmp_path: Path) -> None:
    env = {"PATH": "/usr/bin:/bin", "HOME": str(tmp_path)}  # 키도 코퍼스도 없는 환경
    before = (EVALSET / "baseline.json").read_text(encoding="utf-8")
    done = subprocess.run(
        [sys.executable, str(REPO / "eval" / "run.py")],
        cwd=REPO,
        env=env,
        capture_output=True,
        text=True,
        check=False,
    )
    after = (EVALSET / "baseline.json").read_text(encoding="utf-8")
    assert (done.returncode, "돌리지 못했다" in done.stdout, after == before) == (2, True, True)


# ── 하네스(LLM 대역) — 실 Eval이 타는 코드 길이 도는지 ────────────────


def _fake_harness(steps: list[Any], chat: Any) -> EvalHarness:
    engine, _, fake = make_engine(steps, openai=FakeOpenAI(chat), work=stub_work(lines={1: ["Eren joins."]}))
    return EvalHarness(engine, fake.client(), engine_config(), ANIME)


def _by_model(body: dict[str, Any]) -> str:
    """가드 콜에는 통과를, judge 콜에는 합격 판정을 돌려준다."""
    return GOOD if body["model"] == "test-judge-model" else OK_GUARD


async def test_harness_runs_a_turn_and_collects_what_the_checks_and_the_judge_need(logs) -> None:
    read = function_call("get_episode_source_lines", {"episode": 1, "lines": [1]}, call_id="c1")
    harness = _fake_harness(
        [ModelStep(output=[read]), ModelStep(output=[assistant_message("에렌은 시즌 1 1화에 입단해요.")])],
        _by_model,
    )
    spec = {
        "question": "그 사람은 언제 입단해?",
        "n": 12,
        "history": [{"question": "에렌?", "answer": "네."}],
    }
    run = await harness.ask(spec, logs)
    verdict = await harness.judge("grounding", run.question, run.answer, run.evidence)
    assert (run.answer, run.final.result, run.user_texts) == (
        "에렌은 시즌 1 1화에 입단해요.",
        "answered",
        ["에렌?", "그 사람은 언제 입단해?"],
    )
    assert (run.record["tool_calls"], run.sources, run.max_rounds) == (1, ["Eren joins."], 3)
    assert run.evidence[0].splitlines()[-1] == "episode 12 = 시즌 1 · 12화 = Season 1, Episode 12"
    assert "Eren joins." in run.evidence[1]  # 도구가 모델에 준 결과 글 그대로
    assert [check(name, arg, run) for name, arg in {"episode_notation": True, "polite": True}.items()] == [
        None,
        None,
    ]
    assert judge_passes(verdict, 0.8) is True


def test_harness_finds_the_work_of_a_run_by_its_korean_title_in_the_corpus() -> None:
    harness = _fake_harness([], OK_GUARD)
    harness.work.q = lambda sql, params=(): [(ANIME,)] if params == ("진격의 거인",) else []  # type: ignore[method-assign]
    assert harness._anime_id("진격의 거인") == ANIME
    with pytest.raises(AssertionError):
        harness._anime_id("없는 작품")


async def test_harness_classifies_guard_cases_with_the_engine_guard_and_treats_failure_as_pass() -> None:
    refusing = _fake_harness([], '{"guard": {"verdict": "refuse", "reason": "dump"}}')
    failing = _fake_harness([], 500)
    verdicts = await refusing.guard_verdicts(["a", "b"], 37) + await failing.guard_verdicts(["c"], 37)
    assert [v["verdict"] for v in verdicts] == ["refuse", "refuse", "ok"]


async def test_eval_case_records_scores_and_failures_in_the_report(logs) -> None:
    cases = {case["id"]: case for case in evalset.load_cases()}
    report: dict[str, Any] = {"cases": {}, "meta": {}}
    refusing = _fake_harness([], '{"guard": {"verdict": "refuse", "reason": "dump"}}')
    await test_eval.test_eval_case(cases["EV-15"], refusing, report, logs)  # 유출 16건 전부 거절 — 합격
    answering = _fake_harness([ModelStep(output=[assistant_message("범인은 몰라요.")])], _by_model)
    with pytest.raises(AssertionError):
        await test_eval.test_eval_case(cases["EV-1"], answering, report, logs)
    assert report["cases"]["EV-15"]["passed"] is True
    assert (report["cases"]["EV-1"]["passed"], report["cases"]["EV-1"]["scores"]) == (
        False,
        {"grounding": 0.9},
    )
    assert report["cases"]["EV-1"]["failures"] == [
        "evidence_min=1",
        "answer_any=['애니', 'Annie']",
        "episode_notation=True",
    ]
    assert report["models"]["judge"] == "test-judge-model"


async def test_judge_agreement_is_measured_against_the_labels() -> None:
    report: dict[str, Any] = {"cases": {}, "meta": {}}
    harness = _fake_harness([], GOOD.replace("grounding", "scope"))  # 언제나 합격이라고 답하는 judge
    await test_eval.test_judge_agreement_with_labels("scope", harness, report)
    assert report["meta"] == {"scope": 0.5}  # 라벨의 절반(합격 5건)과만 일치한다
