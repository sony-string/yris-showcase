"""뷰층 하네스 교대 루프 결정적 테스트 — 정지 어휘 3종·K_view·needs-human(계약)."""

from __future__ import annotations

import pytest
from pipeline.materialize.harness_loop import (
    STOP_K_REACHED,
    STOP_NO_PROGRESS,
    STOP_PASS,
    STOP_UNREPAIRABLE,
    VIEW_STOP_REASONS,
    ViewFinding,
    ViewJudgment,
    judge_input_digest,
    judge_view_body,
    run_view_harness,
    view_has_judge_input,
)

from tests.support.materialize import FixtureViewJudge


def _pass():
    return ViewJudgment(verdict="pass", confidence=0.9)


def _fail(*keys):
    findings = tuple(ViewFinding(criterion=c, target=t) for c, t in keys)
    return ViewJudgment(verdict="fail", confidence=0.4, findings=findings)


def _repair_fixes_one(view, judgment):
    return {**view, "_round": view.get("_round", 0) + 1}


class _RoutingRepair:
    """일부 지적을 수리 불가로 판명하는 재수리 픽스처 — 실 도구(`ViewRepairTool`)의 라우팅 표면.

    `unroutable` 목록의 논리 키를 첫 호출에서 적립하고, 나머지 지적은 수리한 셈 친다(뷰 갱신).
    """

    def __init__(self, unroutable=()):
        self.unroutable_keys: set[tuple[str, str]] = set()
        self._unroutable = set(unroutable)
        self.calls = 0

    def __call__(self, view, judgment):
        self.calls += 1
        for finding in judgment.findings:
            if finding.logical_key in self._unroutable:
                self.unroutable_keys.add(finding.logical_key)
        return {**view, "_round": view.get("_round", 0) + 1}


def test_harness_pass_on_first_round_no_needs_human():
    """심판 합격(round 0) = pass·needs-human 없음."""
    judge = FixtureViewJudge([_pass()])
    result = run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=2)
    assert result.stop_reason == STOP_PASS
    assert result.needs_human is False
    assert result.rounds == 0


def test_harness_pass_after_repair():
    """재수리 후 합격 — 교대 호출(심판→자기 도구→심판)으로 pass."""
    judge = FixtureViewJudge([_fail(("번역 품질", "sec1")), _pass()])
    result = run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=2)
    assert result.stop_reason == STOP_PASS
    assert result.needs_human is False


def test_harness_k_reached_signals_needs_human():
    """재작성 상한(K_view) 소진에도 불합격 = k_reached + needs-human(signal_harness 성분)."""
    # 매 라운드 finding이 진짜 감소(부분집합)하지만 끝내 불합격 → k_reached.
    judge = FixtureViewJudge(
        [
            _fail(("a", "1"), ("b", "2"), ("c", "3")),
            _fail(("a", "1"), ("b", "2")),
            _fail(("a", "1")),
        ]
    )
    result = run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=2)
    assert result.stop_reason == STOP_K_REACHED
    assert result.needs_human is True


def test_harness_no_progress_early_stop_needs_human():
    """직전 라운드 finding 집합이 부분집합으로도 감소 안 함 = no_progress 조기 정지 + needs-human."""
    judge = FixtureViewJudge([_fail(("a", "1")), _fail(("a", "1"))])  # 동일 집합 → 정체
    result = run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=5)
    assert result.stop_reason == STOP_NO_PROGRESS
    assert result.needs_human is True


def test_harness_view_layer_rejects_safety_stop_vocabulary():
    """뷰층 심판이 안전 정지 어휘(delta층 전용) 발화 = 계약 위반."""
    judge = FixtureViewJudge([ViewJudgment(verdict="rejected_unsafe")])
    with pytest.raises(ValueError, match="계약 위반"):
        run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=2)


