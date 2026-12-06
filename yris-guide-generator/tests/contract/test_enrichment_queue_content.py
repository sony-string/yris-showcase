"""보강 후보 검수 큐의 내용 열 — 어드민이 무엇을 승격·반려할지 읽을 수 있는가.

실검수에서 이 큐가 낸 것은 후보 id와 조건 5종 체크뿐이었다. 체크는 「왜 자동으로 안 올라갔는가」만
답하므로, 화면에는 판단할 문장이 한 줄도 없었다. 백킹 후보 표에는 처음부터 제안 본문·인용 앵커·
판정 임계값·하네스 지적이 다 있었고 표면만 없던 공백이라 개정은 추가형이다.

여기서 지키는 것은 셋이다: ⓐ 내용이 실제로 실린다 ⓑ 저장되지 않는 값(자막 원문 발췌)을 지어내
싣지 않는다 ⓒ 기존 열·행 모수가 그대로다. 라이브 적합성(같은 규칙이 SQL에서도 서는가)은
`-m pg` 절이 맡는다.
"""

from __future__ import annotations

import os
import pathlib
import re
import uuid

import pytest

from tests.support.publish_fixtures import enrichment_row, make_contract_store

_ANIME = 42
_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_DDL = (_MIGRATIONS / "0113_publish_enrichment_candidate_content.sql").read_text(encoding="utf-8")
# 실행되는 문장만 본다 — 주석은 안 싣는 열의 근거까지 적으므로, 원문 전체를 대조하면 「없어야 할
# 이름이 없다」는 단정이 그 근거 문장에 걸려 늘 실패한다(설명이 곧 위반이 되는 자리).
_BODY = re.sub(r"\s+", " ", re.sub(r"--[^\n]*", "", _DDL))


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_the_queue_view_is_replaced_without_dropping_it() -> None:
    """전문 교체는 GRANT를 보존한다 — DROP이 섞이면 어드민이 읽던 큐의 권한이 사라진다."""
    assert "CREATE OR REPLACE VIEW contract.v_enrichment_queue" in _BODY
    assert "DROP VIEW" not in _BODY


def test_the_existing_ten_columns_keep_their_order_ahead_of_the_content_columns() -> None:
    """추가형의 경계 — 기존 소비자의 좌표가 그대로여야 한다(새 열은 말미 합류)."""
    head = _BODY.index("ec.candidate_id")
    assert head < _BODY.index("ec.condition_no_new_entity") < _BODY.index("AS candidate_content")


def test_the_row_filter_still_shows_only_the_human_queue() -> None:
    """행 모수 불변 — 자동 승격·자동 반려분이 이 개정으로 큐에 흘러들지 않는다."""
    assert "WHERE ec.state = 'pending_human'" in _BODY


def test_the_quote_of_a_citation_is_not_surfaced_because_it_is_never_stored() -> None:
    """자막 원문은 영속 금지 — 발췌·주장 서술은 검증 직후 버려지고 줄 번호만 남는다."""
    assert "AS citation_lines" in _BODY
    assert "quote" not in _BODY
    assert "claim" not in _BODY


def test_the_columns_that_are_always_empty_under_this_filter_are_left_out() -> None:
    """상시 빈 열은 화면에 없는 사실을 만든다 — 반려 사유·승격 delta id는 다른 상태의 것이다."""
    assert "reject_reason" not in _BODY
    assert "promoted_delta_id" not in _BODY


# ── 결정적 기판 ───────────────────────────────────────────────────────
def test_the_queue_carries_the_sentence_that_would_become_a_delta() -> None:
    store, _ = make_contract_store()
    store.put_enrichment(
        enrichment_row(
            delta_payload={
                "block_type": "episode-summary",
                "content": "고죠가 영역 전개를 처음으로 사용한다",
                "entity_refs": ["42:character:gojo-satoru"],
            }
        )
    )

    (row,) = store.enrichment_queue(_ANIME)

    assert row.candidate_content == "고죠가 영역 전개를 처음으로 사용한다"
    assert row.candidate_payload["block_type"] == "episode-summary"  # 승격 시 append되는 형태 그대로.
    assert row.entity_refs == ["42:character:gojo-satoru"]


