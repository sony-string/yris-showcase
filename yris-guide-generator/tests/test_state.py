"""수집 상태 영속 + 재수집 워크리스트 + 멱등 + source_chunk 덮어쓰기 + 빈-plot 임계.

케이스 19(빈-plot 임계 초과)·26(재수집 멱등 스킵)·27(재수집 변경 → 덮어쓰기+재추출). 멱등·조용한 성공 금지 축.
"""

from __future__ import annotations

from adapters.base import Provenance
from pipeline.collect.settings import INITIAL_EMPTY_PLOT_RATIO
from pipeline.collect.state import (
    empty_plot_verdict,
    recollection_worklist,
    record_collection,
)
from pipeline.collect.store import (
    ChunkWriteOutcome,
    CollectionStatus,
    InMemoryCollectStore,
    SourceChunk,
)


def _chunk(anime_id: int, ordinal: int, revision: str, text: str = "sanitized") -> SourceChunk:
    return SourceChunk(
        anime_id=anime_id,
        episode_ordinal=ordinal,
        source_revision=revision,
        sanitized_text=text,
        anchors=(1,),
        dropped_markers=(),
        provenance=Provenance("fandom", revision),
    )


def test_write_source_chunk_skips_when_revision_unchanged() -> None:
    """케이스 26 — 원본 리비전 무변경 회차 재실행 → 멱등 스킵(중복 산출 0)."""
    store = InMemoryCollectStore()
    assert store.write_source_chunk(_chunk(101, 12, "rev-A")) == ChunkWriteOutcome.WRITTEN
    assert store.write_source_chunk(_chunk(101, 12, "rev-A")) == ChunkWriteOutcome.SKIPPED
    chunk = store.get_source_chunk(101, 12)
    assert chunk is not None
    assert not chunk.needs_reextract  # 무변경 → 재추출 표시 안 함


def test_write_source_chunk_overwrites_and_marks_reextract_on_revision_change() -> None:
    """케이스 27 — 위키 원본 리비전 변경 → source_chunk 덮어쓰기 + 그 회차 재추출 표시."""
    store = InMemoryCollectStore()
    store.write_source_chunk(_chunk(101, 12, "rev-A", text="old"))
    outcome = store.write_source_chunk(_chunk(101, 12, "rev-B", text="new"))
    assert outcome == ChunkWriteOutcome.OVERWRITTEN
    chunk = store.get_source_chunk(101, 12)
    assert chunk is not None
    assert chunk.source_revision == "rev-B"  # 최신본으로 덮어쓰기(비버전)
    assert chunk.sanitized_text == "new"
    assert chunk.needs_reextract  # 재추출 대상 표시


def test_has_source_chunk_is_content_addressed_by_revision() -> None:
    """멱등 존재 검사 — content-addressed by (anime, ordinal, revision). 리비전 다르면 존재 아님."""
    store = InMemoryCollectStore()
    store.write_source_chunk(_chunk(101, 12, "rev-A"))
    assert store.has_source_chunk(101, 12, "rev-A")
    assert not store.has_source_chunk(101, 12, "rev-B")  # 다른 리비전 = 미존재(재수집 필요)


def test_recollection_worklist_lists_failed_and_empty_plot_ascending() -> None:
    """재수집 워크리스트 — failed·empty_plot 회차의 ordinal 오름차순(결정적, 조용한 성공 금지)."""
    store = InMemoryCollectStore()
    record_collection(store, anime_id=101, ordinal=5, status=CollectionStatus.SUCCESS)
    record_collection(store, anime_id=101, ordinal=3, status=CollectionStatus.FAILED)
    record_collection(store, anime_id=101, ordinal=7, status=CollectionStatus.EMPTY_PLOT)
    assert recollection_worklist(store, 101) == [3, 7]  # success(5) 제외


def test_empty_plot_verdict_fails_run_when_ratio_exceeds_threshold() -> None:
    """케이스 19 — 빈-plot 비율이 임계를 초과하면 런 실패(프로파일 오학습 의심)."""
    store = InMemoryCollectStore()
    record_collection(store, anime_id=101, ordinal=1, status=CollectionStatus.SUCCESS)
    record_collection(store, anime_id=101, ordinal=2, status=CollectionStatus.EMPTY_PLOT)
    record_collection(store, anime_id=101, ordinal=3, status=CollectionStatus.EMPTY_PLOT)
    verdict = empty_plot_verdict(store, 101, threshold=0.5)  # 2/3 ≈ 0.667 > 0.5
    assert verdict.exceeded
    assert round(verdict.ratio, 3) == 0.667


def test_empty_plot_verdict_leaves_excluded_episodes_out_of_both_counts() -> None:
    """자막 원천 회차는 분자·분모에서 함께 빠진다 — 분자에서만 빼면 비율이 거꾸로 희석된다.

    위키 원천 1(성공)·1(빈) + 자막 원천 2(빈): 전부 세면 3/4, 분자만 빼면 1/4, 둘 다 빼면 1/2.
    """
    store = InMemoryCollectStore()
    record_collection(store, anime_id=101, ordinal=1, status=CollectionStatus.SUCCESS)
    record_collection(store, anime_id=101, ordinal=2, status=CollectionStatus.EMPTY_PLOT)
    record_collection(store, anime_id=101, ordinal=3, status=CollectionStatus.EMPTY_PLOT)
    record_collection(store, anime_id=101, ordinal=4, status=CollectionStatus.EMPTY_PLOT)
    verdict = empty_plot_verdict(store, 101, threshold=0.4, excluded=frozenset({3, 4}))
    assert (verdict.total, verdict.empty) == (2, 1)
    assert verdict.ratio == 0.5
    assert verdict.exceeded


def test_empty_plot_verdict_passes_when_ratio_within_threshold() -> None:
    """케이스 19(반대 경계) — 빈-plot 비율이 임계 이하면 종료 조건 충족."""
    store = InMemoryCollectStore()
    for ordinal in (1, 2, 3, 4):
        record_collection(store, anime_id=101, ordinal=ordinal, status=CollectionStatus.SUCCESS)
    record_collection(store, anime_id=101, ordinal=5, status=CollectionStatus.EMPTY_PLOT)
    verdict = empty_plot_verdict(store, 101, threshold=INITIAL_EMPTY_PLOT_RATIO)  # 1/5 = 0.2 ≤ 0.2
    assert not verdict.exceeded
