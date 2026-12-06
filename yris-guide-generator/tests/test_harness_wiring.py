"""미배선 잔여 배선 회귀 — 판정 영속·뷰 재수리·자문·의심 큐·느린 루프.

재검수 실측의 문제는 「뷰 20건 중 19건이 needs-human인데 판정 상세가 DB에 0건」이었다. 이 스위트는
그 두 축을 못 박는다: ① 루프 종료 판정이 실제로 영속되고 무엇이 지적됐는지가 남는가 ② 재수리가
지적을 실제로 줄여 통과로 종결되면서 **게이트를 다시 통과**하는가.
"""

from __future__ import annotations

import uuid

import pytest
from harness.quality_review import InMemoryQualityReviewRecorder
from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.nodes import NodeContext
from pipeline.assembly import SemanticAdvisor, make_harness_slow_loop
from pipeline.materialize.config import MaterializeConfig
from pipeline.materialize.gates import MASK_TOKEN
from pipeline.materialize.harness_loop import ViewFinding, ViewJudgment
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import (
    BLOCK_CHARACTER_GRAPH,
    BLOCK_CLUE_BOARD,
    BLOCK_MUSIC_RELEASES,
    BLOCK_TIMELINE,
    ViewKey,
)
from pipeline.materialize.node import RenderPrompts, assemble_view, prose_hash_epoch
from pipeline.materialize.recipe import V120
from pipeline.materialize.semantic import InMemorySemanticReviewSink
from pipeline.materialize.view_repair import ViewRepairBinderImpl
from pipeline.store_bridge import (
    ExtractQualityReviewRecorder,
    ViewQualityReviewSink,
)

from tests.support.builders import make_spec
from tests.support.materialize import (
    FixtureLlm,
    FixtureSemanticLlm,
    FixtureViewJudge,
    InMemoryMaterializeRepo,
    delta,
    entity_name,
    name_policy,
)

_MODEL_ID = (("generation", "gemini-3.5-flash"), ("scoring", "gemini-3.1-pro"))
_RUBRIC = "rubric-v1"


class _NoteAwareLlm(FixtureLlm):
    """지적이 실린 재번역에는 다른 문장을 돌려주는 번역 픽스처 — 수리가 판을 **실제로** 바꾸게 한다.

    항등 픽스처로는 재번역 산출이 첫 번역과 같아 판이 그대로다. 그러면 하네스가 같은 판을 다시
    채점하지 않고 정체로 멈추므로, 「수리본도 게이트를 다시 탄다」류의 단정을 걸 판이 생기지 않는다.
    """

    def complete_structured(self, *, model, system, user, schema, purpose=""):
        if "직전 번역 지적" in user:
            self.calls.append(user)
            source = user.split("[text] ", 1)[-1]
            return self._envelope(f"수정됨:{source}")
        return super().complete_structured(
            model=model, system=system, user=user, schema=schema, purpose=purpose
        )


def _config(**kw) -> MaterializeConfig:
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


def _clue_delta(delta_id, *, n, items=None, **kw):
    payload = {"clue": items or [{"title": f"단서{n}", "description": "설명"}]}
    return delta(delta_id, block=BLOCK_CLUE_BOARD, n=n, payload=payload, **kw)


def _assemble(repo, *, key, llm=None, config=None, rubric="", model_identity=_MODEL_ID, **kw):
    localizer = Localizer(llm or FixtureLlm(), model="gemini-3.5-flash")
    return assemble_view(
        key,
        repo=repo,
        config=config or _config(),
        localizer=localizer,
        model_identity=model_identity,
        render_prompts=RenderPrompts(localize=localizer.prompt_version, judge=rubric),
        **kw,
    )


def _sink(recorder):
    return ViewQualityReviewSink(recorder=recorder, rubric_hash=_RUBRIC)


def _fail(*findings) -> ViewJudgment:
    return ViewJudgment(verdict="fail", confidence=0.4, findings=tuple(findings))


def _pass() -> ViewJudgment:
    return ViewJudgment(verdict="pass", confidence=0.9)


# ── ① 뷰층 판정 영속 ────────────────────────────────────────────────
def test_view_layer_verdict_is_persisted_with_the_findings_that_were_raised() -> None:
    """needs-human 뷰의 **지적 내용**이 DB 레코드에 남는다(종전엔 트레이스에만 있었다)."""
    recorder = InMemoryQualityReviewRecorder()
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    finding = ViewFinding(
        criterion="translation_quality", target="clue", reason="어색한 번역", evidence="7"
    )
    _assemble(
        repo,
        key=key,
        judge=FixtureViewJudge([_fail(finding)]),
        quality_sink=_sink(recorder),
    )
    (record,) = recorder.records
    assert record.layer == "view"
    assert record.block == BLOCK_CLUE_BOARD
    assert record.target_kind == "view"
    assert record.target_key == "42:5:ko:clue-board"
    assert record.decision == "fail"
    assert record.stop_reason == "no_progress"
    assert [(f.criterion, f.target, f.evidence_line) for f in record.findings] == [
        ("translation_quality", "clue", 7)
    ]


def test_the_persisted_finding_carries_the_section_the_judge_chose() -> None:
    """자리는 `section`이 진다 — 저장이 그 축을 빠뜨리면 기록만 보고는 어디가 문제였는지 모른다.

    빠뜨렸던 동안 심판이 자리를 제대로 채워 보낸 판정도 기록에서는 안 채운 것과 똑같이 보였다.
    """
    recorder = InMemoryQualityReviewRecorder()
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    _assemble(
        repo,
        key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
        judge=FixtureViewJudge(
            [
                _fail(
                    ViewFinding(
                        criterion="translation_quality",
                        section="clue",
                        target="어색하게 옮긴 그 문장",
                        reason="어색한 번역",
                    )
                )
            ]
        ),
        quality_sink=_sink(recorder),
    )

    (record,) = recorder.records
    (row,) = record.findings_json()
    assert row["section"] == "clue"
    assert row["target"] == "어색하게 옮긴 그 문장"


def test_view_verdict_content_id_is_the_view_key_and_prose_hash() -> None:
    """멱등 축 = 뷰 키 × 프로즈 영향 해시 — 데이터-only 변경엔 불변, 블록 간에는 갈린다."""
    recorder = InMemoryQualityReviewRecorder()
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    outcome = _assemble(
        repo, key=key, judge=FixtureViewJudge([_pass()]), quality_sink=_sink(recorder)
    )
    (record,) = recorder.records
    assert record.target_content_id == f"42:5:ko:clue-board#{outcome.record.prose_input_hash}"


def test_two_blocks_of_the_same_view_do_not_share_one_verdict_row() -> None:
    """같은 좌표의 두 블록 판정은 블록별로 남는다 — 멱등 축에 뷰 키가 들어 있어야 한다.

    종전엔 두 빈 블록의 프로즈 해시가 실제로 같아져서 그 충돌을 직접 재현할 수 있었다. 계약 버전이
    프로즈 축으로 올라간 뒤로는 블록 스키마 해시가 두 값을 갈라 충돌 자체가 안 난다 — 그래도 멱등
    축이 블록을 담는다는 계약은 그대로 확인한다. 빈 뷰는 이제 판정 대상이 아니므로 블록마다 항목을
    하나씩 싣는다.
    """
    recorder = InMemoryQualityReviewRecorder()
    repo = InMemoryMaterializeRepo(
        deltas=[
            _clue_delta("d1", n=3),
            delta(
                "t1",
                block=BLOCK_TIMELINE,
                n=3,
                payload={"timeline": [{"title": "Beat", "description": "b"}]},
            ),
        ]
    )
    hashes = set()
    for block in (BLOCK_CLUE_BOARD, BLOCK_TIMELINE):
        outcome = _assemble(
            repo,
            key=ViewKey(42, 5, "ko", block),
            judge=FixtureViewJudge([_pass()]),
            quality_sink=_sink(recorder),
        )
        hashes.add(outcome.record.prose_input_hash)
    assert len(hashes) == 2  # 계약 버전이 프로즈 축이라 블록 스키마가 두 해시를 가른다.
    assert len(recorder.records) == 2  # 그래도 판정은 블록별로 남는다.
    assert {r.block for r in recorder.records} == {BLOCK_CLUE_BOARD, BLOCK_TIMELINE}


def test_rescoring_the_same_view_content_keeps_exactly_one_row() -> None:
    """동일 대상×동일 루브릭 재채점은 덮어쓴다(멱등 — content_key 축)."""
    recorder = InMemoryQualityReviewRecorder()
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    for judgment in (_fail(ViewFinding(criterion="empty_value", target="clue")), _pass()):
        repo.views.clear()  # 승계 스킵을 우회해 실제 재채점을 강제한다.
        _assemble(
            repo, key=key, judge=FixtureViewJudge([judgment]), quality_sink=_sink(recorder)
        )
    assert len(recorder.records) == 1
    assert recorder.records[0].decision == "pass"  # 최신 판정이 남는다.


def test_a_new_rubric_version_gets_its_own_row_instead_of_overwriting() -> None:
    """루브릭 해시 변경 = 새 행(옛 채점 무효화). 판정 소실 0."""
    recorder = InMemoryQualityReviewRecorder()
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    for rubric in ("rubric-v1", "rubric-v2"):
        repo.views.clear()
        _assemble(
            repo,
            key=key,
            judge=FixtureViewJudge([_pass()]),
            quality_sink=ViewQualityReviewSink(recorder=recorder, rubric_hash=rubric),
        )
    assert sorted(r.rubric_hash for r in recorder.records) == ["rubric-v1", "rubric-v2"]


# ── ② 추출층 판정 영속 ──────────────────────────────────────────────
def _delta_store_with(facts, *, n=3, block="clue-board"):
    from pipeline.extract.delta import DeltaFact
    from pipeline.extract.store import InMemoryDeltaStore
    from pipeline.extract.vocab import Block, DeltaKind, Lane

    store = InMemoryDeltaStore()
    store.append_version(
        anime_id=42,
        episode_ordinal=n,
        block=Block(block),
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[
            DeltaFact(
                block=Block(block),
                kind=DeltaKind.NEW,
                fold_key=key,
                payload=payload,
                citations=(),
            )
            for key, payload in facts
        ],
    )
    return store


def _extract_review(**kw):
    from pipeline.extract.repair import Decision, QualityReviewRecord, StopReason

    base = {
        "anime_id": 42,
        "episode_ordinal": 3,
        "block": "clue-board",
        "layer": "delta",
        "decision": Decision.FAIL,
        "stop_reason": StopReason.K_REACHED,
        "confidence": 0.3,
        "rounds": 2,
    }
    base.update(kw)
    return QualityReviewRecord(**base)


def test_extract_layer_verdict_is_persisted_against_the_delta_chain_and_content() -> None:
    """추출층 판정이 delta 체인 논리 키 + 활성 버전 **내용 해시**로 영속된다."""
    recorder = InMemoryQualityReviewRecorder()
    store = _delta_store_with([("k1", {"title": "단서"})])
    bridge = ExtractQualityReviewRecorder(
        recorder=recorder, delta_store=store, rubric_hash=_RUBRIC
    )
    bridge.record(_extract_review())
    (record,) = recorder.records
    from pipeline.extract.vocab import Block

    version = store.active_version(42, 3, Block("clue-board"))
    assert record.layer == "delta"
    assert record.target_kind == "card"
    assert record.target_key == "42:3:clue-board"
    assert record.target_content_id == version.body_hash  # 본문 식별 정본 = 버전 행 민팅분(자체 산식 금지)
    assert record.stop_reason == "k_reached"
    assert record.rounds == 2
    # 지적이 없는 판정은 여전히 빈 목록이다 — 그때도 불합격 사유 문구는 비어 있을 수 없다
    # (실측에서 이 경로의 fail 10건이 findings=[]·사유 공백이었다).
    assert record.findings == ()
    assert record.stop_detail


