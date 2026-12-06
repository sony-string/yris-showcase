"""마이그레이션 텍스트 정적 단정 — 쓰기 함수의 SECURITY DEFINER·형태 검증·전체 원자 재검·검역 확인.

이 세션엔 로컬 PG가 없어 DDL을 라이브 실행할 수 없으므로(store_pg.py 선례), 계약 표면의 **핵심 보안·
정합 속성이 DDL 텍스트에 존재**함을 정적으로 단정해 회귀를 막는다(오케스트레이터 확정 결함 1~4).
라이브 실제 동작은 test_pg_conformance.py(-m pg — DSN 주입 시).
"""

from __future__ import annotations

import pathlib

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_DDL = (_MIGRATIONS / "0023_publish_contract_schema.sql").read_text(encoding="utf-8")
# 소스 매핑 표면의 현 정의처(0043·0069·0093을 거쳐 0115가 매핑 상태 전체로 갈아 세웠다).
_SOURCE_MAPPING_DDL = (_MIGRATIONS / "0115_publish_contract_source_mapping.sql").read_text(
    encoding="utf-8"
)
# 확정 명령(`source_mapping_correct`)을 어휘에 편입하며 쓰기 계약 ②를 재정의한 파일 — 보안 속성
# 단정은 그 재정의를 계속 봐야 한다(뷰가 옮겨 간 것과 별개 축이다).
_SOURCE_COMMAND_DDL = (_MIGRATIONS / "0043_publish_source_mapping_queue.sql").read_text(
    encoding="utf-8"
)
# 쓰기 계약 ②는 `CREATE OR REPLACE`로 갈아 끼우므로 **가장 나중 정의가 실제로 도는 것**이다 —
# 어휘·형태 검증 단정은 그 최신 정의를 봐야 한다(옛 파일만 보면 이후 재정의의 누락을 못 잡는다).
# 0217(등장인물 결정 8종 — 회차 기준 나누기 2종 추가)이 유형 CHECK와 적재 함수를 함께 다시 세운다.
_LATEST_ENQUEUE_DDL = (_MIGRATIONS / "0217_publish_contract_character_split.sql").read_text(
    encoding="utf-8"
)
# 0072는 자막 부재 확인 표면(뷰 2종)의 정의처다 — 그 단정은 이 파일을 계속 봐야 한다.
_ABSENCE_DDL = (_MIGRATIONS / "0072_publish_contract_subtitle_absence_surface.sql").read_text(
    encoding="utf-8"
)
# 게시 억제 장부·해제 함수(0079)와 내림 전이·승격 큐 개정(0080).
_SUPPRESSION_DDL = (_MIGRATIONS / "0079_publish_view_suppression.sql").read_text(encoding="utf-8")
_HIDDEN_LEDGER_DDL = (_MIGRATIONS / "0080_publish_contract_hidden_suppression.sql").read_text(
    encoding="utf-8"
)
# 수기 곡 등재의 원천 자동 승격(0082 — 0050 함수 전문 교체).
_SONG_PROMOTION_DDL = (_MIGRATIONS / "0082_publish_contract_song_promotion.sql").read_text(
    encoding="utf-8"
)
# 부재 확인 큐 뷰도 같은 이유로 **가장 나중 정의**를 본다 — 0076이 진입 링크를 얹으며 갈아 끼운다.
_LATEST_ABSENCE_QUEUE_DDL = (
    _MIGRATIONS / "0076_publish_contract_absence_entry_link.sql"
).read_text(encoding="utf-8")
_SOURCE_ENTRY_DDL = (_MIGRATIONS / "0075_subtitle_source_entry.sql").read_text(encoding="utf-8")


def test_all_write_functions_are_security_definer_with_pinned_search_path() -> None:
    # 결함 1: 쓰기 함수 3종은 SECURITY DEFINER(admin이 raw GRANT 없이 실행) + search_path 고정(주입 방어).
    # 함수 속성 블록 정확 카운트(주석의 "SECURITY DEFINER" 언급과 구분).
    attr_block = "LANGUAGE plpgsql\nSECURITY DEFINER\nSET search_path = public, contract, pg_temp"
    assert _DDL.count(attr_block) == 3  # promote_views·enqueue_review_command·confirm_quarantine_hold
    # 읽기 뷰는 DEFINER 불요(SELECT GRANT) — 함수만.


