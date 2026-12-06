"""`-m pg` 적합성 — 계약 스키마 DDL이 실 PostgreSQL에 적용되고 뷰/함수가 계약대로 동작하는지.

YRIS_TEST_PG_DSN 미설정 시 전량 skip. **라이브 검증 완료**(PostgreSQL 16.14 — 오케스트레이터 상시
컨테이너): 뷰 6종 + 함수 3종 적용 · promote_views 왕복·전체 원자 중복 거부(결함 3) · enqueue 왕복·
형태 검증 RAISE(결함 2) · SECURITY DEFINER admin 롤 실행(결함 1) · confirm_quarantine_hold(결함 4) ·
v_job_status stage_agg CTE 집계·degenerate 센티넬. 전 9건 통과.
"""

from __future__ import annotations

import os
import pathlib

import pytest

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    from tests.support.pg_fixtures import DROP_TABLES, MIGRATION_FILES

    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        # 테스트 간 자기 격리: 계약 스키마 + 정본 소유 테이블 + probe 롤을 전부 초기화하고 재적용한다.
        # CREATE TABLE IF NOT EXISTS라 DROP 없이 재적용하면 잔존 행이 남아 다음 테스트가 pkey 충돌한다
        # (세션 스코프 상태 누수 교정). 스키마 먼저 CASCADE로 뷰/함수 제거 → 그 위 테이블·롤 제거 순서.
        cur.execute("DROP SCHEMA IF EXISTS contract CASCADE;")
        cur.execute("DROP ROLE IF EXISTS yris_admin_api_probe;")  # 함수 grant 제거 후라 안전
        cur.execute(f"DROP TABLE IF EXISTS {', '.join(DROP_TABLES)} CASCADE;")
        # 정본 마이그레이션을 순번대로 적용(로컬 BACKING_DDL 제거 — 마커 #6). 계약 뷰가 실 테이블 위에
        # 얹히고 fail-closed 게이트(0016 gate1/2_passed DEFAULT false)가 그대로 적용된다.
        for name in MIGRATION_FILES:
            cur.execute((_MIGRATIONS / name).read_text(encoding="utf-8"))
    yield conn
    conn.close()


