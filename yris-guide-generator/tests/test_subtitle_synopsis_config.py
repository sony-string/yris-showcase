"""자막 줄거리 운영 설정 — 절은 선택이지만 있으면 키 전량·값 범위를 지켜야 하고, 조립 요구는 배정+절.

절이 없으면 None(그 단계를 안 쓰는 설정 파일은 거부하지 않는다). 일부만 적힌 절·범위 밖 값·오타 키는
거부한다 — 기본값으로 메우면 어떤 값으로 돌았는지가 설정 파일에서 안 보인다.
"""

from __future__ import annotations

import copy

import pytest
from orchestration.errors import JobRejected
from pipeline.subtitle.synopsis.config import (
    SynopsisConfig,
    build_synopsis_config,
    missing_synopsis_assignment,
)

_SECTION = {
    "rewrite_rounds": 2,
    "min_sentences": 5,
    "drop_signal_ratio": 0.3,
    "max_attempts_per_input": 2,
    "call_retry_k": 2,
    "context_rows": 2,
}


def _doc(section: dict | None = None) -> dict:
    body: dict = {"models": {}}
    if section is not None:
        body["subtitle_synopsis"] = section
    return {"profiles": {"default": body}}


def test_a_complete_section_loads_every_value() -> None:
    assert build_synopsis_config(_doc(dict(_SECTION)), "default") == SynopsisConfig(
        rewrite_rounds=2,
        min_sentences=5,
        drop_signal_ratio=0.3,
        max_attempts_per_input=2,
        call_retry_k=2,
        context_rows=2,
    )


def test_an_absent_section_is_none_not_a_rejection() -> None:
    assert build_synopsis_config(_doc(), "default") is None


@pytest.mark.parametrize(
    ("key", "value"),
    [
        ("rewrite_rounds", None),
        ("min_sentences", 0),
        ("call_retry_k", True),
        ("max_attempts_per_input", 1.5),
        ("context_rows", -1),
        ("drop_signal_ratio", 0),
        ("drop_signal_ratio", 1),
        ("drop_signal_ratio", "0.3"),
        ("rewrite_round", 2),
    ],
    ids=["missing", "zero-min", "bool", "float-int", "negative-context", "ratio-zero", "ratio-one",
         "ratio-string", "typo-key"],
)
def test_a_broken_section_is_rejected(key: str, value) -> None:
    section = copy.deepcopy(_SECTION)
    if value is None:
        section.pop(key)
    else:
        section[key] = value
    with pytest.raises(JobRejected):
        build_synopsis_config(_doc(section), "default")


def test_zero_context_rows_is_allowed() -> None:
    section = dict(_SECTION, context_rows=0)
    config = build_synopsis_config(_doc(section), "default")
    assert config is not None and config.context_rows == 0


def test_an_absent_profile_is_rejected() -> None:
    with pytest.raises(JobRejected):
        build_synopsis_config(_doc(dict(_SECTION)), "other")


def test_missing_assignment_names_each_absent_piece() -> None:
    config = build_synopsis_config(_doc(dict(_SECTION)), "default")
    both = {"subtitle_synopsis": "gpt-6.1-sol", "subtitle_verify": "gemini-3.8-flash"}
    assert missing_synopsis_assignment(both, config) == []
    only_synopsis = {"subtitle_synopsis": "gpt-6.1-sol"}
    assert missing_synopsis_assignment(only_synopsis, config) == ["models.subtitle_verify"]
    assert missing_synopsis_assignment({}, None) == [
        "models.subtitle_synopsis",
        "models.subtitle_verify",
        "[subtitle_synopsis]",
    ]
