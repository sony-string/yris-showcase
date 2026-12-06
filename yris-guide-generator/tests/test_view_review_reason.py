"""검수 사유 적재 — 켜진 신호가 「무엇 때문에」를 말하는가(실검수 NEW-3·4·7 회귀).

실측 셋을 그대로 재현한다:
  ① 하네스 신호 17행 전부 재수리 라운드 0 — 배지만 있고 무엇을 했는지가 없다.
  ② 전방 누출로 draft에 묶인 행에 근거가 하나도 없다.
  ③ 필수 필드가 빠진 payload가 gate① 통과로 기록됐고, 스키마 거부와 필러 배지 드롭이 같은 신호로 보인다.
"""

from __future__ import annotations

import copy

import pytest
from pipeline.materialize.config import MaterializeConfig
from pipeline.materialize.harness_loop import ViewFinding, ViewJudgment
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import (
    BLOCK_BATTLE_RECORD,
    BLOCK_CLUE_BOARD,
    BLOCK_EPISODE_SUMMARY,
    BLOCK_TIMELINE,
    IsolationMarker,
    ViewKey,
)
from pipeline.materialize.node import RenderPrompts, assemble_view, run_lane
from pipeline.materialize.review_reason import (
    ADVISORY_HALLUCINATION,
    BLEED_EVIDENCE,
    BLEED_EVIDENCE_MISSING,
    BLEED_EVIDENCE_UNAVAILABLE,
    HARNESS_INHERITED,
    HARNESS_NO_PROGRESS,
    HARNESS_REPAIRED,
    HARNESS_UNREPAIRABLE,
    ISOLATION_OVERLAY_SCHEMA_REJECT,
    ISOLATION_OVERSIZE,
    ISOLATION_SCHEMA_REJECT,
    ISOLATION_SOURCE_UNAVAILABLE,
    ISOLATION_TRANSLATION_FAIL,
    REASON_ADVISORY,
    REASON_FORWARD_BLEED,
    REASON_HARNESS,
    REASON_ISOLATION,
    BleedingDelta,
    InMemoryViewReviewReasonSink,
    isolation_reason,
)
from pipeline.materialize.view_repair import (
    ViewRepairBinderImpl,
    ViewRepairTool,
    _adjudicate_unroutable,
    _repair_core,
)

from tests.support.materialize import (
    FixtureLlm,
    FixtureViewJudge,
    InMemoryMaterializeRepo,
    arc,
    delta,
    filler_delta,
)

_MODEL_ID = (("generation", "gemini-3.5-flash"), ("scoring", "gemini-3.1-pro"))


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


def _clue_delta(delta_id, *, n, **kw):
    payload = {"clue": [{"title": f"단서{n}", "description": "설명"}]}
    return delta(delta_id, block=BLOCK_CLUE_BOARD, n=n, payload=payload, **kw)


def _assemble(repo, *, key, sink=None, llm=None, **kw):
    localizer = Localizer(llm or FixtureLlm(), model="gemini-3.5-flash")
    return assemble_view(
        key,
        repo=repo,
        config=_config(),
        localizer=localizer,
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
        reason_sink=sink,
        **kw,
    )


def _fail(*findings) -> ViewJudgment:
    return ViewJudgment(verdict="fail", confidence=0.4, findings=tuple(findings))


def _pass() -> ViewJudgment:
    return ViewJudgment(verdict="pass", confidence=0.9)


# ── ① 하네스 신호 ↔ 라운드 카운터 정합 ──────────────────────────────
def test_a_harness_signal_never_stands_without_a_reason() -> None:
    """신호가 켜졌으면 사유 행이 반드시 선다 — 「배지만 있고 무엇을 했는지 없음」 상태의 제거."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    judge = FixtureViewJudge(
        [_fail(ViewFinding(criterion="translation_quality", target="clue")) for _ in range(4)]
    )
    outcome = _assemble(repo, key=key, sink=sink, judge=judge)
    assert outcome.record.signal_harness is True
    reason = sink.reason_of(key, REASON_HARNESS)
    assert reason is not None
    # 같은 지적이 반복되면 정체로 조기 정지한다 — 그 사실이 그대로 사유 코드다.
    assert reason.code == HARNESS_NO_PROGRESS


def test_the_reason_reports_the_rounds_that_ran_even_when_no_repair_was_adopted() -> None:
    """실측 회귀: 뷰 행의 재수리 라운드는 **채택분**만 센다 — 시도 라운드는 사유가 기억한다.

    이 조합(신호 on · 뷰 행 라운드 0 · 실제로는 K 라운드 시도)이 실검수에서 17행 전부였다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    # 대상은 **뷰에 실제로 있는 문자열**이어야 한다 — 없는 문자열을 지적하면 해소 판정이 무조건
    # 참이 되어(사라진 것으로 읽힌다) 채택 갈래로 새고, 이 테스트가 보려는 조합이 안 만들어진다.
    judge = FixtureViewJudge(
        [
            _fail(ViewFinding(criterion="translation_quality", target=target))
            for target in ("단서3", "설명", "단서3", "설명")
        ]
    )
    outcome = _assemble(
        repo, key=key, sink=sink, judge=judge, repair_binder=ViewRepairBinderImpl()
    )
    reason = sink.reason_of(key, REASON_HARNESS)
    assert outcome.record.harness_repair_rounds == 0  # 채택된 수리본 없음(원본 게시).
    assert reason.detail["rounds_attempted"] > 0  # 그래도 몇 라운드 돌았는지는 남는다.
    assert reason.detail["repair_adopted"] is False
    assert reason.detail["findings"]  # 무엇이 지적됐는지도 함께.


def test_an_adopted_repair_is_named_as_such() -> None:
    """수리본이 채택되면 게시본의 정체가 곧 사유다(코드 = repaired)."""
    items = [{"title": "정상 단서", "description": "설명"}, {"title": "TODO", "description": "TBD"}]
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CLUE_BOARD, n=3, payload={"clue": items})]
    )
    # core 편집 수리(빈 값·플레이스홀더 제거)는 원어 레인 전용이다(EN-first — 항목 집합은 원어가
    # 확정하고 번역 레인은 재번역만 한다).
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    judge = FixtureViewJudge([_fail(ViewFinding(criterion="placeholder", target="clue")), _pass()])
    outcome = _assemble(
        repo, key=key, sink=sink, judge=judge, repair_binder=ViewRepairBinderImpl()
    )
    reason = sink.reason_of(key, REASON_HARNESS)
    assert outcome.record.harness_repair_rounds == 1
    assert reason.code == HARNESS_REPAIRED
    assert reason.detail["repair_adopted"] is True
    assert reason.detail["findings"] == []  # 라운드 0 지적이 전부 해소됐다 — 남길 것이 없다.
    assert outcome.record.signal_harness is False  # 볼 것이 없으면 검수 큐에 안 올린다.