def test_extract_layer_findings_reach_the_persisted_record() -> None:
    """추출층 불합격의 **무엇이**가 DB까지 간다 — 판정만 남기면 정체 사유를 되물을 때마다 실행을
    다시 해야 한다(실측: no_progress 2건이 지적 목록 없이 기록됐다)."""
    from pipeline.extract.repair import Finding

    recorder = InMemoryQualityReviewRecorder()
    store = _delta_store_with([("k1", {"title": "단서"})])
    bridge = ExtractQualityReviewRecorder(
        recorder=recorder, delta_store=store, rubric_hash=_RUBRIC
    )
    finding = Finding(
        criterion="topicality", target="clue:k1", reason="주제어가 카드 밖이다",
        evidence_line=7, repair_note="주제어를 카드 안 근거로 바꾼다",
    )
    bridge.record(_extract_review(findings=(finding,)))

    (record,) = recorder.records
    assert [f.criterion for f in record.findings] == ["topicality"]
    assert record.findings[0].target == "clue:k1"
    assert record.findings[0].evidence_line == 7
    # 추출층 채점은 카드 단위라 자리가 곧 target이다 — 없는 섹션을 지어내지 않는다.
    assert record.findings[0].section == ""
    assert record.findings_json()[0]["repair_note"] == "주제어를 카드 안 근거로 바꾼다"


def test_reextraction_with_identical_facts_reuses_the_same_row() -> None:
    """같은 내용 재추출 = 같은 content id → 재채점이 덮어쓴다(행 증식 0)."""
    from pipeline.extract.delta import DeltaFact
    from pipeline.extract.vocab import Block, DeltaKind, Lane

    recorder = InMemoryQualityReviewRecorder()
    store = _delta_store_with([("k1", {"title": "단서"})])
    bridge = ExtractQualityReviewRecorder(
        recorder=recorder, delta_store=store, rubric_hash=_RUBRIC
    )
    bridge.record(_extract_review())
    store.append_version(
        anime_id=42,
        episode_ordinal=3,
        block=Block("clue-board"),
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[
            DeltaFact(
                block=Block("clue-board"),
                kind=DeltaKind.NEW,
                fold_key="k1",
                payload={"title": "단서"},
                citations=(),
            )
        ],
    )
    bridge.record(_extract_review())
    assert len(recorder.records) == 1


def test_reextraction_with_changed_payload_gets_its_own_row() -> None:
    """키·종류가 같아도 payload가 다르면 별 행 — 앞 판정을 덮지 않는다(판정 소실 0)."""
    from pipeline.extract.delta import DeltaFact
    from pipeline.extract.vocab import Block, DeltaKind, Lane

    recorder = InMemoryQualityReviewRecorder()
    store = _delta_store_with([("k1", {"title": "단서"})])
    bridge = ExtractQualityReviewRecorder(
        recorder=recorder, delta_store=store, rubric_hash=_RUBRIC
    )
    bridge.record(_extract_review())
    store.append_version(
        anime_id=42,
        episode_ordinal=3,
        block=Block("clue-board"),
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[
            DeltaFact(
                block=Block("clue-board"),
                kind=DeltaKind.NEW,
                fold_key="k1",
                payload={"title": "다른 단서"},
                citations=(),
            )
        ],
    )
    bridge.record(_extract_review())
    assert len(recorder.records) == 2


def test_verdict_without_a_persisted_delta_version_is_skipped_instead_of_synthesized() -> None:
    """산출 없는 판정은 억지 키를 만들지 않고 기록을 건너뛴다(잘못된 멱등 축 금지)."""
    from pipeline.extract.store import InMemoryDeltaStore

    recorder = InMemoryQualityReviewRecorder()
    bridge = ExtractQualityReviewRecorder(
        recorder=recorder, delta_store=InMemoryDeltaStore(), rubric_hash=_RUBRIC
    )
    bridge.record(_extract_review())
    assert recorder.records == []


# ── ③ 뷰층 자기 도구 재수리 ────────────────────────────────────────
def test_a_later_pass_does_not_clear_a_finding_the_repair_never_touched() -> None:
    """심판이 다음 라운드에 통과를 줘도, 수리가 손대지 못한 지적은 게시본에 그대로 남아 있다.

    번역 레인은 항목을 지울 권한이 없어(항목 집합은 원어가 확정한다) 자리표시자 지적이 도구 밖으로
    떨어진다. 그 상태로 심판이 통과를 주면 종전에는 신호가 꺼진 채 게시됐다 — 같은 판정 프롬프트
    8회에 지적이 [1,1,2,1,0,1,1,2]로 흔들리고 그중 한 번이 합격이라, 그 한 번을 맞으면 결함이
    검수를 통째로 건너뛴다. 라운드 0 지적을 게시될 판에 대조해 남은 것을 신호로 올린다."""
    recorder = InMemoryQualityReviewRecorder()
    items = [
        {"title": "정상 단서", "description": "설명"},
        {"title": "TODO", "description": "TBD"},
    ]
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, items=items)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    outcome = _assemble(
        repo,
        key=key,
        llm=_NoteAwareLlm(),
        judge=FixtureViewJudge(
            [
                _fail(
                    ViewFinding(criterion="placeholder", target="clue"),
                    ViewFinding(
                        criterion="translation_quality", section="clue", target="설명", reason="어색하다"
                    ),
                ),
                _pass(),
            ]
        ),
        repair_binder=ViewRepairBinderImpl(),
        quality_sink=_sink(recorder),
    )
    assert outcome.harness.stop_reason == "pass"
    assert outcome.harness.rounds == 1
    assert outcome.record.signal_harness is True
    (record,) = recorder.records
    assert record.decision == "pass"


def test_the_repaired_view_is_what_gets_published() -> None:
    """수리본이 게시본이다 — 수리해 놓고 원본을 게시하면 판정 pass와 payload가 갈린다."""
    items = [
        {"title": "정상 단서", "description": "설명"},
        {"title": "TODO", "description": "TBD"},
    ]
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, items=items)])
    outcome = _assemble(
        repo,
        key=ViewKey(42, 5, "en", BLOCK_CLUE_BOARD),
        judge=FixtureViewJudge(
            [_fail(ViewFinding(criterion="placeholder", target="clue")), _pass()]
        ),
        repair_binder=ViewRepairBinderImpl(),
    )
    titles = [c["title"] for c in outcome.record.payload["view"]["clue"]]
    assert "TODO" not in titles
    assert len(titles) == 1


def test_a_repair_that_never_passes_keeps_the_original_view_and_flags_needs_human() -> None:
    """수리 실패는 원본 유지 + needs-human(파괴 금지). 지적이 안 줄면 채택도 없다."""
    items = [
        {"title": "정상 단서", "description": "설명"},
        {"title": "TODO", "description": "TBD"},
    ]
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, items=items)])
    outcome = _assemble(
        repo,
        key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
        judge=FixtureViewJudge([_fail(ViewFinding(criterion="placeholder", target="clue"))]),
        repair_binder=ViewRepairBinderImpl(),
    )
    assert outcome.harness.needs_human is True
    assert outcome.record.signal_harness is True
    titles = [c["title"] for c in outcome.record.payload["view"]["clue"]]
    assert "TODO" in titles  # 원본 그대로 — 수리본을 게시하지 않았다.


def test_the_repaired_view_still_carries_the_masking_the_gate_applied() -> None:
    """수리본도 gate①·②를 다시 탄다 — 마스킹이 수리로 풀리지 않는다(게이트 우회 금지)."""
    core = {
        "characters": [
            {
                "entityId": "villain",
                "alias": "정체불명",
                "groupTag": [],
                "description": "적",
                "subDescription": [],
                "relations": [],
            },
            {
                "entityId": "extra",
                "alias": "TODO",
                "groupTag": [],
                "description": "TBD",
                "subDescription": [],
                "relations": [],
            },
        ],
        "relationType": [],
        "relationLine": [],
    }
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, payload=core)],
        names=[entity_name("villain", "빌런본명", reveal=1, lang="ko")],
        policy_rows=[name_policy("villain", "Villain", reveal_start=None, surfaces=("Villain",))],
    )
    outcome = _assemble(
        repo,
        key=ViewKey(42, 5, "ko", BLOCK_CHARACTER_GRAPH),
        llm=_NoteAwareLlm(),
        judge=FixtureViewJudge(
            [
                _fail(
                    ViewFinding(
                        criterion="translation_quality", section="characters", target="적", reason="어색"
                    )
                ),
                _pass(),
            ]
        ),
        repair_binder=ViewRepairBinderImpl(),
    )
    payload = outcome.record.payload
    assert outcome.harness.stop_reason == "pass"
    assert "수정됨:" in str(payload)  # 수리본이 게시본이다
    assert "빌런본명" not in str(payload)  # 수리 뒤에도 마스킹 유지.
    assert MASK_TOKEN in str(payload)
    assert outcome.record.masked_surfaces == ("빌런본명",)
    assert outcome.record.mask_token_count >= 1


def test_a_repair_that_would_empty_the_section_is_rejected() -> None:
    """섹션을 통째로 비우는 편집은 수리가 아니다(내용 삭제로 지적을 없애는 퇴화 차단)."""
    items = [{"title": "TODO", "description": "TBD"}]
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, items=items)])
    outcome = _assemble(
        repo,
        key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
        judge=FixtureViewJudge([_fail(ViewFinding(criterion="placeholder", target="clue"))]),
        repair_binder=ViewRepairBinderImpl(),
    )
    assert outcome.harness.needs_human is True
    assert len(outcome.record.payload["view"]["clue"]) == 1


def test_translation_findings_retranslate_without_reusing_the_failed_cache_entry() -> None:
    """번역 지적은 캐시를 우회해 다시 번역한다 — 실패 번역을 재사용하면 지적이 영영 안 준다."""
    from pipeline.materialize.localize import InMemoryTranslationCacheStore, translation_namespace

    llm = FixtureLlm(default="ko:")
    localizer = Localizer(llm, model="gemini-3.5-flash")
    store = InMemoryTranslationCacheStore()
    cache = store.cache_for(translation_namespace(lang="ko"))
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    assemble_view(
        ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
        repo=repo,
        config=_config(),
        localizer=localizer,
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
        judge=FixtureViewJudge(
            [_fail(ViewFinding(criterion="translation_quality", target="clue")), _pass()]
        ),
        repair_binder=ViewRepairBinderImpl(),
        translation_cache=cache,
    )
    # 같은 원문이 두 번 번역됐다 = 캐시 우회가 실제로 일어났다(1회면 캐시 재사용).
    assert llm.calls.count(llm.calls[0]) >= 2


def test_a_repaired_view_is_restored_and_inherits_on_rematerialization() -> None:
    """채택된 수리는 재조립 때 되살아난다 — 수리 전 판으로 돌아가 같은 지적·같은 수리를 되풀이하지 않는다.

    원어 판은 수리 전 원천의 지문을 보존분에 남기고, 다음 조립의 수리 전 원천이 같으면 스냅샷의 수리본
    원천으로 레인을 다시 태운다(LLM 0). 그 판의 심판 입력 지문이 직전 게시 판정의 것과 같으므로 판정도
    물려받는다.
    """
    items = [
        {"title": "정상 단서", "description": "설명"},
        {"title": "TODO", "description": "TBD"},
    ]
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, items=items)])
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    script = [_fail(ViewFinding(criterion="placeholder", target="clue")), _pass()]
    first = _assemble(
        repo, key=key, judge=FixtureViewJudge(script), repair_binder=ViewRepairBinderImpl()
    )
    assert first.record.harness_repair_rounds == 1
    assert first.record.repair_memo.get("pre_repair")

    judge = _CountingJudge()
    second = _assemble(repo, key=key, judge=judge, repair_binder=ViewRepairBinderImpl())
    assert judge.calls == 0
    assert second.harness_skipped is True
    titles = [c["title"] for c in second.record.payload["view"]["clue"]]
    assert "TODO" not in titles  # 수리본이 다시 게시본이다(수리 전으로 되돌지 않는다).
    assert second.record.payload == first.record.payload
    assert second.record.repair_memo == first.record.repair_memo


def test_a_repaired_view_is_rescored_when_its_pre_repair_source_changed() -> None:
    """수리 전 원천이 바뀌었으면 옛 수리를 되살리지 않는다 — 수리의 출발점이 달라졌다."""
    items = [
        {"title": "정상 단서", "description": "설명"},
        {"title": "TODO", "description": "TBD"},
    ]
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, items=items)])
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    script = [_fail(ViewFinding(criterion="placeholder", target="clue")), _pass()]
    _assemble(repo, key=key, judge=FixtureViewJudge(script), repair_binder=ViewRepairBinderImpl())
    changed = [{"title": "다른 단서", "description": "바뀐 설명"}, *items[1:]]
    repo.deltas = [_clue_delta("d1", n=3, items=changed)]

    judge = _CountingJudge()
    second = _assemble(repo, key=key, judge=judge, repair_binder=ViewRepairBinderImpl())
    assert judge.calls == 1
    assert second.harness_skipped is False


