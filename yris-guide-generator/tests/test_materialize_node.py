"""물질화 노드 통합 테스트 — 조립 E2E·draft 산출·번역 실패·400KB 격리·오버레이·하네스 스탬프.

(오버레이 payload)·(번역 실패 draft·폴백 미게시)·(400KB 격리)의 규칙 검증 + 파이프
라인 실배선 확인(contracts/fe-view/ 스키마 검증이 payload 경로에).
"""

from __future__ import annotations

import uuid
from dataclasses import replace as dc_replace

from observability.trace import CollectingAlertSink, RunObserver
from orchestration.nodes import NodeContext
from pipeline.cast import CastMember
from pipeline.materialize.config import MaterializeConfig
from pipeline.materialize.gates import MASK_TOKEN, count_mask_tokens
from pipeline.materialize.harness_loop import ViewFinding, ViewJudgment
from pipeline.materialize.localize import InMemoryTranslationCacheStore, Localizer
from pipeline.materialize.models import (
    BLOCK_ABILITY_TABLE,
    BLOCK_CHARACTER_GRAPH,
    BLOCK_CLUE_BOARD,
    BLOCK_EPISODE_SUMMARY,
    BLOCK_MUSIC_RELEASES,
    BLOCK_TIMELINE,
    BLOCK_WORLD_MEMO,
    IsolationMarker,
    ViewKey,
    ViewStatus,
)
from pipeline.materialize.node import (
    MaterializeNode,
    RenderPrompts,
    _key_from_coords,
    assemble_view,
    cast_gate_for,
    prefix_input_hash,
)
from pipeline.materialize.project import MAX_PAYLOAD_BYTES, ProjectionContext
from pipeline.materialize.schema_registry import is_valid_view

from tests.support.materialize import (
    FixtureLlm,
    FixtureViewJudge,
    InMemoryMaterializeRepo,
    RecordingQualitySink,
    arc,
    asset,
    delta,
    entity_name,
    filler_delta,
    name_policy,
    song_link,
)

_MODEL_ID = (("generation", "gemini-3.5-flash"), ("scoring", "gemini-3.1-pro"))


def _config(**kw):
    base = {
        "relevance_k": 10,
        "relevance_similarity_threshold": 0.0,
        "relevance_recent_window": 1,
        "relevance_item_cap": 12,
        "relevance_episode_item_cap": 2,
        "relevance_similarity_reserve": 4,
        "timeline_window_episodes": 4,
        "strengthen_merge_cap": 4,
        "compaction_min_items": 6,
        "ability_description_max_chars": 400,
        "compaction_max_cards": 5,
        "compaction_cards_per_episode": 2,
        "battle_recent_limit": 3,
        "deduction_column_total": 12,
        "relation_node_target": 14,
        "music_release_limit": 20,
        "k_view": 2,
        "semantic_clean_sample_rate": 0.1,
        "semantic_enabled": False,
        "cast_match_ratio_min": 0.5,
        "compaction_semantic_threshold": 0.75,
        "compaction_semantic_max_group": 4,
        "compaction_semantic_max_chars": 1000,
        "compaction_card_max_chars": 600,
        "compaction_card_target_chars": 480,
        "ability_row_limit": 12,
        "battle_open_window_episodes": 4,
    }
    base.update(kw)
    return MaterializeConfig(**base)


def _clue_delta(delta_id, *, n, desc="단서 발견", **kw):
    return delta(
        delta_id,
        block=BLOCK_CLUE_BOARD,
        n=n,
        # 회차 좌표는 payload에 없다 — 물질화가 delta 좌표에서 찍는다(회차 좌표는 코드 스탬프).
        payload={"clue": [{"title": f"단서{n}", "description": desc}]},
        **kw,
    )


def _music_delta(delta_id, *, n, title="곡1", **kw):
    return delta(
        delta_id,
        block=BLOCK_MUSIC_RELEASES,
        n=n,
        payload={
            "music": [
                {
                    "title": title,
                    "artist": "가수",
                    "type": "OP",
                }
            ]
        },
        **kw,
    )


def _assemble(repo, *, key, llm=None, model_identity=_MODEL_ID, **kw):
    localizer = Localizer(llm or FixtureLlm(), model="gemini-3.5-flash")
    return assemble_view(
        key,
        repo=repo,
        config=_config(),
        localizer=localizer,
        model_identity=model_identity,
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
        **kw,
    )


def test_node_assembles_clean_draft_view_with_valid_payload():
    """E2E: 조립이 draft 뷰 산출 + payload.view가 FE view 계약 스키마 통과(실배선 확인)."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    outcome = _assemble(repo, key=key)
    assert outcome.record.status == ViewStatus.DRAFT.value
    assert outcome.record.isolation_marker is None
    assert is_valid_view(BLOCK_CLUE_BOARD, outcome.record.payload["view"])
    assert outcome.record.payload["view"]["episodeAbsolute"] == 5


def test_node_records_a_card_target_for_every_rendered_card():
    """조립 산출이 카드 지목을 **실제로 싣는다** — 어드민 값 교정이 카드를 가리키는 유일한 축이다.

    산출 없이도 뷰는 멀쩡히 나오므로(지목은 payload 밖이다) 조립 단계에서 못 박지 않으면 조용히 빈
    채로 게시된다 — 어드민 화면에서만 「클릭할 수 있는 카드가 없다」로 드러난다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3), _clue_delta("d2", n=4)])
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD))

    cards = outcome.record.payload["view"]["clue"]
    targets = outcome.record.card_targets
    assert len(targets) == len(cards)
    assert [t.view_path for t in targets] == [f"clue.{i}" for i in range(len(cards))]
    assert all(t.fold_key for t in targets)
    # 고칠 수 있는 필드가 비면 어드민 폼이 빈 채로 뜬다 — 목록이 실제로 산출됐는지까지 본다.
    assert all("description" in t.editable_fields for t in targets)


def test_node_withheld_payload_records_no_card_target():
    """미게시로 비운 행은 지목도 없다 — 없는 카드에 교정 버튼을 띄우지 않는다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, desc="untranslatable")])
    llm = FixtureLlm(fail_on={"untranslatable"})

    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD), llm=llm)

    assert outcome.record.payload == {}
    assert outcome.record.card_targets == ()


def test_node_clean_view_passes_both_gates():
    """clean 뷰는 gate1_passed·gate2_passed 모두 True(draft→validated 가드 재료)."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD))
    assert outcome.record.gate1_passed is True
    assert outcome.record.gate2_passed is True


