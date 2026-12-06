"""도구 11개와 턴의 서버 쪽 컨텍스트(PoC `agent.py`, 구조 문서 §2).

컷은 두 겹이다.
  - 기준 회차 N: `TurnState`(LLM에 보내지 않는다)에만 있고 어느 도구의 인자에도 없다 — 작품 id도 그렇다. 모든
    도구가 데이터 층에서 N 이하로 거른다. 회차 도구는 `episode > N`이면 예외가 아니라 「시청 범위 밖」 문장을
    돌려줘 루프가 이어진다.
  - 도구 라운드 상한: 상한을 채우면 `is_enabled`가 도구를 전부 숨겨 모델이 모은 근거로 답하게 한다.

도구 결과에는 글자 상한이 둘 있다(SPEC §3.3) — 하나가 `max_result_chars`를 넘으면 잘라 「잘림」을 덧붙이고,
한 턴 누적이 `max_total_chars`에 닿으면 이후 호출은 일을 하지 않고 「결과 예산을 다 썼다」를 돌려준다.
도구가 모델에 준 위키 원문 줄은 전부 `TurnState.sources`에 모은다 — 출력 게이트의 축자 검사 원천이다.
DB · 임베딩 오류는 도구가 삼키지 않는다(모델에게 오류 글로 돌려주지 않는다) — 턴이 실패해야 한다.
"""

from __future__ import annotations

import asyncio
import functools
from collections import Counter
from collections.abc import Awaitable, Callable, Mapping
from contextlib import AbstractContextManager, nullcontext
from dataclasses import dataclass, field
from typing import Any

from agents import FunctionTool, RunContextWrapper, RunHooks, function_tool

from app.guide_chat.agent import character_graph, episodes, grep, search
from app.guide_chat.agent.config import EngineConfig
from app.guide_chat.agent.corpus import Work

TRUNCATED = "\n… [truncated: the result exceeded the size limit — narrow the request]"
BUDGET_SPENT = (
    "tool result budget for this turn is spent; no more tool results are available."
    " Answer from what you already have."
)


@dataclass
class TurnState:
    """턴 하나의 서버 쪽 컨텍스트 — LLM에 보내지 않는다. 도구 · 훅 · 입력 가드가 읽고 쓴다."""

    work: Work
    boundary: int  # 실효 N(통산)
    config: EngineConfig
    embed: Callable[[str], Awaitable[str]]  # 질의 → 벡터 리터럴(임베딩 usage는 장부에 더해진다)
    classify: Callable[[], Awaitable[dict[str, str | None]]]  # 입력 가드 분류 콜
    span: Callable[[str], AbstractContextManager[Any]] = lambda name: nullcontext()  # 도구 span
    mask: Callable[[str], str] = lambda text: (
        text
    )  # 도구 결과의 미공개 이름 가리기 — 엔진이 게이트의 것을 끼운다
    guard: dict[str, str | None] = field(default_factory=lambda: {"verdict": "ok", "reason": None})
    rounds: int = 0
    pending_round: bool = False  # LLM 응답에 도구 호출이 있었다 — 그 도구들이 시작할 때 `rounds`에 접는다
    hits: list[dict[str, Any]] = field(default_factory=list)  # `search_facts` 히트 — 인용 번호순([1], …)
    sources: list[str] = field(default_factory=list)  # 도구가 준 위키 원문 줄
    results: list[str] = field(default_factory=list)  # 도구가 모델에 준 결과 글 전부(Eval judge의 근거 목록)
    other_results: int = 0  # 검색 밖 도구가 돌려준 결과 수(`result` 판정)
    spent: int = 0  # 도구 결과 누적 글자
    calls: Counter[str] = field(default_factory=Counter)  # 도구별 호출 수
    truncated: int = 0
    exhausted: int = 0  # 예산 소진으로 돌려보낸 호출 수
    english_queries: list[str] = field(default_factory=list)  # `search_facts`의 영어 질의(도구 호출 기록)
    display_offset: Mapping[int, int] = field(default_factory=dict)  # 시즌 → 표시 번호 차이(지시문과 같다)


Ctx = RunContextWrapper[TurnState]


def tools_enabled(ctx: Ctx, _agent: Any) -> bool:
    return ctx.context.rounds < ctx.context.config.max_rounds


