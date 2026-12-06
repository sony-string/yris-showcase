"""N 이하 전 데이터의 부분 문자열 검색 — 질의 문법 없이 인자 구조로 AND · OR · NOT을 받는다(PoC `grep.py`,
구조 문서 §6 결정 10).

  all_of  = 모든 용어가 나와야 한다(AND)
  any_of  = 하나 이상 나와야 한다(OR) — 빈 목록 = 조건 없음
  none_of = 하나도 나오면 안 된다(NOT)
대소문자를 가리지 않는 부분 문자열 일치다(한국어는 조사가 붙어 단어 일치가 안 된다). 용어는 파이썬 `in`의
피연산자로만 쓴다 — 파서 · 정규식 · 동적 SQL이 없다.

코퍼스(전부 SQL · 스냅샷에서 N으로 거른다 — 모델이 거르지 않는다):
  delta     위키 파생 사실 청크(영어)       embedding.chunk_text, max_episode_touched ≤ N
  source    회차 원문 줄(영어)              source_chunk, episode ≤ N
  subtitle  자막 사실(한국어 · 챗봇 색인)   yris_chatbot.subtitle_embedding.text, episode ≤ N
  glossary  영어 = 한국어 표면              glossary_entry, reveal_start ≤ N
  graph     캐릭터 그래프 이벤트            character_graph.Snapshot(N).events
"""

from __future__ import annotations

from typing import Any

from app.guide_chat.agent import character_graph
from app.guide_chat.agent.corpus import Work

SOURCES = ("delta", "source", "subtitle", "glossary", "graph")
MAX_TERMS = 8  # 목록 하나의 용어 수
MAX_TERM_LEN = 60
MAX_HITS = 40
SNIPPET = 240  # 긴 항목은 첫 일치 주변만


def corpus(work: Work, n: int) -> tuple[tuple[str, int, str, str], ...]:
    """N 기준으로 보이는 모든 것 — `(종류, 회차, 표지, 글)`. 작품 캐시에 N마다 둔다."""
    return work.memo(("grep", n), lambda: _corpus(work, n))


def _corpus(work: Work, n: int) -> tuple[tuple[str, int, str, str], ...]:
    anime_id = work.anime_id
    items: list[tuple[str, int, str, str]] = []
    for ck, ep, text in work.q(
        """select chunk_key, max_episode_touched, chunk_text from embedding
           where anime_id = %s and max_episode_touched <= %s and source_kind = 'delta'
             and source_id not like %s
           order by max_episode_touched, chunk_key""",
        (anime_id, n, "%:episode-summary:%"),
    ):
        items.append(("delta", ep, ck, text))
    for (ep,) in work.q(
        "select episode_ordinal from source_chunk where anime_id = %s and episode_ordinal <= %s order by 1",
        (anime_id, n),
    ):
        items += [("source", ep, f"L{i}", line) for i, line in enumerate(work.source_lines(ep), 1)]
    for ep, fact_type, text in work.q_index(
        "select episode, fact_type, text from subtitle_embedding"
        " where anime_id = %s and episode <= %s order by episode, fact_id",
        (anime_id, n),
    ):
        items.append(("subtitle", ep, fact_type, text))
    items += [("glossary", g["reveal"] or 0, "term", f"{g['en']} = {g['ko']}") for g in work.glossary(n)]
    snap = character_graph.snapshot(work, n)
    for e in snap.events:
        label = f"{snap.alias_of(e.node)} · {e.kind}"
        items.append(("graph", e.ep, label, character_graph.event_summary(snap, e)))
    return tuple(items)


def _terms(xs: list[str] | None, name: str) -> list[str]:
    terms = [str(t).strip() for t in (xs or []) if str(t).strip()]
    if len(terms) > MAX_TERMS:
        raise ValueError(f"{name}: at most {MAX_TERMS} terms")
    if any(len(t) > MAX_TERM_LEN for t in terms):
        raise ValueError(f"{name}: a term is longer than {MAX_TERM_LEN} chars")
    return [t.lower() for t in terms]


def expand(work: Work, terms: list[str], n: int) -> list[list[str]]:
    """용어마다 OR 묶음 — 그 용어와 용어집 짝(영어 ↔ 한국어, N 기준).

    코퍼스가 두 언어라 한쪽 언어로 준 이름은 나머지 절반을 말없이 놓친다. 표면이 정확히 같을 때만 편다.
    """
    pairs = [(g["en"].lower(), g["ko"].lower()) for g in work.glossary(n) if g["en"] and g["ko"]]
    out = []
    for t in terms:
        alts = {t}
        for en, ko in pairs:
            if t == en:
                alts.add(ko)
            elif t == ko:
                alts.add(en)
        out.append(sorted(alts))
    return out


