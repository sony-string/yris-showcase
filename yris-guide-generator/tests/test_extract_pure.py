"""순수 추출 진입점 — 생성+그라운딩+민팅+레인 상속·격리 승격(통합분).

대상: `pipeline.extract.pure.extract_block`(DB 무접근 순수 경로 — 러너 소비). 노드 없이도
결정 경로를 검증한다(실 LLM 0 — fake).
"""

from __future__ import annotations

import pytest
from pipeline.extract.pure import extract_block
from pipeline.extract.repair import Decision
from pipeline.extract.vocab import Block, Lane

from tests.support.extract_builders import (
    SAMPLE_LINES,
    FakeStructuredClient,
    always_fails,
    always_safe,
    cite,
    entity_record,
    extraction_json,
    filled_payload,
    pass_scorer,
    raw_delta,
    snapshot,
)


def _battle_response(name: str = "Fire Duel") -> str:
    return extraction_json(
        deltas=[
            raw_delta(
                kind="new",
                entity_kind="battle",
                name=name,
                citations=[cite(3, "binds his ability")],
                block=Block.BATTLE_RECORD,
            )
        ],
        reasoning_citations=[cite(3, "contract binds")],
    )


def _run(client, *, lane=Lane.CANON, arc=None, snap=None, **kw):
    return extract_block(
        client=client,
        model="gemini-3.5-flash",
        retries=1,
        block=Block.BATTLE_RECORD,
        lines=SAMPLE_LINES,
        episode_ordinal=12,
        anime_id=42,
        lane=lane,
        filler_arc_id=arc,
        snapshot=snap or snapshot(),
        **kw,
    )


def test_extract_block_mints_grounded_delta_and_stamps_lane() -> None:
    result = _run(FakeStructuredClient(responses=[_battle_response()]))
    assert result.isolated is False
    assert len(result.facts) == 1
    assert result.facts[0].fold_key == "42:battle:fire-duel"
    assert result.lane is Lane.CANON  # delta는 회차 레인 상속(코드 스탬프).


def test_extract_block_same_battle_yields_same_fold_key_across_reextraction() -> None:
    # — 비결정 재추출 2회, 같은 전투 → 동일 fold 키(분열 0).
    r1 = _run(FakeStructuredClient(responses=[_battle_response()]))
    r2 = _run(FakeStructuredClient(responses=[_battle_response()]))
    assert r1.facts[0].fold_key == r2.facts[0].fold_key


def test_extract_block_isolates_when_generation_exhausts_retries() -> None:
    #(통합분) — 파싱/호출 실패 K 재호출 후 격리 승격(예외 삼키기 0).
    result = _run(always_fails())
    assert result.isolated is True
    assert result.isolation_reason is not None
    assert result.facts == ()


def test_extract_block_drops_ungrounded_delta_keeps_grounded() -> None:
    # 근거 없는 delta 격리(모델 사전지식 근거 금지) — 통과분만 민팅, 격리분은 ungrounded_count로 관측.
    response = extraction_json(
        deltas=[
            raw_delta(
                entity_kind="battle",
                name="Fire Duel",
                citations=[cite(3, "binds his ability")],
                block=Block.BATTLE_RECORD,
            ),
            raw_delta(
                entity_kind="battle",
                name="Ghost War",
                citations=[cite(2, "nonexistent quote")],
                block=Block.BATTLE_RECORD,
            ),
        ],
    )
    result = _run(FakeStructuredClient(responses=[response]))
    assert [f.fold_key for f in result.facts] == ["42:battle:fire-duel"]
    assert result.ungrounded_count == 1


def test_extract_block_filler_episode_scopes_snapshot_to_arc() -> None:
    # — 필러 회차 추출은 캐논 + 현재 필러 구간 기원만 스코프. delta는 filler 레인 상속.
    snap = snapshot(
        entity_record("42:character:reg", origin_lane="canon"),
        entity_record("42:character:sable", origin_lane="filler", origin_filler_arc_id="silver-mine"),
    )
    result = _run(
        FakeStructuredClient(responses=[_battle_response()]),
        lane=Lane.FILLER,
        arc="silver-mine",
        snap=snap,
    )
    assert result.lane is Lane.FILLER
    assert result.filler_arc_id == "silver-mine"


