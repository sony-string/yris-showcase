"""delta 본문 정규화 해시 민팅 + 그 해시를 성분으로 갖는 파생 키(delta 단위 id).

두 층을 한 suite로 묶는다: 해시가 **본문에만** 반응하는가(민팅 규약)와, 그 해시가 하류 세 소비처
(자막 채점·process 임베딩·materialize fold)의 키에 **똑같이** 실리는가(파생 키 정합)다. 둘은 한
사고의 앞뒤다 — 해시가 옳아도 소비처마다 키가 갈리면 벡터 조인이 조용히 끊기고, 키가 같아도 해시가
본문 외 성분에 반응하면 재추출마다 파생물이 전량 무효화된다.
"""

from __future__ import annotations

import unicodedata

import pytest
from pipeline.extract.delta import DeltaFact, LineCitation, body_hash_for
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block, DeltaKind, Lane
from pipeline.store_bridge import (
    ExtractDeltaPort,
    MaterializeRepositoryBridge,
    ProcessRepositoryBridge,
    ProcessTables,
    delta_id_for,
)
from pipeline.subtitle.store_memory import InMemorySubtitleStore
from registry.store import InMemoryRegistryStore

_ANIME = 7
_ORDINAL = 3
_BLOCK = Block.EPISODE_SUMMARY
_FOLD_KEY = f"{_ANIME}:episode-summary:first-contact"


def _fact(payload: dict, *, fold_key: str = _FOLD_KEY, line: int = 1) -> DeltaFact:
    return DeltaFact(
        block=_BLOCK,
        kind=DeltaKind.NEW,
        fold_key=fold_key,
        payload=payload,
        citations=(LineCitation(line=line),),
    )


def _append(store: InMemoryDeltaStore, *facts: DeltaFact, provenance: str = "extracted"):
    return store.append_version(
        anime_id=_ANIME,
        episode_ordinal=_ORDINAL,
        block=_BLOCK,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=list(facts),
        provenance=provenance,
    )


def _body(text: str) -> dict:
    return {"summaryBase": [{"title": "첫 접촉", "description": text}]}


# ── 민팅 규약 ────────────────────────────────────────────────────────
def test_reextraction_of_the_same_body_mints_the_same_hash() -> None:
    """같은 본문 재추출 = 같은 해시. 하류 재계산 스킵이 살아 있는 근거다."""
    store = InMemoryDeltaStore()
    first = _append(store, _fact(_body("첫 접촉이 일어난다.")))
    second = _append(store, _fact(_body("첫 접촉이 일어난다.")))
    assert second.version == first.version + 1
    assert second.body_hash == first.body_hash


def test_reextraction_with_a_changed_body_mints_a_new_hash() -> None:
    store = InMemoryDeltaStore()
    first = _append(store, _fact(_body("첫 접촉이 일어난다.")))
    second = _append(store, _fact(_body("첫 접촉은 다음 화로 밀린다.")))
    assert second.body_hash != first.body_hash


def test_body_hash_ignores_citations_provenance_and_reasoning() -> None:
    """본문이 아닌 성분(인용 앵커·유래)이 해시를 흔들면 같은 본문 재추출도 전량 재계산이 된다."""
    store = InMemoryDeltaStore()
    text = "첫 접촉이 일어난다."
    first = _append(store, _fact(_body(text), line=1))
    second = _append(store, _fact(_body(text), line=9), provenance="enriched-manual")
    assert second.body_hash == first.body_hash


def test_body_hash_folds_decomposed_and_composed_hangul_into_one_value() -> None:
    """원천이 위키·자막이라 같은 글자가 결합/분해 표기로 온다 — 표기 차이는 본문 차이가 아니다."""
    composed = "첫 접촉"
    decomposed = unicodedata.normalize("NFD", composed)
    assert composed != decomposed
    assert body_hash_for([_fact(_body(composed))]) == body_hash_for([_fact(_body(decomposed))])


def test_body_hash_folds_decomposed_payload_keys_too() -> None:
    """키도 정규화 대상이다 — 표기만 다른 같은 필드가 다른 본문으로 읽히면 안 된다."""
    key = "설명"
    assert body_hash_for([_fact({key: "본문"})]) == body_hash_for(
        [_fact({unicodedata.normalize("NFD", key): "본문"})]
    )


def test_every_appended_version_carries_a_body_hash() -> None:
    """사실 0건 버전에도 값이 선다 — 빈 해시가 파생 키로 새면 서로 다른 본문이 키를 공유한다."""
    store = InMemoryDeltaStore()
    empty = _append(store)
    assert empty.body_hash
    assert empty.body_hash != _append(store, _fact(_body("사실 하나."))).body_hash


def test_facts_reordered_within_a_version_change_the_hash() -> None:
    """과잉 무효화(비용) 방향은 열어 둔다 — 반대 방향(바뀐 본문이 옛 해시 재사용)만 사고다."""
    left = _fact(_body("왼쪽"), fold_key=f"{_ANIME}:episode-summary:left")
    right = _fact(_body("오른쪽"), fold_key=f"{_ANIME}:episode-summary:right")
    assert body_hash_for([left, right]) != body_hash_for([right, left])


# ── 파생 키 ──────────────────────────────────────────────────────────
def test_delta_id_rejects_an_empty_body_hash() -> None:
    """해시 없는 키는 재추출 후에도 같은 값이라, 결손은 조용히 통과시키지 않는다."""
    with pytest.raises(ValueError, match="본문 해시"):
        delta_id_for(_ANIME, _ORDINAL, _BLOCK.value, _FOLD_KEY, "")


