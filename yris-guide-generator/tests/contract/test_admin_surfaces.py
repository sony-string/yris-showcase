"""어드민 표면 일괄 — 행위자 이름 축 · 잡 요청자 · 명령 장부 전 값·수리 지침 · 읽기 뷰 4종.

여기서 보는 것은 하나다: **저장된 것이 화면에 닿는가**. 행위자는 숫자로 적히던 시절 아무도 풀 수
없었고(계정 표가 없다), 잡 실행에는 그 열조차 없었으며, 명령 장부는 교정 후 값만 남기고 읽을 표면이
아예 없었다. 각 축이 쓰기에서 읽기까지 한 바퀴 도는지를 두 어댑터에서 같은 식으로 확인한다.

라이브 적합성(SQL 함수·뷰의 같은 규칙)은 `-m pg` 절이 맡는다 — 결정적 기판이 초록인 채 프로덕션만
다르게 도는 부류를 그쪽이 잡는다.
"""

from __future__ import annotations

import os
import pathlib
import re
import uuid
from datetime import UTC, datetime
from typing import Any

import pytest
from contracts import enums
from contracts.store import ViewKey
from contracts.store_memory import GlossaryRow, InMemoryContractStore
from harness.quality_review import InMemoryQualityReviewRecorder, view_content_id

from tests.support.publish_fixtures import make_contract_store, view_row

