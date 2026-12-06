-- 0081 · publish 소유 · review_command 어휘 13종(`soft_hide_release` 편입) + `enqueue_review_command` 재정의
--
-- 존재 이유: 억제(0079)에 **푸는 어휘**가 없으면 내림이 편도가 된다. 내림은 판정 명령(`soft_hide`)이
-- 남기고, 해제도 같은 계보의 명령으로 남아야 「누가 언제 왜 다시 올리기로 했나」가 내림과 같은
-- 장부에서 읽힌다 — 해제만 명령 밖에 두면 게시 판단의 절반이 감사에서 사라진다.
--
-- 대상 키는 내림과 **같은 뷰 4튜플**이고 correction은 없다: 값을 고치는 명령이 아니라 억제를
-- 거두는 명령이라 교정 페이로드가 성립하지 않는다(`subtitle_absence_confirm`과 같은 계보).
--
-- ⚠️ 명령은 **기록이지 집행이 아니다**. 억제 해제의 실제 집행은 쓰기 계약이 명령 적재와 한
--    트랜잭션으로 수행한다(내림이 `reject_views`에서 전이와 명령을 함께 커밋하는 것과 대칭) —
--    소화기는 그 사실을 확인하고 명령을 닫는다. 해제를 소화 시점으로 미루면 어드민이 푼 뒤에도
--    다음 잡이 돌 때까지 억제가 남아, 명시 해제의 의미가 「예약」으로 바뀐다.
--
-- 0022·0033·0043·0072는 불변 장부라 고치지 않고 추가형 제약 교체·`CREATE OR REPLACE`로 얹는다.

-- ══════════════════════════════════════════════════════════════════════
-- review_command 어휘 13종 — `soft_hide_release` 편입
-- ══════════════════════════════════════════════════════════════════════
-- contracts.enums.COMMAND_TYPES와 **같은 13종**이어야 한다(코드 레이어 검증 병행).
ALTER TABLE review_command
    DROP CONSTRAINT IF EXISTS review_command_command_type_check;
ALTER TABLE review_command
    DROP CONSTRAINT IF EXISTS review_command_command_type_ck;
ALTER TABLE review_command
    ADD CONSTRAINT review_command_command_type_ck CHECK (
        command_type IN (
            'block_regen', 'delta_correct', 'soft_hide', 'soft_hide_release', 'retranslate',
            'glossary_correct', 'enrich_promote', 'enrich_reject', 'mapping_correct',
            'song_link_confirm', 'song_link_reject', 'source_mapping_correct',
            'subtitle_absence_confirm'
        )
    );

-- ══════════════════════════════════════════════════════════════════════
-- 쓰기 계약 ② 재정의 — `soft_hide_release` 편입(target_key/correction 형태 계약)
-- ══════════════════════════════════════════════════════════════════════
-- 0072 정의를 **같은 시그니처로 교체**한다(CREATE OR REPLACE — GRANT 유지). 바뀌는 것은 본문의
-- 어휘·형태 검증뿐이다. contracts.enums.validate_target_key/validate_correction과 **의미 동등**.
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
    link_shape TEXT;                                       -- song_link_confirm 형태 판별('id'|'manual')
BEGIN
    IF actor_id IS NULL THEN
        RAISE EXCEPTION 'actor_id는 필수다(판정자 감사)';
    END IF;
    IF command_type NOT IN ('block_regen', 'delta_correct', 'soft_hide', 'soft_hide_release',
                            'retranslate',
                            'glossary_correct', 'enrich_promote', 'enrich_reject', 'mapping_correct',
                            'song_link_confirm', 'song_link_reject', 'source_mapping_correct',
                            'subtitle_absence_confirm') THEN
        RAISE EXCEPTION 'command_type 무효: %', command_type;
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
    INSERT INTO review_command(
        command_id, anime_id, command_type, target_key, correction, reason, actor_id, fulfilled, created_at)
    VALUES (new_id, resolved_anime, command_type, target_key, correction, reason, actor_id, false, now());
    RETURN new_id;
END;
$$;

-- 쓰기 함수는 시그니처가 그대로라 기존 EXECUTE GRANT가 유지된다(재부여 불요).