class RoundHooks(RunHooks[TurnState]):
    """도구 라운드 세기. `rounds`는 「도구 목록을 만든 뒤 ~ 도구 호출을 푼 뒤」 사이에 바뀌면 안 된다 —

    SDK는 LLM 콜 앞에서 도구 목록을 만들고 응답 뒤에 `is_enabled`를 다시 본다. `on_llm_end`에서 올리면
    모델이 방금 부른 도구가 숨겨져 실행이 깨진다. 그래서 그 턴의 첫 도구가 시작할 때 올린다.
    """

    async def on_llm_end(self, context: Ctx, agent: Any, response: Any) -> None:
        if any(getattr(item, "type", None) == "function_call" for item in response.output):
            context.context.pending_round = True

    async def on_tool_start(self, context: Ctx, agent: Any, tool: Any) -> None:
        state = context.context
        if state.pending_round:  # 턴에 한 번 — 병렬 도구가 같은 턴을 나눠 쓴다(확인과 대입 사이에 await 없음)
            state.pending_round = False
            state.rounds += 1


def _tool(fn: Callable[..., Awaitable[str]]) -> FunctionTool:
    """도구 하나 — 호출 수 · 결과 예산 · span · 글자 상한을 두르고 라운드 상한 뒤에는 숨긴다."""

    @functools.wraps(fn)
    async def wrapper(ctx: Ctx, *args: Any, **kwargs: Any) -> str:
        state = ctx.context
        limits = state.config
        state.calls[fn.__name__] += 1
        if state.spent >= limits.max_total_chars:
            state.exhausted += 1
            return BUDGET_SPENT
        with state.span(fn.__name__):
            text = state.mask(await fn(ctx, *args, **kwargs))
        room = min(limits.max_result_chars, limits.max_total_chars - state.spent)
        if len(text) > room:
            state.truncated += 1
            text = text[:room] + TRUNCATED
        state.spent += min(len(text), room)
        state.results.append(text)
        return text

    return function_tool(wrapper, is_enabled=tools_enabled, failure_error_function=None)


def _beyond(state: TurnState, episode: int) -> str | None:
    """회차 도구의 N 컷 — 예외가 아니라 문장으로 거절해 루프가 이어지게 한다."""
    if int(episode) > state.boundary:
        return (
            f"episode {episode} is beyond the user's watched range"
            f" (up to episode {state.boundary}); not available."
        )
    return None


def _found(res: Any) -> bool:
    """도구가 실제 결과를 돌려줬는가 — 오류 · 모호 · 빈 목록은 결과가 아니다."""
    if isinstance(res, dict):
        return "error" not in res and "ambiguous" not in res and res.get("lines", True) != []
    return bool(res)


def _graph(state: TurnState, op: str, **args: Any) -> tuple[Any, str]:
    """그래프 · 회차 op 하나를 돌려 (원 결과, 모델에 줄 글)을 낸다. 스레드에서 부른다."""
    batch = character_graph.graph_query(state.work, state.boundary, [{"op": op, **args}])
    result = batch[0]["result"]
    if op == "episode" and result.get("no") is not None:  # 머리줄도 표시 번호로(SPEC-FDH-371-chatbot)
        result["no"] += state.display_offset.get(result["season"], 0)
    if _found(result):
        state.other_results += 1
    return result, character_graph.render(state.boundary, batch)


def render_hit(i: int, c: dict[str, Any]) -> str:
    threads = c.get("thread", [])
    return (
        f"[{i}] (ep {c['episode']}, {c['kind']}) {c['text']}"
        + "".join(f"\n    ▸ source L{s['line']}: {s['text']}" for s in c.get("source", []))
        + "".join(
            f"\n    ▸ thread ep {t['episode']} ({t['kind'] or 'record'})"
            f"{' ◀ CURRENT STATE — answer from this' if j == len(threads) - 1 else ''}: {t['text']}"
            for j, t in enumerate(threads)
        )
        + (
            f"\n    ▸ derived from dialogue (subtitle lines {', '.join(map(str, c['anchors'][:6]))})"
            if c.get("kind") == "subtitle" and c.get("anchors")
            else ""
        )
    )


