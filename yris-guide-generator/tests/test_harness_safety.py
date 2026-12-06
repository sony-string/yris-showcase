"""안전 판정 —(자기 회차 밖 reveal 차단, 4계약 ③)·(중앙 union 정합, 별도 어휘 목록 0).

대상: `harness.safety.evaluate_safety` + `harness.scoring` 통합(verdict.unsafe).
"""

from __future__ import annotations

from harness.checkers import parse_cards
from harness.safety import evaluate_safety
from harness.vocab import Layer, Mode

from tests.support.harness_builders import FakeSafetyUnion, batch, card, make_scorer


def _cards(*card_dicts: dict) -> list:
    return parse_cards(Layer.DELTA, Mode.PER_CARD, batch(*card_dicts))


# ──: 자기 회차 밖 reveal 혼입 차단(재생성분 전부 reveal == N) ───────
def test_evaluate_safety_flags_reveal_outside_self_episode() -> None:
    result = evaluate_safety(
        _cards(card("k1", "content", reveal=5)),
        anime_id=1,
        boundary_n=3,
        union=FakeSafetyUnion(),
    )
    assert result.safe is False


def test_evaluate_safety_allows_reveal_equal_to_self_episode() -> None:
    result = evaluate_safety(
        _cards(card("k1", "content", reveal=3)),
        anime_id=1,
        boundary_n=3,
        union=FakeSafetyUnion(),
    )
    assert result.safe is True


def test_evaluate_safety_flags_unstamped_reveal_card() -> None:
    # 미스탬프(reveal None) 카드도 안전 축 위반 — fail-open 금지(안전 방향, 적대 검토 confirmed).
    result = evaluate_safety(
        _cards(card("k1", "content")),
        anime_id=1,
        boundary_n=3,
        union=FakeSafetyUnion(),
    )
    assert result.safe is False


def test_score_sets_unsafe_when_regenerated_delta_leaves_self_episode() -> None:
    scorer = make_scorer(["{\"confidence\": 0.9, \"findings\": []}"], safety=FakeSafetyUnion())
    verdict = scorer.score(
        layer="delta",
        mode="per_card",
        target=batch(card("k1", "content", reveal=5)),
        context={"anime_id": 1, "boundary_n": 3},
    )
    assert verdict.unsafe is True


# ──: 중앙 union과 동일 판정(별도 어휘 목록 0 — 이름 우주 통일) ──────
def test_evaluate_safety_follows_union_future_name_exposure() -> None:
    union = FakeSafetyUnion(reveals={"future_name": 10})
    result = evaluate_safety(
        _cards(card("k1", "content", reveal=3, entity_refs=["future_name"])),
        anime_id=1,
        boundary_n=3,
        union=union,
    )
    assert result.safe is False  # union이 reveal=10>N=3이라 미래 이름 — 불안전.


def test_evaluate_safety_follows_union_past_name_is_safe() -> None:
    union = FakeSafetyUnion(reveals={"past_name": 1})
    result = evaluate_safety(
        _cards(card("k1", "content", reveal=3, entity_refs=["past_name"])),
        anime_id=1,
        boundary_n=3,
        union=union,
    )
    assert result.safe is True


def test_evaluate_safety_verdict_tracks_union_change_not_local_list() -> None:
    # 같은 카드가 union 값에 따라 판정이 뒤집힌다 = 별도 어휘 목록 없이 union만 소비.
    referencing = _cards(card("k1", "content", reveal=3, entity_refs=["x"]))
    safe_union = FakeSafetyUnion(reveals={"x": 2})
    unsafe_union = FakeSafetyUnion(reveals={"x": 9})
    assert evaluate_safety(referencing, anime_id=1, boundary_n=3, union=safe_union).safe is True
    assert evaluate_safety(referencing, anime_id=1, boundary_n=3, union=unsafe_union).safe is False


def test_evaluate_safety_follows_union_forward_vocab() -> None:
    union = FakeSafetyUnion(forward_terms=frozenset({"later"}))
    result = evaluate_safety(
        _cards(card("k1", "This is later revealed to be false.", reveal=3)),
        anime_id=1,
        boundary_n=3,
        union=union,
    )
    assert result.safe is False


def test_unsafe_verdict_names_the_offending_reference_as_a_finding() -> None:
    """안전 정지의 사유가 finding으로 실린다 — 참조 사유는 자기완결성(대상 = 참조 id), 어휘 사유는
    닫힌 어휘. 사유가 문자열 한 줄뿐이던 동안 검수 화면은 「하네스 ✗ · 지적 없음」만 보여 줬다."""
    scorer = make_scorer(
        ['{"confidence": 0.9, "findings": []}'],
        safety=FakeSafetyUnion(reveals={"e1": 9}, forward_terms=frozenset({"later"})),
    )
    verdict = scorer.score(
        layer="delta",
        mode="per_card",
        target=batch(card("k1", "he returns later", reveal=3, entity_refs=("e1", "e2"))),
        context={"anime_id": 1, "boundary_n": 3},
    )
    assert verdict.unsafe is True
    by_target = {(f.criterion, f.target) for f in verdict.findings}
    assert ("self_containment", "e1") in by_target  # 미래 참조(9 > 3)
    assert ("self_containment", "e2") in by_target  # 미확정 참조
    assert ("closed_vocab", "later") in by_target
