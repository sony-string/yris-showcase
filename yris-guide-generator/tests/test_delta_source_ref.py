"""원천 판·인용 문장 지문 — 추출이 기록하고, 교정·삭제·보강·수집이 이어받고, 해시에는 들지 않는다.

대상: `pipeline.extract.delta`(`SourceRef`·`cited_digest_for`) ·
`pipeline.plot_source.PlotSourceResolver.read` · 추출 노드의 append · 교정·삭제 소화기·보강 승격·
수집 곡 재기록의 이어받기. 인메모리 저장소만 쓴다(DB 0·LLM 0).
SQL 지문과의 짝은 계약 뷰 스위트(`-m pg`)가 본다.
"""

from __future__ import annotations

import hashlib
import uuid
from dataclasses import replace
from types import SimpleNamespace

import pytest
from adapters.base import Provenance
from observability.trace import CollectingAlertSink, RunObserver
from orchestration.job import EpisodeRange, JobType
from orchestration.nodes import NodeContext
from orchestration.store import ReviewCommand
from pipeline.collect.plot_basis import (
    REASON_THIN_WIKI_PLOT,
    REASON_WIKI_PLOT_SUFFICIENT,
    PlotBasisDecision,
)
from pipeline.collect.store import InMemoryCollectStore, SourceChunk
from pipeline.extract.delta import (
    DeltaFact,
    DeltaVersion,
    LineCitation,
    SourceRef,
    body_hash_for,
    cited_digest_for,
)
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block, DeltaKind, Lane
from pipeline.materialize.commands import make_delta_correct_digester
from pipeline.plot_source import PlotSourceResolver
from pipeline.store_bridge import delta_id_for
from pipeline.subtitle.synopsis.store_memory import InMemorySynopsisStore

from tests.support.builders import config_snapshot, make_spec
from tests.support.extract_builders import (
    SAMPLE_LINES,
    DictSourceProvider,
    FakeStructuredClient,
    ListAxisProvider,
    blocks_const,
    cite,
    episode_axis,
    extraction_json,
    node_context,
    raw_delta,
)
from tests.support.synopsis_records import accepted_record

_ANIME = 42
_SYNOPSIS = (
    "Reg met the guild leader at the northern gate.",
    "The leader handed Reg a sealed contract.",
    "Reg learned that the contract bound his ability to the guild.",
)