def test_enqueue_validates_target_key_and_correction_shapes() -> None:
    # 결함 2: enqueue SQL이 형태 계약을 검증(contracts.enums와 의미 동등).
    assert "target_key 4튜플 필수" in _DDL
    assert "target_key.lang enum 위반" in _DDL
    assert "target_key.block_type enum 위반" in _DDL
    assert "glossary_correct target_key {entity_id,lang} 필수" in _DDL
    assert "glossary_correct correction {display_ko} 필수" in _DDL
    assert "mapping_correct target_key {anime_id,source,entry,file} 필수" in _DDL
    assert "mapping_correct correction {ordinal} 필수" in _DDL
    assert "correction을 갖지 않는다" in _DDL  # block_regen·soft_hide·retranslate·enrich_* NULL 강제
    assert "delta_correct correction 필수" in _DDL


def test_promote_views_rechecks_actual_transition_count_for_batch_atomicity() -> None:
    # 결함 3: pre-count만이 아니라 UPDATE 후 실제 전이 수 재검(중복·경합 부분 승인 차단).
    assert "batch_atomic_mismatch" in _DDL
    assert "transitioned_n <> requested" in _DDL
    assert "EXCEPTION WHEN SQLSTATE 'P0001'" in _DDL  # 서브트랜잭션 롤백 → 빈 배열.


def test_confirm_quarantine_hold_function_and_grant_exist() -> None:
    # 결함 4: 검역 유지 확인 함수 신설 + WHERE signal_forward_bleed(대상 아님 0행) + 전이 없음 + GRANT.
    assert "CREATE OR REPLACE FUNCTION contract.confirm_quarantine_hold(" in _DDL
    # 0023은 불변 장부라 원문 그대로다 — 행위자 축의 이름·타입 전환은 0096이 전문 재정의로 옮겼다.
    assert "quarantine_confirmed_by = actor_id, quarantine_confirmed_at = now_ts" in _DDL
    assert "AND mv.signal_forward_bleed " in _DDL  # 검역 뷰만
    assert "GRANT EXECUTE ON FUNCTION\n            contract.confirm_quarantine_hold(JSONB, BIGINT)" in _DDL


def test_no_status_transition_in_confirm_quarantine_hold() -> None:
    # 검역 유지 확인은 상태 전이 없음 — confirm 함수 본문에 status 컬럼 SET이 없어야.
    start = _DDL.index("FUNCTION contract.confirm_quarantine_hold(")
    end = _DDL.index("$$;", start)
    body = _DDL[start:end]
    assert "SET status" not in body  # 격리 유지(전이 없음).


# ── 0115 소스 매핑 표면 ─────────────────────────────────────
def test_source_mapping_view_reads_every_row_and_derives_the_state() -> None:
    # 해소분이 빠지면 정상 매핑된 작품에서 화면이 통째로 빈다 — 갈래는 술어가 아니라 상태 값이다.
    assert "CREATE OR REPLACE VIEW contract.v_source_mapping AS" in _SOURCE_MAPPING_DDL
    assert "AS mapping_state" in _SOURCE_MAPPING_DDL
    assert "WHERE esm.episode_ordinal IS NULL" not in _SOURCE_MAPPING_DDL
    # 종전 이름을 남기지 않는다 — 같은 사실을 두 표면이 내면 「미처리 건수」가 표면마다 갈린다.
    assert "DROP VIEW IF EXISTS contract.v_source_mapping_queue;" in _SOURCE_MAPPING_DDL


def test_source_mapping_view_does_not_touch_the_subtitle_contract() -> None:
    """자막 계약 불변: 이 파일은 자막 축의 백킹을 읽지도 고치지도 않고, 그 축의 행도 싣지 않는다.

    경위 주석에는 자막 표 이름이 나오므로 **DDL 문장 형태**로 단정한다(주석 언급과 구분).
    """
    assert "FROM subtitle_mapping_issue" not in _SOURCE_MAPPING_DDL
    assert "ALTER TABLE subtitle_mapping_issue" not in _SOURCE_MAPPING_DDL
    assert "WHERE esm.source_id <> 'subs';" in _SOURCE_MAPPING_DDL


