"""케이스 9 — `--update-baseline` 재작성: 실행 절만 재작성·미실행 축 집계 절 보존.

기준선 파일이 이번 결과로 재작성되되(합격 상태+수치+갱신일), 조건부 실행(메타-Eval 재채점)이 돌지
않은 축의 집계 절은 보존한다(생성 프롬프트 PR에서 검역·홀드아웃 집계가 증발하지 않는다).
"""

from __future__ import annotations

from pathlib import Path

import pytest
from evalset.baseline import Baseline, CaseBaseline, load_baseline, rewrite_baseline
from evalset.errors import CaseLoadError

from tests.support.eval_builders import write_yaml


def _previous() -> Baseline:
    return Baseline(
        cases={"fdh-90-ev-1": CaseBaseline(passed=True, score=0.9, updated="2026-07-19")},
        meta={
            "quarantine": {"precision": 0.8, "recall": 0.95, "updated": "2026-07-18"},
            "holdout": {"agreement": 0.9, "precision": 0.85, "recall": 0.9, "updated": "2026-07-18"},
        },
    )


def test_rewrite_baseline_rewrites_case_section_with_new_results() -> None:
    """케이스 절은 이번 실행 결과로 재작성된다(합격 상태+수치+갱신일)."""
    new = rewrite_baseline(
        _previous(),
        case_results={
            "fdh-90-ev-1": CaseBaseline(passed=True, score=0.93, updated="2026-07-22"),
            "fdh-90-ev-2": CaseBaseline(passed=True, score=0.88, updated="2026-07-22"),
        },
        executed_meta={},
        date="2026-07-22",
    )
    assert set(new.cases) == {"fdh-90-ev-1", "fdh-90-ev-2"}
    assert new.cases["fdh-90-ev-1"].score == 0.93
    assert new.cases["fdh-90-ev-1"].updated == "2026-07-22"


def test_rewrite_baseline_updates_executed_axis_and_preserves_unexecuted_axis() -> None:
    """실행된 축(quarantine)만 갱신하고 미실행 축(holdout) 집계 절은 보존한다(케이스 9)."""
    previous = _previous()
    new = rewrite_baseline(
        previous,
        case_results={"fdh-90-ev-1": CaseBaseline(passed=True, score=0.9, updated="2026-07-22")},
        executed_meta={"quarantine": {"precision": 0.85, "recall": 0.97}},
        date="2026-07-22",
    )
    # 실행된 축은 새 값 + updated 스탬프.
    assert new.meta["quarantine"]["precision"] == 0.85
    assert new.meta["quarantine"]["updated"] == "2026-07-22"
    # 미실행 축은 이전 기준선 그대로 보존(증발 금지).
    assert new.meta["holdout"] == previous.meta["holdout"]


def test_load_baseline_rejects_incomplete_meta_section(tmp_path: Path) -> None:
    """축별 필수 지표가 결손인 메타 절은 로드 fail(회귀 미검출 구멍 — Defect D)."""
    path = write_yaml(
        tmp_path / "baseline.yaml",
        {"cases": {}, "meta": {"quarantine": {"precision": 0.9, "updated": "d"}}},  # recall 결손.
    )
    with pytest.raises(CaseLoadError, match="필수 지표"):
        load_baseline(path)


def test_load_baseline_rejects_unknown_meta_axis(tmp_path: Path) -> None:
    """알 수 없는 메타 축(오타·미정의)은 로드 fail(침묵 금지 — Defect D)."""
    path = write_yaml(
        tmp_path / "baseline.yaml",
        {"cases": {}, "meta": {"quarentine": {"precision": 0.9, "recall": 0.9}}},  # 오타 축.
    )
    with pytest.raises(CaseLoadError, match="알 수 없는 메타-Eval 축"):
        load_baseline(path)


def test_rewrite_baseline_rejects_incomplete_executed_meta() -> None:
    """재작성 시에도 축별 필수 지표 완비 강제(불완전 집계 절 기록 차단 — Defect D)."""
    with pytest.raises(CaseLoadError, match="필수 지표"):
        rewrite_baseline(
            None,
            case_results={},
            executed_meta={"quarantine": {"precision": 0.9}},  # recall 결손.
            date="2026-07-22",
        )