def test_contract_views_and_functions_exist_after_migration(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT table_name FROM information_schema.views"
            " WHERE table_schema = 'contract' ORDER BY table_name;"
        )
        views = {r[0] for r in cur.fetchall()}
    assert views == {
        "v_job_status", "v_review_queue", "v_enrichment_queue", "v_promotion_queue",
        "v_anime_meta",
        # 성격이 매핑 테이블인 표면 3종(0114·0115·0116) — 등재 전체·소스 매핑 상태 전체·링크 전량.
        # 셋 다 대기 목록이 아니라 이름에서 queue를 뗐고, 종전 큐 뷰는 같은 커밋에서 내렸다.
        "v_glossary", "v_song_link", "v_source_mapping",
        # — 자문·의심 읽기 표면 2종(0060).
        "v_entity_suspicion_queue", "v_semantic_review_queue",
        # 자막 부재 확인 큐 + 파생 신호 표면(0072).
        "v_subtitle_absence_queue", "v_subtitle_derive_signal",
        # 활성 억제 목록(0079) — 어드민의 억제 표시와 서빙 정리 패스가 같은 모수를 본다.
        "v_view_suppression",
        # 곡 검수(자산 + 카탈로그 미해석 줄)·요약 폐기 갈래(0091) — 쓰기 경로만 있고 읽을 곳이
        # 없던 두 자리.
        "v_song_review_queue", "v_summary_isolation",
        # 자막 매핑 상태 전체(0093) — 붙은 매핑을 볼 표면이 계약에 없던 자리. 종전 미해소 큐 뷰는
        # 이 표면이 모수를 흡수한 뒤 0108이 내렸다(같은 사실을 두 표면이 내면 건수가 갈린다).
        "v_subtitle_mapping",
        # 어드민 표면 일괄(0100) — 저장은 돼 있는데 읽을 곳이 없던 세 자리: 수기 사전 등재 현황 ·
        # 명령 활동 기록(적재·소화·취소) · 등록 설정과 그 행위자.
        "v_glossary_manual_term", "v_admin_activity", "v_onboarding_registration",
        # 정본 표기·문체 관측(0105) — 산출되고도 적을 자리가 없어 사라지던 참고 신호.
        "v_canon_review_queue",
        # 뷰 판 목록(0110) — 되돌리기가 대상 판을 명시로 받으므로 그 번호를 고를 표면이 필요하다.
        "v_view_versions",
        # 뷰 상태 전이 이력(0112) — 명령 장부에 남지 않는 파이프라인 자동 전이가 어드민 활동
        # 화면에서 통째로 빈 자리였다.
        "v_view_transition",
        # 작품 단위 실행 진행 요약(0125) — 요청 구간 합성·진행 총합·증분 프리필·최신 잡을 행
        # 하나로 담는 어드민 렌더 표면(화면별 클라이언트 집계의 산식 분기 차단).
        "v_anime_job_progress",
        # 작품의 시즌 구성(0129) — 「몇 시즌까지 있고 각 시즌은 몇 화까지인가」를 볼 자리가 계약에
        # 없어 어드민이 raw 회차 축을 훑어야 했다. 모수는 파이프라인이 처리한 회차다.
        "v_anime_season_axis",
        # 카드별 값 교정 지목(0131) — 뷰 본문에 접기 키를 실을 수 없어(FE 계약이 미선언
        # 필드를 거부한다) 어드민 표면으로 따로 낸다. 행 하나 = 검수 화면 카드 하나.
        "v_review_card_target",
        # 챗봇 전용 근거 뷰 3종(0184, FDH-254) — 활성 delta 청크·글로서리·작품 제목. 소비자는
        # `yris-chatbot-api`이고 `chatbot_api` 계정에는 이 셋만 부여한다.
        "v_recall_chunk", "v_recall_glossary", "v_recall_anime",
        # 어드민 사실 목록 — 필드 규칙(0201) · 사실·사용처·근거·다시 만들어질 뷰(0203).
        # 어드민 계정에만 부여한다.
        "v_delta_field_rule",
        "v_delta_fact", "v_delta_fact_view_use", "v_delta_fact_evidence", "v_view_rebuild_pending",
        # 회차별 줄거리 원천(0207, FDH-135) — 회차 축 + 판정. 어드민 회차 목록이 정해진 회차를 잠그고
        # 수집 전 회차만 자막 지정을 받는 재료다(판정 규칙은 어드민이 다시 계산하지 않는다).
        "v_episode_plot_basis",
        # 공개 회차 교정(0211) — 이름 줄·변경 기록·사람 확인 대기로 붙든 기록. 어드민 계정에만 부여한다.
        "v_name_reveal", "v_name_reveal_change", "v_name_reveal_hold",
        # 등장인물 정체 검수(0215, FDH-355) — 인물 엔티티 1행 · 출연 목록 1행. 어드민 계정에만 부여한다.
        "v_character_identity", "v_character_cast",
    }


def test_promote_views_approves_validated_view_round_trip(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO materialized_view(anime_id, boundary_n, lang, block_type, status, input_hash)"
            " VALUES (42, 1, 'ko', 'episode-summary', 'validated', 'h1');"
        )
        # 원어(EN) 형제 — ko 승인의 동반 가드(0156)가 원어 승인 계열을 요구한다.
        cur.execute(
            "INSERT INTO materialized_view(anime_id, boundary_n, lang, block_type, status, input_hash)"
            " VALUES (42, 1, 'en', 'episode-summary', 'approved', 'h1-src');"
        )
        cur.execute(
            "SELECT * FROM contract.promote_views("
            " %s::jsonb, 'approved', '김검수', NULL);",
            ('[{"anime_id":42,"boundary_n":1,"lang":"ko","block_type":"episode-summary"}]',),
        )
        transitioned = cur.fetchall()
        cur.execute("SELECT status FROM materialized_view WHERE anime_id = 42 AND lang = 'ko';")
        status = cur.fetchone()[0]
    assert len(transitioned) == 1
    assert status == "approved"


