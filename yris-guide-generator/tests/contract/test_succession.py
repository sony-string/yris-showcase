"""승인 승계 / 강등 — 재물질화 뷰(케이스 9~11 · PRD a/b/c).

"승인 승계: 변경 원인이 전부 사람이 승인/해소한 항목 + 새 위험 신호 0일 때만 approved
유지, 조건 하나라도 깨지면 draft 강등. 전면 재물질화(프롬프트/모델 변경)는 승계 불가"의 단정.
목표: 사람 미검토분 게시 0.
"""

from __future__ import annotations

from datetime import UTC, datetime

import pytest
from contracts.enums import ContractEnumError
from contracts.succession import (
    ChangeCause,
    SuccessionInput,
    SuccessionOutcome,
    command_cause,
    judge_succession,
    reapproval_landing,
)

from tests.support.publish_fixtures import make_contract_store, view_row

_AT = datetime(2026, 7, 22, 16, 0, 0, tzinfo=UTC)


def test_succession_auto_readvances_approved_when_all_causes_human_and_no_new_signal() -> None:
    # 케이스 9 /(a): 변경 원인 전부 사람 해소분 + 새 신호 0 → approved 자동 승계·재게시.
    store, _ = make_contract_store()
    row = view_row(boundary_n=4, status="draft", input_hash="hash-v2")  # 재물질화 산출(draft)
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="approved",
        change_causes=(ChangeCause.from_kind("enriched-manual"), ChangeCause.from_kind("corrected")),
        new_signals=frozenset(),
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert decision.outcome is SuccessionOutcome.SUCCEED
    updated = store.get_view(row.key)
    assert updated.status == "approved"
    assert updated.is_succession is True
    # 재승인 없이 게시 승격 대상 — v_promotion_queue에 승계 재게시로 노출.
    promo = store.promotion_queue(row.key.anime_id)
    assert [r.is_succession for r in promo] == [True]


def test_succession_covers_a_published_view_regenerated_by_a_data_only_change() -> None:
    """게시 중인 뷰도 승계 대상이다 — 승인 이후 단계를 빼면 데이터-only 변경마다 전건 재승인이 붙는다.

    착지 상태는 approved다(재게시 대기): 게시본은 승격 워커가 새 payload를 올려야 갱신되고 그때까지
    직전 게시본이 계속 서빙된다.
    """
    store, _ = make_contract_store()
    row = view_row(boundary_n=5, status="draft", input_hash="hash-v2", published_at=_AT)
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="published",
        change_causes=(ChangeCause.from_kind("meta-correction"),),
        new_signals=frozenset(),
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert decision.outcome is SuccessionOutcome.SUCCEED
    updated = store.get_view(row.key)
    assert updated.status == "approved"
    assert updated.is_succession is True
    assert [r.is_succession for r in store.promotion_queue(row.key.anime_id)] == [True]


def test_succession_is_not_applicable_to_a_view_that_never_passed_human_approval() -> None:
    """hidden·validated 같은 상태를 승계로 되살리면 사람 판정을 건너뛴 게시가 된다."""
    store, _ = make_contract_store()
    row = view_row(boundary_n=8, status="draft", input_hash="hash-v2")
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="hidden",
        change_causes=(ChangeCause.from_kind("corrected"),),
        new_signals=frozenset(),
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert decision.outcome is SuccessionOutcome.NOT_APPLICABLE
    assert store.get_view(row.key).status == "draft"  # 판정만 — 행은 건드리지 않는다.
    assert store.promotion_queue(row.key.anime_id) == []


def test_succession_demotes_to_draft_when_a_new_risk_signal_appears() -> None:
    # 케이스 10 /(b): 재물질화 뷰에 새 위험 신호 1건 → draft 강등, 재검토 큐.
    store, _ = make_contract_store()
    row = view_row(boundary_n=4, status="draft", input_hash="hash-v2")
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="approved",
        change_causes=(ChangeCause.from_kind("corrected"),),
        new_signals=frozenset({"signal_harness"}),  # 새 신호 1건.
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert decision.outcome is SuccessionOutcome.DEMOTE
    assert store.get_view(row.key).status == "draft"
    assert store.promotion_queue(row.key.anime_id) == []  # 사람 미검토분 게시 0.


