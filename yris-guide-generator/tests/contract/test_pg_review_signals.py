"""`-m pg` 적합성 — 검수 신호 기록부 3종의 실 PostgreSQL 왕복.

대상: `view_review_reason`(0101 신설) · `semantic_review`의 구조화 판정 열(0101 확장) ·
`quality_review`의 사유 열과 「사유 없는 fail 금지」 제약(0101 확장).

결정적 스위트가 보는 것은 **무엇을 기록하기로 판단했는가**이고, 여기서 보는 것은 그 판단이 실
스키마 위에서 같은 값으로 남는가다. 사유·근거는 어드민 화면이 읽는 최종 산출이라, 인메모리에서만
성립하면 화면은 여전히 빈자리다.

YRIS_TEST_PG_DSN 미설정 시 전량 skip.
"""

from __future__ import annotations

import os

import pytest
from harness.quality_review import PostgresQualityReviewRecorder, build_record
from harness.verdict import Decision, Finding
from harness.vocab import Layer
from pipeline.materialize.models import BLOCK_CLUE_BOARD, ViewKey
from pipeline.materialize.review_reason import (
    ADVISORY_HALLUCINATION,
    BLEED_EVIDENCE,
    HARNESS_NO_PROGRESS,
    ISOLATION_SCHEMA_REJECT,
    REASON_ADVISORY,
    REASON_FORWARD_BLEED,
    REASON_HARNESS,
    REASON_ISOLATION,
    ViewReviewReason,
)
from pipeline.materialize.semantic import SEMANTIC_VERSION, SemanticEvidence, SemanticReview
from pipeline.materialize.store_pg import (
    PostgresSemanticReviewSink,
    PostgresViewReviewReasonSink,
)
from pipeline.store_pg_base import PgDatabase

from tests.support.pg_store_fixtures import (
    create_store_database,
    drop_store_database,
    live_precondition,
    truncate_all,
)

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
KEY = ViewKey(101, 5, "ko", BLOCK_CLUE_BOARD)


@pytest.fixture(scope="module")
def store_dsn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    pytest.importorskip("psycopg")
    reason = live_precondition(_DSN)
    if reason:
        pytest.skip(reason)
    dsn = create_store_database(_DSN)
    yield dsn
    drop_store_database(_DSN)


@pytest.fixture
def db(store_dsn):
    truncate_all(store_dsn)
    database = PgDatabase(dsn=store_dsn)
    yield database
    database.close()


def _reason(kind: str, code: str, detail: dict) -> ViewReviewReason:
    return ViewReviewReason(key=KEY, kind=kind, code=code, detail=detail)


# ── view_review_reason ─────────────────────────────────────────────
def test_view_reasons_round_trip_every_kind(db) -> None:
    sink = PostgresViewReviewReasonSink(db=db)
    sink.record_reasons(
        KEY,
        [
            _reason(REASON_HARNESS, HARNESS_NO_PROGRESS, {"rounds_attempted": 3}),
            _reason(
                REASON_FORWARD_BLEED,
                BLEED_EVIDENCE,
                {"deltas": [{"delta_id": "d1", "evidence": [{"future_ordinal": 7, "line": 42}]}]},
            ),
            _reason(REASON_ISOLATION, ISOLATION_SCHEMA_REJECT, {"contract_errors": ["note"]}),
            _reason(
                REASON_ADVISORY,
                ADVISORY_HALLUCINATION,
                {"hallucination_delta_ids": ["d2"], "hallucination_count": 1},
            ),
        ],
    )
    rows = {r["reason_kind"]: r for r in sink.reasons_for(KEY)}
    assert set(rows) == {REASON_HARNESS, REASON_FORWARD_BLEED, REASON_ISOLATION, REASON_ADVISORY}
    assert rows[REASON_HARNESS]["detail"]["rounds_attempted"] == 3
    assert rows[REASON_FORWARD_BLEED]["detail"]["deltas"][0]["evidence"] == [
        {"future_ordinal": 7, "line": 42}
    ]
    assert rows[REASON_ISOLATION]["reason_code"] == ISOLATION_SCHEMA_REJECT
    assert rows[REASON_ADVISORY]["detail"]["hallucination_delta_ids"] == ["d2"]