def test_view_stop_reasons_cover_content_verdicts_unjudged_and_unrepairable():
    """뷰층 정지 어휘 = 내용 판정 3종 + 무판정 + 수리 불가. 안전 2종은 여전히 제외(2b 확정).

    무판정·수리 불가를 따로 세우는 이유는 같다 — 원인의 종류가 다르면 값으로 갈라야 검수 기록에
    질의·경보가 걸린다: 무판정은 「보지 못했다」, 수리 불가는 「봤고 남은 지적 전부가 도구 밖이라
    사람 몫이다」다. 어휘를 안 나누면 둘 다 `no_progress`(내용이 안 나아졌다)로 위장된다.
    """
    assert frozenset(
        {"pass", "k_reached", "no_progress", "judge_unavailable", "unrepairable"}
    ) == VIEW_STOP_REASONS
    assert not (VIEW_STOP_REASONS & {"rejected_unsafe", "round0_unsafe"})
    # 수리 불가는 심판이 실제로 보고 내린 판정이라 승계 자격이 있다 — 빠지면 수리 미채택
    # unrepairable 판이 프로즈 불변 재물질화마다 상위 티어 심판을 다시 태운다.
    from pipeline.materialize.harness_loop import JUDGED_VIEW_STOP_REASONS

    assert "unrepairable" in JUDGED_VIEW_STOP_REASONS
    assert "judge_unavailable" not in JUDGED_VIEW_STOP_REASONS


def test_view_harness_publishes_round_numbers_and_clears_the_channel():
    """심판·재수리가 라운드 좌표를 싣고, 루프 종료 시 채널이 비워진다(후속 조립 콜 오염 방지)."""
    from observability.trace import current_loop_round

    seen: list[int | None] = []

    def _repair_capture(view, judgment):
        seen.append(current_loop_round())
        return _repair_fixes_one(view, judgment)

    run_view_harness(
        {"sections": ["a", "b"]},
        judge=FixtureViewJudge(
            [_fail(("faithfulness", "a"), ("faithfulness", "b")), _fail(("faithfulness", "b")), _pass()]
        ),
        repair=_repair_capture,
        k_view=2,
    )
    assert seen == [0, 1]  # 재수리는 자기 라운드 좌표를 싣는다(attempt 0·1)
    assert current_loop_round() is None  # 종료 시 해제


def test_a_repair_that_swaps_one_finding_for_another_is_still_progress() -> None:
    """지적이 **바뀌기만 해도** 정체로 보면 실제로 나아지는 라운드가 첫 번째에서 끊긴다.

    하나를 고치면 그 자리에 다른 지적이 새로 보이는 것이 수리의 정상 모습이다. 종전 판정은
    진부분집합이라 그 정상 모습을 전부 진전 없음으로 읽었다.
    """
    judge = FixtureViewJudge(
        [_fail(("a", "1"), ("b", "2")), _fail(("b", "2"), ("c", "3")), _fail(("c", "3"))]
    )

    result = run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=2)

    assert result.stop_reason == STOP_K_REACHED  # 상한까지 갔다 — 첫 라운드에서 안 끊겼다
    assert result.rounds == 2


def test_shrinking_findings_in_one_section_count_as_progress() -> None:
    """키가 (criterion × 섹션)이라 성겨서, 같은 섹션에 같은 종류 지적이 남으면 키 축이 못 잡는다.

    실측(live7 인물 관계도 1화): 지적이 2건 → 1건으로 줄었는데 키 집합이 같아 1라운드에서 정체로
    끊겼고, 개선된 수리본이 통째로 폐기됐다. 건수 축이 그 자리를 메운다.
    """
    judge = FixtureViewJudge(
        [_fail(("tr", "s0"), ("tr", "s0")), _fail(("tr", "s0")), _fail(("tr", "s0"))]
    )

    result = run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=2)

    assert result.rounds == 2  # 첫 라운드에서 안 끊겼다
    assert result.improved is True  # 라운드 0(2건)보다 적다 — 지휘자가 채택할 수 있다