def _sha(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


# ── 인용 문장 지문(순수) ───────────────────────────────────────────────
@pytest.mark.parametrize(
    ("lines", "cited", "joined"),
    [
        (("a", "b", "c"), [3, 3, 1], "a\nc"),
        (("첫 줄", "", "셋째 \"줄\""), [3, 2], "\n셋째 \"줄\""),
        (("only",), [1], "only"),
    ],
    ids=["duplicate-unsorted", "blank-korean-quotes", "single"],
)
def test_cited_digest_joins_distinct_cited_lines_in_order(lines, cited, joined) -> None:
    citations = [LineCitation(line=n) for n in cited]

    assert cited_digest_for(citations, lines) == _sha(joined)


@pytest.mark.parametrize(
    ("lines", "cited"),
    [(("a",), []), (("a", "b"), [3]), ((), [1]), (("a",), [0])],
    ids=["no-citations", "past-end", "no-source", "zero-line"],
)
def test_cited_digest_is_none_without_citations_or_out_of_range(lines, cited) -> None:
    assert cited_digest_for([LineCitation(line=n) for n in cited], lines) is None


# ── 해시 불변(케이스 17) ──────────────────────────────────────────────
def _fact(fold_key: str = "42:character:reg", *, digest: str | None = None, **payload) -> DeltaFact:
    return DeltaFact(
        block=Block.CHARACTER_GRAPH,
        kind=DeltaKind.NEW,
        fold_key=fold_key,
        payload=payload or {"characters": [{"name": "Reg", "description": "a guild hand"}]},
        citations=(LineCitation(line=1),),
        cited_digest=digest,
    )


def test_source_ref_and_cited_digest_stay_out_of_body_hash_delta_id_and_equality() -> None:
    plain = _fact()
    marked = _fact(digest="f" * 64)
    v_plain = DeltaVersion(_ANIME, 1, Block.CHARACTER_GRAPH, Lane.CANON, None, 1, (plain,))
    v_marked = DeltaVersion(
        _ANIME, 1, Block.CHARACTER_GRAPH, Lane.CANON, None, 1, (marked,),
        source_ref=SourceRef(basis="wiki", revision="123"),
    )

    assert body_hash_for([plain]) == body_hash_for([marked])
    assert v_plain.body_hash == v_marked.body_hash
    assert delta_id_for(_ANIME, 1, "character-graph", plain.fold_key, v_plain.body_hash) == delta_id_for(
        _ANIME, 1, "character-graph", marked.fold_key, v_marked.body_hash
    )
    assert plain == marked and v_plain == v_marked


def test_view_input_record_carries_neither_value() -> None:
    """뷰 입력 지문의 원천인 사실 기록 형태에 두 값이 실리지 않는다(실리면 재생성을 부른다)."""
    from pipeline.materialize.models import DeltaRecord

    names = set(DeltaRecord.__dataclass_fields__)
    assert not names & {"source_ref", "cited_digest", "source_basis", "source_revision"}


@pytest.mark.parametrize(
    ("basis", "revision", "version"),
    [("wiki", None, None), ("subtitle", None, 0), ("subtitle", "1", 2), ("other", "1", None)],
    ids=["wiki-no-rev", "subtitle-zero", "subtitle-with-rev", "unknown-basis"],
)
def test_source_ref_rejects_a_mismatched_pair(basis, revision, version) -> None:
    with pytest.raises(ValueError, match="원천 판 짝"):
        SourceRef(basis=basis, revision=revision, synopsis_version=version)


# ── 원천 판 읽기·추출 기록(케이스 15·19) ───────────────────────────────
def _collect(
    basis: str, *, text: str = "\n".join(SAMPLE_LINES), revision: str = "4021"
) -> InMemoryCollectStore:
    collect = InMemoryCollectStore()
    collect.write_source_chunk(
        SourceChunk(_ANIME, 1, revision, text, (), (), Provenance(source="fandom", revision=revision))
    )
    collect.record_plot_basis(
        PlotBasisDecision(
            _ANIME, 1, basis,
            REASON_THIN_WIKI_PLOT if basis == "subtitle" else REASON_WIKI_PLOT_SUFFICIENT,
            len(text), 1500,
        )
    )
    return collect


def _synopsis_store(collect: InMemoryCollectStore, *, versions: int = 1) -> InMemorySynopsisStore:
    store = InMemorySynopsisStore()
    base = accepted_record(1, anime_id=_ANIME, basis_decided_at=collect.get_plot_basis(_ANIME, 1).decided_at)
    pairs = zip(base.sentences, _SYNOPSIS, strict=False)
    sentences = tuple(replace(s, seq=i, text=t) for i, (s, t) in enumerate(pairs, 1))
    for _ in range(versions):
        store.put_accepted(replace(base, sentences=sentences))
    return store


def test_resolver_read_returns_the_wiki_revision_and_the_same_lines() -> None:
    resolver = PlotSourceResolver(collect=_collect("wiki"))

    plot = resolver.read(_ANIME, 1)

    assert plot.lines == SAMPLE_LINES == resolver.lines(_ANIME, 1)
    assert plot.ref == SourceRef(basis="wiki", revision="4021")


def test_resolver_read_returns_the_synopsis_version_for_a_subtitle_episode() -> None:
    collect = _collect("subtitle", text="Next time: a teaser.")
    resolver = PlotSourceResolver(collect=collect, synopsis=_synopsis_store(collect, versions=2))

    plot = resolver.read(_ANIME, 1)

    assert plot.lines == _SYNOPSIS
    assert plot.ref == SourceRef(basis="subtitle", synopsis_version=2)


def test_resolver_read_has_no_ref_without_a_wiki_chunk() -> None:
    resolver = PlotSourceResolver(collect=InMemoryCollectStore())

    plot = resolver.read(_ANIME, 1)

    assert plot.lines == () and plot.ref is None


def _response(*lines_cited: int) -> str:
    return extraction_json(
        deltas=[
            raw_delta(
                entity_kind="character",
                name="Reg",
                citations=[cite(n, SAMPLE_LINES[n - 1].split()[0]) for n in lines_cited],
            )
        ],
    )


def _extract_node(source, response: str):
    from pipeline.extract.node import ExtractNode
    from registry.store import InMemoryRegistryStore

    return ExtractNode(
        client=FakeStructuredClient(responses=[response]),
        retries=1,
        source=source,
        axis=ListAxisProvider([episode_axis(1)]),
        delta_store=InMemoryDeltaStore(),
        registry=InMemoryRegistryStore(),
        selected_blocks=blocks_const("character-graph"),
    )


def test_extraction_records_the_wiki_revision_and_each_fact_digest() -> None:
    node = _extract_node(PlotSourceResolver(collect=_collect("wiki")), _response(3, 1))
    job = make_spec(anime_id=_ANIME)
    ctx, _ = node_context(job)

    node.run(node.plan(job, None)[0], ctx)

    version = node.delta_store.active_version(_ANIME, 1, Block.CHARACTER_GRAPH)
    assert version.source_ref == SourceRef(basis="wiki", revision="4021")
    assert version.facts[0].cited_digest == _sha(f"{SAMPLE_LINES[0]}\n{SAMPLE_LINES[2]}")


def test_extraction_records_the_synopsis_version_for_a_subtitle_episode() -> None:
    collect = _collect("subtitle", text="Next time: a teaser.")
    resolver = PlotSourceResolver(collect=collect, synopsis=_synopsis_store(collect))
    response = extraction_json(
        deltas=[raw_delta(entity_kind="character", name="Reg", citations=[cite(2, "sealed contract")])]
    )
    node = _extract_node(resolver, response)
    job = make_spec(anime_id=_ANIME)
    ctx, _ = node_context(job)

    node.run(node.plan(job, None)[0], ctx)

    version = node.delta_store.active_version(_ANIME, 1, Block.CHARACTER_GRAPH)
    assert version.source_ref == SourceRef(basis="subtitle", synopsis_version=1)
    assert version.facts[0].cited_digest == _sha(_SYNOPSIS[1])


def test_extraction_without_a_known_source_records_nothing_and_still_succeeds() -> None:
    """픽스처 공급(원천 판을 모름)은 판 없이 기록한다 — 기록 불가가 추출을 막지 않는다."""
    node = _extract_node(DictSourceProvider({(_ANIME, 1): SAMPLE_LINES}), _response(1))
    job = make_spec(anime_id=_ANIME)
    ctx, _ = node_context(job)

    result = node.run(node.plan(job, None)[0], ctx)

    version = node.delta_store.active_version(_ANIME, 1, Block.CHARACTER_GRAPH)
    assert result.isolated is False
    assert version.source_ref is None
    assert version.facts[0].cited_digest == _sha(SAMPLE_LINES[0])  # 줄은 알았으므로 지문은 있다


# ── 이어받기(케이스 16) ──────────────────────────────────────────────
_REF = SourceRef(basis="wiki", revision="4021")


def _seeded_store() -> InMemoryDeltaStore:
    store = InMemoryDeltaStore()
    store.append_version(
        anime_id=_ANIME,
        episode_ordinal=1,
        block=Block.CHARACTER_GRAPH,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[_fact("42:character:reg", digest="a" * 64), _fact("42:character:sable", digest="b" * 64)],
        source_ref=_REF,
    )
    return store


def _digest(store: InMemoryDeltaStore, correction: dict) -> bool:
    command = ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=_ANIME,
        command_type="delta_correct",
        target_key={"anime_id": _ANIME, "boundary_n": 1, "lang": "en", "block_type": "character-graph"},
        correction=correction,
    )
    spec = make_spec(anime_id=_ANIME, job_type=JobType.FACT_APPLY, episode_range=EpisodeRange.empty())
    ctx = NodeContext(
        job=spec, config=config_snapshot(), observer=RunObserver.for_job(spec.job_id, CollectingAlertSink())
    )
    digester = make_delta_correct_digester(
        store, repo=SimpleNamespace(), ledger=SimpleNamespace(), blocks=[Block.CHARACTER_GRAPH]
    )
    return digester(command, ctx)


