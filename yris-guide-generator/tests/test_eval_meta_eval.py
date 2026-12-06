"""케이스 17·18·19·20·29·32 — 메타-Eval 재채점 3축.

재채점(rescore_*)은 라벨셋을 태워 **이진화 후 집계** 지표를 산출하고, **베이스 대비 회귀 비교는
게이트 내부**가 한다(케이스 축과 대칭 — 외부 하락 신호 미신뢰). 검역 재현율 하락 waiver 불가(17)·
검역 정밀도 하락 waiver 가능(18)·홀드아웃 하락 waiver 가능(19)·train/holdout 오염(20)·홀드아웃
재현율만 하락(29)·신뢰도 축 T-스냅샷 이진화 일치율 하락(32) + 베이스 지표 키 결손 = 회귀 간주(D).
"""

from __future__ import annotations

from pathlib import Path

import pytest
from evalset.baseline import Baseline
from evalset.errors import CaseLoadError
from evalset.gate import evaluate_gate
from evalset.meta_eval import (
    check_contamination,
    rescore_confidence,
    rescore_quarantine,
)
from evalset.waiver import (
    WAIVER_CONFIDENCE,
    WAIVER_HOLDOUT,
    WAIVER_QUARANTINE_PRECISION,
    WaiverEntry,
    Waivers,
)

from tests.support.eval_builders import meta_item, write_yaml


def _meta_gate(
    axis: str,
    result_metrics: dict[str, float],
    base_metrics: dict[str, float],
    *,
    waivers: Waivers | None = None,
):
    """단일 메타 축을 게이트에 태운다 — pr은 갱신본(스테일 회피), base 대비 회귀만 검사."""
    base = Baseline(meta={axis: {**base_metrics, "updated": "2026-07-18"}})
    pr = Baseline(meta={axis: {**result_metrics, "updated": "2026-07-22"}})  # 갱신됨(스테일 OK).
    return evaluate_gate(
        outcomes={},
        cases={},
        waivers=waivers or Waivers(),
        base_baseline=base,
        pr_baseline=pr,
        base_present=True,
        pr_adds_baseline=False,
        axis_results={axis: result_metrics},
    )


# ── 재채점 산출(이진화 후 집계) ─────────────────────────────────────
def test_rescore_quarantine_computes_precision_recall_from_binary_flags() -> None:
    """검역 재채점 — forward-bleed 플래그(이진) 정밀도·재현율(라벨별 이진화 후 집계)."""
    items = [meta_item("q1", gold=True), meta_item("q2", gold=True)]
    result = rescore_quarantine(items, flag_fn=lambda item: item.key == "q1")  # q2 놓침 → recall 0.5.
    assert result.metrics["recall"] == 0.5
    assert result.metrics["precision"] == 1.0


def test_rescore_confidence_binarizes_by_t_snapshot() -> None:
    """신뢰도 재채점 — 각 라벨의 판정 시점 T 스냅샷으로 이진화 후 물화 라벨 대비 일치율(케이스 32)."""
    items = [
        meta_item("c1", gold=True, t_snapshot=0.8),  # 0.9 ≥ 0.8 → promote == gold True.
        meta_item("c2", gold=True, t_snapshot=0.8),  # 0.7 < 0.8 → reject != gold True(불일치).
    ]
    scores = {"c1": 0.9, "c2": 0.7}
    result = rescore_confidence(items, score_fn=lambda item: scores[item.key])
    assert result.metrics["agreement"] == 0.5  # T 스냅샷 기준 이진화 일치율.


def test_rescore_confidence_rejects_missing_t_snapshot() -> None:
    """T 스냅샷 결손 라벨은 fail(무기준 이진화 금지 — CI가 현재 T로 이진화하는 갈림길 차단)."""
    items = [meta_item("c1", gold=True, t_snapshot=None)]
    with pytest.raises(CaseLoadError, match="T 스냅샷 결손"):
        rescore_confidence(items, score_fn=lambda item: 0.9)


# ── 게이트 내부 회귀 비교(케이스 축과 대칭) ─────────────────────────
def test_quarantine_recall_drop_is_not_waivable() -> None:
    """검역 재현율 하락(과소검출 = 누출 방향)은 waiver 효력 없음·fail(케이스 17)."""
    waivers = Waivers(entries={"meta/quarantine.recall": WaiverEntry("x", "2026-07-22", "#1")})
    gate = _meta_gate(
        "quarantine", {"precision": 1.0, "recall": 0.5}, {"precision": 1.0, "recall": 1.0}, waivers=waivers
    )
    assert not gate.passed
    assert any("quarantine.recall" in fail for fail in gate.meta_failures)  # waiver 무시.