def test_node_translation_failure_keeps_draft_no_fallback_publish():
    """: 번역 실패 = draft 유지 + translation_fail 마커, payload 빈(폴백 미게시), gate2 미통과."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, desc="untranslatable")])
    llm = FixtureLlm(fail_on={"untranslatable"})
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD), llm=llm)
    assert outcome.localize_ok is False
    assert outcome.record.status == ViewStatus.DRAFT.value
    assert outcome.record.isolation_marker == IsolationMarker.TRANSLATION_FAIL.value
    assert outcome.record.gate2_passed is False  # 번역물 재검사 불가 → 게시 불가.
    assert outcome.record.payload == {}  # 폴백 정상 게시·캐시 경로 부재.


def test_node_oversize_payload_isolated_with_signal():
    """: 400KB 초과 = 격리 마커 + signal_isolation(폴백 미게시)."""
    big = "가" * (MAX_PAYLOAD_BYTES)
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, desc=big)])
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD))
    assert outcome.record.isolation_marker == IsolationMarker.OVERSIZE_400KB.value
    assert outcome.record.signal_isolation is True


def _timeline_item(n, title):
    return {"timeline": [{"title": title, "description": "x"}]}


def test_node_payload_items_are_ordered_by_ascending_episode():
    """: payload 배열 = 회차 오름차순(관련도 랭킹 순서가 그대로 게시되지 않는다).

    임베딩 부재 경로의 관련도 반환 순서는 최근성 DESC라, 재정렬이 없으면 5화 항목이 1화보다 먼저
    실린다(실검수 「3화 먼저·1화 뒤」와 같은 결함).
    """
    repo = InMemoryMaterializeRepo(
        deltas=[_clue_delta(f"d{n}", n=n, fold_key=f"k{n}") for n in (1, 3, 5)]
    )
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD))
    titles = [item["title"] for item in outcome.record.payload["view"]["clue"]]
    assert titles == ["단서1", "단서3", "단서5"]


def test_node_payload_order_ignores_relevance_similarity_ranking():
    """유사도 랭킹이 회차 역순이어도 배열은 회차 오름차순 — 「선택 ≠ 순서」."""
    repo = InMemoryMaterializeRepo(
        deltas=[
            # 앵커(5화) 대비 유사도: 1화 1.0 > 3화 0.99 > 5화 자기 1.0 — 랭킹 순서는 회차 순서와 무관.
            _clue_delta("d1", n=1, fold_key="k1", embedding=[1.0, 0.0]),
            _clue_delta("d3", n=3, fold_key="k3", embedding=[0.9, 0.1]),
            _clue_delta("d5", n=5, fold_key="k5", embedding=[1.0, 0.0]),
        ]
    )
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD))
    titles = [item["title"] for item in outcome.record.payload["view"]["clue"]]
    assert titles == ["단서1", "단서3", "단서5"]


def test_node_payload_order_is_stable_across_delta_read_order():
    """저장소 반환 순서가 뒤집혀도 같은 payload 순서(결정성 — 정렬 축이 회차이지 읽기 순서가 아니다)."""
    deltas = [_clue_delta(f"d{n}", n=n, fold_key=f"k{n}") for n in (1, 3, 5)]
    forward = _assemble(
        InMemoryMaterializeRepo(deltas=deltas), key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    )
    backward = _assemble(
        InMemoryMaterializeRepo(deltas=list(reversed(deltas))),
        key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
    )
    assert forward.record.payload == backward.record.payload
    assert forward.record.input_hash == backward.record.input_hash


def test_node_filler_overlay_attached_when_boundary_inside_arc():
    """ E2E: N∈필러 구간이면 payload에 filler_overlay.view 부착(같은 스키마 재사용).

    clue-board는 오버레이 제외 정책 — 오버레이 부착은 timeline(badge)으로 검증.
    """
    deltas = [
        delta("c1", block=BLOCK_TIMELINE, n=746, payload=_timeline_item(746, "본편")),
        filler_delta(
            "f1", block=BLOCK_TIMELINE, n=748, arc_id="silvermine", payload=_timeline_item(748, "필러")
        ),
    ]
    repo = InMemoryMaterializeRepo(deltas=deltas, arcs=[arc("silvermine", start=747, end=750)])
    outcome = _assemble(repo, key=ViewKey(42, 749, "ko", BLOCK_TIMELINE))
    assert "filler_overlay" in outcome.record.payload
    assert is_valid_view(BLOCK_TIMELINE, outcome.record.payload["filler_overlay"]["view"])


def test_node_resolved_name_masked_when_union_more_conservative():
    """안전(프로덕션 동형): 정책 surface=영문·union sentinel(수동 과차단), 렌더=한글 표시명 →
    resolve가 심는 한글 표시명을 gate가 마스킹(resolve→gate 순서 + KO 표시명 마스킹 백스톱)."""
    from tests.support.materialize import entity_name, name_policy

    core = {
        "characters": [
            {"entityId": "villain", "alias": "정체불명", "groupTag": [], "description": "적",
             "subDescription": [], "relations": []}
        ],
        "relationType": [],
        "relationLine": [],
    }
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, payload=core)],
        # entity_name은 reveal=1(노출 허용)이지만 union은 전 회차 마스킹(sentinel — 수동 과차단).
        # 정책 surface는 **영문**(레지스트리) — 한글 우회 금지. 한글 표시명은 entity_names(ko).
        names=[entity_name("villain", "빌런본명", reveal=1, lang="ko")],
        policy_rows=[name_policy("villain", "Villain", reveal_start=None, surfaces=("Villain",))],
    )
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CHARACTER_GRAPH))
    chars = outcome.record.payload["view"]["characters"]
    # resolve는 노출(entity_name reveal=1)했지만 gate(union sentinel + KO 표시명)가 마스킹.
    assert all("빌런본명" not in c["name"] for c in chars)


def test_node_view_carries_image_derived_from_name_reveal_axis():
    """: 자산 행 reveal 결측이어도 이름 reveal 유도로 이미지가 게시본에 실린다.

    실측 증상이 이 자리다 — 수집 소스가 첫 등장 회차를 안 줘 자산 80건 전량 결측이었고, 인물
    관계도 활성 뷰 500장 중 image 필드를 가진 판이 0이었다(S3 비용만 나가는 자산).
    """
    from tests.support.materialize import asset, entity_name

    core = {
        "characters": [
            {"entityId": "hero", "alias": "주인공", "groupTag": [], "description": "주역",
             "subDescription": [], "relations": []}
        ],
        "relationType": [],
        "relationLine": [],
    }
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, payload=core)],
        names=[entity_name("hero", "주인공이름", reveal=1, lang="ko")],
        asset_rows=[asset("hero", "character/42/hero.img", reveal=None)],
    )
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CHARACTER_GRAPH))
    chars = outcome.record.payload["view"]["characters"]
    assert chars[0]["image"] == "character/42/hero.img"
    assert outcome.record.payload["view"]["imageMode"] == "image"
    assert outcome.image_reveal_gaps == ()


def test_node_stamps_masking_count_and_surfaces_on_the_view_row():
    """ 관측 스탬프: 뷰 행이 「게시본에 남은 마스킹 토큰 수」와 「그 표면 목록」을 싣는다.

    위험 신호 ⑤는 gate① 적용분의 잔존만 발화하도록 좁아졌으므로(판별력 회복), 정상 경로의 마스킹량은
    불리언이 아니라 이 두 컬럼이 답한다 — 검수 화면이 과차단을 실측으로 본다.
    """

    from tests.support.materialize import entity_name, name_policy

    core = {
        "characters": [
            {"entityId": "villain", "alias": "정체불명", "groupTag": [], "description": "적",
             "subDescription": [], "relations": []}
        ],
        "relationType": [],
        "relationLine": [],
    }
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, payload=core)],
        names=[entity_name("villain", "빌런본명", reveal=1, lang="ko")],
        policy_rows=[name_policy("villain", "Villain", reveal_start=None, surfaces=("Villain",))],
    )
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CHARACTER_GRAPH))
    record = outcome.record
    assert record.masked_surfaces == ("빌런본명",)
    assert record.mask_token_count == count_mask_tokens(record.payload)
    assert record.mask_token_count >= 1
    assert MASK_TOKEN in str(record.payload)
    # ko 표면이 gate②에서 처음 잡힌 정상 경로 — 폴백 신호는 켜지지 않는다.
    assert record.signal_masking_fallback is False


def test_node_clean_view_stamps_zero_masking_observation():
    """마스킹 0인 뷰의 스탬프는 0·빈 목록 — 스탬프가 '항상 뭔가 있다'로 새지 않는다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    record = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)).record
    assert (record.mask_token_count, record.masked_surfaces) == (0, ())


def test_node_translation_failure_clears_both_masking_stamps():
    """스탬프 2종은 **게시본 실측**이라 함께 움직인다 — payload를 비운 행은 표면 목록도 빈다.

    건수 0 ↔ 표면 N건은 자기모순(「가려진 것이 0건인데 가린 이유가 있다」)이고, 폴백 미게시로
    비운 그 행이 비우려던 **미래 이름 원문을 컬럼으로 보존**한다(publish가 검수 UI에 노출할 컬럼이다).
    """
    from tests.support.materialize import name_policy

    repo = InMemoryMaterializeRepo(
        deltas=[_clue_delta("d1", n=3, desc="Then Kaido appears")],
        policy_rows=[name_policy("kaido", "Kaido", reveal_start=None, surfaces=("Kaido", "카이도"))],
    )
    llm = FixtureLlm(fail_on={"Then [???] appears", "단서3"})
    record = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD), llm=llm).record
    assert record.isolation_marker == IsolationMarker.TRANSLATION_FAIL.value
    assert record.payload == {}
    assert (record.mask_token_count, record.masked_surfaces) == (0, ())


def test_node_dropped_overlay_lane_masked_surfaces_are_not_stamped():
    """드롭된 오버레이 레인의 마스킹 표면은 스탬프에 실리지 않는다 — 그 레인 토큰은 게시본에 없다.

    같은 대칭(관측 = 게시본 실측)의 오버레이 판본. 메인 레인 표면은 그대로 실린다(게시본에 있다).
    """
    from tests.support.materialize import name_policy

    deltas = [
        delta("c1", block=BLOCK_TIMELINE, n=746, payload=_timeline_item(746, "Kaido 등장")),
        filler_delta(
            "f1", block=BLOCK_TIMELINE, n=748, arc_id="silvermine",
            payload={"timeline": [{"title": "Shanks 온천", "extraneous": "boom"}]},
        ),
    ]
    repo = InMemoryMaterializeRepo(
        deltas=deltas,
        arcs=[arc("silvermine", start=747, end=750)],
        policy_rows=[
            name_policy("kaido", "Kaido", reveal_start=None),
            name_policy("shanks", "Shanks", reveal_start=None),
        ],
    )
    record = _assemble(repo, key=ViewKey(42, 749, "ko", BLOCK_TIMELINE)).record
    assert "filler_overlay" not in record.payload  # 오버레이 레인 드롭(스키마 불통과)
    assert record.masked_surfaces == ("Kaido",)  # 드롭된 레인의 'Shanks'는 실리지 않는다
    assert record.mask_token_count == count_mask_tokens(record.payload)


