"""코퍼스 캐시(SPEC-FDH-112-engine §6, LD-7) — 요청 사이에 남는 유일한 상태.

- 키: (작품, 모델, 차원). 값: `search.Corpus`(청크 키·본문·회차 축·토큰 수·역색인, 벡터 없음).
- 요청마다 ① 전에 읽은 지문이 캐시 값의 지문과 같으면 그대로 쓰고, 없거나 다르면 BM25 전에 적재한다.
- 적재는 인스턴스에서 한 번에 하나(잠금). 적재 중인 작품의 요청은 그 적재를 기다린 뒤 다시 확인한다.
- 적재가 끝나면 크기 합이 상한 이하가 될 때까지 가장 오래 안 쓴 **다른** 작품을 버린다.
- 한 작품이 상한보다 크면 캐시하지 않고 예외(지표 `oversize`).
- 색인 만들기는 전용 스레드(엔진이 넘긴 실행기)에서 돈다.
"""

from __future__ import annotations

import asyncio
from collections import OrderedDict
from collections.abc import Awaitable, Callable, Sequence
from concurrent.futures import Executor

from app.episode_recall.engine import telemetry as t
from app.episode_recall.engine.search import ChunkRow, Corpus, CorpusKey, Fingerprint, build_corpus
from app.episode_recall.obs.metrics import Metrics


class CorpusTooLarge(Exception):
    """한 작품의 캐시 크기가 `YRIS_RECALL_CORPUS_MAX_BYTES`보다 큼."""


class CorpusCache:
    def __init__(
        self,
        *,
        max_bytes: int,
        metrics: Metrics,
        executor: Executor,
        builder: Callable[[CorpusKey, Fingerprint, Sequence[ChunkRow]], Corpus] = build_corpus,
    ) -> None:
        self._max = max_bytes
        self._metrics = metrics
        self._executor = executor
        self._builder = builder
        self._entries: OrderedDict[CorpusKey, Corpus] = OrderedDict()
        self._load_lock = asyncio.Lock()
        self.loads = 0  # 적재 횟수(시험·관측용)

    @property
    def total_bytes(self) -> int:
        return sum(c.size_bytes for c in self._entries.values())

    def keys(self) -> list[CorpusKey]:
        return list(self._entries)

    def _hit(self, key: CorpusKey, fingerprint: Fingerprint) -> Corpus | None:
        entry = self._entries.get(key)
        if entry is not None and entry.fingerprint == fingerprint:
            self._entries.move_to_end(key)
            return entry
        return None

    async def ensure(
        self,
        key: CorpusKey,
        fingerprint: Fingerprint,
        fetch_rows: Callable[[], Awaitable[Sequence[ChunkRow]]],
    ) -> tuple[Corpus, bool]:
        """(코퍼스, 이번에 적재했는지). 지문이 같으면 적재 0."""
        hit = self._hit(key, fingerprint)
        if hit is not None:
            return hit, False
        async with self._load_lock:
            hit = self._hit(key, fingerprint)  # 기다리는 동안 같은 작품이 적재됐을 수 있다
            if hit is not None:
                return hit, False
            rows = await fetch_rows()
            loop = asyncio.get_running_loop()
            corpus = await loop.run_in_executor(self._executor, self._builder, key, fingerprint, rows)
            self.loads += 1
            self._metrics.increment(t.CORPUS, {"event": "reload"})
            if corpus.size_bytes > self._max:
                self._entries.pop(key, None)  # 옛 판도 이제 원천과 다르다
                self._metrics.increment(t.CORPUS, {"event": "oversize"})
                raise CorpusTooLarge
            self._entries[key] = corpus
            self._entries.move_to_end(key)
            for other in list(self._entries):
                if self.total_bytes <= self._max:
                    break
                if other != key:
                    del self._entries[other]
            return corpus, True
