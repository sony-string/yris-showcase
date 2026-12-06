"""T 운영 —(골든셋 수확 매핑)·(T 활성 라우팅 + pipeline_job T 스냅샷 단일 채널).

대상: `harness.t_ops`. T = 잡 설정 단일 채널(enrich_threshold_t) — pipeline_job 스냅샷 감사.
"""

from __future__ import annotations

from harness.t_ops import (
    HarvestLabel,
    HumanOutcome,
    harvest_label,
    route_needs_human,
    t_from_config,
)
from harness.verdict import Decision, Finding, ScoringVerdict
from harness.vocab import DeltaCriterion, Layer

from tests.support.builders import config_snapshot

_ACTIVE_T = 0.85


def _verdict(*, decision=Decision.FAIL, confidence=0.9, findings=()):
    return ScoringVerdict(decision=decision, confidence=confidence, findings=tuple(findings))


# ──: needs-human 사람 처리 결과 → 골든셋 라벨 수확(결정적 매핑, 승인 2종) ─
def test_harvest_label_maps_human_outcome_deterministically() -> None:
    assert harvest_label(HumanOutcome.APPROVED_UNCHANGED) is HarvestLabel.FALSE_POSITIVE  # 과잉 지적
    assert harvest_label(HumanOutcome.APPROVED_AFTER_EDIT) is HarvestLabel.TRUE_POSITIVE  # 정탐


def test_harvest_outcomes_are_the_two_spec_approval_paths() -> None:
    # 하네스 골든 수확 = 승인 2종만(후보 기각 부정 라벨은 채널 — 섞지 않는다).
    assert {o.value for o in HumanOutcome} == {"approved_unchanged", "approved_after_edit"}


# ──: T 활성 모드 → 심판 fail/신뢰도<T → needs-human + pipeline_job 스냅샷 ──
def test_active_mode_routes_judge_failure() -> None:
    finding = Finding(DeltaCriterion.TOPICALITY.value, "k", "r")
    judge_fail = _verdict(decision=Decision.FAIL, findings=[finding])
    assert route_needs_human(Layer.DELTA, judge_fail, t=_ACTIVE_T) is True


def test_active_mode_routes_confidence_below_t() -> None:
    low_conf = _verdict(decision=Decision.PASS, confidence=0.2, findings=[])
    assert route_needs_human(Layer.DELTA, low_conf, t=_ACTIVE_T) is True


def test_active_mode_passes_high_confidence_clean_verdict() -> None:
    good = _verdict(decision=Decision.PASS, confidence=0.95, findings=[])
    assert route_needs_human(Layer.DELTA, good, t=_ACTIVE_T) is False


def test_t_from_config_reads_single_channel_matching_pipeline_job_snapshot() -> None:
    # 하네스 T = enrich_threshold_t 단일 채널. pipeline_job.config_snapshot에 동일 값 스냅샷.
    config = config_snapshot(enrich_t=0.85)
    assert t_from_config(config) == 0.85
    assert config.as_snapshot()["enrich_threshold_t"] == 0.85


def test_t_from_config_reads_from_snapshot_dict() -> None:
    snapshot = {"enrich_threshold_t": 0.7}
    assert t_from_config(snapshot) == 0.7
