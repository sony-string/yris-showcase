"""가이드 챗봇 시험 도구 — 엔진 · 쿼터 대역, core-api `MockTransport`, 앱 하네스."""

from __future__ import annotations

import ast
import asyncio
import json
import uuid
from collections.abc import AsyncIterator, Awaitable, Callable
from datetime import datetime
from pathlib import Path
from typing import Any
from urllib.parse import urlsplit

import httpx
import redis.asyncio as aioredis
from app.episode_recall.auth import AccessTokenVerifier
from app.guide_chat.api.problems import ApiProblem, problem_handler
from app.guide_chat.api.routes import router
from app.guide_chat.api.services import build_services
from app.guide_chat.api.validation import Message
from app.guide_chat.conversation import TurnRef
from app.guide_chat.episode_axis import EpisodeAxis
from app.guide_chat.ports import (
    AnswerEngine,
    Charged,
    Final,
    IpKeys,
    QuotaExhausted,
    QuotaPort,
    QuotaUnavailable,
    Requester,
    Sentence,
    SummaryInput,
    SummaryResult,
    Tokens,
    TurnInput,
    Usage,
    VisitorLimitReached,
)
from app.guide_chat.settings import Settings
from app.guide_chat.stream import EventBuffer
from app.main import create_app
from fastapi import FastAPI
from psycopg.conninfo import conninfo_to_dict
from psycopg_pool import AsyncConnectionPool

from tests.support.chat_env import CHAT_ENV
from tests.support.fakes import RecordingMetrics, ScriptedEngine, engine_factory
from tests.support.tokens import ACCESS_SECRET, access_token, bearer
from tests.test_settings import VALID

ANIME = 42
IP_HASH_KEY = b"ip-hash-key-for-tests-32-bytes-or-more"
QUESTION = "QUESTION-BODY 리바이는 어디 소속이야?"
SENTENCES = ("ANSWER-BODY 첫 문장. ", "둘째 문장.\n", "셋째 문장.")
EVIDENCE = [{"layer": 1, "absoluteNumber": 3, "season": 1, "episode": 3, "blockType": "character-graph"}]
FINAL = Final("answered", False, EVIDENCE, Tokens(100, 40, 20, 5, 7), "loop-model", "embed-model", "pv-1")


def production_env(
    core_api: str, pg_dsn: str, redis_url: str, corpus_dsn: str | None = None
) -> dict[str, str]:
    """운영 조립(`create_app`)을 시험 PostgreSQL · Redis · 로컬 core-api에 붙이는 환경변수.

    앱은 접속 문자열을 `DB_*`와 논리 DB 이름으로 조립한다 — 두 DB가 같은 서버 · 같은 계정이어야 한다.

    `corpus_dsn`을 주지 않으면 코퍼스 자리에 `pg_dsn`(코퍼스 테이블이 없는 DB)을 넣는다 — 답변 엔진이 첫
    조회에서 곧바로 실패해 턴이 `aborted`로 끝난다(엔진 밖을 보는 시험용).
    """
    target = urlsplit(redis_url)
    return (
        VALID
        | CHAT_ENV
        | {
            "YRIS_AUTH_ACCESS_SIGNING_SECRET": ACCESS_SECRET,
            "REDIS_HOST": target.hostname,
            "REDIS_PORT": str(target.port),
            "YRIS_REDIS_USERNAME": "default",  # 로컬 Redis에 ACL 사용자가 없다(레포 CLAUDE.md)
            "YRIS_CHAT_CORE_API_BASE_URL": core_api,
        }
        | database_env(pg_dsn, corpus_dsn)
    )


def database_env(pg_dsn: str, corpus_dsn: str | None = None) -> dict[str, str]:
    """시험 접속 문자열을 앱이 받는 모양(`DB_*` 넷 + 논리 DB 이름 둘)으로 푼다."""
    chat, corpus = conninfo_to_dict(pg_dsn), conninfo_to_dict(corpus_dsn or pg_dsn)
    server = ("host", "port", "user", "password")
    assert [chat.get(k) for k in server] == [corpus.get(k) for k in server]  # 같은 서버 · 같은 계정
    return {
        "DB_HOST": str(chat["host"]),
        "DB_PORT": str(chat.get("port", 5432)),
        "DB_USERNAME": str(chat["user"]),
        "DB_PASSWORD": str(chat["password"]),
        "YRIS_CHAT_DB_NAME": str(chat["dbname"]),
        "YRIS_CHAT_CORPUS_DB_NAME": str(corpus["dbname"]),
    }


