"""api 설정 — 환경변수로만 받고 코드 기본값은 없다(SPEC-FDH-112-api §2.11·§3.7).

빠진 변수와 형식이 틀린 변수는 **이름만** 모아 한 번에 알린다. 값은 어디에도 남기지 않는다
(비밀이 섞여 있다 — AT 서명 키·Redis·Langfuse 자격 증명).

Redis 사용자 이름·비밀번호만 선택이다(SPEC §2.11 2, SD-20). 둘 다 없거나 비면 AUTH 없이 접속하고
(운영 — infra는 주입하지 않는다), 둘 다 있으면 그 사용자로 접속하고(시험용 ACL 사용자, SPEC §4),
하나만 있으면 빠진 쪽 이름을 알리고 기동하지 않는다(케이스 92b).

엔진 설정(모델 값 `config/recall.toml`·검색 수치 환경변수)은 이 모듈이 읽지 않는다 — engine
슬라이스의 `create_engine(env)`가 자기 몫을 검증한다(SPEC-FDH-112-engine §3.9).
"""

from __future__ import annotations

import math
from collections.abc import Callable, Mapping
from dataclasses import dataclass, fields
from typing import Any

# 코드 상수(SPEC §3.7): 대화당 입력 횟수 · 계정당 24시간 대화 수(SD-5).
TURN_LIMIT = 0  # [비공개] 운영 값은 공개 저장소에서 제외
QUOTA_LIMIT = 0  # [비공개] 운영 값은 공개 저장소에서 제외


class SettingsError(Exception):
    """필수 설정 누락·형식 오류. 메시지와 속성에는 변수 이름만 담는다."""

    def __init__(self, missing: list[str], invalid: list[str]) -> None:
        self.missing = missing
        self.invalid = invalid
        super().__init__(f"설정 오류 — 누락 {missing}, 형식 오류 {invalid}")


@dataclass(frozen=True)
class Settings:
    access_signing_secret: str
    redis_host: str
    redis_port: int
    redis_tls: bool
    redis_username: str | None  # None이면 AUTH를 보내지 않는다(redis-py) — 두 값은 함께 None이다
    redis_password: str | None
    langfuse_base_url: str
    langfuse_public_key: str
    langfuse_secret_key: str
    cors_allowed_origins: tuple[str, ...]
    job_deadline_s: float
    poll_wait_s: float
    poll_interval_s: float
    max_jobs: int
    max_waiters: int
    reservation_s: float
    chat_ttl_s: int
    quota_window_s: float
    shutdown_job_grace_s: float
    shutdown_post_grace_s: float
    redis_timeout_s: float
    trace_timeout_s: float
    dd_agent_host: str
    dd_dogstatsd_port: int
    dd_service: str
    dd_env: str
    usage_events_enabled: bool = False  # 이용 사건 기록 — 선택 변수, 없으면 꺼짐

    def __repr__(self) -> str:  # 비밀이 섞인 값 객체 — repr로 새지 않게 이름만.
        return f"Settings({', '.join(f.name for f in fields(self))})"

    @property
    def job_deadline_ms(self) -> int:
        return round(self.job_deadline_s * 1000)

    @property
    def reservation_ms(self) -> int:
        return round(self.reservation_s * 1000)

    @property
    def quota_window_ms(self) -> int:
        return round(self.quota_window_s * 1000)


def _text(raw: str) -> str:
    return raw


def _positive_int(raw: str) -> int:
    value = int(raw.strip())
    if value < 1:
        raise ValueError
    return value


def _port(raw: str) -> int:
    value = int(raw.strip())
    if not 1 <= value <= 65535:
        raise ValueError
    return value


def _positive_seconds(raw: str) -> float:
    value = float(raw.strip())
    if not math.isfinite(value) or value <= 0:
        raise ValueError
    return value


def _boolean(raw: str) -> bool:
    value = raw.strip().lower()
    if value == "true":
        return True
    if value == "false":
        return False
    raise ValueError


def _origins(raw: str) -> tuple[str, ...]:
    origins = tuple(part.strip() for part in raw.split(",") if part.strip())
    if not origins or any(not o.startswith(("https://", "http://")) or o.endswith("/") for o in origins):
        raise ValueError
    return origins


