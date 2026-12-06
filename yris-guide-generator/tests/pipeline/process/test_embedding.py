"""임베딩 — as-of-N 게이트·커버리지·청킹·멱등.

전부 결정적 규칙(하 층). 실 임베딩 0(FakeEmbeddingClient).
"""

from __future__ import annotations

from pipeline.process.embedding import (
    SOURCE_COMPACTED,
    SOURCE_DELTA,
    as_of_n,
    build_embeddings,
    delta_targets,
    plan_chunks,
    recap_embed_source_id,
)
from pipeline.process.models import ReadingSummary, SummaryKind

from tests.support.process_builders import FakeEmbeddingClient, make_delta

MODEL = "gemini-embedding-001"
DIM = 3072


def test_as_of_n_gate_blocks_future_chunks_at_boundary() -> None:
    # max_episode_touched > N 청크는 검색에서 원천 차단(경계값 N은 포함).
    deltas = [make_delta("d1", n=3), make_delta("d2", n=5), make_delta("d3", n=8)]
    result = build_embeddings(
        anime_id=42, deltas=deltas, recaps=[], client=FakeEmbeddingClient(),
        model=MODEL, dimension=DIM, char_cap=1000,
    )
    gated = as_of_n(result.chunks, boundary_n=5)
    touched = sorted(c.max_episode_touched for c in gated)
    assert touched == [3, 5]  # n=8 차단, n=5 경계 포함(≤ N)


def test_delta_targets_exclude_empty_prose_deltas() -> None:
    # — 임베딩 대상 = 프로즈 보유 delta만. 빈 프로즈(데이터-only payload·빈칸 허용분)는 코퍼스
    # 가치가 없고, 실 임베딩 API는 빈 문자열에 400을 돌려줘 배치 전체를 죽인다(5화 스모크 실측).
    deltas = [
        make_delta("d1", text="alpha", n=1),
        make_delta("d2", text="", n=2),
        make_delta("d3", text="   ", n=3),
    ]
    targets = delta_targets(deltas)
    assert [t.source_id for t in targets] == ["d1"]


def test_build_embeddings_flags_coverage_gap_without_silent_fallback() -> None:
    # 대상 일부 임베딩 실패 → uncovered 집계(무경고 폴백 0, 마커+경보 대상).
    deltas = [make_delta("d1", text="alpha", n=1), make_delta("d2", text="beta", n=2)]
    client = FakeEmbeddingClient(fail_texts=frozenset({"beta"}))
    result = build_embeddings(
        anime_id=42, deltas=deltas, recaps=[], client=client,
        model=MODEL, dimension=DIM, char_cap=1000,
    )
    assert result.coverage is not None
    assert result.coverage.is_complete is False
    assert result.uncovered_target_ids == frozenset({"d2"})


def test_build_embeddings_full_coverage_when_all_targets_embedded() -> None:
    deltas = [make_delta("d1", text="alpha", n=1), make_delta("d2", text="beta", n=2)]
    result = build_embeddings(
        anime_id=42, deltas=deltas, recaps=[], client=FakeEmbeddingClient(),
        model=MODEL, dimension=DIM, char_cap=1000,
    )
    assert result.coverage is not None
    assert result.coverage.is_complete is True
    assert result.coverage.ratio == 1.0


def test_plan_chunks_keeps_semantic_unit_when_within_cap() -> None:
    # 전제: 상한 이내면 통짜 1청크(불필요 분할 없음).
    (target,) = delta_targets([make_delta("d1", text="Short fact.", n=1)])
    chunks = plan_chunks(target, char_cap=1000)
    assert len(chunks) == 1
    assert chunks[0].ordinal == 0


def test_plan_chunks_splits_only_over_cap_keeping_tail_searchable() -> None:
    # 상한 초과 유닛만 분할 — 후반부(tail)도 별도 청크로 인덱싱(검색 가능).
    text = "First sentence here. Second sentence here. Third sentence tail here."
    (target,) = delta_targets([make_delta("d1", text=text, n=4)])
    chunks = plan_chunks(target, char_cap=30)
    assert len(chunks) >= 2
    assert [c.ordinal for c in chunks] == list(range(len(chunks)))
    # 후반부 문장이 마지막 청크에 실린다(잘려나가지 않음).
    assert "tail" in chunks[-1].text
    # 각 청크는 상한 이내(하드 분할 백스톱 포함).
    assert all(len(c.text) <= 30 for c in chunks)
    # 분할돼도 as-of-N 스탬프는 원 delta 회차 유지(회차 좌표는 코드 스탬프).
    assert all(c.max_episode_touched == 4 for c in chunks)


