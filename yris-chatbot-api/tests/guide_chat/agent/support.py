"""답변 엔진 시험 도구 — DB 없는 코퍼스 대역(`stub_work`)과 모델 대역."""

from __future__ import annotations

import json
import threading
from collections.abc import Callable, Iterable
from dataclasses import replace
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

import httpx2
from agents import FunctionTool
from agents.testing import ScriptedModel
from agents.testing.model import _stream_events_for_step
from agents.tool_context import ToolContext
from app.guide_chat.agent.config import EngineConfig, load_engine_config
from app.guide_chat.agent.corpus import Work
from app.guide_chat.agent.engine import GuideChatEngine
from app.guide_chat.agent.prompts import Prompts, load_prompts
from app.guide_chat.agent.tools import TurnState
from app.guide_chat.ports import Final, History, TurnInput
from openai import AsyncOpenAI, OpenAI

ANIME = 3
TITLES = ("진격의 거인", "Attack on Titan", "Shingeki no Kyojin", "進撃の巨人")

# 노드 → {표면(소문자): 공개 회차}
NAMES: dict[str, dict[str, int]] = {
    "3:character:eren-jaeger": {"eren jaeger": 1, "엘런 예거": 1, "에렌": 1},
    "3:character:erwin-smith": {"erwin smith": 9, "에르빈 스미스": 9},
    "3:character:christa-lenz": {"christa lenz": 3, "historia reiss": 29, "히스토리아 레이스": 29},
    "3:character:female-titan": {"female titan": 17, "여성형 거인": 17},
    "3:character:unknown-soldier": {"unknown soldier": 30},
    "3:term:attack-titan": {"attack titan": 40, "진격의 거인": 40},
}


class StubWork(Work):
    """DB 없는 작품 — 캐시를 미리 채워 두고, 캐시에 없는 조회(SQL)는 빈 결과다."""

    def __init__(self, anime_id: int = ANIME) -> None:
        super().__init__(anime_id, None, None)  # type: ignore[arg-type]
        self.queries: list[str] = []

    def q(self, sql: str, params: tuple | list = ()) -> list[tuple]:
        self.queries.append(sql)
        return []

    def q_index(self, sql: str, params: tuple | list = ()) -> list[tuple]:
        self.queries.append(sql)
        return []