def test_growing_findings_still_stop_as_no_progress() -> None:
    """건수 축이 정체 판정을 무르게 하면 안 된다 — 지적이 늘면 그 라운드에서 멈춘다(live7 타임라인)."""
    judge = FixtureViewJudge([_fail(("tr", "s0")), _fail(("tr", "s0"), ("tr", "s0"))])

    result = run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=5)

    assert result.stop_reason == STOP_NO_PROGRESS
    assert result.rounds == 1
    assert result.improved is False  # 나아지지 않았으므로 수리본을 채택하지 않는다


def test_improved_is_measured_against_round_zero_not_the_previous_round() -> None:
    """채택 판정의 기준은 **게시본(라운드 0)**이다 — 직전 라운드 대비로 재면 나빠진 판도 채택된다."""
    judge = FixtureViewJudge(
        [_fail(("tr", "s0")), _fail(("tr", "s0"), ("tr", "s0")), _fail(("tr", "s0"))]
    )

    result = run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=5)

    assert result.improved is False  # 1건 → 2건에서 끊겼다: 라운드 0과 같은 수라 나아진 게 아니다


def test_a_repair_that_changes_nothing_still_stops_as_no_progress() -> None:
    """완화가 정체 판정을 없애면 안 된다 — 직전 지적이 하나도 안 없어지면 그때 멈춘다."""
    judge = FixtureViewJudge([_fail(("a", "1")), _fail(("a", "1"), ("b", "2"))])

    result = run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=5)

    assert result.stop_reason == STOP_NO_PROGRESS


def test_a_repair_that_leaves_the_view_unchanged_stops_without_judging_it_again() -> None:
    """수리가 판을 못 바꾸면 같은 판을 다시 채점하지 않는다 — 비용이고, 흔들린 통과가 나오면 고친 것
    없는 판이 합격으로 게시된다. 정체로 멈추고 사람에게 보낸다."""
    judge = FixtureViewJudge([_fail(("a", "1")), _pass()])

    result = run_view_harness({"a": 1}, judge=judge, repair=lambda view, judgment: dict(view), k_view=2)

    assert result.stop_reason == STOP_NO_PROGRESS
    assert result.needs_human is True
    assert len(result.review_log) == 1  # 두 번째 채점은 없었다


def test_an_early_stop_counts_improvement_with_the_repairs_fresh_adjudication() -> None:
    """판이 안 바뀐 수리에서 멈출 때 「나아졌나」는 방금 수리가 판명한 수리 불가 키로 센다 — 다음 라운드가
    같은 판을 보고 셀 기준과 같아야 채택이 갈리지 않는다."""

    class _Repair:
        def __init__(self):
            self.calls = 0
            self.unroutable_keys: set[tuple[str, str]] = set()

        def __call__(self, view, judgment):
            self.calls += 1
            if self.calls == 1:
                return {**view, "_round": 1}
            self.unroutable_keys = {("tq", "s1")}  # 이번 지적의 s1은 전부 마스킹 유래
            return view

    def _finding(section, target):
        return ViewFinding(criterion="tq", section=section, target=target)

    judge = FixtureViewJudge(
        [
            ViewJudgment(verdict="fail", findings=(_finding("s2", "Y"), _finding("s3", "Z"))),
            ViewJudgment(
                verdict="fail",
                findings=(_finding("s2", "Y2"), _finding("s1", "M1"), _finding("s1", "M2")),
            ),
        ]
    )
    result = run_view_harness({"a": 1}, judge=judge, repair=_Repair(), k_view=2)
    assert result.stop_reason == STOP_NO_PROGRESS
    assert result.improved is True  # 라우팅 가능 지적 1 < 라운드 0의 2


def test_the_judge_context_glossary_follows_the_current_view_each_round() -> None:
    """`glossary_for`가 있으면 라운드마다 **지금 판**으로 목록을 다시 고른다."""
    seen = []

    class _Judge:
        def __init__(self):
            self.answers = [_fail(("a", "1")), _pass()]

        def judge_view(self, view, *, context):
            seen.append(context.get("glossary"))
            assert "glossary_for" not in context
            return self.answers.pop(0)

    context = {"glossary_for": lambda view: {"round": view.get("_round", 0)}}
    run_view_harness({"a": 1}, judge=_Judge(), repair=_repair_fixes_one, k_view=2, context=context)
    assert seen == [{"round": 0}, {"round": 1}]


