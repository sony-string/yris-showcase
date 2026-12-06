"""답변 엔진의 모델과 상한 — `config/guide_chat.toml`(SPEC-FDH-12-chatbot-core §3.3, ARCH LD-13).

코드에 기본값이 없다. 키가 빠지거나 값이 비면 `SettingsError`에 키 이름(`[loop] model`)만 모아 알린다 —
환경변수 설정과 같은 규칙이다. 파일 경로는 환경변수 `YRIS_CHAT_CONFIG_PATH`(`app/guide_chat/settings.py`).
"""

from __future__ import annotations

import math
import tomllib
from collections.abc import Callable
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from openai.types.shared import Reasoning

from app.episode_recall.settings import SettingsError


@dataclass(frozen=True)
class EngineConfig:
    loop_model: str
    reasoning_effort: str
    max_rounds: int
    max_output_tokens: int
    guard_model: str
    summary_model: str
    translate_model: str
    judge_model: str  # Eval 채점 전용
    embed_model: str
    max_result_chars: int
    max_total_chars: int
    top_k: int
    min_subtitle: int
    max_source_lines: int
    call_timeout_s: float
    chunk_gap_s: float
    max_retries: int


def _text(value: Any) -> str:
    if not isinstance(value, str):
        raise ValueError
    return value.strip()


def _effort(value: Any) -> str:
    """추론 강도 — 값의 목록은 벤더 SDK가 안다(코드에 적어 두지 않는다). 모르는 값이면 `ValueError`."""
    effort = _text(value)
    Reasoning(effort=effort)  # type: ignore[arg-type]
    return effort


def _positive_int(value: Any) -> int:
    if isinstance(value, bool) or not isinstance(value, int) or value < 1:
        raise ValueError
    return value


def _non_negative_int(value: Any) -> int:
    if isinstance(value, bool) or not isinstance(value, int) or value < 0:
        raise ValueError
    return value


def _positive_seconds(value: Any) -> float:
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise ValueError
    if not math.isfinite(value) or value <= 0:
        raise ValueError
    return float(value)


# (필드, 표, 키, 변환) — 순서가 SPEC §3.3 표 순서다.
_SPEC: tuple[tuple[str, str, str, Callable[[Any], Any]], ...] = (
    ("loop_model", "loop", "model", _text),
    ("reasoning_effort", "loop", "reasoning_effort", _effort),
    ("guard_model", "guard", "model", _text),
    ("summary_model", "summary", "model", _text),
    ("translate_model", "translate", "model", _text),
    ("judge_model", "judge", "model", _text),
    ("embed_model", "embed", "model", _text),
    ("max_rounds", "loop", "max_rounds", _positive_int),
    ("max_output_tokens", "loop", "max_output_tokens", _positive_int),
    ("max_result_chars", "tools", "max_result_chars", _positive_int),
    ("max_total_chars", "tools", "max_total_chars", _positive_int),
    ("top_k", "search", "top_k", _positive_int),
    ("min_subtitle", "search", "min_subtitle", _non_negative_int),
    ("max_source_lines", "search", "max_source_lines", _positive_int),
    ("call_timeout_s", "llm", "call_timeout_s", _positive_seconds),
    ("chunk_gap_s", "llm", "chunk_gap_s", _positive_seconds),
    ("max_retries", "llm", "max_retries", _non_negative_int),
)


def load_engine_config(path: str | Path) -> EngineConfig:
    """TOML → 설정. 파일을 못 읽으면 환경변수 이름을, 키가 비거나 틀리면 `[표] 키`를 알린다."""
    try:
        tables = tomllib.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, tomllib.TOMLDecodeError):
        raise SettingsError([], ["YRIS_CHAT_CONFIG_PATH"]) from None
    missing: list[str] = []
    invalid: list[str] = []
    values: dict[str, Any] = {}
    for field_name, table, key, convert in _SPEC:
        name = f"[{table}] {key}"
        section = tables.get(table)
        raw = section.get(key) if isinstance(section, dict) else None
        if raw is None or (isinstance(raw, str) and not raw.strip()):
            missing.append(name)
            continue
        try:
            values[field_name] = convert(raw)
        except ValueError:
            invalid.append(name)
    if missing or invalid:
        raise SettingsError(missing, invalid)
    return EngineConfig(**values)