def stub_work(
    *,
    anime_id: int = ANIME,
    season_length: int = 12,
    episodes: int = 40,
    names: dict[str, dict[str, int]] | None = None,
    events: tuple = (),
    glossary: list[dict[str, Any]] | None = None,
    lines: dict[int, list[str]] | None = None,
    policy: dict[str, int] | None = None,
) -> StubWork:
    """시즌마다 `season_length`화인 작품 — 통산 n = (시즌 − 1) × `season_length` + 회차.

    용어집은 공개 회차(`reveal`)로 미리 걸러 모든 기준 회차에 심는다.
    """
    work = StubWork(anime_id)
    axis = {n: ((n - 1) // season_length + 1, (n - 1) % season_length + 1) for n in range(1, episodes + 1)}
    work.memo("titles", lambda: TITLES)
    work.memo("axis", lambda: axis)
    work.memo(
        "episodes",
        lambda: [{"ordinal": n, "season": s, "no": e, "title": f"제목 {n}"} for n, (s, e) in axis.items()],
    )
    work.memo("graph-events", lambda: (events, NAMES if names is None else names, {}))
    work.memo("exposure-policy", lambda: policy or {})
    for n in range(episodes + 1):
        visible = [g for g in glossary or [] if (g.get("reveal") or 0) <= n]
        work.memo(("glossary", n), lambda v=visible: v)
        work.memo(("lines", n), lambda n=n: (lines or {}).get(n, []))
    return work


# ── 엔진 대역 ────────────────────────────────────────────────────

CONFIG_PATH = Path(__file__).resolve().parents[1] / "guide_chat.test.toml"
CHAT_USAGE = {"prompt_tokens": 100, "completion_tokens": 10, "total_tokens": 110}
EMBED_USAGE = {"prompt_tokens": 7, "total_tokens": 7}
OK_GUARD = '{"guard": {"verdict": "ok", "reason": null}}'


class StubCorpus:
    """작품 id → 미리 만든 `Work` 하나."""

    def __init__(self, work: Work) -> None:
        self._work = work

    def work(self, anime_id: int) -> Work:
        assert anime_id == self._work.anime_id
        return self._work


class FakeOpenAI:
    """Chat Completions(입력 가드 · 요약)와 Embeddings의 HTTP 대역 — 네트워크로 나가지 않는다.

    `chat`은 응답 본문(문자열) · 상태 코드(int) · 예외 중 하나이거나, 요청 본문을 받아 그 셋 중 하나를
    돌려주는 함수다. 받은 요청은 `requests`에 (경로, 본문)으로 남는다.
    """

    def __init__(
        self,
        chat: Any = OK_GUARD,
        *,
        chat_usage: dict[str, Any] | None = None,
        embedding: Callable[[str], list[float]] = lambda text: [0.0, 1.0],
    ) -> None:
        self.chat = chat
        self.chat_usage = chat_usage or CHAT_USAGE
        self.embedding = embedding
        self.requests: list[tuple[str, dict[str, Any]]] = []

    def paths(self) -> list[str]:
        return [path for path, _ in self.requests]

    def __call__(self, request: httpx2.Request) -> httpx2.Response:
        body = json.loads(request.content)
        path = request.url.path.removeprefix("/v1")
        self.requests.append((path, body))
        if path == "/embeddings":
            inputs = body["input"] if isinstance(body["input"], list) else [body["input"]]
            data = [
                {"object": "embedding", "index": i, "embedding": self.embedding(text)}
                for i, text in enumerate(inputs)
            ]
            usage = {k: v * len(inputs) for k, v in EMBED_USAGE.items()}
            return httpx2.Response(
                200, json={"object": "list", "data": data, "model": body["model"], "usage": usage}
            )
        answer = self.chat(body) if callable(self.chat) else self.chat
        if isinstance(answer, Exception):
            raise answer
        if isinstance(answer, int):
            return httpx2.Response(answer, json={"error": {"message": "scripted", "type": "scripted"}})
        message = {"role": "assistant", "content": answer}
        return httpx2.Response(
            200,
            json={
                "id": "chatcmpl-test",
                "object": "chat.completion",
                "created": 0,
                "model": body["model"],
                "choices": [{"index": 0, "message": message, "finish_reason": "stop"}],
                "usage": self.chat_usage,
            },
        )

    def sync_client(self) -> OpenAI:
        """배치가 쓰는 동기 클라이언트."""
        return OpenAI(
            api_key="sk-test",
            base_url="http://127.0.0.1:1/v1",
            max_retries=0,
            http_client=httpx2.Client(transport=httpx2.MockTransport(self)),
        )

    def client(self) -> AsyncOpenAI:
        return AsyncOpenAI(
            api_key="sk-test",
            base_url="http://127.0.0.1:1/v1",
            max_retries=0,
            http_client=httpx2.AsyncClient(transport=httpx2.MockTransport(self)),
        )


def engine_config(**overrides: Any) -> EngineConfig:
    """시험 설정 파일(가짜 모델 이름) + 덮어쓸 값."""
    return replace(load_engine_config(str(CONFIG_PATH)), **overrides)


def make_engine(
    steps: Iterable[Any] = (),
    *,
    work: Work | None = None,
    openai: FakeOpenAI | None = None,
    langfuse: Any = None,
    prompts: Prompts | None = None,
    **overrides: Any,
) -> tuple[GuideChatEngine, ScriptedModel, FakeOpenAI]:
    """대역 위의 엔진 — 루프 모델은 `ScriptedModel`, 가드 · 요약 · 임베딩은 `FakeOpenAI`."""
    fake = openai or FakeOpenAI()
    model = ScriptedModel(steps)
    engine = GuideChatEngine(
        config=engine_config(**overrides),
        prompts=prompts or load_prompts(),
        corpus=StubCorpus(work or stub_work()),  # type: ignore[arg-type]
        client=fake.client(),
        loop_model=model,
        langfuse=langfuse,
    )
    return engine, model, fake


def turn(
    question: str = "에렌은 누구야?", *, n: int = 12, lang: str = "ko", history: History | None = None
) -> TurnInput:
    return TurnInput(ANIME, n, lang, question, history or History("", ()))


def turn_state(work: Work | None = None, *, n: int = 12, **overrides: Any) -> TurnState:
    """도구를 직접 부를 때의 턴 컨텍스트 — 임베딩은 고정 벡터, 가드는 통과."""

    async def embed(text: str) -> str:
        return "[0.0, 1.0]"

    async def classify() -> dict[str, str | None]:
        return {"verdict": "ok", "reason": None}

    return TurnState(
        work=work or stub_work(),
        boundary=n,
        config=engine_config(**overrides),
        embed=embed,
        classify=classify,
    )


async def call_tool(tool: FunctionTool, state: TurnState, **args: Any) -> str:
    """도구 하나를 SDK가 부르는 길 그대로(JSON 인자) 부른다."""
    payload = json.dumps(args)
    ctx = ToolContext(context=state, tool_name=tool.name, tool_call_id="call-1", tool_arguments=payload)
    return await tool.on_invoke_tool(ctx, payload)


async def collect(engine: GuideChatEngine, turn_input: TurnInput) -> tuple[list[str], Final]:
    """엔진을 끝까지 돌려 (낸 문장들, `Final`)."""
    sentences: list[str] = []
    final: Final | None = None
    async for item in engine.run(turn_input):
        if isinstance(item, Final):
            final = item
        else:
            sentences.append(item.text)
    assert final is not None
    return sentences, final


class OpenAIServer:
    """루프백 HTTP로 뜨는 OpenAI 대역 — 운영 조립(`create_app`)이 `OPENAI_BASE_URL`로 실제 HTTP를 보낸다.

    `/v1/responses`는 대본(`steps`)의 다음 걸음을 SSE로 흘린다 — 걸음은 `ModelStep`이거나 요청 본문을 받아
    `ModelStep`을 돌려주는 함수다. 그 밖의 경로는 `FakeOpenAI`가 답한다.
    """

    def __init__(self, steps: Iterable[Any], fake: FakeOpenAI | None = None) -> None:
        self.steps = list(steps)
        self.fake = fake or FakeOpenAI()
        self.responses: list[dict[str, Any]] = []  # `/v1/responses` 요청 본문
        outer = self

        class Handler(BaseHTTPRequestHandler):
            def do_POST(self) -> None:
                raw = self.rfile.read(int(self.headers["Content-Length"]))
                if self.path == "/v1/responses":
                    outer.responses.append(json.loads(raw))
                    step = outer.steps.pop(0)
                    step = step(outer.responses[-1]) if callable(step) else step
                    events = _stream_events_for_step(step, preserve_raw_usage=False)
                    payload = "".join(f"event: {e.type}\ndata: {e.model_dump_json()}\n\n" for e in events)
                    status, content_type, body = 200, "text/event-stream", payload.encode()
                else:
                    answer = outer.fake(httpx2.Request("POST", f"http://openai{self.path}", content=raw))
                    status, content_type, body = answer.status_code, "application/json", answer.content
                self.send_response(status)
                self.send_header("Content-Type", content_type)
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def log_message(self, *args: object) -> None:
                pass

        self._server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.url = f"http://127.0.0.1:{self._server.server_port}/v1"

    def __enter__(self) -> OpenAIServer:
        threading.Thread(target=self._server.serve_forever, daemon=True).start()
        return self

    def __exit__(self, *exc: object) -> None:
        self._server.shutdown()
        self._server.server_close()