def test_enqueue_redefinition_keeps_every_earlier_command_shape_check() -> None:
    # `CREATE OR REPLACE`로 0033 정의를 교체하므로 **기존 형태 검증이 전부 남아 있어야** 한다 —
    # 하나라도 누락되면 그 유형의 형태 위반이 적재 시점 검증을 통째로 우회한다.
    for phrase in (
        "target_key 4튜플 필수",
        "target_key.lang enum 위반",
        "target_key.block_type enum 위반",
        "glossary_correct target_key {entity_id,lang} 필수",
        "glossary_correct correction {display_ko} 필수",
        "mapping_correct target_key {anime_id,source,entry,file} 필수",
        "song_link_confirm target_key.platform enum 위반",
        "song_link_confirm(후보 승인)은 correction을 갖지 않는다",
        "song_link_confirm(수기 신규) correction {url} 필수",
        "song_link_reject target_key {link_id} 필수",
        "delta_correct correction 필수",
        "source_mapping_correct target_key {anime_id,source,source_key} 필수",
        "'mapping_correct', 'source_mapping_correct'",  # correction {ordinal} 공유
    ):
        assert phrase in _LATEST_ENQUEUE_DDL
    # 신규 유형분 — 확정 대상이 파일이 아니라 회차다.
    assert "subtitle_absence_confirm target_key " in _LATEST_ENQUEUE_DDL
    assert "{anime_id,source,episode_ordinal} 필수" in _LATEST_ENQUEUE_DDL


def test_absence_confirm_carries_no_correction_payload() -> None:
    # 값을 고치는 명령이 아니라 상태를 승인하는 명령이라 correction이 있으면 계약 위반이다 —
    # correction 금지 목록에 들어 있지 않으면 임의 페이로드가 그대로 적재된다.
    start = _LATEST_ENQUEUE_DDL.index("ELSIF command_type IN ('block_regen', 'soft_hide'")
    end = _LATEST_ENQUEUE_DDL.index("THEN", start)
    assert "'subtitle_absence_confirm'" in _LATEST_ENQUEUE_DDL[start:end]


def test_enqueue_redefinition_keeps_the_definer_and_pinned_search_path() -> None:
    # 재정의가 보안 속성을 떨어뜨리면 admin-api가 raw GRANT 없이 쓰기 계약을 못 쓴다(또는 주입 노출).
    attr_block = "LANGUAGE plpgsql\nSECURITY DEFINER\nSET search_path = public, contract, pg_temp"
    assert _SOURCE_COMMAND_DDL.count(attr_block) == 1
    # 0217은 적재·취소 두 계약 함수를 함께 다시 세운다 — 둘 다 보안 속성을 지켜야 한다.
    assert _LATEST_ENQUEUE_DDL.count(attr_block) == 2


def test_command_type_constraint_lists_the_full_code_layer_vocabulary() -> None:
    # CHECK 어휘와 contracts.enums.COMMAND_TYPES가 갈리면 코드가 통과시킨 값이 INSERT에서 죽는다.
    from contracts import enums

    start = _LATEST_ENQUEUE_DDL.index("ADD CONSTRAINT review_command_command_type_ck")
    end = _LATEST_ENQUEUE_DDL.index(";", start)
    constraint = _LATEST_ENQUEUE_DDL[start:end]
    for command_type in enums.COMMAND_TYPES:
        assert f"'{command_type}'" in constraint
    assert constraint.count("'") == 2 * len(enums.COMMAND_TYPES)  # 여분 어휘 없음(양방향 일치)


# ── 0072 자막 부재 확인 표면 ──────────────────────────────────────────
def test_absence_queue_view_reads_only_unconfirmed_rows() -> None:
    # 확정분이 큐에 남으면 어드민이 이미 처리한 회차를 계속 보게 되고, 큐가 잔량을 거짓말한다.
    assert (
        "CREATE OR REPLACE VIEW contract.v_subtitle_absence_queue AS" in _LATEST_ABSENCE_QUEUE_DDL
    )
    assert "WHERE NOT sai.is_confirmed" in _LATEST_ABSENCE_QUEUE_DDL


def test_absence_queue_carries_the_source_entry_link_without_dropping_rows() -> None:
    """진입 링크는 LEFT 조인이다 — 대응이 없다고 확인 대기분이 사라지면 잡이 영영 안 풀린다."""
    assert "LEFT JOIN subtitle_source_entry sse" in _LATEST_ABSENCE_QUEUE_DDL
    assert "AS source_entry" in _LATEST_ABSENCE_QUEUE_DDL
    assert "AS source_entry_url" in _LATEST_ABSENCE_QUEUE_DDL
    # 링크 부재는 NULL이 아니라 빈 문자열이다(소비자 DTO가 문자열 자리로 읽는다).
    assert "COALESCE(sse.entry_url, '')" in _LATEST_ABSENCE_QUEUE_DDL


def test_absence_queue_replacement_keeps_the_original_columns_in_place() -> None:
    """CREATE OR REPLACE는 기존 컬럼의 이름·순서를 바꾸면 거부된다 — 새 컬럼은 끝에만 붙는다."""
    body = _LATEST_ABSENCE_QUEUE_DDL[
        _LATEST_ABSENCE_QUEUE_DDL.index("CREATE OR REPLACE VIEW contract.v_subtitle_absence_queue") :
    ]
    positions = [
        body.index(column)
        for column in (
            "sai.anime_id",
            "sai.source,",
            "sai.episode_ordinal",
            "sai.candidate_count",
            "sai.marker",
            "sai.is_confirmed",
            "AS source_entry",
            "AS source_entry_url",
        )
    ]
    assert positions == sorted(positions)