@pytest.mark.parametrize(
    "correction",
    [
        {
            "fold_key": "42:character:reg",
            "corrected_fields": {"description": "x"},
            "fact_path": "characters.0",
        },
        {"fold_key": "42:character:sable", "remove": True},
    ],
    ids=["value-correction", "subject-removal"],
)
def test_correction_and_removal_carry_the_source_ref_and_fact_digests(correction) -> None:
    store = _seeded_store()

    assert _digest(store, correction) is True

    active = store.active_version(_ANIME, 1, Block.CHARACTER_GRAPH)
    assert active.version == 2 and active.provenance == "corrected"
    assert active.source_ref == _REF
    assert active.facts[0].cited_digest == "a" * 64


def test_enrich_promotion_carries_the_ref_and_the_new_fact_has_no_digest() -> None:
    from pipeline.store_bridge import ExtractDeltaPort
    from registry.store import InMemoryRegistryStore

    from tests.support.extract_builders import entity_record

    store = _seeded_store()
    registry = InMemoryRegistryStore()
    registry.upsert_entity(entity_record("42:character:hanna"))
    port = ExtractDeltaPort(
        delta_store=store,
        registry=registry,
        ordinals=lambda _anime: [1],
        blocks=[Block.CHARACTER_GRAPH],
        lanes=lambda _anime, _n: (Lane.CANON, None),
    )

    port.append_enriched_delta(
        _ANIME,
        {"block_type": "character-graph", "entity_refs": ["42:character:hanna"],
         "characters": [{"name": "Hanna", "description": "joins the guild"}]},
        "enriched-manual",
        1,
    )

    active = store.active_version(_ANIME, 1, Block.CHARACTER_GRAPH)
    assert active.provenance == "enriched-manual"
    assert active.source_ref == _REF
    assert [f.cited_digest for f in active.facts] == ["a" * 64, "b" * 64, None]