def test_promote_views_soft_hides_a_demoted_view_that_still_has_a_published_item(pg_conn) -> None:
    # 재물질화가 행을 draft로 내려도 게시본은 서빙 중이다 — 게시 시각이 남은 draft는 내릴 수 있어야 한다.
    keys = '[{"anime_id":42,"boundary_n":1,"lang":"ko","block_type":"episode-summary"}]'
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO materialized_view(anime_id, boundary_n, lang, block_type, status, input_hash,"
            " published_at) VALUES (42, 1, 'ko', 'episode-summary', 'draft', 'h2', now());"
        )
        cur.execute("SELECT * FROM contract.promote_views(%s::jsonb, 'hidden', '김검수', NULL);", (keys,))
        transitioned = cur.fetchall()
        cur.execute("SELECT status FROM materialized_view WHERE anime_id = 42;")
        status = cur.fetchone()[0]
    assert len(transitioned) == 1
    assert status == "hidden"


def test_promote_views_refuses_soft_hide_for_a_never_published_draft(pg_conn) -> None:
    # 내릴 게시본이 없는 draft까지 열면 그 뷰가 내림 표시만 붙은 채 재검수 흐름에서 사라진다.
    keys = '[{"anime_id":42,"boundary_n":2,"lang":"ko","block_type":"episode-summary"}]'
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO materialized_view(anime_id, boundary_n, lang, block_type, status, input_hash)"
            " VALUES (42, 2, 'ko', 'episode-summary', 'draft', 'h1');"
        )
        cur.execute("SELECT * FROM contract.promote_views(%s::jsonb, 'hidden', '김검수', NULL);", (keys,))
        transitioned = cur.fetchall()
        cur.execute("SELECT status FROM materialized_view WHERE anime_id = 42 AND boundary_n = 2;")
        status = cur.fetchone()[0]
    assert transitioned == []
    assert status == "draft"


def test_enqueue_review_command_inserts_and_returns_uuid(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.enqueue_review_command("
            " 'retranslate',"
            " %s::jsonb, NULL, '오역', '김검수');",
            ('{"anime_id":42,"boundary_n":1,"lang":"ko","block_type":"episode-summary"}',),
        )
        command_id = cur.fetchone()[0]
        cur.execute("SELECT command_type, anime_id FROM review_command WHERE command_id = %s;", (command_id,))
        row = cur.fetchone()
    assert command_id is not None
    assert row == ("retranslate", 42)


# ── 오케스트레이터 확정 결함 1~4의 라이브 적합성(DSN 주입 시) ──────────
def test_admin_role_executes_write_functions_without_raw_grant(pg_conn) -> None:
    # 결함 1: SECURITY DEFINER — raw materialized_view·review_command GRANT 없는 롤이 함수만으로 쓰기 성공.
    with pg_conn.cursor() as cur:
        cur.execute("DROP ROLE IF EXISTS yris_admin_api_probe;")
        cur.execute("CREATE ROLE yris_admin_api_probe NOLOGIN;")
        cur.execute("GRANT USAGE ON SCHEMA contract TO yris_admin_api_probe;")
        cur.execute(
            "GRANT EXECUTE ON FUNCTION contract.enqueue_review_command(TEXT, JSONB, JSONB, TEXT, TEXT, TEXT)"
            " TO yris_admin_api_probe;"
        )
        # raw review_command 은 GRANT하지 않는다 — INVOKER면 permission denied, DEFINER면 성공.
        cur.execute("SET ROLE yris_admin_api_probe;")
        cur.execute(
            "SELECT contract.enqueue_review_command('retranslate', %s::jsonb, NULL, NULL, '김검수');",
            ('{"anime_id":42,"boundary_n":1,"lang":"ko","block_type":"episode-summary"}',),
        )
        cmd = cur.fetchone()[0]
        cur.execute("RESET ROLE;")
        cur.execute("SELECT count(*) FROM review_command WHERE command_id = %s;", (cmd,))
        inserted = cur.fetchone()[0]
    assert inserted == 1  # DEFINER 권한으로 본문 INSERT 성공.


def test_duplicate_view_keys_yield_empty_via_batch_recheck(pg_conn) -> None:
    # 결함 3: 중복 4튜플 → 전이 수 재검 불일치 → 전량 롤백(빈 배열), 부분 승인 0.
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO materialized_view(anime_id, boundary_n, lang, block_type, status, input_hash)"
            " VALUES (42, 1, 'ko', 'episode-summary', 'validated', 'h1');"
        )
        dup = '[{"anime_id":42,"boundary_n":1,"lang":"ko","block_type":"episode-summary"},' \
              '{"anime_id":42,"boundary_n":1,"lang":"ko","block_type":"episode-summary"}]'
        cur.execute("SELECT * FROM contract.promote_views(%s::jsonb, 'approved', '김검수', NULL);", (dup,))
        transitioned = cur.fetchall()
        cur.execute("SELECT status FROM materialized_view WHERE anime_id = 42;")
        status = cur.fetchone()[0]
    assert transitioned == []  # 빈 배열(전량 실패).
    assert status == "validated"  # 부분 승인 0.