def test_the_stall_key_follows_the_section_not_the_quoted_text() -> None:
    """대상 문자열은 라운드마다 바뀐다(수리가 문장을 고치니까) — 그걸로 접으면 매번 새 지적이 된다."""
    same_place = (
        ViewFinding(criterion="translation_quality", section="clue", target="그랜드 라인로"),
    )
    moved_text = (
        ViewFinding(criterion="translation_quality", section="clue", target="그랜드 라인으로도"),
    )

    assert same_place[0].logical_key == moved_text[0].logical_key


# ── 무판정(심판이 뷰를 보지 못함) ────────────────────────────────────
def _unjudged(*failures: str) -> ViewJudgment:
    """심판 무판정 — 불합격이되 지적이 **정상적으로** 비어 있다(볼 것을 못 봤으니 지적할 것도 없다)."""
    return ViewJudgment(
        verdict="fail", confidence=0.0, judge_unavailable=True, judge_failures=failures
    )


def test_an_unjudged_view_stops_immediately_instead_of_burning_repair_rounds() -> None:
    """심판이 죽으면 재수리를 돌리지 않는다 — 고칠 지적이 없고, 같은 실패를 한 벌 더 태울 뿐이다.

    실측: 채점 티어 모델이 429로 막힌 런에서 블록마다 재시도 사다리가 **두 벌**(round0 + round1)
    나갔고 그게 블록당 약 19분이었다. 무판정에서 라운드를 더 도는 것은 「심판이 죽었으니 산출을
    흔들어 보자」이지 critique-and-revise가 아니다.
    """
    repairs: list[int] = []

    def _count_repair(view, judgment):
        repairs.append(1)
        return _repair_fixes_one(view, judgment)

    judge = FixtureViewJudge([_unjudged("call:LlmCallFailed"), _pass()])
    result = run_view_harness({"a": 1}, judge=judge, repair=_count_repair, k_view=5)

    assert result.stop_reason == "judge_unavailable"
    assert result.rounds == 0
    assert repairs == []  # 재수리 콜 0 — 심판도 다시 부르지 않는다


def test_an_unjudged_view_is_flagged_for_a_human_rather_than_passed() -> None:
    """무판정을 통과로 접으면 fail-open이다 — 이 뷰는 품질이 나쁜 게 아니라 **검수를 못 받았다**."""
    judge = FixtureViewJudge([_unjudged("call:LlmCallFailed")])
    result = run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=2)

    assert result.needs_human is True
    assert result.stop_reason != STOP_PASS


def test_the_unjudged_stop_carries_the_attempt_failures_for_the_record() -> None:
    """그 정지에서 지적은 정상적으로 비므로, 「왜 판정이 없나」를 말할 값이 이것뿐이다.

    운영에서는 서버 로그를 붙들고 볼 수 없다 — 원인이 판정 기록의 값으로 남아야 한다.
    """
    judge = FixtureViewJudge([_unjudged("call:LlmCallFailed", "call:LlmCallFailed")])
    result = run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=2)

    assert result.judge_failures == ("call:LlmCallFailed", "call:LlmCallFailed")


def test_an_unjudged_round_after_a_real_finding_does_not_masquerade_as_no_progress() -> None:
    """1라운드가 무판정이면 그 정지 사유는 정체가 아니라 무판정이다.

    종전에는 이 경우가 「빈 지적 vs 직전 지적」 비교로 흘러가 `no_progress`로 접혔다 — 즉 심판이
    죽은 라운드가 「고쳐도 나아지지 않았다」로 기록됐다.
    """
    judge = FixtureViewJudge([_fail(("a", "1")), _unjudged("parse:schema")])
    result = run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=5)

    assert result.stop_reason == "judge_unavailable"
    assert result.stop_reason != STOP_NO_PROGRESS
    assert result.rounds == 1


