"""임베딩 — delta·compacted memory 청킹·as-of-N 게이트·커버리지 100%(FR-7).

결정적 규칙:
  - **대상 = delta + 아크·K화 compacted memory(recap)** 두 종(시즌 통짜 아님 — 별개 단위).
  - **청킹 = 의미 단위 기본**(delta는 사실 단위, recap은 그 유닛), **임베딩 모델 입력 상한 초과 시에만
    분할**(회차 통짜 청크가 상한 초과로 후반부 검색 불가시화되는 것 방지). 상한은 잡 설정 주입.
  - **as-of-N 게이트**: 검색 시 `max_episode_touched ≤ N` 청크만(미래 청크 원천 차단). 회차 축은
    통산화(회차 좌표는 코드 스탬프)만. 각 청크는 `max_episode_touched` 코드 스탬프 보유.
  - **커버리지 100%**: 활성 delta·compacted memory 전부. 미달 = **마커 + 경보**(무경고 폴백 0).
  - **멱등**: content-addressed chunk_key가 이미 있으면 건너뜀.

모델·차원은 잡 설정 주입(gemini-embedding-001·3072, 코드 기본값 금지). 실 임베딩 호출은
`EmbeddingClient` 뒤(테스트 픽스처).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import TYPE_CHECKING

from orchestration.hashing import unit_key

from pipeline.process.models import EmbeddingChunk

if TYPE_CHECKING:
    from collections.abc import Sequence

    from pipeline.process.models import DeltaRecord, ReadingSummary
    from pipeline.process.ports import EmbeddingClient

SOURCE_DELTA = "delta"
SOURCE_COMPACTED = "compacted-memory"


@dataclass(frozen=True)
class EmbeddingTarget:
    """임베딩 대상 하나 — delta 또는 compacted memory(recap). 커버리지 모수의 원소."""

    source_kind: str
    source_id: str
    text: str
    max_episode_touched: int


def embeddable(delta: DeltaRecord) -> bool:
    """임베딩 대상 술어 — **프로즈 보유 활성 delta만**.

    빈 프로즈 delta(데이터-only payload·빈칸 허용 블록)는 RAG 코퍼스 가치가 없고, 실 임베딩 API는
    빈 문자열에 400을 돌려줘 **배치 전체를 죽인다**(실측). 대상 산출·완결도(exists)·verdict 커버리지가
    전부 이 한 술어를 공유해야 빈 delta가 영구 미완결·스퓨리어스 격리로 계상되지 않는다.
    """
    return delta.active and bool(delta.text.strip())


def delta_targets(deltas: Sequence[DeltaRecord]) -> list[EmbeddingTarget]:
    """활성 delta를 임베딩 대상으로(활성 포인터만 — superseded 제외는 상류 보장 — 활성 포인터 술어)."""
    return [
        EmbeddingTarget(SOURCE_DELTA, d.delta_id, d.text, d.max_episode_touched)
        for d in deltas
        if embeddable(d)
    ]


def recap_embed_source_id(recap: ReadingSummary) -> str:
    """recap 임베딩 원천 id — **버전(콘텐츠 해시) 포함**(내용 변화 시 새 청크 키 → 재임베딩).

    recap summary_key는 창(window) 기반이라 창 내용이 바뀌어도(과거 회차 enriched-manual append)
    같다 — 버전을 붙여야 낡은 임베딩이 스킵돼 조용히 남는 것을 막는다. season 요약이 키에
    boundary_n을 넣는 것과 동형.
    """
    return f"{recap.summary_key}@{recap.version}"


def recap_targets(recaps: Sequence[ReadingSummary]) -> list[EmbeddingTarget]:
    """compacted memory(recap)를 임베딩 대상으로 — 유닛 경계 회차가 as-of-N 스탬프.

    원천 id에 버전 포함(내용 변화 = 새 원천 = 재임베딩, 스테일 차단).
    """
    return [
        EmbeddingTarget(SOURCE_COMPACTED, recap_embed_source_id(r), r.text, r.boundary_n)
        for r in recaps
    ]


def plan_chunks(
    target: EmbeddingTarget, *, char_cap: int, model: str = "", dimension: int = 0
) -> list[EmbeddingChunk]:
    """의미 단위 청킹 — 상한 이내면 통짜 1청크, 초과분만 결정적 분할(후반부 검색 가능).

    분할은 문장 경계 우선 누적(상한 이내)이되, 단일 문장이 상한 초과면 하드 분할한다. `vector`는 아직
    None(임베딩 클라이언트가 채움). `chunk_key`는 content-addressed(멱등 — 이미 있으면 건너뜀).

    ⚠️ **키에 모델·차원이 들어간다.** 서로 다른 모델의 벡터는 같은 공간이 아니라 코사인이 뜻을
    잃는데, 키가 원천 좌표뿐이면 모델을 바꿔도 기존 청크가 「이미 있음」으로 건너뛰어져 두 공간이
    한 표 안에 섞인다. 그리고 이 표는 이제 파이프라인만 읽는 것이 아니다 — 챗봇이 검색으로 같은
    벡터를 읽으므로, 어느 공간의 행인지가 레포를 가로지르는 계약이 된다. 키가 갈리면 모델 교체가
    곧 재임베딩이고, 옛 행은 정리 경로가 걷어 간다.

    기본값이 빈 값·0인 것은 호출부 없는 옛 경로(픽스처)를 깨지 않기 위해서다 — 그 경우 키는 종전
    형태로 떨어진다.
    """
    pieces = _split_within_cap(target.text, char_cap)
    space = {"model": model, "dim": dimension} if model else {}
    return [
        EmbeddingChunk(
            chunk_key=unit_key(
                "process",
                "embed",
                source=target.source_kind,
                id=target.source_id,
                ord=ordinal,
                **space,
            ),
            anime_id=0,  # 러너 컨텍스트가 채우지 않으므로 빌더에서 재바인딩(아래 build).
            source_kind=target.source_kind,
            source_id=target.source_id,
            max_episode_touched=target.max_episode_touched,
            ordinal=ordinal,
            text=piece,
            model="",
            dimension=0,
        )
        for ordinal, piece in enumerate(pieces)
    ]


def _split_within_cap(text: str, char_cap: int) -> list[str]:
    """텍스트를 상한 이내 조각으로 — 문장 경계 우선, 단일 문장 초과 시 하드 분할(결정적)."""
    if char_cap <= 0:
        msg = "char_cap은 양수여야 한다(잡 설정 결손 — 코드 기본값 금지)"
        raise ValueError(msg)
    if len(text) <= char_cap:
        return [text] if text else [""]
    pieces: list[str] = []
    buffer = ""
    for sentence in _sentences(text):
        if len(sentence) > char_cap:
            if buffer:
                pieces.append(buffer)
                buffer = ""
            pieces.extend(_hard_split(sentence, char_cap))
            continue
        candidate = f"{buffer} {sentence}".strip() if buffer else sentence
        if len(candidate) > char_cap:
            pieces.append(buffer)
            buffer = sentence
        else:
            buffer = candidate
    if buffer:
        pieces.append(buffer)
    return pieces


def _sentences(text: str) -> list[str]:
    """결정적 문장 분할 — 마침표 뒤 공백 기준(의미 단위 근사, 원문 언어 무관)."""
    out: list[str] = []
    current = ""
    for ch in text:
        current += ch
        if ch in ".!?" :
            out.append(current.strip())
            current = ""
    if current.strip():
        out.append(current.strip())
    return out or [text]


def _hard_split(text: str, char_cap: int) -> list[str]:
    return [text[i : i + char_cap] for i in range(0, len(text), char_cap)]


def as_of_n(chunks: Sequence[EmbeddingChunk], boundary_n: int) -> list[EmbeddingChunk]:
    """as-of-N 게이트 — `max_episode_touched ≤ N` 청크만(미래 청크 원천 차단, 경계값 포함).

    벡터 유사도 검색 앞단의 결정적 필터 — 유사도 단독으로 미래 청크가 노출되는 경로를 차단한다(스포일러
    경계는 회차 스탬프 상한·게이팅 회귀 금지).
    """
    return [c for c in chunks if c.max_episode_touched <= boundary_n]


@dataclass(frozen=True)
class CoverageReport:
    """임베딩 커버리지 판정(종료 조건) — 100% 미달 = 마커 + 경보(무경고 폴백 0)."""

    target_ids: frozenset[str]
    covered_ids: frozenset[str]

    @property
    def missing_ids(self) -> frozenset[str]:
        return self.target_ids - self.covered_ids

    @property
    def is_complete(self) -> bool:
        return not self.missing_ids

    @property
    def ratio(self) -> float:
        if not self.target_ids:
            return 1.0
        return len(self.covered_ids) / len(self.target_ids)


@dataclass(frozen=True)
class EmbeddingBuildResult:
    """임베딩 빌드 결과 — 신규 청크(쓰기 대상) + 커버리지 + 미커버 대상."""

    chunks: tuple[EmbeddingChunk, ...] = field(default_factory=tuple)
    coverage: CoverageReport | None = None
    uncovered_target_ids: frozenset[str] = frozenset()


def build_embeddings(
    *,
    anime_id: int,
    deltas: Sequence[DeltaRecord],
    recaps: Sequence[ReadingSummary],
    client: EmbeddingClient,
    model: str,
    dimension: int,
    char_cap: int,
    existing_keys: frozenset[str] = frozenset(),
) -> EmbeddingBuildResult:
    """대상(delta + recap)을 청킹·임베딩한다. 멱등(existing_keys 건너뜀)·커버리지 100% 판정.

    모델·차원은 잡 설정 주입값(코드 기본값 금지). 대상의 청크가 하나라도 임베딩되면 covered로
    친다(멱등 스킵 포함). 임베딩 클라이언트가 대상 텍스트에 벡터를 못 주면 그 대상은 uncovered(경보).
    """
    targets = [*delta_targets(deltas), *recap_targets(recaps)]
    target_ids = frozenset(t.source_id for t in targets)
    covered_ids: set[str] = set()
    written: list[EmbeddingChunk] = []
    uncovered: set[str] = set()

    for target in targets:
        planned = plan_chunks(target, char_cap=char_cap, model=model, dimension=dimension)
        pending = [c for c in planned if c.chunk_key not in existing_keys]
        vectors = client.embed([c.text for c in pending], model=model, dimension=dimension)
        if len(vectors) != len(pending):
            uncovered.add(target.source_id)  # 클라이언트 계약 위반 = 조용한 실패 금지(경보 대상).
            continue
        for chunk, vector in zip(pending, vectors, strict=True):
            written.append(
                EmbeddingChunk(
                    chunk_key=chunk.chunk_key,
                    anime_id=anime_id,
                    source_kind=chunk.source_kind,
                    source_id=chunk.source_id,
                    max_episode_touched=chunk.max_episode_touched,
                    ordinal=chunk.ordinal,
                    text=chunk.text,
                    model=model,
                    dimension=dimension,
                    vector=tuple(vector),
                )
            )
        # 대상의 전 planned 청크가 신규 산출 또는 기존 존재(멱등)로 채워졌으면 covered.
        covered_ids.add(target.source_id)

    coverage = CoverageReport(target_ids=target_ids, covered_ids=frozenset(covered_ids))
    return EmbeddingBuildResult(
        chunks=tuple(written),
        coverage=coverage,
        uncovered_target_ids=frozenset(uncovered) | coverage.missing_ids,
    )
