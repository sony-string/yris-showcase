-- 0099 · publish 소유 · 재생성형 명령의 수리 지침(`instruction`) — 표면 선반영
--
-- 존재 이유: 재생성형 명령(블록 재생성·재번역)은 지금 **개선 신호가 없는 재추첨**이다. 어드민이
-- 무엇이 잘못됐는지 알고 있어도 그것을 실을 자리가 없어, 사람의 지적이 기계의 지적(하네스 빠른
-- 루프)보다 정확한데도 버려진다.
--
-- ⚠️ **감사 사유(`reason`)와 분리한다.** reason은 감사 전용 불변이고 지침만 재생성 프롬프트의 지정
--    슬롯에 실린다 — 둘을 합치면 감사 축이 그대로 프롬프트 주입 표면이 된다.
-- ⚠️ **일회성**이다: 그 재생성 1회에만 적용되고 산출의 재사용 해시 축에 각인되지 않는다(같은 지침을
--    다시 쓰려면 다시 적재한다). 수명이 재생성 예약과 같다.
-- ⚠️ **게이트 재검은 불변**이다. 어드민 문장은 게이트를 거치지 않은 원문이라, 그것을 실은 산출도
--    마스킹·전방 누출 게이트를 그대로 통과해야 한다(기존 방벽이 최종 관문이다).
-- ⚠️ **이 파일은 표면까지다.** 지침을 실제로 프롬프트에 싣는 소비는 재생성 발동 경로의 몫이고, 그
--    경로가 읽을 자리(재생성 요청 값 객체)는 물질화 슬라이스가 이미 비워 두었다. 표면을 먼저 세우는
--    이유는 어드민 개발이 계약 표면을 기준으로 스펙을 뽑기 때문이다 — 기능이 뒤에 오더라도 그 기능이
--    어드민이 쓸 뷰·함수를 바꾸면 정의는 앞에 선다.
--
-- 값 교정 유형에 지침을 허용하지 않는 이유: 그쪽은 고칠 값을 `correction`이 이미 정확히 담고 있어
-- 자유 서식 지시가 낄 자리가 없다. 허용하면 「지침에 적었는데 왜 안 고쳐졌나」가 생긴다(소화는
-- correction만 읽는다).
--
-- 적재 함수는 파라미터가 하나 늘어 **시그니처가 바뀐다** — 전문 교체로는 옛 정의가 오버로드로 남으므로
-- 명시 DROP 후 다시 세우고 EXECUTE 권한을 재부여한다(0096과 같은 사정).

ALTER TABLE review_command
    ADD COLUMN IF NOT EXISTS instruction TEXT;   -- 재생성형 수리 지침(NULL = 미지정)

-- 지침은 재생성형에만 선다(코드 검증 병행의 스키마측 이중 방어). 빈 문자열은 「적었다」와
-- 「안 적었다」를 구분하지 못하게 만든다 — 적재 함수가 공백을 NULL로 접고 여기서 다시 막는다.
ALTER TABLE review_command DROP CONSTRAINT IF EXISTS review_command_instruction_ck;
ALTER TABLE review_command ADD CONSTRAINT review_command_instruction_ck
    CHECK (
        instruction IS NULL
        OR (btrim(instruction) <> '' AND command_type IN ('block_regen', 'retranslate'))
    );

DROP FUNCTION IF EXISTS contract.enqueue_review_command(TEXT, JSONB, JSONB, TEXT, TEXT);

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
            RAISE EXCEPTION 'delta_correct correction 필수(내부 형태는 소화 슬라이스 몫)';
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

-- DROP이 지운 EXECUTE를 새 시그니처로 다시 세운다.
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION
            contract.enqueue_review_command(TEXT, JSONB, JSONB, TEXT, TEXT, TEXT) TO yris_admin_api;
    END IF;
END $$;