def test_the_confidence_arrives_next_to_the_threshold_it_was_judged_against() -> None:
    """임계값은 잡 설정 스냅샷이라 후보마다 다를 수 있다 — 옆에 없으면 신뢰도를 읽을 수 없다."""
    store, _ = make_contract_store()
    store.put_enrichment(enrichment_row(confidence_score=0.72, t_snapshot=0.85))

    (row,) = store.enrichment_queue(_ANIME)

    assert (row.confidence_score, row.threshold_t) == (0.72, 0.85)
    assert row.condition_confidence is False  # 판정은 백킹 그대로 — 뷰가 다시 계산하지 않는다.


def test_a_failed_harness_condition_arrives_with_what_to_fix() -> None:
    """통과 여부만으로는 무엇을 고치라는 말인지 알 수 없다 — 지적이 곧 조치의 재료다."""
    store, _ = make_contract_store()
    store.put_enrichment(
        enrichment_row(
            condition_harness=False,
            harness_stop_reason="no_progress",
            harness_findings=[
                {
                    "criterion": "spoiler_scope",
                    "target": "card-1",
                    "reason": "미래 회차 언급",
                    "evidence_line": 48,
                }
            ],
        )
    )

    (row,) = store.enrichment_queue(_ANIME)

    assert row.harness_stop_reason == "no_progress"
    assert [f["criterion"] for f in row.harness_findings] == ["spoiler_scope"]


def test_the_grounding_evidence_is_carried_as_line_anchors_only() -> None:
    """원문 비저장 — 근거는 줄 번호까지다(어드민은 그 번호로 자막 소스를 연다)."""
    store, _ = make_contract_store()
    store.put_enrichment(enrichment_row(line_anchors=[12, 48]))

    (row,) = store.enrichment_queue(_ANIME)

    assert row.citation_lines == [12, 48]


def test_an_episode_without_a_stored_title_has_no_target_label() -> None:
    """회차명 미확보는 미확보다 — 빈 제목을 지어내면 화면이 「제목 없음」을 사실처럼 그린다."""
    store, _ = make_contract_store()
    store.put_enrichment(enrichment_row())

    (row,) = store.enrichment_queue(_ANIME)

    assert row.target_label is None


def test_the_content_columns_do_not_change_the_queue_row_count() -> None:
    """추가형 — 미통과·비차단분만이라는 모수가 그대로여야 한다."""
    store, _ = make_contract_store()
    store.put_enrichment(enrichment_row(candidate_id=uuid.UUID(int=1), status="pending_human"))
    store.put_enrichment(enrichment_row(candidate_id=uuid.UUID(int=2), status="auto_promoted"))
    store.put_enrichment(enrichment_row(candidate_id=uuid.UUID(int=3), status="rejected"))

    rows = store.enrichment_queue(_ANIME)

    assert [r.candidate_id for r in rows] == [uuid.UUID(int=1)]


def test_a_candidate_whose_structure_lost_its_body_reports_an_empty_body() -> None:
    """구조 결손은 빈 본문으로 드러난다 — 열이 아예 없으면 결손이 화면에서 사라진다."""
    store, _ = make_contract_store()
    store.put_enrichment(enrichment_row(delta_payload={"block_type": "episode-summary"}))

    (row,) = store.enrichment_queue(_ANIME)

    assert row.candidate_content == ""
    assert row.entity_refs == []


