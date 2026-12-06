"""Redis 접속과 Lua 호출(SPEC §6 Redis 클라이언트 규칙).

SPEC §6 명령 표 안의 명령만 보낸다 — 시험용 ACL 사용자(SPEC §4)가 이 표 밖 명령을 거절한다.
- 앱 직접: `EVALSHA`·`SCRIPT LOAD`·`HGET`·`HGETALL`. 접속 `AUTH`는 사용자 이름·비밀번호가 있을 때만
  (둘 다 없으면 보내지 않는다, §2.11 2).
- 파이프라인은 `transaction=False`(MULTI·EXEC 없음).
- Lua는 EVALSHA로 부르고, `NOSCRIPT`면 SCRIPT LOAD 뒤 1회 다시 부른다(케이스 107).
- `client_name`·`CLIENT SETINFO`를 보내지 않는다(`driver_info=None`).
- 클라이언트 자체 재시도는 끈다 — 재시도 여부는 호출 지점이 정한다(`settle`만 재시도, §2.4 6).

오류 분류: 연결 오류·시간 초과·메모리 가득(OOM)·권한(NOPERM)·적재 중은 "Redis를 쓸 수 없음"
(`RedisUnavailable`) → 503. 시간 초과는 따로 `RedisTimeout`으로 알려 `accept` 재읽기(§2.3 11)와
`settle` 재시도가 구분할 수 있게 한다.
"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass
from importlib import resources
from typing import Any

import redis.asyncio as aioredis
from redis import exceptions as rexc
from redis.asyncio.retry import Retry
from redis.backoff import NoBackoff

from app.episode_recall.obs import metrics as m
from app.episode_recall.obs.metrics import Metrics
from app.episode_recall.settings import Settings

SCRIPT_NAMES = ("accept", "start", "settle", "fail", "expire", "quota_read")


class RedisUnavailable(Exception):
    """Redis를 쓸 수 없음(연결·시간 초과·OOM·권한) — 503 `recall-unavailable`."""

    def __init__(self, op: str, cause: str, *, retryable: bool = False) -> None:
        self.op = op
        self.cause = cause
        # 연결 오류·시간 초과만 다시 해 볼 만하다(`settle` 재시도, SPEC §2.4 6). OOM·권한은 아님.
        self.retryable = retryable
        super().__init__(f"{op}: {cause}")


class RedisTimeout(RedisUnavailable):
    """명령 시간 초과 — 반영됐는지 모른다."""


@dataclass(frozen=True)
class LuaScript:
    name: str
    source: str
    sha: str


def load_scripts() -> dict[str, LuaScript]:
    package = resources.files("app.episode_recall") / "lua"
    scripts: dict[str, LuaScript] = {}
    for name in SCRIPT_NAMES:
        source = (package / f"{name}.lua").read_text(encoding="utf-8")
        scripts[name] = LuaScript(name, source, hashlib.sha1(source.encode("utf-8")).hexdigest())
    return scripts


def build_client(settings: Settings) -> aioredis.Redis:
    """접속하지 않고 만든다 — Redis가 없어도 기동한다(SPEC §2.11 3).

    사용자 이름·비밀번호가 둘 다 None이면 redis-py가 AUTH를 보내지 않는다(SPEC §2.11 2, 케이스 92b).
    """
    return aioredis.Redis(
        host=settings.redis_host,
        port=settings.redis_port,
        username=settings.redis_username,
        password=settings.redis_password,
        ssl=settings.redis_tls,
        socket_timeout=settings.redis_timeout_s,
        socket_connect_timeout=settings.redis_timeout_s,
        decode_responses=True,
        protocol=2,
        retry=Retry(NoBackoff(), 0),
        driver_info=None,
        client_name=None,
    )


def _classify(op: str, exc: Exception) -> RedisUnavailable | None:
    name = type(exc).__name__
    if isinstance(exc, (rexc.TimeoutError, TimeoutError)):
        return RedisTimeout(op, name, retryable=True)
    if isinstance(exc, (rexc.ConnectionError, OSError)):
        return RedisUnavailable(op, name, retryable=True)
    if isinstance(exc, (rexc.OutOfMemoryError, rexc.NoPermissionError)):
        return RedisUnavailable(op, name)
    if isinstance(exc, rexc.ResponseError) and str(exc).startswith(("OOM", "NOPERM")):
        return RedisUnavailable(op, name)
    return None


class RedisGateway:
    """Redis 호출 한 곳. 모든 실패를 분류하고 `yris.recall.redis.error{op}`를 올린다."""

    def __init__(self, client: aioredis.Redis, metrics: Metrics) -> None:
        self._client = client
        self._metrics = metrics
        self._scripts = load_scripts()

    @property
    def client(self) -> aioredis.Redis:
        return self._client

    def _fail(self, op: str, exc: Exception) -> Exception:
        classified = _classify(op, exc)
        self._metrics.increment(m.REDIS_ERROR, {"op": op})
        return classified if classified is not None else exc

    async def _evalsha(self, script: LuaScript, keys: list[str], args: list[Any]) -> Any:
        try:
            return await self._client.evalsha(script.sha, len(keys), *keys, *args)
        except rexc.NoScriptError:
            # 스크립트 캐시가 비었다(재시작·SCRIPT FLUSH) — 적재 뒤 1회만 다시 부른다.
            await self._client.script_load(script.source)
            return await self._client.evalsha(script.sha, len(keys), *keys, *args)

    async def run(self, name: str, keys: list[str], args: list[Any]) -> Any:
        try:
            return await self._evalsha(self._scripts[name], keys, args)
        except Exception as exc:
            raise self._fail(name, exc) from exc

    async def hget(self, key: str, field: str) -> str | None:
        try:
            return await self._client.hget(key, field)
        except Exception as exc:
            raise self._fail("hget", exc) from exc

    async def read_chat(self, chat_key: str, quota_key: str) -> tuple[dict[str, str], list[Any]]:
        """대화 해시 HGETALL + `quota_read`를 파이프라인 1왕복으로(SPEC §2.5 1). 원자 아님(§5.3)."""
        script = self._scripts["quota_read"]
        try:
            async with self._client.pipeline(transaction=False) as pipe:
                pipe.hgetall(chat_key)
                pipe.evalsha(script.sha, 1, quota_key)
                chat, quota = await pipe.execute(raise_on_error=False)
            if isinstance(chat, Exception):
                raise chat
            if isinstance(quota, rexc.NoScriptError):
                quota = await self._evalsha(script, [quota_key], [])
            elif isinstance(quota, Exception):
                raise quota
        except Exception as exc:
            raise self._fail("read_chat", exc) from exc
        return dict(chat), list(quota)

    async def aclose(self) -> None:
        await self._client.aclose()