# (필드, 환경변수, 변환) — 필수 변수. 표 순서가 SPEC §3.7 표 순서다(선택인 Redis 사용자 두 개는 빠짐).
_SPEC: tuple[tuple[str, str, Callable[[str], Any]], ...] = (
    ("access_signing_secret", "YRIS_AUTH_ACCESS_SIGNING_SECRET", _text),
    ("redis_host", "REDIS_HOST", _text),
    ("redis_port", "REDIS_PORT", _port),
    ("redis_tls", "YRIS_REDIS_TLS", _boolean),
    ("langfuse_base_url", "LANGFUSE_BASE_URL", _text),
    ("langfuse_public_key", "LANGFUSE_PUBLIC_KEY", _text),
    ("langfuse_secret_key", "LANGFUSE_SECRET_KEY", _text),
    ("cors_allowed_origins", "YRIS_CORS_ALLOWED_ORIGINS", _origins),
    ("job_deadline_s", "YRIS_RECALL_JOB_DEADLINE_S", _positive_seconds),
    ("poll_wait_s", "YRIS_RECALL_POLL_WAIT_S", _positive_seconds),
    ("poll_interval_s", "YRIS_RECALL_POLL_INTERVAL_S", _positive_seconds),
    ("max_jobs", "YRIS_RECALL_MAX_JOBS", _positive_int),
    ("max_waiters", "YRIS_RECALL_MAX_WAITERS", _positive_int),
    ("reservation_s", "YRIS_RECALL_RESERVATION_S", _positive_seconds),
    ("chat_ttl_s", "YRIS_RECALL_CHAT_TTL_S", _positive_int),
    ("quota_window_s", "YRIS_RECALL_QUOTA_WINDOW_S", _positive_seconds),
    ("shutdown_job_grace_s", "YRIS_SHUTDOWN_JOB_GRACE_S", _positive_seconds),
    ("shutdown_post_grace_s", "YRIS_SHUTDOWN_POST_GRACE_S", _positive_seconds),
    ("redis_timeout_s", "YRIS_REDIS_TIMEOUT_S", _positive_seconds),
    ("trace_timeout_s", "YRIS_TRACE_TIMEOUT_S", _positive_seconds),
    ("dd_agent_host", "DD_AGENT_HOST", _text),
    ("dd_dogstatsd_port", "DD_DOGSTATSD_PORT", _port),
    ("dd_service", "DD_SERVICE", _text),
    ("dd_env", "DD_ENV", _text),
)

REQUIRED_ENV: tuple[str, ...] = tuple(env for _, env, _ in _SPEC)
REDIS_USERNAME_ENV = "YRIS_REDIS_USERNAME"
REDIS_PASSWORD_ENV = "YRIS_REDIS_PASSWORD"
OPTIONAL_ENV: tuple[str, ...] = (REDIS_USERNAME_ENV, REDIS_PASSWORD_ENV)
# 이용 사건 기록 켜기 — 선택이고 없거나 비면 꺼짐, `true`·`false` 밖의 값은 형식 오류다.
USAGE_EVENTS_ENV = "YRIS_USAGE_EVENTS_ENABLED"


def _present(env: Mapping[str, str], name: str) -> str | None:
    raw = env.get(name)
    return None if raw is None or not raw.strip() else raw


def load_settings(env: Mapping[str, str]) -> Settings:
    """환경변수 → 설정. 빈 값·공백만은 누락으로 본다(SPEC §2.11 2)."""
    missing: list[str] = []
    invalid: list[str] = []
    values: dict[str, Any] = {}
    for field_name, env_name, convert in _SPEC:
        raw = _present(env, env_name)
        if raw is None:
            missing.append(env_name)
            continue
        try:
            values[field_name] = convert(raw)
        except ValueError:
            invalid.append(env_name)
    username = _present(env, REDIS_USERNAME_ENV)
    password = _present(env, REDIS_PASSWORD_ENV)
    if username is None and password is not None:
        missing.append(REDIS_USERNAME_ENV)
    elif password is None and username is not None:
        missing.append(REDIS_PASSWORD_ENV)
    usage_events = False
    raw_usage = _present(env, USAGE_EVENTS_ENV)
    if raw_usage is not None:
        try:
            usage_events = _boolean(raw_usage)
        except ValueError:
            invalid.append(USAGE_EVENTS_ENV)
    if missing or invalid:
        raise SettingsError(missing, invalid)
    return Settings(
        **values, redis_username=username, redis_password=password, usage_events_enabled=usage_events
    )