def test_an_unrepaired_view_still_inherits_its_verdict_without_a_second_judge_call() -> None:
    """수리 0회 뷰는 종전대로 승계한다(데이터-only 재물질화에 상위 티어 재호출 0)."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    judge = FixtureViewJudge([_pass()])
    first = _assemble(repo, key=key, judge=judge, repair_binder=ViewRepairBinderImpl())
    assert first.record.harness_repair_rounds == 0
    second = _assemble(repo, key=key, judge=judge, repair_binder=ViewRepairBinderImpl())
    assert second.harness_skipped is True


def test_a_repaired_view_keeps_the_authoritative_display_name_untranslated() -> None:
    """수리 재실행이 resolve 보호 표면을 승계한다 — 승계 없이 돌면 공식 인물명이 번역기로 들어간다."""
    core = {
        "characters": [
            {
                "entityId": "hero",
                "alias": "정체불명",
                "groupTag": [],
                "description": "주인공",
                "subDescription": [],
                "relations": [],
            },
            {
                "entityId": "extra",
                "alias": "TODO",
                "groupTag": [],
                "description": "TBD",
                "subDescription": [],
                "relations": [],
            },
        ],
        "relationType": [],
        "relationLine": [],
    }
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, payload=core)],
        names=[
            entity_name("hero", "쿠로사키이치고", reveal=1, lang="ko"),
            entity_name("extra", "엑스트라", reveal=1, lang="ko"),
        ],
    )
    outcome = _assemble(
        repo,
        key=ViewKey(42, 5, "ko", BLOCK_CHARACTER_GRAPH),
        llm=_NoteAwareLlm(default="번역됨:"),
        # 번역 레인의 수리는 **재번역뿐**이다(EN-first — 항목 편집은 원어 소관). 재번역 재실행도
        # 레인을 통째로 다시 타므로 보호 표면 승계가 같은 조항으로 걸린다.
        judge=FixtureViewJudge(
            [
                _fail(
                    ViewFinding(
                        criterion="translation_quality",
                        section="characters",
                        target="번역됨:주인공",
                        reason="어색",
                    )
                ),
                _pass(),
            ]
        ),
        repair_binder=ViewRepairBinderImpl(),
    )
    assert outcome.harness.stop_reason == "pass"
    names = [c["name"] for c in outcome.record.payload["view"]["characters"]]
    # 권위 표기 그대로(번역 산출로 갈리지 않는다). 두 인물 다 남는다 — 항목 제거는 번역 레인의
    # 권한이 아니다(항목 집합은 원어가 확정한다).
    assert names == ["쿠로사키이치고", "엑스트라"]


def test_repair_drops_exactly_what_the_deterministic_checker_flags() -> None:
    """수리 판별이 심판의 결정적 검사기와 같은 규약을 쓴다 — 구두점 인접 플레이스홀더도 잡는다."""
    from harness.checkers import ScoringCard, check_placeholder
    from harness.vocab import Layer
    from pipeline.materialize.view_repair import _is_degenerate_item

    for text in ("TODO: 확인 필요", "(TBD)", "다음 화에서 밝혀진다 — TODO.", "TODO-list 정리"):
        item = {"title": text, "description": "설명"}
        judged = bool(check_placeholder(Layer.VIEW, ScoringCard(key="k", content=text)))
        assert judged is True
        assert _is_degenerate_item(item) is judged


def test_repair_keeps_items_that_carry_no_prose_at_all() -> None:
    """문자열 리프가 없는 구조 항목(회차 좌표만)은 판정 대상이 아니다 — 지우면 정상 데이터 소실."""
    from pipeline.materialize.view_repair import _is_degenerate_item

    assert _is_degenerate_item({"startEp": 3, "endEp": None}) is False
    assert _is_degenerate_item({"title": "", "description": ""}) is True


def test_translation_repair_only_reprices_the_flagged_section() -> None:
    """지적 섹션 원문만 캐시에서 비운다 — 레인 전 문자열 재번역은 비용이자 뷰 간 표기 분기다."""
    from pipeline.materialize.localize import TranslationCache
    from pipeline.materialize.node import LanePipeline
    from pipeline.materialize.view_repair import _with_targets_uncached

    cache = TranslationCache(entries={"지적된 문장": "a", "무관한 문장": "b"})
    lane = LanePipeline(
        block=BLOCK_CLUE_BOARD,
        boundary_n=5,
        lang="ko",
        resolver=None,
        ctx=None,
        glossary=(),
        masked_surfaces=(),
        localizer=None,
        cache=cache,
    )
    core = {"clue": [{"t": "지적된 문장"}], "other": [{"t": "무관한 문장"}]}
    fresh = _with_targets_uncached(lane, core, (("clue", "지적된 문장"),))
    assert fresh.cache.get("지적된 문장") is None  # 재번역 대상
    assert fresh.cache.get("무관한 문장") == "b"  # 공유 캐시 값 유지
    assert cache.entries["지적된 문장"] == "a"  # 공유 캐시는 손대지 않는다


def test_translation_repair_narrows_to_the_quoted_string_inside_a_section() -> None:
    """반경이 섹션 통째면 문장 하나 지적에 그 섹션 전부가 다시 번역된다.

    실측: 수리 라운드가 돌기 시작하자 번역 콜이 148 → 277로 늘었고 그중 131건이 완전히 같은
    프롬프트의 재호출이었다. 심판은 문제가 된 문자열을 이미 알려 주고 있었다.
    """
    from pipeline.materialize.localize import TranslationCache
    from pipeline.materialize.node import LanePipeline
    from pipeline.materialize.view_repair import _with_targets_uncached

    cache = TranslationCache(entries={"고칠 문장": "a", "같은 섹션의 멀쩡한 문장": "b"})
    lane = LanePipeline(
        block=BLOCK_CLUE_BOARD, boundary_n=5, lang="ko", resolver=None, ctx=None,
        glossary=(), masked_surfaces=(), localizer=None, cache=cache,
    )
    core = {"clue": [{"t": "고칠 문장"}, {"t": "같은 섹션의 멀쩡한 문장"}]}

    fresh = _with_targets_uncached(lane, core, (("clue", "고칠 문장"),))

    assert fresh.cache.get("고칠 문장") is None  # 이것만 다시 번역
    assert fresh.cache.get("같은 섹션의 멀쩡한 문장") == "b"  # 옆 문장은 그대로


def test_a_quote_that_matches_nothing_retranslates_nothing_and_a_near_quote_hits_one_string() -> None:
    """못 맞힌 인용문은 절 전체를 다시 번역하지 않는다 — 지적도 못 실은 재추첨이 멀쩡한 문장까지 새로
    뽑아 새 지적을 불렀다. 조금 바꿔 인용한 문장은 가장 많이 겹치는 문자열 하나만 다시 옮긴다."""
    from pipeline.materialize.localize import TranslationCache
    from pipeline.materialize.node import LanePipeline
    from pipeline.materialize.view_repair import _with_targets_uncached

    entries = {"Sentence one.": "베르틀트는 초대형 거인의 형태를 유지한다.", "Sentence two.": "문장 둘"}
    lane = LanePipeline(
        block=BLOCK_CLUE_BOARD, boundary_n=5, lang="ko", resolver=None, ctx=None,
        glossary=(), masked_surfaces=(), localizer=None, cache=TranslationCache(entries=dict(entries)),
    )
    core = {"clue": [{"t": "Sentence one."}, {"t": "Sentence two."}]}

    untouched = _with_targets_uncached(lane, core, (("clue", "어디에도 없는 인용"),), entries)
    assert untouched.cache.get("Sentence one.") is not None
    assert untouched.cache.get("Sentence two.") is not None

    near = _with_targets_uncached(lane, core, (("clue", "베르토트는 초대형 거인의 형태를 유지"),), entries)
    assert near.cache.get("Sentence one.") is None
    assert near.cache.get("Sentence two.") is not None

    # 섹션 없는 옛 판정(인용문 = 절 이름)은 종전대로 절 전체다.
    whole = _with_targets_uncached(lane, core, (("clue", "clue"),), entries)
    assert whole.cache.get("Sentence one.") is None and whole.cache.get("Sentence two.") is None


def test_quote_location_is_shared_safe_and_conservative() -> None:
    """인용문 자리 찾기 — 빈 문자열에 죽지 않고, 지적과 재번역이 같은 문자열에 붙고, 절 이름을 잘못 단
    인용문은 통째 일치로 찾고, 짧은 인용문은 이름 꼬리 하나로 엉뚱한 문장을 고르지 않는다."""
    from pipeline.materialize.view_repair import _locate_finding, _locate_quote, _located_notes

    sentence = "Eren confronts Reiner in the basement beneath the stage."
    rendered = {
        sentence: "엘런은 무대 바로 뒤 지하실에서 라이너 브라운과 대면한다.",
        "Other event happens.": "다른 일이 일어난다.",
        "Eren": "에렌",
        "Reiner": "라이너",
        "Armin pins Bertholdt so Eren Yeager can strike.": (
            "아르민은 베르톨트를 묶어 엘런 예거가 기습하게 한다."
        ),
    }
    core = {
        "timeline": [sentence, "Other event happens.", ""],
        "characters": [{"name": "Eren"}, {"name": "Reiner"}],
        "clue": ["Armin pins Bertholdt so Eren Yeager can strike."],
    }
    quote = "에렌은 무대 바로 뒤 지하실에서 라이너와 대면한다"
    # 빈 문자열 원문이 섞여도 죽지 않는다.
    assert _locate_quote(core["timeline"], quote, rendered) == [core["timeline"][0]]
    # 지적도 재번역 대상과 같은 문자열에 붙는다(다른 절의 짧은 이름 「Eren」에 붙지 않는다).
    finding = ViewFinding(
        criterion="translation_quality", section="timeline", target=quote, repair_hint="엘런"
    )
    assert [source for source, _ in _located_notes([finding], core, rendered)] == [core["timeline"][0]]
    # 절 이름을 잘못 단 인용문은 뷰 전체에서 통째로 품은 문자열을 찾는다.
    exact = "아르민은 베르톨트를 묶어 엘런 예거가 기습하게"
    assert _locate_finding(core, "timeline", exact, rendered) == [core["clue"][0]]
    # 짧은 인용문은 최근접을 하지 않는다(「예거」 꼬리 하나로 엉뚱한 문장을 고르지 않는다).
    assert _locate_finding(core, "clue", "지크 예거", rendered) == []


def test_an_unlocated_quote_does_not_help_a_masked_sibling_exempt_the_section() -> None:
    """자리를 못 찾은 인용문은 일시 실패다 — 같은 절의 마스킹 유래 지적과 합쳐 그 절을 수리 불가로 면제하지
    않는다. 판이 그대로라 정체로 닫히고, 검수 사유에는 「자리를 못 찾음」이 보인다."""
    tools = []

    class _Recording(ViewRepairBinderImpl):
        def bind(self, *args, **kwargs):
            tool = super().bind(*args, **kwargs)
            tools.append(tool)
            return tool

    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    masked = ViewFinding(criterion="translation_quality", section="clue", target="[???]가 남긴 단서")
    lost = ViewFinding(
        criterion="translation_quality",
        section="clue",
        target="어디에도 없는 한참 긴 인용 문장입니다",
        reason="어색",
    )
    outcome = _assemble(
        repo,
        key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
        judge=FixtureViewJudge([_fail(masked, lost), _pass()]),
        repair_binder=_Recording(),
    )
    assert outcome.harness.stop_reason == "no_progress"
    (tool,) = tools
    assert tool.unroutable_keys == set()
    assert "translation_quality:clue:unlocated" in tool.unrouted


def test_a_translation_finding_whose_quote_is_nowhere_goes_to_review_without_a_reroll() -> None:
    """자리를 못 찾은 번역 지적은 다시 번역하지 않는다 — 판이 그대로라 정체로 닫고 사람에게 남긴다."""
    llm = _NoteAwareLlm()
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    outcome = _assemble(
        repo,
        key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
        llm=llm,
        judge=FixtureViewJudge(
            [
                _fail(
                    ViewFinding(
                        criterion="translation_quality",
                        section="clue",
                        target="어디에도 없는 인용",
                        reason="어색",
                    )
                ),
                _pass(),
            ]
        ),
        repair_binder=ViewRepairBinderImpl(),
    )
    assert outcome.harness.stop_reason == "no_progress"
    assert outcome.harness.needs_human is True
    assert len(llm.calls) == len(set(llm.calls))  # 같은 요청을 다시 보내는 재추첨이 없었다


def test_verdict_findings_describe_the_published_view_when_the_repair_is_dropped() -> None:
    """수리본이 버려지면 게시본은 원본이다 — 기록되는 지적도 라운드 0(원본) 판정이어야 한다."""
    recorder = InMemoryQualityReviewRecorder()
    items = [
        {"title": "정상 단서", "description": "설명"},
        {"title": "TODO", "description": "TBD"},
    ]
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, items=items)])
    # 대상은 **뷰에 실제로 있는 문자열**이어야 한다 — 없는 문자열은 해소 판정에서 「사라졌다」로
    # 읽혀 채택 갈래로 새고, 이 테스트가 보려는 폐기 조합이 안 만들어진다.
    round0 = _fail(
        ViewFinding(criterion="placeholder", section="clue", target="TODO"),
        ViewFinding(criterion="translation_quality", section="clue", target="정상 단서"),
    )
    later = _fail(
        ViewFinding(criterion="translation_quality", section="clue", target="정상 단서")
    )
    _assemble(
        repo,
        key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
        judge=FixtureViewJudge([round0, later, later]),
        repair_binder=ViewRepairBinderImpl(),
        quality_sink=_sink(recorder),
    )
    (record,) = recorder.records
    assert record.decision == "fail"
    # 게시본(원본)에는 플레이스홀더가 남아 있으므로 그 지적이 기록에 있어야 한다.
    assert sorted(f.criterion for f in record.findings) == ["placeholder", "translation_quality"]


def _compactable(items: int = 6):
    """압축이 걸리는 타임라인 delta — 항목 임계 이상이라 회차 카드가 배열을 대체한다(단서정리는 의미
    클러스터 축이라 임베딩 없이는 카드가 없다)."""
    return delta(
        "d1",
        block=BLOCK_TIMELINE,
        n=3,
        payload={
            "timeline": [
                {"title": f"단서{index}", "description": f"본문 {index}"} for index in range(items)
            ]
        },
    )


def test_faithfulness_finding_restores_the_raw_items_over_the_cards() -> None:
    """충실성 지적의 수리 수단 = **카드 → raw 복원**(요약 슬롯은 철회됐다).

    폐기할 슬롯이 사라졌으므로 라우팅 대상이 압축이 대체한 배열로 바뀐다 — 안 바꾸면 그 지적이
    영영 라우팅 실패로 떨어져 `signal_harness`가 다시 상수가 된다.
    """
    from tests.support.materialize import FixtureSummaryLlm, produce_cards

    repo = InMemoryMaterializeRepo(deltas=[_compactable()])
    key = ViewKey(42, 5, "ko", BLOCK_TIMELINE)
    # 카드는 앞선 압축 단계가 만들어 둔다 — 조립은 그것을 실을 뿐이다.
    produce_cards(repo, key=key, config=_config(), llm=FixtureSummaryLlm())
    outcome = _assemble(
        repo,
        key=key,
        judge=FixtureViewJudge(
            [_fail(ViewFinding(criterion="summary_faithfulness", target="timeline")), _pass()]
        ),
        repair_binder=ViewRepairBinderImpl(),
    )
    assert outcome.harness.stop_reason == "pass"
    assert len(outcome.record.payload["view"]["timeline"]) == 6  # 카드 5장 → raw 6항목 복원
    assert outcome.compaction_applied is False  # 게시본은 압축본이 아니다 — 관측이 따라간다.
    assert outcome.summary_discarded is True


def test_a_view_without_compaction_has_no_restore_tool_to_misfire() -> None:
    """압축이 대체하지 않은 뷰에 복원 도구가 달리면 정상 raw 배열을 갈아 끼우는 파괴 경로가 된다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    outcome = _assemble(
        repo,
        key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
        judge=FixtureViewJudge([_fail(ViewFinding(criterion="summary_faithfulness", target="clue"))]),
        repair_binder=ViewRepairBinderImpl(),
    )
    # 라우팅 가능한 도구가 없다 → 정체(needs-human). 배열은 손대지 않는다.
    assert outcome.record.signal_harness is True
    assert len(outcome.record.payload["view"]["clue"]) == 1


