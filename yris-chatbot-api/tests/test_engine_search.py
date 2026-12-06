"""③ 검색 계산 — BM25·RRF 손 계산, 회차 묶음, 캐시 크기, CPU 스레드(§4.3 케이스 16·30·33)."""

from __future__ import annotations

import math
import random
import threading

import pytest
from app.episode_recall.engine import engine as engine_module
from app.episode_recall.engine.search import (
    ChunkRow,
    Fingerprint,
    bm25_top,
    build_corpus,
    group_episodes,
    rrf_fuse,
    tokenize,
)

from tests.support.engine_fakes import CORPUS_MAX_BYTES, build_rig

FP = Fingerprint(count=5, digest="x")

# 고정 코퍼스 5청크: (chunk_key, 통산 회차, 본문)
FIVE = [
    ChunkRow("d1", 1, 1, 1, "Gate gate MIRA"),
    ChunkRow("d2", 1, 1, 1, "gate, tower!"),
    ChunkRow("d3", 2, 1, 2, "tower river falls"),
    ChunkRow("d4", 3, 1, 3, "baker bread"),
    ChunkRow("d5", 2, 1, 2, "mira saves tobin tower"),
]


def test_tokenize_lowercase_ascii_alnum_only() -> None:
    assert tokenize("Mira's GATE-2, 미라는 문을!") == ["mira", "s", "gate", "2"]


@pytest.mark.engine_case(16)
def test_bm25_scores_match_hand_computation() -> None:
    corpus = build_corpus((1, "m", 3), FP, FIVE)
    got = dict(bm25_top(corpus, "gate tower", k1=1.5, b=0.75, top_k=30))
    # N=5, dl = 3·2·3·2·4, avgdl = 14/5 = 2.8
    # df(gate)=2 → idf = ln(1 + 3.5/2.5) = ln 2.4 · df(tower)=3 → idf = ln(1 + 2.5/3.5) = ln(12/7)
    idf_gate, idf_tower = math.log(2.4), math.log(12 / 7)

    def part(idf: float, tf: int, dl: int) -> float:
        return idf * tf * 2.5 / (tf + 1.5 * (0.25 + 0.75 * dl / 2.8))

    expected = {
        "d1": part(idf_gate, 2, 3),
        "d2": part(idf_gate, 1, 2) + part(idf_tower, 1, 2),
        "d3": part(idf_tower, 1, 3),
        "d5": part(idf_tower, 1, 4),
    }  # d4는 점수 0 → 뺌
    assert set(got) == set(expected)
    for key, value in expected.items():
        assert got[key] == pytest.approx(value, rel=1e-12)
    ranked = [k for k, _ in bm25_top(corpus, "gate tower", k1=1.5, b=0.75, top_k=30)]
    assert ranked == sorted(expected, key=lambda k: -expected[k])


@pytest.mark.engine_case(16)
def test_bm25_query_duplicates_count_separately_and_top_k_cuts() -> None:
    corpus = build_corpus((1, "m", 3), FP, FIVE)
    once = dict(bm25_top(corpus, "tower", k1=1.5, b=0.75, top_k=30))
    twice = dict(bm25_top(corpus, "tower tower", k1=1.5, b=0.75, top_k=30))
    assert twice["d3"] == pytest.approx(2 * once["d3"])
    assert len(bm25_top(corpus, "tower", k1=1.5, b=0.75, top_k=2)) == 2


@pytest.mark.engine_case(16)
def test_bm25_ties_break_by_chunk_key() -> None:
    rows = [ChunkRow("b", 1, 1, 1, "gate"), ChunkRow("a", 2, 1, 2, "gate"), ChunkRow("c", 3, 1, 3, "x")]
    corpus = build_corpus((1, "m", 3), FP, rows)
    assert [k for k, _ in bm25_top(corpus, "gate", k1=1.5, b=0.75, top_k=30)] == ["a", "b"]


@pytest.mark.engine_case(16)
def test_rrf_scores_and_order_match_hand_computation() -> None:
    vector = ["d3", "d1", "d4"]
    bm25 = ["d2", "d1", "d3", "d5"]
    fused = dict(rrf_fuse([vector, bm25], k=60, top_k=40))
    expected = {
        "d1": 1 / 62 + 1 / 62,
        "d3": 1 / 61 + 1 / 63,
        "d2": 1 / 61,
        "d4": 1 / 63,
        "d5": 1 / 64,
    }
    assert fused == pytest.approx(expected)
    # d3 = 1/61 + 1/63 ≈ 0.0322664 > d1 = 2/62 ≈ 0.0322581
    assert [k for k, _ in rrf_fuse([vector, bm25], k=60, top_k=40)] == ["d3", "d1", "d2", "d4", "d5"]
    assert [k for k, _ in rrf_fuse([vector, bm25], k=60, top_k=2)] == ["d3", "d1"]