def _extract_port(store: InMemoryDeltaStore) -> ExtractDeltaPort:
    return ExtractDeltaPort(
        delta_store=store,
        registry=InMemoryRegistryStore(),
        ordinals=lambda _a: [_ORDINAL],
        blocks=(_BLOCK,),
    )


def test_same_body_reextraction_keeps_the_derived_delta_id() -> None:
    """재추출이 같은 본문을 내면 파생 키가 그대로다 — 임베딩·채점 재계산 스킵이 유지된다."""
    store = InMemoryDeltaStore()
    port = _extract_port(store)
    _append(store, _fact(_body("첫 접촉이 일어난다.")))
    before = [ref.delta_id for ref in port.deltas(_ANIME)]
    _append(store, _fact(_body("첫 접촉이 일어난다.")))
    assert [ref.delta_id for ref in port.deltas(_ANIME)] == before


def test_changed_body_reextraction_yields_a_new_derived_delta_id() -> None:
    """본문이 바뀌면 새 키다 — 재임베딩·재채점이 발화하는 유일한 신호다."""
    store = InMemoryDeltaStore()
    port = _extract_port(store)
    _append(store, _fact(_body("첫 접촉이 일어난다.")))
    before = [ref.delta_id for ref in port.deltas(_ANIME)]
    _append(store, _fact(_body("첫 접촉은 다음 화로 밀린다.")))
    after = [ref.delta_id for ref in port.deltas(_ANIME)]
    assert after != before
    assert len(after) == 1


def test_changed_body_key_stays_bound_to_the_chain_and_fold_key() -> None:
    """새 키여도 축은 그대로다 — 체인·fold 키까지 흔들리면 키가 아니라 난수가 된다."""
    store = InMemoryDeltaStore()
    version = _append(store, _fact(_body("첫 접촉이 일어난다.")))
    (ref,) = _extract_port(store).deltas(_ANIME)
    assert ref.delta_id == delta_id_for(
        _ANIME, _ORDINAL, _BLOCK.value, _FOLD_KEY, version.body_hash
    )


def test_every_consumer_bridge_derives_one_identical_delta_id() -> None:
    """세 소비처의 키가 한 값이어야 벡터 조인·채점 조회가 성립한다.

    임베딩 벡터는 process가 민팅한 키(`source_id`)로 적재되고 materialize가 자기 키로 조회한다.
    한쪽에만 버전 성분을 얹으면 조인이 **조용히** 끊겨 관련도가 순수 최근성으로 퇴화한다(예외도
    빈 결과도 남기지 않는다) — 그 형태를 여기서 막는다.
    """
    store = InMemoryDeltaStore()
    _append(store, _fact(_body("첫 접촉이 일어난다.")))
    registry = InMemoryRegistryStore()
    subtitle = InMemorySubtitleStore()
    process = ProcessRepositoryBridge(
        tables=ProcessTables(),
        delta_store=store,
        registry=registry,
        subtitle=subtitle,
        ordinals=lambda _a: [_ORDINAL],
        blocks=(_BLOCK,),
    )
    materialize = MaterializeRepositoryBridge(
        delta_store=store,
        registry=registry,
        collect=None,
        process=ProcessTables(),
        subtitle=subtitle,
        ordinals=lambda _a: [_ORDINAL],
        blocks=(_BLOCK,),
    )
    ids = {
        _extract_port(store).deltas(_ANIME)[0].delta_id,
        process.active_deltas(_ANIME)[0].delta_id,
        materialize.active_deltas(_ANIME, _BLOCK.value)[0].delta_id,
    }
    assert len(ids) == 1


def test_changed_body_forces_reembedding_and_retires_the_old_vector() -> None:
    """이 키 변경이 실제로 막는 것 — 옛 벡터가 새 본문의 관련도·검색에 그대로 쓰이는 경로.

    process 임베딩 경로를 그대로 흉내 낸다(대상 산출 → 이미 있는 청크 키는 스킵 → 유효 원천 밖 정리).
    본문이 바뀌었는데 키가 그대로면 `existing_keys`가 재계산을 삼키고 옛 벡터가 남는다.
    """
    from pipeline.process.embedding import build_embeddings

    from tests.support.process_builders import FakeEmbeddingClient

    store = InMemoryDeltaStore()
    tables = ProcessTables()
    bridge = ProcessRepositoryBridge(
        tables=tables,
        delta_store=store,
        registry=InMemoryRegistryStore(),
        ordinals=lambda _a: [_ORDINAL],
        blocks=(_BLOCK,),
    )

    def embed_round() -> None:
        deltas = bridge.active_deltas(_ANIME)
        result = build_embeddings(
            anime_id=_ANIME,
            deltas=deltas,
            recaps=[],
            client=FakeEmbeddingClient(),
            model="gemini-embedding-001",
            dimension=4,
            char_cap=1000,
            existing_keys=frozenset(bridge.existing_embedding_keys(_ANIME)),
        )
        for chunk in result.chunks:
            bridge.write_embedding(chunk)
        bridge.prune_embeddings(_ANIME, {d.delta_id for d in deltas})

    _append(store, _fact(_body("첫 접촉이 일어난다.")))
    embed_round()
    first = {c.source_id: c.vector for c in tables.embeddings_of(_ANIME)}

    _append(store, _fact(_body("첫 접촉은 다음 화로 밀린다. 훨씬 긴 본문이 되었다.")))
    embed_round()
    second = {c.source_id: c.vector for c in tables.embeddings_of(_ANIME)}

    assert len(first) == len(second) == 1  # 옛 청크는 정리된다(코퍼스 증식 0)
    assert set(first) != set(second)  # 새 본문 = 새 원천 id
    assert next(iter(second.values())) != next(iter(first.values()))  # 벡터가 실제로 다시 계산됐다