def test_axis_stamps_are_not_scored_as_empty_sections() -> None:
    """코드 스탬프 정수는 심판 카드가 아니다 — 카드로 만들면 구조적으로 옳은 뷰가 항상 불합격한다."""
    from harness.checkers import parse_cards, run_deterministic_checks
    from harness.vocab import Layer
    from pipeline.scoring_bridge import view_cards

    view = {"clue": [{"clueText": "붉은 손수건"}], "seasonId": 1, "episodeId": 5,
            "episodeAbsolute": 5, "animeTitle": "테스트작"}
    keys = [c["key"] for c in view_cards(view)]
    assert keys == ["clue"]  # 작품 표시명도 카드가 아니다 — TMDB 수집값이라 AI 입력으로 쓰지 않는다
    cards = parse_cards(Layer.VIEW, "whole_view", {"cards": view_cards(view)})
    assert run_deterministic_checks(Layer.VIEW, cards) == []


def test_an_empty_string_field_is_still_scored_as_an_empty_value() -> None:
    """빈 문자열은 내용의 부재다 — 필터가 그것까지 감추면 안 된다."""
    from pipeline.scoring_bridge import view_cards

    assert [c["key"] for c in view_cards({"summary": "", "episodeAbsolute": 5})] == ["summary"]


# ── ④ 의미 누수 자문 ────────────────────────────────────────────────
class _StubMaterializeNode:
    """자문 훅 검증용 — run은 아무것도 하지 않고 뷰는 repo에 미리 있다."""

    def run(self, unit, ctx):  # pragma: no cover - 자문 경로만 검증
        return None


def _unit_for(key: ViewKey):
    from pipeline.materialize.node import view_unit

    return view_unit(key)


def _ctx():
    sink = CollectingAlertSink()
    observer = RunObserver(trace_id=str(uuid.uuid4()), sink=sink)
    return NodeContext(job=make_spec(anime_id=42), config=None, observer=observer), sink


def _advisor(repo, sink, *, llm, enabled=True, rate=1.0):
    return SemanticAdvisor(
        repo=repo,
        sink=sink,
        llm=llm,
        model="gemini-3.1-pro",
        config=_config(semantic_enabled=enabled, semantic_clean_sample_rate=rate),
    )


def test_semantic_advice_is_recorded_for_a_materialized_view() -> None:
    """자문이 실제로 돌고 기록된다 — 종전엔 `run_semantic` 호출자가 0이었다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble(repo, key=key)
    sink = InMemorySemanticReviewSink()
    ctx, _alerts = _ctx()
    _advisor(repo, sink, llm=FixtureSemanticLlm(leak=True, severity="high")).advise(_unit_for(key), ctx)
    assert len(sink.reviews) == 1
    assert sink.reviews[0].leak_suspected is True
    # 자문 식별에는 재수리 라운드가 실린다 — 게시본이 수리본↔원본으로 갈리면 승계되면 안 된다.
    assert sink.reviews[0].prose_hash == f"{repo.get_view(key).prose_input_hash}#r0"


def test_semantic_advice_does_not_change_the_published_view() -> None:
    """비차단 계약 — 누수 의심 판정이 뷰 상태·격리·payload를 건드리지 않는다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    outcome = _assemble(repo, key=key)
    before = repo.get_view(key)
    ctx, _alerts = _ctx()
    _advisor(repo, InMemorySemanticReviewSink(), llm=FixtureSemanticLlm(leak=True, severity="high")).advise(
        _unit_for(key), ctx
    )
    after = repo.get_view(key)
    assert after == before
    assert outcome.record.isolation_marker is None


def test_semantic_advice_prompt_omits_projected_title_fields() -> None:
    """작품 표시명·회차명은 TMDB 수집값이라 AI 입력으로 쓰지 않는다(TMDB 약관) — 자문에는 프로즈만 간다."""
    from dataclasses import replace

    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble(repo, key=key)
    view = repo.get_view(key)
    body = dict(view.payload["view"], animeTitle="수집제목XYZ", epTitle="수집회차ABC")
    repo.write_view(replace(view, payload={**view.payload, "view": body}))
    llm = FixtureSemanticLlm(leak=False, severity="none")
    ctx, _alerts = _ctx()

    _advisor(repo, InMemorySemanticReviewSink(), llm=llm, rate=1.0).advise(_unit_for(key), ctx)

    (user,) = llm.calls
    assert "수집제목XYZ" not in user and "수집회차ABC" not in user


def test_semantic_is_not_called_when_the_config_turns_it_off() -> None:
    """실행 조건은 config가 공급한다(코드 기본값 금지) — 꺼져 있으면 LLM 콜 0."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble(repo, key=key)
    llm = FixtureSemanticLlm(leak=True, severity="high")
    sink = InMemorySemanticReviewSink()
    ctx, _alerts = _ctx()
    _advisor(repo, sink, llm=llm, enabled=False).advise(_unit_for(key), ctx)
    assert sink.reviews == []
    assert llm.calls == []


def test_semantic_is_not_called_for_the_music_view() -> None:
    """삽입곡 뷰는 카탈로그 값·코드 링크뿐이라 의미 누수를 볼 문장이 없다 — 표본 비율 1이어도 콜 0."""
    music = {"music": [{"title": "Kaikai Kitan", "type": "OP", "artist": "Eve"}]}
    repo = InMemoryMaterializeRepo(deltas=[delta("m1", block=BLOCK_MUSIC_RELEASES, n=3, payload=music)])
    key = ViewKey(42, 5, "ko", BLOCK_MUSIC_RELEASES)
    _assemble(repo, key=key)
    llm = FixtureSemanticLlm(leak=True, severity="high")
    sink = InMemorySemanticReviewSink()
    ctx, _alerts = _ctx()
    _advisor(repo, sink, llm=llm, rate=1.0).advise(_unit_for(key), ctx)
    assert sink.reviews == []
    assert llm.calls == []


def test_unchanged_prose_inherits_the_previous_advice_without_a_second_call() -> None:
    """프로즈 불변 재물질화는 직전 자문을 승계한다(상위 티어 재호출 0)."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble(repo, key=key)
    llm = FixtureSemanticLlm(leak=True, severity="high")
    sink = InMemorySemanticReviewSink()
    advisor = _advisor(repo, sink, llm=llm)
    ctx, _alerts = _ctx()
    advisor.advise(_unit_for(key), ctx)
    advisor.advise(_unit_for(key), ctx)
    assert len(sink.reviews) == 1
    assert len(llm.calls) == 1


def test_advice_moves_to_the_new_prose_hash_when_the_publication_is_unchanged() -> None:
    """자문 입력은 게시본 텍스트뿐이라 게시본이 같으면 직전 자문이 그대로 유효하다.

    프로즈 해시만 바뀐 판(성분 정의·후처리 규칙 교체)에 상위 티어를 다시 부르지 않고, 같은 판정을
    두 줄로 남기지도 않는다.
    """
    from dataclasses import replace

    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble(repo, key=key)
    llm = FixtureSemanticLlm(leak=True, severity="high")
    sink = InMemorySemanticReviewSink()
    advisor = _advisor(repo, sink, llm=llm)
    ctx, _alerts = _ctx()
    advisor.advise(_unit_for(key), ctx)

    previous = repo.get_view(key)
    repo.views[(42, 5, "ko", BLOCK_CLUE_BOARD)] = replace(previous, prose_input_hash="새 프로즈 해시")
    advisor.advise(_unit_for(key), ctx, previous=previous)

    assert len(llm.calls) == 1
    assert [r.prose_hash for r in sink.reviews] == ["새 프로즈 해시#r0"]
    assert sink.reviews[0].leak_suspected is True


