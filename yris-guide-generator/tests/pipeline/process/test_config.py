"""process 운영 파라미터 로더 — 잡 설정 주입·코드 기본값 금지.

결손·범위 위반 = JobRejected(빈 실행 금지). 값 자체는 🔴 운영 튜닝(위치·주입 채널만 강제).
"""

from __future__ import annotations

import pytest
from orchestration.errors import JobRejected
from pipeline.process.config import load_process_config

_VALID = {
    "embedding_dimension": 3072,
    "embedding_char_cap": 2000,
    "ko_name_coverage_threshold": 0.8,
    "person_deterministic_stage_threshold": 0.5,
    "recap_window_k": 12,
    "rollup_interval_k": 12,
    "sweep_min_episodes": 2,
    "sweep_min_frequency": 3,
    "season_summary_max_sentences": 3,
    "season_summary_max_chars": 600,
    "season_summary_retry_k": 2,
    "topic_collision_threshold": 0.7,
    "cast_match_ratio_min": 0.5,
}


def _doc(process_section: dict) -> dict:
    return {"profiles": {"default": {"process": process_section}}}


def test_load_process_config_reads_all_operational_params() -> None:
    cfg = load_process_config(_doc(_VALID), "default")
    assert cfg.embedding_dimension == 3072
    assert cfg.ko_name_coverage_threshold == 0.8
    assert cfg.recap_window_k == 12
    assert cfg.sweep_min_frequency == 3


def test_load_process_config_has_no_relevance_params() -> None:
    # 관련도 값 원천은 [materialize] 하나다 — 여기 두면 같은 모듈을 불러도 선택이 갈린다.
    cfg = load_process_config(_doc(_VALID), "default")
    assert not [name for name in vars(cfg) if name.startswith("relevance_")]


def test_load_process_config_rejects_missing_section() -> None:
    with pytest.raises(JobRejected):
        load_process_config({"profiles": {"default": {}}}, "default")


def test_load_process_config_rejects_missing_profile() -> None:
    with pytest.raises(JobRejected):
        load_process_config(_doc(_VALID), "absent")


@pytest.mark.parametrize(
    "key",
    ["embedding_dimension", "ko_name_coverage_threshold", "recap_window_k", "sweep_min_episodes"],
    ids=["dimension", "ko_threshold", "recap_window_k", "sweep_min_episodes"],
)
def test_load_process_config_rejects_missing_key(key: str) -> None:
    section = dict(_VALID)
    del section[key]
    with pytest.raises(JobRejected):
        load_process_config(_doc(section), "default")


def test_load_process_config_rejects_out_of_range_ratio() -> None:
    section = dict(_VALID, ko_name_coverage_threshold=1.5)
    with pytest.raises(JobRejected):
        load_process_config(_doc(section), "default")


def test_load_process_config_rejects_non_positive_int() -> None:
    section = dict(_VALID, recap_window_k=0)
    with pytest.raises(JobRejected):
        load_process_config(_doc(section), "default")


def test_load_process_config_rejects_bool_as_int() -> None:
    # bool은 int 서브타입 — 임계로 오해석 금지(명시 배제).
    section = dict(_VALID, embedding_dimension=True)
    with pytest.raises(JobRejected):
        load_process_config(_doc(section), "default")
