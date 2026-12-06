"""운영 조립(`create_app`)에 넘길 가이드 챗봇 환경변수 — 값은 시험이 덮어쓴다.

회차 추론 시험대(`harness.py`)와 가이드 챗봇 시험이 함께 읽는다 — 서로를 import하지 않게 따로 둔다.
"""

from __future__ import annotations

from pathlib import Path

TESTS = Path(__file__).resolve().parents[1]

CHAT_ENV = {
    # 접속 값 — 회차 추론 엔진 시험 환경(`harness.engine_env`)과 같은 이름이라 합치면 그쪽 값이 이긴다
    "DB_HOST": "127.0.0.1",
    "DB_PORT": "1",
    "DB_USERNAME": "nobody",
    "DB_PASSWORD": "db-password-value",
    "YRIS_CHAT_DB_NAME": "none",
    "YRIS_CHAT_CORE_API_BASE_URL": "http://127.0.0.1:1",
    "YRIS_CHAT_TURN_TIME_LIMIT_S": "600",
    "YRIS_CHAT_ENGINE_RETRY_MAX": "1",
    "YRIS_CHAT_MAX_CONCURRENT_TURNS": "16",
    "YRIS_CHAT_MAX_QUEUED_TURNS": "128",
    "YRIS_CHAT_QUEUE_WAIT_LIMIT_S": "120",
    "YRIS_CHAT_SHUTDOWN_GRACE_S": "60",
    "YRIS_CHAT_CORPUS_DB_NAME": "none",
    "YRIS_CHAT_CONFIG_PATH": str(TESTS / "guide_chat" / "guide_chat.test.toml"),
    "OPENAI_API_KEY": "sk-test-openai-key-value",
    "YRIS_CHAT_IP_HASH_KEY": "ip-hash-key-for-tests-32-bytes-or-more",
    "YRIS_CHAT_VISITOR_PURGE_INTERVAL_S": "600",
}