# ── `-m pg` 라이브 적합성 ─────────────────────────────────────────────
_DSN = os.environ.get("YRIS_TEST_PG_DSN")


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    from tests.support.pg_fixtures import DROP_TABLES, MIGRATION_FILES

    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        cur.execute("DROP SCHEMA IF EXISTS contract CASCADE;")
        cur.execute(f"DROP TABLE IF EXISTS {', '.join(DROP_TABLES)} CASCADE;")
        for name in MIGRATION_FILES:
            cur.execute((_MIGRATIONS / name).read_text(encoding="utf-8"))
    yield conn
    conn.close()


def _insert_candidate(cur, *, candidate_id: str, state: str = "pending_human", **overrides) -> None:
    values = {
        "episode_ordinal": 5,
        "block_type": "episode-summary",
        "delta_payload": '{"block_type":"episode-summary","content":"고죠가 영역 전개를 처음으로 사용한다",'
        '"entity_refs":["42:character:gojo-satoru"]}',
        "line_anchors": [12, 48],
        "confidence_score": 0.72,
        "condition_harness": False,
        "harness_stop_reason": "no_progress",
        "harness_findings": '[{"criterion":"spoiler_scope","target":"card-1","evidence_line":48}]',
        "t_snapshot": 0.85,
    }
    values.update(overrides)
    cur.execute(
        "INSERT INTO enrichment_candidate(candidate_id, anime_id, episode_ordinal, block_type,"
        " delta_payload, state, line_anchors, confidence_score, condition_line_cite,"
        " condition_confidence, condition_no_forward_bleed, condition_harness,"
        " condition_no_new_entity, harness_stop_reason, harness_findings, t_snapshot)"
        " VALUES (%s, 42, %s, %s, %s::jsonb, %s, %s, %s, true, false, true, %s, true, %s,"
        " %s::jsonb, %s);",
        (
            candidate_id,
            values["episode_ordinal"],
            values["block_type"],
            values["delta_payload"],
            state,
            values["line_anchors"],
            values["confidence_score"],
            values["condition_harness"],
            values["harness_stop_reason"],
            values["harness_findings"],
            values["t_snapshot"],
        ),
    )


@pytest.mark.pg
def test_sql_enrichment_queue_carries_the_body_evidence_and_threshold(pg_conn) -> None:
    cid = "00000000-0000-0000-0000-000000000113"
    with pg_conn.cursor() as cur:
        _insert_candidate(cur, candidate_id=cid)
        cur.execute(
            "SELECT candidate_content, candidate_payload, citation_lines, entity_refs, threshold_t,"
            " harness_stop_reason, harness_findings FROM contract.v_enrichment_queue"
            " WHERE candidate_id = %s;",
            (cid,),
        )
        content, payload, lines, refs, threshold, stop_reason, findings = cur.fetchone()
    assert content == "고죠가 영역 전개를 처음으로 사용한다"
    assert payload["entity_refs"] == ["42:character:gojo-satoru"]
    assert lines == [12, 48]
    assert refs == ["42:character:gojo-satoru"]
    assert float(threshold) == 0.85
    assert stop_reason == "no_progress"
    assert findings[0]["criterion"] == "spoiler_scope"


@pytest.mark.pg
def test_sql_target_label_prefers_the_korean_episode_title_and_stays_null_when_unknown(pg_conn) -> None:
    labeled = "00000000-0000-0000-0000-00000000a113"
    unlabeled = "00000000-0000-0000-0000-00000000b113"
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO anime_meta_episode(anime_id, episode_ordinal, episode_title_en,"
            " episode_title_en_provenance, episode_title_ko, episode_title_ko_provenance)"
            " VALUES (42, 5, 'Domain Expansion', 'collected', '영역 전개', 'collected'),"
            " (42, 6, 'Hidden Inventory', 'collected', NULL, NULL);"
        )
        _insert_candidate(cur, candidate_id=labeled, episode_ordinal=5)
        _insert_candidate(cur, candidate_id=unlabeled, episode_ordinal=9)
        cur.execute(
            "SELECT candidate_id::text, target_label FROM contract.v_enrichment_queue"
            " WHERE anime_id = 42 ORDER BY candidate_id;"
        )
        labels = dict(cur.fetchall())
    assert labels[labeled] == "영역 전개"  # KO 우선.
    assert labels[unlabeled] is None  # 회차 메타 자체가 없다 — 미확보는 미확보.