def match(text: str, all_of: list[list[str]], any_of: list[str], none_of: list[str]) -> bool:
    """순수 술어. `all_of`는 OR 묶음의 목록(묶음마다 하나는 맞아야 한다), 나머지는 소문자 용어 목록."""
    t = text.lower()
    return (
        all(any(a in t for a in group) for group in all_of)
        and (not any_of or any(a in t for a in any_of))
        and not any(x in t for x in none_of)
    )


def grep(
    work: Work,
    n: int,
    all_of: list[str] | None = None,
    any_of: list[str] | None = None,
    none_of: list[str] | None = None,
    *,
    sources: list[str] | None = None,
    limit: int = MAX_HITS,
) -> dict[str, Any]:
    all_terms, any_terms, none_terms = (
        _terms(all_of, "all_of"),
        _terms(any_of, "any_of"),
        _terms(none_of, "none_of"),
    )
    if not all_terms and not any_terms:
        raise ValueError("give at least one term in all_of or any_of")
    all_groups = expand(work, all_terms, n)
    any_flat = [a for g in expand(work, any_terms, n) for a in g]
    kinds = set(sources or SOURCES)
    bad = kinds - set(SOURCES)
    if bad:
        raise ValueError(f"unknown sources {sorted(bad)}; choose from {list(SOURCES)}")
    hits: list[dict[str, Any]] = []
    total = 0
    needles = [a for g in all_groups for a in g] + any_flat
    for kind, ep, label, text in corpus(work, n):
        if kind in kinds and match(text, all_groups, any_flat, none_terms):
            total += 1
            if len(hits) < limit:
                hits.append(
                    {
                        "kind": kind,
                        "episode": ep,
                        "label": label,
                        "text": _snippet(text, needles),
                        "full": text,
                    }
                )
    return {"total": total, "shown": len(hits), "hits": hits}


def grep_bilingual(
    work: Work,
    n: int,
    *,
    korean_all_of: list[str] | None = None,
    korean_any_of: list[str] | None = None,
    english_all_of: list[str] | None = None,
    english_any_of: list[str] | None = None,
    none_of: list[str] | None = None,
    sources: list[str] | None = None,
    limit: int = MAX_HITS // 2,
) -> dict[str, dict[str, Any]]:
    """언제나 grep 두 번 — 한국어 용어로 한 번, 영어 용어로 한 번. 양쪽 다 있어야 한다.

    코퍼스가 두 언어라 한쪽 언어만 주면 절반을 말없이 놓친다. 쪽마다 온전한 불리언 grep이다.
    """
    if not (korean_all_of or korean_any_of) or not (english_all_of or english_any_of):
        raise ValueError(
            "give terms in BOTH languages: korean_all_of/korean_any_of and english_all_of/english_any_of"
        )
    return {
        "ko": grep(work, n, korean_all_of, korean_any_of, none_of, sources=sources, limit=limit),
        "en": grep(work, n, english_all_of, english_any_of, none_of, sources=sources, limit=limit),
    }


def render_bilingual(
    res: dict[str, dict[str, Any]],
    n: int,
    *,
    korean_all_of: list[str] | None,
    korean_any_of: list[str] | None,
    english_all_of: list[str] | None,
    english_any_of: list[str] | None,
    none_of: list[str] | None,
) -> str:
    return "\n\n".join(
        [
            render(res["ko"], n, korean_all_of, korean_any_of, none_of),
            render(res["en"], n, english_all_of, english_any_of, none_of),
        ]
    )


def _snippet(text: str, terms: list[str]) -> str:
    if len(text) <= SNIPPET:
        return text
    low = text.lower()
    pos = min((p for p in (low.find(t) for t in terms) if p >= 0), default=0)
    start = max(0, pos - SNIPPET // 3)
    s = text[start : start + SNIPPET]
    return ("…" if start else "") + s + ("…" if start + SNIPPET < len(text) else "")


def render(
    res: dict[str, Any], n: int, all_of: list[str] | None, any_of: list[str] | None, none_of: list[str] | None
) -> str:
    expr = " AND ".join(f'"{t}"' for t in all_of or [])
    if any_of:
        expr += (" AND " if expr else "") + "(" + " OR ".join(f'"{t}"' for t in any_of) + ")"
    for t in none_of or []:
        expr += f' AND NOT "{t}"'
    head = f"grep {expr} as of episode {n} -> {res['total']} hit(s)" + (
        f", showing {res['shown']}" if res["total"] > res["shown"] else ""
    )
    if not res["hits"]:
        return f"{head}. Try fewer or shorter terms (substring match, case-insensitive), or other sources."
    return "\n".join(
        [f"{head}:"] + [f"- [{h['kind']} ep{h['episode']} {h['label']}] {h['text']}" for h in res["hits"]]
    )
