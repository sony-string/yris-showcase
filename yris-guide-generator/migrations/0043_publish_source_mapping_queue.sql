-- 0043 · publish 소유 · contract 스키마 확장 — 읽기 뷰 `v_source_mapping_queue`
-- + `review_command` 어휘 11종(`source_mapping_correct` 편입) + `enqueue_review_command` 재정의.
--
-- 백킹 raw 테이블은(collect) 소유다(0003 `episode_source_mapping` + 0038 확장) — DDL
-- 비침범, 이 파일은 그 위 뷰·함수만 등재한다(0033 선례).
--
-- 존재 이유: 스펙이 약속한 「TMDB 매핑 수동 교정 큐」가 **읽기 표면·쓰기 명령 둘 다 없는
-- 사서함**이었다. `v_mapping_queue`(0023)는 자막 전용(`subtitle_mapping_issue` 백킹)이라 이 테이블의
-- 미해소분은 어드민에게 보이지도, 확정할 수도 없었다(실검수의 1,220행은 테이블 직접 덤프였다).
-- 자막 큐를 일반화하는 대안은 소비자 DTO 파급이 과대해 기각됐다 — 자막 계약은 불변이고 여기에
-- **별도 뷰 + 별도 명령 유형**을 신설한다.
--
-- 0022·0023·0033은 불변 장부라 고치지 않고 추가형 제약 교체·`CREATE OR REPLACE`로 얹는다(선례 0033).

-- ══════════════════════════════════════════════════════════════════════
-- v_source_mapping_queue(소비) — 소스 매핑 미해소분(교정 큐)
-- ══════════════════════════════════════════════════════════════════════
-- 컬럼 구성은 **어드민이 통산화를 고를 수 있는 최소 재료**다(스펙 문면 부재 — 판단 근거를 남긴다):
--   source_key = 소스측 식별(TMDB는 `s{시즌}e{번호}` — 확정 명령의 target_key와 같은 키) ·
--   marker     = fail-loud 사유(0038 — 왜 실패했는지의 유일 단서) ·
--   source_revision = 소스 리비전(같은 키의 재수집 판별) ·
--   is_resolved = 산출값(`episode_ordinal IS NOT NULL`) — 이 뷰에선 항상 false.
-- `is_resolved`를 굳이 싣는 이유는 자막 큐(`v_mapping_queue`)와 **행 형태를 맞추기** 위해서다:
-- 두 큐의 소비자 DTO가 같은 필드로 해소 여부를 읽으면 큐 단위 구분이 필드 유무로 새지 않는다.
-- ⚠️ TMDB 회차 제목·방영일은 이 백킹에 없다(매핑 실패분은 축에 결합되지 않으므로 어디에도 영속되지
--    않는다). 어드민 육안 확인 재료를 뷰에 실으려면 실패분 소스 메타 영속이 선행이다 — 범위 밖.
CREATE OR REPLACE VIEW contract.v_source_mapping_queue AS
SELECT
    esm.anime_id,
    esm.source_id                        AS source,          -- 자막 큐의 `source`와 같은 이름 축
    esm.source_key,
    esm.marker,
    esm.provenance_revision              AS source_revision,
    (esm.episode_ordinal IS NOT NULL)    AS is_resolved       -- 산출값 — 이 뷰는 미해소분만
FROM episode_source_mapping esm
WHERE esm.episode_ordinal IS NULL;                            -- 미해소분만(0038 부분 인덱스와 같은 술어)

-- ══════════════════════════════════════════════════════════════════════
-- review_command 어휘 11종 — `source_mapping_correct` 편입
-- ══════════════════════════════════════════════════════════════════════
-- contracts.enums.COMMAND_TYPES와 **같은 11종**이어야 한다(코드 레이어 검증 병행 — 공통 규약).
-- 자막 교정(`mapping_correct`)과 **별개 유형**이다: target_key 형태가 다르고(`{anime_id, source,
-- source_key}` vs `{anime_id, source, entry, file}`) 소화 슬라이스도 다르다(collect vs subtitle).
ALTER TABLE review_command
    DROP CONSTRAINT IF EXISTS review_command_command_type_check;
ALTER TABLE review_command
    DROP CONSTRAINT IF EXISTS review_command_command_type_ck;
ALTER TABLE review_command
    ADD CONSTRAINT review_command_command_type_ck CHECK (
        command_type IN (
            'block_regen', 'delta_correct', 'soft_hide', 'retranslate',
            'glossary_correct', 'enrich_promote', 'enrich_reject', 'mapping_correct',
            'song_link_confirm', 'song_link_reject', 'source_mapping_correct'
        )
    );

-- ══════════════════════════════════════════════════════════════════════
-- 쓰기 계약 ② 재정의 — `source_mapping_correct` 편입(target_key/correction 형태 계약)
-- ══════════════════════════════════════════════════════════════════════
-- 0033 정의를 **같은 시그니처로 교체**한다(CREATE OR REPLACE — GRANT 유지). 바뀌는 것은 본문의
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
        RAISE EXCEPTION 'actor_id는 필수다(§3 — 판정자 감사)';
    END IF;
    IF command_type NOT IN ('block_regen', 'delta_correct', 'soft_hide', 'retranslate',
                            'glossary_correct', 'enrich_promote', 'enrich_reject', 'mapping_correct',
                            'song_link_confirm', 'song_link_reject', 'source_mapping_correct') THEN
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
    ELSIF command_type = 'source_mapping_correct' THEN
        -- 자막 교정과 형태가 다르다: 소스측 식별이 (엔트리,파일) 2값이 아니라 `source_key` 1값.
        IF NOT (target_key ? 'anime_id' AND target_key ? 'source'
                AND target_key ? 'source_key') THEN
            RAISE EXCEPTION 'source_mapping_correct target_key {anime_id,source,source_key} 필수: %',
                target_key;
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
                           'enrich_promote', 'enrich_reject', 'song_link_reject') THEN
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
        -- 정본 0012 glossary_entry는 KO 단일 축(lang 컬럼 없음, PK=(anime_id,entity_id)) — entity_id는
        -- 작품 네임스페이스로 전역 유일이라 lang 필터 불요(target_key.lang은 계약 검증만).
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

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 뷰분(0023·0033과 같은 규율: contract 스키마만, raw 미GRANT)
-- ══════════════════════════════════════════════════════════════════════
-- 쓰기 함수는 시그니처가 그대로라 기존 EXECUTE GRANT가 유지된다(재부여 불요).
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_source_mapping_queue TO yris_admin_api;
    END IF;
END $$;
