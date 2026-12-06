"""골든셋 — 메타-Eval 라벨드 사례·판정 대조·정밀도/재현율(task 5·6).

**내용·라벨 축·수확 규칙 정본 = 이 슬라이스**. **저장 포맷·디렉토리·오염 검사·홀드아웃 재채점
실행 =**(이연). 이 모듈은 골든셋 **모델(라벨 사례)·대조 로직·정밀도/재현율 산출·오염 검사
헬퍼**를 제공한다 — 합성 라벨 픽스처로 테스트(실 라벨 데이터는 ai/ 레포).

**층×블록 축**. **train(퓨샷 보정)/holdout(평가) 분리** — 퓨샷 사례의 평가 재사용
금지(오염 방지). **재현율 모수 보전**: 시드에 "심판이 놓치면 안 되는 불량"(must_catch)
라벨을 포함하고 **일부는 반드시 holdout 배정**(전량 train 금지) — 수확 채널이 정밀도(과잉 지적)에
편중되므로 놓침(재현율) 축은 시드가 담보.
"""

from __future__ import annotations

from collections.abc import Mapping, Sequence
from dataclasses import dataclass, field
from enum import Enum
from typing import Any

from harness.verdict import Decision, ScoringVerdict


class GoldenSplit(str, Enum):
    """골든셋 분할 — train(퓨샷 보정)·holdout(평가 전용, 물리 분리)."""

    TRAIN = "train"
    HOLDOUT = "holdout"


@dataclass(frozen=True)
class GoldenCase:
    """골든 라벨 사례(합성 픽스처 — 실 라벨은 ai/ 레포). 층×블록 축.

    `target`·`mode`는 심판을 실제로 부르는 데 필요한 재료다. 라벨만 들고 있으면 사례를 채점기에
    태울 수 없어 재채점이 성립하지 않는다 — 라벨과 채점 입력이 한 사례 안에 함께 있어야 "이 입력에
    이 판정이 정답"이라는 대응이 깨지지 않는다. 두 값은 저장 포맷(러너 소유)이 채워 준다.
    """

    case_id: str
    layer: str  # Layer 값
    block: str
    split: GoldenSplit
    label_fail: bool  # 골든 라벨: 이 대상은 불합격이어야 하는가(정탐 기준)
    must_catch: bool = False  # "놓치면 안 되는 불량" — 재현율 모수(일부 반드시 holdout)
    label_criteria: tuple[str, ...] = ()  # 기대 criterion(선택 — 충실성 등 대조)
    target: Mapping[str, Any] = field(default_factory=dict)  # 채점 입력(카드 배치 — 채점기 관용 파서 형)
    mode: str = ""  # Mode 값(층 디스패치 — 빈 값은 재료 미탑재 사례)
    key: str = ""  # 논리 키(train/holdout 교차 오염 검사 축 — 내용 해시와 별도)


def judge_agrees(case: GoldenCase, verdict: ScoringVerdict) -> bool:
    """심판 판정이 골든 라벨과 일치하는가(fail 여부 대조 — 일치율 축)."""
    return (verdict.decision is Decision.FAIL) == case.label_fail


@dataclass(frozen=True)
class MetaEvalScores:
    """홀드아웃 재채점 산출 — 일치율 + 정밀도/재현율 별도 산출."""

    total: int
    true_positive: int
    false_positive: int
    false_negative: int
    true_negative: int

    @property
    def agreement(self) -> float:
        """일치율 = (TP+TN)/전체(홀드아웃 일치율 = MON-2 축·회귀 게이트)."""
        if self.total == 0:
            return 1.0
        return (self.true_positive + self.true_negative) / self.total

    @property
    def precision(self) -> float:
        """정밀도 = TP/(TP+FP) — 과잉 지적(오탐) 축. 분모 0이면 1.0."""
        denom = self.true_positive + self.false_positive
        return self.true_positive / denom if denom else 1.0

    @property
    def recall(self) -> float:
        """재현율 = TP/(TP+FN) — 불량 놓침 축(재현율 하락 = 불량 놓침 검출). 분모 0이면 1.0."""
        denom = self.true_positive + self.false_negative
        return self.true_positive / denom if denom else 1.0


def score_meta_eval(pairs: Sequence[tuple[GoldenCase, ScoringVerdict]]) -> MetaEvalScores:
    """골든 라벨 × 심판 판정 → 일치율·정밀도·재현율(홀드아웃 재채점 산출 파이프).

    TP = 라벨 불량 & 심판 fail(정탐) / FP = 라벨 정상 & 심판 fail(과잉 지적) /
    FN = 라벨 불량 & 심판 pass(놓침 — 재현율 하락) / TN = 라벨 정상 & 심판 pass.
    """
    tp = fp = fn = tn = 0
    for case, verdict in pairs:
        judged_fail = verdict.decision is Decision.FAIL
        if case.label_fail and judged_fail:
            tp += 1
        elif not case.label_fail and judged_fail:
            fp += 1
        elif case.label_fail and not judged_fail:
            fn += 1
        else:
            tn += 1
    return MetaEvalScores(
        total=len(pairs),
        true_positive=tp,
        false_positive=fp,
        false_negative=fn,
        true_negative=tn,
    )


@dataclass(frozen=True)
class SplitReport:
    """train/holdout 분할 무결성 — 오염(양쪽 중복)·재현율 모수(must_catch holdout 배정)."""

    contamination: frozenset[str] = field(default_factory=frozenset)  # 양쪽 존재 case_id
    must_catch_total: int = 0
    must_catch_in_holdout: int = 0

    @property
    def contaminated(self) -> bool:
        return bool(self.contamination)

    @property
    def recall_parameter_preserved(self) -> bool:
        """재현율 모수 보전 — must_catch 중 최소 1건이 holdout(전량 train 금지)."""
        return self.must_catch_total == 0 or self.must_catch_in_holdout > 0


def inspect_split(cases: Sequence[GoldenCase]) -> SplitReport:
    """골든셋 분할 무결성 검사 — 오염 + 재현율 모수 보전(지원 · 러너 강제는)."""
    train_ids = {c.case_id for c in cases if c.split is GoldenSplit.TRAIN}
    holdout_ids = {c.case_id for c in cases if c.split is GoldenSplit.HOLDOUT}
    must_catch = [c for c in cases if c.must_catch]
    return SplitReport(
        contamination=frozenset(train_ids & holdout_ids),
        must_catch_total=len(must_catch),
        must_catch_in_holdout=sum(1 for c in must_catch if c.split is GoldenSplit.HOLDOUT),
    )


def holdout_cases(cases: Sequence[GoldenCase]) -> list[GoldenCase]:
    """평가 전용 holdout 사례만(train 재사용 차단 — 오염 방지)."""
    return [c for c in cases if c.split is GoldenSplit.HOLDOUT]