def test_enqueue_rejects_malformed_shape_at_sql(pg_conn) -> None:
    # 결함 2: SQL enqueue가 형태 위반을 RAISE(INSERT 0) — glossary_correct display_ko 결손.
    import psycopg

    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        cur.execute(
            "SELECT contract.enqueue_review_command('glossary_correct', %s::jsonb, NULL, NULL, '김검수');",
            ('{"entity_id":"jjk:gojo","lang":"ko"}',),  # correction {display_ko} 결손.
        )


def test_confirm_quarantine_hold_records_confirmer_without_transition(pg_conn) -> None:
    # 결함 4: 검역 유지 확인 — 검역 뷰에 확인자·시각 기록, 상태 전이 없음. 비검역 뷰는 0행.
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO materialized_view(anime_id, boundary_n, lang, block_type, status, input_hash,"
            " signal_forward_bleed) VALUES (42, 1, 'ko', 'episode-summary', 'draft', 'h1', true);"
        )
        cur.execute(
            "SELECT * FROM contract.confirm_quarantine_hold(%s::jsonb, '박검수');",
            ('[{"anime_id":42,"boundary_n":1,"lang":"ko","block_type":"episode-summary"}]',),
        )
        confirmed = cur.fetchall()
        cur.execute(
            "SELECT status, quarantine_confirmed_by FROM materialized_view WHERE anime_id = 42;"
        )
        status, confirmer = cur.fetchone()
    assert len(confirmed) == 1
    assert status == "draft"  # 상태 전이 없음(격리 유지).
    assert confirmer == "박검수"  # 행위자 축은 어드민 이름이다(해석 조인 없이 그대로 렌더).