def test_build_embeddings_is_idempotent_on_existing_keys() -> None:
    # 멱등(내용 주소 식별자): 이미 임베딩된 청크 키는 건너뛴다(이중 산출 0).
    deltas = [make_delta("d1", text="alpha", n=1)]
    first = build_embeddings(
        anime_id=42, deltas=deltas, recaps=[], client=FakeEmbeddingClient(),
        model=MODEL, dimension=DIM, char_cap=1000,
    )
    existing = frozenset(c.chunk_key for c in first.chunks)
    second = build_embeddings(
        anime_id=42, deltas=deltas, recaps=[], client=FakeEmbeddingClient(),
        model=MODEL, dimension=DIM, char_cap=1000, existing_keys=existing,
    )
    assert second.chunks == ()  # 재산출 0
    assert second.coverage is not None
    assert second.coverage.is_complete is True  # 멱등 스킵분도 covered


def test_recap_embed_source_id_changes_with_version() -> None:
    # recap 내용 변화(버전) → 새 임베딩 원천 id → 재임베딩(창 키만으로는 스테일).
    v1 = ReadingSummary(
        summary_key="recap:42:window:1-12", anime_id=42, kind=SummaryKind.RECAP,
        unit_id="window:1-12", boundary_n=12, text="v1", version="hashA",
    )
    v2 = ReadingSummary(
        summary_key="recap:42:window:1-12", anime_id=42, kind=SummaryKind.RECAP,
        unit_id="window:1-12", boundary_n=12, text="v2", version="hashB",
    )
    assert recap_embed_source_id(v1) != recap_embed_source_id(v2)  # 창 키 같아도 버전 다르면 갈림


def test_build_embeddings_targets_delta_and_compacted_memory() -> None:
    # 대상 = delta + compacted memory(recap) 두 종.
    deltas = [make_delta("d1", text="alpha", n=1)]
    recap = ReadingSummary(
        summary_key="recap-1", anime_id=42, kind=SummaryKind.RECAP,
        unit_id="arc-1", boundary_n=6, text="recap prose",
    )
    result = build_embeddings(
        anime_id=42, deltas=deltas, recaps=[recap], client=FakeEmbeddingClient(),
        model=MODEL, dimension=DIM, char_cap=1000,
    )
    kinds = {c.source_kind for c in result.chunks}
    assert kinds == {SOURCE_DELTA, SOURCE_COMPACTED}
    # 임베딩 벡터는 잡 설정 주입 차원(코드 기본값 금지).
    assert all(len(c.vector or ()) == DIM for c in result.chunks)
    assert all(c.model == MODEL for c in result.chunks)


def test_chunk_keys_carry_the_model_and_dimension_so_a_switch_reembeds():
    """서로 다른 모델의 벡터는 같은 공간이 아니라 코사인이 뜻을 잃는다.

    키가 원천 좌표뿐이면 모델을 바꿔도 기존 청크가 「이미 있음」으로 건너뛰어져 두 공간이 한 표
    안에 섞인다. 게다가 이 표는 이제 파이프라인만 읽지 않는다 — 챗봇이 검색으로 같은 벡터를
    읽으므로 어느 공간의 행인지가 레포를 가로지르는 계약이다.
    """
    (target,) = delta_targets([make_delta("d1", text="He sails.", n=1)])

    gemini = plan_chunks(target, char_cap=1000, model="gemini-embedding-001", dimension=3072)
    openai = plan_chunks(target, char_cap=1000, model="text-embedding-3-large", dimension=3072)
    narrowed = plan_chunks(target, char_cap=1000, model="text-embedding-3-large", dimension=1536)

    keys = {gemini[0].chunk_key, openai[0].chunk_key, narrowed[0].chunk_key}
    assert len(keys) == 3  # 모델이 갈려도 차원이 갈려도 다른 키다