def test_node_dropped_overlay_lane_masking_fallback_is_not_signalled():
    """드롭된 오버레이 레인의 마스킹 폴백은 뷰 신호에 싣지 않는다 — 그 레인의 가림은 게시본에 없다.

    오버레이 레인에서 번역기가 가린 이름을 되살려(「Shanks 온천」) 그 레인만 폴백이 참이어도, 레인이 스키마
    불통과로 드롭되면 게시본에는 가린 자리가 하나도 없다. 신호만 켜지면 검수 큐에 근거 없는 「마스킹 폴백」이
    올라 회차 일괄 승인에서 빠진다(격리 신호는 따로 선다).
    """
    from tests.support.materialize import name_policy

    deltas = [
        delta("c1", block=BLOCK_TIMELINE, n=746, payload=_timeline_item(746, "Kaido 등장")),
        filler_delta(
            "f1", block=BLOCK_TIMELINE, n=748, arc_id="silvermine",
            payload={"timeline": [{"title": "Shanks 온천", "extraneous": "boom"}]},
        ),
    ]
    repo = InMemoryMaterializeRepo(
        deltas=deltas,
        arcs=[arc("silvermine", start=747, end=750)],
        policy_rows=[
            name_policy("kaido", "Kaido", reveal_start=None),
            name_policy("shanks", "Shanks", reveal_start=None),
        ],
    )
    llm = FixtureLlm(table={f"{MASK_TOKEN} 온천": "Shanks 온천"})
    record = _assemble(repo, key=ViewKey(42, 749, "ko", BLOCK_TIMELINE), llm=llm).record
    assert "filler_overlay" not in record.payload
    assert record.signal_isolation is True
    assert record.signal_masking_fallback is False


def test_node_assembled_payload_oversize_across_lanes_isolated():
    """ 회귀: view + filler_overlay 두 레인이 각각 통과해도 합산이 400KB 초과면 격리(아이템 상한)."""
    half = "가" * (MAX_PAYLOAD_BYTES // 2)  # 한 레인은 통과, 두 레인 합은 초과.

    def _tl(ep, desc):
        return {"timeline": [{"title": "t", "description": desc}]}

    deltas = [
        delta("c1", block=BLOCK_TIMELINE, n=746, payload=_tl(746, half)),
        filler_delta("f1", block=BLOCK_TIMELINE, n=748, arc_id="silvermine", payload=_tl(748, half)),
    ]
    repo = InMemoryMaterializeRepo(deltas=deltas, arcs=[arc("silvermine", start=747, end=750)])
    outcome = _assemble(repo, key=ViewKey(42, 749, "ko", BLOCK_TIMELINE))
    assert outcome.record.isolation_marker == IsolationMarker.OVERSIZE_400KB.value
    assert outcome.record.signal_isolation is True


def test_node_overlay_failure_isolated_not_silently_dropped():
    """defect F: 필러 오버레이 레인 실패(스키마 불통과)가 마커·signal_isolation에 반영(조용히 드롭 금지)."""
    deltas = [
        delta("c1", block=BLOCK_TIMELINE, n=746, payload=_timeline_item(746, "본편")),
        # 오버레이 delta payload에 스키마 밖 필드 — 오버레이 project 실패 유발.
        filler_delta(
            "f1", block=BLOCK_TIMELINE, n=748, arc_id="silvermine",
            payload={"timeline": [{"title": "필러", "extraneous": "boom"}]},
        ),
    ]
    repo = InMemoryMaterializeRepo(deltas=deltas, arcs=[arc("silvermine", start=747, end=750)])
    outcome = _assemble(repo, key=ViewKey(42, 749, "ko", BLOCK_TIMELINE))
    assert outcome.record.isolation_marker == IsolationMarker.SCHEMA_REJECT.value
    assert outcome.record.signal_isolation is True
    assert "filler_overlay" not in outcome.record.payload  # 실패 레인은 미부착


def test_node_isolates_a_required_block_that_came_out_empty():
    """실측 — 1~3화 인물관계도 추출이 그라운딩 실패로 격리되자 뷰가 `characters: []`인 채 게이트를
    통과해 검수 큐에 clean으로 떴다. 항상 나와야 하는 블록의 빈 배열은 정직한 공백이 아니라 상류
    결손이라, 계약 하한이 잡아 격리로 보낸다(미게시 + 신호 노출)."""
    repo = InMemoryMaterializeRepo(
        deltas=[delta("c1", block=BLOCK_CHARACTER_GRAPH, n=1, payload={"characters": []})]
    )

    outcome = _assemble(repo, key=ViewKey(42, 1, "ko", BLOCK_CHARACTER_GRAPH))

    assert outcome.record.isolation_marker == IsolationMarker.SCHEMA_REJECT.value
    assert outcome.record.signal_isolation is True
    assert outcome.record.payload == {}  # 껍데기를 '있는 것'으로 흘려보내지 않는다


def test_node_keeps_publishing_blocks_that_may_legitimately_be_empty():
    """반대쪽 — 세계관 메모는 이번 경계에 새 설정이 없으면 비는 것이 정상이다. 넷 밖의 블록에 하한을
    걸면 정직한 공백까지 격리돼 없는 내용을 지어내라는 압력이 된다."""
    repo = InMemoryMaterializeRepo(
        deltas=[delta("w1", block=BLOCK_WORLD_MEMO, n=1, payload={"worldMemo": []})]
    )

    outcome = _assemble(repo, key=ViewKey(42, 1, "ko", BLOCK_WORLD_MEMO))

    assert outcome.record.isolation_marker is None
    assert outcome.record.signal_isolation is False
    assert outcome.record.payload["view"]["worldMemo"] == []


def test_node_input_hash_changes_when_projection_context_corrected():
    """defect A: projection_context 렌더 값(작품 타이틀·회차 축) 교정이 입력 해시에 반영."""
    from pipeline.materialize.project import ProjectionContext

    def _repo(anime_title):
        return InMemoryMaterializeRepo(
            deltas=[_clue_delta("d1", n=3)],
            context=ProjectionContext(anime_title=anime_title, season_id=1, episode_id=3),
        )

    # 작품 표시명은 **인물관계도에만** 스탬프된다(`project._stamp_axes`) — 그 블록에서 교정이 잡히고,
    # 그 값을 렌더하지도 않는 블록의 뷰는 흔들리지 않아야 한다. 옛 성분은 블록을 안 가려 담아
    # 표시명 교정 하나가 전 블록 전 뷰를 재물질화시켰다.
    graph = ViewKey(42, 5, "ko", BLOCK_CHARACTER_GRAPH)
    assert (
        _assemble(_repo("원피스"), key=graph).record.input_hash
        != _assemble(_repo("원피스(교정)"), key=graph).record.input_hash
    )
    clue = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    assert (
        _assemble(_repo("원피스"), key=clue).record.input_hash
        == _assemble(_repo("원피스(교정)"), key=clue).record.input_hash
    )


def test_node_input_hash_changes_when_name_policy_hardened():
    """defect E 백스톱: 이름 노출 정책 강화(미래 이름 추가)가 입력 해시에 반영 — 재물질화 시 재게이트 보장.

    ※ 후보 산정(어느 뷰를 재물질화)은 명령 소화·증분 잡 소관([범위 밖 —]); materialize는
    후보로 지목되면 해시 변경으로 정확히 재생성한다(input hash에 name_exposure_policy 포함).
    """
    from tests.support.materialize import name_policy

    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)

    def _repo(*, policy):
        # 가려질 이름이 **뷰 본문에** 있어야 한다 — delta의 `text`는 관련도·요약 재료이고 게시본에
        # 실리지 않으므로(`_lane_core`는 payload만 쓴다), 본문에 없는 표면은 gate①이 가릴 수 없다.
        return InMemoryMaterializeRepo(
            deltas=[_clue_delta("d1", n=3, desc="Villain lurks")],
            policy_rows=[name_policy("v", "Villain", reveal_start=None)] if policy else [],
        )

    assert (
        _assemble(_repo(policy=False), key=key).record.input_hash
        != _assemble(_repo(policy=True), key=key).record.input_hash
    )


def test_node_harness_needs_human_stamps_signal_harness():
    """뷰층 하네스 needs-human = signal_harness 스탬프(카드 판정 게시 큐 도달)."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    judge = FixtureViewJudge([ViewJudgment(verdict="fail", findings=(ViewFinding("조립 일관성", "s1"),))])
    sink = RecordingQualitySink()
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD), judge=judge, quality_sink=sink)
    assert outcome.record.signal_harness is True
    assert len(sink.records) == 1  # 루프 종료 시 quality_review 영속(호출자 = materialize).


def test_node_forward_bleed_delta_stamps_signal_not_excluded_from_fold():
    """forward-bleed delta는 fold 포함하되 signal_forward_bleed 스탬프(검역은 publish)."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, forward_bleed=True)])
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD))
    assert outcome.record.signal_forward_bleed is True
    # fold 제외가 아니라 포함 — 뷰가 산출됨(격리는 publish의 검역 가드).
    assert outcome.record.payload["view"]["clue"]


def test_node_score_quarantined_delta_excluded_end_to_end():
    """ E2E: 채점-미완 격리 delta는 뷰에 미포함(무검사 통과 0)."""
    deltas = [
        _clue_delta("d1", n=3),
        _clue_delta("dq", n=4, score_quarantined=True),
    ]
    repo = InMemoryMaterializeRepo(deltas=deltas)
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD))
    titles = {c["title"] for c in outcome.record.payload["view"]["clue"]}
    assert "단서4" not in titles  # dq(n=4) 격리 delta 미포함.


