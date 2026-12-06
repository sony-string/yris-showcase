"""위험 신호 6종 집계 결정적 테스트 — delta 유래·gate·격리·하네스 스탬프."""

from __future__ import annotations

from pipeline.materialize.models import (
    BLOCK_TIMELINE,
    GLOSSARY_LLM_GENERATED,
    PROV_ENRICHED_AUTO,
)
from pipeline.materialize.signals import aggregate_signals

from tests.support.materialize import delta, glossary, name_policy


def test_signal_forward_bleed_from_folded_delta_flag():
    """: signal_forward_bleed = fold된 delta 중 forward-bleed 플래그 있음(fold 시점 집계)."""
    folded = [
        delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1"),
        delta("d2", block=BLOCK_TIMELINE, n=3, fold_key="e2", forward_bleed=True),
    ]
    signals = aggregate_signals(folded)
    assert signals.signal_forward_bleed is True


def test_signal_enriched_auto_from_folded_provenance():
    """: signal_enriched_auto = fold된 delta 중 enriched-auto provenance 있음."""
    folded = [delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1", provenance=PROV_ENRICHED_AUTO)]
    signals = aggregate_signals(folded)
    assert signals.signal_enriched_auto is True


def test_signal_name_auto_from_auto_activated_policy():
    """: signal_name_auto = 뷰 엔티티에 이름 자동 활성 정책 있음(위험 신호 ④)."""
    folded = [delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1", entity_ids=("kaido",))]
    policy = [name_policy("kaido", "카이도", reveal_start=1, auto_activated=True)]
    signals = aggregate_signals(folded, policy_rows=policy)
    assert signals.signal_name_auto is True


def test_signal_name_auto_from_out_of_registry_auto_activated_surface():
    """ 회귀: 표면 밖(레지스트리 밖) 자동 활성 이름이 delta 콘텐츠에 등장하면 signal_name_auto.

    auto_activated 이름의 name_key는 표면 문자열이라 entity_ids에 없다 — 콘텐츠 대조로 잡아야
    검수 라우팅이 누락되지 않는다(과검수 fail-safe).
    """
    folded = [delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1", text="그리고 Im 님이 언급된다")]
    policy = [name_policy("Im", "Im", reveal_start=None, auto_activated=True)]  # 표면 밖·sentinel
    signals = aggregate_signals(folded, policy_rows=policy)
    assert signals.signal_name_auto is True


def test_signal_name_auto_absent_when_auto_activated_surface_not_in_content():
    """표면 밖 자동 활성 이름이 뷰 콘텐츠에 없으면 signal_name_auto 미발화(무관 뷰 오검수 방지)."""
    folded = [delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1", text="루피가 항해한다")]
    policy = [name_policy("Im", "Im", reveal_start=None, auto_activated=True)]
    signals = aggregate_signals(folded, policy_rows=policy)
    assert signals.signal_name_auto is False


def test_signal_name_auto_from_llm_generated_glossary():
    """: signal_name_auto = 뷰 엔티티에 글로서리 LLM-표기 있음(위험 신호 ④ 후반)."""
    folded = [delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1", entity_ids=("term",))]
    gloss = [glossary("term", "Haki", display_ko="패기", provenance=GLOSSARY_LLM_GENERATED)]
    signals = aggregate_signals(folded, glossary_rows=gloss)
    assert signals.signal_name_auto is True


def test_signal_masking_fallback_from_gate2():
    """: signal_masking_fallback = gate② 마스킹 폴백 발생 시(발생 단계 스탬프)."""
    folded = [delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1")]
    signals = aggregate_signals(folded, masking_fallback=True)
    assert signals.signal_masking_fallback is True


def test_signal_isolation_from_projection_failure():
    """: signal_isolation = projection/검증 불통과 시(발생 단계 스탬프)."""
    folded = [delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1")]
    signals = aggregate_signals(folded, isolation=True)
    assert signals.signal_isolation is True


def test_signal_harness_from_folded_delta_marker():
    """: signal_harness = fold 시점 delta 하네스 마커(needs-human·k_reached) 집계."""
    folded = [delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1", harness_needs_human=True)]
    signals = aggregate_signals(folded)
    assert signals.signal_harness is True


def test_signal_harness_from_view_layer_needs_human():
    """signal_harness = 뷰층 하네스 산출(needs-human) 합성."""
    folded = [delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1")]
    signals = aggregate_signals(folded, harness_needs_human=True)
    assert signals.signal_harness is True


def test_clean_view_has_no_signals():
    """위험 신호 6종 전부 False = clean(회차 일괄 승인 대상)."""
    folded = [delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1")]
    signals = aggregate_signals(folded)
    assert signals.is_clean is True
    assert all(v is False for v in vars(signals).values())
