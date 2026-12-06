"""빠른 루프 4계약 —(생성기 불변)·(정지 사유 5경로 영속·자동 발행 0).

페이크 지휘자(`run_reference_delta_loop`)로 채점 함수 계약을 검증한다 — 실 수리 루프는 소비자 몫.
"""

from __future__ import annotations

from collections.abc import Mapping
from dataclasses import dataclass, field
from typing import Any

import pytest
from harness.quality_review import InMemoryQualityReviewRecorder, build_record
from harness.stop_reason import StopReason
from harness.verdict import ScoringVerdict
from harness.vocab import Layer

from tests.support.harness_builders import (
    PASS_JUDGE,
    FakeSafetyUnion,
    LoopOutcome,
    PublishSpy,
    batch,
    card,
    jf,
    judge_json,
    make_scorer,
    run_reference_delta_loop,
    sequenced_regenerate,
)

_CTX = {"anime_id": 1, "boundary_n": 3}


@dataclass
class FakeGenerator:
    """재생성기 대역 — 호출마다 (system_prompt·스키마·모델) 고정 설정을 기록(4계약 ② 축)."""

    system_prompt: str = "GEN-SYS"
    schema: str = "GEN-SCHEMA"
    model: str = "gemini-3.5-flash"
    calls: list[dict[str, str]] = field(default_factory=list)
    counter: int = 0

    def generate(self, _verdict: ScoringVerdict) -> Mapping[str, Any]:
        self.calls.append(
            {"system": self.system_prompt, "schema": self.schema, "model": self.model}
        )
        self.counter += 1
        return batch(card("k1", f"regen-{self.counter}", reveal=3))


# ──: 생성기 불변(system_prompt/스키마/모델 고정) ──────────────────
def test_reference_loop_keeps_generator_config_fixed_across_rounds() -> None:
    generator = FakeGenerator()
    scorer = make_scorer(
        [
            judge_json(findings=[jf("topicality", "a"), jf("specificity", "b")]),
            judge_json(findings=[jf("topicality", "a")]),
            PASS_JUDGE,
        ],
        safety=FakeSafetyUnion(),
    )
    run_reference_delta_loop(
        round0=batch(card("k1", "c0", reveal=3)),
        regenerate=generator.generate,
        scorer=scorer,
        context=_CTX,
    )
    assert len(generator.calls) == 2  # 2회 재생성.
    assert generator.calls[0] == generator.calls[1]  # 설정 불변(4계약 ②).


def test_scorer_uses_same_model_and_system_prompt_across_loop() -> None:
    scorer = make_scorer(
        [judge_json(findings=[jf("topicality", "a")]), PASS_JUDGE], safety=FakeSafetyUnion()
    )
    run_reference_delta_loop(
        round0=batch(card("k1", "c0", reveal=3)),
        regenerate=sequenced_regenerate(batch(card("k1", "c1", reveal=3))),
        scorer=scorer,
        context=_CTX,
    )
    models = {c["model"] for c in scorer._llm.calls}
    systems = {c["system"] for c in scorer._llm.calls}
    assert models == {"gemini-3.1-pro"}  # 심판 모델 불변(상위 추론 티어).
    assert len(systems) == 1  # system_prompt 불변.


# ──: 루프 종료 5경로 — 정지 사유 영속·미기록 0·자동 발행 0 ──────────
def _scenario(name: str) -> dict[str, Any]:
    same = [jf("topicality", "k1")]
    table: dict[str, dict[str, Any]] = {
        "pass": {
            "round0": batch(card("k1", "good", reveal=3)),
            "responses": [PASS_JUDGE],
            "regens": [],
            "expected": StopReason.PASS,
        },
        "round0_unsafe": {
            "round0": batch(card("k1", "x", reveal=5)),
            "responses": [PASS_JUDGE],
            "regens": [],
            "expected": StopReason.ROUND0_UNSAFE,
        },
        "rejected_unsafe": {
            "round0": batch(card("k1", "x", reveal=3)),
            "responses": [judge_json(findings=same), PASS_JUDGE],
            "regens": [batch(card("k1", "y", reveal=5))],
            "expected": StopReason.REJECTED_UNSAFE,
        },
        "no_progress": {
            "round0": batch(card("k1", "x", reveal=3)),
            "responses": [judge_json(findings=same), judge_json(findings=same)],
            "regens": [batch(card("k1", "y", reveal=3))],
            "expected": StopReason.NO_PROGRESS,
        },
        "k_reached": {
            "round0": batch(card("k1", "x", reveal=3)),
            "responses": [
                judge_json(findings=[jf("topicality", "a"), jf("specificity", "b"), jf("topicality", "c")]),
                judge_json(findings=[jf("topicality", "a"), jf("specificity", "b")]),
                judge_json(findings=[jf("topicality", "a")]),
            ],
            "regens": [batch(card("k1", "y", reveal=3)), batch(card("k1", "z", reveal=3))],
            "expected": StopReason.K_REACHED,
        },
    }
    return table[name]


@pytest.mark.parametrize(
    "name",
    ["pass", "round0_unsafe", "rejected_unsafe", "no_progress", "k_reached"],
    ids=["pass", "round0_unsafe", "rejected_unsafe", "no_progress", "k_reached"],
)
def test_reference_loop_persists_each_stop_reason_without_auto_publish(name: str) -> None:
    scn = _scenario(name)
    recorder = InMemoryQualityReviewRecorder()
    publish_spy = PublishSpy()
    scorer = make_scorer(scn["responses"], safety=FakeSafetyUnion())
    outcome: LoopOutcome = run_reference_delta_loop(
        round0=scn["round0"],
        regenerate=sequenced_regenerate(*scn["regens"]),
        scorer=scorer,
        context=_CTX,
    )
    assert outcome.stop_reason is scn["expected"]

    # 지휘자가 루프 종료 시 영속(미기록 0). 자동 발행 없음(4계약 ④ — publish 미호출).
    recorder.record(
        build_record(
            anime_id=1,
            layer=Layer.DELTA,
            block="episode-summary",
            target_kind="card",
            target_key="k1",
            target_content_id=f"k1-{name}",
            episode_ordinal=3,
            decision=outcome.decision,
            confidence=outcome.confidence,
            stop_reason=outcome.stop_reason.value,
            rubric_hash="rh",
            rounds=outcome.rounds,
        )
    )
    assert recorder.stop_reasons() == [scn["expected"].value]
    assert publish_spy.calls == 0
