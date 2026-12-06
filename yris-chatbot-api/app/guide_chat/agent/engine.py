"""답변 엔진 — `AnswerEngine` 포트의 실제 구현(SPEC-FDH-12-chatbot-core §3, 구조 문서 §1 · §5).

    입력 가드(분류 콜 1회 — 걸리면 정형 거절문만)
    → 지시문(고정부 + 작품 제목 · 소속 목록 · 회차 제목 · 용어집 — 전부 N 이하)
    → [모델 → 도구(같은 라운드는 병렬) → 모델] × 도구 라운드 상한 이하
    → 답변 스트림 → 출력 게이트(문장 단위) → `Final`

- `run`은 게이트를 통과한 문장을 하나씩 내고 `Final`로 끝난다. 통과한 문장이 없으면 정형 「나오지 않는다」
  문장 하나를 낸다. `result`는 코드가 판정한다 — 모델이 스스로 보고하지 않는다(SPEC §2).
- 실패는 `EngineError`로 올린다 — 「일시 오류인가」와 그때까지 받은 usage · 모델 이름을 싣는다. 턴 제한 시간에
  끊겼을 때(취소)도 그렇게 올려 끊긴 턴이 차감되게 한다. 요청 수준 재시도는 OpenAI 클라이언트가 하고, 스트림
  도중의 실패는 여기서 다시 하지 않는다 — 다시 돌릴지는 턴 실행 쪽이 정한다.
- 로그와 트레이스에 질문 · 답변 · 도구 결과 본문을 넣지 않는다(NFR-2 · C-2) — id · N · 개수 · 토큰만.
"""

from __future__ import annotations

import asyncio
import logging
from collections import Counter
from collections.abc import AsyncIterator, Iterator, Mapping
from contextlib import aclosing, contextmanager
from typing import Any

import httpx
import httpx2
import openai
from agents import (
    Agent,
    GuardrailFunctionOutput,
    InputGuardrailTripwireTriggered,
    ModelBehaviorError,
    ModelRefusalError,
    ModelSettings,
    RunConfig,
    RunContextWrapper,
    Runner,
    input_guardrail,
)
from agents.models.interface import Model
from agents.models.openai_responses import OpenAIResponsesModel
from langfuse import Langfuse
from openai import AsyncOpenAI
from openai.types.responses import ResponseTextDeltaEvent
from openai.types.shared import Reasoning

from app.guide_chat import guard
from app.guide_chat.agent import character_graph
from app.guide_chat.agent.config import EngineConfig
from app.guide_chat.agent.corpus import Corpus, Work
from app.guide_chat.agent.ledger import Ledger
from app.guide_chat.agent.prompts import Prompts, load_prompts, prompt_version
from app.guide_chat.agent.search import SOURCE_ID
from app.guide_chat.agent.tools import TOOLS, RoundHooks, TurnState
from app.guide_chat.gate import Gate
from app.guide_chat.ports import (
    EngineError,
    Final,
    Sentence,
    SummaryInput,
    SummaryResult,
    TurnInput,
)

logger = logging.getLogger(__name__)

LANGUAGE = {"ko": "Korean (한국어)", "en": "English"}


def build_client(api_key: str, config: EngineConfig) -> AsyncOpenAI:
    """OpenAI 클라이언트 — 콜 무응답 시간과 요청 수준 재시도는 설정 값이다(SPEC §3.3)."""
    return AsyncOpenAI(
        api_key=api_key, timeout=openai.Timeout(config.call_timeout_s), max_retries=config.max_retries
    )


def build_loop_model(config: EngineConfig, client: AsyncOpenAI) -> Model:
    """루프 모델(Responses API · 스트리밍) — 읽기 시간 제한이 청크 간격이다."""
    streaming = client.with_options(timeout=openai.Timeout(config.call_timeout_s, read=config.chunk_gap_s))
    return OpenAIResponsesModel(model=config.loop_model, openai_client=streaming)


