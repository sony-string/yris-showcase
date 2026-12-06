-- 0202 · publish 소유 · delta_correct 적재 형태 검사 + 명령 소화 실패 기록
--
-- ① `review_command` 마지막 소화 실패 열 2개. 소화가 거절된 원천 사실 명령은 대기로 남아 그 회차 이후 뷰의 승인을
--    막는다 — 어드민 사실 목록이 「소화 실패 — 취소 필요」로 드러내는 재료다. 파이프라인 소화 디스패치가 쓰고
--    (거절 종류 = 예외 이름 또는 `digest_returned_false`), 성공 소화 때 비운다.
-- ② `contract.enqueue_review_command` 같은 시그니처 재정의 — delta_correct correction을 적재 때 소화기 판정표
--    그대로 검사한다(지금까지는 존재만 봤다 — 형태 오류는 소화 때에야 드러나 대기로 쌓였다). 회차 사실·항목
--    삭제 갈래(`episode_ordinal` · `fact_path` + `item_digest`)와 항목 지문 형태가 여기서 열린다. 새 거절 문구는
--    모두 고정 머리말 「delta_correct 형태 위반:」으로 시작한다(어드민이 이 머리말로 400을 가린다). 파이썬 거울은
--    `contracts.enums.validate_delta_correction`이다. 존재·낡음 판정은 소화 몫이다.
--    시그니처가 같아 DROP 없이 교체하고 EXECUTE 부여는 그대로 남는다.
-- ③ `contract.v_admin_activity` 끝에 소화 실패 두 열.

ALTER TABLE review_command ADD COLUMN IF NOT EXISTS last_digest_failure TEXT;
ALTER TABLE review_command ADD COLUMN IF NOT EXISTS last_digest_failed_at TIMESTAMPTZ;

