"""회차 줄거리 원천 해석기 — 위키 원천 회차는 해석기 이전과 바이트까지 같고, 자막 원천 회차는 줄거리.

대상: `pipeline.plot_source.PlotSourceResolver`와 그것을 거치는 다섯 읽기(`pipeline.store_bridge` — 추출 입력·
검역 근거의 위키 성분·정합 원문 스캔·이름 정책 줄거리 축·원천 이름 목록). 인메모리 저장소만 쓴다(DB 0·LLM 0).
줄거리 문장·위키 글은 합성 영어다.

위키 원천 회차가 한 바이트라도 바뀌면 운영 작품 전부(자막 사용이 꺼져 있다)의 추출·이름 공개·검역이 바뀐다.
검역 근거의 위키 성분에는 자막 원천 회차에도 위키 글(예고문)만 싣는다 — 줄거리는 채점 노드가 자기 이름표로
따로 싣는다.
"""

from __future__ import annotations

from dataclasses import replace

import pytest
from adapters.base import Provenance
from orchestration.job import EpisodeRange, JobType
from pipeline.collect.plot_basis import (
    PLOT_BASIS_SUBTITLE,
    PLOT_BASIS_WIKI,
    REASON_THIN_WIKI_PLOT,
    REASON_WIKI_PLOT_SUFFICIENT,
    PlotBasisDecision,
)
from pipeline.collect.store import InMemoryCollectStore, SourceChunk
from pipeline.extract.vocab import EntityKind, Lane
from pipeline.plot_source import SUBTITLE_SYNOPSIS_MISSING, PlotSourceResolver, SourceUnavailable
from pipeline.store_bridge import (
    CollectSubtitleAxis,
    MaterializeRepositoryBridge,
    ProcessRepositoryBridge,
    ProcessTables,
    SourceProseRevealEvidence,
)
from pipeline.subtitle.synopsis.store_memory import InMemorySynopsisStore
from registry.entity import EntityName, EntityRecord
from registry.store import InMemoryRegistryStore

from tests.support.builders import make_spec
from tests.support.synopsis_records import accepted_record

ANIME = 42
_WIKI = {
    1: "Taro leaves the village.\nHanako follows him to the gate.",
    2: "The gate closes.\n\nA stranger arrives at night.",
    3: "Next time: the stranger reveals a secret.",  # 예고문(자막 원천 회차의 위키 글)
}
_SYNOPSIS = ("Taro argued with Hanako about the gate", "Hanako told Taro that the stranger lied.")


def _collect(bases: dict[int, str]) -> InMemoryCollectStore:
    collect = InMemoryCollectStore()
    for n, text in _WIKI.items():
        collect.write_source_chunk(
            SourceChunk(
                anime_id=ANIME, episode_ordinal=n, source_revision=f"r{n}", sanitized_text=text,
                anchors=(), dropped_markers=(), provenance=Provenance(source="fandom", revision=f"r{n}"),
            )
        )
    for n, basis in bases.items():
        collect.record_plot_basis(
            PlotBasisDecision(
                anime_id=ANIME, episode_ordinal=n, basis=basis,
                reason=REASON_THIN_WIKI_PLOT if basis == PLOT_BASIS_SUBTITLE else REASON_WIKI_PLOT_SUFFICIENT,
                wiki_english_chars=len(_WIKI[n]), threshold_chars=1500,
            )
        )
    return collect


def _synopsis(collect: InMemoryCollectStore, n: int = 3, texts=_SYNOPSIS) -> InMemorySynopsisStore:
    store = InMemorySynopsisStore()
    base = accepted_record(n, anime_id=ANIME, basis_decided_at=collect.get_plot_basis(ANIME, n).decided_at)
    pairs = zip(base.sentences, texts, strict=False)  # 앞 문장들만 남긴다(accepted)
    sentences = tuple(replace(s, seq=i, text=t) for i, (s, t) in enumerate(pairs, start=1))
    store.put_accepted(replace(base, sentences=sentences))
    return store


# 해석기 이전의 직접 읽기(정본 대조용 — store_bridge가 종전에 하던 그대로).
def _old_lines(collect, n):
    chunk = collect.get_source_chunk(ANIME, n)
    return () if chunk is None else tuple(chunk.sanitized_text.split("\n"))


def _old_prose(collect, ordinals):
    out = []
    for n in ordinals:
        chunk = collect.get_source_chunk(ANIME, n)
        if chunk is not None and chunk.sanitized_text:
            out.append((n, chunk.sanitized_text))
    return out


