"""delta층 수리 루프(K=2) 지휘 — 정지 사유 5종 규칙(계약, 통합 시 치환).

대상: `pipeline.extract.repair.run_delta_repair_loop`. 채점 함수·안전 검사는 고정 판정
픽스처(병렬 작업 — 로컬 Protocol). 지휘자(extract)가 정지 사유를 결정하는 값별 규칙만 단정한다.
"""

from __future__ import annotations

from pipeline.extract.grounding import GroundingOutcome
from pipeline.extract.repair import Decision, StopReason, run_delta_repair_loop

from tests.support.extract_builders import (
    SequencedScorer,
    always_safe,
    always_unsafe,
    finding,
    unjudged_verdict,
    verdict,
)


def _outcome(tag: int) -> GroundingOutcome:
    # 내용은 무관(scorer/safety fake가 outcome을 안 본다) — final 식별용 태그만 라인으로.
    from pipeline.extract.delta import LineCitation

    return GroundingOutcome(grounded=(), reasoning_citations=(LineCitation(line=tag),))


def _regenerate(*outcomes):
    queue = list(outcomes)

    def _regen(_verdict, _current):
        return queue.pop(0)

    return _regen


def test_repair_loop_pass_at_round0() -> None:
    result = run_delta_repair_loop(
        round0=_outcome(0),
        regenerate=_regenerate(),
        scorer=SequencedScorer(verdicts=[verdict("pass")]),
        safety_check=always_safe,
    )
    assert result.stop_reason is StopReason.PASS
    assert result.decision is Decision.PASS
    assert result.rounds == 0


def test_repair_loop_pass_after_one_regeneration() -> None:
    result = run_delta_repair_loop(
        round0=_outcome(0),
        regenerate=_regenerate(_outcome(1)),
        scorer=SequencedScorer(
            verdicts=[verdict("fail", findings=[finding("topicality", "k1")]), verdict("pass")]
        ),
        safety_check=always_safe,
    )
    assert result.stop_reason is StopReason.PASS
    assert result.rounds == 1
    assert result.final.reasoning_citations[0].line == 1  # 재생성 산출이 final.


def test_repair_loop_round0_unsafe_stops_without_repair() -> None:
    result = run_delta_repair_loop(
        round0=_outcome(0),
        regenerate=_regenerate(),
        scorer=SequencedScorer(verdicts=[verdict("pass")]),
        safety_check=always_unsafe,
    )
    assert result.stop_reason is StopReason.ROUND0_UNSAFE
    assert result.rounds == 0


def test_repair_loop_rejected_unsafe_on_regenerated_candidate() -> None:
    # round0 안전·불합격 → 재생성분이 안전 검사 실패 → 그 라운드 정지(직전 안전 산출 유지).
    safe_calls = {"n": 0}

    def _safety(_outcome) -> bool:
        safe_calls["n"] += 1
        return safe_calls["n"] == 1  # round0만 안전, 재생성분은 불안전.

    result = run_delta_repair_loop(
        round0=_outcome(0),
        regenerate=_regenerate(_outcome(1)),
        scorer=SequencedScorer(verdicts=[verdict("fail", findings=[finding("c", "k")])]),
        safety_check=_safety,
    )
    assert result.stop_reason is StopReason.REJECTED_UNSAFE
    assert result.rounds == 1
    assert result.final.reasoning_citations[0].line == 0  # 직전 안전 산출(round0) 유지.


def test_repair_loop_no_progress_when_findings_do_not_shrink() -> None:
    same = [finding("topicality", "k1"), finding("specificity", "k2")]
    result = run_delta_repair_loop(
        round0=_outcome(0),
        regenerate=_regenerate(_outcome(1)),
        scorer=SequencedScorer(verdicts=[verdict("fail", findings=same), verdict("fail", findings=same)]),
        safety_check=always_safe,
    )
    assert result.stop_reason is StopReason.NO_PROGRESS
    assert result.rounds == 1
    # 정체의 **사유**가 결과에 실린다 — 지적 목록을 떨어뜨리면 기록에 "줄지 않았다"만 남는다.
    assert [f.criterion for f in result.findings] == ["topicality", "specificity"]


def test_repair_loop_k_reached_when_exhausted_with_progress() -> None:
    result = run_delta_repair_loop(
        round0=_outcome(0),
        regenerate=_regenerate(_outcome(1), _outcome(2)),
        scorer=SequencedScorer(
            verdicts=[
                verdict("fail", findings=[finding("a", "k1"), finding("b", "k2")]),
                verdict("fail", findings=[finding("a", "k1")]),  # progress (subset)
                verdict("fail", findings=[]),  # progress (empty subset), but k exhausted
            ]
        ),
        safety_check=always_safe,
        k=2,
    )
    assert result.stop_reason is StopReason.K_REACHED
    assert result.rounds == 2


def test_repair_loop_publishes_round_numbers_on_the_observation_channel() -> None:
    """재생성·재채점이 라운드 좌표를 싣는다 — 관측이 루프 왕복을 유닛 컨테이너에서 되접는 축."""
    from observability.trace import current_loop_round, set_current_loop_round

    seen: list[int | None] = []

    def _regen_capture(_verdict, _current):
        seen.append(current_loop_round())
        return _outcome(1)

    set_current_loop_round(0)  # 지휘자(extract_block)가 첫 생성 전에 세팅하는 값의 모사.
    try:
        run_delta_repair_loop(
            round0=_outcome(0),
            regenerate=_regen_capture,
            scorer=SequencedScorer(
                verdicts=[verdict("fail", findings=[finding("topicality", "k1")]), verdict("pass")]
            ),
            safety_check=always_safe,
        )
    finally:
        set_current_loop_round(None)
    assert seen == [1]  # 첫 재생성 = 라운드 1(라운드 0은 루프 밖 첫 생성)


