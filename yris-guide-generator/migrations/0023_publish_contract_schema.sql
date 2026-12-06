-- 0023 · publish 소유 · contract 스키마(계약 뷰 6종 + 쓰기 함수 2종 + GRANT)
-- 어드민 연동 계약 표면(anti-corruption layer). admin-api 계정에 이 스키마만 GRANT,
-- raw 테이블 미GRANT. 컬럼·타입·null 여부·시그니처는 publish 스펙이 **계약으로 고정**하며,
-- 이 DDL이 그 문면을 구현한다. 가드 로직 단일 정본 = contracts/state_machine.py(파이썬↔SQL 정합).
--
-- ⚠️ 이 세션엔 로컬 PG가 없어 이 DDL은 라이브 실행으로 검증되지 않았다(store_pg.py 선례 동형 —
--    보고 사항). 결정적 검증 기판 = InMemoryContractStore(뷰 파생 정본 = contracts/views.py·
--    store_memory.py). 라이브 적합성은 `-m pg`(DSN + 백킹 테이블 존재 시).
--
-- 백킹 테이블 소유(정본 아님 — DDL 비침범, 통합 시 이 뷰가 실 테이블을 소스로):
--   pipeline_job·pipeline_step_state = (0001·0002) · review_command = (0022)
--   materialized_view = · glossary_entry = · enrichment_candidate =
--   subtitle_mapping_issue = (v_mapping_queue 백킹 — 오케스트레이터 확정: 생산자 소유)

CREATE SCHEMA IF NOT EXISTS contract;

-- ══════════════════════════════════════════════════════════════════════
-- 읽기 뷰 6종(컬럼·타입·null 계약 고정)
-- ══════════════════════════════════════════════════════════════════════

-- v_job_status(소비) — pipeline_job + pipeline_step_state 위.
-- degenerate 행(job_type=NULL failed — 케이스 18) = read-side 센티넬 'invalid'로 COALESCE 노출
-- (오케스트레이터 확정 — NOT NULL 계약 유지·write 경로 불변). current_stage·stage_states는 무진입
-- 잡에서도 파생값(전부 pending → 'collect')이라 NULL 아님(같은 원칙 최소오독 처리).
CREATE OR REPLACE VIEW contract.v_job_status AS
WITH stages(node, ord) AS (
    VALUES ('collect', 1), ('mapping_validate', 2), ('subtitle_derive', 3), ('extract', 4),
           ('reconcile', 5), ('score', 6), ('enrich', 7), ('process', 8), ('materialize', 9)
),
-- 단계별 status·isolated_count 집계(InMemoryJobStore.stage_states 로직 동형):
--   __stage__ 판정 행 우선 → 없으면 단위 행 집계(running>failed>완료-판정전=running>pending).
stage_agg AS (
    SELECT
        j.job_id,
        s.node,
        s.ord,
        COALESCE(
            sv.status,
            CASE
                WHEN bool_or(u.status = 'running') THEN 'running'
                WHEN bool_or(u.status = 'failed') THEN 'failed'
                WHEN count(u.job_id) > 0 AND bool_and(u.status = 'done') THEN 'running'
                WHEN count(u.job_id) > 0 THEN 'pending'
                ELSE 'pending'
            END
        ) AS status,
        COALESCE(sv.isolated_count, count(*) FILTER (WHERE u.isolated))::int AS isolated_count
    FROM pipeline_job j
    CROSS JOIN stages s
    LEFT JOIN pipeline_step_state sv
        ON sv.job_id = j.job_id AND sv.node = s.node AND sv.unit_key = '__stage__'
    LEFT JOIN pipeline_step_state u
        ON u.job_id = j.job_id AND u.node = s.node AND u.unit_key <> '__stage__'
    GROUP BY j.job_id, s.node, s.ord, sv.status, sv.isolated_count
)
SELECT
    pj.job_id,
    pj.anime_id,
    COALESCE(pj.job_type, 'invalid') AS job_type,
    COALESCE(
        (SELECT sa.node FROM stage_agg sa
         WHERE sa.job_id = pj.job_id AND sa.status <> 'done'
         ORDER BY sa.ord LIMIT 1),
        'done'
    ) AS current_stage,
    (SELECT jsonb_object_agg(
                sa.node,
                jsonb_build_object('status', sa.status, 'isolated_count', sa.isolated_count))
     FROM stage_agg sa WHERE sa.job_id = pj.job_id) AS stage_states,
    pj.status,
    pj.failure_reason,
    pj.started_at,
    pj.finished_at
