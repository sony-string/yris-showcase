"""가이드 챗봇 설정 — 환경변수로만 받고 코드 기본값은 없다(SPEC-FDH-12-chatbot-api §3.1).

답변 엔진의 값 셋(코퍼스 접속 · 모델 설정 파일 경로 · OpenAI 키)은 SPEC-FDH-12-chatbot-core §3.3 ·
§3.4가 더했다 — 모델과 상한은 환경변수가 아니라 그 파일(`agent/config.py`)에 있다. IP 해시 키 · 만료 한도 창
삭제 간격은 SPEC-FDH-12-visitor §3.1이 더했다.
AT 서명 시크릿과 공유 Redis 접속 값은 여기서 다시 읽지 않는다 — 같은 프로세스의
`app/episode_recall/settings.py`가 읽은 값을 조립(`api/services.py`)이 넘겨받는다(규칙이 한 곳).
PostgreSQL 접속 문자열은 인프라가 주는 `DB_*` 넷(회차 추론 엔진과 같은 계정)에 논리 DB 이름을 붙여
여기서 조립한다 — 통짜 문자열을 따로 받지 않는다. `sslmode`는 넣지 않는다: libpq 표준 `PGSSLMODE`를
따른다(운영은 인프라가 `require`를 준다 · 로컬 PostgreSQL은 값 없이 붙는다).
빠진 변수와 형식이 틀린 변수는 이름만 모아 `SettingsError`로 알린다.
"""

from __future__ import annotations

import math
from collections.abc import Callable, Mapping
from dataclasses import dataclass, fields
from typing import Any

from psycopg.conninfo import make_conninfo

from app.episode_recall.settings import SettingsError

DB_ENV: tuple[str, ...] = ("DB_HOST", "DB_PORT", "DB_USERNAME", "DB_PASSWORD")
DB_NAME_ENV = "YRIS_CHAT_DB_NAME"  # `yris_chatbot`
CORPUS_DB_NAME_ENV = "YRIS_CHAT_CORPUS_DB_NAME"  # `yris_guide_gen` 읽기 전용


@dataclass(frozen=True)
class Settings:
    db_dsn: str  # `DB_*` + `YRIS_CHAT_DB_NAME`으로 조립한 것
    core_api_base_url: str
    turn_time_limit_s: float
    engine_retry_max: int
    max_concurrent_turns: int
    max_queued_turns: int
    queue_wait_limit_s: float
    shutdown_grace_s: float
    corpus_dsn: str  # `DB_*` + `YRIS_CHAT_CORPUS_DB_NAME`
    config_path: str  # `config/guide_chat.toml`
    openai_api_key: str
    ip_hash_key: bytes  # 접속 IP 해시 키(LD-29) — 32바이트 이상, Secrets Manager에서 주입
    visitor_purge_interval_s: float  # 만료 한도 창 주기 삭제 간격

    def __repr__(self) -> str:  # DSN의 비밀번호 · API 키가 섞인다 — repr로 새지 않게 이름만.
        return f"Settings({', '.join(f.name for f in fields(self))})"


def _text(raw: str) -> str:
    return raw.strip()


def _base_url(raw: str) -> str:
    value = raw.strip().rstrip("/")
    if not value.startswith(("https://", "http://")):
        raise ValueError
    return value


def _positive_seconds(raw: str) -> float:
    value = float(raw.strip())
    if not math.isfinite(value) or value <= 0:
        raise ValueError
    return value


def _non_negative_int(raw: str) -> int:
    value = int(raw.strip())
    if value < 0:
        raise ValueError
    return value


def _positive_int(raw: str) -> int:
    value = int(raw.strip())
    if value < 1:
        raise ValueError
    return value


def _hash_key(raw: str) -> bytes:
    value = raw.strip().encode()
    if len(value) < 32:
        raise ValueError
    return value


# (필드, 환경변수, 변환) — 표 순서가 SPEC §3.1 표 순서다.
_SPEC: tuple[tuple[str, str, Callable[[str], Any]], ...] = (
    ("core_api_base_url", "YRIS_CHAT_CORE_API_BASE_URL", _base_url),
    ("turn_time_limit_s", "YRIS_CHAT_TURN_TIME_LIMIT_S", _positive_seconds),
    ("engine_retry_max", "YRIS_CHAT_ENGINE_RETRY_MAX", _non_negative_int),
    ("max_concurrent_turns", "YRIS_CHAT_MAX_CONCURRENT_TURNS", _positive_int),
    ("max_queued_turns", "YRIS_CHAT_MAX_QUEUED_TURNS", _non_negative_int),
    ("queue_wait_limit_s", "YRIS_CHAT_QUEUE_WAIT_LIMIT_S", _positive_seconds),
    ("shutdown_grace_s", "YRIS_CHAT_SHUTDOWN_GRACE_S", _positive_seconds),
    ("config_path", "YRIS_CHAT_CONFIG_PATH", _text),
    ("openai_api_key", "OPENAI_API_KEY", _text),
    ("ip_hash_key", "YRIS_CHAT_IP_HASH_KEY", _hash_key),
    ("visitor_purge_interval_s", "YRIS_CHAT_VISITOR_PURGE_INTERVAL_S", _positive_seconds),
)

REQUIRED_ENV: tuple[str, ...] = (*DB_ENV, DB_NAME_ENV, CORPUS_DB_NAME_ENV, *(env for _, env, _ in _SPEC))


def dsn(env: Mapping[str, str], name_env: str) -> str:
    """`DB_*` 넷에 `name_env`의 논리 DB 이름을 붙인 접속 문자열. 빠진 변수는 이름만 모아 알린다."""
    names = (*DB_ENV, name_env)
    missing = [name for name in names if not env.get(name, "").strip()]
    if missing:
        raise SettingsError(missing, [])
    host, port, user, password, dbname = (env[name].strip() for name in names)
    return make_conninfo(host=host, port=port, user=user, password=password, dbname=dbname)


def load_settings(env: Mapping[str, str]) -> Settings:
    """환경변수 → 설정. 빈 값·공백만은 누락으로 본다."""
    missing: list[str] = []
    invalid: list[str] = []
    values: dict[str, Any] = {}
    for field_name, name_env in (("db_dsn", DB_NAME_ENV), ("corpus_dsn", CORPUS_DB_NAME_ENV)):
        try:
            values[field_name] = dsn(env, name_env)
        except SettingsError as exc:
            missing += [name for name in exc.missing if name not in missing]
    for field_name, env_name, convert in _SPEC:
        raw = env.get(env_name)
        if raw is None or not raw.strip():
            missing.append(env_name)
            continue
        try:
            values[field_name] = convert(raw)
        except ValueError:
            invalid.append(env_name)
    if missing or invalid:
        raise SettingsError(missing, invalid)
    return Settings(**values)