def test_advice_is_asked_again_when_the_publication_changed() -> None:
    """게시본이 달라졌으면 옮기지 않는다 — 직전 자문은 지금 게시된 글을 본 적이 없다."""
    from dataclasses import replace

    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble(repo, key=key)
    llm = FixtureSemanticLlm(leak=True, severity="high")
    sink = InMemorySemanticReviewSink()
    advisor = _advisor(repo, sink, llm=llm)
    ctx, _alerts = _ctx()
    advisor.advise(_unit_for(key), ctx)

    previous = repo.get_view(key)
    repo.views[(42, 5, "ko", BLOCK_CLUE_BOARD)] = replace(
        previous,
        prose_input_hash="새 프로즈 해시",
        payload={"view": {"clue": [{"title": "달라진 글", "description": "x"}]}},
    )
    advisor.advise(_unit_for(key), ctx, previous=previous)

    assert len(llm.calls) == 2


def test_a_failing_advice_call_leaves_a_marker_and_does_not_raise() -> None:
    """자문 실패는 마커와 함께 넘어간다(조용한 통과 금지, 비차단)."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble(repo, key=key)

    class _Boom:
        def record(self, reviews):
            msg = "sink down"
            raise RuntimeError(msg)

    ctx, alerts = _ctx()
    _advisor(repo, _Boom(), llm=FixtureSemanticLlm(leak=True)).advise(
        _unit_for(key), ctx
    )
    assert any(m.kind is MarkerKind.ISOLATION and "semantic" in m.subject for m in alerts.markers)


# ── ⑤ 의심 surface 큐 ──────────────────────────────────────────────
def test_reconcile_replaces_the_suspicion_set_so_resolved_ones_leave_the_queue() -> None:
    """원인이 교정되면 다음 정합 실행에서 그 의심이 큐를 떠난다(append면 영구 잔존 — 회귀 가시화)."""
    from pipeline.reconcile.node import ReconcileNode
    from registry.store import InMemoryRegistryStore

    from tests.support.extract_builders import entity_name as reg_name
    from tests.support.extract_builders import entity_record, node_context

    class _ReplacingSink:
        """작품 축 교체 sink — PG 어댑터(`PostgresSuspicionSink`)와 같은 의미론."""

        def __init__(self) -> None:
            self.rows: dict[int, list[tuple[str, str]]] = {}

        def replace(self, anime_id, suspicions):
            self.rows[anime_id] = sorted({(s.subject, s.reason) for s in suspicions})

    registry = InMemoryRegistryStore()
    registry.upsert_entity(entity_record("42:character:iso:g", isolated=True))
    registry.upsert_name(reg_name("42:character:iso:g", "Ghost", 1))
    sink = _ReplacingSink()
    node = ReconcileNode(registry=registry, evidence=lambda _job: (), suspicions=sink)
    job = make_spec(anime_id=42)
    ctx, _alerts = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    assert ("42:character:iso:g", "floating_reference") in sink.rows[42]

    # 원인 교정(격리 해제) → 재정합. 같은 의심이 다시 나오지 않으면 큐에서 사라진다.
    registry.upsert_entity(entity_record("42:character:iso:g", isolated=False))
    node.run(node.plan(job, None)[0], ctx)
    assert sink.rows[42] == []


# ── ⑥ 느린 루프 구동 ────────────────────────────────────────────────
def _quality_record(*, rubric, block="clue-board", decision="pass", layer="view"):
    from harness.quality_review import build_record

    return build_record(
        anime_id=42,
        layer=layer,
        block=block,
        target_kind="view" if layer == "view" else "card",
        target_key=f"42:5:{block}:{rubric}:{decision}",
        target_content_id=f"{rubric}:{block}:{decision}",
        episode_ordinal=5,
        decision=decision,
        confidence=0.8,
        stop_reason="pass" if decision == "pass" else "no_progress",
        rubric_hash=rubric,
    )


class _FixedPrompts:
    def version(self, layer, mode):
        return "current" if layer == "view" else "delta-current"


def test_slow_loop_marks_stale_scorings_when_the_rubric_moved() -> None:
    """루브릭 교체 = 옛 채점 무효화 + 홀드아웃 재채점 필요(실행 주체는 Eval 러너)."""
    recorder = InMemoryQualityReviewRecorder()
    recorder.record(_quality_record(rubric="old"))
    recorder.record(_quality_record(rubric="current"))
    ctx, alerts = _ctx()
    summary = make_harness_slow_loop(recorder=recorder, prompts=_FixedPrompts())(ctx)
    assert "stale=1" in summary
    assert any("루브릭 변경" in m.detail for m in alerts.markers)


def test_slow_loop_alerts_on_a_block_pass_rate_swing_across_rubric_versions() -> None:
    """블록별 pass율 급변 경보 — 기준선은 옛 루브릭 채점이다."""
    recorder = InMemoryQualityReviewRecorder()
    recorder.record(_quality_record(rubric="old", decision="pass"))
    recorder.record(_quality_record(rubric="current", decision="fail"))
    ctx, alerts = _ctx()
    summary = make_harness_slow_loop(recorder=recorder, prompts=_FixedPrompts())(ctx)
    assert "drift=1" in summary
    assert any("pass율 급변" in m.detail for m in alerts.markers)


def test_slow_loop_is_silent_when_the_rubric_did_not_move() -> None:
    """비교 대상 없는 기준선을 지어내지 않는다 — 루브릭 그대로면 경보 0."""
    recorder = InMemoryQualityReviewRecorder()
    recorder.record(_quality_record(rubric="current"))
    ctx, alerts = _ctx()
    summary = make_harness_slow_loop(recorder=recorder, prompts=_FixedPrompts())(ctx)
    assert summary == "records=1 stale=0 drift=0"
    assert alerts.markers == []


def test_the_repair_cache_carries_across_rounds() -> None:
    """라운드마다 공유 캐시에서 새로 복사하면 직전 라운드가 번역한 문장이 다음 라운드에 없다.

    실측: 번역 237콜 중 120건이 완전히 같은 프롬프트였고, 같은 문장을 4~5회 보낸 것도 25건이었다.
    수리 캐시는 뷰 하나의 수명으로 라운드를 넘겨 쓰되 공유 캐시로는 새지 않는다.
    """
    from pipeline.materialize.localize import TranslationCache
    from pipeline.materialize.node import LanePipeline
    from pipeline.materialize.view_repair import ViewRepairTool

    shared = TranslationCache(entries={})
    lane = LanePipeline(
        block=BLOCK_CLUE_BOARD, boundary_n=5, lang="ko", resolver=None, ctx=None,
        glossary=(), masked_surfaces=(), localizer=None, cache=shared,
    )
    tool = ViewRepairTool(key=None, baseline=None, lane=lane)

    assert tool._round_cache is None  # 첫 라운드는 공유 캐시에서 출발
    tool._round_cache = TranslationCache(entries={"직전 라운드 번역": "값"})

    assert tool._round_cache.get("직전 라운드 번역") == "값"
    assert shared.get("직전 라운드 번역") is None  # 공유 캐시로 새지 않는다


def test_the_retranslation_carries_the_judges_repair_note() -> None:
    """캐시만 비우고 같은 프롬프트로 다시 시키면 같은 오역이 그대로 나온다.

    실측: "bounty hunter"를 「현금 사냥꾼」으로 옮긴 건이 재판정에서 다시 지적됐다. 심판은 고칠
    방향(`repair_note`)까지 주는데 그 값을 아무도 쓰지 않았다 — 다시 시키기만 하고 무엇이
    틀렸는지 말하지 않으면 다시 시키는 의미가 없다.

    고칠 방향만 실어도 부족하다는 것이 그다음 실측이다: 「이 점을 고쳐 다시 옮긴다: 현상금 사냥꾼」
    한 줄로는 지금 산출의 무엇이 그 자리인지 말해 주지 않고, 번역기는 자기 직전 산출을 보지도
    못한다(입력은 원문과 이 한 줄뿐이다). 그래서 **틀린 조각과 고칠 방향을 함께** 적는다.
    """
    from pipeline.materialize.view_repair import _translation_notes

    notes = _translation_notes(
        [
            ViewFinding(criterion="translation_quality", section="battle",
                        target="현금 사냥꾼", repair_hint="현상금 사냥꾼"),
            ViewFinding(criterion="summary_faithfulness", section="clue",
                        target="다른 축", repair_hint="번역이 할 일이 아니다"),
        ]
    )

    # 번역 축만 싣고(다른 축 지적은 재번역이 할 일이 아니다), 문면은 틀린 조각을 함께 인용한다.
    assert notes == (("현금 사냥꾼", "「현금 사냥꾼」 → 「현상금 사냥꾼」"),)


def test_a_translation_finding_without_a_hint_falls_back_to_its_reason() -> None:
    """지침이 없으면 사유라도 싣는다 — 아무것도 안 실으면 재번역이 눈감고 도는 것과 같다."""
    from pipeline.materialize.view_repair import _translation_notes

    notes = _translation_notes(
        [ViewFinding(criterion="translation_quality", section="clue", target="x",
                     reason="조사 결합이 어긋났다")]
    )

    assert notes == (("x", "「x」: 조사 결합이 어긋났다"),)


def test_the_localize_prompt_shows_the_note_before_the_text() -> None:
    """지적이 프롬프트에 실제로 실려야 한다 — 자리만 만들고 안 실으면 아무것도 안 바뀐다."""
    from llm.prompts_materialize import localize_user_prompt

    user = localize_user_prompt("bounty hunter", {}, repair_notes=("현상금 사냥꾼",))

    assert "현상금 사냥꾼" in user
    assert user.index("현상금 사냥꾼") < user.index("[text]")


def test_a_note_rides_only_the_string_it_was_raised_against() -> None:
    """지적을 뷰 전 문자열에 실으면 멀쩡한 콜의 프롬프트까지 길어진다(실측: 번역 타임아웃 13건)."""
    from pipeline.materialize.localize import _notes_for

    notes = (("현금 사냥꾼이 나왔다", "현상금 사냥꾼"),)

    assert _notes_for("그는 현금 사냥꾼이 나왔다고 말했다", notes) == ("현상금 사냥꾼",)
    assert _notes_for("전혀 무관한 다른 문장", notes) == ()


# ── 지적 좌표의 언어 축 ─────────────────────────────────────────────
def test_a_judge_quote_in_the_translated_language_narrows_to_that_one_source() -> None:
    """심판은 자기가 채점한 산출을 인용한다 — 번역 뷰면 그 인용이 번역된 말이다.

    실측: 'Superior'를 「우수」로 옮긴 건의 대상 문자열이 「우수」였다. 원문 목록과 그것만
    대조하던 동안 한 번도 못 맞혀 섹션 전체가 다시 번역됐다.
    """
    from pipeline.materialize.localize import TranslationCache
    from pipeline.materialize.view_repair import _sources_for_quote

    cache = TranslationCache(entries={"Superior": "우수", "Hostility": "적대"})

    assert _sources_for_quote(["Superior", "Hostility"], "우수", cache) == ["Superior"]


def test_a_quote_of_the_canonicalized_text_still_finds_its_source() -> None:
    """심판은 정본 치환을 **거친 뒤**의 텍스트를 인용한다 — 번역 캐시 값은 치환 전이라 안 맞는다.

    실측 9차: 수리 번역 27콜 중 26콜이 통상 패스와 바이트 단위로 같았다. 좌표의 언어만 맞추고
    단계를 안 맞춰, 치환이 건드린 문자열에서 대조가 통째로 실패했다.
    """
    from pipeline.materialize.view_repair import _sources_for_quote

    # 번역기는 「해적 사냥꾼」을 냈고 정본 치환이 「현상금 사냥꾼」으로 바꿨다 — 심판이 보는 것은 뒤쪽이다.
    rendered = {"bounty hunter": "현상금 사냥꾼", "swordsman": "검사"}

    assert _sources_for_quote(
        ["bounty hunter", "swordsman"], "현상금 사냥꾼", rendered
    ) == ["bounty hunter"]


def test_localize_reports_what_the_view_will_actually_show() -> None:
    """수리가 인용을 되돌릴 축 — 원문 → **최종 렌더 문자열** 대응이 산출에 실려야 한다."""
    llm = FixtureLlm(table={"a source line": "옮긴 줄"})
    localizer = Localizer(llm, model="gemini-3.5-flash")

    result = localizer.localize_payload(
        {"summaryText": "a source line"}, block=BLOCK_CLUE_BOARD
    )

    assert dict(result.rendered)["a source line"] == "옮긴 줄"


def test_the_rendered_map_carries_what_the_gate_actually_published() -> None:
    """대응표는 **게이트 뒤** 좌표여야 한다 — 번역 산출 그대로면 마스킹된 문장이 통째로 어긋난다.

    심판이 보는 것은 gate②를 지난 값이다. 번역 산출로 맞대면 그 이름이 든 문장은 한 번도 못 맞혀
    섹션이 통째로 다시 번역되고, 다시 번역해도 같은 자리가 다시 가려진다(정체).
    """
    from pipeline.materialize.node import LanePipeline, run_lane
    from pipeline.materialize.project import ProjectionContext

    llm = FixtureLlm(table={"Zoro appears": "조로가 등장한다"})
    lane = LanePipeline(
        block=BLOCK_CLUE_BOARD, boundary_n=5, lang="ko", resolver=None,
        ctx=ProjectionContext(anime_title="테스트작"),
        glossary=(), masked_surfaces=("조로",),
        localizer=Localizer(llm, model="gemini-3.5-flash"), cache=None,
    )

    result = run_lane({"clue": [{"title": "Zoro appears", "description": "Zoro appears"}]}, lane)

    assert dict(result.rendered)["Zoro appears"] == f"{MASK_TOKEN}가 등장한다"


def test_a_quote_of_the_masked_text_still_finds_its_source() -> None:
    """마스킹을 지난 인용도 원문으로 되돌아온다 — 대응표가 게이트 뒤 좌표를 들고 있기 때문이다."""
    from pipeline.materialize.view_repair import _sources_for_quote

    rendered = {"Zoro appears": f"{MASK_TOKEN}가 등장한다", "Nami waits": "나미가 기다린다"}

    assert _sources_for_quote(
        ["Zoro appears", "Nami waits"], f"{MASK_TOKEN}가 등장한다", rendered
    ) == ["Zoro appears"]


def test_gate2_text_matches_what_the_full_gate_does_to_the_same_leaf() -> None:
    """한 문자열용 변환이 payload 전체 변환과 갈리면 좌표 맞추기가 조용히 어긋난다."""
    from pipeline.materialize.gates import apply_gate2, gate2_text

    payload = {"clue": ["조로가 등장한다"]}
    surfaces = ("조로",)

    assert gate2_text("조로가 등장한다", masked_surfaces=surfaces) == (
        apply_gate2(payload, masked_surfaces=surfaces).payload["clue"][0]
    )


def test_a_quote_in_the_source_language_still_matches_without_any_cache() -> None:
    """원어 뷰는 번역이 없다 — 인용이 곧 원문이라 캐시 없이도 맞아야 한다."""
    from pipeline.materialize.view_repair import _sources_for_quote

    assert _sources_for_quote(["Superior", "Hostility"], "Superior", None) == ["Superior"]


def test_an_exact_quote_beats_a_longer_string_that_merely_contains_it() -> None:
    """한 낱말짜리 지적이 그 낱말을 품은 문장까지 끌고 오면 반경을 좁힌 의미가 없다."""
    from pipeline.materialize.localize import TranslationCache
    from pipeline.materialize.view_repair import _sources_for_quote

    cache = TranslationCache(entries={"Superior": "우수", "Superior officer": "우수한 상관"})

    assert _sources_for_quote(["Superior", "Superior officer"], "우수", cache) == ["Superior"]


def test_a_repair_note_quoting_the_translation_is_carried_in_source_terms() -> None:
    """번역기가 손에 든 값은 원문이다 — 좌표를 옮기지 않으면 지적이 한 콜에도 안 실린다."""
    from pipeline.materialize.view_repair import _located_notes

    core = {"characters": [{"tag": ["Superior"]}]}
    finding = ViewFinding(
        criterion="translation_quality", section="characters", target="우수", repair_hint="상관"
    )

    notes = _located_notes([finding], core, {"Superior": "우수"})
    assert [source for source, _ in notes] == ["Superior"]


def test_a_note_whose_quote_cannot_be_traced_keeps_the_quote_as_written() -> None:
    """못 옮긴 지적은 버리지 않는다 — 원어 뷰는 인용이 곧 원문이고, 캐시 밖은 새로 번역된다."""
    from pipeline.materialize.view_repair import _located_notes

    finding = ViewFinding(
        criterion="translation_quality", section="clue", target="어디에도 없는 말", repair_hint="고쳐라"
    )
    notes = _located_notes([finding], {"clue": ["x"]}, None)

    assert [source for source, _ in notes] == ["어디에도 없는 말"]


def test_a_translated_quote_retranslates_only_the_flagged_string_not_the_section() -> None:
    """실측: 수리 번역 47콜 전부가 통상 패스와 바이트 단위로 같은 프롬프트였다.

    심판이 번역된 말을 인용하니 좁히기가 매번 실패해 섹션을 통째로 비웠고, 같은 이유로 지적도
    실을 자리를 못 찾아 캐시만 비운 채 같은 질문이 다시 나갔다.
    """
    from pipeline.materialize.localize import InMemoryTranslationCacheStore, translation_namespace

    llm = FixtureLlm(table={"제목 원문": "제목 번역", "설명 원문": "설명 번역"})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    store = InMemoryTranslationCacheStore()
    cache = store.cache_for(translation_namespace(lang="ko"))
    repo = InMemoryMaterializeRepo(
        deltas=[_clue_delta("d1", n=3, items=[{"title": "제목 원문", "description": "설명 원문"}])]
    )
    assemble_view(
        ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
        repo=repo,
        config=_config(),
        localizer=localizer,
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
        judge=FixtureViewJudge(
            [
                _fail(
                    ViewFinding(
                        criterion="translation_quality",
                        section="clue",
                        target="제목 번역",  # 심판이 인용하는 것은 **산출**이다
                        repair_hint="다르게 옮겨라",
                    )
                ),
                _pass(),
            ]
        ),
        repair_binder=ViewRepairBinderImpl(),
        translation_cache=cache,
    )

    sent = llm.calls
    assert sum(1 for call in sent if "제목 원문" in call) == 2  # 지적된 문자열만 다시 번역
    assert sum(1 for call in sent if "설명 원문" in call) == 1  # 멀쩡한 문자열은 캐시 그대로
    assert any("다르게 옮겨라" in call for call in sent)  # 지적이 재번역 프롬프트에 실렸다
    assert len(set(sent)) == len(sent)  # 완전히 같은 프롬프트의 재발송이 0이다


def test_a_long_target_is_not_quoted_back_into_the_note() -> None:
    """대상이 문장 전체면 번역기가 `[text]`로 이미 보고 있는 값이라 인용이 아무것도 더하지 않는다.

    상한을 두는 이유는 비용이다 — 지적이 길어지면 그 문자열의 번역 프롬프트가 그만큼 길어지고,
    그 축에서 이미 타임아웃 13건을 겪었다. 인용이 값을 갖는 것은 문장 **안의 조각**을 가리킬 때다.
    """
    from pipeline.materialize.view_repair import _translation_notes

    long_target = "루피는 통에서 나와 알비다 해적단을 물리치고, 코비와 함께 작은 배를 타고 항해를 시작한다"
    notes = _translation_notes(
        [
            ViewFinding(
                criterion="translation_quality",
                section="battle",
                target=long_target,
                repair_hint="문장을 둘로 나눈다",
            )
        ]
    )

    assert notes == ((long_target, "문장을 둘로 나눈다"),)


# ── 성분 정의 교체 라운드의 하네스 승계(세대 축) ─────────────────────────
class _CountingJudge:
    """심판 호출 횟수를 세는 래퍼 — 승계는 「부르지 않는다」가 계약이라 호출 수가 곧 단정이다."""

    def __init__(self) -> None:
        self.calls = 0

    def judge_view(self, view: dict, *, context: dict) -> ViewJudgment:
        self.calls += 1
        return _pass()


def _legacy_row(repo, key, *, payload, repair_rounds=0, stop_reason="k_reached"):
    """정의 교체 이전(v1.2.0)에 기록된 판 하나를 놓는다 — 심판 입력 지문·제조 기록이 없다."""
    from pipeline.materialize.models import MaterializedView

    repo.views[(key.anime_id, key.boundary_n, key.lang, key.block_type)] = MaterializedView(
        key=key,
        status="draft",
        input_hash="옛-전체해시",
        prose_input_hash="옛-프로즈해시",
        payload=payload,
        signal_harness=True,
        harness_repair_rounds=repair_rounds,
        prose_hash_epoch=prose_hash_epoch(key.lang) - 1,
        # needs-human 신호의 출처가 **실제 판정**이었다는 전제 — 스탬프 없는 판(무판정·구판)은
        # 승계 자격에서 떨어진다(모르는 것을 판정으로 읽지 않는다).
        harness_stop_reason=stop_reason,
    )


# v1.2.0 운영 심판(루브릭·모델) — 옛 판의 판정은 이 값으로 내린 것이다.
_V120_JUDGE = {
    "rubric": V120.judge,
    "model_identity": (("generation", "gemini-3.5-flash"), ("scoring", V120.scoring_model)),
}


def test_a_legacy_row_inherits_when_the_published_view_matches_under_the_v120_judge() -> None:
    """지문이 없는 옛 판은 게시본을 지금 입력으로 다시 재서 맞댄다 — 같으면 재채점하지 않는다.

    판정이 승계되면 직전 needs-human 신호도 함께 온다(그 신호를 버리면 재물질화 한 번에 검수 큐에서
    조용히 빠진다 — 자동 승인 방향). 이 판부터는 지문이 기록된다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    published = _assemble(repo, key=key, judge=FixtureViewJudge([_pass()]), **_V120_JUDGE)

    fresh = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    _legacy_row(fresh, key, payload=published.record.payload)
    judge = _CountingJudge()
    outcome = _assemble(fresh, key=key, judge=judge, **_V120_JUDGE)

    assert judge.calls == 0  # 심판을 다시 부르지 않는다
    assert outcome.record.signal_harness is True  # 직전 판정 스탬프를 승계한다
    assert outcome.record.judge_input_digest == published.record.judge_input_digest
    # 옛 판의 판정 출처는 v1.2.0 운영 루브릭이다.
    assert outcome.record.build_recipe["rubric"] == V120.rubric_origin