def marked_cases(folder: Path) -> set[int]:
    """그 폴더의 `test_*.py`에 `@pytest.mark.case(n)`으로 달린 번호 — SPEC §4 케이스 표와 대조한다."""
    cases: set[int] = set()
    for path in folder.glob("test_*.py"):
        for node in ast.walk(ast.parse(path.read_text(encoding="utf-8"))):
            if isinstance(node, ast.Call) and getattr(node.func, "attr", None) == "case":
                cases |= {arg.value for arg in node.args if isinstance(arg, ast.Constant)}
    return cases


def production_app(env: dict[str, str]) -> FastAPI:
    """운영 팩토리(`create_app`) 그대로 — 같은 프로세스의 회차 추론 엔진만 대역이다(그 설정 없이 뜨게)."""
    engine = engine_factory(ScriptedEngine())
    return create_app(env, engine_factory=engine, metrics=RecordingMetrics(), configure_logs=False)


def episodes(seasons: int = 2, per_season: int = 12) -> dict[str, Any]:
    """core-api 회차 목록 — 시즌 s의 k화 = 통산 (s-1)·per_season + k."""
    return {
        "seasons": [
            {
                "seasonNumber": s,
                "episodes": [
                    {"episodeNumber": e, "title": f"S{s}E{e}", "absoluteNumber": (s - 1) * per_season + e}
                    for e in range(1, per_season + 1)
                ],
            }
            for s in range(1, seasons + 1)
        ]
    }


class CoreApi:
    """`httpx.MockTransport` 핸들러 — `GET /v1/anime/{id}/episodes`."""

    def __init__(self) -> None:
        self.animes: dict[int, dict[str, Any]] = {ANIME: episodes(), ANIME + 1: episodes()}
        self.status = 200
        self.calls = 0

    def __call__(self, request: httpx.Request) -> httpx.Response:
        self.calls += 1
        anime_id = int(request.url.path.split("/")[3])
        if self.status != 200:
            return httpx.Response(self.status)
        if anime_id not in self.animes:
            return httpx.Response(404, json={"type": "guide-not-found"})
        return httpx.Response(200, json=self.animes[anime_id])


class FakeEngine:
    """대본대로 도는 엔진 — 문자열 = 문장, `Final`, 예외 = 그 자리에서 실패, `Event` = 기다림, 숫자 = 초."""

    def __init__(self, *scripts: list[Any]) -> None:
        self.scripts = list(scripts) or [[*SENTENCES, FINAL]]
        self.calls: list[TurnInput] = []
        self.summaries: list[SummaryInput] = []
        self.summary: SummaryResult | Exception = SummaryResult(
            "SUMMARY-BODY", Tokens(prompt=30, completion=9)
        )

    async def run(self, turn: TurnInput) -> AsyncIterator[Sentence | Final]:
        self.calls.append(turn)
        for item in self.scripts[min(len(self.calls), len(self.scripts)) - 1]:
            if isinstance(item, str):
                yield Sentence(item)
            elif isinstance(item, Exception):
                raise item
            elif isinstance(item, asyncio.Event):
                await item.wait()
            elif isinstance(item, (int, float)):
                await asyncio.sleep(item)
            else:
                yield item

    async def summarize(self, req: SummaryInput) -> SummaryResult:
        self.summaries.append(req)
        if isinstance(self.summary, Exception):
            raise self.summary
        return self.summary


class FakeQuota:
    def __init__(self) -> None:
        self.usage = Usage(1.0, None)
        self.exhausted_until: datetime | None = None
        self.unavailable = False
        self.charge_error: Exception | None = None
        self.on_charge: Callable[[int], Awaitable[None]] | None = None
        self.snapshots: list[str] = []
        self.admits: list[str] = []
        self.charges: list[tuple[str, int, int]] = []
        self.priced: list[int] = []
        self.price_error: Exception | None = None

    async def snapshot(self, user_uid: str) -> Usage:
        self.snapshots.append(user_uid)
        return self.usage

    async def admit(self, user_uid: str) -> Usage:
        self.admits.append(user_uid)
        if self.unavailable:
            raise QuotaUnavailable
        if self.exhausted_until is not None:
            raise QuotaExhausted(self.exhausted_until)
        return self.usage

    async def charge(self, user_uid: str, turn_id: int, already_charged: int = 0) -> Charged:
        self.charges.append((user_uid, turn_id, already_charged))
        if self.on_charge is not None:
            await self.on_charge(turn_id)
        if self.charge_error is not None:
            raise self.charge_error
        return Charged(self.usage, already_charged + 100)

    async def record_price(self, turn_id: int) -> None:
        self.priced.append(turn_id)
        if self.price_error is not None:
            raise self.price_error