def test_job_status_view_aggregates_stage_states_and_current_stage(pg_conn) -> None:
    # v_job_status stage_agg CTE 라이브 검증(가장 복잡한 SQL) — __stage__ 판정 행 우선·current_stage 파생.
    jid = "00000000-0000-0000-0000-000000000abc"
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO pipeline_job(job_id, anime_id, job_type, status, created_at, updated_at)"
            " VALUES (%s, 42, 'onboarding', 'running', now(), now());",
            (jid,),
        )
        cur.execute(
            "INSERT INTO pipeline_step_state(job_id, anime_id, node, unit_key, status, updated_at,"
            " isolated_count) VALUES (%s, 42, 'collect', 'collect:episode:n=1', 'done', now(), 0),"
            " (%s, 42, 'collect', '__stage__', 'done', now(), 2);",
            (jid, jid),
        )
        cur.execute(
            "SELECT job_type, current_stage, stage_states FROM contract.v_job_status WHERE anime_id = 42;"
        )
        job_type, current_stage, stage_states = cur.fetchone()
    assert job_type == "onboarding"
    assert current_stage == "mapping_validate"  # collect done → 첫 non-done 단계.
    # __stage__ 판정 행이 status·격리 수를 덮어써도 단위 수는 단위 행에서 센다(판정 행엔 없는 축).
    assert stage_states["collect"] == {
        "status": "done",
        "isolated_count": 2,
        "unit_count": 1,
        "succeeded_count": 1,
    }
    assert stage_states["materialize"] == {
        "status": "pending",
        "isolated_count": 0,
        "unit_count": 0,
        "succeeded_count": 0,
    }


def test_job_status_view_exposes_degenerate_null_job_type_as_invalid(pg_conn) -> None:
    # degenerate 행(job_type=NULL failed) → read-side 센티넬 'invalid', current_stage 무진입 → 'collect'.
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO pipeline_job(job_id, anime_id, job_type, status, created_at, updated_at)"
            " VALUES (gen_random_uuid(), 99, NULL, 'failed', now(), now());"
        )
        cur.execute("SELECT job_type, current_stage FROM contract.v_job_status WHERE anime_id = 99;")
        job_type, current_stage = cur.fetchone()
    assert job_type == "invalid"  # COALESCE 센티넬(NOT NULL 계약 유지).
    assert current_stage == "collect"  # 무진입 → 첫 단계(최소오독).


# ── 0033·0034 신규 표면의 라이브 적합성(케이스 27~30) ─────────────
def _seed_meta(cur) -> None:
    cur.execute(
        "INSERT INTO episode_axis(anime_id, episode_ordinal, source_revision)"
        " VALUES (42, 1, 'r1'), (42, 2, 'r1');"
    )
    cur.execute("INSERT INTO anime_meta(anime_id, title_romaji) VALUES (42, 'Jujutsu Kaisen');")
    cur.execute(
        "INSERT INTO anime_meta_episode(anime_id, episode_ordinal, episode_title_en,"
        " episode_title_en_provenance) VALUES (42, 1, 'Ep 1', 'collected'), (42, 2, 'Ep 2', 'collected');"
    )


def test_anime_meta_view_joins_show_axis_and_derives_ko_missing(pg_conn) -> None:
    # 케이스 27 — 대표 행 + 회차 행, 작품 축 조인. 순수 UNION이면 회차 행 타이틀이 NULL이 되고
    # title_ko_missing이 전 회차에서 참이 되어 KO 미확보 잔량이 회차 수만큼 부푼다(0026 노트).
    with pg_conn.cursor() as cur:
        _seed_meta(cur)
        cur.execute(
            "SELECT episode_ordinal, title_romaji, title_ko_missing FROM contract.v_anime_meta"
            " ORDER BY episode_ordinal NULLS FIRST;"
        )
        rows = cur.fetchall()
        cur.execute(
            "SELECT count(*) FROM contract.v_anime_meta"
            " WHERE episode_ordinal IS NULL AND title_ko_missing;"
        )
        remainder = cur.fetchone()[0]
    assert rows == [
        (None, "Jujutsu Kaisen", True),
        (1, "Jujutsu Kaisen", True),
        (2, "Jujutsu Kaisen", True),
    ]
    assert remainder == 1  # 작품 대표 행 필터 — 회차 수만큼 부풀지 않는다