def test_rematerializing_replaces_the_whole_reason_set(db) -> None:
    """사유의 수명 = 뷰 행의 수명 — 이번 산출에 없는 사유는 남지 않는다(upsert 아님)."""
    sink = PostgresViewReviewReasonSink(db=db)
    sink.record_reasons(
        KEY,
        [
            _reason(REASON_HARNESS, HARNESS_NO_PROGRESS, {}),
            _reason(REASON_FORWARD_BLEED, BLEED_EVIDENCE, {}),
        ],
    )
    sink.record_reasons(KEY, [_reason(REASON_HARNESS, HARNESS_NO_PROGRESS, {"rounds": 1})])
    rows = sink.reasons_for(KEY)
    assert [r["reason_kind"] for r in rows] == [REASON_HARNESS]


def test_clearing_the_reasons_leaves_no_row(db) -> None:
    sink = PostgresViewReviewReasonSink(db=db)
    sink.record_reasons(KEY, [_reason(REASON_HARNESS, HARNESS_NO_PROGRESS, {})])
    sink.record_reasons(KEY, [])
    assert sink.reasons_for(KEY) == []


def test_an_empty_reason_code_is_rejected_by_the_schema(db) -> None:
    """빈 사유는 사유가 아니다 — 코드 레이어가 뚫려도 DDL이 막는다."""
    sink = PostgresViewReviewReasonSink(db=db)
    with pytest.raises(Exception, match="reason_code"):
        sink.record_reasons(KEY, [_reason(REASON_HARNESS, "   ", {})])


# ── semantic_review 구조화 판정 ─────────────────────────────────────
def test_semantic_review_round_trips_severity_and_evidence(db) -> None:
    sink = PostgresSemanticReviewSink(db=db)
    sink.record(
        [
            SemanticReview(
                key=KEY,
                leak_suspected=True,
                note='{"leak_suspected": true}',
                prose_hash="p1",
                severity="high",
                evidence=(
                    SemanticEvidence(location="clue[0].description", reason="5화 사실", future_ordinal=5),
                ),
            )
        ]
    )
    row = db.fetchone(
        "SELECT leak_suspected, severity, evidence FROM semantic_review WHERE anime_id = %s",
        (KEY.anime_id,),
    )
    assert row["leak_suspected"] is True
    assert row["severity"] == "high"
    assert row["evidence"] == [
        {"location": "clue[0].description", "reason": "5화 사실", "future_ordinal": 5}
    ]


def test_semantic_severity_outside_the_vocabulary_is_rejected(db) -> None:
    """등급 어휘는 닫혀 있다 — 파서가 뚫려도 DDL이 막는다."""
    sink = PostgresSemanticReviewSink(db=db)
    review = SemanticReview(key=KEY, leak_suspected=False, prose_hash="p2", severity="critical")
    with pytest.raises(Exception, match="severity"):
        sink.record([review])


def test_semantic_review_moves_to_a_new_prose_hash_but_never_over_an_existing_one(db) -> None:
    """같은 게시본의 자문은 새 프로즈 해시로 옮겨진다. 새 키에 이미 자문이 있으면 옛 판정으로 덮지 않는다."""
    sink = PostgresSemanticReviewSink(db=db)
    sink.record([SemanticReview(key=KEY, leak_suspected=True, prose_hash="a#r0", severity="high")])
    sink.rekey(KEY, "a#r0", "b#r0", SEMANTIC_VERSION)
    assert {k[4] for k in sink.reviewed_keys(KEY.anime_id)} == {"b#r0"}
    row = db.fetchone("SELECT leak_suspected, severity FROM semantic_review WHERE prose_hash = 'b#r0'")
    assert row["leak_suspected"] is True
    assert row["severity"] == "high"

    sink.record([SemanticReview(key=KEY, leak_suspected=False, prose_hash="c#r0")])
    sink.record([SemanticReview(key=KEY, leak_suspected=False, prose_hash="d#r0")])
    sink.rekey(KEY, "c#r0", "d#r0", SEMANTIC_VERSION)
    assert {k[4] for k in sink.reviewed_keys(KEY.anime_id)} == {"b#r0", "c#r0", "d#r0"}


