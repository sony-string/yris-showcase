"""위키 원천 회차 골든 — 위키 줄거리를 읽는 자리마다의 출력을 합성 작품 하나로 뜬다.

회차 줄거리 원천 해석기가 들어오기 전 트리(해석기 없는 직접 읽기)와 지금 트리(해석기를 거친 읽기)가 같은
함수로 출력을 내야 골든이 둘을 이어 준다. 그래서 이 모듈은 양쪽 트리에 다 있는 공개 표면만 쓴다 — 수집
저장소·레지스트리·브리지 생성자·추출 노드. 해석기 쪽 인자(`plot_source`·`source_gate`)는 호출측이 줄 때만
넘긴다(옛 트리에는 그 인자가 없다).

읽는 자리(해석기가 거치는 곳 전부):
  - 추출: 회차 입력 줄, 추출 콜 인자(입력 줄·이름 어휘·기존 주제어) — 추출 콜은 가로채 인자만 적는다.
  - 검역 근거의 위키 성분(`CollectSubtitleAxis.fandom_evidence`).
  - 정합 원문 스캔(`SourceProseRevealEvidence`) — 이름 등장 증거.
  - 이름 정책 줄거리 축(`ProcessRepositoryBridge.source_prose`).
  - 원천 이름 목록(`MaterializeRepositoryBridge.name_source_prose`).

위키 글은 전부 합성 영어다(실제 위키 본문을 싣지 않는다). 빈 줄·앞뒤 공백·문장 부호 없는 줄 끝·줄 바꿈으로
갈린 이름·곡선 따옴표를 일부러 섞었다 — 읽는 자리가 글을 다듬으면 여기서 드러난다.
"""

from __future__ import annotations

from typing import Any
from unittest import mock

ANIME = 42
EPISODES = (1, 2, 3, 4)
WIKI = {
    1: "Kenta Mori leaves the harbor town at dawn.\nAya follows him to the old gate  \n\n"
    "The gate keeper warns them.",
    2: "At the gate, Aya meets the archivist Sato.\nSato hands Kenta a sealed letter\nKenta\nMori hides it.",
    3: "The letter names the ‘Silver Order’.\n\n  Aya suspects the archivist.\nA storm closes the road.",
    4: "Next time: the Silver Order arrives.",
}


def build_collect() -> Any:
    from adapters.base import Provenance
    from pipeline.collect.store import InMemoryCollectStore, SourceChunk

    collect = InMemoryCollectStore()
    for n, text in WIKI.items():
        collect.write_source_chunk(
            SourceChunk(
                anime_id=ANIME, episode_ordinal=n, source_revision=f"g{n}", sanitized_text=text,
                anchors=(), dropped_markers=(), provenance=Provenance(source="fandom", revision=f"g{n}"),
            )
        )
    return collect


def build_registry() -> Any:
    from pipeline.extract.vocab import EntityKind, Lane
    from registry.entity import EntityName, EntityRecord
    from registry.store import InMemoryRegistryStore

    registry = InMemoryRegistryStore()
    names = (
        ("c:kenta", EntityKind.CHARACTER, "Kenta Mori", 1),
        ("c:aya", EntityKind.CHARACTER, "Aya", 1),
        ("c:sato", EntityKind.CHARACTER, "Sato", 6),  # 정합 스캔이 2화 등장으로 내려야 할 이름
        ("s:order", EntityKind.SETTING, "Silver Order", 9),  # 3화 등장 — 미래 공개로 등록된 세계관 용어
    )
    for entity_id, kind, display, reveal in names:
        record = EntityRecord(entity_id=entity_id, kind=kind, anime_id=ANIME, origin_lane=Lane.CANON)
        registry.upsert_entity(record)
        registry.upsert_name(EntityName(entity_id=entity_id, display_name=display, reveal_episode=reveal))
    return registry


def _ordinals(_anime: int) -> list[int]:
    return list(EPISODES)