def _char_repo(*, asset_reveal=1, asset_enabled=True, name_surface="프리렌"):
    from tests.support.materialize import asset as asset_fx
    from tests.support.materialize import entity_name

    core = {
        "characters": [
            {"entityId": "frieren", "alias": "장송", "groupTag": [], "description": "마법사",
             "subDescription": [], "relations": []}
        ],
        "relationType": [],
        "relationLine": [],
    }
    return InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, payload=core)],
        names=[entity_name("frieren", name_surface, reveal=1, lang="ko")],
        asset_rows=[
            asset_fx("frieren", "character/42/frieren.img", reveal=asset_reveal, enabled=asset_enabled)
        ],
        policy_rows=[],
    )


def test_node_input_hash_changes_when_asset_reveal_changes():
    """ 회귀: 이미지 asset reveal 변경(delta 불변)이 입력 해시에 반영 → 재물질화(스테일 이미지 차단)."""
    key = ViewKey(42, 5, "ko", BLOCK_CHARACTER_GRAPH)
    h_early = _assemble(_char_repo(asset_reveal=1), key=key).record.input_hash
    h_late = _assemble(_char_repo(asset_reveal=8), key=key).record.input_hash
    assert h_early != h_late


def test_node_input_hash_changes_when_asset_toggle_disabled():
    """ 회귀: 저작권 토글(enabled=False) 변경이 입력 해시에 반영 → 재물질화(takedown 반영)."""
    key = ViewKey(42, 5, "ko", BLOCK_CHARACTER_GRAPH)
    h_on = _assemble(_char_repo(asset_enabled=True), key=key).record.input_hash
    h_off = _assemble(_char_repo(asset_enabled=False), key=key).record.input_hash
    assert h_on != h_off


def test_node_input_hash_changes_when_display_name_corrected():
    """ 회귀: 표시명 표기 교정(surface 변경)이 입력 해시에 반영 → 재물질화(스테일 이름 차단)."""
    key = ViewKey(42, 5, "ko", BLOCK_CHARACTER_GRAPH)
    h1 = _assemble(_char_repo(name_surface="프리렌"), key=key).record.input_hash
    h2 = _assemble(_char_repo(name_surface="프리-렌"), key=key).record.input_hash
    assert h1 != h2


def test_node_input_hash_ignores_model_assignments():
    """모델 배정은 입력 해시 성분이 아니다 — 태우지 않는 역할은 물론, 태우는 역할도 제조법이다.

    배정 전량을 담던 동안에는 자막 derive 모델을 바꾸는 것만으로 그 작품의 전 뷰가 재물질화됐고, 태우는
    역할을 담던 동안에는 비용 때문에 번역 모델을 바꾸는 것이 전 작품 재번역이었다.
    """
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)

    def _hash(model_identity):
        repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
        return _assemble(repo, key=key, model_identity=model_identity).record.input_hash

    base = _hash((*_MODEL_ID, ("subtitle_derive", "sub-1"), ("embedding", "emb-1")))
    other = _hash((*_MODEL_ID, ("subtitle_derive", "sub-2"), ("embedding", "emb-2")))
    assert base == other
    # 태우는 역할의 모델 교체도 해시를 안 흔든다 — 모델은 제조법이라 뷰별 제조 기록에 남고, 새로 만드는
    # 뷰부터 적용된다. 산출을 바꾸려는 교체면 그 축의 산출 세대를 올린다.
    burned = tuple(("generation", "other") if r == "generation" else (r, m) for r, m in _MODEL_ID)
    assert _hash(burned) == base


def test_node_same_inputs_yield_stable_input_hash():
    """동일 입력 → 동일 입력 해시(멱등 — 재실행 스킵 전제)."""
    repo1 = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    repo2 = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    h1 = _assemble(repo1, key=key).record.input_hash
    h2 = _assemble(repo2, key=key).record.input_hash
    assert h1 == h2


def _view_node(repo, llm=None, *, blocks=(BLOCK_CLUE_BOARD,), langs=("ko",), translation=None):
    return MaterializeNode(
        repo,
        _config(),
        Localizer(llm or FixtureLlm(), model="gemini-3.5-flash"),
        blocks=list(blocks),
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize="p1"),
        langs=langs,
        translation_cache=translation,
    )


def test_node_reuses_injected_translation_cache_across_views():
    """: 캐시 스토어 주입 시 같은 원문은 뷰가 늘어도 한 번만 번역된다(신규 문자열만 LLM).

    미주입(현행)은 조립마다 새 캐시라 같은 문자열을 뷰 수만큼 재번역한다 — 실 번역 LLM에서는 그대로
    비용이다. 두 배선을 같은 입력으로 돌려 호출 수 차이로 성질을 드러낸다.
    """
    shared_llm = FixtureLlm(default="ko-")
    _run_all(
        _view_node(
            InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=1)]),
            shared_llm,
            translation=InMemoryTranslationCacheStore(),
        ),
        _two_episode_spec(),
    )

    unshared_llm = FixtureLlm(default="ko-")
    _run_all(
        _view_node(InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=1)]), unshared_llm),
        _two_episode_spec(),
    )

    assert len(shared_llm.calls) > 0
    assert len(shared_llm.calls) < len(unshared_llm.calls)


def _five_episode_spec():
    from orchestration.job import EpisodeRange, JobSpec, JobType

    return JobSpec(
        job_id=uuid.UUID(int=8), job_type=JobType.ONBOARDING, anime_id=42,
        episode_range=EpisodeRange(1, 5),
    )


def _two_episode_spec():
    from orchestration.job import EpisodeRange, JobSpec, JobType

    return JobSpec(
        job_id=uuid.UUID(int=7), job_type=JobType.ONBOARDING, anime_id=42,
        episode_range=EpisodeRange(1, 2),
    )


def _ctx(spec):
    return NodeContext(
        job=spec, config=None, observer=RunObserver.for_job(spec.job_id, CollectingAlertSink())
    )


def _run_all(node, spec):
    ctx = _ctx(spec)
    for unit in node.plan(spec, None):
        node.run(unit, ctx)
    return node.verdict(spec)


def test_node_verdict_reports_full_isolation_ratio_when_every_view_is_isolated():
    """: localize 전면 실패 = 뷰 100% 격리 → 격리율 1.0(분모 = 계획 뷰 수, 0 고정 보고 아님)."""
    repo = InMemoryMaterializeRepo(
        deltas=[_clue_delta("d1", n=1, desc="untranslatable"), _clue_delta("d2", n=2, desc="untranslatable")]
    )
    node = _view_node(repo, FixtureLlm(fail_on={"untranslatable"}))

    verdict = _run_all(node, _two_episode_spec())

    assert verdict.isolation_denominator == 2  # 계획 뷰 수(N 2 × 언어 1 × 블록 1)
    assert verdict.isolated_count == 2
    assert verdict.isolation_ratio == 1.0  # 러너 전환 임계 집행의 재료 — 0 고정이면 succeeded로 샌다


def test_node_verdict_reports_zero_isolation_ratio_with_planned_denominator_when_clean():
    """분모만 채우고 분자를 계획 수로 고정하지 않는다 — clean 잡은 격리 0 / 분모는 계획 뷰 수."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=1), _clue_delta("d2", n=2)])
    node = _view_node(repo)

    verdict = _run_all(node, _two_episode_spec())

    assert verdict.isolation_denominator == 2
    assert verdict.isolated_count == 0
    assert verdict.isolation_ratio == 0.0


def test_node_verdict_counts_planned_view_without_row_as_isolated():
    """산출물이 아예 없는 계획 단위도 격리로 센다 — 통과로 세면 단위 실패가 조용히 0이 된다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=1), _clue_delta("d2", n=2)])
    node = _view_node(repo)
    spec = _two_episode_spec()
    units = node.plan(spec, None)
    node.run(units[0], _ctx(spec))  # 두 번째 단위는 미산출(예외로 죽은 단위 모사)

    verdict = node.verdict(spec)

    assert verdict.isolation_denominator == 2
    assert verdict.isolated_count == 1
    assert verdict.isolation_ratio == 0.5


def test_node_plan_generates_units_per_boundary_lang_block():
    """plan = (작품×N×언어×블록) 단위 — coords 4튜플 보유(재개 축)."""
    from orchestration.job import EpisodeRange, JobSpec, JobType

    repo = InMemoryMaterializeRepo()
    node = MaterializeNode(
        repo,
        _config(),
        Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        blocks=[BLOCK_CLUE_BOARD, BLOCK_CHARACTER_GRAPH],
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize="p1"),
        langs=("en", "ko"),
    )
    spec = JobSpec(
        job_id=None,
        job_type=JobType.ONBOARDING,
        anime_id=42,
        episode_range=EpisodeRange(start=1, end=2),
    )
    units = node.plan(spec, None)
    assert len(units) == 2 * 2 * 2  # N(1,2) × lang(en,ko) × block(2)
    assert all("anime_id" in u.coords and "block_type" in u.coords for u in units)