# ── 도구: search / grep / list / get ─────────────────────────────


@_tool
async def search_facts(ctx: Ctx, korean_query: str, english_queries: list[str]) -> str:
    """[비공개] 사실 기록과 자막 사실을 함께 검색해 순위를 매긴 목록을 돌려주는 도구의 설명(모델에 보내는 도구 설명 · 인자 설명). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
    state = ctx.context
    work, n, cfg = state.work, state.boundary, state.config
    en = [q.strip() for q in english_queries if q and q.strip()][:3] or [korean_query]
    state.english_queries += en
    texts = list(dict.fromkeys([*en, korean_query]))
    vecs = dict(zip(texts, await asyncio.gather(*[state.embed(t) for t in texts]), strict=True))
    lists = await asyncio.gather(
        *[asyncio.to_thread(search.retrieve_vector, work, vecs[q], q, n, cfg.top_k) for q in en],
        asyncio.to_thread(search.retrieve_subtitle, work, vecs[korean_query], korean_query, n, cfg.top_k),
    )

    def fuse() -> list[dict[str, Any]]:
        ranked = search.rank([c for lst in lists for c in lst], cfg.top_k, cfg.min_subtitle)
        return search.thread(work, search.enrich(work, ranked, cfg.max_source_lines), n)

    hits = await asyncio.to_thread(fuse)
    seen = {c["chunk_key"] for c in state.hits}
    new = [c for c in hits if c["chunk_key"] not in seen]
    start = len(state.hits)
    state.hits.extend(new)
    state.sources += [s["text"] for c in new for s in c.get("source", [])]
    if not new:
        return "no new facts beyond what earlier searches already returned."
    out = [
        f"{len(new)} fact(s) as of episode {n} (delta items may carry '▸ source L<n>' = raw text they"
        " were extracted from — prefer it when it differs; '▸ thread ep k' = later records of the same"
        " fact thread; the item's own text is the thread's FIRST state, the line marked ◀ CURRENT STATE"
        " is what is true now; 'subtitle' items are Korean facts from dialogue):"
    ]
    out += [render_hit(start + i + 1, c) for i, c in enumerate(new)]
    focus = [ep for ep in episodes.focus_episodes(new) if ep <= n]
    if focus:
        out.append(
            f"evidence clusters on episode(s) {', '.join(map(str, focus))} — call"
            " list_subtitle_facts(episode) for everything the dialogue established there, or"
            " get_episode(episode) if the raw plot text is needed."
        )
    return "\n\n".join(out)


@_tool
async def grep_facts(
    ctx: Ctx,
    *,
    korean_all_of: list[str] | None = None,
    korean_any_of: list[str] | None = None,
    english_all_of: list[str] | None = None,
    english_any_of: list[str] | None = None,
    none_of: list[str] | None = None,
    sources: list[str] | None = None,
) -> str:
    """[비공개] 한국어 · 영어 용어로 보이는 범위 전체를 문자열 그대로 찾는 도구의 설명(모델에 보내는 도구 설명 · 인자 설명). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
    state = ctx.context
    terms = {
        "korean_all_of": korean_all_of,
        "korean_any_of": korean_any_of,
        "english_all_of": english_all_of,
        "english_any_of": english_any_of,
        "none_of": none_of,
    }
    try:
        res = await asyncio.to_thread(
            lambda: grep.grep_bilingual(state.work, state.boundary, sources=sources, **terms)
        )
    except ValueError as e:
        return f"grep refused: {e}"
    hits = res["ko"]["hits"] + res["en"]["hits"]
    if hits:
        state.other_results += 1
    state.sources += [h["full"] for h in hits if h["kind"] == "source"]
    return grep.render_bilingual(res, state.boundary, **terms)


@_tool
async def list_subtitle_facts(ctx: Ctx, episode: int) -> str:
    """[비공개] 한 회차의 대사에서 뽑은 사실을 전부 나열하는 도구의 설명(모델에 보내는 도구 설명 · 인자 설명). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
    state = ctx.context
    if err := _beyond(state, episode):
        return err
    res = await asyncio.to_thread(episodes.episode_subtitle, state.work, episode)
    if res["subtitle"]:
        state.other_results += 1
    return episodes.render({"op": "episode", "args": {"n": episode, "focus": True}, "result": res})


@_tool
async def get_episode(ctx: Ctx, episode: int) -> str:
    """[비공개] 한 회차의 제목 · 줄거리 원문 · 자막 사실을 통째로 돌려주는 도구의 설명(모델에 보내는 도구 설명 · 인자 설명). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
    state = ctx.context
    if err := _beyond(state, episode):
        return err
    res, text = await asyncio.to_thread(_graph, state, "episode", n=episode)
    state.sources += [s["text"] for s in res.get("lines", [])]
    return text