def test_show_row_appears_for_anime_that_only_have_episode_rows(pg_conn) -> None:
    """작품 축 미수집 + 회차 행만 있어도 대표 행이 나온다 — 잔량 집계가 그 작품을 빠뜨리지 않는다.

    대표 행 모수를 `anime_meta`만으로 두면 수집 순서·부분 실패로 회차 축이 먼저 선 작품이 KO 미확보
    잔량(대표 행 필터)에서 통째로 사라진다 — 미확보가 0으로 보이는 방향의 오보.
    """
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO anime_meta_episode(anime_id, episode_ordinal, episode_title_en,"
            " episode_title_en_provenance) VALUES (77, 1, 'Ep 1', 'collected');"
        )
        cur.execute(
            "SELECT episode_ordinal, title_ko_missing FROM contract.v_anime_meta"
            " WHERE anime_id = 77 ORDER BY episode_ordinal NULLS FIRST;"
        )
        rows = cur.fetchall()
    assert rows == [(None, True), (1, True)]


def test_correct_anime_meta_updates_immediately_with_manual_provenance_and_marker(pg_conn) -> None:
    # 케이스 28 — 즉시 UPDATE + provenance='manual' + 교정 마커(파급은 다음 증분 잡).
    with pg_conn.cursor() as cur:
        _seed_meta(cur)
        cur.execute("SELECT contract.correct_anime_meta(42, 'title_ko', '주술회전', NULL, '김검수');")
        cur.execute(
            "SELECT title_ko, title_ko_provenance, correction_field, corrected_at IS NOT NULL"
            " FROM anime_meta WHERE anime_id = 42;"
        )
        show = cur.fetchone()
        cur.execute("SELECT contract.correct_anime_meta(42, 'episode_title_ko', '1화', 1, '김검수');")
        cur.execute(
            "SELECT episode_title_ko, episode_title_ko_provenance FROM anime_meta_episode"
            " WHERE anime_id = 42 AND episode_ordinal = 1;"
        )
        episode = cur.fetchone()
        cur.execute(
            "SELECT count(*) FROM contract.v_anime_meta"
            " WHERE episode_ordinal IS NULL AND title_ko_missing;"
        )
        remainder = cur.fetchone()[0]
    assert show == ("주술회전", "manual", "title_ko", True)
    assert episode == ("1화", "manual")
    assert remainder == 0  # 산출값이라 교정 즉시 해소(영속 마커였다면 잔량이 남는다)


@pytest.mark.parametrize(
    ("field", "value", "ordinal", "actor"),
    [
        ("title_ko", "   ", None, "김검수"),
        ("title_en", "x", None, "김검수"),
        ("episode_title_ko", "x", None, "김검수"),
        ("episode_title_ko", "x", 9, "김검수"),
        ("title_ko", "x", None, None),
        ("title_ko", "x", None, "   "),
    ],
    ids=["blank", "unknown-field", "no-ordinal", "outside-axis", "no-actor", "blank-actor"],
)
def test_correct_anime_meta_rejects_contract_violations_at_sql(
    pg_conn, field: str, value: str, ordinal: int | None, actor: str | None
) -> None:
    # 케이스 29 — 검증은 SQL 계약에 내장(코드 레이어 검증 병행이지 대체가 아니다).
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        _seed_meta(cur)
        with pytest.raises(psycopg.errors.RaiseException):
            cur.execute(
                "SELECT contract.correct_anime_meta(42, %s, %s, %s::integer, %s::text);",
                (field, value, ordinal, actor),
            )


