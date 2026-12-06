"""앱 시험대 — 앱 조립·lifespan·ASGI 클라이언트·Redis 시드 헬퍼.

기한·대기·간격은 설정으로 줄여 돌린다(SPEC §4: 기한 3초, 대기 2초, 간격 0.1초).
"""

from __future__ import annotations

import asyncio
import json
import re
import time
import uuid
from collections.abc import Mapping
from contextlib import AbstractAsyncContextManager
from typing import Any
from urllib.parse import urlparse

import httpx
import redis.asyncio as aioredis
from app.episode_recall.api.services import Services
from app.main import create_app

from tests.support.chat_env import CHAT_ENV
from tests.support.fakes import FaultyGateway, LangfuseStub, RecordingMetrics, ScriptedEngine, engine_factory
from tests.support.tokens import ACCESS_SECRET, access_token, bearer

# 시험용 ACL 사용자(SPEC-FDH-112-api §4) — 키 `recall:*`와 §6 명령 표만 허용(케이스 93).
# 시험은 이 사용자로 붙어 표 밖 명령을 NOPERM으로 잡는다.
CHATBOT_ACL = (
    "on ~recall:* -@all +evalsha +eval +script|load +hget +hmget +hgetall +hset +hincrby +exists "
    "+expire +pexpire +pexpireat +zadd +zrem +zremrangebyscore +zcard +zrange +ping +hello"
)
_UUID = re.compile(r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
CHATBOT_USER = "chatbot-api"
CHATBOT_PASSWORD = "fdh256-chatbot-test-password"


def now_ms() -> int:
    return time.time_ns() // 1_000_000


def base_env(redis_url: str | None, **overrides: str) -> dict[str, str]:
    """시험 앱 설정 — Redis는 시험용 ACL 사용자로 붙는다(사용자 없이 붙는 운영 모양은 케이스 92b)."""
    parsed = urlparse(redis_url or "redis://127.0.0.1:1")
    env = {
        "YRIS_AUTH_ACCESS_SIGNING_SECRET": ACCESS_SECRET,
        "REDIS_HOST": parsed.hostname or "127.0.0.1",
        "REDIS_PORT": str(parsed.port or 6379),
        "YRIS_REDIS_TLS": "false",
        "YRIS_REDIS_USERNAME": CHATBOT_USER,
        "YRIS_REDIS_PASSWORD": CHATBOT_PASSWORD,
        "LANGFUSE_BASE_URL": "https://langfuse.test",
        "LANGFUSE_PUBLIC_KEY": "pk-test",
        "LANGFUSE_SECRET_KEY": "sk-test",
        "YRIS_CORS_ALLOWED_ORIGINS": "https://yris.live",
        "YRIS_RECALL_JOB_DEADLINE_S": "3",
        "YRIS_RECALL_POLL_WAIT_S": "2",
        "YRIS_RECALL_POLL_INTERVAL_S": "0.1",
        "YRIS_RECALL_MAX_JOBS": "8",
        "YRIS_RECALL_MAX_WAITERS": "200",
        "YRIS_RECALL_RESERVATION_S": "60",
        "YRIS_RECALL_CHAT_TTL_S": "86400",
        "YRIS_RECALL_QUOTA_WINDOW_S": "86400",
        "YRIS_SHUTDOWN_JOB_GRACE_S": "45",
        "YRIS_SHUTDOWN_POST_GRACE_S": "5",
        "YRIS_REDIS_TIMEOUT_S": "2",
        "YRIS_TRACE_TIMEOUT_S": "5",
        "DD_AGENT_HOST": "127.0.0.1",
        "DD_DOGSTATSD_PORT": "8125",
        "DD_SERVICE": "chatbot-api",
        "DD_ENV": "test",
    }
    env.update(overrides)
    return env


# engine 슬라이스(FDH-255) 설정 — 운영 팩토리(`app.main:create_app`)로 앱을 띄우는 시험용.
# 값은 SPEC-FDH-112-engine §3.9 초기값. 비밀 값은 로그 가드(tests/conftest.py)가 찾는다.
ENGINE_API_KEY = "sk-test-engine-key"
ENGINE_DB_PASSWORD = "db-secret-fdh255"
PG_CHATBOT_PASSWORD = "chatbot-fdh255-pg-test"  # 근거 뷰 PG 시험의 chatbot_api 비밀번호(evalset.pgload)


def engine_env(**overrides: str) -> dict[str, str]:
    env = {
        "YRIS_RECALL_VECTOR_TOP_K": "30",
        "YRIS_RECALL_BM25_TOP_K": "30",
        "YRIS_RECALL_FUSED_TOP_K": "40",
        "YRIS_RECALL_RRF_K": "60",
        "YRIS_RECALL_MAX_EPISODES": "12",
        "YRIS_RECALL_EVIDENCE_PER_EPISODE": "3",
        "YRIS_RECALL_BM25_K1": "1.5",
        "YRIS_RECALL_BM25_B": "0.75",
        "YRIS_RECALL_TOPIC_TIMEOUT_S": "10",
        "YRIS_RECALL_EMBED_TIMEOUT_S": "5",
        "YRIS_RECALL_VERIFY_TIMEOUT_S": "25",
        "YRIS_RECALL_DB_TIMEOUT_S": "5",
        "YRIS_RECALL_CORPUS_MAX_BYTES": "201326592",
        "YRIS_RECALL_DB_NAME": "yris_guide_gen",
        "YRIS_RECALL_DB_POOL_SIZE": "8",
        "YRIS_RECALL_DB_POOL_TIMEOUT_S": "5",
        "OPENAI_API_KEY": ENGINE_API_KEY,
        "DB_HOST": "127.0.0.1",
        "DB_PORT": "5432",
        "DB_USERNAME": "chatbot_api",
        "DB_PASSWORD": ENGINE_DB_PASSWORD,
        "DD_AGENT_HOST": "127.0.0.1",
        "DD_DOGSTATSD_PORT": "8125",
        "DD_SERVICE": "chatbot-api",
        "DD_ENV": "test",
    }
    env.update(overrides)
    return env


def new_chat_id() -> str:
    return str(uuid.uuid4())


DEFAULT_TEXT = "거인이 벽을 부수는 장면"


def message(seq: int = 1, text: str = DEFAULT_TEXT, *, anime_id: int = 3, lang: str = "ko") -> dict[str, Any]:
    return {"seq": seq, "animeId": anime_id, "lang": lang, "text": text}


class Harness(AbstractAsyncContextManager["Harness"]):
    def __init__(
        self,
        env: Mapping[str, str],
        *,
        engine: ScriptedEngine | None = None,
        langfuse: LangfuseStub | None = None,
        metrics: RecordingMetrics | None = None,
    ) -> None:
        self.env = dict(env)
        self.engine = engine or ScriptedEngine()
        self.langfuse = langfuse or LangfuseStub()
        self.metrics = metrics or RecordingMetrics()
        self.gateway: FaultyGateway | None = None
        self.uid = str(uuid.uuid4())
        self.token = access_token(self.uid)

        def gateway_factory(client: Any, metrics: Any) -> FaultyGateway:
            self.gateway = FaultyGateway(client, metrics)
            return self.gateway

        self.app = create_app(
            CHAT_ENV | self.env,  # 가이드 챗봇(FDH-12)이 같은 프로세스에 붙는다 — 그 필수 설정
            engine_factory=engine_factory(self.engine),
            metrics=self.metrics,
            gateway_factory=gateway_factory,
            langfuse_transport=self.langfuse.transport(),
            configure_logs=False,
        )
        self._lifespan = self.app.router.lifespan_context(self.app)
        self.client = httpx.AsyncClient(
            transport=httpx.ASGITransport(app=self.app), base_url="http://chatbot.test"
        )

    async def __aenter__(self) -> Harness:
        await self._lifespan.__aenter__()
        return self

    async def __aexit__(self, *exc: object) -> None:
        await self.client.aclose()
        await self._lifespan.__aexit__(None, None, None)
        self.assert_metric_tags_clean()

    def assert_metric_tags_clean(self) -> None:
        """지표 태그에 계정·대화 값 없음(SPEC §2.8 5, 케이스 86) — 모든 하네스 시험이 끝날 때 검사."""
        for _, name, _, tags in self.metrics.events:
            for key, value in tags.items():
                assert key.lower() not in {"uid", "chatid", "chat_id", "userid", "traceid"}, (name, key)
                assert not _UUID.search(value), (name, key, value)

    @property
    def services(self) -> Services:
        return self.app.state.services

    @property
    def gw(self) -> FaultyGateway:
        assert self.gateway is not None
        return self.gateway

    def headers(self, token: str | None = None) -> dict[str, str]:
        return bearer(token or self.token)

    async def post(
        self, chat_id: str, body: Any, *, token: str | None = None, headers: Mapping[str, str] | None = None
    ) -> httpx.Response:
        h = self.headers(token) if headers is None else dict(headers)
        content = body if isinstance(body, (bytes, str)) else json.dumps(body)
        return await self.client.post(
            f"/v1/episode-recall/chats/{chat_id}/messages", content=content, headers=h
        )

    async def get_chat(
        self, chat_id: str, *, token: str | None = None, headers: Mapping[str, str] | None = None
    ) -> httpx.Response:
        h = self.headers(token) if headers is None else dict(headers)
        return await self.client.get(f"/v1/episode-recall/chats/{chat_id}", headers=h)

    async def quota(self, *, token: str | None = None) -> httpx.Response:
        return await self.client.get("/v1/episode-recall/quota", headers=self.headers(token))

    async def drain(self) -> None:
        """작업·후처리 태스크가 모두 끝날 때까지."""
        tasks = self.services.runner.tasks
        while tasks.jobs or tasks.posts:
            await asyncio.gather(*list(tasks.jobs | tasks.posts), return_exceptions=True)


class RedisAdmin:
    """관리 연결(기본 사용자) — 시드·검증·장애 연출. 시험 앱은 시험용 ACL 사용자로 붙는다."""

    def __init__(self, url: str) -> None:
        self.client = aioredis.Redis.from_url(url, decode_responses=True)

    async def aclose(self) -> None:
        await self.client.aclose()

    async def ensure_acl_user(self) -> None:
        await self.client.execute_command(
            "ACL", "SETUSER", CHATBOT_USER, "reset", *CHATBOT_ACL.split(), f">{CHATBOT_PASSWORD}"
        )

    async def chat(self, uid: str, chat_id: str) -> dict[str, str]:
        return await self.client.hgetall(f"recall:chat:{uid}:{chat_id}")

    async def quota(self, uid: str) -> dict[str, str]:
        return await self.client.hgetall(f"recall:quota:{uid}")

    async def resv(self, uid: str) -> list[tuple[str, float]]:
        return await self.client.zrange(f"recall:resv:{uid}", 0, -1, withscores=True)

    async def seed_quota(
        self, uid: str, *, used: int, window_start_ms: int | None = None, window_ms: int = 86400000
    ) -> int:
        start = window_start_ms if window_start_ms is not None else now_ms()
        key = f"recall:quota:{uid}"
        await self.client.hset(key, mapping={"used": str(used), "windowStart": str(start)})
        await self.client.pexpireat(key, start + window_ms)
        return start

    async def seed_resv(self, uid: str, members: Mapping[str, int]) -> None:
        await self.client.zadd(f"recall:resv:{uid}", {k: v for k, v in members.items()})

    async def seed_chat(self, uid: str, chat_id: str, fields: Mapping[str, Any], ttl_s: int = 86400) -> None:
        key = f"recall:chat:{uid}:{chat_id}"
        await self.client.hset(key, mapping={k: str(v) for k, v in fields.items()})
        await self.client.expire(key, ttl_s)


def chat_fields(
    *,
    seqs: list[dict[str, Any]],
    anime_id: int = 3,
    lang: str = "ko",
    turns: int = 0,
    charged: int = 0,
    utterances: list[str] | None = None,
) -> dict[str, Any]:
    """시드용 대화 해시. `seqs`는 순번 1부터 {status, textHash, deadlineAt, traceId, result, error} 필드."""
    fields: dict[str, Any] = {
        "animeId": anime_id,
        "lang": lang,
        "turns": turns,
        "charged": charged,
        "utterances": json.dumps(utterances or [], ensure_ascii=False),
        "lastSeq": len(seqs),
    }
    for n, rec in enumerate(seqs, start=1):
        for key, value in rec.items():
            if value is None:
                continue
            fields[f"msg:{n}:{key}"] = value if isinstance(value, (str, int)) else json.dumps(value)
    return fields


class ServerHarness(AbstractAsyncContextManager["ServerHarness"]):
    """실 uvicorn 서버(같은 이벤트 루프) — 연결 끊김처럼 ASGI 대역이 흉내 못 내는 경우용."""

    def __init__(
        self, env: Mapping[str, str], *, engine: ScriptedEngine | None = None, **config: Any
    ) -> None:
        import uvicorn

        self.inner = Harness(env, engine=engine)
        self.config = uvicorn.Config(
            self.inner.app, host="127.0.0.1", port=0, log_config=None, lifespan="on", **config
        )
        self.server = uvicorn.Server(self.config)
        self._task: asyncio.Task[Any] | None = None
        self.base_url = ""

    async def __aenter__(self) -> ServerHarness:
        self._task = asyncio.create_task(self.server.serve())
        while not self.server.started:
            if self._task.done():
                self._task.result()
            await asyncio.sleep(0.01)
        port = self.server.servers[0].sockets[0].getsockname()[1]
        self.base_url = f"http://127.0.0.1:{port}"
        return self

    async def __aexit__(self, *exc: object) -> None:
        self.server.should_exit = True
        if self._task is not None:
            await self._task
        self.inner.assert_metric_tags_clean()

    @property
    def uid(self) -> str:
        return self.inner.uid

    @property
    def services(self) -> Services:
        return self.inner.services

    def headers(self) -> dict[str, str]:
        return self.inner.headers()