def _old_fandom(collect, n):
    chunk = collect.get_source_chunk(ANIME, n)
    return [] if chunk is None else [line for line in chunk.sanitized_text.split("\n") if line.strip()]


_WIKI_STATES = {
    "use_subtitle_off": {},
    "all_wiki": {1: PLOT_BASIS_WIKI, 2: PLOT_BASIS_WIKI, 3: PLOT_BASIS_WIKI},
    "mixed": {1: PLOT_BASIS_WIKI, 3: PLOT_BASIS_SUBTITLE},
}


@pytest.mark.parametrize("state", list(_WIKI_STATES), ids=list(_WIKI_STATES))
def test_wiki_episodes_read_exactly_what_they_read_before_the_resolver(state: str) -> None:
    collect = _collect(_WIKI_STATES[state])
    resolver = PlotSourceResolver(collect=collect, synopsis=_synopsis(collect) if state == "mixed" else None)
    wiki = [n for n in (1, 2, 3, 4) if _WIKI_STATES[state].get(n) != PLOT_BASIS_SUBTITLE]

    for n in wiki:
        assert resolver.lines(ANIME, n) == _old_lines(collect, n)
        assert resolver.basis(ANIME, n) == PLOT_BASIS_WIKI
    assert [row for row in resolver.prose_by_episode(ANIME, (1, 2, 3, 4)) if row[0] in wiki] == _old_prose(
        collect, wiki
    )
    for n in (1, 2, 3, 4):  # 검역 근거의 위키 성분은 원천과 무관하게 위키 글
        assert resolver.fandom_lines(ANIME, n) == _old_fandom(collect, n)


def test_a_subtitle_episode_reads_its_checked_synopsis_for_extraction() -> None:
    collect = _collect({3: PLOT_BASIS_SUBTITLE})
    resolver = PlotSourceResolver(collect=collect, synopsis=_synopsis(collect))

    assert resolver.basis(ANIME, 3) == PLOT_BASIS_SUBTITLE
    assert resolver.lines(ANIME, 3) == _SYNOPSIS  # 한 줄에 한 문장 — 예고문은 추출 입력이 아니다


def test_the_prose_axes_read_the_union_of_synopsis_and_wiki_without_fusing_names() -> None:
    collect = _collect({3: PLOT_BASIS_SUBTITLE})
    resolver = PlotSourceResolver(collect=collect, synopsis=_synopsis(collect))

    (row,) = [r for r in resolver.prose_by_episode(ANIME, (3,))]

    # 부호 없는 줄거리 문장 끝에 마침표를 붙여 다음 줄 첫 낱말과 한 이름으로 붙지 않게 한다.
    assert row == (3, f"{_SYNOPSIS[0]}.\n{_SYNOPSIS[1]}\n{_WIKI[3]}")


def test_the_quarantine_evidence_never_carries_the_synopsis() -> None:
    collect = _collect({3: PLOT_BASIS_SUBTITLE})
    resolver = PlotSourceResolver(collect=collect, synopsis=_synopsis(collect))

    evidence = resolver.fandom_lines(ANIME, 3)

    assert evidence == [_WIKI[3]]
    assert not any("argued" in line for line in evidence)


@pytest.mark.parametrize("wired", [True, False], ids=["no_active_version", "store_unwired"])
def test_a_subtitle_episode_without_a_synopsis_is_unavailable_not_empty(wired: bool) -> None:
    collect = _collect({3: PLOT_BASIS_SUBTITLE})
    resolver = PlotSourceResolver(collect=collect, synopsis=InMemorySynopsisStore() if wired else None)

    with pytest.raises(SourceUnavailable) as raised:
        resolver.lines(ANIME, 3)

    assert isinstance(raised.value, LookupError) and raised.value.reason == SUBTITLE_SYNOPSIS_MISSING
    assert resolver.prose_by_episode(ANIME, (3,)) == [(3, _WIKI[3])]  # 합집합은 위키 글만 남는다


def test_a_synopsis_made_for_an_earlier_basis_decision_is_not_read() -> None:
    collect = _collect({3: PLOT_BASIS_SUBTITLE})
    store = _synopsis(collect)
    collect.purge_episode(ANIME, 3)  # 축 소급 정리 뒤 같은 좌표가 다시 판정된다
    collect.write_source_chunk(
        SourceChunk(ANIME, 3, "r9", _WIKI[3], (), (), Provenance(source="fandom", revision="r9"))
    )
    collect.record_plot_basis(
        PlotBasisDecision(ANIME, 3, PLOT_BASIS_SUBTITLE, REASON_THIN_WIKI_PLOT, 40, 1500)
    )
    resolver = PlotSourceResolver(collect=collect, synopsis=store)

    assert resolver.current_synopsis(ANIME, 3) is None
    with pytest.raises(SourceUnavailable):
        resolver.lines(ANIME, 3)


