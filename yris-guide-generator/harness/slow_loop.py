"""느린 루프 — 루브릭 무효화·홀드아웃 재채점 트리거·회귀 게이트(롤백)·드리프트 경보(task 5).

느린 루프 = "하네스가 깎여나가는" 과정이 과적합이 아닌 **측정 가능한 최적화**가 되게 하는 가드레일.
홀드아웃 재채점 **실행 파이프·오염 검사 러너는 eval 슬라이스 소유** — 이 모듈은 **판정
로직**(루브릭 변경 감지·옛 채점 무효화·롤백 판정·드리프트 경보)을 제공한다.

**드리프트 경보 임계**(블록별 pass율 급변)·블록별 pass율 기준 = **운영 🔴**("하네스
pass율 드리프트 기준"과 동일 임계 채널). 이 슬라이스는 위치·초기 보수값만.
"""

from __future__ import annotations

from collections.abc import Mapping, Sequence
from dataclasses import dataclass

from harness.quality_review import QualityReviewRecord

# 블록별 pass율 급변 초기 보수 임계(|Δ| — 운영 🔴). 절대 기준은 운영 튜닝.
DEFAULT_DRIFT_THRESHOLD = 0.2


def rubric_changed(old_hash: str, new_hash: str) -> bool:
    """루브릭 버전(프롬프트+퓨샷 해시) 변경 여부(프롬프트는 중앙 버전드 자산)."""
    return old_hash != new_hash


def holdout_rescore_required(old_hash: str, new_hash: str) -> bool:
    """루브릭 해시 변경 = 옛 채점 무효화 + 홀드아웃 전체 재채점 트리거(회귀 게이트)."""
    return rubric_changed(old_hash, new_hash)


def stale_scorings(
    records: Sequence[QualityReviewRecord], current_rubric_hash: str
) -> list[QualityReviewRecord]:
    """현재 루브릭과 다른 옛 채점(무효화 후보 — 전 대상 재채점).

    루브릭 해시 변경 = 옛 채점 자동 무효화. content-addressed 멱등 스킵과 별개(그건 동일 루브릭 전용).
    """
    return [r for r in records if r.rubric_hash != current_rubric_hash]


@dataclass(frozen=True)
class RegressionGate:
    """홀드아웃 일치율 회귀 게이트 — 기준선 대비 하락 시 롤백(느린 루프)."""

    baseline_agreement: float

    def rolled_back(self, new_agreement: float) -> bool:
        """홀드아웃 일치율 하락 = 롤백 신호(같거나 높으면 통과)."""
        return new_agreement < self.baseline_agreement


@dataclass(frozen=True)
class DriftAlert:
    """블록별 pass율 급변 경보."""

    block: str
    prev_pass_rate: float
    now_pass_rate: float
    delta: float


def detect_drift(
    prev_by_block: Mapping[str, float],
    now_by_block: Mapping[str, float],
    *,
    threshold: float = DEFAULT_DRIFT_THRESHOLD,
) -> list[DriftAlert]:
    """블록별 pass율 급변(|Δ| > 임계) 경보 목록. 임계 = 운영 🔴.

    전 블록 공통 판정(하드코딩 분기 0 — 블록 키를 인자로 순회, 동형).
    """
    alerts: list[DriftAlert] = []
    for block in sorted(set(prev_by_block) & set(now_by_block)):
        prev = prev_by_block[block]
        now = now_by_block[block]
        if abs(now - prev) > threshold:
            alerts.append(DriftAlert(block=block, prev_pass_rate=prev, now_pass_rate=now, delta=now - prev))
    return alerts