def test_extract_block_runs_harness_loop_when_scorer_injected() -> None:
    # 하네스 자문 판정 — scorer 주입 시 판정·정지 사유가 결과에 실린다(노드가 quality_review 영속).
    result = _run(
        FakeStructuredClient(responses=[_battle_response()]),
        scorer=pass_scorer(),
        safety_check=always_safe,
    )
    assert result.harness_decision is Decision.PASS
    assert result.harness_confidence == 0.9


def test_extract_block_isolates_when_repair_regeneration_exhausts_retries() -> None:
    # 조용한 성공 금지 — round0는 성공하나 수리 루프 재생성이 K 재호출 소진 시 예외 → 격리(예외 삼키지 않고
    # 승격).
    from pipeline.extract.errors import LlmCallError

    from tests.support.extract_builders import SequencedScorer, finding, verdict

    # round0 성공(good) → scorer FAIL → 재생성이 계속 실패(error×2, retries=1).
    client = FakeStructuredClient(
        responses=[_battle_response(), LlmCallError("regen timeout"), LlmCallError("regen timeout")]
    )
    result = _run(
        client,
        scorer=SequencedScorer(verdicts=[verdict("fail", findings=[finding("topicality", "k")])]),
        safety_check=always_safe,
    )
    assert result.isolated is True  # 예외 대신 격리 결과(순수 경로도 안전).
    assert result.isolation_reason is not None


def test_extract_block_cross_lane_collision_isolates_entity_without_corruption() -> None:
    # — 캐논 회차에서 필러 기원 동명 confident 민팅 → 격리 ID + 충돌 카운트(필러 레코드 보존).
    snap = snapshot(
        entity_record(
            "42:character:sable", origin_lane="filler", origin_filler_arc_id="silver-mine"
        )
    )
    response = extraction_json(
        deltas=[raw_delta(entity_kind="character", name="Sable", citations=[cite(4, "Sable")])],
        reasoning_citations=[cite(4, "Sable watches")],
    )
    result = extract_block(
        client=FakeStructuredClient(responses=[response]),
        model="m",
        retries=0,
        block=Block.CHARACTER_GRAPH,
        lines=SAMPLE_LINES,
        episode_ordinal=12,
        anime_id=42,
        lane=Lane.CANON,
        filler_arc_id=None,
        snapshot=snap,
    )
    assert result.cross_lane_count == 1
    # 민팅 키는 격리 ID(확신 키 42:character:sable로 안 접힘).
    assert ":iso:" in result.facts[0].fold_key


# ── 주제 키 블록(fold 키 규약) ───────────────────────────
def _music_response(title: str = "We Are!", *, entity_kind: str = "setting", items=None) -> str:
    payload = {"music": items} if items is not None else filled_payload(Block.MUSIC_RELEASES)
    if items is None:
        payload["music"][0]["title"] = title
    return extraction_json(
        deltas=[
            raw_delta(
                entity_kind=entity_kind,
                name="Ending Theme",
                payload=payload,
                citations=[cite(3, "binds his ability")],
                block=Block.MUSIC_RELEASES,
            )
        ],
        reasoning_citations=[cite(3, "contract binds")],
    )


def _run_music(client, **kw):
    return extract_block(
        client=client,
        model="gemini-3.5-flash",
        retries=1,
        block=Block.MUSIC_RELEASES,
        lines=SAMPLE_LINES,
        episode_ordinal=12,
        anime_id=42,
        lane=Lane.CANON,
        filler_arc_id=None,
        snapshot=kw.pop("snap", None) or snapshot(),
        **kw,
    )


def test_extract_block_mints_a_topic_key_for_a_non_person_block() -> None:
    # 키 = `{작품ID}:{블록}:{주제어 슬러그}` — 가운데가 블록이다(실행 문맥 결정값, LLM 무관여).
    result = _run_music(FakeStructuredClient(responses=[_music_response()]))
    assert result.isolated is False
    assert result.facts[0].fold_key == "42:music-releases:we-are"