class FakeVisitorLimit:
    """비로그인 한도 포트 대역 — 호출을 적고, 깃발대로 거절 · 확인 불가를 낸다."""

    def __init__(self) -> None:
        self.can_ask = True
        self.reached = False
        self.unavailable = False
        self.settle_error: Exception | None = None
        self.snapshots: list[str] = []
        self.admits: list[tuple[str, IpKeys]] = []
        self.settles: list[tuple[str, str]] = []

    async def snapshot(self, visitor_id: str, ip: IpKeys) -> bool:
        self.snapshots.append(visitor_id)
        if self.unavailable:
            raise QuotaUnavailable
        return self.can_ask

    async def admit(self, visitor_id: str, ip: IpKeys) -> None:
        self.admits.append((visitor_id, ip))
        if self.unavailable:
            raise QuotaUnavailable
        if self.reached:
            raise VisitorLimitReached

    async def settle(self, visitor_id: str, ip: IpKeys, outcome: str) -> bool:
        self.settles.append((visitor_id, outcome))
        if self.settle_error is not None:
            raise self.settle_error
        return self.can_ask


def member(uid: str, visitor_id: str | None = None) -> Requester:
    return Requester("member", uid, visitor_id)


def visitor(visitor_id: str) -> Requester:
    return Requester("visitor", visitor_id, visitor_id)


def events(response: httpx.Response) -> list[dict[str, Any]]:
    return [json.loads(line) for line in response.text.splitlines()]


def message(question: str = QUESTION, *, season: int = 1, episode: int = 12, **over: Any) -> dict[str, Any]:
    body: dict[str, Any] = {
        "question": question,
        "lang": "ko",
        "basis": {"season": season, "episode": episode, "kind": over.pop("kind", "view")},
        "requestId": str(uuid.uuid4()),
    }
    body.update(over)
    return body