def build_engine(
    config: EngineConfig, *, api_key: str, corpus: Corpus, langfuse: Langfuse | None = None
) -> tuple[GuideChatEngine, AsyncOpenAI]:
    """운영 조립 — (엔진, 닫아야 할 OpenAI 클라이언트). 기동 때 OpenAI에 접속하지 않는다."""
    client = build_client(api_key, config)
    engine = GuideChatEngine(
        config=config,
        prompts=load_prompts(),
        corpus=corpus,
        client=client,
        loop_model=build_loop_model(config, client),
        langfuse=langfuse,
    )
    return engine, client


def is_transient(exc: BaseException) -> bool:
    """OpenAI의 연결 끊김 · 타임아웃 · 429 · 5xx만 일시 오류다. 그 밖은 일시 오류가 아닌 실패다."""
    seen: set[int] = set()
    current: BaseException | None = exc
    while current is not None and id(current) not in seen:
        seen.add(id(current))
        if isinstance(current, openai.APIStatusError):
            return current.status_code == 429 or current.status_code >= 500
        if isinstance(current, (openai.APIConnectionError, httpx2.TransportError, httpx.TransportError)):
            return True  # `APITimeoutError`는 `APIConnectionError`다 · 스트림 도중의 전송 오류
        current = current.__cause__ or current.__context__
    return False


def build_instructions(
    fixed: str,
    *,
    title: str,
    boundary: int,
    lang: str,
    groups: list[str],
    episodes: list[dict[str, Any]],
    glossary: list[dict[str, Any]],
    summary: str,
    display_offset: Mapping[int, int] | None = None,
) -> str:
    """지시문 = 고정부 + N에 따라 달라지는 부분. 고정부가 앞이라 프롬프트 캐시가 거기 걸린다.

    달라지는 부분은 전부 N 이하다 — 회차 목록은 N까지, 용어집은 공개 회차 ≤ N. 금지 어휘는 적지 않는다(모델에
    금지 이름을 알려 주는 것 자체가 누출이다).

    회차 번호는 표시 번호(시즌 안 번호 + 그 시즌의 `display_offset`)로 적는다 — 모델이 답에 옮겨 적는 번호다
    (SPEC-FDH-371-chatbot).
    """
    offset = display_offset or {}
    listed = [
        {**e, "no": e["no"] + offset.get(e["season"], 0)} if e["season"] else e
        for e in episodes
        if e["ordinal"] <= boundary
    ]
    current = next((e for e in listed if e["ordinal"] == boundary), None)
    mark = f" = S{current['season']}E{current['no']}" if current and current["season"] else ""
    lines = "\n".join(
        f"{e['ordinal']} = S{e['season']}E{e['no']}. {e['title']}"
        if e["season"]
        else f"{e['ordinal']}. {e['title']}"
        for e in listed
    )
    terms = "\n".join(f"{g['en']} = {g['ko']}" for g in glossary)
    parts = [
        fixed,
        f'WORK: "{title}"',
        f"BOUNDARY: episode {boundary} (absolute){mark}. The user has watched up to this episode.",
        f"REPLY LANGUAGE: {LANGUAGE[lang]}",
        f"GROUPS: {', '.join(groups) or '(none)'}",
        f"EPISODES (absolute = S<season>E<episode>. title):\n{lines or '(none)'}",
        f"GLOSSARY (English = Korean):\n{terms or '(none)'}",
    ]
    if summary:
        parts.append(f"CONVERSATION SUMMARY (earlier turns of this conversation):\n{summary}")
    return "\n\n".join(parts)


