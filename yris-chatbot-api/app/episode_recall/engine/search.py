"""③ 검색의 순수 계산 — 토큰화·BM25 색인·점수·RRF 결합·회차 묶음(SPEC-FDH-112-engine §3.4·§6).

I/O가 없다. 색인 만들기와 BM25 점수 계산은 CPU 작업이라 엔진이 전용 스레드 1개에서 부른다(§6).

```text
score(d) = Σ_{t∈질의} idf(t)·tf·(k1+1) / (tf + k1·(1 − b + b·dl/avgdl))
idf(t)   = ln(1 + (N − df(t) + 0.5) / (df(t) + 0.5))
```

- 토큰은 소문자 영숫자(`[a-z0-9]+`). 질의 토큰은 중복도 따로 센다.
- 점수 0인 청크는 뺀다. 동점은 `chunk_key` 순(코드 포인트 순).
- 캐시 값에는 벡터를 두지 않는다(청크당 약 12 KB, §6 메모리 예산).
"""

from __future__ import annotations

import math
import re
import sys
from array import array
from collections import Counter, defaultdict
from collections.abc import Iterable, Mapping, Sequence
from dataclasses import dataclass, field

TOKEN_RE = re.compile(r"[a-z0-9]+")


def tokenize(text: str) -> list[str]:
    return TOKEN_RE.findall(text.lower())


@dataclass(frozen=True)
class Fingerprint:
    """코퍼스 지문 — 행 수와 `chunk_key`·`season`·`in_season_no` 해시(read-view §3.4).

    0행이면 해시는 빈 값.
    """

    count: int
    digest: str


@dataclass(frozen=True)
class ChunkRow:
    chunk_key: str
    episode_ordinal: int
    season: int
    in_season_no: int
    chunk_text: str


CorpusKey = tuple[int, str, int]  # (작품, 모델, 차원)


@dataclass
class Corpus:
    """한 작품·모델·차원의 BM25 코퍼스(캐시 값). 청크는 `chunk_key` 순."""

    key: CorpusKey
    fingerprint: Fingerprint
    chunk_keys: list[str]
    texts: list[str]
    ordinals: array
    seasons: array
    in_season_nos: array
    lengths: array
    avgdl: float
    postings: dict[str, tuple[array, array]]  # 토큰 → (청크 번호 배열, 빈도 배열)
    index_of: dict[str, int] = field(default_factory=dict)
    size_bytes: int = 0

    def __len__(self) -> int:
        return len(self.chunk_keys)


def build_corpus(key: CorpusKey, fingerprint: Fingerprint, rows: Iterable[ChunkRow]) -> Corpus:
    """행 → 코퍼스(토큰화·역색인·크기). 같은 `chunk_key`가 둘이면 뒤 행을 버린다(뷰가 유일을 보장)."""
    unique: dict[str, ChunkRow] = {}
    for row in rows:
        unique.setdefault(row.chunk_key, row)
    ordered = [unique[k] for k in sorted(unique)]
    chunk_keys = [r.chunk_key for r in ordered]
    texts = [r.chunk_text for r in ordered]
    ordinals = array("i", (r.episode_ordinal for r in ordered))
    seasons = array("i", (r.season for r in ordered))
    in_season_nos = array("i", (r.in_season_no for r in ordered))
    lengths = array("I")
    raw_postings: dict[str, tuple[array, array]] = {}
    for number, text in enumerate(texts):
        counts = Counter(tokenize(text))
        lengths.append(sum(counts.values()))
        for token, tf in counts.items():
            docs = raw_postings.get(token)
            if docs is None:
                docs = (array("I"), array("I"))
                raw_postings[token] = docs
            docs[0].append(number)
            docs[1].append(tf)
    avgdl = (sum(lengths) / len(lengths)) if lengths else 0.0
    corpus = Corpus(
        key=key,
        fingerprint=fingerprint,
        chunk_keys=chunk_keys,
        texts=texts,
        ordinals=ordinals,
        seasons=seasons,
        in_season_nos=in_season_nos,
        lengths=lengths,
        avgdl=avgdl,
        postings=raw_postings,
        index_of={k: i for i, k in enumerate(chunk_keys)},
    )
    corpus.size_bytes = measure(corpus)
    return corpus