FROM pipeline_job pj;

-- v_review_queue(소비) — 게시 대상 뷰 전체 + 상태 + 위험 신호 6종.
CREATE OR REPLACE VIEW contract.v_review_queue AS
SELECT
    mv.anime_id,
    mv.boundary_n,
    mv.lang,
    mv.block_type,
    mv.status,
    mv.signal_forward_bleed,
    mv.signal_harness,
    mv.signal_enriched_auto,
    mv.signal_name_auto,
    mv.signal_masking_fallback,
    mv.signal_isolation,
    mv.payload AS payload_preview          -- 스포일러-세이프 미리보기(진단 필드 부재)
FROM materialized_view mv;

-- v_glossary_queue(FR-8· 소비) — llm-generated 표기 검수 큐, 노출 빈도순.
CREATE OR REPLACE VIEW contract.v_glossary_queue AS
SELECT
    ge.entity_id,
    ge.anime_id,
    ge.surface_en,
    ge.display_ko,
    ge.is_person,
    ge.provenance,
    ge.match_stage,
    ge.exposure_count
FROM glossary_entry ge
WHERE ge.provenance = 'llm-generated'        -- 검수 큐 트리거(exact-match는 자동)
ORDER BY ge.exposure_count DESC;

-- v_enrichment_queue(소비) — 미통과 enrich 후보(비차단 사람 큐).
CREATE OR REPLACE VIEW contract.v_enrichment_queue AS
SELECT
    ec.candidate_id,
    ec.anime_id,
    ec.episode_ordinal AS episode_n,         -- 정본 0019 컬럼명 → 계약 노출명(episode_n) 별칭(통합 재배선)
    ec.block_type,
    ec.confidence_score,
    ec.condition_line_cite,
    ec.condition_confidence,
    ec.condition_no_forward_bleed,
    ec.condition_harness,
    ec.condition_no_new_entity
FROM enrichment_candidate ec
WHERE ec.state = 'pending_human';            -- 정본 0019 상태 컬럼 = state(미통과·비차단만)

-- v_mapping_queue(소비) — 자막 매핑 실패 항목(미해소분만).
CREATE OR REPLACE VIEW contract.v_mapping_queue AS
SELECT
    smi.anime_id,
    smi.source,
    smi.entry,
    smi.file,
    smi.entry_url,
    smi.file_url,
    smi.parser_candidates,
    smi.is_resolved
FROM subtitle_mapping_issue smi
WHERE smi.is_resolved = false;

-- v_promotion_queue(admin-api 승격 워커 소비) — approved·승계 대기 + 무변환 payload.
-- 격리 마커 뷰 배제(케이스 14 — 이유 불문). 게시본 논리 계약: published만 승격(케이스 15).
CREATE OR REPLACE VIEW contract.v_promotion_queue AS
SELECT
    mv.anime_id,
    mv.boundary_n,
    mv.lang,
    mv.block_type,
    mv.payload,                              -- 무변환 복사 대상(승격 시점 필터링 없음 — NFR-4)
    mv.input_hash,
    mv.approved_at,
    mv.is_succession
FROM materialized_view mv
WHERE mv.status = 'approved'
  AND mv.isolation_marker IS NULL            -- 격리 마커 배제(400KB·물질화 실패·검역 — 이유 불문)
  AND mv.approved_at IS NOT NULL;

-- ══════════════════════════════════════════════════════════════════════
-- 쓰기 계약 2종(시그니처 타입까지 고정. 전이 가드 SQL 내장)
-- ══════════════════════════════════════════════════════════════════════

