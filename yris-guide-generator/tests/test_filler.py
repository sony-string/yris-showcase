"""필러 목록 2채널 자동 확정 + 스탬프 + 큐 신호. 캐논성 판정에 LLM·season 미사용.

케이스 12(2채널 일치 자동 확정)·13(불일치 큐)·15(season 이상값 ≠ 필러)·16(양 채널 무신호).
케이스 14(재귀 순회)는 test_fandom.py..
"""

from __future__ import annotations

import inspect

from pipeline.collect.filler import (
    CLASS_CANON,
    CLASS_FILLER,
    PROVENANCE_AUTO,
    SIGNAL_MISMATCH,
    ChannelSignals,
    build_filler_list,
    stamp_axis,
)
from pipeline.collect.types import AxisEntry, Provenance


def test_filler_two_channel_agreement_auto_confirms_with_arc_id() -> None:
    """케이스 12 — 카테고리 ∩ 인포박스 일치(실버마인 747~750) → filler 자동 확정(auto) + arc_id 스탬프."""
    silvermine = frozenset({747, 748, 749, 750})
    signals = ChannelSignals(category=silvermine, infobox=silvermine)
    result = build_filler_list(range(745, 752), signals)
    for ordinal in (747, 748, 749, 750):
        verdict = result.by_ordinal[ordinal]
        assert verdict.classification == CLASS_FILLER
        assert verdict.provenance == PROVENANCE_AUTO
        assert verdict.filler_arc_id == "filler-arc-747-750"  # 연속 구간 = 한 아크
        assert not verdict.queued
    assert result.by_ordinal[746].classification == CLASS_CANON  # 신호 밖은 canon


def test_filler_channel_disagreement_queues_with_canon_prefill() -> None:
    """케이스 13 — 한쪽만 신호(불일치)면 어드민 큐(비차단) + 기본 canon 선입."""
    signals = ChannelSignals(category=frozenset({500}), infobox=frozenset())  # 카테고리만 신호
    result = build_filler_list([499, 500, 501], signals)
    verdict = result.by_ordinal[500]
    assert verdict.classification == CLASS_CANON  # canon 선입(태깅 시 자동 재분류로 흡수)
    assert verdict.queued
    assert verdict.queue_signal == SIGNAL_MISMATCH


def test_filler_classification_ignores_season_anomaly() -> None:
    """케이스 15 — season 이상값은 필러 탐지기가 아니다. 채널 미신호 회차는 season 무관하게 canon."""
    # build_filler_list는 season을 인자로 받지 않는다(구조적 배제) — 판정 입력에 season 경로 0.
    params = inspect.signature(build_filler_list).parameters
    assert "season" not in params

    # 채널이 지목한 회차(780)는 필러, 지목 안 한 회차는 season 이상값이어도 canon.
    signals = ChannelSignals(category=frozenset({780}), infobox=frozenset({780}))
    result = build_filler_list([779, 780, 781], signals)
    assert result.by_ordinal[780].classification == CLASS_FILLER  # 채널 일치 → 필러(season=18 정상 무관)
    assert result.by_ordinal[779].classification == CLASS_CANON  # season 이상값이어도 채널 무신호 = canon


def test_filler_both_channels_silent_auto_confirms_no_filler_with_marker() -> None:
    """케이스 16 — 양 채널 무신호면 '필러 없음' 자동 확정 + 마커(조용한 무판정 금지)."""
    signals = ChannelSignals(category=frozenset(), infobox=frozenset())
    result = build_filler_list([1, 2, 3], signals)
    assert result.no_filler
    assert result.marker == "no_filler_confirmed"
    assert all(v.classification == CLASS_CANON for v in result.verdicts)


def test_filler_singleton_crossover_gets_one_episode_arc() -> None:
    """필러 구간 경계 — 단발 크로스오버는 1회차 구간(연속 아님 → 별개 아크)."""
    signals = ChannelSignals(category=frozenset({407, 780}), infobox=frozenset({407, 780}))
    result = build_filler_list([407, 780], signals)
    assert result.by_ordinal[407].filler_arc_id == "filler-arc-407-407"
    assert result.by_ordinal[780].filler_arc_id == "filler-arc-780-780"


def test_stamp_axis_propagates_classification_and_arc_to_entries() -> None:
    """스탬프 — 확정 목록만 읽어 축 엔트리에 canon|filler·filler_arc_id 결정적 전파(delta 상속 근거)."""
    prov = Provenance("fandom", "r1")
    entries = (
        AxisEntry(ordinal=746, season=None, in_season_no=None, title="Ep 746", provenance=prov),
        AxisEntry(ordinal=747, season=None, in_season_no=None, title="Ep 747", provenance=prov),
    )
    signals = ChannelSignals(category=frozenset({747}), infobox=frozenset({747}))
    filler_list = build_filler_list([746, 747], signals)
    stamped = stamp_axis(entries, filler_list)
    by_ordinal = {e.ordinal: e for e in stamped}
    assert by_ordinal[746].classification == CLASS_CANON
    assert by_ordinal[747].classification == CLASS_FILLER
    assert by_ordinal[747].filler_arc_id == "filler-arc-747-747"
