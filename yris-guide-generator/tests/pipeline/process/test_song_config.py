"""링크 운영 파라미터 로더 — 잡 설정 주입·코드 기본값 금지 + YouTube 30일 상한.

결손·타입 위반 = JobRejected(빈 실행 금지). 가중치 값 자체는 🔴 실측 캘리브레이션이라 여기서
고정하지 않고, **주입 채널과 약관 상한**만 강제한다.
"""

from __future__ import annotations

import tomllib
from pathlib import Path

import pytest
from orchestration.errors import JobRejected
from pipeline.process.song_config import YOUTUBE_MAX_REVERIFY_DAYS, load_song_link_config

_VALID = {
    "youtube_search_call_budget": 100,
    "search_result_limit": 5,
    "candidate_limit": 3,
    "youtube_reverify_days": 21,
    "spotify_reverify_days": 30,
    "search_failure_limit": 3,
    "search_backoff_days": 7,
    "weight_exact_match": 3.0,
    "weight_title_contains": 1.0,
    "weight_artist_match": 1.5,
    "weight_negative_token": 2.0,
    "weight_isrc_match": 2.0,
    "weight_album_title_match": 1.0,
    "weight_music_category": 1.0,
    "weight_licensed_content": 1.0,
    "weight_topic_channel": 1.0,
}


def _doc(section: dict) -> dict:
    return {"profiles": {"default": {"song_link": section}}}


def _example_doc() -> dict:
    path = Path(__file__).resolve().parents[3] / "config" / "pipeline.example.toml"
    return tomllib.loads(path.read_text(encoding="utf-8"))


def test_load_song_link_config_reads_every_operational_param() -> None:
    cfg = load_song_link_config(_doc(_VALID), "default")
    assert cfg.youtube_search_call_budget == 100
    assert cfg.candidate_limit == 3
    assert cfg.youtube_reverify_days == 21
    assert cfg.weights.exact_match == 3.0
    assert cfg.weights.topic_channel == 1.0


def test_example_profile_supplies_the_song_link_section() -> None:
    """예시 config가 실제로 로드된다 — 배선 문서와 로더 계약의 어긋남을 잡는다."""
    cfg = load_song_link_config(_example_doc(), "default")
    assert cfg.search_result_limit > 0
    assert cfg.youtube_reverify_days <= YOUTUBE_MAX_REVERIFY_DAYS


def test_missing_section_is_rejected_instead_of_defaulted() -> None:
    with pytest.raises(JobRejected):
        load_song_link_config({"profiles": {"default": {}}}, "default")


@pytest.mark.parametrize("key", sorted(_VALID), ids=sorted(_VALID))
def test_every_required_key_is_mandatory(key: str) -> None:
    section = {k: v for k, v in _VALID.items() if k != key}
    with pytest.raises(JobRejected):
        load_song_link_config(_doc(section), "default")


def test_youtube_reverify_days_over_the_terms_cap_is_rejected() -> None:
    """YouTube 재검증 임계 30일은 약관 상한 — 설정으로 넘길 수 있는 규칙이 아니다."""
    section = {**_VALID, "youtube_reverify_days": YOUTUBE_MAX_REVERIFY_DAYS + 1}
    with pytest.raises(JobRejected):
        load_song_link_config(_doc(section), "default")


def test_negative_weight_is_rejected_because_direction_lives_in_the_formula() -> None:
    section = {**_VALID, "weight_negative_token": -1.0}
    with pytest.raises(JobRejected):
        load_song_link_config(_doc(section), "default")


def test_boolean_is_not_accepted_as_a_numeric_param() -> None:
    section = {**_VALID, "candidate_limit": True}
    with pytest.raises(JobRejected):
        load_song_link_config(_doc(section), "default")


def test_absent_profile_is_rejected() -> None:
    with pytest.raises(JobRejected):
        load_song_link_config(_doc(_VALID), "missing")


def test_search_termination_params_are_injected_not_defaulted() -> None:
    """ — 재검색 상한·백오프 기준일도 잡 설정 채널이다(코드 기본값 금지)."""
    cfg = load_song_link_config(_doc(_VALID), "default")
    assert cfg.search_failure_limit == 3
    assert cfg.search_backoff_days == 7


def test_missing_search_termination_params_are_rejected() -> None:
    """상한·기준일 결손을 기본값으로 메우면 후보 0 곡의 쿼터 누수가 조용히 살아난다."""
    for key in ("search_failure_limit", "search_backoff_days"):
        section = {k: v for k, v in _VALID.items() if k != key}
        with pytest.raises(JobRejected):
            load_song_link_config(_doc(section), "default")
