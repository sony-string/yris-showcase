"""회차 단위 탐색 — 회차 원문 · 그 회차의 델타 변화(인용 원문 줄 포함) · 자막 사실 · 결과 렌더
(PoC `episodes.py`).

기준 회차 검사는 부르는 쪽(도구 · `character_graph.graph_query`)이 한다 — 여기 함수는 받은 회차를
그대로 읽는다.
회차 요약(episode-summary)은 주지 않는다 — 손실 · 오염이라 회차 내용은 원문으로 준다(구조 문서 §6 결정 1).
"""

from __future__ import annotations

import re
from typing import Any

from app.guide_chat.agent.corpus import ACTIVE_DELTA, Work

INDEX_PREFIX = re.compile(r"^\[ep\d+\] ")  # 색인 `text` 앞의 회차 표지(임베딩 입력의 일부)


def subtitle_facts(work: Work, n: int) -> list[dict[str, str]]:
    """그 회차의 자막 사실(event · death). 색인에 있으면 한글화된 색인 글을, 없으면 원본 글을 쓴다."""
    facts = work.q(
        "select fact_id, fact_type, content from subtitle_fact"
        " where anime_id=%s and episode_ordinal=%s and is_active and fact_type in ('event','death')"
        " order by line_anchors[1]",
        (work.anime_id, n),
    )
    index = dict(
        work.q_index(
            "select fact_id, text from subtitle_embedding where anime_id=%s and episode=%s",
            (work.anime_id, n),
        )
    )
    return [
        {"type": fact_type, "text": INDEX_PREFIX.sub("", index[fact_id]) if fact_id in index else content}
        for fact_id, fact_type, content in facts
    ]


def episode(work: Work, n: int) -> dict[str, Any]:
    ax = work.q(
        """
        select a.season, a.in_season_no, a.classification, a.air_date, m.episode_title_ko, m.episode_title_en
        from episode_axis a left join anime_meta_episode m using (anime_id, episode_ordinal)
        where a.anime_id=%s and a.episode_ordinal=%s
        """,
        (work.anime_id, n),
    )
    if not ax:
        return {"error": f"no episode {n}"}
    season, no, cls, air, tko, ten = ax[0]
    lines = work.source_lines(n)
    return {
        "episode": n,
        "season": season,
        "no": no,
        "classification": cls,
        "air_date": str(air) if air else None,
        "title_ko": tko,
        "title_en": ten,
        "lines": [{"line": i + 1, "text": t} for i, t in enumerate(lines)],
        "subtitle": subtitle_facts(work, n),
    }


def _compact(block: str, p: dict[str, Any]) -> list[str]:
    """델타 payload를 블록 모양대로 한두 줄로 줄인다."""

    def items(key: str, t: str = "title", d: str = "description") -> list[str]:
        return [f"{x.get(t)}: {x.get(d)}" for x in p.get(key) or []]

    if block == "character-graph":
        out = []
        for c in p.get("characters") or []:
            relations = "; ".join(
                f"→{r.get('characterEntityId', '').split(':')[-1]}"
                f" [{r.get('lineTag')}: {', '.join(r.get('typeTag') or [])}] {r.get('description') or ''}"
                for r in c.get("relations") or []
            )
            out.append(
                f"{c.get('alias')} [{', '.join(c.get('groupTag') or [])}] {c.get('description') or ''}"
                + (f" | relations: {relations}" if relations else "")
            )
        return out
    if block == "clue-board":
        return items("clue")
    if block == "timeline":
        return items("timeline")
    if block == "world-memo":
        return items("worldMemo")
    if block == "ability-table":
        return [
            f"{r.get('ability')} ({r.get('userEntityId', '').split(':')[-1]}): {r.get('description')}"
            for r in p.get("rows") or []
        ]
    if block == "battle-record":
        out = [p["note"]] if p.get("note") else []
        out += [
            f"{b.get('title') or b.get('name')}:"
            f" cause={b.get('cause')} place={b.get('place')} result={b.get('result')}"
            for b in p.get("battle") or []
        ]
        return out
    if block == "deduction-board":
        cols = p.get("columns") or {}
        return [f"scope={p.get('scope')}"] + [
            f"{k}: " + " / ".join(f"{x.get('title')}: {x.get('detail')}" for x in cols.get(k) or [])
            for k in ("fact", "evidence", "inference")
            if cols.get(k)
        ]
    return [str(p)[:300]]


