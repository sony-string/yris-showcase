"""코퍼스 캐시 — 지문·상한·LRU·동시 적재(SPEC-FDH-112-engine §6, §4.3 케이스 17·18·29)."""

from __future__ import annotations

import asyncio

import pytest
from app.episode_recall.engine import telemetry as t
from app.episode_recall.engine.cache import CorpusCache, CorpusTooLarge
from app.episode_recall.engine.engine import cpu_executor
from app.episode_recall.engine.search import ChunkRow, Fingerprint, build_corpus

from tests.support.engine_fakes import build_rig
from tests.support.fakes import RecordingMetrics


def _rows(anime: int, n: int = 20, size: int = 400) -> list[ChunkRow]:
    return [ChunkRow(f"{anime}:{i}", i // 4 + 1, 1, i // 4 + 1, f"word{i} " * (size // 6)) for i in range(n)]


class Fetcher:
    def __init__(self, rows: list[ChunkRow], delay: float = 0.0) -> None:
        self.rows = rows
        self.calls = 0
        self.delay = delay

    async def __call__(self) -> list[ChunkRow]:
        self.calls += 1
        if self.delay:
            await asyncio.sleep(self.delay)
        return self.rows


def _size_of(rows: list[ChunkRow]) -> int:
    return build_corpus((0, "m", 3), Fingerprint(0, ""), rows).size_bytes


@pytest.mark.engine_case(17)
async def test_same_fingerprint_does_not_reload_different_does() -> None:
    metrics = RecordingMetrics()
    cache = CorpusCache(max_bytes=10**9, metrics=metrics, executor=cpu_executor())
    fetch = Fetcher(_rows(1))
    key = (1, "m", 3)
    _, loaded1 = await cache.ensure(key, Fingerprint(20, "aaa"), fetch)
    _, loaded2 = await cache.ensure(key, Fingerprint(20, "aaa"), fetch)
    _, loaded3 = await cache.ensure(key, Fingerprint(20, "bbb"), fetch)
    assert (loaded1, loaded2, loaded3) == (True, False, True)
    assert fetch.calls == 2
    assert metrics.count(t.CORPUS, event="reload") == 2


@pytest.mark.engine_case(18)
async def test_over_cap_evicts_least_recently_used_other_anime() -> None:
    rows = {a: _rows(a) for a in (1, 2, 3)}
    one = _size_of(rows[1])
    cache = CorpusCache(max_bytes=int(one * 2.5), metrics=RecordingMetrics(), executor=cpu_executor())
    for anime in (1, 2):
        await cache.ensure((anime, "m", 3), Fingerprint(20, str(anime)), Fetcher(rows[anime]))
    await cache.ensure((1, "m", 3), Fingerprint(20, "1"), Fetcher(rows[1]))  # 1을 최근으로
    await cache.ensure((3, "m", 3), Fingerprint(20, "3"), Fetcher(rows[3]))
    assert cache.keys() == [(1, "m", 3), (3, "m", 3)]  # 가장 오래 안 쓴 2를 버림
    assert cache.total_bytes <= int(one * 2.5)


@pytest.mark.engine_case(29)
async def test_single_anime_over_cap_is_not_cached_and_raises_with_metric() -> None:
    metrics = RecordingMetrics()
    rows = _rows(1)
    cache = CorpusCache(max_bytes=_size_of(rows) - 1, metrics=metrics, executor=cpu_executor())
    with pytest.raises(CorpusTooLarge):
        await cache.ensure((1, "m", 3), Fingerprint(20, "a"), Fetcher(rows))
    assert cache.keys() == []
    assert metrics.count(t.CORPUS, event="oversize") == 1


@pytest.mark.engine_case(29)
async def test_run_with_oversize_corpus_fails_without_verify() -> None:
    rig = build_rig(max_bytes=1000)
    with pytest.raises(CorpusTooLarge):
        await rig.engine.run(rig.input(), rig.tracer())
    await rig.aclose()
    assert rig.openai.count("verify") == 0
    assert rig.engine.cache.keys() == []
    assert rig.metrics.count(t.CORPUS, event="oversize") == 1


async def test_concurrent_requests_for_loading_anime_wait_for_the_single_load() -> None:
    cache = CorpusCache(max_bytes=10**9, metrics=RecordingMetrics(), executor=cpu_executor())
    fetch = Fetcher(_rows(1), delay=0.05)
    key = (1, "m", 3)
    results = await asyncio.gather(*(cache.ensure(key, Fingerprint(20, "a"), fetch) for _ in range(5)))
    assert fetch.calls == 1
    assert sum(1 for _, loaded in results if loaded) == 1
    assert len({id(c) for c, _ in results}) == 1


async def test_loads_are_serialized_one_at_a_time() -> None:
    cache = CorpusCache(max_bytes=10**9, metrics=RecordingMetrics(), executor=cpu_executor())
    active = 0
    peak = 0

    async def fetch_for(anime: int):
        nonlocal active, peak
        active += 1
        peak = max(peak, active)
        await asyncio.sleep(0.02)
        active -= 1
        return _rows(anime)

    await asyncio.gather(
        *(cache.ensure((a, "m", 3), Fingerprint(20, str(a)), lambda a=a: fetch_for(a)) for a in (1, 2, 3))
    )
    assert peak == 1