def test_quarantine_precision_drop_is_waivable() -> None:
    """검역 정밀도 하락(과대검출 = 격리 폭증)은 별도 축·waiver 가능(케이스 18)."""
    result, base = {"precision": 0.5, "recall": 1.0}, {"precision": 1.0, "recall": 1.0}
    assert not _meta_gate("quarantine", result, base).passed  # waiver 없으면 fail.
    waivers = Waivers(entries={WAIVER_QUARANTINE_PRECISION: WaiverEntry("격리 튜닝", "2026-07-22", "#2")})
    assert _meta_gate("quarantine", result, base, waivers=waivers).passed  # waiver로 통과.


def test_holdout_drop_is_waivable_with_holdout_key() -> None:
    """홀드아웃 일치율 하락은 fail·유효 waiver 시 통과(케이스 19 — 자문 judge)."""
    result = {"agreement": 0.5, "precision": 0.5, "recall": 0.5}
    base = {"agreement": 1.0, "precision": 1.0, "recall": 1.0}
    assert not _meta_gate("holdout", result, base).passed
    waivers = Waivers(entries={WAIVER_HOLDOUT: WaiverEntry("루브릭 개정", "2026-07-22", "#3")})
    assert _meta_gate("holdout", result, base, waivers=waivers).passed


def test_holdout_recall_drop_detected_when_agreement_unchanged() -> None:
    """일치율 유지·재현율만 하락해도 축별 지표가 각각 베이스 비교돼 fail(케이스 29)."""
    result = {"agreement": 1.0, "precision": 1.0, "recall": 0.5}  # 재현율만 하락.
    base = {"agreement": 1.0, "precision": 1.0, "recall": 1.0}
    gate = _meta_gate("holdout", result, base)
    assert not gate.passed
    assert any("holdout.recall" in fail for fail in gate.meta_failures)
    assert not any("holdout.agreement" in fail for fail in gate.meta_failures)  # 일치율 하락 0.


def test_confidence_agreement_drop_fails_gate() -> None:
    """물화 라벨 대비 재채점 일치율(T 스냅샷 이진화)이 베이스보다 낮으면 fail·waiver 가능(케이스 32)."""
    items = [
        meta_item("c1", gold=True, t_snapshot=0.8),
        meta_item("c2", gold=True, t_snapshot=0.8),
    ]
    result = rescore_confidence(items, score_fn=lambda item: {"c1": 0.9, "c2": 0.7}[item.key])
    gate = _meta_gate("confidence", {"agreement": result.metrics["agreement"]}, {"agreement": 1.0})
    assert not gate.passed
    assert any("confidence.agreement" in fail for fail in gate.meta_failures)
    # waiver 가능 축.
    waivers = Waivers(entries={WAIVER_CONFIDENCE: WaiverEntry("과관용 튜닝", "2026-07-22", "#4")})
    assert _meta_gate("confidence", {"agreement": 0.5}, {"agreement": 1.0}, waivers=waivers).passed


def test_meta_regression_fails_when_base_metric_key_missing() -> None:
    """베이스 집계 절에 필수 지표 키가 결손이면 회귀 간주 fail(누락 키 무검출 차단 — Defect D)."""
    base = Baseline(meta={"quarantine": {"precision": 1.0, "updated": "2026-07-18"}})  # recall 키 결손.
    pr = Baseline(meta={"quarantine": {"precision": 1.0, "recall": 0.9, "updated": "2026-07-22"}})
    gate = evaluate_gate(
        outcomes={},
        cases={},
        waivers=Waivers(),
        base_baseline=base,
        pr_baseline=pr,
        base_present=True,
        pr_adds_baseline=False,
        axis_results={"quarantine": {"precision": 1.0, "recall": 0.9}},
    )
    assert not gate.passed
    assert any("recall" in fail and "결손" in fail for fail in gate.meta_failures)


# ── 오염 검사 ───────────────────────────────────────────────────────
def test_check_contamination_fails_when_case_in_both_train_and_holdout(tmp_path: Path) -> None:
    """동일 사례가 train·holdout 양쪽에 존재하면 fail(퓨샷 사례 평가 재사용 금지 — 케이스 20)."""
    train = tmp_path / "train"
    holdout = tmp_path / "holdout"
    train.mkdir()
    holdout.mkdir()
    shared = {"key": "g-1", "gold": True, "input": "동일 사례"}
    write_yaml(train / "g1.yaml", shared)
    write_yaml(holdout / "g1.yaml", shared)
    with pytest.raises(CaseLoadError, match="오염"):
        check_contamination(train, holdout)


def test_check_contamination_passes_when_train_and_holdout_disjoint(tmp_path: Path) -> None:
    """train·holdout이 분리돼 있으면 통과(음성 대조)."""
    train = tmp_path / "train"
    holdout = tmp_path / "holdout"
    train.mkdir()
    holdout.mkdir()
    write_yaml(train / "g1.yaml", {"key": "g-1", "gold": True, "input": "사례 A"})
    write_yaml(holdout / "g2.yaml", {"key": "g-2", "gold": False, "input": "사례 B"})
    check_contamination(train, holdout)  # 예외 없음.
