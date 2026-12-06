"""PG 어댑터 공통 — jsonb 적재 전 NUL 제거."""

from __future__ import annotations

import pytest
from llm.transport import drop_nul
from pipeline.store_pg_base import _params, json_value, strip_nul


def test_strip_nul_removes_null_characters_from_every_string_leaf() -> None:
    """문자열 리프의 NUL만 뗀다 — 컨테이너는 재귀, 그 밖의 타입은 그대로."""
    payload = {"a": "x\x00y", "b": ["p\x00", {"c": "\x00"}], "n": 3, "t": ("q\x00",), "z": None}
    assert strip_nul(payload) == {"a": "xy", "b": ["p", {"c": ""}], "n": 3, "t": ("q",), "z": None}
    assert strip_nul("clean") == "clean"


def test_json_value_wraps_a_nul_free_copy() -> None:
    """jsonb 래핑은 NUL을 벗긴 값을 싣는다(PostgreSQL은 jsonb에 NUL을 못 싣는다 — 실측 추출 1건 실패)."""
    pytest.importorskip("psycopg")  # 래핑은 psycopg 지연 import — 결정적 CI(PG 미설치)에서는 건너뛴다.
    wrapped = json_value({"description": "before\x00after"})
    assert wrapped.obj == {"description": "beforeafter"}
    assert json_value(None) is None


def test_query_parameters_carry_no_nul_into_text_columns() -> None:
    """LLM 산출이 TEXT 열로 가는 길도 막는다 — 요약 본문 한 줄의 NUL이 요약 교체 트랜잭션을 롤백시켰다."""
    marker = object()
    assert _params(("Hange Zo\x00 appoints", ["a\x00", "b"], 3, None, marker)) == (
        "Hange Zo appoints",
        ["a", "b"],
        3,
        None,
        marker,
    )


def test_provider_text_drops_raw_and_json_escaped_nul_but_keeps_escaped_backslashes() -> None:
    assert drop_nul('{"t": "Zo\\u0000 x"}') == '{"t": "Zo x"}'
    assert drop_nul("raw\x00text") == "rawtext"
    # 역슬래시 자체가 이스케이프된 자리(「\\\\u0000」)는 NUL이 아니다 — 그대로 둔다.
    assert drop_nul('{"t": "a\\\\u0000b"}') == '{"t": "a\\\\u0000b"}'
