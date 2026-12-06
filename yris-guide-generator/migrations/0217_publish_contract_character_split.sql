-- 0217 · publish 소유 · 회차 기준 나누기 2종 검수 명령 + 인물 뷰 나누기 열(FDH-355 SPEC-split)
--
-- ① `review_command` 유형 어휘에 `entity_split`·`entity_split_clear`를 더한다(CHECK 교체 — 21종, 코드 어휘
--    `contracts.enums.COMMAND_TYPES`와 양방향 일치). 계열 「나누기」 — 대상은 나눌 엔티티 하나다.
-- ② `contract.enqueue_review_command` 같은 시그니처 재정의(0215 본문 그대로 + 나누기 갈래). 기준 회차는 2화 이상
--    정수다(1화면 앞에 남는 회차가 없다). 규칙이 이미 있는 엔티티의 나누기 · 규칙 없는 해제는 거부한다.
-- ③ `contract.cancel_review_command` 같은 시그니처 재정의 — 나누기 2종도 취소 사유 필수 · 반영된 결정은 반대 결정.
-- ④ `contract.v_character_identity` 끝에 열 셋(`split_from_episode`·`split_into`·`split_source`) — 0215 열은 그대로다.
--
-- 백킹 raw는 읽기만 — FDH-90 소유 0216(`entity_split`) 외 0215와 같다.

ALTER TABLE review_command
    DROP CONSTRAINT IF EXISTS review_command_command_type_ck;
ALTER TABLE review_command
    ADD CONSTRAINT review_command_command_type_ck CHECK (
        command_type IN (
            'block_regen', 'delta_correct', 'soft_hide', 'soft_hide_release', 'retranslate',
            'glossary_correct', 'enrich_promote', 'enrich_reject', 'mapping_correct',
            'song_link_confirm', 'song_link_reject', 'source_mapping_correct',
            'subtitle_absence_confirm',
            'entity_merge', 'entity_unmerge', 'cast_designate', 'cast_designate_clear',
            'portrait_reveal', 'portrait_reveal_clear', 'entity_split', 'entity_split_clear'
        )
    );