def test_a_legacy_row_is_rescored_when_the_publication_actually_changed() -> None:
    """게시본이 달라졌으면 승계하지 않는다 — 옛 판 대조는 「심판이 같은 것을 다시 본다」에만 열린다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _legacy_row(repo, key, payload={"view": {"clue": [{"title": "옛 내용", "description": "x"}]}})
    judge = _CountingJudge()

    _assemble(repo, key=key, judge=judge, **_V120_JUDGE)

    assert judge.calls == 1


def test_a_legacy_row_is_rescored_once_the_judge_moved_off_the_v120_rubric() -> None:
    """옛 판의 판정은 v1.2.0 운영 루브릭으로 내린 것이다 — 루브릭이 바뀐 뒤에는 게시본이 같아도 다시 본다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    published = _assemble(repo, key=key, judge=FixtureViewJudge([_pass()]), **_V120_JUDGE)

    fresh = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    _legacy_row(fresh, key, payload=published.record.payload)
    judge = _CountingJudge()
    _assemble(fresh, key=key, judge=judge, rubric="rubric-v2", model_identity=_V120_JUDGE["model_identity"])

    assert judge.calls == 1


def test_a_rubric_edit_makes_a_reassembled_view_rescore() -> None:
    """루브릭은 심판 입력 지문의 성분이다 — 다시 조립된 뷰는 옛 판정을 물려받지 않는다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble(repo, key=key, judge=FixtureViewJudge([_pass()]), rubric="rubric-v1")
    judge = _CountingJudge()

    _assemble(repo, key=key, judge=judge, rubric="rubric-v2")

    assert judge.calls == 1


def test_a_view_the_judge_would_see_identically_inherits_across_a_contract_only_change() -> None:
    """심판이 보지 않는 값만 바뀐 재조립은 재채점하지 않는다 — 심판 입력 지문이 같다.

    지문에 루브릭·모델·절 목록·확정 표기·원문이 들어 있어, 그 밖의 변화(번역 정체성·카드 버전 등)는 판정을
    바꿀 수 없다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    first = _assemble(repo, key=key, judge=FixtureViewJudge([_pass()]))
    from dataclasses import replace

    repo.views[(42, 5, "ko", BLOCK_CLUE_BOARD)] = replace(
        repo.views[(42, 5, "ko", BLOCK_CLUE_BOARD)], input_hash="다른 해시", prose_input_hash="다른 해시"
    )
    judge = _CountingJudge()
    second = _assemble(repo, key=key, judge=judge)

    assert judge.calls == 0
    assert second.record.judge_input_digest == first.record.judge_input_digest


