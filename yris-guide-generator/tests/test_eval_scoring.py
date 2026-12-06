"""케이스 4·5·6·26·28 — 러너 코어 층별 실행.

judge 모델·T config 주입(4)·judge K회 재호출 후 error(5)·상층 병기 자동분 실행+human 체크리스트
이연(6)·이진 판정 flaky 방지(26)·target 생성→채점 체인(28). 러너는 지휘만 — 채점은 파이프라인
검사기·judge(페이크)가 한다.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any

from evalset.schema import CaseLayer
from evalset.scoring import CaseScore, ScoringRegistry, score_case

from tests.support.eval_builders import (
    AlwaysFailingJudge,
    EventuallyPassingJudge,
    FakeJudge,
    FakeRuleChecker,
    FlakyNumberJudge,
    RecordingTarget,
    config_snapshot,
    make_case,
)


@dataclass
class _RecordingChecker:
    """target_output을 기록하는 검사기(생성→채점 체인 검증용 — 러너 밖 모듈)."""

    seen: list[Any] = field(default_factory=list)
    passes: bool = True

    def check(self, case: Any, target_output: Any) -> CaseScore:
        self.seen.append(target_output)
        return CaseScore(passed=self.passes)


def test_score_case_injects_config_model_and_threshold_into_judge() -> None:
    """중층 케이스의 judge는 활성 프로파일 모델·T를 주입받는다(코드 기본값 0 — 케이스 4)."""
    case = make_case("fdh-91-ev-1", layer=(CaseLayer.JUDGE,))
    judge = FakeJudge(passes=True, value=0.9)
    registry = ScoringRegistry()
    registry.bind_judge(case.id, judge)
    config = config_snapshot(enrich_t=0.85)

    outcome = score_case(case, registry, config=config, judge_retries=2)

    assert judge.seen_model == "gemini-3.1-pro"  # config.models["scoring"] 주입.
    assert judge.seen_threshold == 0.85
    assert outcome.passed


def test_score_case_marks_error_after_k_judge_retries_exhausted() -> None:
    """judge 호출이 K+1회 연속 실패하면 error → 무판정 통과 0(케이스 5). K=재호출 횟수."""
    case = make_case("fdh-91-ev-2", layer=(CaseLayer.JUDGE,))
    judge = AlwaysFailingJudge()
    registry = ScoringRegistry()
    registry.bind_judge(case.id, judge)

    outcome = score_case(case, registry, config=config_snapshot(), judge_retries=2)

    assert judge.calls == 3  # 최초 1회 + 재호출 K(=2)회 = 총 K+1회 시도.
    assert outcome.errored
    assert not outcome.passed  # error = 게이트 fail 대상(fail-open 금지).


def test_score_case_recovers_when_judge_passes_within_retry_budget() -> None:
    """K회 재호출 예산 안에서 judge가 회복하면 pass — 조기 error 금지(케이스 5 대조)."""
    case = make_case("fdh-91-ev-6", layer=(CaseLayer.JUDGE,))
    judge = EventuallyPassingJudge(fail_times=2, value=0.9)  # 2회 실패 후 3번째 통과.
    registry = ScoringRegistry()
    registry.bind_judge(case.id, judge)

    outcome = score_case(case, registry, config=config_snapshot(enrich_t=0.85), judge_retries=2)

    assert judge.calls == 3  # 최초 1 + 재호출 2회째에 성공.
    assert not outcome.errored
    assert outcome.passed


def test_score_case_runs_auto_layers_and_defers_human_to_checklist() -> None:
    """상층 병기(rule+human) 케이스는 rule만 실행하고 human은 체크리스트로 이연(케이스 6)."""
    case = make_case(
        "fdh-91-ev-3",
        layer=(CaseLayer.RULE, CaseLayer.HUMAN),
        human_check="사람 확인: 검역 라벨",
    )
    registry = ScoringRegistry()
    registry.bind_rule(case.id, FakeRuleChecker(passes=True))

    outcome = score_case(case, registry, config=config_snapshot(), judge_retries=1)

    assert outcome.executed_layers == (CaseLayer.RULE,)  # human 미실행.
    assert outcome.checklist_deferred  # 체크리스트 산출 모수에 포함(침묵 소멸 0).
    assert outcome.passed


def test_score_case_binary_pass_state_survives_judge_number_flaky() -> None:
    """judge 수치가 미세 변동해도 합격 상태가 유지되면 하락이 아니다(케이스 26)."""
    case = make_case("fdh-91-ev-4", layer=(CaseLayer.JUDGE,))
    judge = FlakyNumberJudge(scores=[0.86, 0.851])
    registry = ScoringRegistry()
    registry.bind_judge(case.id, judge)
    config = config_snapshot(enrich_t=0.85)

    first = score_case(case, registry, config=config, judge_retries=1)
    second = score_case(case, registry, config=config, judge_retries=1)

    assert first.passed and second.passed  # 합격 상태(권위) 유지.
    assert first.score != second.score  # 수치는 변동(참고 기록) — 게이트 flaky 방지.


def test_score_case_generates_target_output_before_scoring_when_target_set() -> None:
    """target 지정 케이스는 생성 모듈을 호출해 산출물을 만든 뒤 채점한다(케이스 28)."""
    case = make_case("fdh-91-ev-5", target="derive")
    target = RecordingTarget(output="derived-facts")
    checker = _RecordingChecker()
    registry = ScoringRegistry()
    registry.bind_target("derive", target)
    registry.bind_rule(case.id, checker)

    outcome = score_case(case, registry, config=config_snapshot(), judge_retries=1)

    assert target.calls == ["fdh-91-ev-5"]  # 생성 모듈 호출됨.
    assert checker.seen == ["derived-facts"]  # 산출물이 채점 대상(생성→채점 체인).
    assert outcome.passed


def test_score_case_scores_input_directly_when_target_absent() -> None:
    """target 미지정 케이스는 input이 곧 채점 대상(생성 체인 없음 — 케이스 28 대조)."""
    case = make_case("fdh-90-ev-9", input_value="raw-input")
    checker = _RecordingChecker()
    registry = ScoringRegistry()
    registry.bind_rule(case.id, checker)

    score_case(case, registry, config=config_snapshot(), judge_retries=1)

    assert checker.seen == ["raw-input"]  # target 미지정 = input 직접 채점.
