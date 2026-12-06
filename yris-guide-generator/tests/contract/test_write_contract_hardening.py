"""쓰기 계약 강화 — 오케스트레이터 확정 결함 2·3·4의 파이썬(인메모리) 회귀·음성 테스트.

SQL 표면과 **의미 동등**을 원칙으로 한다(인메모리 더블 = 프로덕션 SQL). SQL 측 정적 단정·적합성은
test_migration_security.py(텍스트)·test_pg_conformance.py(-m pg).
  - 결함 2: enqueue_review_command 형태 검증(target_key 필수 키·correction 필수/금지·enum) 음성.
  - 결함 3: promote_views 중복 4튜플 = 전량 실패(빈 배열)·부분 승인 0.
  - 결함 4: confirm_quarantine_hold(상태 전이 없음·검역 뷰만·확인자 기록).
"""

from __future__ import annotations

from datetime import UTC, datetime

import pytest
from contracts.enums import ContractEnumError

from tests.support.publish_fixtures import make_contract_store, view_row

_AT = datetime(2026, 7, 22, 22, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_KEY4 = {"anime_id": 42, "boundary_n": 2, "lang": "ko", "block_type": "episode-summary"}


# ── 결함 2: enqueue 형태 검증 음성 테스트 ──────────────────────────────
_CID = "00000000-0000-0000-0000-000000000001"
_MAP3 = {"anime_id": 42, "source": "subs", "entry": "e"}  # file 결손용
_MAP4 = {**_MAP3, "file": "f"}


@pytest.mark.parametrize(
    ("command_type", "target_key", "correction"),
    [
        ("block_regen", {"anime_id": 42, "boundary_n": 2, "lang": "ko"}, None),  # block_type 결손
        ("block_regen", {**_KEY4, "lang": "fr"}, None),  # lang enum 위반
        ("block_regen", {**_KEY4, "block_type": "nope"}, None),  # block_type enum 위반
        ("block_regen", _KEY4, {"x": 1}),  # correction 금지
        ("soft_hide", _KEY4, {"x": 1}),  # correction 금지
        ("retranslate", _KEY4, {"x": 1}),  # correction 금지
        ("glossary_correct", {"entity_id": "e"}, {"display_ko": "x"}),  # lang 결손
        ("glossary_correct", {"entity_id": "e", "lang": "ko"}, None),  # display_ko 필수
        ("glossary_correct", {"entity_id": "e", "lang": "ko"}, {"foo": 1}),  # display_ko 결손
        ("delta_correct", _KEY4, None),  # correction 필수
        ("mapping_correct", _MAP3, {"ordinal": 5}),  # file 결손
        ("mapping_correct", _MAP4, None),  # ordinal 필수
        ("enrich_reject", {}, None),  # candidate_id 결손
        ("enrich_promote", {"candidate_id": _CID}, {"x": 1}),  # correction 금지
    ],
    ids=[
        "block_regen_missing_block_type", "block_regen_bad_lang", "block_regen_bad_block_type",
        "block_regen_forbidden_correction", "soft_hide_forbidden_correction",
        "retranslate_forbidden_correction", "glossary_missing_lang", "glossary_missing_display_ko",
        "glossary_wrong_correction_key", "delta_correct_missing_correction",
        "mapping_missing_file", "mapping_missing_ordinal", "enrich_reject_missing_candidate",
        "enrich_promote_forbidden_correction",
    ],
)
def test_enqueue_review_command_rejects_malformed_shape(
    command_type: str, target_key: dict, correction: dict | None
) -> None:
    store, job_store = make_contract_store()
    with pytest.raises(ContractEnumError):
        store.enqueue_review_command(
            command_type, target_key=target_key, correction=correction, actor_name=_ACTOR, at=_AT
        )
    # 거부 = INSERT 0(공유 명령 스토어에 적재 안 됨).
    assert job_store.unfulfilled_commands(42) == []


def test_enqueue_review_command_accepts_valid_shapes() -> None:
    # 양성 대조 — 올바른 형태는 통과(음성 테스트가 과잉 거부 아님을 보장).
    store, job_store = make_contract_store()
    store.enqueue_review_command("block_regen", target_key=_KEY4, actor_name=_ACTOR, at=_AT)
    store.enqueue_review_command(
        "delta_correct", target_key=_KEY4, correction={"view_path": "", "corrected_fields": {"a": 1}},
        actor_name=_ACTOR, at=_AT,
    )
    assert len(job_store.unfulfilled_commands(42)) == 2


# ── 결함 3: 일괄 승인 중복 4튜플 = 전량 실패 ────────────────────────────
def test_batch_approval_rejects_duplicate_view_keys_as_total_failure() -> None:
    # 중복 4튜플 → 전량 실패(빈 배열), 부분 승인 0(요청 뷰 수 = 배열 길이 정합).
    store, _ = make_contract_store()
    row = view_row(boundary_n=2, status="validated")
    store.put_view(row)

    result = store.promote_views([row.key.as_dict(), row.key.as_dict()], "approved", _ACTOR, at=_AT)

    assert result.transitioned == ()
    assert store.get_view(row.key).status == "validated"  # 승인 안 됨(부분 승인 0).
    assert store.get_view(row.key).approved_at is None


# ── 결함 4: 검역 유지 확인(상태 전이 없음·검역 뷰만·확인자 기록) ─────────
def test_confirm_quarantine_hold_records_confirmer_without_state_transition() -> None:
    # 검역 정탐 라벨 수확 — 격리 유지 + 확인자·시각 기록, 상태 전이 없음(F10).
    store, _ = make_contract_store()
    row = view_row(boundary_n=2, status="draft", signal_forward_bleed=True)
    store.put_view(row)

    confirmed = store.confirm_quarantine_hold([row.key.as_dict()], _ACTOR, at=_AT)

    assert confirmed == (row.key,)
    updated = store.get_view(row.key)
    assert updated.quarantine_confirmed_by == _ACTOR
    assert updated.quarantine_confirmed_at == _AT
    assert updated.status == "draft"  # 상태 전이 없음(격리 유지).
    assert updated.signal_forward_bleed is True  # 검역 플래그 유지(해제 아님).


def test_confirm_quarantine_hold_rejects_non_quarantined_view() -> None:
    # 검역 뷰가 아니면(대상 아님) 0행 거부 — 확인자 기록 안 됨.
    store, _ = make_contract_store()
    row = view_row(boundary_n=3, status="validated", signal_forward_bleed=False)
    store.put_view(row)

    confirmed = store.confirm_quarantine_hold([row.key.as_dict()], _ACTOR, at=_AT)

    assert confirmed == ()
    assert store.get_view(row.key).quarantine_confirmed_by is None
