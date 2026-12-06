"""엔진 설정 — 모델 값은 `config/recall.toml`, 검색 수치·DB·키는 환경변수(SPEC-FDH-112-engine §3.9).

- 코드 기본값은 없다. 두 표의 값은 전부 필수이고, 하나라도 비거나 형식이 틀리면 `create_engine`이
  `EngineConfigError`를 낸다. 오류에는 **이름만** 담는다(값에는 키·비밀번호가 섞여 있다).
- 엔진은 `judge.*`를 읽지 않는다 — Eval 러너(`evalset/`)의 몫이다.
- 모델 값은 infra가 주입하지 않는다(LD-16). 파일을 바꾸는 PR은 모델 층 Eval 게이트를 거친다(§4.4).
"""

from __future__ import annotations

import math
import tomllib
from collections.abc import Callable, Mapping
from dataclasses import dataclass, fields
from pathlib import Path
from typing import Any

# 레포 루트의 config/recall.toml — 로컬(작업 트리)과 이미지(/app) 둘 다 `app/` 옆이다.
CONFIG_PATH = Path(__file__).resolve().parents[3] / "config" / "recall.toml"

# OpenAI `reasoning.effort` 등급(파이프라인 `llm/openai.py`와 같은 어휘). 정수는 받지 않는다.
REASONING_EFFORTS = frozenset({"none", "minimal", "low", "medium", "high", "xhigh"})


class EngineConfigError(Exception):
    """필수 설정 누락·형식 오류. 메시지와 속성에는 이름만 담는다."""

    def __init__(self, missing: list[str], invalid: list[str]) -> None:
        self.missing = missing
        self.invalid = invalid
        super().__init__(f"엔진 설정 오류 — 누락 {missing}, 형식 오류 {invalid}")


@dataclass(frozen=True)
class ModelConfig:
    topic_model: str
    topic_effort: str
    verify_model: str
    verify_effort: str
    embed_model: str
    embed_dimension: int


@dataclass(frozen=True)
class SearchConfig:
    vector_top_k: int
    bm25_top_k: int
    fused_top_k: int
    rrf_k: int
    max_episodes: int
    evidence_per_episode: int
    bm25_k1: float
    bm25_b: float


@dataclass(frozen=True)
class TimeoutConfig:
    topic_s: float
    embed_s: float
    verify_s: float
    db_s: float


@dataclass(frozen=True)
class DbConfig:
    host: str
    port: int
    name: str
    username: str
    password: str
    pool_size: int
    pool_timeout_s: float
    statement_timeout_s: float

    def __repr__(self) -> str:  # 비밀번호가 repr로 새지 않게
        return (
            f"DbConfig(host={self.host!r}, port={self.port}, name={self.name!r}, pool_size={self.pool_size})"
        )


@dataclass(frozen=True)
class EngineConfig:
    models: ModelConfig
    search: SearchConfig
    timeouts: TimeoutConfig
    corpus_max_bytes: int
    db: DbConfig
    openai_api_key: str
    dd_agent_host: str
    dd_dogstatsd_port: int
    dd_service: str
    dd_env: str

    def __repr__(self) -> str:  # 키가 섞인 값 객체 — 이름만
        return f"EngineConfig({', '.join(f.name for f in fields(self))})"


# ── 변환기(형식이 틀리면 ValueError) ──────────────────────────────────


def _text(raw: Any) -> str:
    if not isinstance(raw, str):
        raise ValueError
    return raw


def _positive_int(raw: Any) -> int:
    if isinstance(raw, bool):
        raise ValueError
    value = raw if isinstance(raw, int) else int(str(raw).strip())
    if value < 1:
        raise ValueError
    return value


def _port(raw: Any) -> int:
    value = _positive_int(raw)
    if value > 65535:
        raise ValueError
    return value


def _positive_float(raw: Any) -> float:
    if isinstance(raw, bool):
        raise ValueError
    value = float(str(raw).strip())
    if not math.isfinite(value) or value <= 0:
        raise ValueError
    return value


def _unit_interval(raw: Any) -> float:
    value = float(str(raw).strip())
    if not math.isfinite(value) or not 0 <= value <= 1:
        raise ValueError
    return value


def _effort(raw: Any) -> str:
    if not isinstance(raw, str) or raw not in REASONING_EFFORTS:
        raise ValueError
    return raw


# (필드, 표의 키, 변환) — 표 순서는 SPEC §3.9 표 순서.
_TOML_SPEC: tuple[tuple[str, str, Callable[[Any], Any]], ...] = (
    ("topic_model", "topic.model", _text),
    ("topic_effort", "topic.effort", _effort),
    ("verify_model", "verify.model", _text),
    ("verify_effort", "verify.effort", _effort),
    ("embed_model", "embed.model", _text),
    ("embed_dimension", "embed.dimension", _positive_int),
)

