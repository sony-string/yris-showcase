"""검색과 순위 — `search_facts` 도구의 안쪽(PoC `search.py`, 구조 문서 §2 「검색 내부」). LLM 호출이 없다.

벡터 검색 둘(델타 청크 = 영어 공간 · 자막 사실 = 한국어 공간) → 소스 정규화 RRF → 인용 원문 줄(enrich) →
fold 사슬(thread). 질의 임베딩은 부르는 쪽이 만들어 벡터 리터럴(`[0.1, …]`)로 넘긴다. 벡터 인덱스가 없어
`(anime_id, 회차)` 위 순차 스캔이다(LD-12).
"""

from __future__ import annotations

import re
from typing import Any

from app.guide_chat.agent.corpus import ACTIVE_DELTA, Work

# 델타 청크의 `source_id` = `작품:회차:블록:fold_key:해시`
SOURCE_ID = re.compile(r"^\d+:(\d+):([^:]+):(.*):[0-9a-f]{64}$")
# 요약: 주지 않기로 한 것(결정 1). 캐릭터 줄기: 캐릭터 그래프가 `Snapshot(N)`으로 이미 접는다.
THREAD_SKIP = {"episode-summary", "character-graph"}

Hit = dict[str, Any]


def retrieve_vector(work: Work, vec: str, query: str, boundary: int, k: int) -> list[Hit]:
    """`embedding` 코사인 top-k — `max_episode_touched ≤ N` · 델타만(요약 청크 제외)."""
    rows = work.q(
        """
        select chunk_key, source_id, source_kind, max_episode_touched, chunk_text,
               1 - (embedding <=> %s::vector)
        from embedding
        where anime_id = %s and max_episode_touched <= %s and embedding is not null
          and source_kind = 'delta' and source_id not like %s
        order by embedding <=> %s::vector
        limit %s
        """,
        (vec, work.anime_id, boundary, "%:episode-summary:%", vec, k),
    )
    return [
        {
            "chunk_key": ck,
            "source_id": sid,
            "kind": kind,
            "episode": ep,
            "text": text,
            "score": round(sim, 3),
            "via": query,
        }
        for ck, sid, kind, ep, text, sim in rows
    ]


def retrieve_subtitle(work: Work, vec: str, query: str, boundary: int, k: int) -> list[Hit]:
    """`yris_chatbot.subtitle_embedding` 코사인 top-k — `episode ≤ N`(LD-20)."""
    rows = work.q_index(
        """
        select fact_id::text, episode, fact_type, text, line_anchors, 1 - (embedding <=> %s::vector)
        from subtitle_embedding
        where anime_id = %s and episode <= %s
        order by embedding <=> %s::vector
        limit %s
        """,
        (vec, work.anime_id, boundary, vec, k),
    )
    return [
        {
            "chunk_key": f"subtitle:{fid}",
            "source_id": f"subtitle:{ep}:{ft}:{fid}",
            "kind": "subtitle",
            "episode": ep,
            "text": text,
            "score": round(sim, 3),
            "via": query,
            "anchors": list(anchors or []),
        }
        for fid, ep, ft, text, anchors, sim in rows
    ]


def rank(candidates: list[Hit], k: int, min_subtitle: int, rrf_k: int = 60) -> list[Hit]:
    """소스 정규화 RRF로 목록들을 합친다.

    델타(영어 · 질의 목록 ≤ 3)와 자막(한국어 · 목록 1)의 유사도는 척도가 달라 점수가 아니라 순위를 융합한다.
    소스마다 가중치 1을 목록 수로 나눠 목록 수가 순서를 정하지 않게 한다. `chunk_key`로 중복을 걷고
    어느 질의가 잡았는지 남긴다. 자막 하한이 가장 좋은 자막 사실을 top-k 안에 둔다.
    """
    lists: dict[tuple[str, str], list[Hit]] = {}
    for c in candidates:
        lists.setdefault((c["kind"], c["via"]), []).append(c)
    per_source: dict[str, int] = {}
    for kind, _ in lists:
        per_source[kind] = per_source.get(kind, 0) + 1
    best: dict[str, Hit] = {}
    for (kind, via), lst in lists.items():
        w = 1.0 / per_source[kind]
        for r, c in enumerate(sorted(lst, key=lambda x: -x["score"])):
            cur = best.setdefault(c["chunk_key"], {**c, "via": [], "rrf": 0.0, "score": c["score"]})
            cur["via"].append(via)
            cur["rrf"] += w / (rrf_k + r + 1)
            cur["score"] = max(cur["score"], c["score"])
    ordered = sorted(best.values(), key=lambda c: -c["rrf"])
    top = ordered[:k]
    for c in [c for c in ordered if c["kind"] == "subtitle"][:min_subtitle]:
        if c not in top:  # 하한: 자막이 아닌 것 중 가장 약한 항목을 다음 자막 사실로 바꾼다
            weakest = max((i for i, x in enumerate(top) if x["kind"] != "subtitle"), default=None)
            if weakest is not None:
                top[weakest] = c
    return sorted(top, key=lambda c: -c["rrf"])