class Harness:
    """라우터 + 서비스를 실 PostgreSQL · Redis 위에 조립한다(엔진 · 쿼터 · core-api만 대역)."""

    def __init__(
        self,
        pool: AsyncConnectionPool | None = None,
        redis: aioredis.Redis | None = None,
        *,
        engine: AnswerEngine | None = None,
        quota: QuotaPort | None = None,
        visitor_limit: Any = None,
        time_limit_s: float = 5.0,
        retry_max: int = 1,
        max_turns: int = 16,
        max_queued: int = 0,
        queue_wait_s: float = 5.0,
        shutdown_grace_s: float = 5.0,
        web_origins: frozenset[str] = frozenset(),
    ) -> None:
        self.pool = pool
        self.redis = redis
        self.engine: Any = engine or FakeEngine()
        self.quota: Any = quota or FakeQuota()
        self.visitor_limit: Any = visitor_limit or FakeVisitorLimit()
        self.core = CoreApi()
        self.core_http = httpx.AsyncClient(transport=httpx.MockTransport(self.core), base_url="http://core")
        settings = Settings(
            db_dsn="unused",
            core_api_base_url="http://core",
            turn_time_limit_s=time_limit_s,
            engine_retry_max=retry_max,
            max_concurrent_turns=max_turns,
            max_queued_turns=max_queued,
            queue_wait_limit_s=queue_wait_s,
            shutdown_grace_s=shutdown_grace_s,
            corpus_dsn="unused",
            config_path="unused",
            openai_api_key="unused",
            ip_hash_key=IP_HASH_KEY,
            visitor_purge_interval_s=600,
        )
        self.services = build_services(
            settings,
            verifier=AccessTokenVerifier(ACCESS_SECRET),
            pool=pool,  # type: ignore[arg-type]
            redis=redis,  # type: ignore[arg-type]
            axis=EpisodeAxis(self.core_http),
            quota=self.quota,
            engine=self.engine,
            visitor_limit=self.visitor_limit,
            web_origins=web_origins,
        )
        self.intake = self.services.intake
        self.runner = self.services.runner
        app = FastAPI()
        app.include_router(router)
        app.add_exception_handler(ApiProblem, problem_handler)
        app.state.guide_chat = self.services
        self.client = httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://t")
        self.uid = str(uuid.uuid4())

    async def __aenter__(self) -> Harness:
        return self

    async def __aexit__(self, *exc: object) -> None:
        await self.runner.shutdown()
        await self.client.aclose()
        await self.core_http.aclose()

    def auth(self, uid: str | None = None, visitor: str | None = None) -> dict[str, str]:
        """회원 AT 헤더 — `visitor`를 주면 AT 없이 방문자 번호 쿠키만 싣는다."""
        if visitor is not None:
            return {"cookie": f"yris_vid={visitor}"}
        return bearer(access_token(uid or self.uid))

    # ── HTTP ────────────────────────────────────────────────────

    async def new_chat(
        self,
        body: dict[str, Any] | None = None,
        *,
        anime_id: int = ANIME,
        uid: str | None = None,
        visitor: str | None = None,
    ) -> httpx.Response:
        return await self.client.post(
            f"/v1/chat/newChat/{anime_id}/send", json=body or message(), headers=self.auth(uid, visitor)
        )

    async def send(
        self,
        conversation_id: str,
        body: dict[str, Any] | None = None,
        *,
        uid: str | None = None,
        visitor: str | None = None,
    ) -> httpx.Response:
        return await self.client.post(
            f"/v1/chat/{conversation_id}/send", json=body or message(), headers=self.auth(uid, visitor)
        )

    async def load(
        self, conversation_id: str, *, uid: str | None = None, visitor: str | None = None, **params: Any
    ) -> httpx.Response:
        return await self.client.get(
            f"/v1/chat/{conversation_id}", params=params, headers=self.auth(uid, visitor)
        )

    async def list(
        self, anime_id: int = ANIME, *, uid: str | None = None, visitor: str | None = None, **params: Any
    ) -> httpx.Response:
        return await self.client.get(
            f"/v1/chat/conversation/{anime_id}", params=params, headers=self.auth(uid, visitor)
        )

    async def reconnect(
        self,
        conversation_id: str,
        turn_id: int,
        *,
        uid: str | None = None,
        visitor: str | None = None,
        **params: Any,
    ) -> httpx.Response:
        return await self.client.get(
            f"/v1/chat/{conversation_id}/turns/{turn_id}/stream",
            params=params,
            headers=self.auth(uid, visitor),
        )

    # ── 서비스 직접(스트림을 끝까지 읽지 않고 접수만) ────────────

    async def accept_new_chat(
        self, body: dict[str, Any] | None = None, *, uid: str | None = None, visitor_id: str | None = None
    ) -> TurnRef:
        requester = visitor(visitor_id) if visitor_id else member(uid or self.uid)
        keys = IpKeys("0" * 64, "1" * 64, "2" * 64) if visitor_id else None
        return await self.intake.new_chat(requester, keys, ANIME, _message(body or message()))

    async def drain(self) -> None:
        await self.runner.wait_idle()

    # ── DB · 버퍼 들여다보기 · 심기 ─────────────────────────────

    async def rows(self, sql: str, *params: Any) -> list[dict[str, Any]]:
        assert self.pool is not None
        async with self.pool.connection() as conn:
            cursor = await conn.execute(sql, params)
            return await cursor.fetchall() if cursor.description else []

    async def turn(self, turn_id: int) -> dict[str, Any]:
        return (await self.rows("SELECT * FROM turn WHERE id = %s", turn_id))[0]

    async def count(self, table: str) -> int:
        return (await self.rows(f"SELECT count(*) AS n FROM {table}"))[0]["n"]

    async def buffer(self, turn_id: int) -> list[dict[str, Any]]:
        assert self.redis is not None
        return await EventBuffer(self.redis).events(turn_id) or []

    def _owner(self, uid: str | None, visitor: str | None) -> tuple[str | None, str | None]:
        """(user_uid, visitor_id) — 방문자 번호를 주면 방문자 소유다."""
        return (None, visitor) if visitor else (uid or self.uid, None)

    async def seed_conversation(
        self,
        *,
        uid: str | None = None,
        visitor: str | None = None,
        anime_id: int = ANIME,
        title: str = "제목",
        age_s: float = 0,
    ) -> str:
        rows = await self.rows(
            "INSERT INTO conversation (user_uid, visitor_id, anime_id, title, created_at, last_turn_at)"
            " VALUES (%s, %s, %s, %s, now() - make_interval(secs => %s), now() - make_interval(secs => %s))"
            " RETURNING id",
            *self._owner(uid, visitor),
            anime_id,
            title,
            age_s,
            age_s,
        )
        return str(rows[0]["id"])

    async def seed_turn(
        self,
        conversation_id: str,
        *,
        uid: str | None = None,
        visitor: str | None = None,
        question: str = "질문",
        answer: str = "답",
        cut: int = 12,
        status: str = "done",
        age_s: float = 0,
    ) -> int:
        result = {"done": "answered", "aborted": "aborted", "streaming": None}[status]
        rows = await self.rows(
            "INSERT INTO turn (conversation_id, anime_id, user_uid, visitor_id, question, answer,"
            " episode_cut_answer, episode_cut_basis, lang, result, status, request_id, created_at)"
            " VALUES (%s, (SELECT anime_id FROM conversation WHERE id = %s), %s, %s, %s, %s, %s, 'view',"
            " 'ko', %s, %s, gen_random_uuid(), now() - make_interval(secs => %s)) RETURNING id",
            conversation_id,
            conversation_id,
            *self._owner(uid, visitor),
            question,
            answer,
            cut,
            result,
            status,
            age_s,
        )
        return rows[0]["id"]


def _message(body: dict[str, Any]) -> Message:
    basis = body["basis"]
    return Message(
        body["question"], body["lang"], basis["season"], basis["episode"], basis["kind"], body["requestId"]
    )