# ── 해시 2층·멱등 소비처 ─────────────────────────
def test_node_persists_both_input_hashes_side_by_side():
    """: `materialized_view`에 전체 입력 해시와 프로즈 영향 해시를 병행 영속한다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    record = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)).record
    assert record.input_hash and record.prose_input_hash
    assert record.input_hash != record.prose_input_hash  # 데이터-only 성분만큼 다른 값


def _summary_title_context(title: str) -> ProjectionContext:
    return ProjectionContext(season_id=1, episode_id=5, episode_title=title)


def _summary_title_repo(title: str) -> InMemoryMaterializeRepo:
    """회차 요약 뷰 — 회차명은 프로젝션이 심는 데이터-only 성분이라 교정해도 프로즈 해시가 그대로다."""
    return InMemoryMaterializeRepo(
        deltas=[
            delta(
                "e1",
                block=BLOCK_EPISODE_SUMMARY,
                n=5,
                payload={
                    "synopsisText": "요약",
                    # 조각 셋 — 요약 조각 권고(셋 미만) 신호가 판정 신호와 섞이지 않게.
                    "summaryBase": [{"title": f"사건{i}", "description": f"내용{i}"} for i in range(3)],
                },
            )
        ],
        context=_summary_title_context(title),
    )


def test_node_music_view_is_never_sent_to_the_judge():
    """삽입곡 뷰는 카탈로그 값과 코드 링크뿐이라 심판을 부르지 않는다.

    지적해도 고칠 수 없고 신호만 거짓으로 선다.
    """
    repo = InMemoryMaterializeRepo(
        deltas=[_music_delta("m1", n=3)],
        song_rows=[song_link("op1", "곡1", episode=1)],
    )
    sink = RecordingQualitySink()
    judge = FixtureViewJudge([ViewJudgment(verdict="fail", findings=(ViewFinding("조립 일관성", "s1"),))])
    for lang in ("en", "ko"):
        key = ViewKey(42, 5, lang, BLOCK_MUSIC_RELEASES)
        outcome = _assemble(repo, key=key, judge=judge, quality_sink=sink)
        assert outcome.record.signal_harness is False
    assert sink.records == []


def test_node_skips_harness_rescoring_when_only_data_only_inputs_changed():
    """: 데이터-only 변경(링크 상태)만의 재물질화는 전체 해시만 바꾸고 심판을 재호출하지 않는다.

    직전 판정 스탬프는 **승계**한다 — 스킵만 하고 신호를 버리면 needs-human 뷰가 재물질화 한 번에
    검수 큐에서 조용히 빠진다(자동 승인 방향).
    """
    repo = _summary_title_repo("옛 제목")
    key = ViewKey(42, 5, "ko", BLOCK_EPISODE_SUMMARY)
    judge = FixtureViewJudge([ViewJudgment(verdict="fail", findings=(ViewFinding("조립 일관성", "s1"),))])
    sink = RecordingQualitySink()
    first = _assemble(repo, key=key, judge=judge, quality_sink=sink)
    assert first.record.signal_harness is True and first.harness_skipped is False

    # 회차명 교정 = 데이터-only 성분 변경(프로즈 불변).
    repo.context = _summary_title_context("고친 제목")
    second = _assemble(repo, key=key, judge=judge, quality_sink=sink)
    assert second.record.input_hash != first.record.input_hash  # 재생성은 수행
    assert second.record.prose_input_hash == first.record.prose_input_hash
    assert second.harness_skipped is True
    assert len(sink.records) == 1  # 심판 재호출 0(LLM 콜 0)
    assert second.record.signal_harness is True  # 직전 판정 승계


def test_node_rescoring_resumes_when_prose_inputs_change():
    """프로즈 영향 입력이 바뀌면 스킵이 풀린다 — 새 프로즈가 옛 판정을 물려받지 않는다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    judge = FixtureViewJudge([ViewJudgment(verdict="pass")])
    sink = RecordingQualitySink()
    _assemble(repo, key=key, judge=judge, quality_sink=sink)
    repo.deltas = [_clue_delta("d1", n=3, desc="교정된 단서", version=2)]
    outcome = _assemble(repo, key=key, judge=judge, quality_sink=sink)
    assert outcome.harness_skipped is False
    assert len(sink.records) == 2


def test_node_does_not_inherit_a_judge_unavailable_stamp():
    """: 무판정(judge_unavailable) 스탬프는 승계하지 않는다 — 재채점으로 돌린다.

    무판정은 「심판이 뷰를 보지 못했다」라 물려줄 판단이 없다. 승계하면 인프라 장애 신호가 프로즈
    불변 재물질화를 관통해 영구히 따라다닌다(실측: 쿼터 사고 구간의 무판정이 이튿날 성공 잡 산출
    전량에 판정 기록 0건인 채 물려졌다).
    """
    repo = _summary_title_repo("옛 제목")
    key = ViewKey(42, 5, "ko", BLOCK_EPISODE_SUMMARY)
    sink = RecordingQualitySink()
    down = FixtureViewJudge([ViewJudgment(verdict="fail", judge_unavailable=True)])
    first = _assemble(repo, key=key, judge=down, quality_sink=sink)
    assert first.record.signal_harness is True
    assert first.record.harness_stop_reason == "judge_unavailable"

    # 회차명 교정 = 데이터-only 성분 변경(프로즈 불변) — 실제 판정이었다면 승계 스킵 구간.
    repo.context = _summary_title_context("고친 제목")
    healthy = FixtureViewJudge([ViewJudgment(verdict="pass")])
    second = _assemble(repo, key=key, judge=healthy, quality_sink=sink)
    assert second.harness_skipped is False  # 물려줄 판단이 없다 — 스킵이 풀린다
    assert len(sink.records) == 2  # 재채점이 실제로 돌았다(LLM 콜 1)
    assert second.record.harness_stop_reason == "pass"
    assert second.record.signal_harness is False  # 실제 판정이 사고 신호를 대체한다


def test_node_inherited_view_reissues_the_inherited_stop_reason():
    """: 승계 행도 물려받은 정지 사유를 다시 찍는다 — 사슬 다음 재물질화가 스탬프 하나로 자격을 안다."""
    repo = _summary_title_repo("옛 제목")
    key = ViewKey(42, 5, "ko", BLOCK_EPISODE_SUMMARY)
    sink = RecordingQualitySink()
    judge = FixtureViewJudge([ViewJudgment(verdict="pass")])
    first = _assemble(repo, key=key, judge=judge, quality_sink=sink)
    assert first.record.harness_stop_reason == "pass"

    repo.context = _summary_title_context("고친 제목")
    second = _assemble(repo, key=key, judge=judge, quality_sink=sink)
    assert second.harness_skipped is True
    assert second.record.harness_stop_reason == "pass"  # 물려받은 사유가 끊기지 않는다
    assert len(sink.records) == 1  # 승계 스킵 자체는 종전대로(재호출 0)


def test_node_does_not_inherit_when_previous_stamp_is_empty():
    """: 스탬프 없는 판(구판·심판 미주입분)은 승계하지 않는다 — 모르는 것을 판정으로 읽지 않는다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = RecordingQualitySink()
    judge = FixtureViewJudge([ViewJudgment(verdict="pass")])
    _assemble(repo, key=key, judge=judge, quality_sink=sink)

    # 스탬프 열이 서기 전에 기록된 판을 재현한다(값이 없는 행 — 역채움 대상 밖).
    marker = (key.anime_id, key.boundary_n, key.lang, key.block_type)
    repo.views[marker] = dc_replace(repo.views[marker], harness_stop_reason="")

    outcome = _assemble(repo, key=key, judge=judge, quality_sink=sink)
    assert outcome.harness_skipped is False
    assert len(sink.records) == 2  # 프로즈 불변이어도 재채점한다
    assert outcome.record.harness_stop_reason == "pass"  # 재채점이 스탬프를 채운다


def test_node_quality_review_content_id_is_the_prose_hash():
    """: 뷰 대상의 content-addressed 축 = 프로즈 영향 해시(전체 입력 해시 아님)."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    judge = FixtureViewJudge([ViewJudgment(verdict="pass")])
    sink = RecordingQualitySink()
    outcome = _assemble(
        repo, key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD), judge=judge, quality_sink=sink
    )
    assert sink.records[0][2] == outcome.record.prose_input_hash


# ── 회차명 렌더 입력·링크 프로젝션 ────────────────────
def test_node_renders_the_episode_title_from_the_projection_context():
    """회차명이 payload 렌더 입력으로 소비된다(정본 = anime_meta — 브리지가 언어별로 고른다)."""
    repo = InMemoryMaterializeRepo(
        deltas=[
            delta(
                "e1",
                block=BLOCK_EPISODE_SUMMARY,
                n=5,
                payload={
                    "synopsisText": "요약",
                    "summaryBase": [{"title": "사건", "description": "내용"}],
                },
            )
        ],
        context=ProjectionContext(anime_title="원피스", season_id=1, episode_id=5, episode_title="5화 제목"),
    )
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_EPISODE_SUMMARY))
    assert outcome.record.payload["view"]["epTitle"] == "5화 제목"