# ── 다섯 읽기 — 해석기를 거쳐도 위키 원천 회차는 같고, 자막 원천 회차는 줄거리 ─────────────────
def _bridges(collect, plot_source):
    registry = InMemoryRegistryStore()
    registry.upsert_entity(
        EntityRecord(
            entity_id="c:stranger", kind=EntityKind.CHARACTER, anime_id=ANIME, origin_lane=Lane.CANON
        )
    )
    registry.upsert_name(EntityName(entity_id="c:stranger", display_name="Stranger Mori", reveal_episode=9))
    ordinals = lambda _anime: [1, 2, 3]  # noqa: E731 - 고정 축
    return {
        "axis": CollectSubtitleAxis(collect, plot_source=plot_source),
        "reveal": SourceProseRevealEvidence(collect, registry, ordinals, plot_source=plot_source),
        "process": ProcessRepositoryBridge(
            tables=ProcessTables(), delta_store=None, registry=registry, ordinals=ordinals, collect=collect,
            plot_source=plot_source,
        ),
        "materialize": MaterializeRepositoryBridge(
            delta_store=None, registry=registry, collect=collect, process=ProcessTables(), subtitle=None,
            ordinals=ordinals, blocks=(), plot_source=plot_source,
        ),
    }


def _reads(bridges, resolver_or_none, collect):
    job = make_spec(anime_id=ANIME, job_type=JobType.ONBOARDING, episode_range=EpisodeRange(start=1, end=3))
    source = resolver_or_none if resolver_or_none is not None else None
    return {
        "lines": [tuple(source.lines(ANIME, n)) if source else _old_lines(collect, n) for n in (1, 2)],
        "fandom": [bridges["axis"].fandom_evidence(ANIME, n) for n in (1, 2, 3)],
        "reveal": bridges["reveal"](job),
        "process": bridges["process"].source_prose(ANIME),
        "materialize": bridges["materialize"].name_source_prose(ANIME),
    }


def test_the_five_readers_are_unchanged_for_a_work_without_subtitle_basis() -> None:
    collect = _collect({})
    resolver = PlotSourceResolver(collect=collect, synopsis=InMemorySynopsisStore())

    before = _reads(_bridges(collect, None), None, collect)
    after = _reads(_bridges(collect, resolver), resolver, collect)

    assert after == before


def test_the_five_readers_see_the_synopsis_only_where_they_should() -> None:
    collect = _collect({3: PLOT_BASIS_SUBTITLE})
    resolver = PlotSourceResolver(collect=collect, synopsis=_synopsis(collect, texts=(
        "Stranger Mori lied to Taro.", "Hanako exposed the lie.",
    )))
    bridges = _bridges(collect, resolver)

    reads = _reads(bridges, resolver, collect)

    assert dict(bridges["process"].source_prose(ANIME))[3].startswith("Stranger Mori lied to Taro.")
    assert dict(bridges["materialize"].name_source_prose(ANIME))[3].startswith("Stranger Mori lied")
    # 정합 스캔은 줄거리가 그 이름을 쓴 회차를 근거로 낸다(위키 글만이면 근거가 없다).
    assert [(e.token, e.reveal_episode) for e in reads["reveal"]] == [("Stranger Mori", 3)]
    assert reads["fandom"][2] == [_WIKI[3]]  # 검역 근거는 예고문만


def test_the_hallucination_recheck_reads_the_extraction_synopsis_only_on_subtitle_episodes() -> None:
    """채점의 환각 재확인 근거 = 추출 입력과 같은 줄거리 문장 — 위키 원천 회차는 None(재확인 없음)."""
    from types import SimpleNamespace

    from pipeline.assembly import _synopsis_sentences

    collect = _collect({1: PLOT_BASIS_WIKI, 3: PLOT_BASIS_SUBTITLE})
    read = _synopsis_sentences(SimpleNamespace(collect=collect, synopsis=_synopsis(collect)))

    assert read(ANIME, 3) == PlotSourceResolver(collect=collect, synopsis=_synopsis(collect)).lines(ANIME, 3)
    assert read(ANIME, 1) is None
    assert read(ANIME, 2) is None  # 판정 행 없음 = 위키 원천
    assert _synopsis_sentences(SimpleNamespace(collect=collect, synopsis=None))(ANIME, 3) is None
