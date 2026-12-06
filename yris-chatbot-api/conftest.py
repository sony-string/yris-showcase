"""레포 루트 conftest — 유닛 테스트 규약 배선(yris-guide-generator와 같은 정본, CLAUDE.md).

  - `pytest_make_parametrize_id` 훅: 비스칼라 파라미터의 `[cfg0]` 붕괴를 전역에서 막는다.
  - `register_assert_rewrite`: 테스트 모듈 밖 assert 헬퍼(`tests.support.asserts`) 등록.

⚠️ 실행은 항상 `uv run pytest` — `python -O` 금지(assert가 제거돼 테스트가 초록으로 통과한다).
"""

from __future__ import annotations

import enum
from dataclasses import fields, is_dataclass
from typing import Any

import pytest

pytest.register_assert_rewrite("tests.support.asserts")

_MAX_ID_LEN = 48


def pytest_make_parametrize_id(config: pytest.Config, val: Any, argname: str) -> str | None:
    if isinstance(val, bool):
        return f"{argname}={val}"
    if isinstance(val, (int, float, str)) or val is None:
        return None  # pytest 기본 위임(가독)
    if isinstance(val, enum.Enum):
        return f"{argname}={val.name}"
    if is_dataclass(val) and not isinstance(val, type):
        inner = ",".join(f"{f.name}={_scalar(getattr(val, f.name))}" for f in fields(val)[:3])
        return _clip(f"{argname}({inner})")
    if isinstance(val, dict):
        inner = ",".join(f"{k}={_scalar(v)}" for k, v in list(val.items())[:3])
        return _clip(f"{argname}{{{inner}}}")
    if isinstance(val, (list, tuple, set)):
        inner = ",".join(_scalar(v) for v in list(val)[:3])
        return _clip(f"{argname}[{inner}]")
    return _clip(f"{argname}=<{type(val).__name__}>")


def _scalar(value: Any) -> str:
    if isinstance(value, enum.Enum):
        return value.name
    if isinstance(value, (str, int, float, bool)) or value is None:
        return str(value)
    return f"<{type(value).__name__}>"


def _clip(text: str) -> str:
    ascii_text = text.encode("ascii", "replace").decode("ascii")
    return ascii_text if len(ascii_text) <= _MAX_ID_LEN else ascii_text[: _MAX_ID_LEN - 1] + "~"