def test_collected_song_rewrite_carries_the_ref_and_keeps_llm_song_digests() -> None:
    """수집 곡 재기록은 그 체인의 원천 판을 잇는다 — 이월한 LLM 곡 사실의 지문은 그대로, 수집 곡은 없음."""
    from pipeline.collect.music import SONG_KIND_OPENING, SONG_SOURCE_MANUAL, AnimeSong, EpisodeSpan
    from pipeline.store_bridge import MusicDeltaAppender

    store = InMemoryDeltaStore()
    llm_song = DeltaFact(
        block=Block.MUSIC_RELEASES,
        kind=DeltaKind.NEW,
        fold_key="42:music-releases:theme",
        payload={"music": [{"title": "Theme", "type": "insert", "artist": "", "lastEpisode": None}]},
        citations=(LineCitation(line=2),),
        cited_digest="c" * 64,
    )
    store.append_version(
        anime_id=_ANIME, episode_ordinal=1, block=Block.MUSIC_RELEASES, lane=Lane.CANON,
        filler_arc_id=None, facts=[llm_song], source_ref=_REF,
    )
    song = AnimeSong(
        anime_id=_ANIME, kind=SONG_KIND_OPENING, title="Opening", artist="", span=EpisodeSpan(1, 1),
        episode_range="1", provenance=SONG_SOURCE_MANUAL,
    )

    MusicDeltaAppender(delta_store=store).append(_ANIME, (song,))

    active = store.active_version(_ANIME, 1, Block.MUSIC_RELEASES)
    assert active.provenance == "collected" and active.source_ref == _REF
    assert {f.fold_key: f.cited_digest for f in active.facts} == {
        "42:music-releases:theme": "c" * 64,
        next(f.fold_key for f in active.facts if f.fold_key != "42:music-releases:theme"): None,
    }