def episode_changes(work: Work, n: int, block: str | None = None) -> list[dict[str, Any]]:
    rows = work.q(
        f"""
        select v.block, f.kind, f.fold_key, f.payload, f.citations
        from {ACTIVE_DELTA}
        where v.anime_id=%s and v.episode_ordinal=%s and (%s::text is null or v.block=%s::text)
          and v.block <> 'episode-summary'
        order by v.block, f.delta_fact_id
        """,
        (work.anime_id, n, block, block),
    )
    lines = work.source_lines(n)
    out = []
    for blk, kind, fold, payload, cites in rows:
        ln = sorted({c.get("line") for c in cites or [] if isinstance(c, dict) and c.get("line")})
        item: dict[str, Any] = {
            "block": blk,
            "kind": kind,
            "key": fold.split(":", 2)[-1],
            "digest": _compact(blk, payload),
            "cites": ln,
        }
        if ln:
            item["source"] = [{"line": i, "text": lines[i - 1]} for i in ln if 0 < i <= len(lines)]
        out.append(item)
    return out


def focus_episodes(context: list[dict[str, Any]], min_hits: int = 2, max_eps: int = 2) -> list[int]:
    """근거가 `min_hits`건 이상 몰린 회차를 `max_eps`개까지, 근거가 많은 순(같으면 앞선 순위 순)으로."""
    hits: dict[int, int] = {}
    first: dict[int, int] = {}
    for i, c in enumerate(context):
        ep = c.get("episode")
        hits[ep] = hits.get(ep, 0) + 1
        first.setdefault(ep, i)
    eps = [ep for ep, h in hits.items() if h >= min_hits]
    return sorted(eps, key=lambda ep: (-hits[ep], first[ep]))[:max_eps]


def episode_subtitle(work: Work, n: int) -> dict[str, Any]:
    """그 회차의 자막 사실만 — `episode`에서 벡터 검색이 놓치기 쉬운 부분."""
    return {"episode": n, "subtitle": subtitle_facts(work, n)}


def episode_source(
    work: Work, n: int, lines: list[int] | None = None, query: str | None = None, limit: int = 80
) -> dict[str, Any]:
    src = work.source_lines(n)
    if not src:
        return {"error": f"no source text for episode {n}"}
    idx: list[int] = list(range(1, len(src) + 1))
    if lines:
        want: set[int] = set()
        for i in lines:
            want.update({i - 1, i, i + 1})
        idx = [i for i in idx if i in want]
    elif query:
        words = [w for w in query.lower().split() if len(w) > 1]
        hits = [(sum(w in src[i - 1].lower() for w in words), i) for i in idx]
        best = max((h for h, _ in hits), default=0)
        # 가장 많은 단어가 맞은 줄과 그보다 하나 적게 맞은 줄. 단어마다 부분 문자열로 본다.
        idx = [i for h, i in hits if h and h >= max(1, best - 1)]
    return {
        "episode": n,
        "total_lines": len(src),
        "lines": [{"line": i, "text": src[i - 1]} for i in idx[:limit]],
    }


def render(item: dict[str, Any]) -> str:
    op, args, res = item["op"], item["args"], item["result"]
    a = ", ".join(f"{k}={v}" for k, v in args.items())
    if isinstance(res, dict) and "error" in res:
        return f"{op}({a}) -> {res['error']}"
    out = []
    if op == "episode" and args.get("focus"):
        if not res.get("subtitle"):
            return f"episode(n={res['episode']}, focus) -> no subtitle-derived facts for this episode"
        out.append(
            f"episode(n={res['episode']}, focus: evidence clusters on this episode) -> "
            f"{len(res['subtitle'])} subtitle-derived facts (Korean, from dialogue):"
        )
        out += [f"  · [{s['type']}] {s['text']}" for s in res["subtitle"]]
    elif op == "episode":
        out.append(
            f"episode({a}) -> ep{res['episode']} = S{res['season']} E{res['no']} ({res['classification']})"
            f" | {res['title_ko'] or ''} / {res['title_en'] or ''}"
            + (f" | aired {res['air_date']}" if res["air_date"] else "")
            + f" | raw plot text, {len(res['lines'])} lines:"
        )
        out += [f"  L{s['line']}: {s['text']}" for s in res["lines"]]
        if res.get("subtitle"):
            out.append(
                f"  subtitle-derived facts for ep{res['episode']}"
                f" (Korean, from dialogue; {len(res['subtitle'])}):"
            )
            out += [f"  · [{s['type']}] {s['text']}" for s in res["subtitle"]]
    elif op == "episode_changes":
        out.append(
            f"episode_changes({a}) -> {len(res)} delta(s) recorded in this episode"
            " (what was new/strengthened/dissipated), each with cited source lines:"
        )
        for it in res:
            cites = f" (source lines {', '.join(map(str, it['cites']))})" if it["cites"] else ""
            out.append(f"- [{it['block']} · {it['kind']}] {it['key']}{cites}")
            out += [f"    {d[:300]}" for d in it["digest"]]
            out += [f"    ▸ L{s['line']}: {s['text']}" for s in it.get("source", [])]
    elif op == "episode_source":
        out.append(
            f"episode_source({a}) -> ep{res['episode']} raw plot text,"
            f" {len(res['lines'])}/{res['total_lines']} lines:"
        )
        out += [f"  L{s['line']}: {s['text']}" for s in res["lines"]]
    return "\n".join(out)