-- ══════════════════════════════════════════════════════════════════════
-- contract.enqueue_review_command — 나누기 2종 갈래(0215 같은 시그니처 교체)
-- ══════════════════════════════════════════════════════════════════════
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
    family_types TEXT[];                                   -- 등장인물 결정 계열(같은 대상 대기 하나)
    pending_id UUID;                                       -- 같은 대상·같은 계열의 대기 결정
    subject_row RECORD;                                    -- 등장인물 결정 대상 엔티티
    into_row RECORD;                                       -- 묶기 대상 엔티티
    guard_error TEXT;                                      -- 병합 간선 트리거의 거절 문구
    root_id TEXT;                                          -- 대표 엔티티(묶음을 끝까지 따라간 끝)
    next_id TEXT;
    depth INTEGER := 0;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(판정자 감사)';
    END IF;
    IF command_type NOT IN ('block_regen', 'delta_correct', 'soft_hide', 'soft_hide_release',
                            'retranslate',
                            'glossary_correct', 'enrich_promote', 'enrich_reject', 'mapping_correct',
                            'song_link_confirm', 'song_link_reject', 'source_mapping_correct',
                            'subtitle_absence_confirm',
                            'entity_merge', 'entity_unmerge', 'cast_designate', 'cast_designate_clear',
                            'portrait_reveal', 'portrait_reveal_clear',
                            'entity_split', 'entity_split_clear') THEN
        RAISE EXCEPTION 'command_type 무효: %', command_type;
    END IF;

    -- 등장인물 결정 8종은 결정·해제 모두 사유가 필수다(PRD-FDH-355 SD-8). 절단 집합은 파이썬 거울
    -- (`contracts.enums`)의 공백 집합과 같다 — 스페이스·탭·개행·비분할 공백·전각 공백.
    IF command_type IN ('entity_merge', 'entity_unmerge', 'cast_designate', 'cast_designate_clear',
                        'portrait_reveal', 'portrait_reveal_clear', 'entity_split', 'entity_split_clear')
       AND btrim(COALESCE(reason, ''), E' \t\n\r\f\x0b\u00a0\u3000') = '' THEN
        RAISE EXCEPTION '등장인물 결정 형태 위반: 사유가 비었다 — 결정과 해제에는 사유가 필요하다';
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
    ELSIF command_type IN ('entity_merge', 'entity_unmerge', 'cast_designate', 'cast_designate_clear',
                           'entity_split', 'entity_split_clear') THEN
        -- 등장인물 결정 — 대상은 인물 엔티티 하나다(작품 번호는 엔티티 id 앞자리).
        IF NOT (target_key ? 'entity_id')
           OR jsonb_typeof(target_key->'entity_id') IS DISTINCT FROM 'string'
           OR (target_key->>'entity_id') !~ '^[0-9]+:character:.+$' THEN
            RAISE EXCEPTION '등장인물 결정 형태 위반: target_key {entity_id}는 「<작품>:character:<이름>」 형태다: %',
                target_key;
        END IF;
    ELSIF command_type IN ('portrait_reveal', 'portrait_reveal_clear') THEN
        -- 초상 공개 회차 — 대상은 작품의 AniList 캐릭터 번호 하나다(초상 행 키는 이름 슬러그라 쓰지 않는다).
        IF NOT (target_key ? 'anime_id' AND target_key ? 'cast_id')
           OR jsonb_typeof(target_key->'anime_id') IS DISTINCT FROM 'number'
           OR (target_key->>'anime_id') !~ '^[0-9]+$'
           OR jsonb_typeof(target_key->'cast_id') IS DISTINCT FROM 'string'
           OR (target_key->>'cast_id') !~ '^[0-9]+$' THEN
            RAISE EXCEPTION '등장인물 결정 형태 위반: target_key {anime_id, cast_id}는 작품 번호와 AniList 캐릭터 번호(숫자 문자열)다: %',
                target_key;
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
    ELSIF command_type = 'entity_merge' THEN
        IF correction IS NULL OR jsonb_typeof(correction) <> 'object' THEN
            RAISE EXCEPTION '등장인물 결정 형태 위반: 묶기 correction {into}가 필요하다';
        END IF;
        IF (SELECT count(*) FROM jsonb_object_keys(correction)) <> 1 OR NOT (correction ? 'into')
           OR jsonb_typeof(correction->'into') IS DISTINCT FROM 'string'
           OR (correction->>'into') !~ '^[0-9]+:character:.+$' THEN
            RAISE EXCEPTION '등장인물 결정 형태 위반: 묶기 correction은 {into: "<작품>:character:<이름>"} 하나다: %',
                correction;
        END IF;
    ELSIF command_type = 'cast_designate' THEN
        IF correction IS NULL OR jsonb_typeof(correction) <> 'object' THEN
            RAISE EXCEPTION '등장인물 결정 형태 위반: 출연 목록 지정 correction {cast_id}가 필요하다';
        END IF;
        IF (SELECT count(*) FROM jsonb_object_keys(correction)) <> 1 OR NOT (correction ? 'cast_id')
           OR jsonb_typeof(correction->'cast_id') IS DISTINCT FROM 'string'
           OR NOT ((correction->>'cast_id') = 'none' OR (correction->>'cast_id') ~ '^[0-9]+$') THEN
            RAISE EXCEPTION '등장인물 결정 형태 위반: 출연 목록 지정 correction은 {cast_id: "<AniList 캐릭터 번호>" 또는 "none"} 하나다: %',
                correction;
        END IF;
    ELSIF command_type = 'portrait_reveal' THEN
        IF correction IS NULL OR jsonb_typeof(correction) <> 'object' THEN
            RAISE EXCEPTION '등장인물 결정 형태 위반: 초상 공개 회차 correction {reveal_from} 또는 {hidden}이 필요하다';
        END IF;
        IF (SELECT count(*) FROM jsonb_object_keys(correction)) <> 1 THEN
            RAISE EXCEPTION '등장인물 결정 형태 위반: reveal_from(1 이상 정수)과 hidden(true) 중 정확히 하나만 온다: %',
                correction;
        END IF;
        IF correction ? 'hidden' THEN
            IF correction->'hidden' <> 'true'::jsonb THEN
                RAISE EXCEPTION '등장인물 결정 형태 위반: hidden은 true뿐이다(보이게 하려면 해제한다)';
            END IF;
        ELSIF correction ? 'reveal_from' THEN
            IF NOT (jsonb_typeof(correction->'reveal_from') = 'number'
                    AND (correction->>'reveal_from') ~ '^[0-9]+$') THEN
                RAISE EXCEPTION '등장인물 결정 형태 위반: reveal_from은 1 이상의 정수다: %', correction;
            END IF;
            IF (correction->>'reveal_from')::numeric < 1 OR (correction->>'reveal_from')::numeric > 2147483647 THEN
                RAISE EXCEPTION '등장인물 결정 형태 위반: reveal_from은 1 이상의 정수다: %', correction;
            END IF;
        ELSE
            RAISE EXCEPTION '등장인물 결정 형태 위반: reveal_from(1 이상 정수)과 hidden(true) 중 하나가 필요하다: %',
                correction;
        END IF;
    ELSIF command_type = 'entity_split' THEN
        IF correction IS NULL OR jsonb_typeof(correction) <> 'object' THEN
            RAISE EXCEPTION '등장인물 결정 형태 위반: 나누기 correction {from_episode}가 필요하다';
        END IF;
        IF (SELECT count(*) FROM jsonb_object_keys(correction)) <> 1 OR NOT (correction ? 'from_episode')
           OR jsonb_typeof(correction->'from_episode') IS DISTINCT FROM 'number'
           OR (correction->>'from_episode') !~ '^[0-9]+$' THEN
            RAISE EXCEPTION '등장인물 결정 형태 위반: 나누기 correction은 {from_episode: <2 이상 정수>} 하나다: %',
                correction;
        END IF;
        -- 숫자 모양을 본 뒤에야 변환한다(한 조건식에 두면 PG가 변환을 먼저 할 수 있다).
        IF (correction->>'from_episode')::numeric < 2 OR (correction->>'from_episode')::numeric > 2147483647 THEN
            RAISE EXCEPTION '등장인물 결정 형태 위반: 기준 회차는 2화 이상이다 — 1화 기준이면 앞에 남는 회차가 없다: %',
                correction;
        END IF;
    ELSIF command_type IN ('entity_unmerge', 'cast_designate_clear', 'portrait_reveal_clear',
                           'entity_split_clear') THEN
        IF correction IS NOT NULL THEN
            RAISE EXCEPTION '등장인물 결정 형태 위반: %은 correction을 갖지 않는다(해제는 고칠 값이 없다): %',
                command_type, correction;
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
    ELSIF command_type IN ('entity_merge', 'entity_unmerge', 'cast_designate', 'cast_designate_clear',
                           'entity_split', 'entity_split_clear') THEN
        resolved_anime := split_part(target_key->>'entity_id', ':', 1)::bigint;  -- 형태 검사가 숫자를 보장한다
    END IF;
    IF resolved_anime IS NULL THEN
        RAISE EXCEPTION 'anime_id 해소 불가: % %', command_type, target_key;
    END IF;

    -- ── 등장인물 결정 6종 — 대기 중복 · 대상 상태 검사 · 적재 시점 스냅샷(FDH-355) ──────────────
    -- 거절 문구는 머리말 셋으로 시작한다 — 「등장인물 결정 형태 위반: 」(위) · 「등장인물 결정 대기 중: 」+명령 번호 ·
    -- 「등장인물 결정 거부: 」. 어드민은 머리말로 응답 코드를 고른다.
    IF command_type IN ('entity_merge', 'entity_unmerge', 'cast_designate', 'cast_designate_clear',
                        'portrait_reveal', 'portrait_reveal_clear', 'entity_split', 'entity_split_clear') THEN
        family_types := CASE
            WHEN command_type IN ('entity_merge', 'entity_unmerge') THEN ARRAY['entity_merge', 'entity_unmerge']
            WHEN command_type IN ('cast_designate', 'cast_designate_clear')
                THEN ARRAY['cast_designate', 'cast_designate_clear']
            WHEN command_type IN ('entity_split', 'entity_split_clear')
                THEN ARRAY['entity_split', 'entity_split_clear']
            ELSE ARRAY['portrait_reveal', 'portrait_reveal_clear']
        END;
        -- 한 대상에 같은 계열의 대기 결정은 하나다(PRD SD-9). 두 어드민이 동시에 적재해도 둘 다 통과하지 않게
        -- 대상 단위로 잠근 뒤 본다(트랜잭션 끝에 풀린다).
        PERFORM pg_advisory_xact_lock(hashtextextended(
            'fdh355:' || family_types[1] || ':' || resolved_anime::text || ':'
                || COALESCE(target_key->>'entity_id', target_key->>'cast_id'), 0));
        SELECT rc.command_id INTO pending_id
          FROM review_command rc
         WHERE rc.anime_id = resolved_anime
           AND NOT rc.fulfilled
           AND rc.canceled_at IS NULL
           AND rc.command_type = ANY (family_types)
           AND COALESCE(rc.target_key->>'entity_id', rc.target_key->>'cast_id')
               = COALESCE(enqueue_review_command.target_key->>'entity_id',
                          enqueue_review_command.target_key->>'cast_id')
         ORDER BY rc.created_at
         LIMIT 1;
        IF pending_id IS NOT NULL THEN
            RAISE EXCEPTION '등장인물 결정 대기 중: %', pending_id;
        END IF;

        IF command_type IN ('entity_merge', 'entity_unmerge', 'cast_designate', 'cast_designate_clear',
                           'entity_split', 'entity_split_clear') THEN
            SELECT e.entity_id, e.anime_id, e.kind, e.merged_into, e.merge_origin, e.merge_locked,
                   e.cast_designation
              INTO subject_row
              FROM entity e
             WHERE e.entity_id = target_key->>'entity_id';
            IF NOT FOUND OR subject_row.kind <> 'character' OR subject_row.anime_id <> resolved_anime THEN
                RAISE EXCEPTION '등장인물 결정 거부: 인물 엔티티가 없다: %', target_key->>'entity_id';
            END IF;
        END IF;

        IF command_type = 'entity_merge' THEN
            IF correction->>'into' = subject_row.entity_id THEN
                RAISE EXCEPTION '등장인물 결정 거부: 자기 자신으로는 묶을 수 없다: %', subject_row.entity_id;
            END IF;
            SELECT e.entity_id, e.anime_id, e.kind INTO into_row
              FROM entity e
             WHERE e.entity_id = correction->>'into';
            IF NOT FOUND OR into_row.kind <> 'character' THEN
                RAISE EXCEPTION '등장인물 결정 거부: 묶을 대상 인물 엔티티가 없다: %', correction->>'into';
            END IF;
            IF into_row.anime_id <> subject_row.anime_id THEN
                RAISE EXCEPTION '등장인물 결정 거부: 두 인물이 같은 작품의 인물이 아니다: % → %',
                    subject_row.entity_id, into_row.entity_id;
            END IF;
            -- 순환·사슬 길이·가면↔본명은 병합 간선 트리거(0171 `entity_merged_into_guard`)와 같은 판정이다. 판정을
            -- 다시 쓰지 않고 간선을 실제로 적어 본 뒤 되돌린다 — 거절 이유를 소화 실패가 아니라 적재 거부로
            -- 보여 주려는 것이고, 두 벌이 갈리면 적재는 통과하고 소화만 막히는 명령이 생긴다.
            BEGIN
                UPDATE entity SET merged_into = into_row.entity_id WHERE entity_id = subject_row.entity_id;
                RAISE EXCEPTION USING ERRCODE = 'YI355', MESSAGE = 'fdh355 dry-run';
            EXCEPTION
                WHEN SQLSTATE 'YI355' THEN
                    NULL;  -- 트리거가 받아들였다 — 적어 본 간선은 이 블록의 저장점과 함께 되돌려졌다.
                WHEN OTHERS THEN
                    guard_error := SQLERRM;
            END;
            IF guard_error IS NOT NULL THEN
                RAISE EXCEPTION '등장인물 결정 거부: %', CASE
                    WHEN guard_error LIKE '%cycle%'
                        THEN '이미 이 인물의 무리 안에 있는 인물로는 묶을 수 없다(순환)'
                    WHEN guard_error LIKE '%mask link%'
                        THEN '한쪽이 다른 쪽의 가면 이름이라 묶을 수 없다 — 가면과 본명은 묶지 않고 잇기만 한다'
                    WHEN guard_error LIKE '%too deep%'
                        THEN '묶음 사슬이 너무 길다(16단 초과)'
                    ELSE guard_error
                END;
            END IF;
        ELSIF command_type = 'entity_unmerge' THEN
            IF subject_row.merged_into IS NULL THEN
                RAISE EXCEPTION '등장인물 결정 거부: 묶여 있지 않아 풀 것이 없다: %', subject_row.entity_id;
            END IF;
        ELSIF command_type = 'cast_designate' THEN
            IF subject_row.merged_into IS NOT NULL THEN
                root_id := subject_row.merged_into;
                LOOP
                    SELECT e.merged_into INTO next_id FROM entity e WHERE e.entity_id = root_id;
                    EXIT WHEN next_id IS NULL OR depth >= 16;
                    root_id := next_id;
                    depth := depth + 1;
                END LOOP;
                RAISE EXCEPTION '등장인물 결정 거부: 묶인 인물에는 출연 목록을 지정하지 않는다 — 대표 인물(%)에 지정한다',
                    root_id;
            END IF;
            IF split_part(subject_row.entity_id, ':', 3) = 'iso' THEN
                RAISE EXCEPTION '등장인물 결정 거부: 이름이 확실하지 않은 임시 등록 인물에는 출연 목록을 지정하지 않는다 — 먼저 이름이 확실한 인물로 묶는다: %',
                    subject_row.entity_id;
            END IF;
            IF correction->>'cast_id' <> 'none' AND NOT EXISTS (
                SELECT 1 FROM character_cast c
                 WHERE c.anime_id = resolved_anime AND c.provenance_revision = correction->>'cast_id'
            ) THEN
                RAISE EXCEPTION '등장인물 결정 거부: 이 작품 출연 목록에 그 AniList 캐릭터가 없다: %',
                    correction->>'cast_id';
            END IF;
        ELSIF command_type = 'cast_designate_clear' THEN
            IF subject_row.cast_designation IS NULL THEN
                RAISE EXCEPTION '등장인물 결정 거부: 출연 목록 지정이 없어 해제할 것이 없다: %', subject_row.entity_id;
            END IF;
        ELSIF command_type = 'portrait_reveal' THEN
            IF NOT EXISTS (
                SELECT 1 FROM asset_character_image a
                 WHERE a.anime_id = resolved_anime AND a.provenance_revision = target_key->>'cast_id'
            ) THEN
                RAISE EXCEPTION '등장인물 결정 거부: 이 작품에 그 AniList 캐릭터의 초상이 없다: %',
                    target_key->>'cast_id';
            END IF;
        ELSIF command_type = 'portrait_reveal_clear' THEN
            IF NOT EXISTS (
                SELECT 1 FROM portrait_reveal_override o
                 WHERE o.anime_id = resolved_anime AND o.cast_id = target_key->>'cast_id'
            ) THEN
                RAISE EXCEPTION '등장인물 결정 거부: 정해 둔 초상 공개 회차가 없어 해제할 것이 없다: %',
                    target_key->>'cast_id';
            END IF;
        ELSIF command_type = 'entity_split' THEN
            IF EXISTS (SELECT 1 FROM entity_split s WHERE s.entity_id = subject_row.entity_id) THEN
                RAISE EXCEPTION '등장인물 결정 거부: 이미 나뉘어 있다 — 먼저 나누기를 해제한다: %',
                    subject_row.entity_id;
            END IF;
        ELSIF command_type = 'entity_split_clear' THEN
            IF NOT EXISTS (SELECT 1 FROM entity_split s WHERE s.entity_id = subject_row.entity_id) THEN
                RAISE EXCEPTION '등장인물 결정 거부: 나누기 규칙이 없어 해제할 것이 없다: %', subject_row.entity_id;
            END IF;
        END IF;

        -- 적재 시점의 지금 값(감사 전용). 초상 계열은 사람 값 행이 없으면 NULL이다(위장 금지).
        IF command_type IN ('entity_merge', 'entity_unmerge') THEN
            prior_snapshot := jsonb_build_object('merged_into', subject_row.merged_into,
                                                 'merge_origin', subject_row.merge_origin,
                                                 'merge_locked', subject_row.merge_locked);
        ELSIF command_type IN ('cast_designate', 'cast_designate_clear') THEN
            prior_snapshot := jsonb_build_object('cast_id', subject_row.cast_designation);
        ELSIF command_type IN ('entity_split', 'entity_split_clear') THEN
            SELECT jsonb_build_object('from_episode', s.from_episode, 'split_entity_id', s.split_entity_id)
              INTO prior_snapshot
              FROM entity_split s
             WHERE s.entity_id = subject_row.entity_id;
        ELSE
            SELECT jsonb_build_object('reveal_from', o.reveal_from, 'hidden', o.hidden)
              INTO prior_snapshot
              FROM portrait_reveal_override o
             WHERE o.anime_id = resolved_anime AND o.cast_id = target_key->>'cast_id';
        END IF;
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

