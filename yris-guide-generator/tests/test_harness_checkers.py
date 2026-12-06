"""결정적 검사기 —(자기완결성·근접 중복 등 결정적 검사 → criterion finding, LLM 무관여).

대상: `harness.checkers`. 이 검사분은 LLM을 받지 않는 순수 함수다(결정적 검사기).
"""

from __future__ import annotations

import pytest
from harness.checkers import (
    ScoringCard,
    parse_cards,
    run_deterministic_checks,
)
from harness.vocab import DeltaCriterion, Layer, Mode, ViewCriterion

from tests.support.harness_builders import batch, card

_DUP = "The guild leader hands Reg a sealed contract at the northern gate."


def test_run_deterministic_checks_self_containment_violation_yields_finding() -> None:
    cards = parse_cards(
        Layer.DELTA,
        Mode.PER_CARD,
        batch(card("k1", "Reg confronts Sable.", entity_refs=["sable"], resolvable_refs=[])),
    )
    findings = run_deterministic_checks(Layer.DELTA, cards)
    criteria = {f.criterion for f in findings}
    assert DeltaCriterion.SELF_CONTAINMENT.value in criteria


def test_run_deterministic_checks_resolvable_reference_yields_no_self_containment() -> None:
    cards = parse_cards(
        Layer.DELTA,
        Mode.PER_CARD,
        batch(card("k1", "Reg confronts Sable.", entity_refs=["sable"], resolvable_refs=["sable"])),
    )
    findings = run_deterministic_checks(Layer.DELTA, cards)
    criteria = {f.criterion for f in findings}
    assert DeltaCriterion.SELF_CONTAINMENT.value not in criteria


def test_run_deterministic_checks_near_duplicate_batch_flags_second_card() -> None:
    cards = parse_cards(Layer.DELTA, Mode.PER_CARD, batch(card("k1", _DUP), card("k2", _DUP)))
    findings = run_deterministic_checks(Layer.DELTA, cards)
    near = [f for f in findings if f.criterion == DeltaCriterion.NEAR_DUPLICATE.value]
    assert len(near) == 1
    assert near[0].target == "k2"


def test_check_empty_value_flags_blank_content() -> None:
    cards = parse_cards(Layer.DELTA, Mode.PER_CARD, batch(card("k1", "   ")))
    findings = run_deterministic_checks(Layer.DELTA, cards)
    assert any(f.criterion == DeltaCriterion.EMPTY_VALUE.value for f in findings)


@pytest.mark.parametrize(
    "content",
    ["TODO fill later", "value is TBD", "placeholder text", "N/A"],
    ids=["todo", "tbd", "placeholder", "na"],
)
def test_check_placeholder_flags_incomplete_token(content: str) -> None:
    cards = parse_cards(Layer.DELTA, Mode.PER_CARD, batch(card("k1", content)))
    findings = run_deterministic_checks(Layer.DELTA, cards)
    assert any(f.criterion == DeltaCriterion.PLACEHOLDER.value for f in findings)


def test_check_closed_vocab_flags_value_outside_allowed_set() -> None:
    cards = parse_cards(
        Layer.DELTA,
        Mode.PER_CARD,
        batch(
            card(
                "k1",
                "Reg wins the duel.",
                enum_fields={"outcome": "exploded"},
                allowed_vocab={"outcome": ["win", "loss", "draw"]},
            )
        ),
    )
    findings = run_deterministic_checks(Layer.DELTA, cards)
    assert any(f.criterion == DeltaCriterion.CLOSED_VOCAB.value for f in findings)


def test_check_closed_vocab_allows_value_inside_allowed_set() -> None:
    cards = parse_cards(
        Layer.DELTA,
        Mode.PER_CARD,
        batch(
            card(
                "k1",
                "Reg wins the duel.",
                enum_fields={"outcome": "win"},
                allowed_vocab={"outcome": ["win", "loss", "draw"]},
            )
        ),
    )
    findings = run_deterministic_checks(Layer.DELTA, cards)
    assert not any(f.criterion == DeltaCriterion.CLOSED_VOCAB.value for f in findings)


def test_run_deterministic_checks_view_duplicate_section_flags_assembly_consistency() -> None:
    cards = [ScoringCard(key="s1", content="a"), ScoringCard(key="s1", content="b")]
    findings = run_deterministic_checks(Layer.VIEW, cards)
    assert any(f.criterion == ViewCriterion.ASSEMBLY_CONSISTENCY.value for f in findings)


def test_self_containment_skipped_when_resolvable_universe_undeclared() -> None:
    # enrich 형태({key,payload with entity_refs, resolvable_refs 미선언}) — 판정 스킵(오탐 방지).
    target = {"key": "d-42", "payload": {"content": "Reg confronts Sable.", "entity_refs": ["sable"]}}
    cards = parse_cards(Layer.DELTA, Mode.PER_CARD, target)
    findings = run_deterministic_checks(Layer.DELTA, cards)
    assert not any(f.criterion == DeltaCriterion.SELF_CONTAINMENT.value for f in findings)


def test_placeholder_does_not_flag_proper_noun_containing_token() -> None:
    # 부분 문자열 매칭이면 'xxxHOLiC'에 'xxx' 오매칭 — whole-word 매칭으로 방지(적대 검토 confirmed).
    cards = parse_cards(Layer.DELTA, Mode.PER_CARD, batch(card("k1", "The series xxxHOLiC airs.")))
    findings = run_deterministic_checks(Layer.DELTA, cards)
    assert not any(f.criterion == DeltaCriterion.PLACEHOLDER.value for f in findings)