@_tool
async def list_episode_changes(ctx: Ctx, episode: int, block: str | None = None) -> str:
    """[비공개] 한 회차에 기록된 변화와 인용 원문 줄을 나열하는 도구의 설명(모델에 보내는 도구 설명 · 인자 설명). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
    state = ctx.context
    if err := _beyond(state, episode):
        return err
    res, text = await asyncio.to_thread(_graph, state, "episode_changes", n=episode, block=block)
    state.sources += [s["text"] for item in res for s in item.get("source", [])]
    return text


@_tool
async def search_episode_source(ctx: Ctx, episode: int, query: str) -> str:
    """[비공개] 한 회차의 줄거리 원문을 키워드로 찾는 도구의 설명(모델에 보내는 도구 설명 · 인자 설명). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
    state = ctx.context
    if err := _beyond(state, episode):
        return err
    res, text = await asyncio.to_thread(_graph, state, "episode_source", n=episode, query=query)
    state.sources += [s["text"] for s in res.get("lines", [])]
    return text


@_tool
async def get_episode_source_lines(ctx: Ctx, episode: int, lines: list[int]) -> str:
    """[비공개] 한 회차 줄거리 원문의 지정한 줄을 앞뒤 한 줄과 함께 돌려주는 도구의 설명(모델에 보내는 도구 설명 · 인자 설명). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
    state = ctx.context
    if err := _beyond(state, episode):
        return err
    res, text = await asyncio.to_thread(_graph, state, "episode_source", n=episode, lines=lines)
    state.sources += [s["text"] for s in res.get("lines", [])]
    return text


@_tool
async def list_group_members(ctx: Ctx, group: str) -> str:
    """[비공개] 한 집단의 소속 인물을 나열하는 도구의 설명(모델에 보내는 도구 설명 · 인자 설명). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
    return (await asyncio.to_thread(_graph, ctx.context, "members", group=group))[1]


@_tool
async def get_character(ctx: Ctx, name: str) -> str:
    """[비공개] 한 인물의 소속 이력 · 메모 · 능력 · 함께 본 인물을 돌려주는 도구의 설명(모델에 보내는 도구 설명 · 인자 설명). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
    return (await asyncio.to_thread(_graph, ctx.context, "character", name=name))[1]


@_tool
async def get_character_relations(ctx: Ctx, name: str, with_name: str | None = None) -> str:
    """[비공개] 한 인물(또는 두 인물 사이)의 관계 간선을 돌려주는 도구의 설명(모델에 보내는 도구 설명 · 인자 설명). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
    args = {"name": name, **({"with": with_name} if with_name else {})}
    return (await asyncio.to_thread(lambda: _graph(ctx.context, "edges", **args)))[1]


@_tool
async def list_character_events(
    ctx: Ctx, name: str, kinds: list[str] | None = None, since: int | None = None
) -> str:
    """[비공개] 한 인물이 회차에 걸쳐 바뀐 내역을 시간순으로 나열하는 도구의 설명(모델에 보내는 도구 설명 · 인자 설명). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
    args = {"name": name, **({"kinds": kinds} if kinds else {}), **({"since": since} if since else {})}
    return (await asyncio.to_thread(lambda: _graph(ctx.context, "events", **args)))[1]


TOOLS: list[FunctionTool] = [
    search_facts,
    grep_facts,
    list_subtitle_facts,
    get_episode,
    list_episode_changes,
    search_episode_source,
    get_episode_source_lines,
    list_group_members,
    get_character,
    get_character_relations,
    list_character_events,
]
EPISODE_TOOLS = (
    "list_subtitle_facts",
    "get_episode",
    "list_episode_changes",
    "search_episode_source",
    "get_episode_source_lines",
)
