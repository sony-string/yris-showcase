"""검색 내부(SPEC-FDH-12-chatbot-core §4.2 T-11~T-14) — 벡터 상한 · 자막 상한 · 융합 · 활성 버전."""

from __future__ import annotations

import pytest
from app.guide_chat.agent import episodes, search

from tests.guide_chat.agent.corpus_data import AOT, EP6_LINES, unit


@pytest.mark.pg
@pytest.mark.case(11)
def test_retrieve_vector_returns_only_delta_chunks_up_to_the_boundary_without_summaries(corpus) -> None:
    hits = search.retrieve_vector(corpus.work(AOT), unit(0), "q", 5, 8)
    assert [(h["chunk_key"], h["kind"], h["episode"]) for h in hits] == [
        ("d-armin-3", "delta", 3),  # 같은 축 — 유사도 1
        ("d-eren-1", "delta", 1),
    ]  # 6화 이후 델타 · 회차 요약(episode-summary) · 요약 청크(compacted-memory)는 후보에도 없다


@pytest.mark.pg
@pytest.mark.case(12)
def test_retrieve_subtitle_returns_only_facts_up_to_the_boundary(corpus) -> None:
    hits = search.retrieve_subtitle(corpus.work(AOT), unit(2), "q", 5, 8)
    assert sorted((h["episode"], h["kind"], h["text"]) for h in hits) == [
        (4, "subtitle", "[ep4] 한 병사가 거인에게 죽는다."),
        (4, "subtitle", "[ep4] 훈련병들이 해산식을 치른다."),
    ]


def _hit(kind: str, via: str, key: str, score: float) -> dict:
    return {
        "chunk_key": key,
        "source_id": key,
        "kind": kind,
        "episode": 1,
        "text": key,
        "score": score,
        "via": via,
    }


@pytest.mark.case(13)
def test_rank_normalizes_weight_per_source_and_keeps_two_subtitle_facts_in_the_top_eight() -> None:
    # 영어 질의 셋이 같은 델타 8건을 같은 순서로 잡았다 · 한국어 질의 하나가 자막 8건을 잡았다
    english = [_hit("delta", f"en{q}", f"d{i}", 0.9 - i * 0.01) for q in range(3) for i in range(8)]
    korean = [_hit("subtitle", "ko", f"s{i}", 0.5 - i * 0.01) for i in range(8)]
    top = search.rank(english + korean, k=8, min_subtitle=2)
    rrf = {h["chunk_key"]: h["rrf"] for h in top}
    assert len(top) == 8
    assert rrf["s0"] == pytest.approx(1 / 61)  # 한국어 목록 하나가 자막 몫의 가중치 1을 다 갖는다
    assert rrf["d0"] == pytest.approx(3 * (1 / 3) / 61)  # 영어 목록 셋이 델타 몫의 가중치 1을 나눈다
    assert sum(h["kind"] == "subtitle" for h in top) >= 2
    assert list(rrf.values()) == sorted(rrf.values(), reverse=True)


@pytest.mark.case(13)
def test_rank_one_korean_list_is_not_outweighed_by_three_english_lists_of_distinct_chunks() -> None:
    english = [_hit("delta", f"en{q}", f"d{q}-{i}", 0.9 - i * 0.01) for q in range(3) for i in range(8)]
    korean = [_hit("subtitle", "ko", "s0", 0.5)]
    top = search.rank(english + korean, k=8, min_subtitle=2)
    assert top[0]["chunk_key"] == "s0"  # 목록 수가 아니라 소스가 가중치의 단위다


@pytest.mark.case(13)
def test_rank_subtitle_floor_replaces_the_weakest_delta_when_only_one_subtitle_made_the_cut() -> None:
    english = [_hit("delta", f"en{q}", f"d{i}", 0.9 - i * 0.01) for q in range(3) for i in range(3)]
    korean = [_hit("subtitle", "ko", f"s{i}", 0.5 - i * 0.01) for i in range(3)]
    top = search.rank(english + korean, k=3, min_subtitle=2)  # 순위만으로는 d0 · s0 · d1
    assert [h["chunk_key"] for h in top] == ["d0", "s0", "s1"]


@pytest.mark.case(13)
def test_rank_merges_a_chunk_hit_by_several_queries_into_one_item() -> None:
    twice = [_hit("delta", "en0", "same", 0.8), _hit("delta", "en1", "same", 0.9)]
    top = search.rank(twice, k=8, min_subtitle=2)
    assert [(h["chunk_key"], h["via"], h["score"]) for h in top] == [("same", ["en0", "en1"], 0.9)]


@pytest.mark.pg
@pytest.mark.case(14)
def test_enrich_and_episode_changes_read_only_the_active_delta_version(corpus) -> None:
    work = corpus.work(AOT)
    hits = search.enrich(work, search.retrieve_vector(work, unit(0), "q", 6, 8), max_source_lines=6)
    clue = next(h for h in hits if h["chunk_key"] == "d-clue-6")
    changes = episodes.episode_changes(work, 6, "clue-board")
    assert clue["source"] == [{"line": 2, "text": EP6_LINES[1]}, {"line": 3, "text": EP6_LINES[2]}]
    assert [(c["digest"], c["cites"]) for c in changes] == [
        (["Test Titans: Killed, culprit unknown"], [2, 3])
    ]


@pytest.mark.pg
def test_thread_attaches_later_records_of_the_same_fact_up_to_the_boundary_only(corpus) -> None:
    work = corpus.work(AOT)

    def threads(n: int) -> list:
        hits = search.thread(work, search.retrieve_vector(work, unit(0), "q", n, 8), n)
        return next(h for h in hits if h["chunk_key"] == "d-clue-6").get("thread", [])

    assert [(t["episode"], t["kind"], t["text"]) for t in threads(37)] == [
        (23, "strengthen", "Annie killed the test Titans.")
    ]
    assert threads(16) == []  # 23화 기록은 16화 기준에 붙지 않는다


@pytest.mark.pg
def test_episode_subtitle_reads_the_koreanized_index_text_and_falls_back_to_the_source_fact(corpus) -> None:
    facts = episodes.episode_subtitle(corpus.work(AOT), 12)["subtitle"]
    assert sorted(f["text"] for f in facts) == ["미카사가 엘런을 뒤쫓는다.", "엘런은 지하실로 향한다."]
