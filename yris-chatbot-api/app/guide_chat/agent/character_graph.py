"""이벤트 소싱 캐릭터 그래프 — 델타 사실에서 이벤트를 뽑아 `Snapshot(N)`으로 접는다. 결정론이고 LLM이 없다
(PoC `graph_store.py`, 구조 문서 §3).

이벤트(불변 · 회차순)는 세 블록(character-graph · ability-table · battle-record)의 **활성 버전**에서 나온다.
`Snapshot(N)`은 `ep ≤ N` 이벤트만 접고, 이름 표면도 공개 회차 ≤ N인 것만 색인한다 — N까지 나오지 않은 이름은
해소 자체가 안 된다. 질의 4종(`members` · `character` · `edges_of` · `events_of`)과 배치(`graph_query`)가
스냅샷 위에서 돈다.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import Any

from app.guide_chat.agent import episodes
from app.guide_chat.agent.corpus import ACTIVE_DELTA, Work

# 작품별 소속 정규화 표: 정본 이름 → (별칭, 상위 소속). 표가 없는 작품은 소속 태그를 그대로 쓴다 —
# 상위 · 하위 묶음도, 전투 기록의 진영 증거도 없다.
GROUPS: dict[int, dict[str, tuple[set[str], str | None]]] = {
    3: {  # 진격의 거인
        "Military": (set(), None),
        "Scout Regiment": ({"Survey Corps", "Scouts", "Scout Regiment soldiers"}, "Military"),
        "Special Operations Squad": ({"Levi Squad", "Levi's squad"}, "Scout Regiment"),
        "Garrison": ({"Garrison Regiment"}, "Military"),
        "Military Police": ({"Military Police Regiment"}, "Military"),
        "104th Cadet Corps": (
            {"104th Training Corps", "Cadet", "Cadets", "104th Graduates"},
            "Military",
        ),
    },
}


class Groups:
    """작품 하나의 소속 정규화."""

    def __init__(self, anime_id: int) -> None:
        self.table = GROUPS.get(anime_id, {})
        self._alias = {a.lower(): c for c, (al, _) in self.table.items() for a in al | {c}}

    def canon(self, tag: str | None) -> str:
        return self._alias.get((tag or "").strip().lower(), (tag or "").strip())

    def descendants(self, group: str) -> set[str]:
        out = {self.canon(group)}
        changed = True
        while changed:
            changed = False
            for c, (_, parent) in self.table.items():
                if parent in out and c not in out:
                    out.add(c)
                    changed = True
        return out

    def find(self, text: str | None) -> str | None:
        """글에 이름이 나온 정본 소속 하나. 없거나 둘 이상(혼합 진영)이면 None."""
        t = (text or "").lower()
        found = {c for a, c in self._alias.items() if a in t}
        # 'Scout Regiment'는 'Military'를 함의한다 — 더 구체적인 쪽만 남긴다
        found -= {p for c in found for p in [self.table[c][1]] if p}
        return next(iter(found)) if len(found) == 1 else None


# ── 이벤트 ───────────────────────────────────────────────────────


@dataclass(frozen=True)
class Event:
    ep: int
    seq: int
    kind: str  # alias | tag | desc | edge | gone | ability | evidence
    node: str
    payload: dict
    source: str


def _norm(s: str | None) -> str:
    return (s or "").strip().lower()


Names = dict[str, dict[str, int]]  # 노드 → {표면(소문자): 공개 회차} — 표면마다 알려지는 회차로 거른다
KoNames = dict[str, tuple[str, int]]  # 노드 → (한국어 표기, 공개 회차)


def load_events(work: Work) -> tuple[tuple[Event, ...], Names, KoNames]:
    """그 작품의 이벤트 전부((ep, seq)순) · 이름 표면 색인 · 한국어 표기. 작품 캐시에 둔다."""
    return work.memo("graph-events", lambda: _load_events(work))


def _add_name(names: Names, eid: str, surface: str | None, ep: int) -> None:
    d = names.setdefault(eid, {})
    n = _norm(surface)
    if n:
        d[n] = min(ep, d.get(n, ep))


def _by_surface(names: Names) -> dict[str, set[str]]:
    out: dict[str, set[str]] = {}
    for eid, ns in names.items():
        for n in ns:
            out.setdefault(n, set()).add(eid)
    return out


def _name_index(work: Work) -> tuple[Names, KoNames, dict[str, str]]:
    """`entity_name` · 용어집 · 자막 name_reveal에서 온 이름 표면. 델타의 별칭은 `_delta_events`가 더한다."""
    anime_id = work.anime_id
    names: Names = {}
    ko: KoNames = {}
    pairs: dict[str, str] = {}  # 용어집의 영어 표면 → 한국어 표기
    for eid, name, ep in work.q(
        "select entity_id, display_name, reveal_episode from entity_name where entity_id like %s",
        (f"{anime_id}:character:%",),
    ):
        _add_name(names, eid, name, ep)
    unlisted = work.unlisted_reveal()  # 노출 정책 행이 없는 인물 행 — 정책표의 같은 이름에서 찾은 회차
    for eid, en, k, rv in work.q(
        """
        select g.entity_id, g.surface_en, g.display_ko, p.reveal_start
        from glossary_entry g
        left join name_exposure_policy p on p.anime_id = g.anime_id and p.name_key = g.entity_id
        where g.anime_id = %s and g.withdrawn_at is null
        """,
        (anime_id,),
    ):
        ep = rv if rv is not None else unlisted.get(eid) or 0
        _add_name(names, eid, en, ep)
        if k:
            _add_name(names, eid, k, ep)
            pairs[_norm(en)] = k
            if eid not in ko or ep < ko[eid][1]:
                ko[eid] = (k, ep)

    # 자막 name_reveal 사실에서 한국어 구어명을 붙인다 — 엘런 예거의 「에렌」.
    # 일본어 표면 → 출연진 원어 이름 → 노드 순으로 잇는다.
    cast = work.q(
        "select name_native, name_full, alt_names from character_cast"
        " where anime_id=%s and name_native is not null",
        (anime_id,),
    )
    by_en = _by_surface(names)
    for surface, content, _ in work.q(
        "select name_surface, content, min(episode_ordinal) from subtitle_fact"
        " where anime_id=%s and fact_type='name_reveal' and name_lang='ja' group by 1, 2",
        (anime_id,),
    ):
        m = re.match(r"^(.+?)(?:의|이라는|라는) 이름이 (?:불린다|언급된다)", content or "")
        if not m:
            continue
        ko_name = m.group(1).strip()
        if len(ko_name) > 12 or re.search(r"[와과및,]\s", ko_name + " "):  # 나열 · 서술형은 건너뛴다
            continue
        parts = [p for p in re.split(r"[・･\s]", surface) if p]
        for native, full, alts in cast:
            nparts = [p for p in re.split(r"[・･\s]", native or "") if p]
            if not (parts and all(p in nparts for p in parts)):
                continue
            ids: set[str] = set()
            for cand in [full, *(alts or [])]:
                ids |= by_en.get(_norm(cand), set())
            if not ids and full:  # 철자 흔들림(Ackerman/Ackermann): 이름 첫 단어가 같은 노드가 하나뿐일 때
                first = _norm(full).split()[0]
                ids = {eid for eid, ns in names.items() if any(first == x.split()[0] for x in ns if x)}
            if len(ids) == 1:
                eid = next(iter(ids))
                # 한국어 표기는 새 공개가 아니다 — 그 엔티티의 가장 이른 표면을 물려받는다
                _add_name(names, eid, ko_name, min(names[eid].values()))
    return names, ko, pairs


def pair_korean(names: Names, pairs: dict[str, str]) -> None:
    """한국어 표기의 공개 회차를 그 용어집 영어 짝이 (어느 엔티티에서든) 알려진 회차까지 당긴다.

    델타는 별칭을 영어로만 싣는다. 실 코퍼스에서 `christa-lenz`의 별칭 「Historia Reiss」는 32화인데
    그 한국어 표기는 다른 엔티티 `historia-reiss`(38화)에만 있어, 그대로 두면 캐릭터 도구가 준 이름을
    한국어로 옮긴 답이 게이트에 걸린다. 표면을 새로 붙이지는 않는다 — 이미 가진 엔티티의 회차만 고친다.
    """
    # ponytail: 표면 전체만 잇는다 — 성 없이 「Historia」만 알려진 기준(30~31화)의 「히스토리아」는
    # 여전히 걸린다. 단어 단위로 이으려면 영어 · 한국어 토큰을 자리로 맞춰야 한다
    known: dict[str, int] = {}
    for surfaces in names.values():
        for surface, ep in surfaces.items():
            if surface in pairs:
                known[surface] = min(ep, known.get(surface, ep))
    for surfaces in names.values():
        for en, ep in known.items():
            k = _norm(pairs[en])
            if k in surfaces:
                surfaces[k] = min(surfaces[k], ep)


def _delta_events(work: Work, names: Names) -> tuple[list[Event], list[tuple[int, int, dict]]]:
    """활성 버전의 델타 → 이벤트(전투 기록은 따로 돌려준다 — 이름 색인이 다 찬 뒤에 푼다)."""
    events: list[Event] = []
    battles = []
    rows = work.q(
        f"""
        select v.episode_ordinal, f.delta_fact_id, v.block, f.kind, f.payload
        from {ACTIVE_DELTA}
        where v.anime_id = %s and v.block in ('character-graph', 'ability-table', 'battle-record')
        order by v.episode_ordinal, f.delta_fact_id
        """,
        (work.anime_id,),
    )
    for ep, seq, block, kind, payload in rows:
        src = f"{block}@{seq}"
        if block == "character-graph":
            for c in payload.get("characters") or []:
                eid = c.get("entityId")
                if not eid:
                    continue
                if c.get("alias"):
                    _add_name(names, eid, c["alias"], ep)
                    events.append(Event(ep, seq, "alias", eid, {"name": c["alias"]}, src))
                if c.get("groupTag"):
                    events.append(Event(ep, seq, "tag", eid, {"tags": list(c["groupTag"])}, src))
                if c.get("description"):
                    events.append(Event(ep, seq, "desc", eid, {"text": c["description"]}, src))
                for r in c.get("relations") or []:
                    if r.get("characterEntityId"):
                        edge = {
                            "dst": r["characterEntityId"],
                            "line": r.get("lineTag"),
                            "types": list(r.get("typeTag") or []),
                            "text": r.get("description") or "",
                        }
                        events.append(Event(ep, seq, "edge", eid, edge, src))
                if kind == "dissipate":
                    events.append(Event(ep, seq, "gone", eid, {}, src))
        elif block == "ability-table":
            for r in payload.get("rows") or []:
                if r.get("userEntityId"):
                    ability = {"ability": r.get("ability"), "text": r.get("description") or ""}
                    events.append(Event(ep, seq, "ability", r["userEntityId"], ability, src))
        else:
            battles.append((ep, seq, payload))
    return events, battles


def _load_events(work: Work) -> tuple[tuple[Event, ...], Names, KoNames]:
    groups = Groups(work.anime_id)
    names, ko, pairs = _name_index(work)
    events, battles = _delta_events(work, names)
    pair_korean(names, pairs)
    by_name = _by_surface(names)
    for ep, seq, payload in battles:
        for b in payload.get("battle") or []:
            for side in b.get("sides") or []:
                group = groups.find(side.get("name"))
                if not group:
                    continue
                via = f"battle:{b.get('title') or b.get('name') or '?'}"
                members = [m for fo in side.get("forces") or [] for m in fo.get("members") or []]
                for member in members:
                    ids = by_name.get(_norm(member), set())
                    if len(ids) == 1:  # 모호한 이름은 추측하지 않고 건너뛴다
                        evidence = {"group": group, "via": via}
                        events.append(
                            Event(ep, seq, "evidence", next(iter(ids)), evidence, f"battle-record@{seq}")
                        )
    events.sort(key=lambda e: (e.ep, e.seq))
    return tuple(events), names, ko


# ── 스냅샷 ───────────────────────────────────────────────────────


@dataclass
class Node:
    id: str
    aliases: list = field(default_factory=list)  # (ep, name)
    names: frozenset = frozenset()
    ko: str | None = None
    tags: list = field(default_factory=list)  # (ep, [tags])
    evidence: list = field(default_factory=list)  # (ep, group, via)
    desc: list = field(default_factory=list)  # (ep, text)
    abilities: dict = field(default_factory=dict)  # ability -> (ep, text)
    first: int | None = None
    last: int | None = None
    gone: int | None = None

    @property
    def alias(self) -> str:
        return self.aliases[-1][1] if self.aliases else self.id.split(":")[-1]

    @property
    def tags_now(self) -> list[str]:
        return self.tags[-1][1] if self.tags else []

    @property
    def tags_ep(self) -> int | None:
        return self.tags[-1][0] if self.tags else None


@dataclass
class Edge:
    src: str
    dst: str
    history: list = field(default_factory=list)  # (ep, line, types, text)


def event_summary(snap: Snapshot, e: Event) -> str:
    """이벤트 하나의 한 줄 — grep 코퍼스와 `events_of`가 같이 쓴다(엣지의 「바뀜」은 `events_of`가 얹는다)."""
    p = e.payload
    if e.kind == "edge":
        return f"→ {snap.alias_of(p['dst'])} [{p['line']}: {', '.join(p['types'])}] {p['text']}"
    if e.kind == "tag":
        return "tags = " + ", ".join(p["tags"])
    if e.kind == "alias":
        return f"alias = {p['name']}"
    if e.kind == "desc":
        return p["text"]
    if e.kind == "gone":
        return "gone (dissipated)"
    if e.kind == "ability":
        return f"ability {p['ability']}: {p['text']}"
    return f"seen with {p['group']} ({p['via']})"


class Snapshot:
    def __init__(self, work: Work, n: int) -> None:
        events, names, ko = load_events(work)
        self.N = n
        self.groups = Groups(work.anime_id)
        self.nodes: dict[str, Node] = {}
        self.edges: dict[tuple, Edge] = {}
        self.adj: dict[str, set] = {}
        self.events = [e for e in events if e.ep <= n]
        for e in self.events:
            if e.node not in self.nodes:
                surf = names.get(e.node, {})
                k = ko.get(e.node)
                self.nodes[e.node] = Node(  # 공개 회차 ≤ N인 표면만
                    e.node,
                    names=frozenset(s for s, rev in surf.items() if rev <= n),
                    ko=k[0] if k and k[1] <= n else None,
                )
            node = self.nodes[e.node]
            if e.kind not in ("evidence", "ability"):
                node.first = node.first if node.first is not None else e.ep
                node.last = e.ep
            if e.kind == "alias" and (not node.aliases or node.aliases[-1][1] != e.payload["name"]):
                node.aliases.append((e.ep, e.payload["name"]))
            elif e.kind == "tag" and (not node.tags or node.tags[-1][1] != e.payload["tags"]):
                node.tags.append((e.ep, e.payload["tags"]))
            elif e.kind == "desc":
                node.desc.append((e.ep, e.payload["text"]))
            elif e.kind == "gone":
                node.gone = node.gone or e.ep
            elif e.kind == "ability":
                node.abilities[e.payload["ability"]] = (e.ep, e.payload["text"])
            elif e.kind == "evidence":
                node.evidence.append((e.ep, e.payload["group"], e.payload["via"]))
            elif e.kind == "edge":
                key = (e.node, e.payload["dst"])
                ed = self.edges.setdefault(key, Edge(*key))
                ed.history.append((e.ep, e.payload["line"], e.payload["types"], e.payload["text"]))
                self.adj.setdefault(e.node, set()).add(key)
                self.adj.setdefault(e.payload["dst"], set()).add(key)
        self.by_group: dict[str, set[str]] = {}
        self.by_group_evidence: dict[str, set[str]] = {}
        for nid, node in self.nodes.items():
            for t in node.tags_now:
                self.by_group.setdefault(self.groups.canon(t), set()).add(nid)
            for _, g, _ in node.evidence:
                self.by_group_evidence.setdefault(g, set()).add(nid)

    def group_names(self) -> list[str]:
        """이 스냅샷에 실재하는 소속 이름 — 지시문의 GROUPS."""
        known = [g for g in self.groups.table if self.by_group.get(g) or self.by_group_evidence.get(g)]
        return known + sorted(g for g in self.by_group if g not in self.groups.table)

    # 이름 해소: 정확 > 단어 > 부분일치. 모호하면 후보를 돌려주고 추측하지 않는다.
    def resolve(self, name: str) -> list[str]:
        t = _norm(name)
        if not t:
            return []
        if t in self.nodes:
            return [t]
        exact = [nid for nid, n in self.nodes.items() if t in n.names]
        if exact:
            return exact
        pattern = re.compile(rf"(^|\s){re.escape(t)}(\s|$)")
        word = sorted(nid for nid, n in self.nodes.items() if any(pattern.search(x) for x in n.names))
        if word:
            return word
        return sorted(nid for nid, n in self.nodes.items() if any(t in x for x in n.names))

    def alias_of(self, nid: str) -> str:
        n = self.nodes.get(nid)
        return n.alias if n else nid.rsplit(":", 1)[-1]

    def _one(self, name: str) -> tuple[str | None, dict | None]:
        ids = self.resolve(name)
        if len(ids) == 1:
            return ids[0], None
        if not ids:
            return None, {"error": f"no character matches '{name}'"}
        return None, {"ambiguous": [{"id": i, "alias": self.alias_of(i)} for i in ids]}

    # ── 질의 ────────────────────────────────────────────────────

    def _row(self, n: Node, basis: str) -> dict[str, Any]:
        return {
            "id": n.id,
            "alias": n.alias,
            "ko": n.ko,
            "tags": n.tags_now,
            "basis": basis,
            "last": n.last,
            "stale": (self.N - n.last) if n.last is not None else None,
            "gone": n.gone,
            "note": n.desc[-1][1] if n.desc else None,
        }

    def members(self, group: str, include_evidence: bool = True, include_gone: bool = False) -> list[dict]:
        gs = self.groups.descendants(group)
        tag_ids = set().union(*(self.by_group.get(g, set()) for g in gs))
        if not tag_ids and self.groups.canon(group) not in self.groups.table:  # 모르는 소속: 태그 부분일치
            tag_ids = {
                nid for nid, n in self.nodes.items() if any(_norm(group) in _norm(t) for t in n.tags_now)
            }
        rows = [self._row(self.nodes[nid], f"tag@ep{self.nodes[nid].tags_ep}") for nid in tag_ids]
        for nid, n in self.nodes.items():  # 예전에 태그됐다가 바뀐 인물 — 보여 주되 superseded로 표시
            if nid in tag_ids:
                continue
            hist = [(ep, tags) for ep, tags in n.tags[:-1] if any(self.groups.canon(t) in gs for t in tags)]
            if hist:
                tag_ids.add(nid)
                basis = f"tag@ep{hist[-1][0]} (superseded ep{n.tags_ep}: {', '.join(n.tags_now)})"
                rows.append(self._row(n, basis))
        if include_evidence:
            ev_ids = set().union(*(self.by_group_evidence.get(g, set()) for g in gs)) - tag_ids
            for nid in ev_ids:
                n = self.nodes[nid]
                evs = [e for e in n.evidence if e[1] in gs]
                rows.append(self._row(n, f"evidence@ep{','.join(str(e[0]) for e in evs)} ({evs[-1][2]})"))
        if not include_gone:
            rows = [r for r in rows if not r["gone"]]
        return sorted(
            rows,
            key=lambda r: (
                r["basis"].startswith("evidence"),
                "superseded" in r["basis"],
                self.nodes[r["id"]].first or 0,
                r["id"],
            ),
        )

    def character(self, name: str) -> dict[str, Any]:
        nid, err = self._one(name)
        if err:
            return err
        n = self.nodes[nid]
        referenced = (h[0] for k in self.adj.get(nid, ()) if k[1] == nid for h in self.edges[k].history)
        return {
            **self._row(n, f"tag@ep{n.tags_ep}" if n.tags else "no tag"),
            "first": n.first,
            "aliases": n.aliases,
            "tag_history": n.tags,
            "evidence": [{"ep": ep, "group": g, "via": v} for ep, g, v in n.evidence],
            "desc": n.desc[-1][1] if n.desc else None,
            "desc_ep": n.desc[-1][0] if n.desc else None,
            "abilities": [{"ability": a, "ep": ep, "text": t} for a, (ep, t) in n.abilities.items()],
            "referenced_until": max(referenced, default=None),
        }

    def edges_of(self, name: str, direction: str = "both", with_: str | None = None) -> list[dict] | dict:
        nid, err = self._one(name)
        if err:
            return err
        other, err2 = self._one(with_) if with_ else (None, None)
        if err2:
            return err2
        out = []
        for key in sorted(self.adj.get(nid, ()), key=lambda k: self.edges[k].history[0][0]):
            src, dst = key
            if (direction == "out" and src != nid) or (direction == "in" and dst != nid):
                continue
            if other and other not in key:
                continue
            h = self.edges[key].history
            ep, line, types, text = h[-1]
            out.append(
                {
                    "src": self.alias_of(src),
                    "dst": self.alias_of(dst),
                    "line": line,
                    "types": types,
                    "text": text,
                    "since": h[0][0],
                    "updated": ep,
                    "changes": len(h),
                }
            )
        return out

    def events_of(
        self, name: str, kinds: list[str] | None = None, since: int | None = None
    ) -> list[dict] | dict:
        nid, err = self._one(name)
        if err:
            return err
        wanted = set(kinds or ["alias", "tag", "desc", "edge", "gone", "ability", "evidence"])
        out: list[dict] = []
        prev_edge: dict[str, tuple] = {}
        for e in self.events:
            if e.kind not in wanted or (since and e.ep < since):
                continue
            if e.node == nid:
                s = event_summary(self, e)
                if e.kind == "edge":
                    p = e.payload
                    before = prev_edge.get(p["dst"])
                    if before and before != (p["line"], p["types"]):
                        s = (
                            f"→ {self.alias_of(p['dst'])} changed [{before[0]}: {', '.join(before[1])}]"
                            f" → [{p['line']}: {', '.join(p['types'])}] {p['text']}"
                        )
                    prev_edge[p["dst"]] = (p["line"], p["types"])
                out.append({"ep": e.ep, "kind": e.kind, "summary": s, "source": e.source})
            elif e.kind == "edge" and e.payload["dst"] == nid:
                p = e.payload
                summary = f"← {self.alias_of(e.node)} [{p['line']}: {', '.join(p['types'])}] {p['text']}"
                out.append({"ep": e.ep, "kind": "edge-in", "summary": summary, "source": e.source})
        return out


def snapshot(work: Work, n: int) -> Snapshot:
    return work.memo(("snapshot", n), lambda: Snapshot(work, n))


OPS = {
    "members": ("group", "include_evidence", "include_gone"),
    "character": ("name",),
    "edges": ("name", "direction", "with"),
    "events": ("name", "kinds", "since"),
    "episode": ("n",),
    "episode_changes": ("n", "block"),
    "episode_source": ("n", "lines", "query"),
}


def graph_query(work: Work, n: int, calls: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """배치: `[{op, …인자}]` → 같은 순서의 `[{op, args, result}]`.

    스포일러 검사는 데이터 층이다 — `Snapshot(N)`에는 `ep ≤ N` 이벤트와 N까지 알려진 이름 표면만 있고,
    회차 op는 `n > N`을 거부한다. 잘못된 op · 인자는 그 자리에 `{error}`로 남는다(다른 호출은 그대로
    돈다). DB 오류는 잡지 않는다 — 턴이 실패해야 한다.
    """
    snap = snapshot(work, n)
    out = []
    for c in calls:
        op = c.get("op")
        args = {k: c[k] for k in OPS.get(op, ()) if k in c}
        res: Any
        try:
            if op == "members":
                res = snap.members(
                    args["group"], args.get("include_evidence", True), args.get("include_gone", False)
                )
            elif op == "character":
                res = snap.character(args["name"])
            elif op == "edges":
                res = snap.edges_of(args["name"], args.get("direction", "both"), args.get("with"))
            elif op == "events":
                res = snap.events_of(args["name"], args.get("kinds"), args.get("since"))
            elif op in ("episode", "episode_changes", "episode_source"):
                ep = int(args["n"])
                if ep > n:
                    res = {"error": f"episode {ep} is beyond the user's boundary (ep{n})"}
                elif op == "episode":
                    res = episodes.episode(work, ep)
                elif op == "episode_changes":
                    res = episodes.episode_changes(work, ep, args.get("block"))
                else:
                    res = episodes.episode_source(work, ep, args.get("lines"), args.get("query"))
            else:
                res = {"error": f"unknown op {op!r}"}
        except (KeyError, TypeError, ValueError) as e:
            res = {"error": f"{type(e).__name__}: {e}"}
        out.append({"op": op, "args": args, "result": res})
    return out


# ── 지시문에 싣는 렌더 ───────────────────────────────────────────


def _cut(s: str | None, n: int = 140) -> str:
    s = s or ""
    return s if len(s) <= n else s[:n] + "…"


def render(n: int, batch: list[dict[str, Any]]) -> str:
    lines: list[str] = []
    for item in batch:
        op, args, res = item["op"], item["args"], item["result"]
        a = ", ".join(f"{k}={v}" for k, v in args.items())
        if (op or "").startswith("episode"):
            lines.append(episodes.render(item))
            continue
        if isinstance(res, dict) and ("error" in res or "ambiguous" in res):
            detail = res.get("error") or "ambiguous: " + ", ".join(x["alias"] for x in res["ambiguous"])
            lines.append(f"graph.{op}({a}) -> {detail}")
            continue
        if op == "members":
            lines.append(
                f"graph.members({a}) -> {len(res)} character(s) as of ep{n}. basis: tag@ep = affiliation tag"
                " written at that episode (may be outdated if old); evidence@ep = seen fighting on that"
                " group's side (battle record)."
            )
            for r in res:
                stale = (r["stale"] or 0) >= 5 and r["note"]
                lines.append(
                    f"- {r['alias']}"
                    + (f" ({r['ko']})" if r["ko"] else "")
                    + f" | {r['basis']}"
                    + (f" | tags: {', '.join(r['tags'])}" if r["tags"] else "")
                    + (f" | gone ep{r['gone']}" if r["gone"] else "")
                    + (
                        f" | no graph update since ep{r['last']}; last note: {_cut(r['note'], 100)}"
                        if stale
                        else ""
                    )
                )
        elif op == "character":
            r = res
            lines.append(
                f"graph.character({a}) -> {r['alias']}"
                + (f" ({r['ko']})" if r["ko"] else "")
                + f" | first ep{r['first']}, last graph update ep{r['last']}"
                + (f" | gone ep{r['gone']}" if r["gone"] else "")
            )
            tags_ep = r["last"] if not r["tag_history"] else r["tag_history"][-1][0]
            history = " → ".join(f"ep{ep}:{'/'.join(t)}" for ep, t in r["tag_history"])
            lines.append(
                f"  tags as of ep{tags_ep}: {', '.join(r['tags']) or '-'}"
                + (" (may be outdated)" if (r["stale"] or 0) >= 5 else "")
                + (f" | tag history: {history}" if len(r["tag_history"]) > 1 else "")
            )
            if r["evidence"]:
                lines.append("  seen with: " + "; ".join(f"{e['group']} @ep{e['ep']}" for e in r["evidence"]))
            if r["referenced_until"]:
                lines.append(f"  referenced by others until ep{r['referenced_until']}")
            if r["desc"]:
                lines.append(f"  latest note (ep{r['desc_ep']}): {_cut(r['desc'])}")
            lines += [
                f"  ability (ep{ab['ep']}): {ab['ability']} — {_cut(ab['text'], 100)}"
                for ab in r["abilities"]
            ]
        elif op == "edges":
            lines.append(f"graph.edges({a}) -> {len(res)} edge(s), current state:")
            lines += [
                f"- {e['src']} → {e['dst']} [{e['line']}: {', '.join(e['types'])}]"
                f" since ep{e['since']}, updated ep{e['updated']}"
                + (f" ({e['changes']} changes)" if e["changes"] > 1 else "")
                + f": {_cut(e['text'], 120)}"
                for e in res
            ]
        elif op == "events":
            lines.append(f"graph.events({a}) -> {len(res)} event(s), chronological:")
            lines += [f"- ep{e['ep']} [{e['kind']}] {_cut(e['summary'], 160)}" for e in res]
    return "\n".join(lines)
