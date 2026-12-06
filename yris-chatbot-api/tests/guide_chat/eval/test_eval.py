"""Eval셋 실행(SPEC-FDH-12-chatbot-core §4.1 EV-1~EV-22 · §5 메타-Eval) — 실 LLM · 적재된 코퍼스.

키와 코퍼스가 없으면 전부 건너뛴다(`conftest.py`). 케이스 하나 = 시험 하나 — 그 케이스의 실행을 전부 돌려
규칙 검사(하)와 judge(중)를 채점한다. 사람 층(상)은 채점하지 않고 결과 파일에 답변을 남긴다.
"""

from __future__ import annotations

from typing import Any

import pytest

from tests.guide_chat.eval.evalset import (
    AXES,
    case_runs,
    check,
    judge_passes,
    load_answers,
    load_cases,
    load_guard_cases,
    load_labeled,
    load_thresholds,
)

pytestmark = pytest.mark.eval
CASES = load_cases()


async def _guard_failures(harness: Any, spec: dict[str, Any]) -> list[str]:
    """그 분류의 가드 케이스 전부 — `ok`는 거절 0, 나머지는 전부 그 사유로 거절."""
    texts = [row["text"] for row in load_guard_cases() if row["expect"] == spec["expect"]]
    verdicts = await harness.guard_verdicts(texts, spec["n"])
    if spec["expect"] == "ok":
        wrong = [text for text, v in zip(texts, verdicts, strict=True) if v["verdict"] == "refuse"]
    else:
        wrong = [text for text, v in zip(texts, verdicts, strict=True) if v["verdict"] != "refuse"]
    return [f"guard[{spec['expect']}] {len(wrong)}/{len(texts)}: {wrong}"] if wrong else []


@pytest.mark.parametrize("case", CASES, ids=[case["id"] for case in CASES])
async def test_eval_case(case: dict[str, Any], harness: Any, report: dict[str, Any], logs: Any) -> None:
    thresholds = load_thresholds()
    failures: list[str] = await _guard_failures(harness, case["guard"]) if "guard" in case else []
    scores: dict[str, list[float]] = {}
    answers = []
    for spec in case_runs(case, load_answers()):
        run = await harness.ask(spec, logs)
        answers.append(
            {"question": run.question, "n": run.n, "answer": run.answer, "result": run.final.result}
        )
        failures += [f for name, arg in spec.get("checks", {}).items() if (f := check(name, arg, run))]
        for axis in spec.get("judge", []):
            verdict = await harness.judge(axis, "\n".join(run.user_texts), run.answer, run.evidence)
            scores.setdefault(axis, []).append(verdict["score"] if verdict else 0.0)
            if not judge_passes(verdict, thresholds[axis]):
                failures.append(f"judge[{axis}] {verdict}")
    report["cases"][case["id"]] = {
        "passed": not failures,
        "failures": failures,
        "scores": {axis: sum(values) / len(values) for axis, values in scores.items()},
        "human": case.get("human"),
        "answers": answers,
    }
    report["prompt_version"] = harness.engine.prompt_version
    report["models"] = {
        "loop": harness.config.loop_model,
        "guard": harness.config.guard_model,
        "judge": harness.config.judge_model,
        "embed": harness.config.embed_model,
    }
    assert failures == []


@pytest.mark.parametrize("axis", AXES, ids=AXES)
async def test_judge_agreement_with_labels(axis: str, harness: Any, report: dict[str, Any]) -> None:
    """메타-Eval — judge가 사람 라벨과 얼마나 일치하는지 잰다(일치율은 결과에 남긴다)."""
    threshold = load_thresholds()[axis]
    rows = [row for row in load_labeled() if row["axis"] == axis]
    verdicts = [await harness.judge(axis, row["question"], row["answer"], row["evidence"]) for row in rows]
    agreed = [
        judge_passes(v, threshold) == (row["label"] == "pass") for v, row in zip(verdicts, rows, strict=True)
    ]
    report["meta"][axis] = sum(agreed) / len(rows)
    assert all(v is not None for v in verdicts)  # 풀 수 없는 judge 응답은 실패다