@pytest.mark.parametrize("entity_kind", ["clue", "battle", "character"], ids=["clue", "battle", "character"])
def test_extract_block_topic_key_ignores_the_llm_entity_kind(entity_kind: str) -> None:
    """실측 파손 회귀 — 음악 delta가 단서·전투 종류를 달아도 키는 하나로 모인다."""
    result = _run_music(FakeStructuredClient(responses=[_music_response(entity_kind=entity_kind)]))
    assert result.facts[0].fold_key == "42:music-releases:we-are"


def test_extract_block_topic_key_registers_no_entity_or_name() -> None:
    """주제 키는 엔티티가 아니다 — 종류·기원 레인·reveal 같은 엔티티 의미론이 붙지 않는다."""
    result = _run_music(FakeStructuredClient(responses=[_music_response()]))
    assert result.new_entities == ()
    assert result.new_names == ()


def test_extract_block_isolates_empty_music_payload_after_retries() -> None:
    """ — `{"music": []}` 13건이 '성공'하던 경로가 이제 재호출 K회 후 격리로 간다."""
    client = FakeStructuredClient(responses=[_music_response(items=[])])
    result = _run_music(client)
    assert result.isolated is True
    assert client.call_count == 2  # 최초 1콜 + 재호출 1회(retries=1) 소진 후 격리.
    assert result.facts == ()


def test_extract_block_isolates_when_every_delta_drifts_into_korean() -> None:
    # — 전량 언어 드리프트는 barren과 같은 경로(재호출 K회 → 격리)로 간다.
    korean = [{"title": "우리는!", "artist": "히로시", "type": "OP"}]
    result = _run_music(FakeStructuredClient(responses=[_music_response(items=korean)]))
    assert result.isolated is True


def test_extract_block_counts_partial_language_drift_without_isolating() -> None:
    """부분 드리프트는 그 delta만 빠지고 관측 카운터에 남는다(조용한 드롭 0 — 노드가 마커로 승격)."""
    response = extraction_json(
        deltas=[
            raw_delta(
                entity_kind="battle",
                name="Fire Duel",
                citations=[cite(3, "binds his ability")],
                block=Block.BATTLE_RECORD,
            ),
            raw_delta(
                entity_kind="battle",
                name="Shadow Duel",
                payload=_korean_battle_payload(),
                citations=[cite(4, "rival named Sable")],
                block=Block.BATTLE_RECORD,
            ),
        ],
        reasoning_citations=[cite(3, "contract binds")],
    )
    result = _run(FakeStructuredClient(responses=[response]))
    assert result.isolated is False
    assert len(result.facts) == 1
    assert result.language_drift_count == 1


def _korean_battle_payload() -> dict:
    payload = filled_payload(Block.BATTLE_RECORD)
    payload["note"] = "그림자 결투의 기록."
    return payload


def test_a_relation_target_is_minted_by_name_even_when_the_subject_is_unconfident() -> None:
    """확신 플래그는 주체의 것이다 — 관계 대상은 부를 수 있는 이름으로 기존 인물에 잇는다. 종전에는
    주체가 확신이 없으면 대상까지 격리 ID가 되어, 정합 병합이 격리 행을 지운 뒤 그 관계가 사라졌다."""
    from dataclasses import replace

    from tests.support.extract_builders import filled_payload

    payload = filled_payload(Block.CHARACTER_GRAPH)
    payload["characters"][0]["relations"][0]["characterName"] = "Sable"
    response = extraction_json(
        deltas=[
            raw_delta(
                name="guild leader", confident=False, payload=payload,
                citations=[cite(1, "guild leader")],
            )
        ],
        reasoning_citations=[cite(4, "Sable watches")],
    )
    sable = entity_record("42:character:sable")
    snap = replace(
        snapshot(sable), display_names={sable.entity_id: "Sable"},
        visible_names={sable.entity_id: ("Sable",)},
    )
    result = extract_block(
        client=FakeStructuredClient(responses=[response]),
        model="m",
        retries=0,
        block=Block.CHARACTER_GRAPH,
        lines=SAMPLE_LINES,
        episode_ordinal=12,
        anime_id=42,
        lane=Lane.CANON,
        filler_arc_id=None,
        snapshot=snap,
    )
    (fact,) = result.facts
    assert ":iso:" in fact.fold_key  # 주체는 확신이 없어 격리 그대로
    relation = fact.payload["characters"][0]["relations"][0]
    assert relation["characterEntityId"] == sable.entity_id