def decide(*, answered: bool, cited: int, other_results: int, refused: bool) -> str:
    """`result` 판정(SPEC §2) — 코드가 정한다.

    `answered` = 게이트를 통과한 문장이 있는가 · `cited` = 답에 인용된 검색 히트 수 ·
    `other_results` = 검색 밖 도구가 돌려준 결과 수 · `refused` = 모델이 답을 거부했는가.
    """
    if refused and not answered:
        return "refused_scope"
    if not answered:  # 게이트가 모든 문장을 걷어냈다(또는 모델이 아무것도 쓰지 않았다)
        return "absent"
    if cited == 0 and other_results == 0:  # 근거를 하나도 대지 못한 답
        return "absent"
    return "answered"


def history_messages(turn: TurnInput) -> list[dict[str, str]]:
    """이력(요약 뒤 최근 턴)과 이번 질문 → 모델 입력. 요약은 지시문 끝에 싣는다."""
    messages: list[dict[str, str]] = []
    for past in turn.history.turns:
        messages.append({"role": "user", "content": past.question})
        if past.answer:
            messages.append({"role": "assistant", "content": past.answer})
    messages.append({"role": "user", "content": turn.question})
    return messages


def evidence_items(work: Work, hits: list[dict[str, Any]], cited: set[int]) -> list[dict[str, Any]]:
    """답에 인용된 `search_facts` 히트마다 근거 항목 하나(ARCH §4).

    자막 히트는 층 2다. 델타 히트는 `{layer: 1, blockType = 그 델타의 블록}`으로 낸다 — 층 1(게시본)을 읽는
    도구가 없어서 정한 임시 규칙이다(SPEC §3.5 `[미정 — ARCH 역류]`). 회차는 그 히트의 회차다.
    """
    axis = work.axis()
    items = []
    for number in sorted(cited):
        if not 1 <= number <= len(hits):
            continue  # 모델이 지어낸 번호
        hit = hits[number - 1]
        match = SOURCE_ID.match(hit["source_id"])
        ordinal = int(match.group(1)) if hit["kind"] == "delta" and match else hit["episode"]
        season, episode = axis.get(ordinal, (None, None))
        item = {"absoluteNumber": ordinal, "season": season, "episode": episode}
        if hit["kind"] == "subtitle":
            source_key = hit["chunk_key"].removeprefix("subtitle:")
            items.append({"layer": 2, **item, "source": "subtitle", "sourceKey": source_key})
        else:
            items.append({"layer": 1, **item, "blockType": match.group(2) if match else None})
    return items


class _Trace:
    """턴 하나 = Langfuse 트레이스 하나, 도구와 임베딩마다 span. 본문은 넣지 않는다 — id · N · 개수 · 토큰만.

    Langfuse가 없으면(시험 · 배치 · Eval) 아무것도 하지 않는다. 루프의 LLM 호출은 잡지 않는다
    (SPEC §8 `[미정]`).
    """

    def __init__(self, langfuse: Langfuse | None, **metadata: Any) -> None:
        self._root = (
            langfuse.start_observation(name="guide-chat-turn", metadata=metadata) if langfuse else None
        )

    @contextmanager
    def span(self, name: str, **kwargs: Any) -> Iterator[Any]:
        if self._root is None:
            yield None
            return
        observation = self._root.start_observation(name=name, as_type=kwargs.pop("as_type", "tool"), **kwargs)
        try:
            yield observation
        finally:
            observation.end()

    def end(self, **metadata: Any) -> None:
        if self._root is not None:
            self._root.update(metadata=metadata)
            self._root.end()
            self._root = None


@input_guardrail(run_in_parallel=False)
async def input_guard(ctx: RunContextWrapper[TurnState], _agent: Any, _input: Any) -> GuardrailFunctionOutput:
    """SDK 입력 가드레일 — 첫 LLM 콜 앞에서 분류 콜 한 번. 거절이면 루프가 돌지 않는다."""
    state = ctx.context
    state.guard = await state.classify()
    return GuardrailFunctionOutput(
        output_info=state.guard, tripwire_triggered=state.guard["verdict"] == "refuse"
    )


