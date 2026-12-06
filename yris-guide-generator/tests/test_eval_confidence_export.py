"""케이스 21 — 신뢰도 축 CI 무DB: 물화 파일만으로 재채점.

스냅샷 export(읽기 전용 DB)로 운영 라벨을 케이스 파일로 물화하고(T 스냅샷 포함), CI 재채점은
물화 파일만 소비한다 — DB 접근 0(게이트 재현성). export가 유일한 DB 접점이고, 재채점 경로
(`load_confidence_items` → `rescore_confidence`)는 리더를 받지 않는다(무DB 구조 강제).
"""

from __future__ import annotations

import inspect
from pathlib import Path

from evalset.export_confidence import ConfidenceRow, export_confidence_snapshot, load_confidence_items
from evalset.meta_eval import rescore_confidence

from tests.support.eval_builders import FakeConfidenceReader


def _rows() -> list[ConfidenceRow]:
    return [
        ConfidenceRow(
            candidate_key="cand-1",
            label=True,  # promote 판정 = gold.
            score=0.91,
            t_snapshot=0.85,  # 판정 시점 T(pipeline_job 스냅샷 유래).
            payload={"block": "episode-summary"},
        ),
        ConfidenceRow(
            candidate_key="cand-2",
            label=False,
            score=0.40,
            t_snapshot=0.85,
            payload={"block": "ability-table"},
        ),
    ]


def test_export_materializes_confidence_labels_with_t_snapshot(tmp_path: Path) -> None:
    """export가 운영 라벨을 케이스 파일로 물화하고 T 스냅샷을 포함한다(스냅샷 의미론 보존)."""
    reader = FakeConfidenceReader(rows=_rows())
    written = export_confidence_snapshot(reader, tmp_path / "confidence")
    assert len(written) == 2

    items = load_confidence_items(tmp_path / "confidence")
    by_key = {item.key: item for item in items}
    assert by_key["cand-1"].t_snapshot == 0.85  # T 스냅샷 물화됨.
    assert by_key["cand-1"].gold is True


def test_ci_rescoring_consumes_materialized_files_without_db(tmp_path: Path) -> None:
    """CI 재채점은 물화 파일만 소비한다 — 재채점 경로에 DB 접근 0(케이스 21)."""
    export_confidence_snapshot(FakeConfidenceReader(rows=_rows()), tmp_path / "confidence")
    items = load_confidence_items(tmp_path / "confidence")  # 파일만 — 리더/DB 인자 없음.

    # 재채점 경로 시그니처에 DB 리더가 없음을 구조적으로 확인(무DB 재현성).
    assert "reader" not in inspect.signature(load_confidence_items).parameters
    assert "reader" not in inspect.signature(rescore_confidence).parameters

    result = rescore_confidence(items, score_fn=lambda item: 0.9)
    assert "agreement" in result.metrics  # 물화분만으로 재채점 성립.
