"""quality_review 멱등·영속 — content_key = (대상 content-addressed × 루브릭 해시), created_at 정합.

대상: `harness.quality_review`. 오케스트레이터 검토 확정 결함 반영(판정 소실·PG NOT NULL FM).
멱등 축 = content-addressed id, no_progress 축 = 논리 target_key — 분리(혼동 금지).
"""

from __future__ import annotations

import os
import pathlib

import pytest
from harness.quality_review import (
    InMemoryQualityReviewRecorder,
    PostgresQualityReviewRecorder,
    build_record,
)
from harness.signal import compose_signal_harness
from harness.verdict import Decision, Finding
from harness.vocab import Layer


def _rec(
    content_id: str,
    *,
    key: str = "k",
    n: int = 3,
    decision: Decision = Decision.FAIL,
    stop: str = "k_reached",
    rubric: str = "rh",
    rounds: int = 0,
    findings: tuple[Finding, ...] = (),
    stop_detail: str = "",
    judge_failures: tuple[str, ...] = (),
):
    return build_record(
        anime_id=1,
        layer=Layer.DELTA,
        block="episode-summary",
        target_kind="card",
        target_key=key,
        target_content_id=content_id,
        episode_ordinal=n,
        decision=decision,
        confidence=0.5,
        stop_reason=stop,
        rubric_hash=rubric,
        rounds=rounds,
        findings=findings,
        stop_detail=stop_detail,
        judge_failures=judge_failures,
    )


_PASS = {"decision": Decision.PASS, "stop": "pass"}


# ── 결함 1: 같은 논리 키·다른 회차/내용 → 상이한 content_key, 양 레코드 공존 ──
def test_same_logical_key_different_content_produce_distinct_content_keys() -> None:
    n5 = _rec("delta-v-ep5", key="fold-key", n=5)
    n10 = _rec("delta-v-ep10", key="fold-key", n=10, **_PASS)
    assert n5.content_key() != n10.content_key()


def test_recorder_preserves_both_records_and_fold_aggregation_keeps_fail_signal() -> None:
    recorder = InMemoryQualityReviewRecorder()
    recorder.record(_rec("delta-v-ep5", key="fold-key", n=5))  # FAIL/k_reached
    recorder.record(_rec("delta-v-ep10", key="fold-key", n=10, **_PASS))
    assert len(recorder.records) == 2  # 판정 소실 0(앞 FAIL 판정이 덮이지 않음).
    # fold 시점 signal_harness 집계에 k_reached 신호 보존(안전 방향 훼손 0).
    assert compose_signal_harness(view_needs_human=False, folded_delta_records=recorder.records) is True


def test_content_key_ignores_logical_target_key() -> None:
    # 논리 키(no_progress 축)는 멱등 축이 아니다 — content_id·rubric 같으면 논리 키가 달라도 동일 키.
    assert _rec("x", key="logical-A").content_key() == _rec("x", key="logical-B", n=7).content_key()


def test_same_content_and_rubric_is_idempotent_overwrite() -> None:
    recorder = InMemoryQualityReviewRecorder()
    recorder.record(_rec("x"))
    recorder.record(_rec("x", **_PASS))  # 동일 대상×루브릭 재채점 — 갱신
    assert len(recorder.records) == 1  # 멱등 덮어쓰기.
    assert recorder.records[0].decision == "pass"


def test_rubric_change_creates_new_record_preserving_old() -> None:
    recorder = InMemoryQualityReviewRecorder()
    recorder.record(_rec("x", rubric="r-old"))
    recorder.record(_rec("x", rubric="r-new", **_PASS))  # 루브릭 변경
    assert len(recorder.records) == 2  # 옛 채점 무효화(새 행 공존, 스킵 아님).


def test_build_record_rejects_empty_content_id() -> None:
    with pytest.raises(ValueError, match="content-addressed"):
        _rec("")


# ── 사유 없는 fail 기록 금지(실검수 NEW-5) ──────────────────────────
def test_a_failing_record_without_findings_still_says_why_it_failed() -> None:
    """실측 회귀: delta층 fail 10건이 findings=[]·no_progress라 왜 불합격인지 정보가 0이었다.

    지적 목록이 기록 경로로 오지 않는 층에서도 사유 문구는 남는다 — 판정 기록의 값이 그것뿐이다.
    """
    record = _rec("c1", key="1:3:clue-board", stop="no_progress")
    assert record.findings == ()
    assert "지적 집합이 줄지 않아" in record.stop_detail
    assert "1:3:clue-board" in record.stop_detail  # 무엇이 진행 안 됐는지(대상)까지.


def test_the_reason_names_the_exhausted_repair_budget_when_the_cap_was_reached() -> None:
    """정지 사유별로 문구가 갈린다 — 상한 소진과 정체는 검수자가 할 일이 다르다."""
    record = _rec("c2", stop="k_reached", rounds=2)
    assert "상한(2라운드) 소진" in record.stop_detail


def test_a_passing_record_gets_no_manufactured_reason() -> None:
    """합격에는 사유가 없다 — 없는 문제를 문구로 만들지 않는다."""
    assert _rec("c3", decision=Decision.PASS, stop="pass").stop_detail == ""


def test_findings_are_reason_enough_and_are_not_overwritten() -> None:
    """지적 목록이 있으면 그것이 사유다 — 합성 문구가 그 위에 덧씌워지지 않는다."""
    finding = Finding(criterion="empty_value", target="clue", reason="본문 없음")
    record = _rec("c4", stop="no_progress", findings=(finding,))
    assert record.stop_detail == ""
    assert record.findings == (finding,)


