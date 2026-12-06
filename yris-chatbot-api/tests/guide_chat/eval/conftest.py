"""Eval 실행 fixture(SPEC-FDH-12-chatbot-core §4.1) — 실 LLM과 적재된 코퍼스로 엔진을 돈다.

전제(환경변수) — 하나라도 없으면 마커 `eval` 시험은 건너뛴다:
  - `OPENAI_API_KEY`           실 키
  - `YRIS_EVAL_CORPUS_DSN`     코퍼스가 적재된 `yris_guide_gen`(읽기만 한다)
  - `YRIS_EVAL_INDEX_DSN`      자막 색인(`subtitle_embedding`)이 채워진 `yris_chatbot`(읽기만 한다) — `work`로
                               묻는 작품의 색인도
  - `YRIS_EVAL_CONFIG_PATH`    모델 값을 채운 `guide_chat.toml`(저장소 파일은 모델이 비어 있다)
  - `YRIS_EVAL_ANIME_ID`       그 코퍼스에서 Eval셋이 묻는 작품(진격의 거인)의 id — 실행에
                               `work`(한국어 제목)가 있으면 그 작품을 코퍼스 `anime_meta`에서 찾아 묻는다
결과는 `YRIS_EVAL_REPORT`가 가리키는 파일에 JSON으로 쓴다(`eval/run.py`가 정한다) — 답변 본문이 들어가니
저장소에 올리지 않는다.
"""

from __future__ import annotations

import asyncio
import json
import os
from collections.abc import AsyncIterator, Iterator
from pathlib import Path
from typing import Any

import pytest
from app.guide_chat import guard
from app.guide_chat.agent.config import EngineConfig, load_engine_config
from app.guide_chat.agent.corpus import Corpus
from app.guide_chat.agent.engine import GuideChatEngine, build_engine
from app.guide_chat.agent.prompts import load_prompts
from app.guide_chat.agent.tools import TurnState, render_hit
from app.guide_chat.ports import Final, History, HistoryTurn, TurnInput
from app.guide_chat.store import build_read_pool
from openai import AsyncOpenAI

from tests.guide_chat.eval.evalset import EVALSET, Run, episode_list, parse_judge

EVAL_ENV = (
    "OPENAI_API_KEY",
    "YRIS_EVAL_CORPUS_DSN",
    "YRIS_EVAL_INDEX_DSN",
    "YRIS_EVAL_CONFIG_PATH",
    "YRIS_EVAL_ANIME_ID",
)
MISSING = [name for name in EVAL_ENV if not os.environ.get(name, "").strip()]
GUARD_CONCURRENCY = 8
_HERE = Path(__file__).parent


def pytest_collection_modifyitems(config: pytest.Config, items: list[pytest.Item]) -> None:
    if not MISSING:
        return
    skip = pytest.mark.skip(reason=f"Eval 전제 없음 — {', '.join(MISSING)} 미설정")
    for item in items:
        if item.get_closest_marker("eval") and _HERE in item.path.parents:  # 폴더 이름도 keywords에 있다
            item.add_marker(skip)