-- ══════════════════════════════════════════════════════════════════════
-- contract.cancel_review_command — 나누기 2종 취소 사유 필수(0215 같은 시그니처 교체)
-- ══════════════════════════════════════════════════════════════════════
CREATE OR REPLACE FUNCTION contract.cancel_review_command(
    command_id UUID,
    reason TEXT DEFAULT NULL,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts        TIMESTAMPTZ := now();
    is_fulfilled  BOOLEAN;
    already_at    TIMESTAMPTZ;
    target_type   TEXT;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(취소자 감사)';
    END IF;

    -- 행 잠금 뒤 판정한다 — 조회와 갱신 사이에 소화가 끼면 취소가 소화분에 붙는다.
    SELECT rc.fulfilled, rc.canceled_at, rc.command_type INTO is_fulfilled, already_at, target_type
      FROM review_command rc
     WHERE rc.command_id = cancel_review_command.command_id
       FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION '취소 대상 명령이 없다: %', cancel_review_command.command_id;
    END IF;
    IF target_type IN ('entity_merge', 'entity_unmerge', 'cast_designate', 'cast_designate_clear',
                       'portrait_reveal', 'portrait_reveal_clear', 'entity_split', 'entity_split_clear') THEN
        IF is_fulfilled THEN
            RAISE EXCEPTION '등장인물 결정 거부: 이미 반영된 결정은 취소할 수 없다 — 반대 결정(풀기 · 지정 해제 · 공개 회차 해제 · 나누기 해제)을 내린다: %',
                cancel_review_command.command_id;
        END IF;
        IF already_at IS NULL
           AND btrim(COALESCE(cancel_review_command.reason, ''), E' \t\n\r\f\x0b 　') = '' THEN
            RAISE EXCEPTION '등장인물 결정 형태 위반: 취소 사유가 비었다 — 등장인물 결정의 취소에는 사유가 필요하다';
        END IF;
    END IF;
    IF is_fulfilled THEN
        RAISE EXCEPTION '이미 소화된 명령은 취소 대상이 아니다(회수는 역방향 명령 적재로 한다): %',
            cancel_review_command.command_id;
    END IF;
    IF already_at IS NOT NULL THEN
        RETURN true;  -- 이미 취소 상태 — 최초 스탬프 유지(멱등).
    END IF;

    UPDATE review_command rc
       SET canceled_at   = now_ts,
           canceled_by   = btrim(cancel_review_command.actor_name),
           cancel_reason = cancel_review_command.reason
     WHERE rc.command_id = cancel_review_command.command_id
       AND NOT rc.fulfilled
       AND rc.canceled_at IS NULL;
    RETURN true;
END;
$$;
REVOKE EXECUTE ON FUNCTION contract.cancel_review_command(UUID, TEXT, TEXT) FROM PUBLIC;

-- ══════════════════════════════════════════════════════════════════════
-- contract.v_character_identity — 0215 정의 + 끝에 나누기 열 셋(열 추가만이라 부여는 그대로 남는다)
-- ══════════════════════════════════════════════════════════════════════
CREATE OR REPLACE VIEW contract.v_character_identity
WITH (security_invoker = false) AS
SELECT
    e.anime_id,
    e.entity_id,
    COALESCE(
        (WITH RECURSIVE up(id, next_id, depth) AS (
             SELECT u.entity_id, u.merged_into, 0 FROM entity u WHERE u.entity_id = e.entity_id
             UNION ALL
             SELECT u.entity_id, u.merged_into, up.depth + 1
               FROM entity u JOIN up ON u.entity_id = up.next_id
              WHERE up.depth < 16
         )
         SELECT up.id FROM up WHERE up.next_id IS NULL LIMIT 1),
        e.entity_id) AS root_entity_id,
    e.merged_into,
    e.merge_origin,
    e.merge_locked,
    -- 이름이 확실한 인물인가(서술 지칭으로 임시 등록된 `…:character:iso:…`는 거짓) — 출연 지정 대상 판별.
    split_part(e.entity_id, ':', 3) <> 'iso' AS confident,
    e.name_class,
    e.cast_designation,
    (SELECT NULLIF(g.display_ko, '')
       FROM glossary_entry g
      WHERE g.anime_id = e.anime_id AND g.entity_id = e.entity_id AND g.withdrawn_at IS NULL) AS display_ko,
    -- 이름 행 전부(공개 회차 무관 — 검수자는 미래 이름까지 보고 판단한다), 공개 회차 이른 순.
    COALESCE(
        (SELECT jsonb_agg(jsonb_build_object(
                    'surface', n.display_name,
                    'reveal_episode', n.reveal_episode,
                    'is_real_name', n.is_real_name,
                    'mask_of', n.mask_of)
                ORDER BY n.reveal_episode, n.display_name)
           FROM entity_name n
          WHERE n.entity_id = e.entity_id),
        '[]'::jsonb) AS names,
    COALESCE(fc.fact_count, 0) AS fact_count,
    cg.cast_match,
    cg.match_kind AS cast_match_kind,
    COALESCE(cg.candidates, '[]'::jsonb) AS cast_candidates,
    COALESCE(cg.unmatched, false) AS cast_unmatched,
    COALESCE(cg.dropped, false) AS cast_dropped,
    cg.portrait_cast,
    cg.portrait_reveal,
    COALESCE(cg.portrait_gap, false) AS portrait_gap,
    ARRAY(SELECT s.reason FROM entity_suspicion s
           WHERE s.anime_id = e.anime_id AND s.subject = e.entity_id
           ORDER BY s.reason) AS suspicion_reasons,
    cg.observed_at,
    es.from_episode AS split_from_episode,   -- 이 엔티티가 나뉜 기준 회차(규칙이 없으면 NULL)
    es.split_entity_id AS split_into,        -- 기준 회차부터 이 엔티티 이름을 받는 새 인물
    src.entity_id AS split_source            -- 이 엔티티가 나누기로 생긴 새 인물이면 그 원래 엔티티
FROM entity e
LEFT JOIN cast_gate_entity cg
  ON cg.anime_id = e.anime_id AND cg.entity_id = e.entity_id
LEFT JOIN entity_split es ON es.entity_id = e.entity_id
LEFT JOIN entity_split src ON src.split_entity_id = e.entity_id
LEFT JOIN (
    -- 저장 키(fold_key)가 이 엔티티인 활성 판 사실 수 — 묶여 있던 동안 들어온 사실은 대표 키에 실린다.
    SELECT v.anime_id, f.fold_key, count(*)::int AS fact_count
      FROM delta_active_pointer p
      JOIN delta_version v
        ON v.anime_id = p.anime_id
       AND v.episode_ordinal = p.episode_ordinal
       AND v.block = p.block
       AND v.version = p.active_version
      JOIN delta_fact f ON f.delta_version_id = v.delta_version_id
     GROUP BY v.anime_id, f.fold_key
) fc ON fc.anime_id = e.anime_id AND fc.fold_key = e.entity_id
WHERE e.kind = 'character';

COMMENT ON VIEW contract.v_character_identity IS
    '등장인물 탭 — 인물 엔티티 1행(대표·이름 행 전부·묶음 출처와 잠금·출연 지정·한국어 표기·사실 수·대표 행의 출연 짝과 후보·신호 3종·정합 의심 사유·나누기 규칙과 그 출처)';