def test_language_purity_flags_hangul_in_en_declared_content() -> None:
    # 실측 시드: en 시즌 요약 본문 선두에 한국어 편집 라벨이 유입됐다 — 숨김이 아니라 지적 신호.
    cards = [ScoringCard(key="v1", content="[갱신된 요약]\nThe crew sets sail.", lang="en")]
    findings = run_deterministic_checks(Layer.VIEW, cards)
    hits = [f for f in findings if f.criterion == ViewCriterion.LANGUAGE_PURITY.value]
    assert len(hits) == 1
    assert hits[0].target == "v1"
    assert "갱신된" in hits[0].reason


def test_language_purity_passes_pure_en_content() -> None:
    cards = [ScoringCard(key="v1", content="The crew sets sail for the Grand Line.", lang="en")]
    findings = run_deterministic_checks(Layer.VIEW, cards)
    assert not any(f.criterion == ViewCriterion.LANGUAGE_PURITY.value for f in findings)


def test_language_purity_skipped_when_lang_undeclared() -> None:
    # lang 미선언 = 판정 스킵(resolvable_refs 미선언 스킵과 같은 오탐 방지 축).
    cards = [ScoringCard(key="v1", content="[갱신된 요약] The crew sets sail.")]
    findings = run_deterministic_checks(Layer.VIEW, cards)
    assert not any(f.criterion == ViewCriterion.LANGUAGE_PURITY.value for f in findings)


def test_language_purity_skipped_for_ko_declared_content() -> None:
    # ko 본문의 라틴 혼입은 정상 표기(작품명 등)가 흔하다 — en 방향만 결정적.
    cards = [ScoringCard(key="v1", content="루피가 AniList 표기와 함께 출항한다.", lang="ko")]
    findings = run_deterministic_checks(Layer.VIEW, cards)
    assert not any(f.criterion == ViewCriterion.LANGUAGE_PURITY.value for f in findings)


def test_language_purity_delta_layer_uses_delta_criterion() -> None:
    cards = parse_cards(
        Layer.DELTA, Mode.PER_CARD, batch(card("d1", "Koby trains hard. 참고: 나중에 갱신", lang="en"))
    )
    findings = run_deterministic_checks(Layer.DELTA, cards)
    assert any(f.criterion == DeltaCriterion.LANGUAGE_PURITY.value for f in findings)


# ── 자기참조 비문 ────────────────────────────────────────────────────
def test_run_deterministic_checks_self_referential_passive_yields_finding() -> None:
    """실측 — 추론보드 delta에 "Zoro is freed by Zoro…"가 남았다. 주제에도 맞고 구체적이기까지 해서
    종전 축 여덟 개를 전부 통과했다(뷰층은 en 2판만 잡고 ko는 통과 — 번역은 원문에 충실했다)."""
    content = "Zoro is freed by Zoro using his returned swords, repels the Marines."
    cards = parse_cards(Layer.DELTA, Mode.PER_CARD, batch(card("k1", content)))

    findings = run_deterministic_checks(Layer.DELTA, cards)

    assert DeltaCriterion.SELF_REFERENCE.value in {f.criterion for f in findings}


def test_run_deterministic_checks_does_not_flag_a_possessive_agent() -> None:
    """소유격이 붙으면 행위자가 다른 사람이다 — 여기서 오탐하면 멀쩡한 문장이 수리 라운드를 태운다."""
    content = "Nami is helped by Nami's friend at the harbor."
    cards = parse_cards(Layer.DELTA, Mode.PER_CARD, batch(card("k1", content)))

    findings = run_deterministic_checks(Layer.DELTA, cards)

    assert DeltaCriterion.SELF_REFERENCE.value not in {f.criterion for f in findings}


def test_run_deterministic_checks_does_not_flag_distinct_agents() -> None:
    """정상 수동태(행위자가 다른 인물)는 그대로 통과해야 한다."""
    content = "Zoro is freed by Luffy using the returned swords."
    cards = parse_cards(Layer.DELTA, Mode.PER_CARD, batch(card("k1", content)))

    findings = run_deterministic_checks(Layer.DELTA, cards)

    assert DeltaCriterion.SELF_REFERENCE.value not in {f.criterion for f in findings}


def test_self_reference_is_a_deterministic_axis_not_a_judge_axis() -> None:
    """결정적/심판 분리 — 심판이 결정적 criterion을 참칭하면 코드가 드롭한다. 기계로 판정되는 모양은
    결정적 축에, 판단이 필요한 나머지(`prose_wellformed`)는 심판 축에 각각 선다."""
    from harness.vocab import deterministic_criteria_for, judge_criteria_for

    assert DeltaCriterion.SELF_REFERENCE.value in deterministic_criteria_for(Layer.DELTA)
    assert DeltaCriterion.SELF_REFERENCE.value not in judge_criteria_for(Layer.DELTA)
    assert DeltaCriterion.PROSE_WELLFORMED.value in judge_criteria_for(Layer.DELTA)
    assert DeltaCriterion.PROSE_WELLFORMED.value not in deterministic_criteria_for(Layer.DELTA)