_AT = datetime(2026, 8, 4, 12, 0, 0, tzinfo=UTC)
_LATER = datetime(2026, 8, 4, 18, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_OTHER_ACTOR = "박검수"
_ANIME = 42
_VIEW_KEY = {"anime_id": _ANIME, "boundary_n": 1, "lang": "ko", "block_type": "episode-summary"}

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_ACTOR_DDL = (_MIGRATIONS / "0096_publish_contract_actor_name.sql").read_text(encoding="utf-8")
_JOB_DDL = (_MIGRATIONS / "0097_orchestration_pipeline_job_requested_by.sql").read_text(
    encoding="utf-8"
)
_PRIOR_DDL = (_MIGRATIONS / "0098_publish_review_command_prior.sql").read_text(encoding="utf-8")
_INSTRUCTION_DDL = (_MIGRATIONS / "0099_publish_review_command_instruction.sql").read_text(
    encoding="utf-8"
)
_SURFACE_DDL = (_MIGRATIONS / "0100_publish_contract_admin_surfaces.sql").read_text(encoding="utf-8")
_FLAT_ACTOR = re.sub(r"\s+", " ", _ACTOR_DDL)
_FLAT_SURFACE = re.sub(r"\s+", " ", _SURFACE_DDL)


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_every_write_contract_takes_the_actor_as_a_name() -> None:
    """타입이 바뀌면 PG는 교체가 아니라 오버로드를 만든다 — 옛 시그니처를 명시로 떨어뜨려야 한다."""
    for signature in (
        "contract.promote_views(JSONB, TEXT, BIGINT, TEXT)",
        "contract.enqueue_review_command(TEXT, JSONB, JSONB, TEXT, BIGINT)",
        "contract.confirm_quarantine_hold(JSONB, BIGINT)",
        "contract.correct_anime_meta(BIGINT, TEXT, TEXT, INTEGER, BIGINT)",
        "contract.register_manual_term(BIGINT, TEXT, TEXT, BIGINT)",
        "contract.register_song(BIGINT, TEXT, TEXT, TEXT, TEXT, BIGINT)",
        "contract.withdraw_onboarding_config(BIGINT, TEXT, BIGINT)",
        "contract.release_suppression(JSONB, BIGINT, TEXT)",
        "contract.cancel_review_command(UUID, TEXT, BIGINT)",
        "contract.describe_song(BIGINT, TEXT, TEXT, TEXT, BIGINT)",
    ):
        assert f"DROP FUNCTION IF EXISTS {signature}" in _FLAT_ACTOR


def test_dropped_functions_get_their_execute_grant_back() -> None:
    """전문 교체는 권한을 보존하지만 DROP은 지운다 — 재부여가 없으면 어드민이 전 쓰기 계약을 잃는다."""
    assert _FLAT_ACTOR.count("GRANT EXECUTE ON FUNCTION contract.") == 11


def test_the_suppression_view_is_rebuilt_after_the_column_type_moves() -> None:
    """뷰가 물고 있는 열은 타입을 못 바꾼다 — 떨어뜨렸으면 같은 정의로 다시 세워야 한다."""
    assert "DROP VIEW IF EXISTS contract.v_view_suppression" in _FLAT_ACTOR
    assert "CREATE OR REPLACE VIEW contract.v_view_suppression AS" in _FLAT_ACTOR


def test_the_requester_column_is_text_and_never_blank() -> None:
    assert "ADD COLUMN IF NOT EXISTS requested_by TEXT" in re.sub(r"\s+", " ", _JOB_DDL)
    assert "CHECK (requested_by IS NULL OR btrim(requested_by) <> '')" in re.sub(
        r"\s+", " ", _JOB_DDL
    )


def test_the_prior_snapshot_is_audit_only_json() -> None:
    assert "ADD COLUMN IF NOT EXISTS prior JSONB" in re.sub(r"\s+", " ", _PRIOR_DDL)


def test_the_instruction_column_is_limited_to_regeneration_types_by_schema() -> None:
    """어휘 밖 유형의 지침을 스키마가 막지 않으면 코드 우회 경로가 그 값을 남긴다."""
    flat = re.sub(r"\s+", " ", _INSTRUCTION_DDL)
    assert "ADD COLUMN IF NOT EXISTS instruction TEXT" in flat
    assert "command_type IN ('block_regen', 'retranslate')" in flat


def _current_view_definition(view_name: str) -> str:
    """계약 뷰의 **현행** 정의(평탄화) — 그 뷰를 재정의한 마지막 마이그레이션 본문.

    파일명을 박아 읽으면 다음 재작성(0150…)이 왔을 때 죽은 파일을 계속 초록으로 본다 — 검수 큐가
    0023→…→0135로 일곱 번 재작성되는 동안 정확히 그 모양으로 결함이 살아남았다. 번호순 마지막
    정의 파일을 찾아 읽으므로 재작성이 와도 이 가드가 자동으로 따라간다.
    """
    needle = f"CREATE OR REPLACE VIEW {view_name}"
    files = sorted(
        p for p in _MIGRATIONS.glob("*.sql") if needle in p.read_text(encoding="utf-8")
    )
    assert files, f"{view_name} 정의 마이그레이션이 없다"
    return re.sub(r"\s+", " ", files[-1].read_text(encoding="utf-8"))


def test_the_review_queue_carries_the_masking_measurements_and_quality_verdict() -> None:
    """신호 6종은 「봐야 하는가」만 답한다 — 실측·판정이 없으면 과차단을 골라낼 축이 없다.

    대상은 **현행 정의**다 — 종전에는 폐기된 0100(불변 장부)을 단정해 어떤 개정에도 영구
    초록이었다(그 사이 판정 열의 원천이 조인에서 행 스탬프로 바뀐 것도 못 봤다).
    """
    current = _current_view_definition("contract.v_review_queue")
    for column in (
        "mv.mask_token_count",
        "mv.masked_surfaces",
        "mv.released_by",
        "mv.quarantine_confirmed_by",
        "AS quality_decision",
        "AS quality_stop_reason",
        "AS quality_findings",
    ):
        assert column in current


def test_the_quality_join_uses_the_view_scoped_content_id_and_the_row_stamp() -> None:
    """현행 정의의 결합·원천 계약 — 옛 정의(0100~0135)는 불변 장부라 여기서 안 본다.

    지적 조인은 기록 형태(`view_content_id` = 뷰키#프로즈 해시)와 같은 조립이어야 하고(맨 해시
    조인 = 상시 미스 실측), 판정·정지 사유는 조인이 아니라 행 스탬프에서 파생돼야 한다. 마지막
    채점만 싣는 술어(옛 루브릭 지적 차단)·빈 해시 오결합 가드·무판정의 비판정 접힘도 현행 정의가
    유지해야 한다. 마지막 단정이 다리다: SQL 술어는 문자열이라 조립 함수를 못 쓰므로, 함수 산출이
    SQL이 찾는 형태와 같음을 여기(기본 게이트)서 못 박는다 — 함수 형태만 바뀌면 이 줄이 빨개져
    SQL 술어를 함께 고치라고 알린다.
    """
    current = _current_view_definition("contract.v_review_queue")
    assert "|| ':' || mv.block_type || '#' || mv.prose_input_hash" in current
    assert "q.target_content_id = mv.prose_input_hash" not in current  # 맨 해시 조인 재발 차단
    assert "mv.prose_input_hash <> ''" in current  # 빈 해시끼리 맞물리는 오결합 차단
    assert "ORDER BY q.created_at DESC LIMIT 1" in current
    assert "WHEN mv.harness_stop_reason = '' THEN NULL" in current  # 판정 원천 = 행 스탬프
    assert "WHEN mv.harness_stop_reason = 'judge_unavailable' THEN NULL" in current  # 무판정≠fail
    assert "NULLIF(mv.harness_stop_reason, '') AS quality_stop_reason" in current
    # 함수↔SQL 형태 다리(기본 게이트) — PG 관통 테스트는 이 함수로 기록하므로, 이 단정과 합쳐
    # 「함수 = SQL 술어」가 닫힌다.
    key = ViewKey(42, 1, "ko", "episode-summary")
    assert view_content_id(key, "prose-1") == "42:1:ko:episode-summary#prose-1"


def test_view_key_vocabulary_never_contains_the_key_separators() -> None:
    """4튜플 어휘에 구분자(':'·'#')가 없어야 조립 키가 유일하다 — 지금까지 이 불변식은 DB CHECK
    한 곳에만 살아 있었다. 어휘를 넓히는 쪽(새 블록·새 언어)이 구분자를 품으면 서로 다른 4튜플이
    같은 결합 키를 내며, 양쪽이 똑같이 틀려 관통 테스트로도 안 잡힌다 — 여기가 코드 레이어 가드다.
    """
    for value in (*enums.BLOCK_TYPES, *enums.LANGS):
        assert ":" not in value and "#" not in value, value


# ── 행위자 = 어드민 이름(양 어댑터 공통 규칙) ─────────────────────────
def test_the_actor_axis_refuses_numbers_and_blanks() -> None:
    """숫자를 조용히 문자열로 저장하면 그 판정자를 아무도 모르게 된다(계정 표가 없다)."""
    store, _ = make_contract_store()
    store.put_view(view_row(status="validated"))
    for bad in (7, None, "   "):
        with pytest.raises(enums.ContractEnumError):
            store.promote_views([_VIEW_KEY], "approved", bad, at=_AT)  # type: ignore[arg-type]


def test_the_actor_name_round_trips_into_the_quarantine_audit() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row(status="draft", signal_forward_bleed=True))

    store.promote_views([_VIEW_KEY], "validated", f"  {_ACTOR}  ", at=_AT)

    row = store.review_queue(_ANIME)[0]
    assert row.released_by == _ACTOR  # 양끝 공백은 접힌다(SQL btrim과 같은 규칙)
    assert row.released_at == _AT