_ENV_SPEC: tuple[tuple[str, str, Callable[[Any], Any]], ...] = (
    ("vector_top_k", "YRIS_RECALL_VECTOR_TOP_K", _positive_int),
    ("bm25_top_k", "YRIS_RECALL_BM25_TOP_K", _positive_int),
    ("fused_top_k", "YRIS_RECALL_FUSED_TOP_K", _positive_int),
    ("rrf_k", "YRIS_RECALL_RRF_K", _positive_int),
    ("max_episodes", "YRIS_RECALL_MAX_EPISODES", _positive_int),
    ("evidence_per_episode", "YRIS_RECALL_EVIDENCE_PER_EPISODE", _positive_int),
    ("bm25_k1", "YRIS_RECALL_BM25_K1", _positive_float),
    ("bm25_b", "YRIS_RECALL_BM25_B", _unit_interval),
    ("topic_s", "YRIS_RECALL_TOPIC_TIMEOUT_S", _positive_float),
    ("embed_s", "YRIS_RECALL_EMBED_TIMEOUT_S", _positive_float),
    ("verify_s", "YRIS_RECALL_VERIFY_TIMEOUT_S", _positive_float),
    ("db_s", "YRIS_RECALL_DB_TIMEOUT_S", _positive_float),
    ("corpus_max_bytes", "YRIS_RECALL_CORPUS_MAX_BYTES", _positive_int),
    ("db_name", "YRIS_RECALL_DB_NAME", _text),
    ("pool_size", "YRIS_RECALL_DB_POOL_SIZE", _positive_int),
    ("pool_timeout_s", "YRIS_RECALL_DB_POOL_TIMEOUT_S", _positive_float),
    ("openai_api_key", "OPENAI_API_KEY", _text),
    ("db_host", "DB_HOST", _text),
    ("db_port", "DB_PORT", _port),
    ("db_username", "DB_USERNAME", _text),
    ("db_password", "DB_PASSWORD", _text),
    ("dd_agent_host", "DD_AGENT_HOST", _text),
    ("dd_dogstatsd_port", "DD_DOGSTATSD_PORT", _port),
    # 지표 공통 태그 — api와 같은 값(SPEC-FDH-112-api §3.7). 엔진 표에는 없지만 코드 기본값을 두지 않는다.
    ("dd_service", "DD_SERVICE", _text),
    ("dd_env", "DD_ENV", _text),
)

REQUIRED_TOML_KEYS: tuple[str, ...] = tuple(key for _, key, _ in _TOML_SPEC)
REQUIRED_ENV: tuple[str, ...] = tuple(env for _, env, _ in _ENV_SPEC)


def _blank(raw: Any) -> bool:
    return raw is None or (isinstance(raw, str) and not raw.strip())


def _lookup(doc: Mapping[str, Any], dotted: str) -> Any:
    node: Any = doc
    for part in dotted.split("."):
        if not isinstance(node, Mapping) or part not in node:
            return None
        node = node[part]
    return node


def load_model_values(toml_text: str) -> tuple[dict[str, Any], list[str], list[str]]:
    """`config/recall.toml` 본문 → (값, 누락 키, 형식 오류 키). 파싱 불가면 전부 형식 오류."""
    try:
        doc = tomllib.loads(toml_text)
    except tomllib.TOMLDecodeError:
        return {}, [], list(REQUIRED_TOML_KEYS)
    values: dict[str, Any] = {}
    missing: list[str] = []
    invalid: list[str] = []
    for name, key, convert in _TOML_SPEC:
        raw = _lookup(doc, key)
        if _blank(raw):
            missing.append(key)
            continue
        try:
            values[name] = convert(raw)
        except (TypeError, ValueError):
            invalid.append(key)
    return values, missing, invalid


def load_engine_config(env: Mapping[str, str], *, toml_text: str | None = None) -> EngineConfig:
    """환경변수 + `config/recall.toml` → `EngineConfig`. 빠진·틀린 이름을 한 번에 모아 알린다."""
    if toml_text is None:
        try:
            toml_text = CONFIG_PATH.read_text(encoding="utf-8")
        except OSError:
            toml_text = ""
    model_values, missing, invalid = load_model_values(toml_text)
    env_values: dict[str, Any] = {}
    for name, key, convert in _ENV_SPEC:
        raw = env.get(key)
        if _blank(raw):
            missing.append(key)
            continue
        try:
            env_values[name] = convert(raw)
        except (TypeError, ValueError):
            invalid.append(key)
    if missing or invalid:
        raise EngineConfigError(missing, invalid)
    return EngineConfig(
        models=ModelConfig(**model_values),
        search=SearchConfig(
            vector_top_k=env_values["vector_top_k"],
            bm25_top_k=env_values["bm25_top_k"],
            fused_top_k=env_values["fused_top_k"],
            rrf_k=env_values["rrf_k"],
            max_episodes=env_values["max_episodes"],
            evidence_per_episode=env_values["evidence_per_episode"],
            bm25_k1=env_values["bm25_k1"],
            bm25_b=env_values["bm25_b"],
        ),
        timeouts=TimeoutConfig(
            topic_s=env_values["topic_s"],
            embed_s=env_values["embed_s"],
            verify_s=env_values["verify_s"],
            db_s=env_values["db_s"],
        ),
        corpus_max_bytes=env_values["corpus_max_bytes"],
        db=DbConfig(
            host=env_values["db_host"],
            port=env_values["db_port"],
            name=env_values["db_name"],
            username=env_values["db_username"],
            password=env_values["db_password"],
            pool_size=env_values["pool_size"],
            pool_timeout_s=env_values["pool_timeout_s"],
            statement_timeout_s=env_values["db_s"],
        ),
        openai_api_key=env_values["openai_api_key"],
        dd_agent_host=env_values["dd_agent_host"],
        dd_dogstatsd_port=env_values["dd_dogstatsd_port"],
        dd_service=env_values["dd_service"],
        dd_env=env_values["dd_env"],
    )