def test_node_episode_title_correction_changes_the_hash_of_episode_summary_views_only():
    """: 회차명 교정은 episode-summary 뷰의 해시만 바꾼다 — 타 블록 뷰는 불변(반경 1:1)."""

    def _repo(title):
        return InMemoryMaterializeRepo(
            deltas=[
                _clue_delta("d1", n=3),
                delta(
                    "e1",
                    block=BLOCK_EPISODE_SUMMARY,
                    n=5,
                    payload={
                    "synopsisText": "요약",
                    "summaryBase": [{"title": "사건", "description": "내용"}],
                },
                ),
            ],
            context=ProjectionContext(season_id=1, episode_id=5, episode_title=title),
        )

    summary_key = ViewKey(42, 5, "ko", BLOCK_EPISODE_SUMMARY)
    clue_key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    old, new = _repo("옛 제목"), _repo("고친 제목")
    assert _assemble(old, key=summary_key).record.input_hash != _assemble(
        new, key=summary_key
    ).record.input_hash
    assert _assemble(old, key=clue_key).record.input_hash == _assemble(
        new, key=clue_key
    ).record.input_hash


def test_node_fills_song_links_in_the_music_view_payload():
    """: 06 뷰 payload가 승인 URL 우선·부재 시 fallback 검색 URL로 두 필드를 상시 채운다."""
    repo = InMemoryMaterializeRepo(
        deltas=[_music_delta("m1", n=3)],
        song_rows=[song_link("op1", "곡1", artist="가수", episode=1, youtube_url="https://youtu.be/vid")],
    )
    outcome = _assemble(repo, key=ViewKey(42, 5, "ko", BLOCK_MUSIC_RELEASES))
    item = outcome.record.payload["view"]["music"][0]
    assert item["youtubeLink"] == "https://youtu.be/vid"
    assert item["spotifyLink"].startswith("https://open.spotify.com/search/")
    assert is_valid_view(BLOCK_MUSIC_RELEASES, outcome.record.payload["view"])


def test_node_contract_schema_version_is_in_the_input_hash(monkeypatch):
    """: 계약(스키마) 개정 → 그 블록 뷰의 입력 해시 변경(다음 잡 자동 재물질화·백필 잡 불요).

    개정을 실 파일 수정 없이 재현하려면 버전 산출을 갈아 끼우는 수밖에 없다 — 계약 파일은 머지된
    정본이라 테스트가 고치지 않는다("스키마 파일 수정 금지").
    """
    from pipeline.materialize import node as node_module
    from pipeline.materialize.schema_registry import schema_content_hash

    assert schema_content_hash(BLOCK_CLUE_BOARD) != schema_content_hash(BLOCK_MUSIC_RELEASES)
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    before = _assemble(repo, key=key).record

    monkeypatch.setattr(node_module, "schema_content_hash", lambda block: f"{block}-rev2")
    after = _assemble(repo, key=key).record
    assert after.input_hash != before.input_hash
    # 계약 버전은 **프로즈 축**이다 — 계약이 번역 대상 문자열 집합과 심판 지적 자리 어휘를 정하므로,
    # 데이터-only로 두면 계약 개정 뒤 뷰가 재물질화돼도 재채점이 조용히 스킵된다.
    assert after.prose_input_hash != before.prose_input_hash


# ── 01 회차 요약 조각 수 권고(검수 신호) ──────────────────────────────
def _summary_repo(fragments: int):
    return InMemoryMaterializeRepo(
        deltas=[
            delta(
                "e1",
                block=BLOCK_EPISODE_SUMMARY,
                n=5,
                payload={
                    "synopsisText": "요약",
                    "summaryBase": [
                        {"title": f"조각{index}", "description": "본문"}
                        for index in range(fragments)
                    ],
                },
            )
        ]
    )


def test_summary_with_a_single_fragment_is_routed_to_human_review():
    """조각 1개는 회차 전체가 한 문단으로 눌린 산출인데 계약이 개수를 안 재 무증상 통과했다.

    개수를 코드가 강제하면 없는 조각을 지어내거나 실재하는 사실을 버려야 하므로 판정이 아니라
    검수 신호로 세운다(계약·어휘 불변 — 게시를 막지 않는다).
    """
    outcome = _assemble(_summary_repo(1), key=ViewKey(42, 5, "ko", BLOCK_EPISODE_SUMMARY))
    assert outcome.record.signal_harness is True
    assert outcome.record.isolation_marker is None  # 신호지 격리가 아니다.


def test_summary_inside_the_recommended_fragment_range_stays_clean():
    outcome = _assemble(_summary_repo(3), key=ViewKey(42, 5, "ko", BLOCK_EPISODE_SUMMARY))
    assert outcome.record.signal_harness is False


def test_summary_with_no_fragment_is_routed_to_human_review():
    """조각 0개 = 요약 본문이 통째로 빈 뷰. 이것도 지금은 조용히 통과한다."""
    outcome = _assemble(_summary_repo(0), key=ViewKey(42, 5, "ko", BLOCK_EPISODE_SUMMARY))
    assert outcome.record.signal_harness is True


def test_a_view_whose_input_moved_is_not_an_artifact_that_went_missing():
    """`exists`와 다른 물음이다 — 상류가 정당하게 바뀌어 재생성이 필요한 것과, 기록만 남고 행이
    사라진 것은 다른 사건이다. 둘을 같게 보면 새 회차 하나가 과거 경계 뷰 40장의 해시를 움직일 때
    드리프트 경보도 40건이 된다."""
    from pipeline.materialize.node import view_unit

    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    node = _view_node(repo)
    unit = view_unit(key)
    assert node.artifact_missing(unit) is True  # 아직 만든 적이 없다

    _assemble(repo, key=key)

    assert node.artifact_missing(unit) is False  # 행이 생겼다 — 낡든 아니든 있는 것이다


def test_an_isolated_view_is_not_treated_as_an_existing_artifact():
    """격리된 판은 산출물이 아니다 — 그렇게 세면 재시도가 필요한 뷰가 재시도에서 빠진다.

    실측(진격의 거인 3차 발주): 어제 번역 실패로 격리된 한국어 뷰 147개가 입력 해시 일치로 전량
    스킵됐고, 스킵이 옛 격리 플래그를 승계하는 탓에 격리율 0.294가 그대로 다시 서 **아무 일도 하지
    않고** 차단됐다. 격리가 많았던 잡이 재발주로 회복할 수 없는 구조였다.

    같은 노드로 만들어 비교한다 — 입력 해시가 일치하는 상태에서 격리 여부만 단정에 남긴다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, desc="untranslatable")])
    node = _view_node(repo, FixtureLlm(fail_on={"untranslatable"}))
    spec = _five_episode_spec()
    unit = next(
        u for u in node.plan(spec, None) if _key_from_coords(u.coords).boundary_n == 5
    )

    node.run(unit, _ctx(spec))

    stored = repo.get_view(_key_from_coords(unit.coords))
    assert stored is not None and stored.is_isolated is True  # 번역 실패로 격리된 판
    assert node.exists(unit) is False  # 격리분은 재시도 대상 — 스킵 자격 없음


def test_a_clean_view_with_the_same_input_still_skips():
    """정상 판은 종전대로 스킵된다 — 격리 예외가 멀쩡한 재사용까지 깨면 매 잡이 전량 재물질화다.

    같은 노드로 만들어 비교한다(입력 해시 축을 노드 자신이 쥐게 해서, 픽스처 해시 어긋남이 아니라
    격리 규칙만 단정에 남긴다).
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, desc="fine")])
    node = _view_node(repo)
    spec = _five_episode_spec()
    unit = next(
        u for u in node.plan(spec, None) if _key_from_coords(u.coords).boundary_n == 5
    )
    assert node.exists(unit) is False  # 아직 만든 적이 없다

    node.run(unit, _ctx(spec))

    stored = repo.get_view(_key_from_coords(unit.coords))
    assert stored is not None and stored.is_isolated is False
    assert node.exists(unit) is True  # 정상 판은 스킵 자격이 있다


def _cast_member(name: str, ref: str):
    from pipeline.cast import CastMember

    return CastMember(
        entity_ref=ref, name_full=name, role="MAIN", alt_names=(), alt_spoiler_names=()
    )


def test_node_verdict_persists_the_cast_gate_outcome_and_marks_a_transition():
    """잡 판정 시점에 게이트 관측(발동·대조율·드롭 목록)이 작품 축 1행으로 영속되고, 발동
    전이가 판정 detail(단계 행 영속)에 남는다 — 종전 실효 표면 0(개수 2칸조차 러너가 버림).

    전이 1회 = 그 작품 전 뷰 재물질화(비용)라, 진동 빈도의 실측이 히스테리시스 폭 결정에
    선행한다 — 지금은 관측만(값 🔴 방침).
    """
    repo = InMemoryMaterializeRepo(
        deltas=[_clue_delta("d1", n=1)],
        names=[
            entity_name("42:character:mina", "Mina", reveal=1, lang="en"),
            entity_name("42:character:ghost", "Ghost", reveal=1, lang="en"),
        ],
        cast_rows=[_cast_member("Mina", "42:character:mina")],
    )
    node = _view_node(repo)
    verdict = _run_all(node, _two_episode_spec())

    outcome = repo.cast_gate_outcome(42)
    assert outcome is not None
    assert outcome.active is True  # 확신 2명 중 1명 매칭 = 0.5 ≥ 임계 0.5
    # 무매칭은 드롭이 아니다 — 표출을 유지한 채 검수 대상 목록(unmatched)으로 따로 남는다.
    assert outcome.dropped == ()
    assert outcome.unmatched == ("42:character:ghost",)
    assert verdict.detail["cast_gate_drops"] == 0
    assert verdict.detail["cast_gate_unmatched"] == 1
    assert verdict.detail["cast_gate_transitioned"] is False  # 직전 관측 없음 = 전이 아님

    repo.cast_rows.clear()  # 목록 소실 — 게이트 꺼짐(fail-safe) = 발동 전이.
    verdict2 = _run_all(_view_node(repo), _two_episode_spec())
    assert repo.cast_gate_outcome(42).active is False
    assert verdict2.detail["cast_gate_transitioned"] is True