@pytest.mark.parametrize(("k_view", "rescored"), [(3, 1), (2, 0), (1, 0)], ids=["raised", "same", "lowered"])
def test_a_k_reached_view_is_rescored_only_when_the_repair_cap_rises(k_view, rescored) -> None:
    """재수리 상한은 해시 밖이다 — 올릴 때만 상한 소진 판을 다시 채점하고, 내리면 그대로 물려받는다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    fails = [_fail(ViewFinding(criterion="placeholder", target="clue"))] * 3
    first = _assemble(repo, key=key, judge=FixtureViewJudge(fails), config=_config(k_view=2))
    assert first.record.harness_stop_reason in ("k_reached", "no_progress")
    from dataclasses import replace

    repo.views[(42, 5, "ko", BLOCK_CLUE_BOARD)] = replace(
        repo.views[(42, 5, "ko", BLOCK_CLUE_BOARD)], harness_stop_reason="k_reached"
    )
    judge = _CountingJudge()
    _assemble(repo, key=key, judge=judge, config=_config(k_view=k_view))

    assert judge.calls == rescored


def test_faithfulness_finding_on_a_prose_field_routes_to_the_section_rewriter() -> None:
    """압축 복원 재료가 없는 프로즈 절(회차 요약 synopsisText)의 충실성 지적은 재작성기로 간다 —
    이 갈래 부재로 지적 전부가 미배선 정체였다(실측: summary_faithfulness:synopsisText)."""
    from pipeline.materialize.view_repair import _repair_core

    core = {"synopsisText": "유지가 저주의 팔을 잘랐다."}
    finding = ViewFinding(
        criterion="summary_faithfulness", target="저주의 팔", section="synopsisText",
        reason="소스에 없는 행동", repair_hint="구출까지만 서술",
    )
    calls: list[tuple[str, str]] = []

    def rewrite(section: str, text: str, f: ViewFinding) -> str:
        calls.append((section, f.repair_hint))
        return "유지가 아이를 구출했다."

    repaired, _retranslate, unrouted, restored = _repair_core(
        core, [finding], compaction=None, rewrite=rewrite
    )
    assert calls == [("synopsisText", "구출까지만 서술")]
    assert repaired is not None and repaired["synopsisText"] == "유지가 아이를 구출했다."
    assert unrouted == [] and restored is False


def test_rewriter_failure_or_absence_still_records_the_unrouted_finding() -> None:
    """재작성 실패(None)·미주입은 종전 거동 — 미배선 기록으로 남아 사람에게 보인다."""
    from pipeline.materialize.view_repair import _repair_core

    core = {"synopsisText": "본문"}
    finding = ViewFinding(criterion="summary_faithfulness", target="본문", section="synopsisText", reason="r")
    for rewrite in (None, lambda *_a: None):
        repaired, _retranslate, unrouted, _restored = _repair_core(
            core, [finding], compaction=None, rewrite=rewrite
        )
        assert repaired is None
        assert unrouted == [("summary_faithfulness", "synopsisText", "")]


def test_repair_retranslation_escalates_to_the_repair_model_and_purpose() -> None:
    """지적 노트가 실린 콜(수리 재번역)만 승급 모델·전용 용도로 태운다 — 경량 재번역이 같은
    오역·새 비문을 반복해 1라운드 정체가 확정되던 자리다. 노트 없는 콜은 종전 그대로."""
    from pipeline.materialize.localize import Localizer, _notes_for

    calls: list[tuple[str, str]] = []

    class _Recording:
        def complete_structured(self, *, model, purpose, **_kw):
            calls.append((model, purpose))
            return '{"reasoning": "r", "text": "산출"}'

    notes = (("현금 사냥꾼", "현상금 사냥꾼으로"),)
    loc = Localizer(_Recording(), model="flash", repair_model="terra")
    fails: list[str] = []
    hit = loc._translate(
        "현금 사냥꾼이 나왔다", {}, notes=_notes_for("현금 사냥꾼이 나왔다", notes), failures=fails
    )
    miss = loc._translate(
        "무관한 문장", {}, notes=_notes_for("무관한 문장", notes), failures=fails
    )
    assert (hit, miss) == ("산출", "산출")
    assert calls == [
        ("terra", "materialize:repair-localize"),
        ("flash", "materialize:localize"),
    ]

    # 승급 미주입(빈 값) = 종전 거동 — 노트가 있어도 경량 모델·기존 용도.
    calls.clear()
    plain = Localizer(_Recording(), model="flash")
    plain._translate("현금 사냥꾼이 나왔다", {}, notes=("n",), failures=fails)
    assert calls == [("flash", "materialize:localize")]


def test_structural_section_rewrites_only_the_unique_target_leaf() -> None:
    """구조 절(추론보드 columns)의 충실성 지적 — 대상 문자열을 품은 leaf가 정확히 하나면 그
    항목만 재작성한다. 실측: 이 갈래 부재로 summary_faithfulness:columns가 전부 미배선이었다."""
    from pipeline.materialize.view_repair import _repair_core

    core = {
        "columns": {
            "fact": [{"title": "t1", "detail": "노바라가 손가락 때문이라고 단정했다"}],
            "evidence": [{"title": "t2", "detail": "무관한 항목"}],
        }
    }
    finding = ViewFinding(
        criterion="summary_faithfulness", target="손가락 때문이라고 단정",
        section="columns", reason="소스에 없는 단정",
    )
    repaired, _rt, unrouted, _restored = _repair_core(
        core, [finding], compaction=None,
        rewrite=lambda _s, _t, _f: "노바라가 괴력에 놀랐다",
    )
    assert repaired is not None
    assert repaired["columns"]["fact"][0]["detail"] == "노바라가 괴력에 놀랐다"
    assert repaired["columns"]["evidence"][0]["detail"] == "무관한 항목"
    assert unrouted == []

    # 대상이 0곳·여러 곳이면 손대지 않는다(과매칭 파괴 방지 — 미배선 기록).
    core2 = {"columns": {"fact": [
        {"detail": "같은 문구"}, {"detail": "같은 문구"},
    ]}}
    finding2 = ViewFinding(
        criterion="summary_faithfulness", target="같은 문구", section="columns", reason="r",
    )
    repaired2, _rt2, unrouted2, _r2 = _repair_core(
        core2, [finding2], compaction=None, rewrite=lambda *_a: "덮어쓰기",
    )
    assert repaired2 is None
    assert unrouted2 == [("summary_faithfulness", "columns", "")]


def test_the_translator_is_not_told_the_notation_of_a_name_the_lane_masks() -> None:
    """주입 맵에서 가리는 이름의 행이 빠진다 — 마스킹 토큰 옆에 그 표기를 일러 주면 되살린다.

    프로드 실측: 'Reiner transforms into the [???]'가 「갑옷 거인으로 변신한다」로 옮겨졌다. 원문에
    이름이 없었고 주입 맵(「Armored Titan => 갑옷 거인」, 매 콜)에만 있었다.
    """
    from pipeline.materialize.gates import masked_name_surfaces
    from pipeline.materialize.models import NameSource
    from pipeline.materialize.node import LanePipeline, run_lane
    from pipeline.materialize.project import ProjectionContext

    from tests.support.materialize import glossary, name_policy

    roster = name_policy(
        "갑주의 거인", "갑주의 거인", reveal_start=None,
        source=NameSource.ROSTER, surfaces=("Armored Titan", "갑주의 거인"),
    )
    rows = (
        glossary("42:term:armored-titan", "Armored Titan", display_ko="갑옷 거인", is_person=False),
        glossary("42:term:wall-rose", "Wall Rose", display_ko="월 로제", is_person=False),
    )
    llm = FixtureLlm(default="옮긴 줄")
    lane = LanePipeline(
        block=BLOCK_CLUE_BOARD, boundary_n=5, lang="ko", resolver=None,
        ctx=ProjectionContext(anime_title="테스트작"),
        glossary=rows, masked_surfaces=masked_name_surfaces([roster], 5, glossary_rows=rows),
        localizer=Localizer(llm, model="gemini-3.5-flash"), cache=None,
    )

    run_lane({"clue": [{"title": "Reiner atop Wall Rose", "description": "Reiner atop Wall Rose"}]}, lane)

    assert llm.calls, "번역 콜이 나가야 한다"
    assert all("Wall Rose => 월 로제" in call for call in llm.calls)
    assert not any("Armored Titan" in call for call in llm.calls)


# ── 검수자 수리 지침(블록 재생성 명령) ────────────────────────────────
def test_a_reviewer_instruction_rewrites_the_prose_sections_before_the_judge_sees_the_view() -> None:
    """블록 재생성 명령의 수리 지침은 사람 지적 포맷으로 절 재작성기에 들어가고, 심판은 그 판을 본다.

    채택은 심판 판정과 무관하다 — 사람이 요청한 재생성분이라 원본으로 되돌리지 않는다(반려 축은
    도구 안에서 그대로 선다). 지침이 없는 조립은 종전대로 재작성기를 부르지 않는다.
    """
    from pipeline.materialize.models import BLOCK_EPISODE_SUMMARY, RegenRequest

    repo = InMemoryMaterializeRepo(
        deltas=[
            delta(
                "e1",
                block=BLOCK_EPISODE_SUMMARY,
                n=5,
                payload={
                    "synopsisText": "Eren joins the Scouts.",
                    "summaryBase": [{"title": "Event", "description": "Detail"}],
                },
            )
        ]
    )
    key = ViewKey(42, 5, "en", BLOCK_EPISODE_SUMMARY)
    calls: list[tuple[str, str, str]] = []

    def rewrite(section: str, text: str, finding: ViewFinding) -> str:
        calls.append((section, finding.repair_hint, finding.criterion))
        return f"{text} (concise)"

    _assemble(
        repo, key=key, judge=FixtureViewJudge([_pass()]), repair_binder=ViewRepairBinderImpl(rewriter=rewrite)
    )
    assert calls == []  # 지침 없는 조립 — 재작성기는 지적이 있을 때만 돈다

    assert repo.request_view_regen(RegenRequest(key=key, instruction="더 간결하게"))
    second = _assemble(
        repo, key=key, judge=FixtureViewJudge([_pass()]), repair_binder=ViewRepairBinderImpl(rewriter=rewrite)
    )

    # 문자열 절(synopsisText)은 통째로, 항목 배열 절(summaryBase)은 리프마다 — 전부 같은 지침.
    assert sorted(calls) == sorted(
        [
            ("summaryBase", "더 간결하게", "reviewer_instruction"),
            ("summaryBase", "더 간결하게", "reviewer_instruction"),
            ("synopsisText", "더 간결하게", "reviewer_instruction"),
        ]
    )
    view = second.record.payload["view"]
    assert view["synopsisText"] == "Eren joins the Scouts. (concise)"
    assert view["summaryBase"][0]["description"] == "Detail (concise)"
    assert repo.regen_instruction(key) is None  # 착지와 함께 풀렸다


def test_a_reviewer_instruction_rewrites_every_prose_leaf_of_a_list_section() -> None:
    """항목 배열 절(단서판)의 지침은 항목 안의 프로즈 리프 하나하나에 걸린다 — 절을 통째로 다시
    쓰지 않아 항목 집합·순서는 그대로고, 코드 소유 값(회차 스탬프 등)은 손대지 않는다."""
    from pipeline.materialize.models import RegenRequest

    items = [
        {"title": "First clue", "description": "Alpha happens."},
        {"title": "Second clue", "description": "Beta happens."},
    ]
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, items=items)])
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    calls: list[tuple[str, str]] = []

    def rewrite(section: str, text: str, finding: ViewFinding) -> str:
        calls.append((section, text))
        return f"{text} (concise)"

    binder = ViewRepairBinderImpl(rewriter=rewrite)
    first = _assemble(repo, key=key, judge=FixtureViewJudge([_pass()]), repair_binder=binder)
    assert calls == []
    assert repo.request_view_regen(RegenRequest(key=key, instruction="더 간결하게"))
    second = _assemble(repo, key=key, judge=FixtureViewJudge([_pass()]), repair_binder=binder)

    assert sorted(calls) == sorted(
        ("clue", leaf) for item in items for leaf in (item["title"], item["description"])
    )
    before = first.record.payload["view"]["clue"]
    after = second.record.payload["view"]["clue"]
    assert len(after) == len(before) == 2
    assert [c["title"] for c in after] == ["First clue (concise)", "Second clue (concise)"]
    assert [c["description"] for c in after] == ["Alpha happens. (concise)", "Beta happens. (concise)"]
    assert [c["episodeNumber"] for c in after] == [c["episodeNumber"] for c in before]


@pytest.mark.parametrize(
    ("original", "rewritten", "reason"),
    [
        ("Kishibe", "### Denji\nDenji is a desperately poor young boy.", "markdown"),
        ("Kishibe", "기시베", "script:hangul"),
        ("Trainees", "キシベ", "script:kana"),
        ("Fox Devil", "狐の悪魔", "script:kana"),
        ("Leader", "首領", "script:han"),
        ("Denji", "**Denji** the hunter", "markdown"),
        (
            "Kishibe",
            "Kishibe the veteran devil hunter who trains Denji and Power under Makima's orders and "
            "then kills them all",
            "growth",
        ),
        (
            "Dr. Jaeger",
            "Dr. Jaeger " + "is the father who left the basement key and the journals " * 4,
            "growth",
        ),
        ("Denji", "Denji, Power, Aki Hayakawa, Kobeni", "list"),
        ("Public Safety", "Public Safety; Special Division 4; Devil Hunters", "list"),
        ("Kishibe", "Kishibe\nCaptain of Division 1", "newline"),
        ("Kishibe", "Kishibe\n- Captain\n- Trains Denji", "markdown"),
        ("Kishibe", "1. Kishibe\n2. Denji", "markdown"),
        ("Kishibe", "__Kishibe__ the hunter", "markdown"),
        ("Aki", "Aki Hayakawa", None),
        ("Bat Devil", "Power's Deal with the Bat Devil", None),
        ("Akane is killed.", "Akane is killed, and Makima blames the Snake Devil.", None),
        (
            "Akane is killed.",
            "Makima reports Akane was killed by the Snake Devil, likely a suicide tied to her pact.",
            None,
        ),
        ("Detail", "Detail (concise)", None),
        ("상정", "짐작", None),  # 원래 칸에 있던 문자는 수정 탓이 아니다
    ],
    ids=[
        "label-to-markdown",
        "label-to-hangul",
        "label-to-kana",
        "label-to-kana-mixed",
        "label-to-han",
        "bold",
        "label-to-paragraph",
        "abbrev-name-to-paragraph",
        "member-to-roster",
        "tags-merged",
        "label-newline",
        "label-to-dash-list",
        "label-to-numbered-list",
        "underscore-bold",
        "name-completed",
        "title-expanded",
        "short-sentence-gains-comma",
        "sentence-expanded",
        "small-edit",
        "script-already-there",
    ],
)
def test_instruction_leaf_reject_flags_only_what_the_rewrite_newly_introduced(
    original, rewritten, reason
) -> None:
    from pipeline.materialize.view_repair import instruction_leaf_reject

    assert instruction_leaf_reject(original, rewritten) == reason


def test_a_reviewer_instruction_keeps_a_leaf_whose_rewrite_broke_and_still_lands_the_others() -> None:
    """지침이 한 칸을 망가뜨리면 그 칸만 원래대로 남고, 같은 뷰의 다른 칸 수정은 그대로 들어간다.

    실측(체인소 맨 10/9): 한국어 지침이 이름·별칭 같은 짧은 칸까지 다시 쓰게 해, 영어 뷰의 칸이 한국어
    마크다운 덩어리가 된 채 게시 가능 상태로 남았다 — 원어 레인은 외국 문자 검사를 지나지 않는다.
    """
    from pipeline.materialize.models import RegenRequest

    items = [
        {"title": "First clue", "description": "Alpha happens."},
        {"title": "Second clue", "description": "Beta happens."},
    ]
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, items=items)])
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    tools: list = []

    def rewrite(section: str, text: str, finding: ViewFinding) -> str:
        if text.endswith("clue"):
            return "### 단서\n* **결과**: 지침을 받아 적은 덩어리"
        return f"{text} (concise)"

    class _Recording(ViewRepairBinderImpl):
        def bind(self, *args, **kwargs):
            tool = super().bind(*args, **kwargs)
            tools.append(tool)
            return tool

    binder = _Recording(rewriter=rewrite)
    _assemble(repo, key=key, judge=FixtureViewJudge([_pass()]), repair_binder=binder)
    assert repo.request_view_regen(RegenRequest(key=key, instruction="제목은 짧게, 설명은 간결하게"))
    second = _assemble(repo, key=key, judge=FixtureViewJudge([_pass()]), repair_binder=binder)

    after = second.record.payload["view"]["clue"]
    assert [c["title"] for c in after] == ["First clue", "Second clue"]
    assert [c["description"] for c in after] == ["Alpha happens. (concise)", "Beta happens. (concise)"]
    assert "reviewer_instruction:leaf_rejected:script:hangul" in tools[-1].unrouted


def test_a_reviewer_instruction_never_rewrites_the_reference_ids_that_keep_characters_on_the_graph() -> None:
    """참조 id는 표시 문자열이 아니다 — 지침이 고쳐 쓰면 resolve가 그 인물을 조용히 떨어뜨린다.

    검증 재현: 영어 지침(「Use full names」)만으로 재작성기가 `42:character:kishibe` 같은 id 칸을 이름으로
    바꿔, 관계도가 3명 → 1명이 됐고 반려·사유는 0건이었다. id 칸은 재작성기에 아예 가지 않는다.
    """
    from pipeline.materialize.models import RegenRequest

    ids = ("42:character:kishibe", "42:character:denji", "42:character:power")
    core = {
        "characters": [
            {
                "entityId": entity,
                "alias": entity.rsplit(":", 1)[1].title(),
                "groupTag": [],
                "description": f"{entity.rsplit(':', 1)[1].title()} hunts devils.",
                "subDescription": [],
                "relations": [],
            }
            for entity in ids
        ],
        "relationType": [],
        "relationLine": [],
    }
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, payload=core)],
        names=[entity_name(e, e.rsplit(":", 1)[1].title(), reveal=1, lang="en") for e in ids],
    )
    key = ViewKey(42, 5, "en", BLOCK_CHARACTER_GRAPH)
    seen: list[str] = []

    def rewrite(section: str, text: str, finding: ViewFinding) -> str:
        seen.append(text)
        if text in ids:
            return text.rsplit(":", 1)[1].title()  # 지침대로 「이름」을 써 넣는 재작성기
        return f"{text} (full name)"

    binder = ViewRepairBinderImpl(rewriter=rewrite)
    first = _assemble(repo, key=key, judge=FixtureViewJudge([_pass()]), repair_binder=binder)
    before = len(first.record.payload["view"]["characters"])
    assert repo.request_view_regen(RegenRequest(key=key, instruction="Use full names"))
    second = _assemble(repo, key=key, judge=FixtureViewJudge([_pass()]), repair_binder=binder)

    assert not set(seen) & set(ids)
    assert len(second.record.payload["view"]["characters"]) == before == 3


def test_a_reviewer_instruction_whose_every_leaf_was_rejected_leaves_a_reason_for_the_reviewer() -> None:
    """지침이 하나도 못 들어가면 사람 몫 사유가 선다 — 심판이 원본을 합격시켜도 흔적 없이 소비되지 않는다.

    종전: 칸이 전부 반려되면 원본 판으로 심판이 돌고, 합격이면 검수 신호가 꺼져 사유 행이 0건이었다 —
    어드민은 지침이 반영됐다고 읽는다. 「고칠 칸 없음」 표지도 함께 붙어 진단이 어긋났다.
    """
    from pipeline.materialize.models import RegenRequest
    from pipeline.materialize.review_reason import (
        HARNESS_UNREPAIRABLE,
        REASON_HARNESS,
        InMemoryViewReviewReasonSink,
    )

    items = [
        {"title": "First clue", "description": "Alpha happens."},
        {"title": "Second clue", "description": "Beta happens."},
    ]
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, items=items)])
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()

    def rewrite(section: str, text: str, finding: ViewFinding) -> str:
        return "### 단서\n* **결과**: 지침을 받아 적은 덩어리"

    binder = ViewRepairBinderImpl(rewriter=rewrite)
    _assemble(repo, key=key, judge=FixtureViewJudge([_pass()]), repair_binder=binder, reason_sink=sink)
    assert repo.request_view_regen(RegenRequest(key=key, instruction="제목은 짧게"))
    second = _assemble(
        repo, key=key, judge=FixtureViewJudge([_pass()]), repair_binder=binder, reason_sink=sink
    )

    assert [c["title"] for c in second.record.payload["view"]["clue"]] == ["First clue", "Second clue"]
    assert second.record.signal_harness is True
    reason = sink.reason_of(key, REASON_HARNESS)
    assert reason.code == HARNESS_UNREPAIRABLE
    assert "reviewer_instruction:leaf_rejected:script:hangul" in reason.detail["unrouted"]
    assert "reviewer_instruction::no_prose_leaf" not in reason.detail["unrouted"]


def test_a_rubric_generation_bump_rescores_even_with_the_same_rubric_text(monkeypatch) -> None:
    """루브릭 세대는 심판 입력 지문의 성분이다 — 문면·모델이 그대로여도 세대를 올리면 다시 채점한다
    (지문 밖의 판정 변경 — 심판 코드·통과 임계 — 을 반영하는 유일한 수단이다)."""
    from pipeline.materialize import recipe

    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    first = _assemble(repo, key=key, judge=FixtureViewJudge([_pass()]), rubric="rubric-v1")
    monkeypatch.setitem(recipe.GENERATIONS, recipe.AXIS_RUBRIC, 2)
    judge = _CountingJudge()

    second = _assemble(repo, key=key, judge=judge, rubric="rubric-v1")

    assert second.record.input_hash != first.record.input_hash
    assert judge.calls == 1


def test_a_reserved_block_regen_does_not_restore_the_adopted_repair() -> None:
    """재생성 예약(지침 없는 블록 재생성 명령)은 사람이 다시 뽑으라고 한 판이다 — 수리본을 되살려 판정을
    물려받지 않고 수리 전 판에서 다시 출발해 심판이 다시 본다."""
    from pipeline.materialize.models import RegenRequest

    items = [{"title": "정상 단서", "description": "설명"}, {"title": "TODO", "description": "TBD"}]
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, items=items)])
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    script = [_fail(ViewFinding(criterion="placeholder", target="clue")), _pass()]
    first = _assemble(
        repo, key=key, judge=FixtureViewJudge(script), repair_binder=ViewRepairBinderImpl()
    )
    assert first.record.harness_repair_rounds == 1
    assert repo.request_view_regen(RegenRequest(key=key))

    judge = _CountingJudge()
    second = _assemble(repo, key=key, judge=judge, repair_binder=ViewRepairBinderImpl())

    assert judge.calls >= 1
    assert second.harness_skipped is False


def test_judge_glossary_translated_view_title_only_term_is_not_listed() -> None:
    """번역 뷰 심판의 확정 표기는 심판이 보는 본문으로 고른다 — TMDB 회차명에만 나오는 표기는 싣지 않는다."""
    from types import SimpleNamespace

    from pipeline.materialize.models import GlossaryRow
    from pipeline.materialize.node import _judge_glossary

    def term(entity_id: str, surface_en: str, display_ko: str) -> GlossaryRow:
        return GlossaryRow(
            entity_id=entity_id, anime_id=42, lang="ko", surface_en=surface_en, display_ko=display_ko,
            is_person=False,
        )

    rows = (term("t:maria", "Wall Maria", "월 마리아"), term("t:rose", "Wall Rose", "월 로제"))
    lane = SimpleNamespace(glossary=rows, masked_surfaces=frozenset(), translates=True)
    main = SimpleNamespace(source="The scouts retreat behind Wall Rose.")
    view = {"epTitle": "월 마리아 함락", "summaryBase": "조사병단은 월 로제 안으로 물러난다."}

    picked = _judge_glossary(lane, main, view)

    assert "Wall Rose" in picked
    assert "Wall Maria" not in picked