def test_an_adopted_repair_still_signals_what_it_could_not_fix() -> None:
    """수리본이 채택돼 합격해도, 라운드 0 지적 중 게시본에 남은 것이 있으면 신호와 사유로 낸다.

    실측: 수리를 돌아 합격한 뷰 13장 중 12장이 「볼 것 없음」으로 나갔고, 그 안에 정본 표기가
    되돌아간 자리가 섞여 있었다. 합격 종결이 무조건 신호를 끄던 자리라 게시본과 기록이 갈렸다.
    """
    items = [{"title": "정상 단서", "description": "설명"}, {"title": "TODO", "description": "TBD"}]
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CLUE_BOARD, n=3, payload={"clue": items})]
    )
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    judge = FixtureViewJudge(
        [
            # 앞은 도구가 받아 실제로 고치고(자리표시자 항목 제거), 뒤는 도구가 없어 그대로 남는다.
            _fail(
                ViewFinding(criterion="placeholder", target="clue"),
                ViewFinding(criterion="assembly_consistency", target="정상 단서"),
            ),
            _pass(),
        ]
    )
    outcome = _assemble(
        repo, key=key, sink=sink, judge=judge, repair_binder=ViewRepairBinderImpl()
    )
    reason = sink.reason_of(key, REASON_HARNESS)
    assert outcome.record.harness_repair_rounds == 1  # 수리본이 게시본이 됐다.
    assert reason.detail["repair_adopted"] is True
    assert [f["criterion"] for f in reason.detail["findings"]] == ["assembly_consistency"]
    assert outcome.record.signal_harness is True


def test_an_unrepairable_stop_still_adopts_the_successful_repairs() -> None:
    """수리 불가 지적이 남아도 그 라운드에 성공한 수리는 채택된다 — 종전엔 pass 종결에서만
    채택이라, 못 고치는 지적 하나가 성공한 수리까지 폐기시켜 게시본이 되레 나빠졌다."""
    items = [{"title": "정상 단서", "description": "설명"}, {"title": "TODO", "description": "TBD"}]
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CLUE_BOARD, n=3, payload={"clue": items})]
    )
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    unfixable = ViewFinding(
        criterion="translation_quality", section="clue", target="broken english"
    )  # 원어 레인 — 돌릴 번역기가 없다(source_lang 마크 → 수리 불가)
    judge = FixtureViewJudge(
        [
            _fail(ViewFinding(criterion="placeholder", target="clue"), unfixable),
            _fail(unfixable),  # 플레이스홀더는 수리로 소멸 — 남은 것은 도구 밖뿐
        ]
    )
    outcome = _assemble(
        repo, key=key, sink=sink, judge=judge, repair_binder=ViewRepairBinderImpl()
    )
    assert outcome.record.harness_stop_reason == "unrepairable"
    assert outcome.record.harness_repair_rounds == 1  # 성공한 수리(플레이스홀더 제거)가 채택됐다
    assert outcome.record.signal_harness is True  # 수리 불가 지적은 사람 몫 — 신호는 켠 채
    reason = sink.reason_of(key, REASON_HARNESS)
    # 수리 불가가 채택보다 먼저다 — repaired로 접으면 「신호 켜진 repaired 행」이 생겨 코드 하나로
    # 거르는 검수 화면·경보에서 사람 몫이 정상 수리 건과 섞인다. 채택 사실은 detail이 말한다.
    assert reason.code == HARNESS_UNREPAIRABLE
    assert reason.detail["repair_adopted"] is True
    assert reason.detail["view_stop_reason"] == "unrepairable"
    assert reason.detail["unrouted"]  # 무엇이 도구 밖이었는지가 목록으로 남는다


def test_a_stop_with_only_unroutable_findings_is_coded_unrepairable() -> None:
    """수리가 하나도 채택되지 않은 수리 불가 종결 — 사유 코드가 정체(no_progress)와 갈린다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    unfixable = ViewFinding(
        criterion="translation_quality", section="clue", target="broken english"
    )
    judge = FixtureViewJudge([_fail(unfixable), _fail(unfixable)])
    outcome = _assemble(
        repo, key=key, sink=sink, judge=judge, repair_binder=ViewRepairBinderImpl()
    )
    assert outcome.record.harness_stop_reason == "unrepairable"
    assert outcome.record.harness_repair_rounds == 0  # 채택된 수리본 없음(원본 게시)
    reason = sink.reason_of(key, REASON_HARNESS)
    assert reason.code == HARNESS_UNREPAIRABLE
    assert reason.detail["unrouted"]


def test_an_inherited_signal_says_it_came_from_the_previous_run() -> None:
    """프로즈 불변 재물질화는 재채점 0이다 — 그 신호의 출처가 이번 실행이 아님을 사유가 밝힌다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    judge = FixtureViewJudge([_fail(ViewFinding(criterion="empty_value", target="clue"))] * 8)
    _assemble(repo, key=key, sink=sink, judge=judge)
    _assemble(repo, key=key, sink=sink, judge=judge)  # 2회차 — 프로즈 불변이라 승계.
    reason = sink.reason_of(key, REASON_HARNESS)
    assert reason.code == HARNESS_INHERITED
    assert reason.detail["rounds_attempted"] == 0


def test_a_clean_view_records_no_reason_at_all() -> None:
    """사유는 신호를 설명할 뿐이다 — clean 뷰에 사유 행이 서면 화면이 거짓말을 한다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    outcome = _assemble(repo, key=key, sink=sink, judge=FixtureViewJudge([_pass()]))
    assert outcome.record.risk_signals() == dict.fromkeys(outcome.record.risk_signals(), False)
    assert sink.reasons_for(key) == []


def test_reasons_are_replaced_when_the_view_is_rematerialized() -> None:
    """사유의 수명 = 뷰 행의 수명. 꺼진 신호를 설명하는 사유가 남지 않는다."""
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    bleeding = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, forward_bleed=True)])
    _assemble(bleeding, key=key, sink=sink)
    assert sink.reason_of(key, REASON_FORWARD_BLEED) is not None
    clean = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    _assemble(clean, key=key, sink=sink)
    assert sink.reasons_for(key) == []


# ── ② 전방 누출 근거 ────────────────────────────────────────────────
def test_forward_bleed_reason_carries_the_citation_anchors() -> None:
    """검역 사유는 **어느 delta가 어느 회차를 앞질렀는가**를 좌표로 싣는다(원문 아님)."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, forward_bleed=True)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()

    def reader(anime_id: int, delta_id: str):
        return BleedingDelta(
            delta_id=delta_id, episode_ordinal=0,
            evidence=((7, 142, "미래를 앞질러 실린 서술"),), evidence_valid=True,
        )

    outcome = _assemble(repo, key=key, sink=sink, bleed_reader=reader)
    reason = sink.reason_of(key, REASON_FORWARD_BLEED)
    assert outcome.record.signal_forward_bleed is True
    assert reason.code == BLEED_EVIDENCE
    (recorded,) = reason.detail["deltas"]
    assert recorded["delta_id"] == "d1"
    assert recorded["episode_ordinal"] == 3  # 회차는 fold가 아는 값이 실린다.
    assert recorded["evidence"] == [
        {"future_ordinal": 7, "line": 142, "delta_claim": "미래를 앞질러 실린 서술"}
    ]


def test_bleeding_snapshot_serialization_and_restore_are_symmetric() -> None:
    """직렬화는 싣는데 복원이 버리는 비대칭 금지 — 원어 판이 실은 인용이 번역 판 사유에서 사라지면
    같은 값이 언어에 따라 다르게 보인다(축소 채점 플래그에서 실제로 났던 사고와 같은 모양)."""
    from pipeline.materialize.node import _bleeding_from_snapshot

    delta = BleedingDelta(
        delta_id="d1", episode_ordinal=3,
        evidence=((7, 142, "무근거로 지목된 서술"),), evidence_valid=False, evidence_reduced=True,
    )

    (restored,) = _bleeding_from_snapshot({"bleeding": [delta.as_dict()]})

    assert restored == delta