def test_an_explicit_reason_is_kept_as_written() -> None:
    """호출자가 사유를 주면 그대로 남는다(합성은 공백일 때만)."""
    record = _rec("c5", stop="no_progress", stop_detail="심판 응답 파싱 실패")
    assert record.stop_detail == "심판 응답 파싱 실패"


# ── 결함 3: PG NOT NULL created_at 정합(라이브 — 자기 격리) ────────────────
@pytest.mark.pg
def test_postgres_recorder_persists_with_unset_created_at() -> None:
    dsn = os.environ.get("YRIS_TEST_PG_DSN")
    if not dsn:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — PG 라이브 테스트 skip")
    try:
        import psycopg
    except ImportError:
        pytest.skip("psycopg 미설치(uv sync --extra pg)")
    try:
        conn = psycopg.connect(dsn)
    except psycopg.OperationalError as exc:
        pytest.skip(f"PG 접속 불가: {exc}")
    # 자기 격리 DDL — 판정 표(0024) + 그 확장(0101). 0101은 자문 표(0053)도 확장하므로 함께 적용한다
    # (셋 다 멱등: IF NOT EXISTS · ADD COLUMN IF NOT EXISTS · DROP→ADD CONSTRAINT).
    migrations = (
        "0024_harness_quality_review.sql",
        "0053_materialize_semantic_review.sql",
        "0101_materialize_view_review_reason.sql",
    )
    root = pathlib.Path(__file__).resolve().parent.parent / "migrations"
    with conn, conn.cursor() as cur:
        for name in migrations:
            cur.execute((root / name).read_text(encoding="utf-8"))
        conn.commit()
    record = _rec("pg-x", key="pg-k", **_PASS)
    assert record.created_at is None  # 미주입 — DDL DEFAULT/COALESCE now가 채워야 함.
    PostgresQualityReviewRecorder(dsn).record(record)  # IntegrityError 없어야 함.
    with psycopg.connect(dsn) as verify, verify.cursor() as cur:
        cur.execute(
            "SELECT created_at, decision FROM quality_review WHERE content_key = %s",
            (record.content_key(),),
        )
        row = cur.fetchone()
    assert row is not None
    assert row[0] is not None  # created_at 채워짐(NOT NULL 위반 0).
    assert row[1] == "pass"


# ── 무판정: 인프라 장애가 내용 판정으로 위장되지 않는다 ──────────────
def test_an_unjudged_record_says_the_judge_never_answered_not_that_wiring_dropped_it() -> None:
    """무판정에서 지적이 비는 것은 **정상**이다 — 심판이 산출을 보지 못했으니 지적할 것도 없다.

    다른 사유와 같은 문구("지적 목록이 기록 경로에 전달되지 않았다")를 쓰면 그 문장이 배선 결함을
    가리켜 운영자를 엉뚱한 곳으로 보낸다. 실제로 그랬다 — 429로 막힌 런의 기록이 그 문구였고,
    그걸 믿고 배선을 뒤지면 아무것도 안 나온다.
    """
    record = _rec(
        "c-unjudged",
        key="1:3:clue-board",
        stop="judge_unavailable",
        judge_failures=("call:LlmCallFailed", "call:LlmCallFailed", "call:LlmCallFailed"),
    )

    assert "심판 무판정" in record.stop_detail
    assert "call:LlmCallFailed" in record.stop_detail  # 무엇이 실패했는지가 행에 남는다
    assert "3회" in record.stop_detail  # 몇 번 시도했는지도
    assert "기록 경로에 전달되지 않았다" not in record.stop_detail  # 배선을 가리키지 않는다
    assert "1:3:clue-board" in record.stop_detail


def test_the_unjudged_reason_survives_even_when_the_failure_kinds_are_missing() -> None:
    """실패 종류를 못 받아도 「판정을 못 받았다」는 사실 자체는 남아야 한다(빈 사유 금지)."""
    record = _rec("c-unjudged-2", stop="judge_unavailable")
    assert "심판 무판정" in record.stop_detail
    assert record.stop_detail.strip() != ""


def test_the_unjudged_stop_reason_is_allowed_on_both_layers() -> None:
    """심판이 죽는 것은 층을 가리지 않는다 — 뷰층에서도 발급 가능해야 한다.

    안전 2종은 여전히 뷰층 발급 불가다(그쪽은 게이트 권위라 층이 실제로 갈린다).
    """
    from harness.stop_reason import allowed_stop_reasons

    assert "judge_unavailable" in allowed_stop_reasons(Layer.DELTA)
    assert "judge_unavailable" in allowed_stop_reasons(Layer.VIEW)
    assert "round0_unsafe" not in allowed_stop_reasons(Layer.VIEW)


def test_the_unrepairable_stop_reason_is_view_only() -> None:
    """수리 불가 종결은 뷰층 전용이다 — 라우팅 축(도구 없음) 자체가 뷰층 수리 도구의 것이고,
    delta 수리는 범용 재생성이라 이 어휘를 발급할 자리가 없다(CHECK도 같은 경계를 잠근다)."""
    from harness.stop_reason import allowed_stop_reasons

    assert "unrepairable" in allowed_stop_reasons(Layer.VIEW)
    assert "unrepairable" not in allowed_stop_reasons(Layer.DELTA)
