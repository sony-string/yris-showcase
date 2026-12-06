"""delta층 수리 루프(K=2) — extract가 지휘, 채점 함수 교대 호출(통합).

extract는 **추출×리뷰×수리 서브그래프**를 지휘한다 — 생성기(call.generate_grounded)↔delta층 채점
함수를 K=2로 교대 호출하고, 루프 종료 시 판정·정지 사유를 `quality_review`에 영속한다
(기록 주체 = 지휘자인 이 슬라이스, 테이블 계약 = 소유).

채점 함수·정지 사유 enum·quality_review 기록 헬퍼는 **문서 계약**대로 **로컬 Protocol**에
코딩하고 테스트는 **고정 판정 픽스처**로 돌린다. 배선 현황: `DeltaLayerScorer`는
`pipeline.scoring_bridge.GroundingDeltaScorer`로 실물 접속됐고, `QualityReviewRecorder`는
**미배선**이다(대상 논리 키·content-addressed id의 원천이 이 슬라이스 레코드에 없어 설계 확정
필요 — 아래 "통합 시 치환" 마커). 하네스는 자문(게시 직접 차단 없음) — delta는 추출·그라운딩이
산출하고 이 루프는 품질 개선·needs-human 신호만 낸다.
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from enum import Enum
from typing import TYPE_CHECKING, Protocol, runtime_checkable

from observability.trace import set_current_loop_round

if TYPE_CHECKING:
    from collections.abc import Callable, Sequence

    from pipeline.extract.grounding import GroundingOutcome


class Decision(str, Enum):
    """채점 함수 판정(구조화 판정)."""

    PASS = "pass"
    FAIL = "fail"


class StopReason(str, Enum):
    """delta층 정지 사유 5종(문면 그대로 — 계약, 통합 시 치환)."""

    PASS = "pass"  # 심판 합격
    K_REACHED = "k_reached"  # 재작성 상한 소진에도 불합격
    REJECTED_UNSAFE = "rejected_unsafe"  # 재생성분이 안전 검사(중앙 union) 실패 — 그 라운드 정지
    NO_PROGRESS = "no_progress"  # 직전 라운드 finding이 부분집합으로도 감소하지 않음 — 조기 정지
    ROUND0_UNSAFE = "round0_unsafe"  # 0라운드 원본이 안전 검사 실패 — 수리 없이 즉시 정지
    JUDGE_UNAVAILABLE = "judge_unavailable"  # 심판 무판정(호출·파싱 전부 실패) — 즉시 정지


@dataclass(frozen=True)
class Finding:
    """구조화 판정의 finding — criterion(닫힌 enum)·대상 지점·사유·근거·수리 지향 지적."""

    criterion: str  # 닫힌 enum(harness/ 코드 정본 — 토픽성·구체성·근접 중복·자기완결성 등)
    target: str  # 대상 지점 논리 키(카드의 delta 키 — no_progress 비교 축)
    reason: str
    evidence_line: int | None = None  # 입력 내 위치 인용(근거 실재는 결정적 후처리 검증)
    repair_note: str = ""  # 수리 지향 지적(지휘자의 재생성 프롬프트 입력)


@dataclass(frozen=True)
class ScoreVerdict:
    """채점 함수 출력 — {판정, 신뢰도, findings[]}. pass/fail만 주지 않는다.

    `judge_unavailable` = 심판이 **산출을 보지 못했다**(재호출 상한까지 호출·파싱 전부 실패).
    불합격인 것은 같지만 이유의 종류가 다르다 — 지적이 비어 있는 것이 정상이고, 재생성으로 나아질
    수 있는 상태가 아니다. 이 축이 없으면 수리 루프가 무판정을 평범한 불합격으로 읽어 빈 지적끼리
    비교하다 `no_progress`로 접히고, 기록에는 인프라 장애가 **내용 판정**으로 남는다.
    `judge_failures` = 그 무판정에 이른 시도별 실패 종류(`call:<예외>`·`parse:<사유>`) — 운영에서
    서버 로그 없이 원인을 가르는 유일한 재료라 판정 기록까지 실어 보낸다.
    """

    decision: Decision
    confidence: float
    findings: Sequence[Finding] = field(default_factory=tuple)
    judge_unavailable: bool = False
    judge_failures: tuple[str, ...] = ()

    def finding_keys(self) -> frozenset[tuple[str, str]]:
        """no_progress 비교 키 = criterion×대상 논리 키(재생성 라운드 관통)."""
        return frozenset((f.criterion, f.target) for f in self.findings)


def render_repair_notes(verdict: ScoreVerdict) -> str:
    """심판 finding → 재생성 프롬프트의 수리 지향 섹션(결정적 직렬화 — findings 순서 그대로).

    `repair_note`의 계약("지휘자의 재생성 프롬프트 입력")을 실체화하는 유일한 렌더다 — 재생성 콜이
    무슨 지적을 받았는지가 관측 프롬프트 실물로 남는다(전문 반출 계열이라 Langfuse에서 검증 가능).
    """
    lines = []
    for f in verdict.findings:
        anchor = f" (근거 라인 {f.evidence_line})" if f.evidence_line is not None else ""
        note = f" → 수리: {f.repair_note}" if f.repair_note else ""
        lines.append(f"- [{f.criterion}] {f.target}: {f.reason}{anchor}{note}")
    return "\n".join(lines)


def render_previous_output(outcome: GroundingOutcome) -> str:
    """그라운딩 통과 delta → 재생성 프롬프트의 직전 산출 섹션(결정적 직렬화 — grounded 순서 그대로).

    critique-and-revise의 앞판 — 직전 산출 없이 지적만 실으면 재생성이 백지 재추출로 퇴화해
    비지적 사실까지 churn한다(조기 정지의 finding 감소 비교도 실질을 잃는다). 항목 키는 채점 카드
    키와 같은 어휘(`entity_kind:name` — `scoring_bridge.grounding_cards`)라 심판 지적의 대상과
    직전 산출 항목이 프롬프트 안에서 대응된다. payload·근거 라인 번호만 싣는다(quote는 이미
    그라운딩 검증 후 버려졌다 — 원문 비저장 유지).
    """
    lines = []
    for g in outcome.grounded:
        d = g.delta
        cite_lines = ",".join(str(c.line) for c in g.citations)
        payload = json.dumps(dict(d.payload), ensure_ascii=False, sort_keys=True)
        # 이어받을 항목 지목도 함께 싣는다. 이 필드는 그 delta의 **fold 키 정체성을 정하는 값**인데,
        # 빠뜨리면 재생성이 「무엇을 이어받았는지」를 모른 채 후보 열거에서 다시 고르게 되고 적법한
        # 다른 후보로 옮겨 지목해도 파싱·민팅이 전부 통과한다 — 같은 사실이 다른 기존 카드에 얹혀
        # 그 항목 서술을 덮는다. 다른 필드는 전부 되싣는데 키를 정하는 필드만 재도출에 맡기는 것은
        # 「지적 항목만 수정, 나머지 유지」 계약이 이 필드에서만 깨진다는 뜻이다.
        pointer = f", 이어받음 {d.continues}" if d.continues else ""
        lines.append(
            f"- [{d.entity_kind.value}:{d.name}] ({d.kind.value}{pointer},"
            f" 근거 라인 {cite_lines}) {payload}"
        )
    return "\n".join(lines)


@runtime_checkable
class DeltaLayerScorer(Protocol):
    """delta층 채점 함수 경계(소유 — 배선 = `scoring_bridge.GroundingDeltaScorer`).

    순수(부수효과 0·DB 무접근 — 4계약①). 안전 축 재료(작품×회차)는 노드가 단위마다 바인딩한다
    (`extract.node.HarnessBinder`) — 이 Protocol이 인자로 못 싣기 때문.
    """

    def score(self, outcome: GroundingOutcome) -> ScoreVerdict:
        """카드 배치 채점 — per_card 모드. 자기 회차 카드만(fresh-only, 4계약③)."""
        ...


# 안전 검사 = 중앙 union 소비의 결정적 검사(별도 어휘 목록 금지 — 이름 우주 통일).
# outcome이 안전하면 True. 구현은 gates.policy.NameExposurePolicy union 소비(노드가 주입).
SafetyCheck = "Callable[[GroundingOutcome], bool]"


@dataclass(frozen=True)
class RepairResult:
    """수리 루프 종료 결과 — 최종 산출·판정·정지 사유·라운드 수·신뢰도(quality_review 영속 재료)."""

    final: GroundingOutcome
    decision: Decision
    stop_reason: StopReason
    rounds: int  # 실제 수행 재생성 라운드 수(0 = round0에서 종료)
    confidence: float  # final에 대응하는 마지막 채점 신뢰도(round0_unsafe면 채점 전이라 0.0)
    # 마지막 채점의 지적 목록 — **정체·상한 소진의 사유가 사는 자리**다. 판정만 남기면 기록에
    # "지적 집합이 줄지 않았다"만 남고 무엇이 지적됐는지는 실행을 다시 해야 알 수 있었다.
    # 안전 정지(round0_unsafe)는 채점 전이라 비어 있다.
    findings: tuple[Finding, ...] = ()
    # 무판정 정지(judge_unavailable)의 시도별 실패 종류 — 그 정지에서 findings는 정상적으로 비므로
    # 「왜 판정이 없나」를 말할 수 있는 값이 이것뿐이다.
    judge_failures: tuple[str, ...] = ()


def run_delta_repair_loop(
    *,
    round0: GroundingOutcome,
    regenerate: Callable[[ScoreVerdict, GroundingOutcome], GroundingOutcome],
    scorer: DeltaLayerScorer,
    safety_check: Callable[[GroundingOutcome], bool],
    k: int = 2,
) -> RepairResult:
    """생성기↔채점 함수 교대 호출(K=2). 정지 사유 5종 규칙(값별 발생 조건 그대로).

    round0 안전 검사 → 채점 → 불합격 시 재생성(K회) — 각 라운드 안전 검사·진행(finding 감소) 검사.
    재생성 콜백은 (직전 심판, 그 심판이 채점한 직전 산출)을 받는다 — critique-and-revise: 지적
    항목만 수정·제거·보강하고 나머지는 유지하는 재생성의 입력 계약(뷰층 `repair(current, judgment)`
    동형). 자동 발행 없음(4계약④ — 판정·정지 사유는 호출자가 영속). 하네스 자문이라 delta 자체는
    유지된다.
    """
    if not safety_check(round0):
        return RepairResult(round0, Decision.FAIL, StopReason.ROUND0_UNSAFE, rounds=0, confidence=0.0)
    verdict = scorer.score(round0)
    confidence = verdict.confidence  # 마지막 채점 신뢰도 — final(current)에 대응.
    if verdict.judge_unavailable:
        return _unjudged(round0, verdict, rounds=0)
    if verdict.decision is Decision.PASS:
        return RepairResult(
            round0, Decision.PASS, StopReason.PASS, rounds=0, confidence=confidence,
            findings=tuple(verdict.findings),
        )

    current = round0
    prev_keys = verdict.finding_keys()
    for round_no in range(1, k + 1):
        # 라운드 좌표(관측 채널) — 이 라운드의 재생성·재채점 콜이 트레이스에서 r{n}으로 묶인다.
        set_current_loop_round(round_no)
        candidate = regenerate(verdict, current)
        if not safety_check(candidate):
            # 재생성분이 안전 검사 실패 — 그 라운드 정지(직전 안전 산출·그 신뢰도 유지).
            return RepairResult(
                current, Decision.FAIL, StopReason.REJECTED_UNSAFE, rounds=round_no,
                confidence=confidence, findings=tuple(verdict.findings),
            )
        verdict = scorer.score(candidate)
        confidence = verdict.confidence
        current = candidate
        if verdict.judge_unavailable:
            return _unjudged(candidate, verdict, rounds=round_no)
        if verdict.decision is Decision.PASS:
            return RepairResult(
                candidate, Decision.PASS, StopReason.PASS, rounds=round_no, confidence=confidence,
                findings=tuple(verdict.findings),
            )
        cur_keys = verdict.finding_keys()
        if not (cur_keys < prev_keys):  # 부분집합으로도 감소하지 않음 → 조기 정지.
            return RepairResult(
                candidate, Decision.FAIL, StopReason.NO_PROGRESS, rounds=round_no,
                confidence=confidence, findings=tuple(verdict.findings),
            )
        prev_keys = cur_keys
    return RepairResult(
        current, Decision.FAIL, StopReason.K_REACHED, rounds=k, confidence=confidence,
        findings=tuple(verdict.findings),
    )


def _unjudged(current: GroundingOutcome, verdict: ScoreVerdict, *, rounds: int) -> RepairResult:
    """심판 무판정 → **즉시 정지**. 재생성은 무의미하고, 사유는 그 사실 그대로 남긴다.

    재생성을 돌리지 않는 이유가 둘이다. 하나는 뜻이다 — 지적이 없는데 무엇을 고치라고 다시 만드는
    것은 「심판이 죽었으니 산출을 흔들어 보자」이지 critique-and-revise가 아니다. 다른 하나는 비용
    이다: 심판이 죽는 흔한 원인이 호출 실패(쿼터·장애)인데, 그 상태에서 라운드를 더 도는 것은 같은
    실패를 재시도 사다리째 한 벌 더 태우는 일이다(실측: 429로 막힌 런에서 블록당 심판 재시도 사다리
    두 벌 = 약 19분이 그렇게 나갔다).

    판정은 FAIL로 남긴다 — 무판정을 통과로 접으면 fail-open이다.
    """
    return RepairResult(
        current,
        Decision.FAIL,
        StopReason.JUDGE_UNAVAILABLE,
        rounds=rounds,
        confidence=verdict.confidence,
        findings=tuple(verdict.findings),
        judge_failures=tuple(verdict.judge_failures),
    )


# ── quality_review 기록 계약(소유 스키마 — 통합 시 치환) ──────
@dataclass(frozen=True)
class QualityReviewRecord:
    """루프 종료 판정 영속 레코드(`quality_review` 계약 — 층·대상·판정·정지 사유·신뢰도)."""

    anime_id: int
    episode_ordinal: int
    block: str
    layer: str  # 'delta'
    decision: Decision
    stop_reason: StopReason
    confidence: float
    rounds: int
    # 마지막 채점의 지적 목록 — 불합격 기록의 「무엇이」에 해당한다(뷰층은 이미 싣는다).
    findings: tuple[Finding, ...] = ()
    # 무판정 정지의 시도별 실패 종류 — 그 정지에서 지적은 정상적으로 비므로 사유 문구의 유일한 재료다.
    judge_failures: tuple[str, ...] = ()


@runtime_checkable
class QualityReviewRecorder(Protocol):
    """quality_review 기록 헬퍼 경계(소유 — **통합 시 치환**). 기록 실행은 지휘자."""

    def record(self, review: QualityReviewRecord) -> None: ...


@dataclass
class InMemoryQualityReviewRecorder:
    """테스트용 수집 recorder — 루프 종료 판정을 순서대로 보관(실물 치환 전 픽스처)."""

    records: list[QualityReviewRecord] = field(default_factory=list)

    def record(self, review: QualityReviewRecord) -> None:
        self.records.append(review)