def test_succession_is_refused_for_full_reprocess_requiring_reapproval() -> None:
    # 케이스 11 /(c): 프롬프트/모델 교체발 전면 재물질화 → 승계 불가, 재승인 요구(릴리즈 이벤트).
    store, _ = make_contract_store()
    row = view_row(boundary_n=4, status="draft", input_hash="hash-v3")
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="approved",
        change_causes=(ChangeCause.from_kind("extracted"),),  # 사람 미검토 원인.
        new_signals=frozenset(),
        is_full_reprocess=True,
        gates_clean=True,
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert decision.outcome is SuccessionOutcome.NO_SUCCESSION
    updated = store.get_view(row.key)
    assert updated.status == "validated"  # 재승인 대기(사람 승인 모델로 복귀 — approved 아님).
    assert updated.is_succession is False
    assert store.promotion_queue(row.key.anime_id) == []  # 재승인 전 게시 0.


# ── 케이스 31 — 사람 명령 소화분(승계 명령 축) ────────────────────────
def test_digested_human_commands_count_as_human_resolved_causes() -> None:
    """케이스 31 — 변경 원인이 `review_command` 유래 100% + 새 신호 0 → 승계·재승인 큐 0.

    링크 확정 소화발 재물질화가 대표 사례다(FR-19). 명령은 쓰기 계약 ②로만 생기고 actor_name가
    필수라 전부 사람 판정분이며, 유형을 지우지 않아 승계 감사에 무엇이 근거였는지가 남는다.
    """
    store, _ = make_contract_store()
    row = view_row(boundary_n=6, status="draft", input_hash="hash-v2")
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="approved",
        change_causes=(command_cause("song_link_confirm"), command_cause("glossary_correct")),
        new_signals=frozenset(),
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert decision.outcome is SuccessionOutcome.SUCCEED
    assert store.get_view(row.key).is_succession is True
    assert [c.kind for c in inp.change_causes] == [
        "command:song_link_confirm",
        "command:glossary_correct",
    ]


def test_manual_meta_correction_is_a_human_resolved_cause_without_a_command_row() -> None:
    """계약 ④ 메타 교정은 즉시 UPDATE라 명령 행이 없다 — 교정 마커가 그 자리를 대신한다."""
    assert ChangeCause.from_kind("meta-correction").human_resolved is True


def test_command_cause_rejects_vocabulary_outside_the_contract() -> None:
    """어휘 밖 문자열을 사람 해소분으로 통과시키면 승계가 열린다(사람 미검토분 게시 0)."""
    with pytest.raises(ContractEnumError):
        command_cause("song_link_delete")
    assert ChangeCause.from_kind("command:song_link_delete").human_resolved is False


def test_a_single_machine_cause_blocks_succession_even_among_digested_commands() -> None:
    """명령 성분이 섞여도 자동 원인이 하나라도 있으면 승계 불가다(과차단 방향)."""
    store, _ = make_contract_store()
    row = view_row(boundary_n=7, status="draft", input_hash="hash-v2")
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="approved",
        change_causes=(command_cause("song_link_confirm"), ChangeCause.from_kind("extracted")),
        new_signals=frozenset(),
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert decision.outcome is SuccessionOutcome.NO_SUCCESSION
    assert store.get_view(row.key).is_succession is False


# ── A-2 — 번역 뷰의 원천 상태 갈래(기계 승계) ─────────────────────────
def test_a_translated_view_succeeds_from_an_approved_source_without_human_causes() -> None:
    """원어가 승인 계열이고 새 신호 0이면 기계 재번역도 승계한다 — 번역은 내용 판단 권한이 0이라
    원어에 대한 사람 판정이 그대로 유효하다(원어 내용이 실질 변경된 잡에서는 원어가 먼저 자기
    판정으로 떨어져 이 갈래가 닫힌다)."""
    store, _ = make_contract_store()
    row = view_row(boundary_n=4, status="draft", input_hash="hash-v2")
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="approved",
        change_causes=(ChangeCause.from_kind("extracted"),),  # 기계 원인 — 사람 해소분 아님.
        new_signals=frozenset(),
        source_status="approved",
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert decision.outcome is SuccessionOutcome.SUCCEED
    assert decision.from_source is True
    updated = store.get_view(row.key)
    assert updated.status == "approved"
    # 기계 승계 표식(raw) — 사람 해소분 승계와 감사에서 갈린다(사람이 이 번역 문장을 본 적 없다).
    assert updated.succession_from_source is True
    assert [r.is_succession for r in store.promotion_queue(row.key.anime_id)] == [True]