# ── 수리 불가 라우팅(unrepairable) — 도구 없는 지적을 루프 판정 밖으로 ─
def test_remaining_findings_that_are_all_unroutable_stop_as_unrepairable() -> None:
    """수리가 한 지적을 없애고 남은 것이 전부 도구 밖이면 정체가 아니라 수리 불가 종결이다.

    종전에는 이 경우가 no_progress로 접혀 「고칠 수 없는 지적」과 「고쳤는데 안 줄었다」가 같은
    값으로 기록됐고, 그 정지가 성공한 수리의 채택까지 막았다(pass만 채택 가능).
    """
    repair = _RoutingRepair(unroutable={("lang", "s1")})
    judge = FixtureViewJudge(
        [_fail(("lang", "s1"), ("tr", "s2")), _fail(("lang", "s1"))]  # tr은 수리로 소멸
    )
    result = run_view_harness({"a": 1}, judge=judge, repair=repair, k_view=3)

    assert result.stop_reason == STOP_UNREPAIRABLE
    assert result.needs_human is True  # 사람 몫 — 신호는 켠 채 종결
    assert result.rounds == 1
    assert repair.calls == 1  # 남은 게 도구 밖뿐이면 라운드를 더 태우지 않는다


def test_unroutable_keys_do_not_mask_progress_on_routable_findings() -> None:
    """수리 불가 키는 진행 판정 모수에서 빠진다 — 고칠 수 있는 지적이 실제로 줄고 있으면
    수리 불가 키가 매 라운드 그대로 남아 있어도 정체가 아니다."""
    repair = _RoutingRepair(unroutable={("lang", "s1")})
    judge = FixtureViewJudge(
        [
            _fail(("lang", "s1"), ("tr", "s2"), ("tr", "s3")),  # 라우팅 가능 2건
            _fail(("lang", "s1"), ("tr", "s3")),  # 1건 소멸 — 진전(수리 불가 키는 그대로)
            _fail(("lang", "s1")),  # 라우팅 가능 전부 소멸 → 수리 불가 종결
        ]
    )
    result = run_view_harness({"a": 1}, judge=judge, repair=repair, k_view=5)

    assert result.stop_reason == STOP_UNREPAIRABLE
    assert result.rounds == 2  # 정체로 1라운드에서 끊기지 않았다


def test_routable_findings_that_do_not_shrink_still_stop_as_no_progress() -> None:
    """수리 불가 키를 빼고 남은 라우팅 가능 지적이 안 줄면 여전히 정체다(완화가 아니다)."""
    repair = _RoutingRepair(unroutable={("lang", "s1")})
    judge = FixtureViewJudge(
        [_fail(("lang", "s1"), ("tr", "s2")), _fail(("lang", "s1"), ("tr", "s2"))]
    )
    result = run_view_harness({"a": 1}, judge=judge, repair=repair, k_view=5)

    assert result.stop_reason == STOP_NO_PROGRESS


def test_a_repair_without_routing_surface_keeps_the_previous_stop_vocabulary() -> None:
    """라우팅 표면(unroutable_keys)이 없는 재수리 콜백은 종전 어휘 그대로다(호환 — 픽스처·항등)."""
    judge = FixtureViewJudge([_fail(("a", "1")), _fail(("a", "1"))])
    result = run_view_harness({"a": 1}, judge=judge, repair=_repair_fixes_one, k_view=5)

    assert result.stop_reason == STOP_NO_PROGRESS


def test_a_key_that_vanishes_while_only_unroutable_is_still_a_stall() -> None:
    """신·구 판정식이 갈리는 판별 입력 — 이번 라운드에 사라진 키가 수리 불가 키뿐이면 정체다.

    종전 산식(keys ∩ prev ⊊ prev)은 수리 불가 키의 소멸(심판 변덕)을 진전으로 오판해 라운드를
    더 태웠다 — 소급 제외(prev - unroutable)가 없으면 이 입력에서 판정이 갈린다(변이 감지 축).
    """
    repair = _RoutingRepair(unroutable={("lang", "s1")})
    judge = FixtureViewJudge(
        [
            _fail(("lang", "s1"), ("tr", "s2")),  # 수리 불가 1 + 라우팅 가능 1
            _fail(("tr", "s2")),  # 수리 불가 키만 사라짐 — 라우팅 가능 지적은 그대로
        ]
    )
    result = run_view_harness({"a": 1}, judge=judge, repair=repair, k_view=5)

    assert result.stop_reason == STOP_NO_PROGRESS  # 구식이면 진전 오판으로 계속 돌았다
    assert result.rounds == 1