def reads(collect: Any, registry: Any, *, source: Any, plot_source: Any = None, gate: Any = None) -> dict:
    """읽는 자리마다의 출력(JSON 모양 — 회차 키는 문자열). `source`는 추출 원천 공급."""
    from orchestration.job import EpisodeRange, JobType
    from pipeline.extract.node import ExtractNode
    from pipeline.extract.store import InMemoryDeltaStore
    from pipeline.store_bridge import (
        CollectSubtitleAxis,
        MaterializeRepositoryBridge,
        ProcessRepositoryBridge,
        ProcessTables,
        SourceProseRevealEvidence,
    )

    from tests.support.builders import make_spec
    from tests.support.extract_builders import ListAxisProvider, blocks_const, episode_axis, node_context

    extra = {} if plot_source is None else {"plot_source": plot_source}
    job = make_spec(anime_id=ANIME, job_type=JobType.ONBOARDING, episode_range=EpisodeRange(start=1, end=4))
    axis = CollectSubtitleAxis(collect, **extra)
    reveal = SourceProseRevealEvidence(collect, registry, _ordinals, **extra)
    process = ProcessRepositoryBridge(
        tables=ProcessTables(), delta_store=None, registry=registry, ordinals=_ordinals, collect=collect,
        **extra,
    )
    materialize = MaterializeRepositoryBridge(
        delta_store=None, registry=registry, collect=collect, process=ProcessTables(), subtitle=None,
        ordinals=_ordinals, blocks=(), **extra,
    )
    out: dict[str, Any] = {
        "extract_lines": {},
        "extract_call": {},
        "fandom_evidence": {str(n): list(axis.fandom_evidence(ANIME, n)) for n in EPISODES},
        "reveal_evidence": sorted([e.token, e.reveal_episode] for e in reveal(job)),
        "process_source_prose": [[n, text] for n, text in process.source_prose(ANIME)],
        "materialize_name_source_prose": [[n, text] for n, text in materialize.name_source_prose(ANIME)],
    }
    for n in EPISODES:
        try:
            out["extract_lines"][str(n)] = list(source.lines(ANIME, n))
        except LookupError:
            continue

    node_kwargs = {} if gate is None else {"source_gate": gate}
    node = ExtractNode(
        client=None,  # 추출 콜은 가로챈다 — 클라이언트에 닿지 않는다
        retries=0,
        source=source,
        axis=ListAxisProvider([episode_axis(n) for n in EPISODES]),
        delta_store=InMemoryDeltaStore(),
        registry=registry,
        selected_blocks=blocks_const("episode-summary"),
        name_grounding=True,
        **node_kwargs,
    )
    seen: dict[str, Any] = {}

    class _Stop(Exception):
        pass

    def record(**kwargs: Any) -> Any:
        seen.update(
            lines=list(kwargs["lines"]),
            name_vocabulary=sorted(kwargs["name_vocabulary"] or ()),
            known_topics=[repr(topic) for topic in kwargs["known_topics"]],
        )
        raise _Stop

    ctx, _sink = node_context(job)
    with mock.patch("pipeline.extract.node.extract_block", record):
        for unit in node.plan(job, None):
            seen.clear()
            try:
                result = node.run(unit, ctx)
            except _Stop:
                out["extract_call"][str(unit.coords["n"])] = dict(seen)
                continue
            out["extract_call"][str(unit.coords["n"])] = {"isolated": dict(result.detail or {})}
    return out


def wiki_only(readings: dict, wiki_episodes: set[int]) -> dict:
    """위키 원천 회차의 출력만 — 자막 원천 회차의 줄은 종전과 달라야 하는 몫이라 빼고 비교한다.

    검역 근거의 위키 성분은 원천과 무관하게 위키 글이라 전 회차를 남긴다.
    """
    keys = {str(n) for n in wiki_episodes}
    return {
        "extract_lines": {k: v for k, v in readings["extract_lines"].items() if k in keys},
        "extract_call": {k: v for k, v in readings["extract_call"].items() if k in keys},
        "fandom_evidence": readings["fandom_evidence"],
        "reveal_evidence": [row for row in readings["reveal_evidence"] if row[1] in wiki_episodes],
        "process_source_prose": [row for row in readings["process_source_prose"] if row[0] in wiki_episodes],
        "materialize_name_source_prose": [
            row for row in readings["materialize_name_source_prose"] if row[0] in wiki_episodes
        ],
    }