def test_a_published_source_also_opens_the_translated_succession_branch() -> None:
    store, _ = make_contract_store()
    row = view_row(boundary_n=5, status="draft", input_hash="hash-v2")
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="published",
        change_causes=(ChangeCause.from_kind("extracted"),),
        new_signals=frozenset(),
        source_status="published",
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert (decision.outcome, decision.from_source) == (SuccessionOutcome.SUCCEED, True)


def test_an_unapproved_source_leaves_the_translated_view_to_its_own_judgement() -> None:
    """원어가 승인 계열이 아니면 갈래는 닫힌다 — 기계 원인이 그대로 재승인 요구로 떨어진다."""
    store, _ = make_contract_store()
    row = view_row(boundary_n=6, status="draft", input_hash="hash-v2")
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="approved",
        change_causes=(ChangeCause.from_kind("extracted"),),
        new_signals=frozenset(),
        source_status="validated",  # 원어가 재승인 대기 — 그 번역을 기계 승계로 열면 안 된다.
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert decision.outcome is SuccessionOutcome.NO_SUCCESSION
    assert decision.from_source is False
    assert store.get_view(row.key).succession_from_source is False


def test_a_new_signal_demotes_a_translated_view_despite_an_approved_source() -> None:
    """번역 실패·마스킹 폴백 같은 이 언어 레인의 자기 신호는 원천 갈래보다 세다(과차단 방향).

    기계 원인과 함께면 착지 코드는 NO_SUCCESSION이지만 착지 상태는 같은 draft다 — 어느 코드든
    자동 승계로 새지 않는 것이 이 단정의 요점이다.
    """
    store, _ = make_contract_store()
    row = view_row(boundary_n=7, status="draft", input_hash="hash-v2")
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="approved",
        change_causes=(ChangeCause.from_kind("extracted"),),
        new_signals=frozenset({"signal_masking_fallback"}),
        source_status="approved",
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert decision.outcome is SuccessionOutcome.NO_SUCCESSION
    assert decision.from_source is False
    assert store.get_view(row.key).status == "draft"


def test_a_full_reprocess_is_refused_even_with_an_approved_source() -> None:
    """전면 재물질화는 이중 차단이다 — 원어가 먼저 떨어지지만 명시 가드도 갈래를 닫는다."""
    store, _ = make_contract_store()
    row = view_row(boundary_n=8, status="draft", input_hash="hash-v2")
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="approved",
        change_causes=(ChangeCause.from_kind("extracted"),),
        new_signals=frozenset(),
        is_full_reprocess=True,
        source_status="approved",
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert decision.outcome is SuccessionOutcome.NO_SUCCESSION
    assert decision.from_source is False


def test_a_human_resolved_succession_is_not_marked_as_source_derived() -> None:
    """사람 해소분 승계는 from_source가 아니다 — 두 갈래는 감사에서 갈려야 한다."""
    store, _ = make_contract_store()
    row = view_row(boundary_n=9, status="draft", input_hash="hash-v2")
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="approved",
        change_causes=(ChangeCause.from_kind("corrected"),),
        new_signals=frozenset(),
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert (decision.outcome, decision.from_source) == (SuccessionOutcome.SUCCEED, False)
    assert store.get_view(row.key).succession_from_source is False


def test_a_translation_failure_closes_the_source_branch_despite_a_clean_signal_set() -> None:
    """번역 실패 판(격리 마커·gate 미통과·payload 비움)은 위험 신호 6종 어디에도 안 실려
    new_signals가 공집합이 된다 — gates_clean 가드가 없으면 본문이 빈 실패 판이 원어 승인을
    상속해 approved로 올라간다(반증 확인 — 기계 원인 경로의 종전 보호 복원)."""
    store, _ = make_contract_store()
    row = view_row(boundary_n=10, status="draft", input_hash="hash-v2")
    store.put_view(row)
    inp = SuccessionInput(
        prior_status="approved",
        change_causes=(ChangeCause.from_kind("extracted"),),
        new_signals=frozenset(),  # 번역 실패는 신호 축에 없다 — 실측 그대로 공집합.
        source_status="approved",
        gates_clean=False,  # 격리 마커·gate② 미통과(translation_fail)의 산식 결과.
    )

    decision = store.apply_succession(row.key.as_dict(), inp, at=_AT)

    assert decision.outcome is SuccessionOutcome.NO_SUCCESSION
    assert decision.from_source is False
    updated = store.get_view(row.key)
    assert updated.status == "draft"  # 재검토 대상 — 승인 계열 아님.
    assert updated.succession_from_source is False
    assert store.promotion_queue(row.key.anime_id) == []  # 빈 본문 게시 0.