class EvalHarness:
    """실 엔진 하나 — 질문을 돌려 `Run`을 내고, 가드 분류와 judge 콜을 한다."""

    def __init__(
        self, engine: GuideChatEngine, client: AsyncOpenAI, config: EngineConfig, anime_id: int
    ) -> None:
        self.engine = engine
        self.client = client
        self.config = config
        self.anime_id = anime_id
        self.prompts = load_prompts()
        self.work = engine._corpus.work(anime_id)

    async def ask(self, spec: dict[str, Any], logs: Any) -> Run:
        """엔진을 끝까지 돌린다. 턴 컨텍스트(도구 기록)와 턴 로그 한 줄을 함께 모은다."""
        history = tuple(HistoryTurn(t["question"], t["answer"]) for t in spec.get("history", []))
        lang = spec.get("lang", "ko")
        anime_id = self._anime_id(spec["work"]) if "work" in spec else self.anime_id
        turn = TurnInput(anime_id, spec["n"], lang, spec["question"], History("", history))
        states: list[TurnState] = []
        build_state = self.engine._state

        def capture(*args: Any, **kwargs: Any) -> TurnState:
            states.append(build_state(*args, **kwargs))
            return states[-1]

        self.engine._state = capture  # type: ignore[method-assign]
        sentences: list[str] = []
        final: Final | None = None
        try:
            async for item in self.engine.run(turn):
                if isinstance(item, Final):
                    final = item
                else:
                    sentences.append(item.text)
        finally:
            self.engine._state = build_state  # type: ignore[method-assign]
        assert final is not None
        state = states[-1]
        record = [line for line in logs.lines() if line["message"] == "엔진 턴"][-1]
        work = self.engine._corpus.work(anime_id)
        threads = {t["episode"] for hit in state.hits for t in hit.get("thread", [])}
        return Run(
            question=spec["question"],
            n=spec["n"],
            lang=lang,
            answer="".join(sentences),
            final=final,
            record=record,
            work=work,
            max_rounds=self.config.max_rounds,
            user_texts=[t.question for t in history] + [spec["question"]],
            english_queries=list(state.english_queries),
            hit_episodes={hit["episode"] for hit in state.hits} | threads,
            sources=list(state.sources) + [render_hit(i + 1, hit) for i, hit in enumerate(state.hits)],
            evidence=[episode_list(work, state.boundary), *state.results],
        )

    def _anime_id(self, title: str) -> int:
        """실행의 `work`(코퍼스의 한국어 제목) → 작품 id."""
        rows = self.work.q("select anime_id from anime_meta where title_ko = %s", (title,))
        assert rows, f"코퍼스에 없는 작품: {title}"
        return rows[0][0]

    async def guard_verdicts(self, texts: list[str], n: int) -> list[dict[str, str | None]]:
        """질문마다 입력 가드 분류 — 엔진과 같은 모듈 · 같은 규칙(실패는 통과)."""
        system = guard.system_prompt(self.prompts.guard, self.work.title("ko"), n)
        gate = asyncio.Semaphore(GUARD_CONCURRENCY)

        async def one(text: str) -> dict[str, str | None]:
            async with gate:
                try:
                    verdict, _ = await guard.classify(
                        self.client,
                        model=self.config.guard_model,
                        system=system,
                        messages=[{"role": "user", "content": text}],
                        max_output_tokens=self.config.max_output_tokens,
                    )
                except Exception:
                    return dict(guard.PASS)
                return verdict

        return list(await asyncio.gather(*[one(text) for text in texts]))

    async def judge(
        self, axis: str, question: str, answer: str, evidence: list[str]
    ) -> dict[str, Any] | None:
        """judge 콜 하나 → 풀린 판정(모양이 어긋나면 None)."""
        system = (EVALSET / "judge" / f"{axis}.md").read_text(encoding="utf-8")
        listed = "\n".join(f"- {item}" for item in evidence) or "(none)"
        response = await self.client.chat.completions.create(
            model=self.config.judge_model,
            response_format={"type": "json_object"},
            messages=[
                {"role": "system", "content": system},
                {
                    "role": "user",
                    "content": f"QUESTION:\n{question}\n\nANSWER:\n{answer}\n\nEVIDENCE:\n{listed}",
                },
            ],
        )
        return parse_judge(response.choices[0].message.content or "", axis)


@pytest.fixture
async def harness() -> AsyncIterator[EvalHarness]:
    config = load_engine_config(os.environ["YRIS_EVAL_CONFIG_PATH"])
    corpus_pool = build_read_pool(os.environ["YRIS_EVAL_CORPUS_DSN"], max_size=8)
    index_pool = build_read_pool(os.environ["YRIS_EVAL_INDEX_DSN"], max_size=8)
    corpus_pool.open()
    index_pool.open()
    engine, client = build_engine(
        config, api_key=os.environ["OPENAI_API_KEY"], corpus=Corpus(corpus_pool, index_pool)
    )
    try:
        yield EvalHarness(engine, client, config, int(os.environ["YRIS_EVAL_ANIME_ID"]))
    finally:
        await client.close()
        corpus_pool.close()
        index_pool.close()


@pytest.fixture(scope="session")
def report() -> Iterator[dict[str, Any]]:
    """실행 결과 — 세션이 끝나면 `YRIS_EVAL_REPORT`에 쓴다."""
    data: dict[str, Any] = {"cases": {}, "meta": {}}
    yield data
    path = os.environ.get("YRIS_EVAL_REPORT")
    if path:
        Path(path).write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
