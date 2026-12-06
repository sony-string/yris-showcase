"""실 LLM 클라이언트 운영 파라미터 로더 — 잡 설정 주입·코드 기본값 금지.

콜 상한이 이 섹션에 있는 이유는 과금이다: 결손을 기본값으로 메우면 루프 결함 하나가 무한 청구서가
된다. 값 자체는 🔴 운영 튜닝이고 이 스위트는 **주입 채널과 거부 규율**만 강제한다.
"""

from __future__ import annotations

import tomllib
from pathlib import Path

import pytest
from llm.config import load_llm_config
from orchestration.errors import JobRejected

_VALID = {
    "call_budget": 500,
    "call_budget_per_episode": 10,
    "timeout_seconds": 60.0,
    "max_retries": 2,
    "retry_base_seconds": 1.0,
    "min_interval_seconds": 0.5,
    "thinking": {"default": 1024, "materialize:localize": 0},
}


def _doc(section: dict) -> dict:
    return {"profiles": {"default": {"llm": section}}}


def _example_doc() -> dict:
    path = Path(__file__).resolve().parents[1] / "config" / "pipeline.example.toml"
    return tomllib.loads(path.read_text(encoding="utf-8"))


def test_loader_reads_every_client_param() -> None:
    cfg = load_llm_config(_doc(_VALID), "default")
    assert cfg.call_budget == 500
    assert cfg.timeout_seconds == 60.0
    assert cfg.max_retries == 2
    assert cfg.retry_base_seconds == 1.0
    assert cfg.min_interval_seconds == 0.5
    assert cfg.thinking_default == 1024
    assert cfg.thinking_for("materialize:localize") == 0
    # 표에 없는 용도는 기본값 — 모르는 자리를 0으로 접으면 사고가 말없이 꺼진다.
    assert cfg.thinking_for("harness:judge") == 1024


def test_example_profile_supplies_the_llm_section() -> None:
    """예시 config가 실제로 로드된다 — 배선 문서와 로더 계약의 어긋남을 잡는다."""
    cfg = load_llm_config(_example_doc(), "default")
    assert cfg.call_budget > 0


def test_missing_section_is_rejected_instead_of_defaulted() -> None:
    with pytest.raises(JobRejected):
        load_llm_config({"profiles": {"default": {}}}, "default")


@pytest.mark.parametrize(
    "key", ["call_budget", "timeout_seconds", "max_retries", "retry_base_seconds"], ids=str
)
def test_missing_param_is_rejected(key: str) -> None:
    section = {k: v for k, v in _VALID.items() if k != key}
    with pytest.raises(JobRejected):
        load_llm_config(_doc(section), "default")


def test_zero_call_budget_is_rejected() -> None:
    """상한 0은 '무제한'이 아니라 설정 실수다 — 조용히 통과시키지 않는다."""
    with pytest.raises(JobRejected):
        load_llm_config(_doc({**_VALID, "call_budget": 0}), "default")


def test_zero_retries_is_allowed() -> None:
    """재시도 0은 유효한 정책이다(429를 즉시 실패로 올리는 운영)."""
    assert load_llm_config(_doc({**_VALID, "max_retries": 0}), "default").max_retries == 0


def test_missing_thinking_section_is_rejected_instead_of_defaulted() -> None:
    """사고 예산은 과금 정책이라 코드 기본값을 두지 않는다 — 결손은 명시 거부다."""
    section = {k: v for k, v in _VALID.items() if k != "thinking"}

    with pytest.raises(JobRejected):
        load_llm_config(_doc(section), "default")


@pytest.mark.parametrize(
    "thinking",
    [{"materialize:localize": 0}, {"default": -1}, {"default": 512, "harness:judge": -8}],
    ids=["default-missing", "default-negative", "entry-negative"],
)
def test_invalid_thinking_budget_is_rejected(thinking: dict) -> None:
    """음수는 뜻이 없다 — 0(끔)과 양수(상한)만 값이다."""
    with pytest.raises(JobRejected):
        load_llm_config(_doc({**_VALID, "thinking": thinking}), "default")


def test_a_grade_is_a_valid_thinking_value_alongside_a_token_budget() -> None:
    """상위 추론 티어는 등급을 받는다 — 정수만 받으면 그 모델의 사고를 설정할 방법이 없다."""
    cfg = load_llm_config(_doc({**_VALID, "thinking": {"default": 0, "harness:judge": "low"}}), "default")

    assert cfg.thinking_for("harness:judge") == "low"
    assert cfg.thinking_for("materialize:localize") == 0


def test_the_thinking_lookup_takes_the_longest_matching_prefix() -> None:
    """추출 용도는 블록마다 이름이 갈리고 재시도에 `:retry`가 붙는다 — 접두 한 줄이 전부를 덮는다.

    정확 일치만 보면 하나라도 빠진 재시도 콜이 기본값으로 떨어져 첫 콜과 다른 강도로 돈다. 접두는
    낱말 경계(`:`)에서만 맞는다 — `subtitle:score`가 `subtitle:score-recheck`를 덮지 않는다.
    """
    thinking = {
        "default": 0,
        "extract": "medium",
        "extract:timeline": "high",
        "subtitle:score": "low",
    }
    cfg = load_llm_config(_doc({**_VALID, "thinking": thinking}), "default")

    assert cfg.thinking_for("extract:battle-record") == "medium"
    assert cfg.thinking_for("extract:battle-record:retry") == "medium"
    assert cfg.thinking_for("extract:timeline:retry") == "high"
    assert cfg.thinking_for("extract") == "medium"
    assert cfg.thinking_for("extraction:other") == 0
    assert cfg.thinking_for("subtitle:score-recheck") == 0


def test_an_unknown_grade_is_rejected() -> None:
    """어휘 밖 등급은 거부한다 — provider가 모르는 값을 조용히 무시하면 사고가 그대로 돈다.

    모델 자율(`dynamic`)도 어휘에 없다: 별도 실측에서 가장 느리고 기준 이탈이 많았다.
    """
    for bad in ("dynamic", "off", "LOW"):
        with pytest.raises(JobRejected):
            load_llm_config(_doc({**_VALID, "thinking": {"default": bad}}), "default")


def test_timeout_table_is_optional_and_keyed_by_purpose_prefix() -> None:
    """`[llm.timeout_seconds_by_purpose]`는 선택이다 — 없으면 기본 상한, 있으면 가장 긴 접두가 이긴다."""
    table = {"extract": 45, "materialize:localize": 90}
    cfg = load_llm_config(_doc({**_VALID, "timeout_seconds_by_purpose": table}), "default")
    assert cfg.timeout_for("extract:delta") == 45.0
    assert cfg.timeout_for("extract") == 45.0
    assert cfg.timeout_for("materialize:localize") == 90.0
    assert cfg.timeout_for("materialize:ability-compress") == 60.0
    assert cfg.timeout_for("extraction") == 60.0  # 접두는 용도 구분자 단위다 — 문자열 앞부분이 아니다.
    assert load_llm_config(_doc(_VALID), "default").timeout_for("extract") == 60.0


@pytest.mark.parametrize("table", [{"extract": 0}, {"extract": "fast"}, {"": 10}, ["extract"]])
def test_invalid_timeout_table_is_rejected(table) -> None:
    with pytest.raises(JobRejected):
        load_llm_config(_doc({**_VALID, "timeout_seconds_by_purpose": table}), "default")