def test_song_link_surface_reports_due_only_for_rows_holding_an_identifier(pg_conn) -> None:
    # 케이스 30 — verify_state 판정 모수는 식별자 보유 행만(0030 due 인덱스 술어와 같은 식).
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO song_link(link_id, anime_id, song_key, song_title, platform, external_id,"
            " url, status, last_verified_at, verify_due_at, verify_failed) VALUES"
            " (gen_random_uuid(), 42, 'op1', 'A', 'youtube', 'vid-a', 'u', 'candidate',"
            "  now() - interval '31 days', now() - interval '1 day', false),"
            " (gen_random_uuid(), 42, 'op1', 'A', 'spotify', 'trk-b', 'u', 'rejected',"
            "  now() - interval '31 days', now() - interval '1 day', true),"
            " (gen_random_uuid(), 42, 'ed1', 'B', 'spotify', NULL, NULL, 'manual_pending',"
            "  now() - interval '40 days', now() - interval '9 days', true),"
            " (gen_random_uuid(), 42, 'ed1', 'B', 'youtube', NULL, NULL, 'removed',"
            "  now() - interval '40 days', now() - interval '9 days', true);"
        )
        cur.execute(
            "SELECT song_key, platform, status, verify_state, url IS NULL"
            " FROM contract.v_song_link ORDER BY song_key, platform;"
        )
        rows = cur.fetchall()
    assert rows == [
        ("ed1", "spotify", "manual_pending", "ok", True),  # 확인할 URL 없음 — 준수 경보 아님
        ("ed1", "youtube", "removed", "ok", True),  # 죽음은 status가 표시
        ("op1", "spotify", "rejected", "failed", False),  # 기각 행도 식별자를 쥔 한 대상
        ("op1", "youtube", "candidate", "due", False),
    ]


def test_link_commands_enqueue_in_both_shapes_and_reject_malformed_ones(pg_conn) -> None:
    # 케이스 30 명령 형태분 — 후보 승인/수기 신규 두 형태 + 형태별 correction 규칙.
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO song_link(link_id, anime_id, song_key, song_title, platform, external_id,"
            " url, status, last_verified_at, verify_due_at) VALUES"
            " ('11111111-1111-1111-1111-111111111111', 42, 'op1', 'A', 'youtube', 'vid-a', 'u',"
            "  'candidate', now(), now() + interval '30 days');"
        )
        cur.execute(
            "SELECT contract.enqueue_review_command('song_link_confirm', %s::jsonb, NULL, NULL, '김검수');",
            ('{"link_id":"11111111-1111-1111-1111-111111111111"}',),
        )
        by_id = cur.fetchone()[0]
        cur.execute(
            "SELECT contract.enqueue_review_command('song_link_confirm', %s::jsonb, %s::jsonb,"
            " NULL, '김검수');",
            ('{"anime_id":42,"song_key":"ed1","platform":"spotify"}', '{"url":"https://x/t"}'),
        )
        manual = cur.fetchone()[0]
        cur.execute(
            "SELECT command_type, anime_id FROM review_command WHERE command_id IN (%s, %s)"
            " ORDER BY created_at;",
            (by_id, manual),
        )
        rows = cur.fetchall()
    assert rows == [("song_link_confirm", 42), ("song_link_confirm", 42)]

    # 수기 신규 url 결손 · 후보 승인에 correction 동반 — 둘 다 적재 시점 거부.
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        cur.execute(
            "SELECT contract.enqueue_review_command('song_link_confirm', %s::jsonb, NULL,"
            " NULL, '김검수');",
            ('{"anime_id":42,"song_key":"ed1","platform":"spotify"}',),
        )
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        cur.execute(
            "SELECT contract.enqueue_review_command('song_link_confirm', %s::jsonb, %s::jsonb,"
            " NULL, '김검수');",
            ('{"link_id":"11111111-1111-1111-1111-111111111111"}', '{"url":"https://x/t"}'),
        )


def test_source_mapping_surface_carries_resolved_and_pending_rows_in_one_table(pg_conn) -> None:
    # — 0115 뷰. 붙은 매핑도 실린다(정상 매핑된 작품에서 화면이 비지 않는다) — 갈래는 상태 값 한 축.
    # 자막 축(subs)은 키 형태가 달라 자기 표면이 전량을 싣는다(여기서 빠지는 것이 계약이다).
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO episode_source_mapping(anime_id, source_id, episode_ordinal, source_key,"
            " provenance, provenance_revision, marker) VALUES"
            " (42, 'tmdb', NULL, 's0e3', 'auto', 'r7', 'tmdb_mapping_unresolved'),"
            " (42, 'tmdb', 12, 's1e6', 'manual', 'r7', NULL),"
            " (42, 'subs', 3, 'S1' || chr(31) || 'ep3.srt', 'auto', 'r1', NULL);"
        )
        cur.execute(
            "SELECT anime_id, source, source_key, episode_ordinal, mapping_state,"
            " correction_channel, marker, source_revision, command_type"
            " FROM contract.v_source_mapping ORDER BY source_key;"
        )
        rows = cur.fetchall()
    assert rows == [
        (42, "tmdb", "s0e3", None, "review_required", None, "tmdb_mapping_unresolved", "r7",
         "source_mapping_correct"),
        (42, "tmdb", "s1e6", 12, "auto_mapped", "manual", None, "r7", "source_mapping_correct"),
    ]