class GuideChatEngine:
    def __init__(
        self,
        *,
        config: EngineConfig,
        prompts: Prompts,
        corpus: Corpus,
        client: AsyncOpenAI,
        loop_model: Model,
        langfuse: Langfuse | None = None,
    ) -> None:
        self._config = config
        self._prompts = prompts
        self._corpus = corpus
        self._client = client
        self._loop_model = loop_model
        self._langfuse = langfuse
        self.prompt_version = prompt_version(prompts, TOOLS)
        # 추론 강도는 명시한다(LD-13) — 값이 틀리면 여기서(기동 때) 터진다.
        self._model_settings = ModelSettings(
            reasoning=Reasoning(effort=config.reasoning_effort),  # type: ignore[arg-type]
            max_tokens=config.max_output_tokens,
            include_usage=True,
            parallel_tool_calls=True,
        )

    # ── 포트 ────────────────────────────────────────────────────

    async def run(self, turn: TurnInput) -> AsyncIterator[Sentence | Final]:
        ledger = Ledger()
        try:
            async with aclosing(self._answer(turn, ledger)) as items:
                async for item in items:
                    yield item
        except EngineError:
            raise
        except asyncio.CancelledError:
            # 턴 제한 시간에 끊겼다 — 그때까지 받은 usage를 실어 올려야 끊긴 턴이 차감된다.
            raise self._error(False, ledger) from None
        except Exception as exc:
            transient = is_transient(exc)
            logger.warning("엔진 실패", extra={"error_class": type(exc).__name__, "transient": transient})
            raise self._error(transient, ledger) from exc

    async def summarize(self, req: SummaryInput) -> SummaryResult:
        """롤링 요약(LD-7) — 지금까지의 요약에 초과분 턴을 접고, 요약문도 출력 게이트를 한 번 거친다."""
        ledger = Ledger()
        cfg = self._config
        try:
            work = self._corpus.work(req.anime_id)
            title = await asyncio.to_thread(work.title, req.lang)
            system = self._prompts.summary.replace("{title}", title).replace("{language}", LANGUAGE[req.lang])
            turns = "\n\n".join(f"Q: {t.question}\nA: {t.answer}" for t in req.turns)
            response = await self._client.chat.completions.create(
                model=cfg.summary_model,
                max_completion_tokens=cfg.max_output_tokens,
                messages=[
                    {"role": "system", "content": system},
                    {"role": "user", "content": f"SUMMARY:\n{req.summary or '(empty)'}\n\nTURNS:\n{turns}"},
                ],
            )
            ledger.add_chat(response.usage)
            questions = [t.question for t in req.turns]
            gate = await asyncio.to_thread(
                Gate, work, req.episode_cut, questions, display_offset=req.display_offset
            )
            return SummaryResult(gate.filter(response.choices[0].message.content or ""), ledger.tokens())
        except Exception as exc:
            raise self._error(is_transient(exc), ledger) from exc

    # ── 턴 ──────────────────────────────────────────────────────

    def _error(self, transient: bool, ledger: Ledger) -> EngineError:
        return EngineError(
            transient=transient,
            tokens=ledger.tokens(),
            model=self._config.loop_model,
            embedding_model=self._config.embed_model,
            prompt_version=self.prompt_version,
        )

    def _final(
        self, result: str, evidence: list[dict[str, Any]], ledger: Ledger, *, guard_refused: bool = False
    ) -> Final:
        cfg = self._config
        tokens = ledger.tokens()
        return Final(
            result, guard_refused, evidence, tokens, cfg.loop_model, cfg.embed_model, self.prompt_version
        )

    def _prepare(self, work: Work, turn: TurnInput, sources: list[str]) -> tuple[str, Gate]:
        """지시문과 게이트 — 코퍼스를 읽는다(스레드에서 부른다). 읽은 것은 작품 캐시에 남는다."""
        n = turn.episode_cut
        instructions = build_instructions(
            self._prompts.instructions,
            title=work.title(turn.lang),
            boundary=n,
            lang=turn.lang,
            groups=character_graph.snapshot(work, n).group_names(),
            episodes=work.episodes(),
            glossary=work.glossary(n),
            summary=turn.history.summary,
            display_offset=turn.display_offset,
        )
        questions = [t.question for t in turn.history.turns] + [turn.question]
        return instructions, Gate(work, n, questions, sources, display_offset=turn.display_offset)

    def _state(
        self, work: Work, turn: TurnInput, messages: list[dict[str, str]], ledger: Ledger, trace: _Trace
    ) -> TurnState:
        """턴의 서버 쪽 컨텍스트 — 임베딩과 입력 가드 콜이 같은 장부에 usage를 더한다."""
        cfg = self._config

        async def embed(text: str) -> str:
            with trace.span("embedding", as_type="embedding", model=cfg.embed_model) as observation:
                response = await self._client.embeddings.create(model=cfg.embed_model, input=text)
                ledger.add_embedding(response.usage)
                if observation is not None and response.usage is not None:
                    observation.update(usage_details={"input": response.usage.prompt_tokens})
            return str(response.data[0].embedding)

        async def classify() -> dict[str, str | None]:
            try:
                verdict, usage = await guard.classify(
                    self._client,
                    model=cfg.guard_model,
                    system=guard.system_prompt(self._prompts.guard, work.title(turn.lang), turn.episode_cut),
                    messages=messages,
                    max_output_tokens=cfg.max_output_tokens,
                )
            except Exception as exc:  # 가드 콜이 실패해도 턴을 막지 않는다 — 통과다
                logger.warning("입력 가드 실패 — 통과", extra={"error_class": type(exc).__name__})
                return dict(guard.PASS)
            ledger.add_chat(usage)
            return verdict

        return TurnState(
            work=work,
            boundary=turn.episode_cut,
            config=cfg,
            embed=embed,
            classify=classify,
            span=trace.span,
            display_offset=turn.display_offset,
        )

    async def _answer(self, turn: TurnInput, ledger: Ledger) -> AsyncIterator[Sentence | Final]:
        cfg, lang = self._config, turn.lang
        work = self._corpus.work(turn.anime_id)
        trace = _Trace(
            self._langfuse,
            anime_id=turn.anime_id,
            episode_cut=turn.episode_cut,
            lang=lang,
            prompt_version=self.prompt_version,
        )
        messages = history_messages(turn)
        state = self._state(work, turn, messages, ledger, trace)
        outcome = "failed"
        gate: Gate | None = None
        try:
            instructions, gate = await asyncio.to_thread(self._prepare, work, turn, state.sources)
            state.mask = gate.mask
            agent = Agent[TurnState](
                name="guide-chatbot",
                instructions=instructions,
                model=self._loop_model,
                tools=list(TOOLS),
                input_guardrails=[input_guard],
                model_settings=self._model_settings,
            )
            result = Runner.run_streamed(
                agent,
                messages,  # type: ignore[arg-type]
                context=state,
                hooks=RoundHooks(),
                max_turns=cfg.max_rounds + 2,  # 도구를 숨긴 뒤의 백스톱
                run_config=RunConfig(tracing_disabled=True, workflow_name="guide-chatbot"),
            )
            ledger.loop = result.context_wrapper.usage
            refused, cut_short = False, None
            try:
                async for event in result.stream_events():
                    if event.type != "raw_response_event":
                        continue
                    data = event.data
                    if isinstance(data, ResponseTextDeltaEvent):
                        for sentence in gate.feed(data.delta):
                            yield Sentence(sentence)
                    elif data.type == "response.refusal.delta":
                        refused = True
                    elif data.type == "response.incomplete":
                        cut_short = data.response
            except InputGuardrailTripwireTriggered:
                outcome = "refused_scope"
                yield Sentence(self._prompts.refusal(str(state.guard["reason"]), lang, work.title(lang)))
                yield self._final(outcome, [], ledger, guard_refused=True)
                return
            except ModelRefusalError:  # 모델이 답을 거부했다 — 실패가 아니라 `refused_scope`다
                refused = True
            except ModelBehaviorError:
                details = getattr(cut_short, "incomplete_details", None)
                if getattr(details, "reason", None) != "max_output_tokens":
                    raise
                # 길이 상한 잘림은 오류가 아니다 — 잘린 데까지가 답이다. 그 콜의 usage는 SDK가 접지 못했다.
                ledger.add_response(cut_short.usage)
            finally:
                if not result.is_complete:
                    result.cancel()

            for sentence in gate.flush():
                yield Sentence(sentence)
            outcome, canned, evidence = self._settle(work, turn, state, gate, refused)
            if canned:  # 빈 답을 내지 않는다 — 정형 문장 하나
                yield Sentence(canned)
            yield self._final(outcome, evidence, ledger)
        finally:
            self._record(trace, turn, state, gate=gate, ledger=ledger, outcome=outcome)

    def _settle(
        self, work: Work, turn: TurnInput, state: TurnState, gate: Gate, refused: bool
    ) -> tuple[str, str | None, list[dict[str, Any]]]:
        """끝난 답 → (`result`, 통과 문장이 없을 때 낼 정형 문장, 근거 항목)."""
        answered = any(s.strip() for s in gate.kept)
        cited = {i for i in gate.cited if 1 <= i <= len(state.hits)}
        outcome = decide(
            answered=answered, cited=len(cited), other_results=state.other_results, refused=refused
        )
        canned = None
        if not answered:
            canned = self._prompts.absent(turn.lang)
            if outcome == "refused_scope":  # 모델의 답 거부 = 범위 밖 거절문
                canned = self._prompts.refusal("offtopic", turn.lang, work.title(turn.lang))
        return outcome, canned, evidence_items(work, state.hits, cited)

    def _record(
        self,
        trace: _Trace,
        turn: TurnInput,
        state: TurnState,
        *,
        gate: Gate | None,
        ledger: Ledger,
        outcome: str,
    ) -> None:
        """턴마다 구조화 로그 한 줄 + 트레이스 마감(MON-1 · MON-2). 본문은 없다 — 개수와 토큰뿐이다."""
        dropped = Counter(why for why, _ in gate.dropped) if gate else Counter()
        cited = gate.cited if gate else set()
        known = {i for i in cited if 1 <= i <= len(state.hits)}
        tokens = ledger.tokens()
        fields = {
            "anime_id": turn.anime_id,
            "episode_cut": turn.episode_cut,
            "lang": turn.lang,
            "outcome": outcome,
            "guard_reason": state.guard["reason"],
            "rounds": state.rounds,
            "tool_calls": sum(state.calls.values()),
            "tools": ",".join(f"{name}:{count}" for name, count in sorted(state.calls.items())),
            "truncated": state.truncated,
            "budget_refusals": state.exhausted,
            "hits": len(state.hits),
            "cited": len(known),
            "cited_unknown": len(cited - known),  # 검색 히트에 없는 번호 — 모델이 지어낸 인용
            "passed": sum(1 for s in gate.kept if s.strip()) if gate else 0,
            "dropped_episode": dropped["episode"],
            "dropped_name": dropped["name"],
            "dropped_verbatim": dropped["verbatim"],
            "llm_calls": ledger.calls(),
            "embedding_calls": ledger.embedding_calls,
            "prompt_tokens": tokens.prompt,
            "cached_tokens": tokens.cached,
            "completion_tokens": tokens.completion,
            "reasoning_tokens": tokens.reasoning,
            "embedding_tokens": tokens.embedding,
            "prompt_version": self.prompt_version,
        }
        logger.info("엔진 턴", extra=fields)
        trace.end(**fields)
