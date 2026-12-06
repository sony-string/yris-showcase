"""PoC confirmed 결함 회귀 픽스처(픽스처 규율).

**전투 카드 분열 = 레지스트리 미경유**(PoC confirmed): 무상태 민팅이 같은 전투를 2개 키로 쪼갰다.
회귀 방지 = 모든 fold 키가 레지스트리 스냅샷 경유 결정적 민팅(모든 fold 키는 레지스트리 경유). 표기
흔들림(공백·대소문자·문장
부호)이 있어도 같은 전투는 단일 fold 키로 수렴한다. (관사·어순 수준의 근접 중복은 결정적 정규화가
아니라 정합의 보수 병합 몫 — near-duplicate. 성씨 단독 토큰 오하향 가드는 test_reconcile.py.)
"""

from __future__ import annotations

from pipeline.extract.pure import extract_block
from pipeline.extract.vocab import Block, Lane
from registry.store import InMemoryRegistryStore

from tests.support.extract_builders import (
    FakeStructuredClient,
    cite,
    extraction_json,
    raw_delta,
    snapshot,
)

_LINES = (
    "The Fire Duel erupts between Reg and Sable at the arena.",  # 1
    "Sable unleashes a flame technique during the fire duel.",  # 2
)


def _battle_response(surface: str) -> str:
    return extraction_json(
        deltas=[
            raw_delta(
                entity_kind="battle",
                name=surface,
                citations=[cite(1, "Fire Duel")],
                block=Block.BATTLE_RECORD,
            )
        ],
        reasoning_citations=[cite(1, "Fire Duel erupts")],
    )


def _extract(client, snap):
    return extract_block(
        client=client,
        model="gemini-3.5-flash",
        retries=0,
        block=Block.BATTLE_RECORD,
        lines=_LINES,
        episode_ordinal=7,
        anime_id=42,
        lane=Lane.CANON,
        filler_arc_id=None,
        snapshot=snap,
    )


def test_battle_card_not_split_across_reextraction_via_registry() -> None:
    # 재추출 2회, 표기 흔들림(대소문자·공백·문장부호)에도 같은 전투는 단일 fold 키(분열 0).
    registry = InMemoryRegistryStore()
    r1 = _extract(FakeStructuredClient(responses=[_battle_response("Fire Duel")]), registry.snapshot(42))
    for e in r1.new_entities:
        registry.upsert_entity(e)  # 레지스트리 경유 — 다음 추출 스냅샷에 반영.
    r2 = _extract(
        FakeStructuredClient(responses=[_battle_response("FIRE  DUEL!")]), registry.snapshot(42)
    )
    assert r1.facts[0].fold_key == r2.facts[0].fold_key  # 단일 엔티티(분열 0).


def test_battle_card_reextraction_reuses_snapshot_key() -> None:
    # 첫 추출 신규 등록 → 둘째 추출은 스냅샷 경유 재사용(무상태 민팅 0).
    registry = InMemoryRegistryStore()
    r1 = _extract(FakeStructuredClient(responses=[_battle_response("Fire Duel")]), registry.snapshot(42))
    for e in r1.new_entities:
        registry.upsert_entity(e)
    r2 = _extract(FakeStructuredClient(responses=[_battle_response("Fire Duel")]), registry.snapshot(42))
    # 둘째 추출은 스냅샷에 이미 있으므로 신규 엔티티를 만들지 않는다(재사용).
    assert r2.new_entities == ()
    assert r2.facts[0].fold_key == r1.facts[0].fold_key


def test_battle_card_not_split_even_without_snapshot_seeding() -> None:
    # 스냅샷 시드 없이도(같은 스냅샷 2회 주입) 결정적 정규화가 분열을 막는다.
    empty = snapshot()
    r1 = _extract(FakeStructuredClient(responses=[_battle_response("Fire Duel")]), empty)
    r2 = _extract(FakeStructuredClient(responses=[_battle_response("fire duel")]), empty)
    assert r1.facts[0].fold_key == r2.facts[0].fold_key == "42:battle:fire-duel"