def test_the_confirmer_name_lands_on_the_review_queue_row() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row(signal_forward_bleed=True))

    store.confirm_quarantine_hold([_VIEW_KEY], _OTHER_ACTOR, at=_LATER)

    row = store.review_queue(_ANIME)[0]
    assert (row.quarantine_confirmed_by, row.quarantine_confirmed_at) == (_OTHER_ACTOR, _LATER)


# ── 검수 큐 — 마스킹 실측·품질 판정 ──────────────────────────────────
class _QualityRecord:
    """뷰층 판정 1건(하네스 기록부 행의 최소 형태 — 표면이 읽는 필드만)."""

    def __init__(self, content_id: str, decision: str, *, at: datetime | None = None) -> None:
        self.layer = "view"
        self.target_content_id = content_id
        self.decision = decision
        self.stop_reason = "no_progress" if decision == "fail" else "pass"
        self.created_at = at

    def findings_json(self) -> list[dict[str, Any]]:
        return [{"criterion": "coherence", "reason": "카드가 서로 어긋난다"}]


class _QualitySource:
    def __init__(self, *records: _QualityRecord) -> None:
        self._records = list(records)

    def records_for(self, anime_id: int) -> list[_QualityRecord]:  # 픽스처는 작품 하나만 다룬다
        del anime_id
        return self._records


