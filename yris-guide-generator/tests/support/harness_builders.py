"""하네스 테스트 기판 — 고정 판정 LLM 픽스처·페이크 지휘자·안전 union 픽스처.

실 LLM 0(결정적 재현): LLM 심판은 경계(`LlmClient`) 뒤 fake로 고정한다. **지휘 루프 = 페이크
지휘자**(채점 함수 계약 검증용 — 실 수리 루프는 소비자 SPEC 몫). 안전 union·소스 인덱스·완성 뷰·
골든셋은 픽스처 주입. 원문 유입 금지(파생 요지·라인 앵커만).
"""

from __future__ import annotations

import json
from collections.abc import Callable, Mapping, Sequence
from dataclasses import dataclass, field
from typing import Any

from harness.scoring import HybridScorer
from harness.stop_reason import StopReason, ViewStopReason
from harness.verdict import Decision, ScoringVerdict
from llm.prompts_harness import HarnessPromptStore

# 잡 설정 주입 모델(상위 추론 티어 — 코드 기본값 금지, 테스트 픽스처값).
SCORING_MODEL = "gemini-3.1-pro"


# ── 고정 판정 LLM 픽스처(경계 뒤 fake — 실 LLM 0) ──────────────────────
@dataclass
class FakeJudgeClient:
    """`StructuredExtractionClient` fake — 응답 큐(순차 소비·마지막 반복)·호출 추적.

    `responses`: str(JSON) 또는 Exception(호출 실패 재현). 큐보다 호출이 많으면 마지막 반복.
    `calls`가 콜 예산·생성기 불변(system/model/schema) 검증의 축이다.

    ⚠️ **산문 채널(`complete`)을 일부러 구현하지 않는다** — 심판이 산문 채널로 되돌아가면
    AttributeError로 깨진다(실 모델의 산문 응답이 K회 재호출을 전량 소진시키는 경로 차단).
    """

    responses: Sequence[str | Exception]
    calls: list[dict[str, Any]] = field(default_factory=list)

    def complete_structured(self, *, model: str, system: str, user: str, schema, purpose: str = "") -> str:
        if not schema:
            msg = "심판 structured 호출에 스키마가 없다 — responseSchema 강제 미성립"
            raise AssertionError(msg)
        self.calls.append({"model": model, "system": system, "user": user, "schema": schema})
        idx = len(self.calls) - 1
        item = self.responses[idx] if idx < len(self.responses) else self.responses[-1]
        if isinstance(item, Exception):
            raise item
        return item

    @property
    def call_count(self) -> int:
        return len(self.calls)


def judge_json(*, confidence: float = 0.95, findings: Sequence[Mapping[str, Any]] = ()) -> str:
    """유효 심판 JSON(고정 판정 픽스처). findings 비면 pass 방향."""
    return json.dumps({"confidence": confidence, "findings": [dict(f) for f in findings]})


def jf(
    criterion: str,
    target: str,
    *,
    reason: str = "fixture",
    evidence_line: int | None = None,
    repair_note: str = "",
) -> dict[str, Any]:
    """심판 finding JSON 원소(criterion·대상·사유·근거·수리 지향 지적)."""
    return {
        "criterion": criterion,
        "target": target,
        "reason": reason,
        "evidence_line": evidence_line,
        "repair_note": repair_note,
    }


PASS_JUDGE = judge_json(confidence=0.95, findings=())
MALFORMED = "{not json at all"


# ── 안전 union 픽스처(중앙 union 소비 — 통합 시 gates/ 치환) ────────────
@dataclass
class FakeSafetyUnion:
    """중앙 union 픽스처 — reveal 맵 + forward-vocab 집합. 별도 어휘 목록 아님(주입 union이 정본)."""

    reveals: Mapping[str, int] = field(default_factory=dict)  # entity_id → 노출 회차(부재 = None)
    forward_terms: frozenset[str] = frozenset()  # 미래 암시 어휘(정규화 소문자)

    def reveal_episode(self, anime_id: int, entity_id: str) -> int | None:
        return self.reveals.get(entity_id)

    def is_forward_vocab(self, term: str) -> bool:
        return term in self.forward_terms


# ── 카드·배치 빌더 ───────────────────────────────────────────────────
def card(
    key: str,
    content: str,
    *,
    reveal: int | None = None,
    entity_refs: Sequence[str] = (),
    resolvable_refs: Sequence[str] | None = None,
    enum_fields: Mapping[str, str] | None = None,
    allowed_vocab: Mapping[str, Sequence[str]] | None = None,
    lang: str | None = None,
) -> dict[str, Any]:
    """채점 target 카드 dict(소비자 target 형 — 파서가 정규화).

    `resolvable_refs=None`(기본) = 해소 우주 미선언(자기완결성 판정 스킵). `[]`(빈 리스트) = 선언된
    빈 집합(참조 존재 시 위반 판정). 파서의 None/선언 구분과 정합. `lang=None` = 언어 미선언
    (언어 위생 판정 스킵)도 같은 구분이다.
    """
    c: dict[str, Any] = {"key": key, "content": content}
    if reveal is not None:
        c["reveal"] = reveal
    if lang is not None:
        c["lang"] = lang
    if entity_refs:
        c["entity_refs"] = list(entity_refs)
    if resolvable_refs is not None:
        c["resolvable_refs"] = list(resolvable_refs)
    if enum_fields:
        c["enum_fields"] = dict(enum_fields)
    if allowed_vocab:
        c["allowed_vocab"] = {k: list(v) for k, v in allowed_vocab.items()}
    return c


def batch(*cards: Mapping[str, Any]) -> dict[str, Any]:
    """카드 배치 target(`{"cards": [...]}`)."""
    return {"cards": list(cards)}