@pytest.mark.pg
def test_sql_target_label_falls_back_to_the_english_title(pg_conn) -> None:
    cid = "00000000-0000-0000-0000-00000000c113"
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO anime_meta_episode(anime_id, episode_ordinal, episode_title_en,"
            " episode_title_en_provenance) VALUES (42, 6, 'Hidden Inventory', 'collected');"
        )
        _insert_candidate(cur, candidate_id=cid, episode_ordinal=6)
        cur.execute(
            "SELECT target_label FROM contract.v_enrichment_queue WHERE candidate_id = %s;", (cid,)
        )
        (label,) = cur.fetchone()
    assert label == "Hidden Inventory"


@pytest.mark.pg
def test_sql_a_candidate_without_a_body_key_reports_an_empty_body(pg_conn) -> None:
    cid = "00000000-0000-0000-0000-00000000d113"
    with pg_conn.cursor() as cur:
        _insert_candidate(cur, candidate_id=cid, delta_payload='{"block_type":"episode-summary"}')
        cur.execute(
            "SELECT candidate_content, entity_refs FROM contract.v_enrichment_queue"
            " WHERE candidate_id = %s;",
            (cid,),
        )
        content, refs = cur.fetchone()
    assert content == ""  # 결손은 빈 본문으로 드러난다(NULL로 접지 않는다).
    assert refs == []


@pytest.mark.pg
def test_the_production_adapter_returns_the_content_columns_as_the_twin_does(pg_conn) -> None:
    """프로덕션이 실제로 부르는 경로 — 뷰에 열이 서도 어댑터가 안 읽으면 화면은 그대로 빈자리다.

    결정적 기판(인메모리 쌍둥이)과 **같은 모양의 행**이 돌아와야 두 구현이 갈리지 않는다.
    """
    from contracts.store_pg import PostgresContractStore
    from pipeline.store_pg_base import PgDatabase

    cid = "00000000-0000-0000-0000-000000011113"
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO anime_meta_episode(anime_id, episode_ordinal, episode_title_ko,"
            " episode_title_ko_provenance) VALUES (42, 5, '영역 전개', 'collected');"
        )
        _insert_candidate(cur, candidate_id=cid)
    database = PgDatabase(dsn=_DSN)
    try:
        (row,) = PostgresContractStore(database).enrichment_queue(42)
    finally:
        database.close()

    assert row.candidate_content == "고죠가 영역 전개를 처음으로 사용한다"
    assert row.candidate_payload["block_type"] == "episode-summary"
    assert row.citation_lines == [12, 48]
    assert row.entity_refs == ["42:character:gojo-satoru"]
    assert row.threshold_t == 0.85
    assert row.harness_stop_reason == "no_progress"
    assert [f["criterion"] for f in row.harness_findings] == ["spoiler_scope"]
    assert row.target_label == "영역 전개"


@pytest.mark.pg
def test_sql_the_content_columns_do_not_widen_the_queue(pg_conn) -> None:
    """추가형 — 자동 승격·자동 반려분은 여전히 큐 밖이다."""
    pending = "00000000-0000-0000-0000-00000000e113"
    with pg_conn.cursor() as cur:
        _insert_candidate(cur, candidate_id=pending)
        _insert_candidate(
            cur, candidate_id="00000000-0000-0000-0000-00000000f113", state="auto_promoted"
        )
        _insert_candidate(
            cur, candidate_id="00000000-0000-0000-0000-000000010113", state="rejected"
        )
        cur.execute(
            "SELECT candidate_id::text FROM contract.v_enrichment_queue WHERE anime_id = 42;"
        )
        rows = [r[0] for r in cur.fetchall()]
    assert rows == [pending]