def test_source_entry_table_keys_on_the_same_entry_identifier_as_mapping_rows() -> None:
    """엔트리가 두 축으로 불리면 교정 명령의 키와 진입 링크의 키가 갈린다."""
    assert "PRIMARY KEY (anime_id, source, entry)" in _SOURCE_ENTRY_DDL
    # 0070은 불변 장부라 신규 연번에서 추가형으로 얹는다.
    assert "ADD COLUMN IF NOT EXISTS entry TEXT NOT NULL DEFAULT ''" in _SOURCE_ENTRY_DDL


def test_derive_signal_view_excludes_buffer_and_normal_episodes() -> None:
    # 「봐 둘 것이 있는 회차」의 목록이다 — 정상 회차·버퍼 회차가 섞이면 표면이 상태표가 된다.
    assert "CREATE OR REPLACE VIEW contract.v_subtitle_derive_signal AS" in _ABSENCE_DDL
    assert "WHERE NOT sds.is_buffer" in _ABSENCE_DDL
    assert "(sds.is_fallback OR sds.isolated OR sds.recall_signal)" in _ABSENCE_DDL


def test_absence_surface_does_not_touch_the_subtitle_mapping_queue_contract() -> None:
    # 부재 확인은 별도 표면·별도 명령이다(파일 단위 매핑 표면을 일반화하지 않는다) — 자막 매핑의
    # 백킹을 이 파일이 건드리지 않아야 소비자 DTO가 흔들리지 않는다.
    assert "FROM subtitle_mapping_issue" not in _ABSENCE_DDL
    assert "ALTER TABLE subtitle_mapping_issue" not in _ABSENCE_DDL


# ── 0079·0080 게시 억제 장부 ──────────────────────────────────────────
def test_suppression_ledger_keeps_at_most_one_active_row_per_view() -> None:
    # 활성 억제가 뷰당 둘이 되면 어느 스탬프가 참인지 알 수 없다 — 해제도 한쪽만 풀고 끝난다.
    assert "CREATE UNIQUE INDEX IF NOT EXISTS view_suppression_active" in _SUPPRESSION_DDL
    assert "ON view_suppression (anime_id, boundary_n, lang, block_type)" in _SUPPRESSION_DDL
    assert "WHERE released_at IS NULL" in _SUPPRESSION_DDL


def test_release_function_is_security_definer_with_pinned_search_path() -> None:
    # 해제도 쓰기 표면이다 — admin-api는 raw `view_suppression` GRANT가 없다.
    attr_block = "LANGUAGE plpgsql\nSECURITY DEFINER\nSET search_path = public, contract, pg_temp"
    assert _SUPPRESSION_DDL.count(attr_block) == 1
    assert "CREATE OR REPLACE FUNCTION contract.release_suppression(" in _SUPPRESSION_DDL
    assert "contract.release_suppression(JSONB, BIGINT, TEXT) TO yris_admin_api" in _SUPPRESSION_DDL


def test_release_only_touches_active_rows_so_history_survives() -> None:
    # 해제가 행을 지우면 「누가 언제 내렸나」가 사라진다 — 해제는 스탬프지 삭제가 아니다.
    start = _SUPPRESSION_DDL.index("FUNCTION contract.release_suppression(")
    body = _SUPPRESSION_DDL[start : _SUPPRESSION_DDL.index("$$;", start)]
    assert "DELETE FROM view_suppression" not in body
    assert "AND vs.released_at IS NULL" in body


def test_hidden_transition_records_the_suppression_in_the_same_statement() -> None:
    # 어드민은 이 어댑터를 거치지 않고 계약 함수를 직접 부른다 — 기록이 전이와 같은 문장에 없으면
    # 그 경로의 내림이 장부 없이 지나간다.
    assert "INSERT INTO view_suppression (" in _HIDDEN_LEDGER_DDL
    assert "WHERE target_status = 'hidden'" in _HIDDEN_LEDGER_DDL
    assert "ON CONFLICT DO NOTHING" in _HIDDEN_LEDGER_DDL  # 재내림이 최초 스탬프를 덮지 않는다


