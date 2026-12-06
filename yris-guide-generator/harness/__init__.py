"""품질 하네스 2층 + 빠른/느린 루프(계약 코드 강제) — 소유.

편집 품질 심판("좋은 블록/뷰인가" — 생성과 분리)을 delta층·뷰층으로 구현한다. 사실 진위·스포일러·
과거 노출 선택은 **재판정하지 않는다**(기권 계약이 코드 강제). 전부 자문(게시 직접 차단 없음).

**이 슬라이스는 수리 루프를 지휘하지 않는다** — 순수 채점 함수 + 계약 정의만 제공한다(지휘는
소비자 몫). 공개 API 재수출(소비자 import 진입점):
"""

from __future__ import annotations

from harness.quality_review import (
    InMemoryQualityReviewRecorder,
    QualityReviewRecord,
    QualityReviewRecorder,
    build_record,
)
from harness.safety import SafetyResult, SafetyUnion, evaluate_safety
from harness.scoring import HybridScorer, JudgeParseError
from harness.stop_reason import (
    StopReason,
    ViewStopReason,
    allowed_stop_reasons,
    ensure_stop_reason,
)
from harness.verdict import Decision, Finding, ScoringVerdict
from harness.vocab import (
    DELTA_CRITERIA,
    VIEW_CRITERIA,
    DeltaCriterion,
    Layer,
    Mode,
    ViewCriterion,
    criteria_for,
)

__all__ = [
    "DELTA_CRITERIA",
    "VIEW_CRITERIA",
    "Decision",
    "DeltaCriterion",
    "Finding",
    "HybridScorer",
    "InMemoryQualityReviewRecorder",
    "JudgeParseError",
    "Layer",
    "Mode",
    "QualityReviewRecord",
    "QualityReviewRecorder",
    "SafetyResult",
    "SafetyUnion",
    "ScoringVerdict",
    "StopReason",
    "ViewCriterion",
    "ViewStopReason",
    "allowed_stop_reasons",
    "build_record",
    "criteria_for",
    "ensure_stop_reason",
    "evaluate_safety",
]