@pytest.mark.engine_case(16)
def test_group_episodes_sums_fused_scores_ties_by_ordinal_and_limits() -> None:
    corpus = build_corpus((1, "m", 3), FP, FIVE)
    fused = rrf_fuse([["d3", "d1", "d4"], ["d2", "d1", "d3", "d5"]], k=60, top_k=40)
    episodes = group_episodes(fused, corpus, max_episodes=12, evidence_per_episode=3)
    score = dict(fused)
    assert [e.episode_ordinal for e in episodes] == [1, 2, 3]  # ep1 = d1+d2, ep2 = d3+d5, ep3 = d4
    assert episodes[0].score == pytest.approx(score["d1"] + score["d2"])
    assert episodes[1].chunk_keys == ("d3", "d5")  # 결합 순위 순
    assert episodes[1].texts == ("tower river falls", "mira saves tobin tower")
    limited = group_episodes(fused, corpus, max_episodes=2, evidence_per_episode=1)
    assert [(e.episode_ordinal, e.chunk_keys) for e in limited] == [(1, ("d1",)), (2, ("d3",))]
    tie = group_episodes([("d4", 0.5), ("d3", 0.5)], corpus, max_episodes=12, evidence_per_episode=3)
    assert [e.episode_ordinal for e in tie] == [2, 3]


def test_group_episodes_skips_keys_outside_corpus() -> None:
    corpus = build_corpus((1, "m", 3), FP, FIVE)
    episodes = group_episodes([("ghost", 1.0), ("d4", 0.1)], corpus, max_episodes=12, evidence_per_episode=3)
    assert [e.episode_ordinal for e in episodes] == [3]


# ── 캐시 크기(케이스 30) ────────────────────────────────────────────


def _thousand_episode_rows() -> list[ChunkRow]:
    rng = random.Random(255)
    vocab = [
        "".join(rng.choice("abcdefghijklmnopqrstuvwxyz") for _ in range(rng.randint(3, 10)))
        for _ in range(6000)
    ]

    def text() -> str:
        words, n = [], 0
        while n <= 2000:
            word = rng.choice(vocab)
            words.append(word)
            n += len(word) + 1
        return " ".join(words)[:2000]

    return [
        ChunkRow(
            f"process:embed:dim=3072,id=3:{e}:episode-summary:f{i}:0123456789abcdef,model=text-embedding-3-large",
            e,
            (e - 1) // 25 + 1,
            (e - 1) % 25 + 1,
            text(),
        )
        for e in range(1, 1001)
        for i in range(14)
    ]


@pytest.mark.engine_case(30)
def test_thousand_episode_corpus_fits_under_cache_cap() -> None:
    rows = _thousand_episode_rows()
    lengths = {len(r.chunk_text) for r in rows}
    assert (len(rows), lengths) == (14_000, {2000})
    corpus = build_corpus((3, "text-embedding-3-large", 3072), Fingerprint(14_000, "x"), rows)
    assert corpus.size_bytes < CORPUS_MAX_BYTES
    assert corpus.size_bytes > 28_000_000  # 본문 28M자만으로도 이만큼 — 측정이 본문을 빠뜨리지 않음


# ── CPU 작업 스레드(케이스 33) ───────────────────────────────────────


@pytest.mark.engine_case(33)
async def test_corpus_build_and_bm25_run_off_the_event_loop_thread(monkeypatch) -> None:
    seen: dict[str, str] = {}
    loop_thread = threading.current_thread().name

    def builder(key, fingerprint, rows):
        seen["build"] = threading.current_thread().name
        return build_corpus(key, fingerprint, rows)

    real_bm25 = engine_module.bm25_top

    def bm25_probe(*args, **kwargs):
        seen["bm25"] = threading.current_thread().name
        return real_bm25(*args, **kwargs)

    monkeypatch.setattr(engine_module, "bm25_top", bm25_probe)
    rig = build_rig(builder=builder)
    await rig.engine.run(rig.input(), rig.tracer())
    await rig.aclose()
    assert set(seen) == {"build", "bm25"}
    assert all(name != loop_thread and name.startswith("recall-cpu") for name in seen.values())