def test_the_review_queue_shows_how_much_was_masked_and_why() -> None:
    store, _ = make_contract_store()
    store.put_view(view_row(mask_token_count=3, masked_surfaces=("카이도", "Historia")))

    row = store.review_queue(_ANIME)[0]

    assert (row.mask_token_count, row.masked_surfaces) == (3, ("카이도", "Historia"))


def test_the_review_queue_carries_the_latest_quality_verdict_of_that_content() -> None:
    """판정·정지 사유는 뷰 행의 스탬프가 내고, 지적 목록은 마지막 채점 기록의 조인이 낸다.

    기록이 여럿이면(루브릭 갱신) 화면에 서는 지적은 마지막 채점 것이다 — 옛 루브릭의 무효화된
    지적을 검수자가 보면 안 된다.
    """
    content_id = view_content_id(ViewKey(_ANIME, 1, "ko", "episode-summary"), "prose-1")
    source = _QualitySource(
        _QualityRecord(content_id, "pass", at=_AT),
        _QualityRecord(content_id, "fail", at=_LATER),
    )
    store, _ = make_contract_store(quality_source=source)
    store.put_view(view_row(prose_input_hash="prose-1", harness_stop_reason="no_progress"))

    row = store.review_queue(_ANIME)[0]

    assert row.quality_decision == "fail"
    assert row.quality_stop_reason == "no_progress"
    assert row.quality_findings[0]["reason"] == "카드가 서로 어긋난다"


def test_a_recorded_verdict_reaches_queue_findings_through_the_shared_key_builder() -> None:
    """기록(실물 sink·기록부)→조회(큐) 관통 — 프로덕션 변환기가 실제로 기록한 것을 큐가 읽는다.

    이 관통이 없던 동안 세 결합 형태가 전부 초록이었다(기록 = 뷰키#해시, 계약 뷰·인메모리 = 맨
    프로즈 해시 — 프로덕션 화면 상시 미채점). 테스트가 키를 손으로 짓거나 조회 측 함수를 직접
    부르면 같은 위조가 재발하므로, 기록은 **프로덕션 sink**(`ViewQualityReviewSink`)를 그대로
    태운다 — sink 내부의 키 조립이 조회 측과 갈리는 순간 이 테스트가 빨개진다.
    """
    from types import SimpleNamespace

    from pipeline.materialize.harness_loop import ViewFinding, ViewJudgment
    from pipeline.store_bridge import ViewQualityReviewSink

    recorder = InMemoryQualityReviewRecorder()
    sink = ViewQualityReviewSink(recorder=recorder, rubric_hash="rub-1")
    key = ViewKey(_ANIME, 1, "ko", "episode-summary")
    judgment = ViewJudgment(
        verdict="fail",
        confidence=0.4,
        findings=(ViewFinding(criterion="coherence", target="…", reason="근거 없는 승격"),),
    )
    sink.record_view_review(
        key,
        SimpleNamespace(final_judgment=judgment, stop_reason="k_reached", rounds=2),
        content_id="prose-1",
    )
    store, _ = make_contract_store(quality_source=recorder)
    store.put_view(view_row(prose_input_hash="prose-1", harness_stop_reason="k_reached"))

    row = store.review_queue(_ANIME)[0]

    assert (row.quality_decision, row.quality_stop_reason) == ("fail", "k_reached")
    assert row.quality_findings and row.quality_findings[0]["criterion"] == "coherence"