def test_forward_bleed_without_any_citation_is_recorded_as_missing_evidence() -> None:
    """근거 0건도 사유다 — 실측 clue-board 4행이 「근거 없이 draft」였고 그 상태가 안 보였다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, forward_bleed=True)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()

    def reader(anime_id: int, delta_id: str):
        return BleedingDelta(delta_id=delta_id, episode_ordinal=0, evidence_valid=False)

    _assemble(repo, key=key, sink=sink, bleed_reader=reader)
    reason = sink.reason_of(key, REASON_FORWARD_BLEED)
    assert reason.code == BLEED_EVIDENCE_MISSING
    assert reason.detail["deltas"][0]["evidence_valid"] is False


def test_forward_bleed_without_a_reader_says_the_evidence_is_unreadable() -> None:
    """판독 경로가 없으면 「근거 있음」으로 위장하지 않는다(조용한 공백 금지)."""
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3, forward_bleed=True)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    _assemble(repo, key=key, sink=sink)
    assert sink.reason_of(key, REASON_FORWARD_BLEED).code == BLEED_EVIDENCE_UNAVAILABLE


# ── ③ 스키마 거부 ↔ gate① ↔ 필러 드롭 분리 ─────────────────────────
def test_a_contract_violating_payload_fails_gate1_and_is_not_recorded() -> None:
    """실측 회귀: 계약 위반 payload가 gate① 통과로 기록됐다 — 필수 필드 결손이면 gate①을 통과시키지
    않고 payload도 싣지 않는다(빈 껍데기 게시 금지).

    항상 나와야 하는 블록(회차 요약)에 접힌 delta가 하나도 없으면 줄거리(`synopsisText`)가 없다 — 전투
    기록과 달리 빈 상태가 정상이 아니라서 결손 그대로 격리된다.
    """
    repo = InMemoryMaterializeRepo(deltas=[])
    key = ViewKey(42, 1, "ko", BLOCK_EPISODE_SUMMARY)
    sink = InMemoryViewReviewReasonSink()
    outcome = _assemble(repo, key=key, sink=sink)
    assert outcome.record.isolation_marker == IsolationMarker.SCHEMA_REJECT.value
    assert outcome.record.gate1_passed is False
    assert outcome.record.gate2_passed is False
    assert outcome.record.payload == {}
    reason = sink.reason_of(key, REASON_ISOLATION)
    assert reason.code == ISOLATION_SCHEMA_REJECT
    assert any("synopsisText" in err for err in reason.detail["contract_errors"])


def test_an_empty_battle_record_is_a_valid_empty_state_not_a_contract_violation() -> None:
    """운영 프리렌 1·2화: 전투가 아직 없는 경계의 전투 기록은 빈 상태가 정상이다(계약 README·블록별 공백
    허용 정책). 필수 안내문을 채울 delta가 없어 격리되던 것을 빈 안내문으로 성립시킨다."""
    repo = InMemoryMaterializeRepo(deltas=[])
    key = ViewKey(42, 1, "en", BLOCK_BATTLE_RECORD)
    sink = InMemoryViewReviewReasonSink()
    outcome = _assemble(repo, key=key, sink=sink)
    assert outcome.record.isolation_marker is None
    assert outcome.record.gate1_passed is True
    assert outcome.record.payload["view"] == {"battle": [], "note": ""}
    assert sink.reason_of(key, REASON_ISOLATION) is None


def test_a_filler_badge_drop_is_told_apart_from_a_schema_reject() -> None:
    """필러 배지 레인만 떨어진 경우는 본문이 유효하다 — 어드민이 할 일이 다르므로 코드가 갈린다."""
    deltas = [
        delta(
            "c1",
            block=BLOCK_TIMELINE,
            n=746,
            payload={"timeline": [{"title": "본편", "description": "설명"}]},
        ),
        filler_delta(
            "f1",
            block=BLOCK_TIMELINE,
            n=748,
            arc_id="silvermine",
            payload={"timeline": [{"title": "필러", "extraneous": "boom"}]},
        ),
    ]
    repo = InMemoryMaterializeRepo(deltas=deltas, arcs=[arc("silvermine", start=747, end=750)])
    key = ViewKey(42, 749, "ko", BLOCK_TIMELINE)
    sink = InMemoryViewReviewReasonSink()
    outcome = _assemble(repo, key=key, sink=sink)
    assert outcome.record.isolation_marker == IsolationMarker.SCHEMA_REJECT.value
    assert outcome.record.gate1_passed is True  # 게시본(본문)은 계약을 지킨다.
    assert outcome.record.payload["view"]["timeline"]  # 본문은 실린 채 남는다.
    reason = sink.reason_of(key, REASON_ISOLATION)
    assert reason.code == ISOLATION_OVERLAY_SCHEMA_REJECT
    assert reason.detail["overlay_failed"] is True


def test_the_review_surface_carries_the_reason_the_judge_wrote() -> None:
    """사유·수리 지침은 원문이 아니라 **심판이 쓴 판정문**이다 — 버리면 화면이 왜인지를 못 받는다.

    종전엔 기준과 대상만 실어서, 검수 화면이 사유 자리를 「원천이 사유를 싣지 않았다」로 표시했다.
    원천은 싣고 있었고 옮기는 자리에서 버리고 있었다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    judge = FixtureViewJudge(
        [
            _fail(
                ViewFinding(
                    criterion="translation_quality",
                    section="clue",
                    target="그랜드 라인로",
                    reason="자음으로 끝나는 명사에 잘못된 조사가 결합됐다",
                    repair_hint="그랜드 라인으로",
                )
            )
        ]
        * 4
    )

    _assemble(repo, key=key, sink=sink, judge=judge, repair_binder=ViewRepairBinderImpl())

    finding = sink.reason_of(key, REASON_HARNESS).detail["findings"][0]
    assert finding["reason"] == "자음으로 끝나는 명사에 잘못된 조사가 결합됐다"
    assert finding["repair_note"] == "그랜드 라인으로"
    assert finding["section"] == "clue"  # 수리가 자리를 찾는 축
    assert finding["target"] == "그랜드 라인로"  # 사람이 읽는 근거


def test_the_repair_finds_its_target_by_section_not_by_the_quoted_text() -> None:
    """수리는 **섹션**으로 자리를 찾는다 — 대상 문자열로 찾으면 한 번도 못 맞힌다.

    실측에서 심판이 넣은 대상은 "해병에 입대하기를 바란다…" 같은 본문 조각이었고, 수리는 그 값을
    섹션 키로 조회했다. 맞을 리가 없어 수리가 통째로 무력했고 재판정에서 같은 지적이 그대로 나왔다.
    """
    core = {"clue": [{"title": "정상", "description": "설명"}, {"title": "", "description": ""}]}

    by_section, _retranslate, unrouted, _restored = _repair_core(
        core,
        [
            ViewFinding(
                criterion="empty_value",
                section="clue",
                target="빈 제목의 단서 카드",
            )
        ],
        translates=False,  # core 편집 수리는 원어 레인 전용(EN-first)
    )

    assert by_section is not None  # 섹션으로 찾아 실제로 고쳤다
    assert len(by_section["clue"]) == 1
    assert unrouted == []


