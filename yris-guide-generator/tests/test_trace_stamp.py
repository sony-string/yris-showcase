"""산출 행의 생성 런 스탬프 — 뷰·delta 버전이 자기를 쓴 런의 trace_id를 들고 남는다.

대상: 쓰기 지점(뷰 = 저장 슬롯 `write_view`, delta = `append_version`)의 런 채널 읽기. 스탬프는
저장소가 찍는다 — 산출 로직(물질화·추출)은 관측 id를 모르고, 그래서 LLM 콜사이트 관통 배선도 없다.
실 스키마 왕복은 `-m pg` 적합성 스위트가 본다.
"""

from __future__ import annotations

import pytest
from observability.trace import set_current_run_trace
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block, DeltaKind, Lane
from pipeline.materialize.models import (
    BLOCK_EPISODE_SUMMARY,
    LANG_EN,
    MaterializedView,
    ViewKey,
    ViewStatus,
)
from pipeline.store_bridge import InMemoryViewStore

_ANIME = 42
_TRACE = "run-11111111-2222-3333-4444-555555555555"
_OTHER_TRACE = "run-99999999-8888-7777-6666-555555555555"


@pytest.fixture(autouse=True)
def _clean_run_channel():
    """런 채널은 프로세스 전역이라 케이스마다 해제한다(다음 스위트로 새지 않게)."""
    set_current_run_trace(None)
    yield
    set_current_run_trace(None)


def _view(*, trace_id: str | None = None) -> MaterializedView:
    return MaterializedView(
        key=ViewKey(
            anime_id=_ANIME, boundary_n=1, lang=LANG_EN, block_type=BLOCK_EPISODE_SUMMARY
        ),
        status=ViewStatus.DRAFT.value,
        input_hash="h1",
        generated_trace_id=trace_id,
    )


def _append(store: InMemoryDeltaStore):
    from pipeline.extract.delta import DeltaFact, LineCitation

    return store.append_version(
        anime_id=_ANIME,
        episode_ordinal=1,
        block=Block.EPISODE_SUMMARY,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=(
            DeltaFact(
                block=Block.EPISODE_SUMMARY,
                kind=DeltaKind.NEW,
                fold_key=f"{_ANIME}:character:sukuna",
                payload={"synopsisText": "Sukuna speaks."},
                citations=(LineCitation(line=1),),
            ),
        ),
    )


def test_view_write_stamps_the_current_run_trace() -> None:
    set_current_run_trace(_TRACE)
    store = InMemoryViewStore()
    store.write_view(_view())

    stored = store.get_view(_view().key)
    assert stored.generated_trace_id == _TRACE


def test_view_write_without_a_run_channel_leaves_the_stamp_untouched() -> None:
    """채널 밖 쓰기(단발 스크립트·테스트)는 없는 런을 지어내지 않는다 — 값은 그대로."""
    store = InMemoryViewStore()
    store.write_view(_view())
    assert store.get_view(_view().key).generated_trace_id is None


def test_view_rewrite_in_a_new_run_moves_the_stamp_to_the_last_writer() -> None:
    """스탬프는 **마지막 쓰기 런** — 재물질화한 행은 자기를 다시 만든 런을 가리킨다."""
    store = InMemoryViewStore()
    set_current_run_trace(_TRACE)
    store.write_view(_view())
    set_current_run_trace(_OTHER_TRACE)
    store.write_view(_view())

    assert store.get_view(_view().key).generated_trace_id == _OTHER_TRACE


def test_delta_version_append_stamps_the_current_run_trace() -> None:
    set_current_run_trace(_TRACE)
    version = _append(InMemoryDeltaStore())
    assert version.generated_trace_id == _TRACE


def test_delta_version_append_without_a_run_channel_stamps_none() -> None:
    version = _append(InMemoryDeltaStore())
    assert version.generated_trace_id is None


def test_each_delta_version_of_a_chain_keeps_the_run_that_appended_it() -> None:
    """append-only라 버전마다 자기 런이 남는다 — 재추출 이력이 행 자체로 읽힌다."""
    store = InMemoryDeltaStore()
    set_current_run_trace(_TRACE)
    _append(store)
    set_current_run_trace(_OTHER_TRACE)
    _append(store)

    chain = store.all_versions(_ANIME, 1, Block.EPISODE_SUMMARY)
    assert [v.generated_trace_id for v in chain] == [_TRACE, _OTHER_TRACE]