def test_repair_loop_passes_the_judged_output_to_each_regeneration() -> None:
    """재생성 콜백은 (직전 심판, 그 심판이 채점한 직전 산출)을 받는다 — critique-and-revise 입력 계약."""
    received: list[GroundingOutcome] = []

    def _regen(_verdict, current):
        received.append(current)
        return _outcome(len(received))

    run_delta_repair_loop(
        round0=_outcome(0),
        regenerate=_regen,
        scorer=SequencedScorer(
            verdicts=[
                verdict("fail", findings=[finding("a", "k1"), finding("b", "k2")]),
                verdict("fail", findings=[finding("a", "k1")]),  # progress → 2차 재생성 진입
                verdict("pass"),
            ]
        ),
        safety_check=always_safe,
    )
    # 1차 재생성은 round0을, 2차 재생성은 1차 재생성 산출을 받는다(심판·산출 쌍 정합).
    assert [o.reasoning_citations[0].line for o in received] == [0, 1]


def test_render_previous_output_serializes_grounded_deltas_with_card_keys() -> None:
    """직전 산출 렌더 — 채점 카드 키 어휘(entity_kind:name)·delta 성격·근거 라인·payload 순 직렬화."""
    from pipeline.extract.delta import LineCitation
    from pipeline.extract.grounding import GroundedDelta
    from pipeline.extract.repair import render_previous_output
    from pipeline.extract.schema import RawDelta
    from pipeline.extract.vocab import DeltaKind, EntityKind

    outcome = GroundingOutcome(
        grounded=(
            GroundedDelta(
                delta=RawDelta(
                    kind=DeltaKind.NEW,
                    entity_kind=EntityKind.BATTLE,
                    name="Fire Duel",
                    confident=True,
                    payload={"note": "봉인 계약", "battle": "1차전"},
                    citations=(),
                ),
                citations=(LineCitation(line=3), LineCitation(line=5)),
            ),
        )
    )
    assert render_previous_output(outcome) == (
        '- [battle:Fire Duel] (new, 근거 라인 3,5) {"battle": "1차전", "note": "봉인 계약"}'
    )


def test_render_repair_notes_serializes_findings_deterministically() -> None:
    """수리 지향 섹션 렌더 — criterion·대상·사유·근거 라인·수리 지적이 순서대로 실린다."""
    from pipeline.extract.repair import Finding, render_repair_notes

    notes = render_repair_notes(
        verdict(
            "fail",
            findings=[
                Finding(
                    criterion="topicality",
                    target="k1",
                    reason="주제 밖",
                    evidence_line=7,
                    repair_note="해당 사실 제거",
                ),
                Finding(criterion="specificity", target="k2", reason="모호"),
            ],
        )
    )
    assert notes.splitlines() == [
        "- [topicality] k1: 주제 밖 (근거 라인 7) → 수리: 해당 사실 제거",
        "- [specificity] k2: 모호",
    ]


# ── 무판정(심판이 산출을 보지 못함) ──────────────────────────────────
def test_an_unjudged_round0_stops_without_regenerating() -> None:
    """심판이 죽으면 재생성을 돌리지 않는다 — 고칠 지적이 없고 같은 실패를 한 벌 더 태울 뿐이다.

    실측: 채점 티어 모델이 429로 막힌 런에서 블록마다 재시도 사다리가 두 벌(round0 + round1) 나갔고
    그게 블록당 약 19분이었다.
    """
    regen_calls: list[int] = []

    def _regen(_verdict, current):
        regen_calls.append(1)
        return current

    result = run_delta_repair_loop(
        round0=_outcome(0),
        regenerate=_regen,
        scorer=SequencedScorer(verdicts=[unjudged_verdict("call:LlmCallFailed")]),
        safety_check=always_safe,
    )

    assert result.stop_reason is StopReason.JUDGE_UNAVAILABLE
    assert result.decision is Decision.FAIL  # 무판정을 통과로 접으면 fail-open이다
    assert result.rounds == 0
    assert regen_calls == []


def test_the_unjudged_stop_is_not_reported_as_a_content_verdict() -> None:
    """이 정지가 `no_progress`로 접히면 **인프라 장애가 내용 판정으로 위장**된다.

    실측에서 정확히 그랬다: 429로 막힌 런의 판정이 전부 no_progress·findings=[]로 쌓여, 기록만
    보는 사람에게는 「고쳐도 나아지지 않았다」로 읽혔다.
    """
    result = run_delta_repair_loop(
        round0=_outcome(0),
        regenerate=_regenerate(_outcome(1)),
        scorer=SequencedScorer(
            verdicts=[verdict("fail", findings=[finding("c", "t")]), unjudged_verdict("parse:schema")]
        ),
        safety_check=always_safe,
    )

    assert result.stop_reason is StopReason.JUDGE_UNAVAILABLE
    assert result.stop_reason is not StopReason.NO_PROGRESS
    assert result.rounds == 1


def test_the_unjudged_stop_carries_the_attempt_failures() -> None:
    """지적이 정상적으로 비는 정지라, 「왜 판정이 없나」를 말할 값이 이것뿐이다."""
    result = run_delta_repair_loop(
        round0=_outcome(0),
        regenerate=_regenerate(),
        scorer=SequencedScorer(
            verdicts=[unjudged_verdict("call:LlmCallFailed", "call:LlmCallFailed")]
        ),
        safety_check=always_safe,
    )

    assert result.judge_failures == ("call:LlmCallFailed", "call:LlmCallFailed")