CREATE OR REPLACE FUNCTION contract.enqueue_review_command(
    command_type TEXT,
    target_key JSONB,
    correction JSONB DEFAULT NULL,
    reason TEXT DEFAULT NULL,
    actor_name TEXT DEFAULT NULL,
    instruction TEXT DEFAULT NULL
) RETURNS UUID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    new_id UUID := gen_random_uuid();
    resolved_anime BIGINT;
    link_shape TEXT;                                       -- song_link_confirm 형태 판별('id'|'manual')
    prior_snapshot JSONB;                                  -- 적재 시점 현재값(감사 전용)
    clean_instruction TEXT;                                -- 수리 지침(공백은 미지정으로 접는다)
    unknown_keys TEXT[];                                   -- delta_correct 모르는 키
    fact_path_text TEXT;                                   -- delta_correct fact_path(없으면 빈 값)
    check_fields BOOLEAN;                                  -- delta_correct corrected_fields 검사 여부
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(판정자 감사)';
    END IF;
    IF command_type NOT IN ('block_regen', 'delta_correct', 'soft_hide', 'soft_hide_release',
                            'retranslate',
                            'glossary_correct', 'enrich_promote', 'enrich_reject', 'mapping_correct',
                            'song_link_confirm', 'song_link_reject', 'source_mapping_correct',
                            'subtitle_absence_confirm') THEN
        RAISE EXCEPTION 'command_type 무효: %', command_type;
    END IF;

    clean_instruction := NULLIF(btrim(COALESCE(enqueue_review_command.instruction, '')), '');
    IF clean_instruction IS NOT NULL AND command_type NOT IN ('block_regen', 'retranslate') THEN
        RAISE EXCEPTION '%은 수리 지침을 갖지 않는다(재생성형 전용 — 값 교정은 correction이 담는다): %',
            command_type, clean_instruction;
    END IF;

    -- target_key 형태 검증(contracts.enums.validate_target_key와 **의미 동등**).
    IF command_type IN ('block_regen', 'delta_correct', 'retranslate', 'soft_hide',
                        'soft_hide_release') THEN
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
    ELSIF command_type = 'source_mapping_correct' THEN
        -- 자막 교정과 형태가 다르다: 소스측 식별이 (엔트리,파일) 2값이 아니라 `source_key` 1값.
        IF NOT (target_key ? 'anime_id' AND target_key ? 'source'
                AND target_key ? 'source_key') THEN
            RAISE EXCEPTION 'source_mapping_correct target_key {anime_id,source,source_key} 필수: %',
                target_key;
        END IF;
    ELSIF command_type = 'subtitle_absence_confirm' THEN
        -- 확정 대상이 파일이 아니라 회차다.
        IF NOT (target_key ? 'anime_id' AND target_key ? 'source'
                AND target_key ? 'episode_ordinal') THEN
            RAISE EXCEPTION 'subtitle_absence_confirm target_key '
                            '{anime_id,source,episode_ordinal} 필수: %', target_key;
        END IF;
    ELSIF command_type = 'song_link_reject' THEN
        IF NOT (target_key ? 'link_id') THEN
            RAISE EXCEPTION 'song_link_reject target_key {link_id} 필수: %', target_key;
        END IF;
    ELSIF command_type = 'song_link_confirm' THEN
        IF target_key ? 'link_id' THEN
            link_shape := 'id';
        ELSIF target_key ? 'anime_id' AND target_key ? 'song_key' AND target_key ? 'platform' THEN
            link_shape := 'manual';
            IF (target_key->>'platform') NOT IN ('youtube', 'spotify') THEN
                RAISE EXCEPTION 'song_link_confirm target_key.platform enum 위반: %',
                    target_key->>'platform';
            END IF;
        ELSE
            RAISE EXCEPTION 'song_link_confirm target_key는 {link_id} 또는 '
                            '{anime_id,song_key,platform}이다: %', target_key;
        END IF;
    END IF;

    -- correction 규칙 검증(contracts.enums.validate_correction과 **의미 동등**).
    IF command_type = 'song_link_confirm' THEN
        IF link_shape = 'id' THEN
            IF correction IS NOT NULL THEN
                RAISE EXCEPTION 'song_link_confirm(후보 승인)은 correction을 갖지 않는다: %', correction;
            END IF;
        ELSIF correction IS NULL OR NOT (correction ? 'url') THEN
            RAISE EXCEPTION 'song_link_confirm(수기 신규) correction {url} 필수: %', correction;
        END IF;
    ELSIF command_type IN ('block_regen', 'soft_hide', 'retranslate',
                           'enrich_promote', 'enrich_reject', 'song_link_reject',
                           'subtitle_absence_confirm', 'soft_hide_release') THEN
        IF correction IS NOT NULL THEN
            RAISE EXCEPTION '%은 correction을 갖지 않는다(계약: NULL): %', command_type, correction;
        END IF;
    ELSIF command_type = 'glossary_correct' THEN
        IF correction IS NULL OR NOT (correction ? 'display_ko') THEN
            RAISE EXCEPTION 'glossary_correct correction {display_ko} 필수: %', correction;
        END IF;
    ELSIF command_type IN ('mapping_correct', 'source_mapping_correct') THEN
        IF correction IS NULL OR NOT (correction ? 'ordinal') THEN
            RAISE EXCEPTION '% correction {ordinal} 필수: %', command_type, correction;
        END IF;
    ELSIF command_type = 'delta_correct' THEN
        IF correction IS NULL THEN
            RAISE EXCEPTION 'delta_correct correction 필수';
        END IF;
        -- 소화기 판정표 그대로(contracts.enums.validate_delta_correction과 **같은 표**). 존재·낡음은 소화 몫.
        IF jsonb_typeof(correction) <> 'object' OR correction = '{}'::jsonb THEN
            RAISE EXCEPTION 'delta_correct 형태 위반: correction은 비지 않은 객체다';
        END IF;
        SELECT array_agg(k ORDER BY k) INTO unknown_keys
          FROM jsonb_object_keys(correction) AS k
         WHERE k NOT IN ('fold_key', 'corrected_fields', 'episode_ordinal', 'fact_path', 'view_path',
                         'remove', 'item_digest');
        IF unknown_keys IS NOT NULL THEN
            RAISE EXCEPTION 'delta_correct 형태 위반: 모르는 키 %', unknown_keys;
        END IF;
        IF (correction ? 'view_path') = (correction ? 'fold_key') THEN
            RAISE EXCEPTION 'delta_correct 형태 위반: fold_key(근원 사실)와 view_path(뷰 직접 교정) 중 '
                            '정확히 하나가 있어야 한다';
        END IF;
        fact_path_text := COALESCE(correction->>'fact_path', '');
        IF correction ? 'view_path' THEN
            IF jsonb_typeof(correction->'view_path') <> 'string' THEN
                RAISE EXCEPTION 'delta_correct 형태 위반: view_path는 문자열이다';
            END IF;
            IF correction ?| ARRAY['episode_ordinal', 'fact_path', 'remove', 'item_digest'] THEN
                RAISE EXCEPTION 'delta_correct 형태 위반: 뷰 직접 교정에 근원 사실 교정 전용 키';
            END IF;
            check_fields := true;
        ELSE
            IF jsonb_typeof(correction->'fold_key') <> 'string' OR (correction->>'fold_key') !~ '\S' THEN
                RAISE EXCEPTION 'delta_correct 형태 위반: fold_key는 비지 않은 문자열이다';
            END IF;
            IF correction ? 'episode_ordinal' AND NOT (
                jsonb_typeof(correction->'episode_ordinal') = 'number'
                AND (correction->>'episode_ordinal') ~ '^[0-9]+$'
                AND (correction->>'episode_ordinal')::numeric >= 1) THEN
                RAISE EXCEPTION 'delta_correct 형태 위반: episode_ordinal은 1 이상의 정수다';
            END IF;
            IF correction ? 'fact_path' AND jsonb_typeof(correction->'fact_path') <> 'string' THEN
                RAISE EXCEPTION 'delta_correct 형태 위반: fact_path는 문자열이다';
            END IF;
            IF correction ? 'item_digest' THEN
                IF jsonb_typeof(correction->'item_digest') <> 'string'
                   OR (correction->>'item_digest') !~ '^[0-9a-f]{64}$' THEN
                    RAISE EXCEPTION 'delta_correct 형태 위반: item_digest는 64자 소문자 16진이다';
                END IF;
                IF fact_path_text !~ '\S' THEN
                    RAISE EXCEPTION 'delta_correct 형태 위반: item_digest에는 비지 않은 fact_path가 함께 와야 한다';
                END IF;
            END IF;
            IF correction ? 'remove' THEN
                IF correction->'remove' <> 'true'::jsonb THEN
                    RAISE EXCEPTION 'delta_correct 형태 위반: remove는 true뿐이다';
                END IF;
                IF correction ? 'corrected_fields' THEN
                    RAISE EXCEPTION 'delta_correct 형태 위반: 삭제에 corrected_fields가 섞였다';
                END IF;
                IF correction ? 'fact_path' THEN
                    IF NOT (correction ? 'episode_ordinal' AND correction ? 'item_digest') THEN
                        RAISE EXCEPTION 'delta_correct 형태 위반: 항목 삭제(fact_path)에는 episode_ordinal과 '
                                        'item_digest가 함께 와야 한다';
                    END IF;
                    IF fact_path_text !~ '(^|[.])[0-9]+$' THEN
                        RAISE EXCEPTION 'delta_correct 형태 위반: 항목 삭제 fact_path의 끝 마디는 배열 번호다';
                    END IF;
                END IF;
                IF strpos(correction->>'fold_key', '#') > 0 THEN
                    RAISE EXCEPTION 'delta_correct 형태 위반: 삭제는 재개전 접미 키(#)를 받지 않는다';
                END IF;
                check_fields := false;
            ELSE
                check_fields := true;
            END IF;
        END IF;
        IF check_fields THEN
            IF COALESCE(jsonb_typeof(correction->'corrected_fields'), '') <> 'object'
               OR correction->'corrected_fields' = '{}'::jsonb THEN
                RAISE EXCEPTION 'delta_correct 형태 위반: corrected_fields는 비지 않은 객체다';
            END IF;
            IF (correction->'corrected_fields') ? '' THEN
                RAISE EXCEPTION 'delta_correct 형태 위반: corrected_fields 키는 비지 않은 문자열이다';
            END IF;
        END IF;
    END IF;

    -- anime_id 해소(역산): target_key 내 · glossary·enrich·링크 {link_id} = 백킹 조회.
    IF target_key ? 'anime_id' THEN
        resolved_anime := (target_key->>'anime_id')::bigint;
    ELSIF command_type = 'glossary_correct' THEN
        SELECT ge.anime_id INTO resolved_anime FROM glossary_entry ge
        WHERE ge.entity_id = target_key->>'entity_id';
    ELSIF command_type IN ('enrich_promote', 'enrich_reject') THEN
        SELECT ec.anime_id INTO resolved_anime FROM enrichment_candidate ec
        WHERE ec.candidate_id = (target_key->>'candidate_id')::uuid;
    ELSIF command_type IN ('song_link_confirm', 'song_link_reject') THEN
        SELECT sl.anime_id INTO resolved_anime FROM song_link sl
        WHERE sl.link_id = (target_key->>'link_id')::uuid;
    END IF;
    IF resolved_anime IS NULL THEN
        RAISE EXCEPTION 'anime_id 해소 불가: % %', command_type, target_key;
    END IF;

    -- ── 수정 전 값 스냅샷(감사 전용 — 0098) ──────────────────────────
    -- 대상 행이 없으면 NULL로 남는다(위장 금지 — 「없었다」를 빈 객체로 적으면 조회 실패와 구분되지
    -- 않는다). 유형별 원천은 그 명령이 실제로 고칠 열이 사는 표다.
    IF command_type = 'glossary_correct' THEN
        SELECT jsonb_build_object('display_ko', ge.display_ko,
                                  'match_stage', ge.match_stage,
                                  'provenance', ge.provenance)
          INTO prior_snapshot
          FROM glossary_entry ge
         WHERE ge.anime_id = resolved_anime
           AND ge.entity_id = target_key->>'entity_id';
    ELSIF command_type = 'mapping_correct' THEN
        -- 자막 축의 「지금 붙어 있는 통산」은 소스 매핑 표에 있다(엔트리·파일을 구분자로 이은 키).
        SELECT jsonb_build_object('episode_ordinal', esm.episode_ordinal,
                                  'provenance', esm.provenance)
          INTO prior_snapshot
          FROM episode_source_mapping esm
         WHERE esm.anime_id = resolved_anime
           AND esm.source_id = target_key->>'source'
           AND esm.source_key = (target_key->>'entry') || chr(31) || (target_key->>'file');
        IF prior_snapshot IS NULL THEN
            -- 아직 아무 통산도 안 붙은 검수 대상 — 그 사실 자체가 전 값이다(못 붙였음).
            SELECT jsonb_build_object('episode_ordinal', NULL, 'is_resolved', smi.is_resolved)
              INTO prior_snapshot
              FROM subtitle_mapping_issue smi
             WHERE smi.anime_id = resolved_anime
               AND smi.source = target_key->>'source'
               AND smi.entry = target_key->>'entry'
               AND smi.file = target_key->>'file';
        END IF;
    ELSIF command_type = 'source_mapping_correct' THEN
        SELECT jsonb_build_object('episode_ordinal', esm.episode_ordinal,
                                  'provenance', esm.provenance)
          INTO prior_snapshot
          FROM episode_source_mapping esm
         WHERE esm.anime_id = resolved_anime
           AND esm.source_id = target_key->>'source'
           AND esm.source_key = target_key->>'source_key';
    ELSIF command_type IN ('enrich_promote', 'enrich_reject') THEN
        SELECT jsonb_build_object('state', ec.state)
          INTO prior_snapshot
          FROM enrichment_candidate ec
         WHERE ec.candidate_id = (target_key->>'candidate_id')::uuid;
    ELSIF command_type = 'song_link_reject' OR (command_type = 'song_link_confirm'
                                                AND link_shape = 'id') THEN
        SELECT jsonb_build_object('status', sl.status, 'url', sl.url)
          INTO prior_snapshot
          FROM song_link sl
         WHERE sl.link_id = (target_key->>'link_id')::uuid;
    ELSIF command_type = 'song_link_confirm' AND link_shape = 'manual' THEN
        -- 수기 신규는 그 곡·플랫폼에 서 있던 행을 대체한다(없으면 신규라 전 값이 없다).
        SELECT jsonb_build_object('status', sl.status, 'url', sl.url)
          INTO prior_snapshot
          FROM song_link sl
         WHERE sl.anime_id = resolved_anime
           AND sl.song_key = target_key->>'song_key'
           AND sl.platform = target_key->>'platform'
         ORDER BY sl.updated_at DESC
         LIMIT 1;
    END IF;

    INSERT INTO review_command(
        command_id, anime_id, command_type, target_key, correction, reason, actor_name,
        prior, instruction, fulfilled, created_at)
    VALUES (new_id, resolved_anime, command_type, target_key, correction, reason, btrim(actor_name),
            prior_snapshot, clean_instruction, false, now());
    RETURN new_id;