def test_a_judge_unavailable_stamp_is_not_a_verdict() -> None:
    """무판정은 판정이 아니다 — 인프라 장애(쿼터 사고) 구간의 뷰가 품질 불합격으로 오독되면
    검수자가 멀쩡한 산출을 반려한다. 사유 열이 「왜 판정이 없는가」를 말한다."""
    store, _ = make_contract_store(quality_source=_QualitySource())
    store.put_view(view_row(prose_input_hash="prose-1", harness_stop_reason="judge_unavailable"))

    row = store.review_queue(_ANIME)[0]

    assert row.quality_decision is None
    assert row.quality_stop_reason == "judge_unavailable"


def test_an_unscored_view_carries_no_quality_verdict() -> None:
    """품질은 참고 축이라 미채점이 곧 결손이 아니다 — 빈 값으로 지어내지 않는다."""
    store, _ = make_contract_store(quality_source=_QualitySource())
    store.put_view(view_row(prose_input_hash="prose-1"))

    row = store.review_queue(_ANIME)[0]

    assert (row.quality_decision, row.quality_stop_reason, row.quality_findings) == (None, None, ())


# ── 명령 장부 — 전 값 스냅샷(유형별) ─────────────────────────────────
def test_a_glossary_correction_snapshots_the_spelling_it_replaces() -> None:
    store, _ = make_contract_store()
    store.put_glossary(
        GlossaryRow(
            entity_id="op:luffy",
            anime_id=_ANIME,
            lang="ko",
            surface_en="Luffy",
            display_ko="루피",
            is_person=True,
            provenance="llm-generated",
            match_stage="llm-judge",
            exposure_count=9,
        )
    )

    store.enqueue_review_command(
        "glossary_correct",
        {"entity_id": "op:luffy", "lang": "ko"},
        {"display_ko": "루피(개정)"},
        actor_name=_ACTOR,
        at=_AT,
    )

    activity = store.admin_activity(_ANIME)[0]
    assert activity.prior == {
        "display_ko": "루피",
        "match_stage": "llm-judge",
        "provenance": "llm-generated",
    }
    assert activity.correction == {"display_ko": "루피(개정)"}


def test_a_regeneration_command_has_no_prior_value() -> None:
    """바꿀 값이 없는 명령에 「전 값」을 지어 넣으면 상태 명령과 값 교정이 같은 모양으로 그려진다."""
    store, _ = make_contract_store()

    store.enqueue_review_command("block_regen", _VIEW_KEY, actor_name=_ACTOR, at=_AT)

    assert store.admin_activity(_ANIME)[0].prior is None


def test_a_missing_target_leaves_the_prior_empty_rather_than_faking_one() -> None:
    store, _ = make_contract_store()

    store.enqueue_review_command(
        "mapping_correct",
        {"anime_id": _ANIME, "source": "subs", "entry": "s1", "file": "ep1.ass"},
        {"ordinal": 1},
        actor_name=_ACTOR,
        at=_AT,
    )

    assert store.admin_activity(_ANIME)[0].prior is None


# ── 수리 지침(재생성형 전용) ─────────────────────────────────────────
def test_a_repair_instruction_rides_with_the_regeneration_command() -> None:
    store, job_store = make_contract_store()

    command_id = store.enqueue_review_command(
        "block_regen",
        _VIEW_KEY,
        actor_name=_ACTOR,
        at=_AT,
        instruction="  전투 카드의 참가자를 실제 등장인물로 고쳐라  ",
    )

    # 소화기가 읽는 자리(공유 명령 스토어)와 감사 표면 양쪽에 같은 값이 선다.
    assert job_store.get_command(command_id).instruction == (
        "전투 카드의 참가자를 실제 등장인물로 고쳐라"
    )
    assert store.admin_activity(_ANIME)[0].instruction == (
        "전투 카드의 참가자를 실제 등장인물로 고쳐라"
    )