def test_sole_alias_graph_node_gets_the_cast_portrait_and_the_judge_agrees():
    """체인소 맨 실측 — 「Bat Devil」 노드는 단독 별칭으로 서는데 초상(「Koumori no Akuma」 id 자산)이
    비었다. 저장소가 낸 원어 이름 첫 호출 회차가 게이트에 실려 초상이 붙고, 판별(`exists`)이 조립과 같은
    해시를 본다. 호출 근거가 늦어지면(재파생) 그 경계의 판은 산출물이 아니게 되어 다시 조립된다."""
    from pipeline.cast import CastMember

    bat = "42:character:bat-devil"
    core = {
        "characters": [
            {"entityId": bat, "alias": "", "groupTag": [], "description": "A devil.",
             "subDescription": [], "relations": []}
        ],
        "relationType": [],
        "relationLine": [],
    }
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CHARACTER_GRAPH, n=1, payload=core)],
        names=[entity_name(bat, "Bat Devil", reveal=1, lang="en")],
        asset_rows=[asset("42:character:koumori-no-akuma", "character/42/koumori.img", reveal=None)],
        cast_rows=[
            CastMember(entity_ref="42:character:koumori-no-akuma", name_full="Koumori no Akuma",
                       role="SUPPORTING", alt_names=("Bat Devil",)),
            _cast_member("Denji", "42:character:denji"),
        ],
        native_call_rows={42: {"42:character:koumori-no-akuma": 1}},
    )
    node = _view_node(repo, blocks=(BLOCK_CHARACTER_GRAPH,), langs=("en",))
    spec = _two_episode_spec()
    _run_all(node, spec)

    view = repo.get_view(ViewKey(42, 2, "en", BLOCK_CHARACTER_GRAPH))
    (node_row,) = view.payload["view"]["characters"]
    assert node_row["name"] == "Bat Devil"
    assert node_row["image"] == "character/42/koumori.img"
    unit = next(u for u in node.plan(spec, None) if _key_from_coords(u.coords).boundary_n == 2)
    assert node.exists(unit) is True

    repo.native_call_rows[42]["42:character:koumori-no-akuma"] = 3
    node.plan(spec, None)  # 실행 경계 — 게이트 메모를 새로 읽는다.
    assert node.exists(unit) is False


def _bat_devil_repo(native_call):
    from pipeline.cast import CastMember

    bat = "42:character:bat-devil"
    core = {
        "characters": [
            {"entityId": bat, "alias": "", "groupTag": [], "description": "A devil.",
             "subDescription": [], "relations": []}
        ],
        "relationType": [],
        "relationLine": [],
    }
    return InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CHARACTER_GRAPH, n=1, payload=core)],
        names=[entity_name(bat, "Bat Devil", reveal=1, lang="en")],
        asset_rows=[asset("42:character:koumori-no-akuma", "character/42/koumori.img", reveal=None)],
        cast_rows=[
            CastMember(entity_ref="42:character:koumori-no-akuma", name_full="Koumori no Akuma",
                       role="SUPPORTING", alt_names=("Bat Devil",)),
            _cast_member("Denji", "42:character:denji"),
        ],
        native_call_rows={42: {"42:character:koumori-no-akuma": native_call}},
    )


def test_registry_digest_moves_with_a_sole_alias_portrait_floor_only():
    """원어 이름 호출 회차는 delta 축이 없는 렌더 입력이라 레지스트리 지문에 실린다 — 단독 별칭 초상의 하한이
    바뀌면 지문이 움직이고, 초상과 무관한 인물의 새 호출은 움직이지 않는다. 설정 없이 부르면 종전 지문이다."""
    from pipeline.materialize.node import invalidate_cast_gate_cache, registry_digest

    repo = _bat_devil_repo(1)
    cfg = _config()
    before = registry_digest(repo, 42, cfg)
    assert before is not None
    assert registry_digest(repo, 42) is None  # 병합·사람 아닌 지칭이 없는 작품의 종전 지문

    repo.native_call_rows[42]["42:character:denji"] = 1  # 초상과 무관한 호출
    invalidate_cast_gate_cache(repo)
    assert registry_digest(repo, 42, cfg) == before

    repo.native_call_rows[42]["42:character:koumori-no-akuma"] = 5
    invalidate_cast_gate_cache(repo)
    assert registry_digest(repo, 42, cfg) != before


def test_a_moved_portrait_floor_sweeps_english_views_outside_the_requested_range():
    """재처리로 원어 이름 호출이 늦어지면(정체 노출 방향) 요청 구간 밖 원어 뷰도 후보가 되어 초상이 걷힌다 —
    번역 뷰는 매 잡 전 좌표를 다시 재므로, 원어 뷰만 구간에 묶이면 두 언어의 초상이 갈린다."""
    from orchestration.job import EpisodeRange
    from pipeline.assembly import RematerializeLedger, RematerializingMaterializeNode

    repo = _bat_devil_repo(1)
    repo.__class__ = type(
        "OrdinalRepo",
        (InMemoryMaterializeRepo,),
        {"ordinals": lambda self, _a: [1, 2, 3], "stale_compaction_views": lambda self, _a: []},
    )

    def wrapper():
        base = _view_node(repo, blocks=(BLOCK_CHARACTER_GRAPH,), langs=("en",))
        return RematerializingMaterializeNode(
            base, repo=repo, ledger=RematerializeLedger(), config=_config(), model_identity=_MODEL_ID,
            render_prompts=RenderPrompts(localize="p1"), langs=("en",), blocks=(BLOCK_CHARACTER_GRAPH,),
        )

    def spec(start, end):
        from orchestration.job import JobSpec, JobType

        return JobSpec(
            job_id=uuid.UUID(int=start * 10 + end), job_type=JobType.INCREMENTAL, anime_id=42,
            episode_range=EpisodeRange(start, end),
        )

    _run_all(wrapper(), spec(1, 3))
    key3 = ViewKey(42, 3, "en", BLOCK_CHARACTER_GRAPH)
    assert repo.get_view(key3).payload["view"]["characters"][0]["image"] == "character/42/koumori.img"

    repo.native_call_rows[42]["42:character:koumori-no-akuma"] = 5
    narrow = wrapper()
    planned = {_key_from_coords(u.coords).boundary_n for u in narrow.plan(spec(1, 1), None)}
    assert planned == {1, 2, 3}  # 하한 이동이 이미 산출된 원어 뷰 전체를 해시 비교에 올렸다
    _run_all(narrow, spec(1, 1))
    assert "image" not in repo.get_view(key3).payload["view"]["characters"][0]


def test_cast_gate_memo_reuses_one_read_per_boundary_and_resets_at_plan():
    """게이트 메모 — 같은 실행 경계 안 재계산 0(조립=판별이 같은 객체를 봄), 무효화 후 재독.

    뷰마다 판별·조립이 각각 EN 이름(N+1)×출연 목록을 재조회하던 반복의 제거이자, 동일값
    불변식(조립=판별)의 구조적 보장이다.
    """
    from pipeline.materialize.node import invalidate_cast_gate_cache

    class CountingRepo:  # 해시 가능(plain class) — 메모 대상. 테스트 dataclass 레포는 메모 밖.
        def __init__(self, inner):
            self.inner = inner
            self.name_reads = 0

        def entity_names(self, anime_id, lang):
            self.name_reads += 1
            return self.inner.entity_names(anime_id, lang)

        def character_cast(self, anime_id):
            return self.inner.character_cast(anime_id)

    inner = InMemoryMaterializeRepo(
        names=[entity_name("42:character:mina", "Mina", reveal=1, lang="en")],
        cast_rows=[_cast_member("Mina", "42:character:mina")],
    )
    repo = CountingRepo(inner)
    cfg = _config()
    first = cast_gate_for(repo, 42, cfg)
    second = cast_gate_for(repo, 42, cfg)
    assert first is second
    assert repo.name_reads == 1
    invalidate_cast_gate_cache(repo)
    cast_gate_for(repo, 42, cfg)
    assert repo.name_reads == 2


# ── 카드 결손 재시도 · 폐기 사유 영속 (진격의 거인 프로드 1~37화 실검수) ──────────────────
def _clue_delta_with_items(delta_id, *, n, items):
    # 회차 구간 카드의 본보기는 타임라인이다 — 단서정리는 의미 클러스터 축이라 임베딩 없이는 카드가 없다.
    return delta(
        delta_id,
        block=BLOCK_TIMELINE,
        n=n,
        payload={
            "timeline": [
                {"title": f"단서{n}-{i}", "description": f"본문 {i}"} for i in range(items)
            ]
        },
    )