def test_a_finding_without_a_section_still_falls_back_to_the_old_behaviour() -> None:
    """섹션 없는 옛 판정을 깨뜨리지 않는다 — 대상 문자열이 섹션이던 시절의 형태."""
    core = {"clue": [{"title": "", "description": ""}, {"title": "정상", "description": "설명"}]}

    repaired, _retranslate, unrouted, _restored = _repair_core(
        core,
        [ViewFinding(criterion="empty_value", target="clue")],
        translates=False,  # core 편집 수리는 원어 레인 전용(EN-first)
    )

    assert repaired is not None
    assert unrouted == []


def test_a_masking_derived_translation_finding_is_not_sent_back_to_the_translator() -> None:
    """마스킹 토큰이 든 지적은 재번역이 원리적으로 못 고친다 — 라운드를 태우지 않고 갈라 적는다.

    다시 번역해도 gate②가 같은 이름을 같은 토큰으로 다시 가리므로 산출이 글자 그대로 돌아온다.
    실측 10차에서 마스킹 토큰 10건과 정체 9건이 같은 뷰들에서 났다.
    """
    from gates.name_exposure import MASK_TOKEN

    core = {"clue": [{"title": "단서", "description": f"{MASK_TOKEN}가 검을 뽑았다"}]}

    repaired, retranslate, unrouted, _restored = _repair_core(
        core,
        [
            ViewFinding(
                criterion="translation_quality",
                section="clue",
                target=f"{MASK_TOKEN}가 검을 뽑았다",
                reason="주어가 읽히지 않는다",
            )
        ],
    )

    assert retranslate == ()  # 번역기로 보내지 않는다
    assert repaired is None  # 결정적 편집 도구도 닿지 않는다
    assert unrouted == [("translation_quality", "clue", "masked")]  # 미배선과 갈라 적힌다


def test_a_translation_finding_on_the_source_lane_is_not_sent_to_a_translator_that_never_runs() -> None:
    """원어 레인에는 localize가 아예 안 돈다 — 재번역으로 보내면 라운드만 태우고 정체로 끝난다.

    실측(3~4화 증분): 영문 추론 보드 2판이 「Zoro is freed by Zoro」 비문을 번역 축으로 받아
    no_progress로 종결됐다. 지적 자체는 정당하지만 옮기는 과정의 결함이 아니라 원문을 만든 단계의
    결함이라, 이 도구가 받을 것이 아니다.
    """
    core = {"columns": [{"title": "추론", "description": "Zoro is freed by Zoro"}]}

    repaired, retranslate, unrouted, _restored = _repair_core(
        core,
        [
            ViewFinding(
                criterion="translation_quality",
                section="columns",
                target="Zoro is freed by Zoro",
                reason="동일 인물이 주어와 행위자로 중복 사용된 비문",
            )
        ],
        translates=False,
    )

    assert retranslate == ()  # 없는 번역기로 보내지 않는다
    assert repaired is None
    assert unrouted == [("translation_quality", "columns", "source_lang")]  # 마스킹 유래와 사유를 가른다


def test_the_source_lane_guard_does_not_touch_other_criteria() -> None:
    """번역기가 없다고 결정적 도구까지 멈추면 원어 뷰가 빈 값·플레이스홀더를 영영 안고 간다."""
    core = {"clue": [{"title": "정상", "description": "설명"}, {"title": "", "description": ""}]}

    repaired, _retranslate, unrouted, _restored = _repair_core(
        core,
        [ViewFinding(criterion="empty_value", section="clue", target="빈 카드")],
        translates=False,
    )

    assert repaired is not None and len(repaired["clue"]) == 1
    assert unrouted == []


def test_a_plain_translation_finding_still_reaches_the_translator() -> None:
    """판별식이 번역 축 전체를 막지 않는다 — 마스킹 토큰이 없는 지적은 종전대로 재번역이다."""
    core = {"clue": [{"title": "단서", "description": "그랜드 라인로 향한다"}]}

    _repaired, retranslate, unrouted, _restored = _repair_core(
        core,
        [
            ViewFinding(
                criterion="translation_quality",
                section="clue",
                target="그랜드 라인로 향한다",
                reason="조사 결합 오류",
            )
        ],
    )

    assert retranslate == (("clue", "그랜드 라인로 향한다"),)
    assert unrouted == []


def test_masking_derived_notes_are_not_loaded_onto_the_retranslation_prompt() -> None:
    """재번역 대상에서 빠진 지적의 지침만 실으면 고칠 수 없는 자리를 두고 프롬프트만 길어진다."""
    from gates.name_exposure import MASK_TOKEN
    from pipeline.materialize.view_repair import _translation_notes

    notes = _translation_notes(
        [
            ViewFinding(
                criterion="translation_quality",
                section="clue",
                target=f"{MASK_TOKEN}가 검을 뽑았다",
                reason="주어가 읽히지 않는다",
            ),
            ViewFinding(
                criterion="translation_quality",
                section="clue",
                target="그랜드 라인로 향한다",
                reason="조사 결합 오류",
            ),
        ]
    )

    assert notes == (("그랜드 라인로 향한다", "「그랜드 라인로 향한다」: 조사 결합 오류"),)


def test_a_finding_no_tool_can_fix_is_recorded_separately_from_a_stall() -> None:
    """「도구 없음」과 「고쳤는데 안 줄었다」는 다른 사건이다 — 뭉치면 원인을 못 가린다.

    차회 예고 파생 문장이 그 자리다: **내용을 빼야** 하는 지적인데 뷰 수리 도구는 재번역과 압축
    되돌림뿐이라 원리적으로 못 고친다. 사람이 봐야 하는 신호이고, 정체로 적으면 그게 묻힌다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    judge = FixtureViewJudge(
        [
            _fail(
                ViewFinding(
                    criterion="summary_faithfulness",
                    section="clue",
                    target="조로를 영입하러 간다",
                    reason="차회 예고 파생 사실 — 본편 소스에 부재",
                )
            )
        ]
        * 4
    )

    _assemble(repo, key=key, sink=sink, judge=judge, repair_binder=ViewRepairBinderImpl())

    unrouted = sink.reason_of(key, REASON_HARNESS).detail["unrouted"]
    assert unrouted  # 도구가 못 받았다는 사실이 남는다
    assert any("summary_faithfulness" in item for item in unrouted)


def test_a_rejected_repair_says_why_it_was_turned_back() -> None:
    """수리 채택률이 낮은 이유가 「약해서」인지 「되돌려져서」인지 기록에 없으면 엉뚱한 데를 고친다.

    도구가 실제로 고쳤는데 그 산출이 게이트·계약·상한에 걸려 반려된 경우, 처방은 수리 쪽이 아니라
    걸린 그 게이트 쪽에 있다. 반려 사유는 쌓기만 하고 읽는 곳이 없었다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    judge = FixtureViewJudge(
        [_fail(ViewFinding(criterion="empty_value", section="clue", target="빈 카드"))] * 4
    )

    _assemble(repo, key=key, sink=sink, judge=judge, repair_binder=ViewRepairBinderImpl())

    detail = sink.reason_of(key, REASON_HARNESS).detail
    assert "rejected" in detail  # 반려 축이 기록에 있다(빈 목록이어도 자리가 있어야 읽는다)


