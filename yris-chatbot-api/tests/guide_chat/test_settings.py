"""가이드 챗봇 설정(SPEC-FDH-12-chatbot-api §3.1) — 환경변수뿐 · 기본값 없음 · 빠지면 이름만 알리고 멈춘다."""

from __future__ import annotations

import pytest
from app.episode_recall.settings import SettingsError
from app.guide_chat.settings import REQUIRED_ENV, load_settings
from app.main import create_app
from psycopg.conninfo import conninfo_to_dict

from tests.guide_chat.support import CHAT_ENV
from tests.test_settings import VALID

DB = {
    "DB_HOST": "db.internal",
    "DB_PORT": "5432",
    "DB_USERNAME": "chatbot_api",
    "DB_PASSWORD": "db password'value",  # 공백 · 따옴표가 섞여도 접속 문자열이 깨지지 않는다
    "YRIS_CHAT_DB_NAME": "yris_chatbot",
    "YRIS_CHAT_CORPUS_DB_NAME": "yris_guide_gen",
}


def test_load_settings_reads_every_spec_variable_without_defaults() -> None:
    settings = load_settings(
        CHAT_ENV | DB | {"YRIS_CHAT_CORE_API_BASE_URL": "http://core-api.internal:8080/"}
    )
    server = {"host": "db.internal", "port": "5432", "user": "chatbot_api", "password": "db password'value"}
    assert set(REQUIRED_ENV) == set(CHAT_ENV)
    # 접속 문자열은 `DB_*` 넷에 논리 DB 이름을 붙여 조립한다 — `sslmode`는 넣지 않는다(`PGSSLMODE`를 따른다)
    assert conninfo_to_dict(settings.db_dsn) == server | {"dbname": "yris_chatbot"}
    assert conninfo_to_dict(settings.corpus_dsn) == server | {"dbname": "yris_guide_gen"}
    assert settings.core_api_base_url == "http://core-api.internal:8080"
    assert (settings.turn_time_limit_s, settings.engine_retry_max, settings.max_concurrent_turns) == (
        600,
        1,
        16,
    )
    assert (settings.max_queued_turns, settings.queue_wait_limit_s, settings.shutdown_grace_s) == (
        128,
        120,
        60,
    )
    assert "db password" not in repr(settings)


@pytest.mark.parametrize("name", sorted(CHAT_ENV), ids=sorted(CHAT_ENV))
def test_load_settings_missing_or_blank_variable_raises_with_name_only(name: str) -> None:
    with pytest.raises(SettingsError) as missing:
        load_settings({k: v for k, v in CHAT_ENV.items() if k != name})
    with pytest.raises(SettingsError) as blank:
        load_settings(CHAT_ENV | {name: "  "})
    assert missing.value.missing == blank.value.missing == [name]


@pytest.mark.parametrize(
    ("name", "value"),
    [
        ("YRIS_CHAT_CORE_API_BASE_URL", "core-api.internal"),
        ("YRIS_CHAT_TURN_TIME_LIMIT_S", "0"),
        ("YRIS_CHAT_TURN_TIME_LIMIT_S", "inf"),
        ("YRIS_CHAT_ENGINE_RETRY_MAX", "-1"),
        ("YRIS_CHAT_ENGINE_RETRY_MAX", "1.5"),
        ("YRIS_CHAT_MAX_CONCURRENT_TURNS", "0"),
        ("YRIS_CHAT_MAX_QUEUED_TURNS", "-1"),
        ("YRIS_CHAT_QUEUE_WAIT_LIMIT_S", "0"),
        ("YRIS_CHAT_SHUTDOWN_GRACE_S", "nan"),
    ],
    ids=[
        "url-scheme",
        "limit-0",
        "limit-inf",
        "retry-negative",
        "retry-float",
        "turns-0",
        "queued-negative",
        "wait-0",
        "grace-nan",
    ],
)
def test_load_settings_malformed_value_reported_as_invalid(name: str, value: str) -> None:
    with pytest.raises(SettingsError) as info:
        load_settings(CHAT_ENV | {name: value})
    assert info.value.invalid == [name]


def test_load_settings_retry_max_zero_is_valid() -> None:
    assert load_settings(CHAT_ENV | {"YRIS_CHAT_ENGINE_RETRY_MAX": "0"}).engine_retry_max == 0


def test_load_settings_no_waiting_room_is_valid() -> None:
    assert load_settings(CHAT_ENV | {"YRIS_CHAT_MAX_QUEUED_TURNS": "0"}).max_queued_turns == 0


def test_create_app_missing_chat_variable_exits_and_logs_name_only(logs) -> None:
    env = dict(VALID, **CHAT_ENV | DB)
    del env["YRIS_CHAT_TURN_TIME_LIMIT_S"]
    with pytest.raises(SystemExit) as info:
        create_app(env, configure_logs=False)
    record = next(line for line in logs.lines() if line["message"].startswith("필수 설정"))
    assert info.value.code == 1
    assert record["missing"] == "['YRIS_CHAT_TURN_TIME_LIMIT_S']"
    assert "db password" not in logs.text()
