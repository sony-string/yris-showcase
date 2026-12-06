"""T 운영 — 워밍업/활성 라우팅·pipeline_job T 스냅샷·골든셋 수확 매핑(task 6).

**T = pass 판정 임계**. 위치·주입 채널만 이 슬라이스가 확정하고 **최종값은 🔴 운영 보류**(정본
운영 임계와 같은 채널). T는 **잡 설정의 단일 채널**(T와 단일 채널)에서
읽는다: 스캐폴드 `JobConfigSnapshot.enrich_threshold_t`. 잡 시작 시 `pipeline_job.config_snapshot`에
스냅샷되므로, 어떤 T로 판정했는지 잡 단위 감사가 가능하다.

⚠️ **판단 지점(보고)**: 하네스 pass 임계 T를 스캐폴드의 `enrich_threshold_t`와 **단일 채널**로
소비한다("단일 채널" 준수 · config.py 무수정). 별도 `harness_pass_threshold_t`
필드를 추가하려면 소유 config.py 수정이 필요해 병렬 세션 파급 위험이 있어 유보한다.

**초기 정책 = 기록-전용 워밍업**: SC-1 온보딩 동안 LLM 심판 pass/fail 라우팅 비활성(판정·
신뢰도·finding 기록만) — needs-human 라우팅은 **결정적 검사 실패분만**(+안전·파싱 실패). T 잠금(≥1.0)
= 워밍업(`condition_confidence = (t<1.0)…` 동형). 활성 모드: 심판 fail 또는 신뢰도<T →
needs-human.
"""

from __future__ import annotations

from collections.abc import Sequence
from enum import Enum
from typing import Any

from harness.verdict import Decision, Finding, ScoringVerdict
from harness.vocab import Layer, deterministic_criteria_for

# T 잠금 경계 — T ≥ 이 값이면 워밍업(자동화/라우팅 잠금). T 잠금(≥1.0)과 동형.
WARMUP_T_LOCK = 1.0


class HarnessMode(str, Enum):
    """하네스 운영 모드 — T 값에서 파생(기록-전용 워밍업 / T 활성)."""

    WARMUP = "warmup"  # 기록 전용 — 결정적 검사 실패분만 needs-human 라우팅
    ACTIVE = "active"  # T 활성 — 심판 fail·신뢰도<T → needs-human 라우팅


def mode_for(t: float) -> HarnessMode:
    """T 값 → 운영 모드. T ≥ 잠금값(1.0)이면 워밍업(자동화 잠금)."""
    return HarnessMode.WARMUP if t >= WARMUP_T_LOCK else HarnessMode.ACTIVE


def t_from_config(config: Any) -> float:
    """잡 설정에서 하네스 T 스냅샷(단일 채널 = enrich_threshold_t).

    `JobConfigSnapshot`(속성) 또는 `config_snapshot` dict 둘 다 관용(pipeline_job 스냅샷 대조).
    """
    if hasattr(config, "enrich_threshold_t"):
        return float(config.enrich_threshold_t)
    return float(config["enrich_threshold_t"])


def _has_deterministic_finding(layer: Layer | str, findings: Sequence[Finding]) -> bool:
    det = deterministic_criteria_for(layer)
    return any(f.criterion in det for f in findings)


def route_needs_human(layer: Layer | str, verdict: ScoringVerdict, *, t: float) -> bool:
    """판정 → needs-human 라우팅 여부(지휘자가 이 규칙으로 게시 큐 신호 결정).

    - 안전 불안전·파싱 실패는 모드 무관 항상 라우팅(fail-open 금지).
    - **워밍업**: 결정적 검사 실패분만(LLM 심판 fail·저신뢰도는 기록만).
    - **활성**: 심판 fail(finding 존재) 또는 신뢰도<T.
    """
    if verdict.parse_failed or verdict.unsafe:
        return True
    if mode_for(t) is HarnessMode.WARMUP:
        return _has_deterministic_finding(layer, verdict.findings)
    return verdict.decision is Decision.FAIL or verdict.confidence < t


# ── 골든셋 운영 수확 매핑(결정적) ──────────────────────
class HumanOutcome(str, Enum):
    """needs-human 뷰의 사람 처리 결과(하네스 골든 수확은 승인 2종만).

    ※ enrich 후보 기각(`enrich_reject`)의 신뢰도 축 부정 라벨은 ** 채널**이지 이 하네스 골든
    수확이 아니다(boundary — 섞지 않는다).
    """

    APPROVED_UNCHANGED = "approved_unchanged"  # 수정 없이 승인
    APPROVED_AFTER_EDIT = "approved_after_edit"  # 수정 후 승인


class HarvestLabel(str, Enum):
    """수확된 골든 라벨(심판 판정의 정밀도 축)."""

    FALSE_POSITIVE = "false_positive"  # 심판 과잉 지적(오탐 방향) — 수정 없이 승인
    TRUE_POSITIVE = "true_positive"  # 정탐 — 수정 후 승인


def harvest_label(outcome: HumanOutcome) -> HarvestLabel:
    """사람 처리 결과 → 골든 라벨(결정적 매핑 · 별도 라벨링 노동 0).

    수정 없이 승인 = 과잉 지적(오탐) / 수정 후 승인 = 정탐. 워밍업 기록도 같은 채널로 합류.
    """
    mapping = {
        HumanOutcome.APPROVED_UNCHANGED: HarvestLabel.FALSE_POSITIVE,
        HumanOutcome.APPROVED_AFTER_EDIT: HarvestLabel.TRUE_POSITIVE,
    }
    return mapping[outcome]