def test_a_value_correction_refuses_a_repair_instruction() -> None:
    """고칠 값을 correction이 이미 담고 있어 자유 서식 지시가 낄 자리가 없다."""
    store, _ = make_contract_store()
    store.put_glossary(
        GlossaryRow(
            entity_id="op:luffy",
            anime_id=_ANIME,
            lang="ko",
            surface_en="Luffy",
            display_ko="루피",
            is_person=True,
            provenance="llm-generated",
            match_stage="llm-judge",
            exposure_count=1,
        )
    )
    with pytest.raises(enums.ContractEnumError):
        store.enqueue_review_command(
            "glossary_correct",
            {"entity_id": "op:luffy", "lang": "ko"},
            {"display_ko": "루피"},
            actor_name=_ACTOR,
            at=_AT,
            instruction="더 자연스럽게",
        )


def test_a_blank_instruction_is_the_same_as_none() -> None:
    """공백만 남은 지침이 저장되면 재생성은 빈 슬롯을 싣고 화면은 지침이 있다고 그린다."""
    store, _ = make_contract_store()

    store.enqueue_review_command(
        "retranslate", _VIEW_KEY, actor_name=_ACTOR, at=_AT, instruction="   "
    )

    assert store.admin_activity(_ANIME)[0].instruction is None


# ── 활동 기록 뷰 ─────────────────────────────────────────────────────
def test_the_activity_log_completes_one_command_from_enqueue_to_cancel() -> None:
    store, _ = make_contract_store()

    command_id = store.enqueue_review_command(
        "block_regen", _VIEW_KEY, reason="전투 카드 오류", actor_name=_ACTOR, at=_AT
    )
    store.cancel_review_command(command_id, "오적재", actor_name=_OTHER_ACTOR, at=_LATER)

    row = store.admin_activity(_ANIME)[0]
    assert (row.actor_name, row.reason, row.created_at) == (_ACTOR, "전투 카드 오류", _AT)
    assert (row.canceled_by, row.cancel_reason, row.canceled_at) == (_OTHER_ACTOR, "오적재", _LATER)
    assert row.activity_state == enums.ACTIVITY_CANCELED


def test_the_activity_log_marks_a_digested_command_and_filters_by_state() -> None:
    store, job_store = make_contract_store()
    open_id = store.enqueue_review_command("block_regen", _VIEW_KEY, actor_name=_ACTOR, at=_AT)
    done_id = store.enqueue_review_command("retranslate", _VIEW_KEY, actor_name=_ACTOR, at=_LATER)
    job_store.mark_command_fulfilled(done_id, _LATER)

    states = {r.command_id: r.activity_state for r in store.admin_activity(_ANIME)}
    assert states == {open_id: enums.ACTIVITY_OPEN, done_id: enums.ACTIVITY_FULFILLED}
    assert [r.command_id for r in store.admin_activity(_ANIME, state=enums.ACTIVITY_OPEN)] == [
        open_id
    ]


def test_the_activity_log_puts_the_newest_enqueue_first() -> None:
    store, _ = make_contract_store()
    first = store.enqueue_review_command("block_regen", _VIEW_KEY, actor_name=_ACTOR, at=_AT)
    second = store.enqueue_review_command("retranslate", _VIEW_KEY, actor_name=_ACTOR, at=_LATER)

    assert [r.command_id for r in store.admin_activity(_ANIME)] == [second, first]


def test_the_activity_log_rejects_a_state_outside_the_vocabulary() -> None:
    store, _ = make_contract_store()
    with pytest.raises(enums.ContractEnumError):
        store.admin_activity(_ANIME, state="pending")


# ── 등록 상태 뷰 ─────────────────────────────────────────────────────
def _register(store: InMemoryContractStore, *, actor: str = _ACTOR) -> None:
    store.register_onboarding_config(
        _ANIME,
        "onepiece.fandom.com",
        ["episode-summary"],
        [{"season": 1, "media_id": 21}],
        actor_name=actor,
        at=_AT,
    )


def test_the_registration_view_shows_who_registered_and_what_to_prefill() -> None:
    """등록 = 전체 덮어쓰기 재등록이라, 현재 설정을 못 읽으면 폼이 무엇을 채울지 모른다."""
    store, _ = make_contract_store()
    _register(store)

    row = store.onboarding_registration(_ANIME)
    assert row is not None
    assert (row.actor_name, row.updated_at, row.is_withdrawn) == (_ACTOR, _AT, False)
    assert row.wiki_entrypoint == "onepiece.fandom.com"
    assert row.anilist_media_ids == ({"season": 1, "media_id": 21},)