# ── quality_review 사유 필수 ────────────────────────────────────────
def _quality(**kw):
    base = {
        "anime_id": KEY.anime_id,
        "layer": Layer.DELTA,
        "block": BLOCK_CLUE_BOARD,
        "target_kind": "card",
        "target_key": "101:5:clue-board",
        "target_content_id": "body-hash-1",
        "episode_ordinal": 5,
        "decision": Decision.FAIL,
        "confidence": 0.3,
        "stop_reason": "no_progress",
        "rubric_hash": "rh",
        "rounds": 2,
    }
    base.update(kw)
    return build_record(**base)


def test_quality_review_persists_the_stop_detail(db, store_dsn) -> None:
    PostgresQualityReviewRecorder(store_dsn).record(_quality())
    row = db.fetchone("SELECT decision, stop_detail FROM quality_review LIMIT 1")
    assert row["decision"] == "fail"
    assert "지적 집합이 줄지 않아" in row["stop_detail"]


def test_the_database_refuses_a_failing_row_without_any_reason(db) -> None:
    """마지막 방어선 — 사유도 지적도 없는 fail은 DB가 받지 않는다(0101 제약)."""
    with pytest.raises(Exception, match="quality_review_fail_reason_ck"):
        db.execute(
            """
            INSERT INTO quality_review (
                content_key, anime_id, layer, block, target_kind, target_key,
                target_content_id, episode_ordinal, decision, confidence, stop_reason,
                rubric_hash, rounds, findings, stop_detail
            ) VALUES (
                'ck-1', %s, 'delta', 'clue-board', 'card', '101:5:clue-board', 'b1', 5,
                'fail', 0.1, 'no_progress', 'rh', 0, '[]'::jsonb, ''
            )
            """,
            (KEY.anime_id,),
        )


def test_a_failing_row_with_findings_needs_no_reason_text(db) -> None:
    """지적 목록이 있으면 그것이 사유다 — 제약은 둘 중 하나를 요구한다."""
    record = _quality(findings=(Finding(criterion="empty_value", target="clue", reason="빈 값"),))
    assert record.stop_detail == ""
    PostgresQualityReviewRecorder(dsn="", connection=db.connection).record(record)
    row = db.fetchone("SELECT jsonb_array_length(findings) AS n FROM quality_review LIMIT 1")
    assert row["n"] == 1


def test_the_unjudged_stop_reason_persists_and_names_the_call_failures(db, store_dsn) -> None:
    """무판정이 DB까지 값으로 간다 — 「인프라 장애로 검수 못 받은 건」을 질의로 셀 수 있어야 한다.

    사유 문구에만 적으면 사람은 읽어도 경보를 걸 수 없다. 운영에서 서버 로그를 못 보는 것이 전제라,
    원인이 **열 값**으로 남는 것이 이 정지 사유를 따로 세운 이유다.
    """
    PostgresQualityReviewRecorder(store_dsn).record(
        _quality(
            stop_reason="judge_unavailable",
            rounds=0,
            judge_failures=("call:LlmCallFailed", "call:LlmCallFailed"),
        )
    )
    row = db.fetchone("SELECT stop_reason, stop_detail FROM quality_review LIMIT 1")
    assert row["stop_reason"] == "judge_unavailable"  # 질의·경보가 걸리는 축
    assert "심판 무판정" in row["stop_detail"]
    assert "call:LlmCallFailed" in row["stop_detail"]
    assert "기록 경로에 전달되지 않았다" not in row["stop_detail"]


def test_the_view_layer_may_also_record_an_unjudged_stop(db, store_dsn) -> None:
    """뷰층 CHECK도 함께 넓혔다 — 심판이 죽는 것은 층을 가리지 않는다(안전 2종과 다르다)."""
    PostgresQualityReviewRecorder(store_dsn).record(
        _quality(
            layer=Layer.VIEW,
            target_kind="view",
            stop_reason="judge_unavailable",
            rounds=0,
            judge_failures=("call:LlmCallFailed",),
        )
    )
    row = db.fetchone("SELECT layer, stop_reason FROM quality_review LIMIT 1")
    assert (row["layer"], row["stop_reason"]) == ("view", "judge_unavailable")