# ── 원인 미상·사람 수정본 대체 — 승인을 잇지 않는 두 자리 ────────────────
def test_judge_succession_with_no_cause_at_all_requires_reapproval() -> None:
    """원인이 하나도 없는 재물질화는 사람 해소분이 아니다 — 빈 목록이 「전부 사람」으로 읽히면
    초상·공개 회차처럼 장부에 남지 않는 입력 변화로 바뀐 산출이 승인을 잇는다."""
    decision = judge_succession(
        SuccessionInput(prior_status="published", change_causes=(), new_signals=frozenset())
    )

    assert decision.outcome is SuccessionOutcome.NO_SUCCESSION
    assert decision.result_status == "validated"


def test_judge_succession_machine_output_over_an_admin_edit_never_succeeds() -> None:
    """직전 대표 판이 사람 수정본이면 사람 원인뿐이어도 기계 산출은 승인을 잇지 않는다."""
    decision = judge_succession(
        SuccessionInput(
            prior_status="approved",
            change_causes=(command_cause("delta_correct"),),
            new_signals=frozenset(),
            prior_admin_edited=True,
        )
    )

    assert decision.outcome is SuccessionOutcome.NO_SUCCESSION
    assert decision.result_status == "validated"


def test_judge_succession_source_branch_is_closed_for_a_translation_over_an_admin_edit() -> None:
    """번역 대표 판이 사람 수정본이면 원어가 승인 계열이어도 기계 재번역은 승계하지 않는다."""
    decision = judge_succession(
        SuccessionInput(
            prior_status="published",
            change_causes=(ChangeCause.from_kind("extracted"),),
            new_signals=frozenset(),
            source_status="approved",
            prior_admin_edited=True,
        )
    )

    assert decision.outcome is SuccessionOutcome.NO_SUCCESSION
    assert decision.from_source is False


@pytest.mark.parametrize(
    ("gates_clean", "new_signals", "expected"),
    [
        (True, frozenset(), "validated"),
        (False, frozenset(), "draft"),
        (True, frozenset({"signal_harness"}), "draft"),
    ],
    ids=["clean", "gates_dirty", "new_signal"],
)
def test_reapproval_landing_never_returns_an_approved_status(gates_clean, new_signals, expected) -> None:
    assert reapproval_landing(gates_clean=gates_clean, new_signals=new_signals) == expected


def test_judge_succession_source_branch_is_closed_when_the_source_is_an_admin_edit() -> None:
    """원어 대표 판이 사람 수정본이면 기계 재번역은 원어 승인을 잇지 않는다 — 번역은 원어의 기계
    스냅샷을 옮긴 것이라 원어 승인이 내려진 사람 문장과 내용이 다를 수 있다."""
    decision = judge_succession(
        SuccessionInput(
            prior_status="approved",
            change_causes=(ChangeCause.from_kind("extracted"),),
            new_signals=frozenset(),
            source_status="approved",
            source_admin_edited=True,
        )
    )

    assert decision.outcome is SuccessionOutcome.NO_SUCCESSION
    assert decision.result_status == "validated"
    assert decision.from_source is False


def test_judge_succession_source_edit_closes_only_the_source_branch() -> None:
    """닫히는 것은 원천 상태 갈래뿐이다 — 원인이 전부 사람 해소분이면 그 판정은 종전대로 승계한다."""
    decision = judge_succession(
        SuccessionInput(
            prior_status="approved",
            change_causes=(ChangeCause.from_kind("meta-correction"),),
            new_signals=frozenset(),
            source_status="approved",
            source_admin_edited=True,
        )
    )

    assert (decision.outcome, decision.from_source) == (SuccessionOutcome.SUCCEED, False)