def test_the_registration_view_carries_the_withdrawal_stamp_and_clears_it_on_reregistration() -> None:
    store, _ = make_contract_store()
    _register(store)
    store.withdraw_onboarding_config(_ANIME, "계약 종료", actor_name=_OTHER_ACTOR, at=_LATER)

    withdrawn = store.onboarding_registration(_ANIME)
    assert withdrawn is not None
    assert (withdrawn.is_withdrawn, withdrawn.withdrawn_by, withdrawn.withdraw_reason) == (
        True,
        _OTHER_ACTOR,
        "계약 종료",
    )

    _register(store, actor=_ACTOR)  # 재등록이 곧 철회 해제다(별도 복원 표면 없음)
    reopened = store.onboarding_registration(_ANIME)
    assert reopened is not None
    assert (reopened.is_withdrawn, reopened.withdrawn_by, reopened.withdrawn_at) == (
        False,
        None,
        None,
    )


def test_an_unregistered_anime_has_no_registration_row() -> None:
    store, _ = make_contract_store()
    assert store.onboarding_registration(_ANIME) is None


# ── 라이브 적합성(`-m pg`) ───────────────────────────────────────────
# 결정적 기판이 초록인 채 프로덕션만 다르게 도는 부류를 이 절이 잡는다(SQL 함수·뷰가 같은 규칙인가).
_DSN = os.environ.get("YRIS_TEST_PG_DSN")


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    from tests.support.pg_fixtures import DROP_TABLES, MIGRATION_FILES

    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        # 테스트 간 자기 격리 — 계약 스키마·정본 테이블을 떨어뜨리고 순번대로 재적용한다(선례 동형).
        cur.execute("DROP SCHEMA IF EXISTS contract CASCADE;")
        cur.execute(f"DROP TABLE IF EXISTS {', '.join(DROP_TABLES)} CASCADE;")
        for name in MIGRATION_FILES:
            cur.execute((_MIGRATIONS / name).read_text(encoding="utf-8"))
    yield conn
    conn.close()