def _en_unit(node, spec, *, boundary):
    return next(
        u
        for u in node.plan(spec, None)
        if _key_from_coords(u.coords).boundary_n == boundary
        and _key_from_coords(u.coords).lang == "en"
    )


class _FlakyCardLlm:
    """첫 런의 두 콜(첫 콜 + 형태 재호출)은 형태 위반(카드 수 불일치), 그다음부터는 정상 카드 — 「다음 런의
    재시도」를 재현한다."""

    def __init__(self) -> None:
        self.calls = 0

    def compact_cards(
        self, groups, *, block="", max_chars=0, violation="", language_violation="", shape_violation=""
    ):
        self.calls += 1
        if self.calls <= 2:
            return [{"title": "broken", "description": "x"}]
        return [
            {"group": index, "title": f"card {index}", "description": " ".join(group)}
            for index, group in enumerate(groups, start=1)
        ]


def test_a_view_whose_card_production_failed_is_retried_on_the_next_run():
    """카드를 못 실은 판은 산출물이 아니다 — 폐기·전송 실패는 입력 해시를 바꾸지 않아 종전에는 「같은
    해시의 산출물」로 스킵됐고, 원문 폴백이 영구화됐다(실측: 진격의 거인 33유닛이 8-31 런의 폐기 상태
    그대로 굳었다). 같은 노드로 두 번 돌려 두 번째 런이 카드를 만들고 그 뒤에야 스킵되는지 본다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta_with_items("d1", n=3, items=6)])
    llm = _FlakyCardLlm()
    node = MaterializeNode(
        repo,
        _config(),
        Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        blocks=[BLOCK_TIMELINE],
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize="p1"),
        langs=("en",),
        summary_llm=llm,
    )
    spec = _five_episode_spec()
    unit = _en_unit(node, spec, boundary=5)

    first = node.run(unit, _ctx(spec))
    assert first.detail["summary_missing"] is True
    assert first.detail["compaction_discard_reason"] == "card-shape"  # 사유가 상태 행에 남는다
    assert node.exists(unit) is False  # 폴백 판은 스킵 자격이 없다 — 다음 런이 다시 시도한다

    second = node.run(unit, _ctx(spec))
    assert second.detail["summary_missing"] is False
    assert second.detail["compaction_discard_reason"] == ""
    assert llm.calls == 3  # 첫 런 2콜(첫 콜 + 형태 재호출) + 둘째 런 1콜
    assert node.exists(unit) is True  # 카드를 실은 판은 종전대로 스킵된다


def test_a_view_below_the_compaction_threshold_is_not_retried_forever():
    """압축 비대상(항목 수 미달)은 카드가 없는 것이 정상이다 — 재시도 판정에 걸리면 매 런 재조립이다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta_with_items("d1", n=3, items=2)])
    node = MaterializeNode(
        repo,
        _config(),
        Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        blocks=[BLOCK_TIMELINE],
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize="p1"),
        langs=("en",),
        summary_llm=_FlakyCardLlm(),
    )
    spec = _five_episode_spec()
    unit = _en_unit(node, spec, boundary=5)
    node.run(unit, _ctx(spec))
    assert node.exists(unit) is True


def test_card_leak_count_reaches_the_step_detail():
    """카드가 품은 마스킹 대상 이름 수는 폐기가 아니라 관측으로 상태 행에 남는다."""
    repo = InMemoryMaterializeRepo(
        deltas=[_clue_delta_with_items("d1", n=3, items=6)],
        policy_rows=[name_policy("a:historia", "Historia", reveal_start=52)],
    )

    class _LeakyCardLlm:
        def compact_cards(
            self, groups, *, block="", max_chars=0, violation="", language_violation="", shape_violation=""
        ):
            return [
                {"group": index, "title": "T", "description": "Historia betrays."}
                for index, _ in enumerate(groups, start=1)
            ]

    node = MaterializeNode(
        repo,
        _config(),
        Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        blocks=[BLOCK_TIMELINE],
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize="p1"),
        langs=("en",),
        summary_llm=_LeakyCardLlm(),
    )
    spec = _five_episode_spec()
    unit = _en_unit(node, spec, boundary=5)
    result = node.run(unit, _ctx(spec))
    assert result.detail["compaction_leaks"] == 1
    assert result.detail["summary_missing"] is False
    assert node.exists(unit) is True


def test_a_node_without_a_summary_client_does_not_retry_card_production():
    """압축 LLM이 미주입인 노드는 카드를 만들 수 없다 — 재시도 판정을 열면 그 뷰가 매 런 재조립된다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta_with_items("d1", n=3, items=6)])
    node = MaterializeNode(
        repo,
        _config(),
        Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        blocks=[BLOCK_TIMELINE],
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize="p1"),
        langs=("en",),
    )
    spec = _five_episode_spec()
    unit = _en_unit(node, spec, boundary=5)
    node.run(unit, _ctx(spec))
    assert node.exists(unit) is True


# ── 빈 뷰·렌더 진실 신호 ────────────────────────────────────────────
def _single_ability_repo(user: str) -> InMemoryMaterializeRepo:
    """능력 delta 하나(사용자 `user`, delta층 하네스 표식 켜짐) + 출연 대조 게이트(에렌·미카사)."""
    return InMemoryMaterializeRepo(
        deltas=[
            delta(
                "odm",
                block=BLOCK_ABILITY_TABLE,
                n=1,
                fold_key="42:ability:odm",
                payload={
                    "block": "ability",
                    "rangeLabel": "",
                    "caption": "",
                    "rows": [
                        {"userEntityId": user, "ability": "ODM gear", "description": "wire mobility"}
                    ],
                },
                entity_ids=("42:ability:odm",),
                harness_needs_human=True,
            )
        ],
        names=[
            entity_name("42:character:eren", "Eren Yeager", reveal=1, lang="en"),
            entity_name("42:character:mikasa", "Mikasa Ackerman", reveal=1, lang="en"),
            entity_name("42:character:scouts", "Scout Regiment", reveal=1, lang="en"),
            entity_name("42:character:eren", "엘런 예거", reveal=1),
            entity_name("42:character:mikasa", "미카사 아커만", reveal=1),
            entity_name("42:character:scouts", "조사병단", reveal=1),
        ],
        cast_rows=[
            CastMember(entity_ref="42:cast:eren", name_full="Eren Yeager", role="MAIN"),
            CastMember(entity_ref="42:cast:mikasa", name_full="Mikasa Ackerman", role="MAIN"),
        ],
    )


def test_gated_empty_table_raises_no_harness_signal_and_skips_the_judge():
    """게이트가 행을 전부 비운 표 — 실리지 않은 delta의 표식·엔티티는 신호 모수가 아니고 심판은 안 부른다.

    실측(진격거 1화 능력표): 유일한 delta의 사용자가 조직이라 행 0개인데, 채점기가 빈 입력을
    무판정으로 돌려 「품질 지적」이, 그 delta의 delta층 표식과 용어 표기로 「임시 이름 표기」가 섰다.
    """
    repo = _single_ability_repo("42:character:scouts")
    judge = FixtureViewJudge([ViewJudgment(verdict="fail", judge_unavailable=True)])
    key = ViewKey(42, 1, "en", BLOCK_ABILITY_TABLE)
    outcome = _assemble(repo, key=key, judge=judge)
    assert outcome.record.payload["view"]["rows"] == []
    assert outcome.record.signal_harness is False
    assert outcome.record.harness_stop_reason == ""
    assert judge._i == 0  # 판정할 프로즈가 없다 — 심판 호출 0.
    # 번역 판이 상속하는 엔티티 집합에도 실리지 않은 delta는 없다(KO 「임시 이름 표기」의 모수).
    assert "42:ability:odm" not in outcome.record.source_snapshot["entity_ids"]
    # 판별이 조립과 같은 모수로 같은 해시를 낸다.
    localizer = Localizer(FixtureLlm(), model="gemini-3.5-flash")
    assert (
        prefix_input_hash(
            key,
            repo=repo,
            config=_config(),
            model_identity=_MODEL_ID,
            render_prompts=RenderPrompts(localize=localizer.prompt_version),
        )
        == outcome.record.input_hash
    )


def test_rendered_delta_marker_still_raises_the_harness_signal():
    """대조군 — 같은 delta가 실리면(사용자가 목록 인물) delta층 표식은 그대로 신호이고 심판도 돈다."""
    repo = _single_ability_repo("42:character:eren")
    judge = FixtureViewJudge([ViewJudgment(verdict="pass")])
    outcome = _assemble(repo, key=ViewKey(42, 1, "en", BLOCK_ABILITY_TABLE), judge=judge)
    assert [row["ability"] for row in outcome.record.payload["view"]["rows"]] == ["ODM gear"]
    assert outcome.record.signal_harness is True
    assert judge._i == 1
    assert "42:ability:odm" in outcome.record.source_snapshot["entity_ids"]