def test_an_empty_routable_history_does_not_discard_new_routable_findings() -> None:
    """직전 지적이 전부 수리 불가였던 라운드 뒤에 뜬 라우팅 가능 지적은 정체가 아니다 — 모수가
    비면 정체 판정을 건너뛴다(시도도 없이 no_progress로 폐기되면 성공할 수리가 버려진다)."""
    repair = _RoutingRepair(unroutable={("lang", "s1")})
    judge = FixtureViewJudge(
        [
            _fail(("lang", "s1")),  # 라운드0 — 전부 수리 불가(키 적립 전이라 정지 없음)
            _fail(("lang", "s1"), ("tr", "s2")),  # 새 라우팅 가능 지적 — 모수(∅) 스킵으로 계속
            _pass(),  # 수리가 실제로 성공한다
        ]
    )
    result = run_view_harness({"a": 1}, judge=judge, repair=repair, k_view=5)

    assert result.stop_reason == STOP_PASS  # 모수 공집합에서 끊겼다면 도달 불가
    assert result.rounds == 2


def test_an_empty_finding_fail_is_not_masqueraded_as_unrepairable() -> None:
    """지적 0건짜리 fail(현 어댑터로는 도달 불가 — 방어)은 「잔여 전부 수리 불가」가 아니다 —
    keys 가드가 없으면 근거 없는 fail에서 수리본 채택이 열린다."""
    repair = _RoutingRepair(unroutable={("lang", "s1")})
    empty_fail = ViewJudgment(verdict="fail", confidence=0.3, findings=())
    judge = FixtureViewJudge([_fail(("lang", "s1")), empty_fail, empty_fail])
    result = run_view_harness({"a": 1}, judge=judge, repair=repair, k_view=2)

    assert result.stop_reason == STOP_K_REACHED  # unrepairable로 위장되지 않는다


def test_a_view_without_prose_has_no_judge_input_but_an_empty_string_does() -> None:
    """판정 대상 유무 = 문자열 리프 유무 — 코드 스탬프뿐인 빈 표는 대상이 아니고, 빈 문자열 필드는 대상."""
    assert view_has_judge_input({"rows": [], "seasonId": 1, "episodeAbsolute": 3}) is False
    assert view_has_judge_input({"rows": [{"description": ""}], "seasonId": 1}) is True


def test_view_has_judge_input_projected_titles_only_view_returns_false() -> None:
    """작품명·회차명만 남은 뷰는 심판이 볼 것이 없다 — 판정 대상으로 세우면 빈 입력 무판정이 된다."""
    titles_only = {"animeTitle": "수집제목", "epTitle": "수집회차", "episodeAbsolute": 3}
    assert view_has_judge_input(titles_only) is False
    assert view_has_judge_input({"animeTitle": "수집제목", "summary": "본문"}) is True


def test_judge_input_digest_projected_titles_changed_digest_unchanged() -> None:
    """작품명·회차명은 심판 입력이 아니다 — 바뀌어도(TMDB 재수집·수기 교정) 심판을 다시 부르지 않는다."""
    base = {"characters": [{"name": "A", "description": "본문"}], "animeTitle": "제목1", "epTitle": "회차1"}
    changed = dict(base, animeTitle="제목2", epTitle="회차2")

    def digest(view):
        return judge_input_digest(judge_view_body(view), context={"lang": "ko"}, rubric="r", model="m")

    assert digest(base) == digest(changed)
    assert "animeTitle" not in judge_view_body(base) and "epTitle" not in judge_view_body(base)