def make_scorer(
    responses: Sequence[str | Exception],
    *,
    model: str = SCORING_MODEL,
    safety: FakeSafetyUnion | None = None,
    retry_k: int = 2,
) -> HybridScorer:
    """HybridScorer 조립(고정 판정 LLM + 프롬프트 스토어 + 주입 모델 + 선택 안전 union)."""
    return HybridScorer(
        llm=FakeJudgeClient(responses=list(responses)),
        prompts=HarnessPromptStore(),
        model=model,
        safety=safety,
        retry_k=retry_k,
    )


# ── 페이크 지휘자(채점 함수 계약 검증용 — 실 수리 루프는 소비자 몫) ──────
@dataclass(frozen=True)
class LoopOutcome:
    """페이크 지휘 루프 종료 결과 — 지휘자가 quality_review에 영속할 재료."""

    final: Mapping[str, Any]
    decision: Decision
    stop_reason: StopReason
    rounds: int
    confidence: float


@dataclass
class PublishSpy:
    """자동 발행 감시(4계약 ④). 하네스 경로에서 절대 호출되지 않아야 한다."""

    calls: int = 0

    def publish(self, *_a: Any, **_k: Any) -> None:
        self.calls += 1


def run_reference_delta_loop(
    *,
    round0: Mapping[str, Any],
    regenerate: Callable[[ScoringVerdict], Mapping[str, Any]],
    scorer: HybridScorer,
    context: Mapping[str, Any],
    k: int = 2,
) -> LoopOutcome:
    """delta층 정지 사유 5종 값 선택 규칙을 적용하는 **페이크 지휘자**(테스트 전용).

    `repair.run_delta_repair_loop`와 동형이나 하네스 스코어러 verdict(`.unsafe`·`.passed`·
    `.finding_keys`)를 직접 읽는다. 자동 발행 없음(4계약 ④ — 영속은 호출자 몫). 실 지휘 루프는
    소비자 SPEC 소유이며 이 함수는 **채점 함수 계약**만 검증한다.
    """
    v = scorer.score(layer="delta", mode="per_card", target=round0, context=context)
    if v.unsafe:
        return LoopOutcome(round0, Decision.FAIL, StopReason.ROUND0_UNSAFE, 0, v.confidence)
    if v.passed:
        return LoopOutcome(round0, Decision.PASS, StopReason.PASS, 0, v.confidence)

    current: Mapping[str, Any] = round0
    prev = v.finding_keys()
    for round_no in range(1, k + 1):
        candidate = regenerate(v)
        cv = scorer.score(layer="delta", mode="per_card", target=candidate, context=context)
        if cv.unsafe:
            # 재생성분 안전 검사 실패 — 그 라운드 정지(직전 안전 산출 유지).
            return LoopOutcome(current, Decision.FAIL, StopReason.REJECTED_UNSAFE, round_no, v.confidence)
        current = candidate
        if cv.passed:
            return LoopOutcome(candidate, Decision.PASS, StopReason.PASS, round_no, cv.confidence)
        cur = cv.finding_keys()
        if not (cur < prev):  # 부분집합으로도 감소 안 함 → 조기 정지.
            return LoopOutcome(candidate, Decision.FAIL, StopReason.NO_PROGRESS, round_no, cv.confidence)
        prev = cur
        v = cv
    return LoopOutcome(current, Decision.FAIL, StopReason.K_REACHED, k, v.confidence)


def sequenced_regenerate(*outcomes: Mapping[str, Any]) -> Callable[[ScoringVerdict], Mapping[str, Any]]:
    """재생성 산출 큐(순차 소비) — 페이크 지휘 루프의 생성기 대역."""
    queue = list(outcomes)

    def _regen(_verdict: ScoringVerdict) -> Mapping[str, Any]:
        return queue.pop(0)

    return _regen


@dataclass(frozen=True)
class ViewLoopOutcome:
    """뷰층 페이크 지휘 루프 종료 결과 — 3종 정지 어휘(안전 2종 없음)."""

    final: Mapping[str, Any]
    decision: Decision
    stop_reason: ViewStopReason
    rounds: int
    confidence: float


def run_reference_view_loop(
    *,
    round0: Mapping[str, Any],
    retry: Callable[[ScoringVerdict], Mapping[str, Any]],
    scorer: HybridScorer,
    context: Mapping[str, Any],
    k_view: int = 1,
) -> ViewLoopOutcome:
    """뷰층 정지 어휘 3종(pass·k_reached·no_progress)을 적용하는 **페이크 지휘자**(대역, 테스트).

    뷰층 스코어러는 **안전 union 미주입**이라 unsafe가 발생하지 않는다 — 안전 2종 정지 사유는 구조적으로
    발급 불가. K_view는 잡 설정(delta K=2 고정과 다름).
    """
    v = scorer.score(layer="view", mode="whole_view", target=round0, context=context)
    if v.passed:
        return ViewLoopOutcome(round0, Decision.PASS, ViewStopReason.PASS, 0, v.confidence)

    current: Mapping[str, Any] = round0
    prev = v.finding_keys()
    for round_no in range(1, k_view + 1):
        candidate = retry(v)
        cv = scorer.score(layer="view", mode="whole_view", target=candidate, context=context)
        current = candidate
        if cv.passed:
            return ViewLoopOutcome(candidate, Decision.PASS, ViewStopReason.PASS, round_no, cv.confidence)
        cur = cv.finding_keys()
        if not (cur < prev):
            return ViewLoopOutcome(
                candidate, Decision.FAIL, ViewStopReason.NO_PROGRESS, round_no, cv.confidence
            )
        prev = cur
        v = cv
    return ViewLoopOutcome(current, Decision.FAIL, ViewStopReason.K_REACHED, k_view, v.confidence)