END;
$$;
REVOKE EXECUTE ON FUNCTION contract.enqueue_review_command(TEXT, JSONB, JSONB, TEXT, TEXT, TEXT) FROM PUBLIC;

CREATE OR REPLACE VIEW contract.v_admin_activity
WITH (security_invoker = false) AS
SELECT
    rc.command_id,
    rc.anime_id,
    rc.command_type,
    rc.target_key,
    rc.correction,                         -- 후 값(기계 소화 페이로드)
    rc.prior,                              -- 전 값(적재 시점 스냅샷 — 감사 전용)
    rc.instruction,                        -- 재생성형 수리 지침(NULL = 미지정)
    rc.reason,                             -- 자유 서식 사유(감사 전용)
    rc.actor_name,                         -- 적재자(어드민 이름)
    rc.created_at,
    rc.fulfilled,
    rc.fulfilled_at,
    rc.canceled_at,
    rc.canceled_by,                        -- 취소자(어드민 이름)
    rc.cancel_reason,
    -- 화면이 갈래를 값 하나로 읽는다. 취소가 먼저다 — 취소분은 소화된 적이 없고(스키마 CHECK가
    -- 그 공존을 막는다) 「취소됨」이 그 행에 대해 말할 전부다.
    CASE
        WHEN rc.canceled_at IS NOT NULL THEN 'canceled'
        WHEN rc.fulfilled THEN 'fulfilled'
        ELSE 'open'
    END AS activity_state,
    rc.last_digest_failure,                -- 마지막 소화 거절 종류(NULL = 실패 없음·성공 뒤 비움)
    rc.last_digest_failed_at
FROM review_command rc;