def test_every_recordable_isolation_marker_has_a_documented_reason_code() -> None:
    """격리 사유는 마커를 그대로 코드로 흘린다 — 실제로 세워지는 마커 전부가 문서 어휘에 있어야 한다.

    번역 원천 부재(source_unavailable)가 정확히 이 공백이었다: 기록은 흐르는데 어휘 상수에
    없어 어드민 라벨 매핑이 놓친다. materialize_fail·quarantine은 마커 enum에만 남은 죽은
    어휘다(세우는 경로 0) — 새 마커를 만들면 사유 상수에 병기하는 것이 계약이고 이 테스트가
    그 병기를 강제한다.
    """
    documented = {
        ISOLATION_SCHEMA_REJECT,
        ISOLATION_OVERLAY_SCHEMA_REJECT,
        ISOLATION_OVERSIZE,
        ISOLATION_TRANSLATION_FAIL,
        ISOLATION_SOURCE_UNAVAILABLE,
    }
    # 마커 목록을 손으로 나열하면 새 마커가 추가돼도 이 테스트가 초록이라 강제력이 없다 —
    # enum 전량에서 죽은 어휘(세우는 경로 0 — 명시 예외)만 빼고 유도해, 새 멤버가 자동 편입되게
    # 한다. 새 마커를 만들면 이 예외 집합이나 문서 상수 중 한쪽을 반드시 건드리게 된다.
    dead_vocab = {IsolationMarker.MATERIALIZE_FAIL, IsolationMarker.QUARANTINE}
    recordable = set(IsolationMarker) - dead_vocab
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    for marker in sorted(recordable, key=lambda m: m.value):
        reason = isolation_reason(key, marker=marker.value)
        assert reason is not None
        assert reason.code in documented
    overlay = isolation_reason(
        key, marker=IsolationMarker.SCHEMA_REJECT.value, overlay_failed=True
    )
    assert overlay is not None
    assert overlay.code == ISOLATION_OVERLAY_SCHEMA_REJECT


def test_a_hallucination_verdict_on_a_folded_delta_stands_as_an_advisory_reason() -> None:
    """환각 자문의 유일한 표면 — 채점 행에만 쌓이던 판정이 뷰 사유로 접혀 어느 delta인지 남는다.

    자문은 비차단이다: 검역과 달리 게시를 막지 않고(격리 마커·검역 신호 무관), 사유 행이
    이 관측의 전부다.
    """
    repo = InMemoryMaterializeRepo(
        deltas=[
            _clue_delta("d1", n=3, hallucination=True, hallucination_claims=("무근거 서술",)),
            _clue_delta("d2", n=3),
        ]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    outcome = _assemble(repo, key=key, sink=sink)

    reason = sink.reason_of(key, REASON_ADVISORY)
    assert reason is not None
    assert reason.code == ADVISORY_HALLUCINATION
    assert reason.detail == {
        "hallucination_delta_ids": ["d1"],
        "hallucination_count": 1,
        # 검산 통과 인용까지 — 식별자만으로는 검수자가 무엇이 무근거라는 것인지 볼 수 없었다.
        "deltas": [{"delta_id": "d1", "claims": ["무근거 서술"]}],
    }
    assert outcome.record.isolation_marker is None  # 자문은 게시를 막지 않는다.
    assert outcome.record.signal_forward_bleed is False


def test_hallucination_survives_strengthen_merge_of_the_same_fold_key() -> None:
    """누적 병합이 조상 delta의 환각을 가리지 않는다 — payload와 자문이 같은 시야를 본다.

    「도입 문장이 환각인데 뒤에 강화가 한 번 붙은」 형태에서 병합 레코드가 최신 플래그만 들면
    조상의 환각 서술이 카드 본문에 실린 채 자문에서 사라진다(거짓 음성 — 반증 재현).
    """
    repo = InMemoryMaterializeRepo(
        deltas=[
            _clue_delta(
                "d_early", n=1, fold_key="k",
                hallucination=True, hallucination_claims=("도입 문장이 무근거",),
            ),
            _clue_delta("d_late", n=3, fold_key="k"),
        ]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    _assemble(repo, key=key, sink=sink)

    reason = sink.reason_of(key, REASON_ADVISORY)
    assert reason is not None
    # 병합 생존 레코드(최신 delta)가 자문에 실린다 — 어드민이 파고들 체인의 좌표.
    assert reason.detail["hallucination_delta_ids"] == ["d_late"]
    # 인용도 플래그와 같은 시야로 병합을 살아남는다 — 플래그만 오르고 인용이 빈 배열이면
    # 「식별자만 남는」 공백이 그대로 재현된다.
    assert reason.detail["deltas"] == [{"delta_id": "d_late", "claims": ["도입 문장이 무근거"]}]


def test_reason_kind_vocabulary_matches_the_db_check() -> None:
    """코드 어휘(REASON_KINDS)와 DB CHECK가 같은 집합이다 — 코드만 늘리면 운영 insert가 죽는다.

    CHECK의 현행 정의는 그 제약을 마지막으로 재정의한 마이그레이션이다(파일명 고정 금지 —
    재정의가 오면 자동으로 따라가야 한다).
    """
    import pathlib
    import re as _re

    from pipeline.materialize.review_reason import REASON_KINDS

    migrations = pathlib.Path(__file__).resolve().parents[1] / "migrations"
    needle = "view_review_reason_reason_kind_check"
    files = sorted(p for p in migrations.glob("*.sql") if needle in p.read_text(encoding="utf-8"))
    assert files
    text = _re.sub(r"\s+", " ", files[-1].read_text(encoding="utf-8"))
    match = _re.search(r"reason_kind IN \(([^)]*)\)", text)
    assert match is not None
    db_vocab = {v.strip().strip("'") for v in match.group(1).split(",")}
    assert db_vocab == set(REASON_KINDS)


# ── 수리 불가 키 적립 규율(_adjudicate_unroutable — 면제는 좁게) ──────
def test_a_routed_sibling_in_the_same_section_blocks_the_unroutable_key() -> None:
    """같은 논리 키(criterion×섹션)로 접힌 지적 중 하나라도 라우팅됐으면 키를 면제하지 않는다.

    라우팅 판정은 지적(대상 문자열) 단위인데 키는 루프의 논리 키라, 마스킹 유래 1건으로 섹션
    키를 면제하면 같은 섹션의 라우팅 가능한 형제 지적(다른 오역)까지 시도 없이 봉쇄된다(반증
    재현 — K_view가 사실상 1로 줄던 자리).
    """
    findings = [
        ViewFinding(criterion="translation_quality", section="events", target="⟦MASK⟧가 도착했다"),
        ViewFinding(criterion="translation_quality", section="events", target="현금 사냥꾼"),
    ]
    unrouted = [("translation_quality", "events", "masked")]  # 마스킹분만 라우팅 실패
    assert _adjudicate_unroutable(findings, unrouted) == set()  # 형제가 라우팅됨 — 면제 보류


def test_a_key_whose_findings_are_all_principled_is_adjudicated_unroutable() -> None:
    """키로 접힌 지적 전부가 원리적 불가(마크 있음)일 때만 수리 불가 키가 선다."""
    findings = [
        ViewFinding(criterion="translation_quality", section="events", target="⟦MASK⟧ 문장"),
        ViewFinding(criterion="language_purity", section="summary", target="[갱신된 요약]"),
    ]
    unrouted = [
        ("translation_quality", "events", "masked"),
        ("language_purity", "summary", "no_tool"),
    ]
    assert _adjudicate_unroutable(findings, unrouted) == {
        ("translation_quality", "events"),
        ("language_purity", "summary"),
    }


def test_a_transient_routing_failure_is_not_adjudicated_unroutable() -> None:
    """마크 없는 실패(지울 자리·되돌릴 재료를 이번 라운드에 못 찾음)는 일시 실패다 — 영구 면제하면
    내용이 바뀌어 다시 라우팅 가능해진 키가 unrepairable로 오분류된다(반증 재현)."""
    findings = [ViewFinding(criterion="placeholder", section="clue", target="빈 카드")]
    unrouted = [("placeholder", "clue", "")]  # 자리 못 찾음 — 원리적 불가 아님
    assert _adjudicate_unroutable(findings, unrouted) == set()


def test_the_unroutable_adjudication_is_replaced_each_round_not_accumulated() -> None:
    """키는 라운드마다 교체다 — 직전 라운드의 판정을 이월하면 그 키의 지적이 라우팅 가능한 형태로
    돌아와도(마스킹 토큰이 사라진 새 오역 등) 영구 면제로 남아 unrepairable로 오분류된다.

    마스킹 유래 지적만 남은 판은 도구가 손댈 곳이 없어 판이 그대로다 — 하네스는 같은 판을 다시
    채점하지 않고 그 자리에서 수리 불가로 닫는다. 교체 규율 자체는 도구를 다시 불러 확인한다:
    같은 키의 **마스킹 아닌** 오역을 받으면 직전 라운드의 수리 불가 판정이 남아 있지 않아야 한다.
    """
    from pipeline.materialize import view_repair

    items = [{"title": "정상 단서", "description": "설명"}, {"title": "TODO", "description": "TBD"}]
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CLUE_BOARD, n=3, payload={"clue": items})]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    masked = ViewFinding(
        criterion="translation_quality", section="clue", target="[???] 문장이 어색하다"
    )
    plain = ViewFinding(
        criterion="translation_quality", section="clue", target="설명", reason="어색하다"
    )
    tools = []

    class _Recording(view_repair.ViewRepairBinderImpl):
        def bind(self, *args, **kwargs):
            tool = super().bind(*args, **kwargs)
            tools.append(tool)
            return tool

    binder = _Recording()
    outcome = _assemble(
        repo, key=key, sink=sink, judge=FixtureViewJudge([_fail(masked)]), repair_binder=binder
    )
    assert outcome.record.harness_stop_reason == "unrepairable"
    (tool,) = tools
    assert masked.logical_key in tool.unroutable_keys
    view = outcome.record.payload["view"]
    tool(view, _fail(plain))
    assert masked.logical_key not in tool.unroutable_keys  # 누적이면 남아 unrepairable로 오분류