-- ① 상태 전이 조건부 UPDATE. target_status별 WHERE 가드로 불법 전이 0행 거부.
--   'approved'(일괄 승인) = 전체 원자(요청 전부 적격 아니면 0행 — 부분 승인 회피).
--   'validated'(검역 해제) = signal_forward_bleed AND gate1_passed AND gate2_passed, 해제 동시 전이.
--   'published'(마킹) = approved에서 · 'hidden'(soft-hide) = published에서 · 'draft'(반려 강등).
-- ⚠️ SECURITY DEFINER: admin-api는 raw materialized_view GRANT가 없다(anti-corruption layer).
--    함수 소유자(AI 계정) 권한으로 본문 DML을 실행해야 admin-api EXECUTE만으로 쓰기 계약이 성립한다.
--    SET search_path 고정 = DEFINER 함수의 search_path 주입 방어(보안 관례).
CREATE OR REPLACE FUNCTION contract.promote_views(
    view_keys JSONB,
    target_status TEXT,
    actor_id BIGINT,
    reason TEXT DEFAULT NULL
) RETURNS TABLE(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    requested INT := jsonb_array_length(view_keys);
    now_ts TIMESTAMPTZ := now();
    transitioned_n INT;
    transitioned_keys JSONB;
BEGIN
    IF target_status = 'approved' THEN
        -- 전체 원자 + 실제 전이 수 재검(line 181 "요청 뷰 수 ≠ RETURNING 행 수 → 전량 롤백").
        -- eligible pre-count만으로는 부족 — 중복 4튜플(전이 1행 < 요청 N)·pre-count↔UPDATE 사이
        -- 경합(READ COMMITTED — 재물질화 강등/검역 스탬프 커밋)이 부분 승인을 커밋시킨다. 서브트랜잭션
        -- 안에서 UPDATE 후 실제 전이 수를 requested와 재비교, 불일치 = RAISE → 서브트랜잭션 롤백 →
        -- 빈 배열(전량 실패). 중복 4튜플도 여기서 거부(전이 1행 ≠ 요청 2 → 불일치).
        BEGIN
            WITH upd AS (
                UPDATE materialized_view mv
                SET status = 'approved', approved_at = now_ts
                FROM jsonb_to_recordset(view_keys)
                     AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
                WHERE mv.anime_id = r.anime_id AND mv.boundary_n = r.boundary_n
                  AND mv.lang = r.lang AND mv.block_type = r.block_type
                  AND mv.status = 'validated' AND NOT mv.signal_forward_bleed
                RETURNING mv.anime_id, mv.boundary_n, mv.lang, mv.block_type
            )
            SELECT count(*), jsonb_agg(to_jsonb(upd)) INTO transitioned_n, transitioned_keys FROM upd;
            IF transitioned_n <> requested THEN
                RAISE EXCEPTION 'batch_atomic_mismatch' USING ERRCODE = 'P0001';
            END IF;
        EXCEPTION WHEN SQLSTATE 'P0001' THEN
            transitioned_keys := NULL;  -- 서브트랜잭션이 UPDATE 롤백 → 빈 배열.
        END;
        IF transitioned_keys IS NOT NULL THEN
            RETURN QUERY
            SELECT (e->>'anime_id')::bigint, (e->>'boundary_n')::int, e->>'lang', e->>'block_type'
            FROM jsonb_array_elements(transitioned_keys) e;
        END IF;
        RETURN;

    ELSIF target_status = 'validated' THEN     -- 검역 해제(게이트 통과 재확인 + 해제자 기록).
        RETURN QUERY
        UPDATE materialized_view mv
        SET status = 'validated', signal_forward_bleed = false,
            released_by = actor_id, released_at = now_ts
        FROM jsonb_to_recordset(view_keys)
             AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
        WHERE mv.anime_id = r.anime_id AND mv.boundary_n = r.boundary_n
          AND mv.lang = r.lang AND mv.block_type = r.block_type
          AND mv.status = 'draft'
          AND mv.signal_forward_bleed AND mv.gate1_passed AND mv.gate2_passed
        RETURNING mv.anime_id, mv.boundary_n, mv.lang, mv.block_type;

    ELSIF target_status IN ('published', 'hidden', 'draft') THEN
        RETURN QUERY
        UPDATE materialized_view mv
        SET status = target_status,
            published_at = CASE WHEN target_status = 'published' THEN now_ts ELSE mv.published_at END
        FROM jsonb_to_recordset(view_keys)
             AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
        WHERE mv.anime_id = r.anime_id AND mv.boundary_n = r.boundary_n
          AND mv.lang = r.lang AND mv.block_type = r.block_type
          AND ((target_status = 'published' AND mv.status = 'approved')
            OR (target_status = 'hidden'    AND mv.status = 'published')
            OR (target_status = 'draft'     AND mv.status IN ('validated', 'approved')))
        RETURNING mv.anime_id, mv.boundary_n, mv.lang, mv.block_type;

    ELSE
        RAISE EXCEPTION 'unknown target_status: %', target_status;
    END IF;
END;
$$;

-- ② review_command INSERT. ⚠️ 시그니처의 actor_id는 default 없음이나, PG는 default 파라미터
--   뒤 non-default 파라미터를 금지한다 → 이름·타입·순서 보존을 위해 actor_id DEFAULT NULL + 본문
--   NOT NULL 강제(계약 = actor_id 필수). 보고 사항(문면 후속 반영은 오케스트레이터).
CREATE OR REPLACE FUNCTION contract.enqueue_review_command(
    command_type TEXT,
    target_key JSONB,
    correction JSONB DEFAULT NULL,
    reason TEXT DEFAULT NULL,
    actor_id BIGINT DEFAULT NULL
) RETURNS UUID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    new_id UUID := gen_random_uuid();
    resolved_anime BIGINT;
BEGIN
    IF actor_id IS NULL THEN
        RAISE EXCEPTION 'actor_id는 필수다(§3 — 판정자 감사)';
    END IF;
    IF command_type NOT IN ('block_regen', 'delta_correct', 'soft_hide', 'retranslate',
                            'glossary_correct', 'enrich_promote', 'enrich_reject', 'mapping_correct') THEN
        RAISE EXCEPTION 'command_type 무효: %', command_type;
    END IF;

    -- target_key 형태 검증(계약 고정 — contracts.enums.validate_target_key와 **의미 동등**).
    IF command_type IN ('block_regen', 'delta_correct', 'retranslate', 'soft_hide') THEN
        IF NOT (target_key ? 'anime_id' AND target_key ? 'boundary_n'
                AND target_key ? 'lang' AND target_key ? 'block_type') THEN
            RAISE EXCEPTION '% target_key 4튜플 필수(anime_id,boundary_n,lang,block_type): %',
                command_type, target_key;
        END IF;
        IF (target_key->>'lang') NOT IN ('en', 'ko') THEN
            RAISE EXCEPTION '% target_key.lang enum 위반: %', command_type, target_key->>'lang';
        END IF;
        IF (target_key->>'block_type') NOT IN (
            'episode-summary', 'character-graph', 'season-summary', 'clue-board', 'timeline',
            'music-releases', 'world-memo', 'battle-record', 'deduction-board', 'ability-table') THEN
            RAISE EXCEPTION '% target_key.block_type enum 위반: %', command_type,
                target_key->>'block_type';
        END IF;
    ELSIF command_type = 'glossary_correct' THEN
        IF NOT (target_key ? 'entity_id' AND target_key ? 'lang') THEN
            RAISE EXCEPTION 'glossary_correct target_key {entity_id,lang} 필수: %', target_key;
        END IF;
        IF (target_key->>'lang') NOT IN ('en', 'ko') THEN
            RAISE EXCEPTION 'glossary_correct target_key.lang enum 위반: %', target_key->>'lang';
        END IF;
    ELSIF command_type IN ('enrich_promote', 'enrich_reject') THEN
        IF NOT (target_key ? 'candidate_id') THEN
            RAISE EXCEPTION '% target_key {candidate_id} 필수: %', command_type, target_key;
        END IF;
    ELSIF command_type = 'mapping_correct' THEN
        IF NOT (target_key ? 'anime_id' AND target_key ? 'source'
                AND target_key ? 'entry' AND target_key ? 'file') THEN
            RAISE EXCEPTION 'mapping_correct target_key {anime_id,source,entry,file} 필수: %', target_key;
        END IF;
    END IF;

    -- correction 규칙 검증(contracts.enums.validate_correction과 **의미 동등**).
    IF command_type IN ('block_regen', 'soft_hide', 'retranslate', 'enrich_promote', 'enrich_reject') THEN
        IF correction IS NOT NULL THEN
            RAISE EXCEPTION '%은 correction을 갖지 않는다(계약: NULL): %', command_type, correction;
        END IF;
    ELSIF command_type = 'glossary_correct' THEN
        IF correction IS NULL OR NOT (correction ? 'display_ko') THEN
            RAISE EXCEPTION 'glossary_correct correction {display_ko} 필수: %', correction;
        END IF;
    ELSIF command_type = 'mapping_correct' THEN
        IF correction IS NULL OR NOT (correction ? 'ordinal') THEN
            RAISE EXCEPTION 'mapping_correct correction {ordinal} 필수: %', correction;
        END IF;
    ELSIF command_type = 'delta_correct' THEN
        IF correction IS NULL THEN
            RAISE EXCEPTION 'delta_correct correction 필수(내부 형태는 소화 슬라이스 몫)';
        END IF;
    END IF;

    -- anime_id 해소(역산): 4튜플·mapping_correct = target_key 내 · glossary·enrich = 백킹 조회.
    IF target_key ? 'anime_id' THEN
        resolved_anime := (target_key->>'anime_id')::bigint;
    ELSIF command_type = 'glossary_correct' THEN
        -- 정본 0012 glossary_entry는 KO 단일 축(lang 컬럼 없음, PK=(anime_id,entity_id)) — entity_id는
        -- 작품 네임스페이스로 전역 유일이라 lang 필터 불요(통합 재배선; target_key.lang은 계약 검증만).
        SELECT ge.anime_id INTO resolved_anime FROM glossary_entry ge
        WHERE ge.entity_id = target_key->>'entity_id';
    ELSIF command_type IN ('enrich_promote', 'enrich_reject') THEN
        SELECT ec.anime_id INTO resolved_anime FROM enrichment_candidate ec
        WHERE ec.candidate_id = (target_key->>'candidate_id')::uuid;
    END IF;
    IF resolved_anime IS NULL THEN
        RAISE EXCEPTION 'anime_id 해소 불가: % %', command_type, target_key;
    END IF;
    INSERT INTO review_command(
        command_id, anime_id, command_type, target_key, correction, reason, actor_id, fulfilled, created_at)
    VALUES (new_id, resolved_anime, command_type, target_key, correction, reason, actor_id, false, now());
    RETURN new_id;
END;
$$;

-- ①-부속: 검역 유지 확인(line 178 · F10 · 소비) — **상태 전이 없음**,
--   뷰 격리 유지 + 확인자·시각 기록. 검역 정탐 라벨의 명시 수확 채널(오탐=해제 기록, 정탐=이 채널).
--   WHERE signal_forward_bleed = 검역 뷰만(대상 아님 = 0행 거부). SECURITY DEFINER 동일(raw 미GRANT).
--   백킹 컬럼 quarantine_confirmed_by·quarantine_confirmed_at 정본 DDL 반영 = (오케스트레이터가
--   프롬프트에 주입 완료) — 여기선 뷰/함수만, materialized_view 컬럼은 로컬 픽스처(pg_fixtures).
CREATE OR REPLACE FUNCTION contract.confirm_quarantine_hold(
    view_keys JSONB,
    actor_id BIGINT
) RETURNS TABLE(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts TIMESTAMPTZ := now();
BEGIN
    IF actor_id IS NULL THEN
        RAISE EXCEPTION 'actor_id는 필수다(확인자 감사)';
    END IF;
    RETURN QUERY
    UPDATE materialized_view mv
    SET quarantine_confirmed_by = actor_id, quarantine_confirmed_at = now_ts  -- 상태 전이 없음(격리 유지)
    FROM jsonb_to_recordset(view_keys)
         AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
    WHERE mv.anime_id = r.anime_id AND mv.boundary_n = r.boundary_n
      AND mv.lang = r.lang AND mv.block_type = r.block_type
      AND mv.signal_forward_bleed                -- 검역 뷰만(대상 아님 = 0행 거부)
    RETURNING mv.anime_id, mv.boundary_n, mv.lang, mv.block_type;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — admin-api 계정에 contract 스키마만(raw 테이블 미GRANT)
-- ══════════════════════════════════════════════════════════════════════
-- 계정명은 인프라 확정 — 여기선 관례명 yris_admin_api(존재 시에만 GRANT, 멱등).
-- 쓰기 함수는 SECURITY DEFINER라 EXECUTE만 GRANT하면 admin이 raw 테이블 GRANT 없이 계약을 실행한다.
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT USAGE ON SCHEMA contract TO yris_admin_api;
        GRANT SELECT ON ALL TABLES IN SCHEMA contract TO yris_admin_api;  -- 뷰 6종(raw 미GRANT)
        GRANT EXECUTE ON FUNCTION contract.promote_views(JSONB, TEXT, BIGINT, TEXT) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.enqueue_review_command(TEXT, JSONB, JSONB, TEXT, BIGINT) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.confirm_quarantine_hold(JSONB, BIGINT) TO yris_admin_api;
    END IF;
END $$;