@pytest.mark.pg
def test_sql_enqueue_snapshots_the_glossary_row_it_replaces(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO glossary_entry(anime_id, entity_id, surface_en, display_ko, is_person,"
            " provenance, match_stage, exposure_count)"
            " VALUES (42, 'op:luffy', 'Luffy', '루피', true, 'llm-generated', 'llm-judge', 9);"
        )
        cur.execute(
            "SELECT contract.enqueue_review_command('glossary_correct', %s::jsonb, %s::jsonb,"
            " NULL, '김검수');",
            ('{"entity_id":"op:luffy","lang":"ko"}', '{"display_ko":"루피(개정)"}'),
        )
        cur.execute("SELECT prior FROM review_command WHERE anime_id = 42;")
        prior = cur.fetchone()[0]
    assert prior == {"display_ko": "루피", "match_stage": "llm-judge", "provenance": "llm-generated"}


@pytest.mark.pg
def test_sql_enqueue_refuses_an_instruction_on_a_value_correction(pg_conn) -> None:
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        cur.execute(
            "SELECT contract.enqueue_review_command('mapping_correct', %s::jsonb, %s::jsonb,"
            " NULL, '김검수', '더 정확히');",
            (
                '{"anime_id":42,"source":"subs","entry":"s1","file":"e1.ass"}',
                '{"ordinal":1}',
            ),
        )


@pytest.mark.pg
def test_sql_enqueue_stores_the_repair_instruction_of_a_regeneration(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.enqueue_review_command('block_regen', %s::jsonb, NULL, '오류',"
            " '김검수', '  전투 카드 참가자 교정  ');",
            ('{"anime_id":42,"boundary_n":1,"lang":"ko","block_type":"episode-summary"}',),
        )
        cur.execute("SELECT instruction, actor_name FROM contract.v_admin_activity WHERE anime_id = 42;")
        row = cur.fetchone()
    assert row == ("전투 카드 참가자 교정", "김검수")


@pytest.mark.pg
def test_sql_write_contracts_refuse_a_blank_actor_name(pg_conn) -> None:
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        cur.execute(
            "SELECT contract.enqueue_review_command('block_regen', %s::jsonb, NULL, NULL, '   ');",
            ('{"anime_id":42,"boundary_n":1,"lang":"ko","block_type":"episode-summary"}',),
        )


@pytest.mark.pg
def test_sql_manual_term_view_shows_the_registration_and_its_normalized_key(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_manual_term(42, %s, %s, %s)",
            ("Red Line", "레드라인", "김검수"),
        )
        cur.execute(
            "SELECT contract.register_manual_term(42, %s, %s, %s)",
            ("Red-Line", "레드 라인", "박검수"),  # 교정 = 같은 표면 재등록
        )
        cur.execute(
            "SELECT surface_en, surface_key, display_ko, actor_name"
            " FROM contract.v_glossary_manual_term WHERE anime_id = 42;"
        )
        rows = cur.fetchall()
    assert rows == [("Red-Line", "redline", "레드 라인", "박검수")]


@pytest.mark.pg
def test_sql_review_queue_exposes_the_masking_stamp_and_the_latest_quality_verdict(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO materialized_view(anime_id, boundary_n, lang, block_type, status,"
            " input_hash, prose_input_hash, harness_stop_reason, mask_token_count,"
            " masked_surfaces)"
            " VALUES (42, 1, 'ko', 'episode-summary', 'draft', 'h1', 'prose-1', 'no_progress',"
            " 3, ARRAY['카이도','Historia']);"
        )
        # 기록은 조립 함수 산출로 넣는다 — 함수 형태가 바뀌면 SQL 술어와 어긋나 이 테스트가
        # 빨개진다(리터럴로 넣으면 함수·술어가 함께 낡은 채 영원히 초록 — 원 결함의 재생산).
        # 두 채점의 지적을 다르게 넣어 「마지막 채점만 싣는다」(ORDER BY DESC)가 판별되게 한다.
        content_id = view_content_id(ViewKey(42, 1, "ko", "episode-summary"), "prose-1")
        for criterion, minute in (("coherence", 0), ("fidelity", 5)):
            cur.execute(
                "INSERT INTO quality_review(content_key, anime_id, layer, block, target_kind,"
                " target_key, target_content_id, episode_ordinal, decision, confidence,"
                " stop_reason, rubric_hash, findings, created_at)"
                " VALUES (%s, 42, 'view', 'episode-summary', 'view', 'k',"
                " %s, 1, 'fail', 0.9,"
                " 'no_progress', 'rub-1', %s::jsonb, now() + (%s || ' minutes')::interval);",
                (
                    f"ck-{criterion}",
                    content_id,
                    f'[{{"criterion":"{criterion}"}}]',
                    minute,
                ),
            )
        cur.execute(
            "SELECT mask_token_count, masked_surfaces, quality_decision, quality_stop_reason,"
            " quality_findings"
            " FROM contract.v_review_queue WHERE anime_id = 42;"
        )
        row = cur.fetchone()
    assert row == (
        3,
        ["카이도", "Historia"],
        "fail",
        "no_progress",
        [{"criterion": "fidelity"}],  # 마지막 채점의 지적(앞선 coherence가 남으면 회귀)
    )


@pytest.mark.pg
def test_sql_job_status_carries_the_requester(pg_conn) -> None:
    job_id = str(uuid.uuid4())
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO pipeline_job(job_id, anime_id, job_type, status, requested_by,"
            " created_at, updated_at) VALUES (%s, 42, 'incremental', 'succeeded', %s, now(), now());",
            (job_id, "김발주"),
        )
        cur.execute("SELECT requested_by FROM contract.v_job_status WHERE job_id = %s;", (job_id,))
        assert cur.fetchone()[0] == "김발주"