def test_promotion_queue_excludes_actively_suppressed_views() -> None:
    # 큐가 억제분을 내주면 재승인 한 번에 게시본이 도로 올라간다(승계 자동 승인도 같은 큐다).
    assert "CREATE OR REPLACE VIEW contract.v_promotion_queue AS" in _HIDDEN_LEDGER_DDL
    assert "FROM view_suppression vs" in _HIDDEN_LEDGER_DDL
    assert "AND vs.released_at IS NULL" in _HIDDEN_LEDGER_DDL


def test_hidden_ledger_redefinition_keeps_the_transition_guards() -> None:
    # 함수 전문 교체라 기존 가드가 하나라도 빠지면 그 전이의 조건이 통째로 사라진다.
    for phrase in (
        "batch_atomic_mismatch",
        "transitioned_n <> requested",
        "EXCEPTION WHEN SQLSTATE 'P0001'",
        "AND mv.signal_forward_bleed AND mv.gate1_passed AND mv.gate2_passed",
        "AND mv.status = 'validated' AND NOT mv.signal_forward_bleed",
    ):
        assert phrase in _HIDDEN_LEDGER_DDL


def test_hide_reaches_every_state_the_regeneration_path_walks_through() -> None:
    # 판정을 주는 값은 상태 이름이 아니라 게시 시각이다 — 재생성된 게시본은 draft·validated·approved를
    # 걸어 올라가는 동안에도 서빙되므로 그 세 칸 전부가 내림 대상이어야 한다.
    assert "OR (mv.status IN ('draft', 'validated', 'approved')" in _HIDDEN_LEDGER_DDL
    assert "AND mv.published_at IS NOT NULL)))" in _HIDDEN_LEDGER_DDL


def test_publish_marking_is_refused_while_a_suppression_is_active() -> None:
    # 큐를 읽은 뒤 내림이 끼어든 창에서 마킹만 통과하면 장부와 행 상태가 어긋난다(게시 상한도 함께).
    start = _HIDDEN_LEDGER_DDL.index("target_status = 'published' AND mv.status = 'approved'")
    end = _HIDDEN_LEDGER_DDL.index("OR (target_status = 'hidden'", start)
    guard = _HIDDEN_LEDGER_DDL[start:end]
    assert "NOT EXISTS (SELECT 1 FROM view_suppression vs" in guard
    assert "vs.released_at IS NULL" in guard


# ── 0082 수기 곡 등재의 원천 자동 승격 ────────────────────────────────
def test_song_registration_promotes_only_an_undeclared_source() -> None:
    # 승격은 선언이 없던 작품에만 — `wiki_catalog` 작품까지 덮으면 원천 축이 등재 한 번에 뒤집힌다.
    assert "UPDATE onboarding_config oc" in _SONG_PROMOTION_DDL
    assert "AND oc.music_source = 'none'" in _SONG_PROMOTION_DDL
    assert "SET music_source = 'manual'" in _SONG_PROMOTION_DDL


def test_song_registration_joins_the_music_block_without_duplicating_it() -> None:
    # 선택 집합의 중복은 등록 함수가 거부한다 — 두 번 넣으면 다음 재등록이 그 행을 못 고친다.
    assert "WHEN 'music-releases' = ANY(oc.block_selection) THEN oc.block_selection" in (
        _SONG_PROMOTION_DDL
    )
    assert "ELSE oc.block_selection || 'music-releases'::TEXT" in _SONG_PROMOTION_DDL


def test_song_registration_redefinition_keeps_every_value_check() -> None:
    # 함수 전문 교체라 곡명·종류·회차 범위 검증이 하나라도 빠지면 그 검증이 통째로 사라진다.
    for phrase in (
        "곡명이 비었다(계약 ⑥ 검증)",
        "곡 종류 어휘 밖: %(OP|ED|insert)",
        "회차 범위가 비었다(계약 ⑥ 검증)",
        "통산 회차는 1-기반이다",
        "구간의 끝이 시작보다 앞선다",
        "통산 회차 상한 초과",
    ):
        assert phrase in _SONG_PROMOTION_DDL


def test_latest_enqueue_spells_the_vertical_tab_as_a_hex_escape() -> None:
    # PG16은 E-문자열의 `\v`를 수직 탭이 아니라 글자 v로 읽는다(PG17부터 수직 탭) — 공백 집합에 `\v`를
    # 쓰면 운영(PG16)에서 사유 앞뒤의 v가 공백으로 잘린다. 버전과 상관없는 `\x0b`로 적는다(파이썬 거울과 같은
    # 집합).
    assert "\\v" not in _LATEST_ENQUEUE_DDL
    assert _LATEST_ENQUEUE_DDL.count("\\x0b") == 2