def measure(corpus: Corpus) -> int:
    """캐시 객체의 바이트 합(`sys.getsizeof`, §6). 같은 문자열 객체는 한 번만 센다."""
    size = sys.getsizeof(corpus)
    size += sys.getsizeof(corpus.chunk_keys) + sum(sys.getsizeof(k) for k in corpus.chunk_keys)
    size += sys.getsizeof(corpus.texts) + sum(sys.getsizeof(t) for t in corpus.texts)
    for arr in (corpus.ordinals, corpus.seasons, corpus.in_season_nos, corpus.lengths):
        size += sys.getsizeof(arr)
    size += sys.getsizeof(corpus.postings)
    for token, (docs, tfs) in corpus.postings.items():
        size += sys.getsizeof(token) + sys.getsizeof((docs, tfs)) + sys.getsizeof(docs) + sys.getsizeof(tfs)
    size += sys.getsizeof(corpus.index_of)  # 키는 chunk_keys의 같은 객체, 값은 작은 정수(캐시됨)
    return size


def bm25_top(corpus: Corpus, query: str, *, k1: float, b: float, top_k: int) -> list[tuple[str, float]]:
    """질의의 BM25 상위 `top_k` (chunk_key, 점수). 점수 0은 빼고, 동점은 chunk_key 순."""
    terms = tokenize(query)
    n = len(corpus)
    if not terms or n == 0:
        return []
    avgdl = corpus.avgdl or 1.0
    scores: dict[int, float] = defaultdict(float)
    for term in terms:  # 질의 토큰은 중복도 따로 센다
        posting = corpus.postings.get(term)
        if posting is None:
            continue
        docs, tfs = posting
        df = len(docs)
        idf = math.log(1 + (n - df + 0.5) / (df + 0.5))
        for doc, tf in zip(docs, tfs, strict=True):
            dl = corpus.lengths[doc]
            scores[doc] += idf * tf * (k1 + 1) / (tf + k1 * (1 - b + b * dl / avgdl))
    ranked = sorted(
        ((corpus.chunk_keys[doc], score) for doc, score in scores.items() if score > 0),
        key=lambda item: (-item[1], item[0]),
    )
    return ranked[:top_k]


def rrf_fuse(paths: Sequence[Sequence[str]], *, k: int, top_k: int) -> list[tuple[str, float]]:
    """경로별 `1/(k+순위)`의 합(순위 1부터), 상위 `top_k`. 동점은 chunk_key 순."""
    scores: dict[str, float] = defaultdict(float)
    for path in paths:
        for rank, chunk_key in enumerate(path, start=1):
            scores[chunk_key] += 1 / (k + rank)
    ranked = sorted(scores.items(), key=lambda item: (-item[1], item[0]))
    return ranked[:top_k]


@dataclass(frozen=True)
class EpisodeEvidence:
    """④로 보낼 회차 하나 — ③→④ 단계 계약 `{episodeOrdinal, evidence[{chunkKey, text}]}`(ARCH §5)."""

    episode_ordinal: int
    season: int
    in_season_no: int
    score: float
    chunk_keys: tuple[str, ...]
    texts: tuple[str, ...]


def group_episodes(
    fused: Sequence[tuple[str, float]],
    corpus: Corpus,
    *,
    max_episodes: int,
    evidence_per_episode: int,
) -> list[EpisodeEvidence]:
    """결합 상위 청크를 회차로 묶는다(§3.4).

    회차 점수 = 그 회차 청크 결합 점수의 합. 내림차순, 동점은 통산 회차 오름차순, 상위 `max_episodes`.
    회차마다 결합 순위 상위 `evidence_per_episode` 청크. 코퍼스에 없는 키는 건너뛴다.
    """
    by_episode: dict[int, list[tuple[str, float]]] = defaultdict(list)
    episode_score: dict[int, float] = defaultdict(float)
    for chunk_key, score in fused:
        index = corpus.index_of.get(chunk_key)
        if index is None:
            continue
        ordinal = corpus.ordinals[index]
        by_episode[ordinal].append((chunk_key, score))
        episode_score[ordinal] += score
    ordered = sorted(by_episode, key=lambda ordinal: (-episode_score[ordinal], ordinal))[:max_episodes]
    episodes: list[EpisodeEvidence] = []
    for ordinal in ordered:
        chunks = by_episode[ordinal][:evidence_per_episode]  # fused가 이미 결합 순위 순
        first = corpus.index_of[chunks[0][0]]
        episodes.append(
            EpisodeEvidence(
                episode_ordinal=ordinal,
                season=corpus.seasons[first],
                in_season_no=corpus.in_season_nos[first],
                score=episode_score[ordinal],
                chunk_keys=tuple(k for k, _ in chunks),
                texts=tuple(corpus.texts[corpus.index_of[k]] for k, _ in chunks),
            )
        )
    return episodes


def as_mapping(episodes: Sequence[EpisodeEvidence]) -> Mapping[int, EpisodeEvidence]:
    return {e.episode_ordinal: e for e in episodes}