# ── 언어 위생 점등의 라우팅 관통(EN 뷰 한글 혼입 → no_tool → unrepairable) ─
def test_a_language_purity_finding_routes_out_of_the_loop_to_review() -> None:
    """언어 위생 지적은 도구가 없다(no_tool) — 루프를 태우지 않고 unrepairable로 검수에 남는다.

    점등의 약속(「그 지적은 수리 도구가 없어 unrepairable 라우팅으로 검수에 남는다」)을 실 도구·
    루프·사유 기록 관통으로 잠근다 — _repair_core의 미배선 갈래를 지우면 이 테스트가 잡는다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue_delta("d1", n=3)])
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    hangul = ViewFinding(
        criterion="language_purity", section="clue", target="[갱신된 요약] 편집 라벨"
    )
    judge = FixtureViewJudge([_fail(hangul), _fail(hangul)])
    outcome = _assemble(
        repo, key=key, sink=sink, judge=judge, repair_binder=ViewRepairBinderImpl()
    )
    assert outcome.record.harness_stop_reason == "unrepairable"
    assert outcome.record.signal_harness is True
    reason = sink.reason_of(key, REASON_HARNESS)
    assert reason.code == HARNESS_UNREPAIRABLE
    assert any(entry.startswith("language_purity:clue:no_tool") for entry in reason.detail["unrouted"])


def _notation_tool(display_ko: str, *, language: str = "ko"):
    from types import SimpleNamespace

    from pipeline.materialize.view_repair import ViewRepairTool

    from tests.support.materialize import glossary

    rows = [glossary("42:character:yaga", "Masamichi Yaga", display_ko=display_ko)]
    return ViewRepairTool(
        key=ViewKey(42, 5, language, BLOCK_CLUE_BOARD),
        baseline=SimpleNamespace(view={}),
        lane=SimpleNamespace(glossary=rows),
    )


def test_the_repair_gate_turns_back_a_view_that_swapped_a_registered_notation() -> None:
    """반려 다섯 축이 전부 구조를 봐서, 수리가 옳은 표기를 틀린 표기로 되돌려도 통과했다.

    실측(live8): 심판이 「학장」을 오역이라 잘못 짚자 수리가 세 뷰에서 「교장」으로 바꿨고, 덩치도
    스키마도 마스킹도 본문 길이도 멀쩡해 다섯 축을 그대로 지나 게시됐다. 같은 원문을 쓰는 형제
    뷰는 수리를 안 돌아 「학장」으로 남아 한 런 안에서 두 벌이 됐다.

    반려는 **치환**에만 건다. 「사라짐」으로 걸면 뷰에 한 번만 나오는 확정 표기(live9 ko 뷰 30장
    중 27장)가 든 문장을 지우거나 줄이는 정당한 수리까지 반려된다 — 위 사고는 치환이었지 삭제가
    아니다.
    """
    from types import SimpleNamespace

    tool = _notation_tool("야가 마사미치 학장")
    start = SimpleNamespace(
        view={"a": "야가 마사미치 학장이 면접을 본다.", "b": "고죠가 안내를 맡는다."}
    )

    # 같은 문장 자리에 다른 표기 — 반려.
    turned = SimpleNamespace(
        view={"a": "야가 마사미치 교장이 면접을 본다.", "b": "고죠가 안내를 맡는다."}
    )
    assert tool._replaced_canon(turned, start) == "야가 마사미치 학장→야가 마사미치 교장"

    # 표기가 남아 있으면 볼 것도 없다.
    kept = SimpleNamespace(view={"a": "야가 마사미치 학장이 시험을 낸다.", "b": "고죠가 안내를 맡는다."})
    assert tool._replaced_canon(kept, start) == ""

    # 같은 뷰 어딘가에 한 번이라도 남아 있으면 통과 — 축약은 위반이 아니다.
    shortened = SimpleNamespace(view={"a": "야가 마사미치 학장", "b": "야가가 시험을 낸다."})
    assert tool._replaced_canon(shortened, start) == ""

    # 유일한 자리를 **지운** 수리는 통과 — 사라진 것과 바뀐 것은 다르다.
    dropped = SimpleNamespace(view={"b": "고죠가 안내를 맡는다."})
    assert tool._replaced_canon(dropped, start) == ""

    # 성만 남긴 축약도 통과 — 맞은편에 남은 것은 조사뿐이다.
    abbreviated = SimpleNamespace(view={"a": "야가가 면접을 본다.", "b": "고죠가 안내를 맡는다."})
    assert tool._replaced_canon(abbreviated, start) == ""

    # 통째로 다시 쓴 문장은 짝이 없다 — 표기 하나를 바꾼 것이 아니다.
    rewritten = SimpleNamespace(view={"a": "면접은 교내에서 진행된다.", "b": "고죠가 안내를 맡는다."})
    assert tool._replaced_canon(rewritten, start) == ""

    # 원어 레인은 한국어 표기 주입 맵이 비어 이 축이 아예 발화하지 않는다.
    assert _notation_tool("", language="en")._replaced_canon(turned, start) == ""


def test_a_repair_that_deletes_the_notation_sentence_and_edits_a_sibling_is_not_a_swap() -> None:
    """표기 문장을 지우면서 형제 문장을 손댄 수리는 치환이 아니다 — 짝은 상호-최선일 때만이다.

    상투 구조를 공유한 형제 수정본이 어중간한 닮음(0.5+)으로 짝에 잡히면, 일어나지도 않은 치환이
    반려 사유가 되어 이 커밋이 없애려던 과잉 반려가 좁은 띠로 되살아난다(반증 재현 후 수정)."""
    from types import SimpleNamespace

    tool = _notation_tool("야가 마사미치")
    start = SimpleNamespace(view={
        "a": (
            "주술고전의 학장 야가 마사미치는 신입생을 면접한다. "
            "주술고전의 교사 고죠 사토루는 신입생을 인솔한다."
        )
    })
    result = SimpleNamespace(view={"a": "주술고전의 교사 고죠 사토루는 신입생을 인솔하고 면접한다."})

    assert tool._replaced_canon(result, start) == ""


def test_a_replacement_whose_stem_ends_in_a_particle_shaped_letter_is_still_caught() -> None:
    """교체 표기가 조사 모양 글자로 끝나도 잡는다(「레이」) — 축약 판정은 어간, 크기 판정은 원형."""
    from types import SimpleNamespace

    tool = _notation_tool("고죠 사토루")
    start = SimpleNamespace(view={"a": "고죠 사토루가 신입생을 인솔한다."})
    result = SimpleNamespace(view={"a": "레이가 신입생을 인솔한다."})

    assert tool._replaced_canon(result, start) == "고죠 사토루→레이"


def test_a_replacement_sharing_a_tail_letter_with_the_notation_is_caught() -> None:
    """표기 꼬리 글자를 공유하는 교체(「학장」→「장로」)도 잡는다 — 경계에 맞닿은 정렬 조각 포함."""
    from types import SimpleNamespace

    tool = _notation_tool("학장")
    start = SimpleNamespace(view={"a": "학장이 면접을 본다."})
    result = SimpleNamespace(view={"a": "장로가 면접을 본다."})

    assert tool._replaced_canon(result, start) == "학장→장로"


def test_a_swapped_title_is_named_in_the_rejection_even_when_the_particle_changes() -> None:
    """등재가 직함 하나(「학장」)여도 잡는다 — 「학장은」→「교장이」처럼 조사가 함께 바뀌어도 맞은편은 직함.

    글자 정렬은 「장」을 같음으로 맞추므로 교체 조각만 읽으면 「교」 한 자라 놓친다 — 표기 자리에
    걸친 구간 전체를 맞은편으로 읽어야 「교장」이 나온다.
    """
    from types import SimpleNamespace

    tool = _notation_tool("학장")
    start = SimpleNamespace(view={"a": "야가 마사미치 학장은 면접을 본다."})

    turned = SimpleNamespace(view={"a": "야가 마사미치 교장이 면접을 본다."})
    assert tool._replaced_canon(turned, start) == "학장→교장"

    # 직함을 떨군 수리는 교체가 아니다.
    untitled = SimpleNamespace(view={"a": "야가 마사미치가 면접을 본다."})
    assert tool._replaced_canon(untitled, start) == ""


def test_replaced_canon_name_row_the_source_uses_only_as_common_noun_is_not_protected() -> None:
    """원문이 power를 보통 낱말로만 쓴 뷰에서는 「파워→힘」 수리를 반려하지 않는다 — 종전엔 「파워」가 그
    문장에만 있는 뷰(파워 첫 등장 전 1화)에서 올바른 수리가 「확정 표기 바꿈」으로 반려됐다. 원문이 인물을
    대문자로 부르면 표기 보호는 그대로다."""
    from types import SimpleNamespace

    from pipeline.materialize.view_repair import ViewRepairTool

    from tests.support.materialize import glossary

    rows = [glossary("4:character:power", "Power", display_ko="파워")]
    tool = ViewRepairTool(
        key=ViewKey(4, 1, "ko", BLOCK_CLUE_BOARD),
        baseline=SimpleNamespace(view={}),
        lane=SimpleNamespace(glossary=rows),
    )
    lowered = {"a": "Humans who crave power gather."}
    start = SimpleNamespace(view={"a": "파워를 갈망하는 인간들이 모인다."}, source=lowered, core=lowered)
    fixed = SimpleNamespace(view={"a": "힘을 갈망하는 인간들이 모인다."}, source=lowered, core=lowered)

    assert tool._replaced_canon(fixed, start) == ""

    named = {"a": "Power craves blood."}
    start_named = SimpleNamespace(view={"a": "파워가 피를 갈망한다."}, source=named, core=named)
    swapped = SimpleNamespace(view={"a": "힘이 피를 갈망한다."}, source=named, core=named)

    assert tool._replaced_canon(swapped, start_named).startswith("파워→")


def test_replaced_canon_surname_the_source_calls_only_in_a_hyphen_slug_stays_protected() -> None:
    """원문이 성을 엔티티 키 슬러그(「megumi-fushiguro」)로만 불러도 성 행의 표기 보호는 그대로다 — 하이픈 뒤
    슬러그 낱말을 소문자 보통 낱말로 읽으면 「후시구로」를 바꾸는 수리가 반려되지 않았다."""
    from types import SimpleNamespace

    from pipeline.materialize.view_repair import ViewRepairTool

    from tests.support.materialize import glossary

    rows = [glossary("8:character:fushiguro", "Fushiguro", display_ko="후시구로")]
    tool = ViewRepairTool(
        key=ViewKey(8, 1, "ko", BLOCK_CLUE_BOARD),
        baseline=SimpleNamespace(view={}),
        lane=SimpleNamespace(glossary=rows),
    )
    source = {"a": "Megumi fights the curse.", "entity": "8:character:megumi-fushiguro"}
    start = SimpleNamespace(view={"a": "후시구로가 주령과 싸운다."}, source=source, core=source)
    swapped = SimpleNamespace(view={"a": "후시구루가 주령과 싸운다."}, source=source, core=source)

    assert tool._replaced_canon(swapped, start).startswith("후시구로→")


def _stall_case(second: ViewFinding):
    """라운드 0이 자리표시자를 지적해 수리가 그 항목을 지우고, 라운드 1이 같은 자리를 다시 집는 판.

    논리 키(판정기준 × 섹션)가 같고 건수도 1 → 1이라 건수 축으로는 진행이 안 선다 — 정체로 끝난다.
    """
    items = [{"title": "정상 단서", "description": "설명"}, {"title": "TODO", "description": "TBD"}]
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CLUE_BOARD, n=3, payload={"clue": items})]
    )
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    judge = FixtureViewJudge(
        [
            _fail(ViewFinding(criterion="placeholder", section="clue", target="TODO")),
            _fail(second),
        ]
    )
    return _assemble(repo, key=key, judge=judge, repair_binder=ViewRepairBinderImpl())


def test_a_stalled_round_is_adopted_when_it_actually_resolved_the_first_finding() -> None:
    """정체로 끝나도 라운드 0 지적이 해소됐으면 그 판이 게시본이다.

    실측(live8): 정체 4건 중 3건이 원 지적을 실제로 고쳤는데, 심판이 같은 섹션의 다른 문장을 새로
    집어 건수가 1 → 1로 남았다. 건수 축만 보던 채택 조건이 거짓이 되어 고쳐진 판이 통째로
    폐기됐다 — 심판 자신의 기준으로 더 나은 판을 버리고 더 나쁜 판을 내보낸 셈이다.
    """
    # 새 지적의 대상이 **원본에 이미 있던 문장** — 심판의 주의가 옮겨 간 것이라 채택해도 안전하다.
    outcome = _stall_case(
        ViewFinding(criterion="placeholder", section="clue", target="정상 단서")
    )
    assert outcome.harness.stop_reason == "no_progress"
    assert outcome.record.harness_repair_rounds == 1  # 수리본이 게시본이 됐다
    assert "TODO" not in str(outcome.record.payload)  # 지적받은 자리가 실제로 사라졌다
    assert outcome.record.signal_harness is True  # 새 지적이 남아 검수로는 간다


def test_a_stalled_round_is_discarded_when_the_repair_planted_the_new_finding() -> None:
    """새 지적의 대상이 원본에 없던 문장이면 수리가 만든 회귀다 — 채택하지 않는다.

    실측(live8) 시즌요약 3화가 그 자리였다: 지적받은 「노바라의 실력」은 고치면서 같은 문장의 행위
    주체를 「이타도리가 구출」에서 「둘이 함께 구출」로 바꿔 놓았다. 해소만 보고 채택하면 그 회귀가
    게시본에 실린다.
    """
    outcome = _stall_case(
        ViewFinding(criterion="placeholder", section="clue", target="수리가 새로 만든 문장")
    )
    assert outcome.harness.stop_reason == "no_progress"
    assert outcome.record.harness_repair_rounds == 0  # 원본 유지
    assert outcome.record.signal_harness is True


def test_repair_regressions_split_a_planted_finding_from_a_shifted_gaze() -> None:
    """판정은 문자열 존재 여부다 — 모델도 임계 학습도 타지 않는다."""
    from pipeline.materialize.finding_ledger import repair_regressions

    original = {"a": "이타도리가 소년을 구한다.", "b": "노바라의 실력을 확인한다."}
    shifted = ViewFinding(criterion="translation_quality", target="노바라의 실력")
    planted = ViewFinding(criterion="translation_quality", target="둘은 힘을 합쳐 소년을 구하고")

    assert repair_regressions([shifted], original) == ()
    assert repair_regressions([planted], original) == (planted,)
    # 대상이 비면 판정할 재료가 없다 — 회귀로 몰아 채택을 막지 않는다.
    assert repair_regressions([ViewFinding(criterion="translation_quality", target="")], original) == ()


# ── 미해소 판정 배선(채택은 종전 근접도·신호는 라운드 0 판의 꼴 대조) ─────────
def _replaced(node, old: str, new: str):
    if isinstance(node, str):
        return node.replace(old, new)
    if isinstance(node, dict):
        return {k: _replaced(v, old, new) for k, v in node.items()}
    if isinstance(node, list):
        return [_replaced(v, old, new) for v in node]
    return node


def _rewriting_binder(old: str, new: str) -> ViewRepairBinderImpl:
    """지적이 무엇이든 core의 `old`를 `new`로 바꿔 레인을 다시 태우는 수리 — 실 도구는 이런 한 음절
    수정을 결정적으로 만들지 못해(번역기·재작성기 몫) 그 모양만 떼어 낸다."""

    class _Tool(ViewRepairTool):
        def __call__(self, view, judgment):
            start = self.accepted_lane or self.baseline
            core = _replaced(copy.deepcopy(start.source or start.core), old, new)
            result = run_lane(core, self.lane, inherited_protected=start.protected)
            self.accepted_lane = result
            return dict(result.view)

    class _Binder(ViewRepairBinderImpl):
        def bind(self, key, baseline, lane, *, companion=None, compaction=None):
            return _Tool(key=key, baseline=baseline, lane=lane, companion=dict(companion or {}))

    return _Binder()


def _rewrite_case(title: str, fixed: str, second: ViewJudgment):
    repo = InMemoryMaterializeRepo(
        deltas=[
            delta(
                "d1",
                block=BLOCK_CLUE_BOARD,
                n=3,
                payload={"clue": [{"title": title, "description": "plain description text"}]},
            )
        ]
    )
    key = ViewKey(42, 5, "en", BLOCK_CLUE_BOARD)
    sink = InMemoryViewReviewReasonSink()
    judge = FixtureViewJudge(
        [_fail(ViewFinding(criterion="assembly_consistency", section="clue", target=title)), second]
    )
    outcome = _assemble(
        repo, key=key, sink=sink, judge=judge, repair_binder=_rewriting_binder(title, fixed)
    )
    return outcome, sink.reason_of(key, REASON_HARNESS)


def test_a_stalled_one_letter_fix_is_not_adopted_under_the_old_adoption_threshold() -> None:
    """채택 축은 종전 근접도 그대로다 — 한 음절만 바꾼 판은 정체로 끝나면 채택하지 않는다.

    신호 판정이 한 음절 수정을 「고쳐짐」으로 읽게 바뀌었어도 이 축에 같은 기준을 걸면 정체 판의
    채택이 넓어져 게시본이 바뀐다. 노드가 해소 축에 근접도 기준을 넘기는 배선을 여기서 고정한다.
    """
    title = "Gojo's clan fall and its political fallout"
    outcome, _ = _rewrite_case(
        title,
        "Goja's clan fall and its political fallout",
        _fail(
            ViewFinding(criterion="assembly_consistency", section="clue", target="plain description text")
        ),
    )
    assert outcome.harness.stop_reason == "no_progress"
    assert outcome.record.harness_repair_rounds == 0  # 원본 유지
    assert title in str(outcome.record.payload)
    assert outcome.record.signal_harness is True


@pytest.mark.parametrize(
    ("title", "fixed"),
    [
        ("Gojo's clan fall and its political fallout", "Goja's clan fall and its political fallout"),
        ("A cyber psycho opens fire downtown", "A cyberpsycho opens fire downtown"),
    ],
    ids=["one_letter_fix", "spacing_fix"],
)
def test_a_passed_fix_of_the_flagged_spot_leaves_nothing_unresolved(title: str, fixed: str) -> None:
    """수리가 지적받은 자리를 고쳐 합격했으면 검수 신호는 꺼진다.

    근접도로 대조하면 한 음절 수정이, 공백을 무시하고 대조하면 띄어쓰기 수정이 「안 고쳐짐」으로
    세어져 가짜 신호가 켜졌다(주술 「고조」→「고죠」 16장·엣지러너 「사이버 사이코」→「사이버사이코」).
    노드가 신호 판정에 라운드 0 판을 넘기는 배선을 여기서 고정한다.
    """
    outcome, reason = _rewrite_case(title, fixed, _pass())
    assert outcome.harness.stop_reason == "pass"
    assert outcome.record.harness_repair_rounds == 1
    assert fixed in str(outcome.record.payload)
    assert reason.detail["findings"] == []
    assert outcome.record.signal_harness is False