def test_source_mapping_correct_enqueues_and_rejects_the_subtitle_shape(pg_conn) -> None:
    # — 확정 명령 형태 계약(자막 교정과 별개 유형: source_key 1값 · correction {ordinal}).
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.enqueue_review_command('source_mapping_correct', %s::jsonb,"
            " %s::jsonb, NULL, '김검수');",
            ('{"anime_id":42,"source":"tmdb","source_key":"s0e3"}', '{"ordinal":39}'),
        )
        assert cur.fetchone()[0] is not None
        cur.execute(
            "SELECT command_type, correction FROM review_command"
            " WHERE command_type = 'source_mapping_correct';"
        )
        assert cur.fetchall() == [("source_mapping_correct", {"ordinal": 39})]
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        cur.execute(  # 자막 형태(entry/file)로는 통과하지 않는다
            "SELECT contract.enqueue_review_command('source_mapping_correct', %s::jsonb,"
            " %s::jsonb, NULL, '김검수');",
            ('{"anime_id":42,"source":"tmdb","entry":"e","file":"f"}', '{"ordinal":39}'),
        )
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        cur.execute(  # correction 결손도 적재 시점 거부
            "SELECT contract.enqueue_review_command('source_mapping_correct', %s::jsonb,"
            " NULL, NULL, '김검수');",
            ('{"anime_id":42,"source":"tmdb","source_key":"s0e3"}',),
        )


def test_review_command_check_constraint_covers_the_full_type_vocabulary(pg_conn) -> None:
    # 0033·0043 ALTER — contracts.enums.COMMAND_TYPES와 같은 어휘(코드 레이어 검증 병행).
    psycopg = pytest.importorskip("psycopg")
    from contracts import enums

    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT pg_get_constraintdef(oid) FROM pg_constraint"
            " WHERE conname = 'review_command_command_type_ck';"
        )
        definition = cur.fetchone()[0]
    for command_type in enums.COMMAND_TYPES:
        assert f"'{command_type}'" in definition
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.CheckViolation):
        cur.execute(
            "INSERT INTO review_command(command_id, anime_id, command_type, target_key,"
            " actor_name, created_at) VALUES (gen_random_uuid(), 42, 'song_link_delete',"
            " '{}'::jsonb, 1, now());"
        )


def test_glossary_superseded_spelling_cannot_contain_the_current_one(pg_conn) -> None:
    # 0034 — 현 등재 표기가 폐용 목록에 남으면 gate②가 X→X 교체를 돈다(코드 레이어와 같은 규칙).
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.CheckViolation):
        cur.execute(
            "INSERT INTO glossary_entry(entity_id, anime_id, surface_en, is_person, provenance,"
            " match_stage, exposure_count, display_ko, superseded_display_ko)"
            " VALUES ('a:s', 42, 'Sukuna', true, 'manual', 'llm-judge', 3, '스쿠나',"
            " ARRAY['스쿠나']);"
        )
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO glossary_entry(entity_id, anime_id, surface_en, is_person, provenance,"
            " match_stage, exposure_count, display_ko, superseded_display_ko)"
            " VALUES ('a:s', 42, 'Sukuna', true, 'manual', 'llm-judge', 3, '료멘 스쿠나',"
            " ARRAY['스쿠나']) RETURNING superseded_display_ko;"
        )
        assert cur.fetchone()[0] == ["스쿠나"]