def _delta_keys(chunks: list[Hit], skip: set[str]) -> dict[str, tuple[int, str, str]]:
    keys = {}
    for c in chunks:
        m = SOURCE_ID.match(c["source_id"])
        if c["kind"] == "delta" and m and m.group(2) not in skip:
            keys[c["chunk_key"]] = (int(m.group(1)), m.group(2), m.group(3))
    return keys


def enrich(work: Work, chunks: list[Hit], max_source_lines: int) -> list[Hit]:
    """델타 청크마다 그것이 인용한 원문 줄을 붙인다(`source_id` → `delta_fact.citations` → `source_chunk`).

    파이프라인이 떨군 구절(출처 등)을 LLM 없이 복구한다. 원문 입력은 LD-19가 허용한다(출력은 인용 수준).
    """
    keys = _delta_keys(chunks, {"episode-summary"})
    if not keys:
        return chunks
    rows = work.q(
        f"""
        select v.episode_ordinal, v.block, f.fold_key, f.citations
        from {ACTIVE_DELTA}
        where v.anime_id = %s and (v.episode_ordinal, v.block, f.fold_key)
              in (select * from unnest(%s::int[], %s::text[], %s::text[]))
        """,
        (
            work.anime_id,
            [k[0] for k in keys.values()],
            [k[1] for k in keys.values()],
            [k[2] for k in keys.values()],
        ),
    )
    cites = {
        (ep, blk, fold): sorted({c.get("line") for c in cs or [] if isinstance(c, dict) and c.get("line")})
        for ep, blk, fold, cs in rows
    }
    for c in chunks:
        k = keys.get(c["chunk_key"])
        if not k:
            continue
        lines = work.source_lines(k[0])
        c["source"] = [
            {"line": i, "text": lines[i - 1]}
            for i in cites.get(k, [])[:max_source_lines]
            if 0 < i <= len(lines)
        ]
    return chunks


def thread(work: Work, chunks: list[Hit], boundary: int) -> list[Hit]:
    """검색된 델타와 같은 줄기(같은 fold_key)의 다른 기록을 N 이하 전부 회차순으로 붙인다.

    델타는 증분(new → strengthen* → dissipate?)이라 줄기의 첫 기록(「범인 미상」)만 잡히면 어떻게
    끝났는지 알 수 없다 — N까지의 줄기 전체가 현재 상태다. 포인터는 없다: 줄기 = fold_key + 회차순.
    앵커 자신은 반복하지 않는다.
    """
    anchors: dict[tuple[str, str], Hit] = {}  # (block, fold_key) → 그 줄기를 처음 잡은 항목
    for c in chunks:
        m = SOURCE_ID.match(c["source_id"])
        if c["kind"] == "delta" and m and m.group(2) not in THREAD_SKIP:
            anchors.setdefault((m.group(2), m.group(3)), c)
    if not anchors:
        return chunks
    blocks, folds = [k[0] for k in anchors], [k[1] for k in anchors]
    kinds = {
        (blk, fold, ep): kind
        for ep, blk, fold, kind in work.q(
            f"""
            select v.episode_ordinal, v.block, f.fold_key, f.kind
            from {ACTIVE_DELTA}
            where v.anime_id = %s and v.episode_ordinal <= %s
              and (v.block, f.fold_key) in (select * from unnest(%s::text[], %s::text[]))
            """,
            (work.anime_id, boundary, blocks, folds),
        )
    }
    rows = work.q(
        """
        select chunk_key, source_id, max_episode_touched, chunk_text
        from embedding
        where anime_id = %s and source_kind = 'delta' and max_episode_touched <= %s
          and (split_part(source_id, ':', 3),
               substring(source_id from '^\\d+:\\d+:[^:]+:(.*):[0-9a-f]{64}$'))
              in (select * from unnest(%s::text[], %s::text[]))
        order by max_episode_touched
        """,
        (work.anime_id, boundary, blocks, folds),
    )
    by_key: dict[tuple[str, str], list[dict[str, Any]]] = {}
    for ck, sid, ep, text in rows:
        m = SOURCE_ID.match(sid)
        if not m:
            continue
        key = (m.group(2), m.group(3))
        by_key.setdefault(key, []).append(
            {"chunk_key": ck, "episode": ep, "kind": kinds.get((*key, ep), ""), "text": text}
        )
    for key, anchor in anchors.items():
        others = [t for t in by_key.get(key, []) if t["chunk_key"] != anchor["chunk_key"]]
        if others:
            anchor["thread"] = others
    return chunks
