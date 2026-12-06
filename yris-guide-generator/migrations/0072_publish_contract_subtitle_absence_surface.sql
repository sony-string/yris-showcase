-- 0072 · publish 소유 · contract 스키마 확장 — 자막 부재 확인 큐 + 파생 신호 표면
-- + `review_command` 어휘 12종(`subtitle_absence_confirm` 편입) + `enqueue_review_command` 재정의.
--
-- 백킹 raw 테이블은 subtitle 소유다(0070 `subtitle_absence_issue` + 0021·0071 `subtitle_derive_status`)
-- — DDL 비침범, 이 파일은 그 위 읽기 뷰와 쓰기 어휘만 등재한다(0033·0043·0045·0060 선례).
--
-- 존재 이유 둘.
--  ① **부재 확인 큐** — 「그 회차 자막이 없다」를 기계가 혼자 판정하지 않게 잡을 세우고 어드민에게
--     올리려면, 볼 표면과 확정할 명령이 있어야 한다. 자막 매핑 큐(0023 `v_mapping_queue`)를
--     일반화하지 않고 별도 뷰·별도 명령으로 낸다: 저쪽은 파일 단위로 「이 파일이 몇 화인가」를 묻고
--     이쪽은 회차 단위로 「이 회차엔 없는가」를 물어, 소비자 DTO도 해소 수단도 다르다(0043 선례).
--  ② **파생 신호 표면** — 자막 없이 만든 회차라는 사실이 기록에만 있고 읽는 곳이 없었다. 산출량
--     참고 신호(0071)도 같은 처지라 한 표면에 함께 싣는다. 둘 다 **비차단 읽기**다.
--
-- 0022·0023·0033·0043은 불변 장부라 고치지 않고 추가형 제약 교체·`CREATE OR REPLACE`로 얹는다.

-- ══════════════════════════════════════════════════════════════════════
-- v_subtitle_absence_queue — 자막 부재 확인 대기분(미확정만)
-- ══════════════════════════════════════════════════════════════════════
-- 컬럼 구성은 **어드민이 확정 여부를 판단할 최소 재료**다(스펙 문면 부재 — 판단 근거를 남긴다):
--   episode_ordinal = 확인 대상 회차(확정 명령의 target_key와 같은 키) ·
--   candidate_count = 그 회차를 주장하는 미확정 파일 수 — 0보다 크면 매핑 큐에 후보가 함께 올라
--                     있다는 뜻이라, 부재 확정 전에 그 후보들을 먼저 본다 ·
--   marker          = 왜 올라왔는지의 단서 ·
--   is_confirmed    = 산출값(이 뷰에선 항상 false) — 다른 큐와 행 형태를 맞춘다.
-- ⚠️ subs 엔트리 링크는 이 표면에 없다. 부재는 파일이 아니라 회차의 성질이라 걸 링크가 특정되지
--    않는다(엔트리는 시즌 폴더 단위다). 어드민이 소스를 열 진입점을 큐에서 바로 주려면 작품↔엔트리
--    링크의 영속이 선행이다 — 범위 밖(보고 사항).
CREATE OR REPLACE VIEW contract.v_subtitle_absence_queue AS
SELECT
    sai.anime_id,
    sai.source,
    sai.episode_ordinal,
    sai.candidate_count,
    sai.marker,
    sai.is_confirmed                      -- 산출값 — 이 뷰는 미확정분만
FROM subtitle_absence_issue sai
WHERE NOT sai.is_confirmed
ORDER BY sai.anime_id, sai.source, sai.episode_ordinal;

-- ══════════════════════════════════════════════════════════════════════
-- v_subtitle_derive_signal — 무자막 생성·산출량 참고 신호·격리 회차(비차단)
-- ══════════════════════════════════════════════════════════════════════
-- 정상 회차는 싣지 않는다 — 「봐 둘 것이 있는 회차」의 목록이지 전 회차 상태표가 아니다. 버퍼 회차도
-- 뺀다: 생성 대상이 아니라 검역 증거 공급용이라 확보 실패가 정상 범위이고, 그 사실은 구간 말단
-- delta의 증거 축소 마커가 따로 나른다.
CREATE OR REPLACE VIEW contract.v_subtitle_derive_signal AS
SELECT
    sds.anime_id,
    sds.episode_ordinal,
    sds.status,
    sds.is_fallback,                      -- 부재 확정을 거쳐 위키 산문만으로 만든 회차
    sds.isolated,
    sds.recall_signal,                    -- 산출량 참고 배지(게시 무영향)
    sds.recall_ratio,
    sds.recall_signal_ratio,              -- 판정 시 기준(감사 — 임계 변경 전후 대조)
    sds.dialogue_line_count,              -- 비율 분모(짧은 회차인지 판별 재료)
    sds.fact_count,
    sds.track,
    sds.marker
FROM subtitle_derive_status sds
WHERE NOT sds.is_buffer
  AND (sds.is_fallback OR sds.isolated OR sds.recall_signal)
ORDER BY sds.anime_id, sds.episode_ordinal;

-- ══════════════════════════════════════════════════════════════════════
-- review_command 어휘 12종 — `subtitle_absence_confirm` 편입
-- ══════════════════════════════════════════════════════════════════════
-- contracts.enums.COMMAND_TYPES와 **같은 12종**이어야 한다(코드 레이어 검증 병행).
-- 자막 매핑 교정(`mapping_correct`)과 별개 유형이다: target_key가 파일이 아니라 회차를 가리키고
-- (`{anime_id, source, episode_ordinal}`), 교정할 값이 없어 correction을 갖지 않는다 — 값을 고치는
-- 명령이 아니라 상태를 승인하는 명령이다.
ALTER TABLE review_command
    DROP CONSTRAINT IF EXISTS review_command_command_type_check;
ALTER TABLE review_command
    DROP CONSTRAINT IF EXISTS review_command_command_type_ck;
ALTER TABLE review_command
    ADD CONSTRAINT review_command_command_type_ck CHECK (
        command_type IN (
            'block_regen', 'delta_correct', 'soft_hide', 'retranslate',
            'glossary_correct', 'enrich_promote', 'enrich_reject', 'mapping_correct',
            'song_link_confirm', 'song_link_reject', 'source_mapping_correct',
            'subtitle_absence_confirm'
        )
    );

-- ══════════════════════════════════════════════════════════════════════
-- 쓰기 계약 ② 재정의 — `subtitle_absence_confirm` 편입(target_key/correction 형태 계약)
-- ══════════════════════════════════════════════════════════════════════
-- 0043 정의를 **같은 시그니처로 교체**한다(CREATE OR REPLACE — GRANT 유지). 바뀌는 것은 본문의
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
    IF command_type NOT IN ('block_regen', 'delta_correct', 'soft_hide', 'retranslate',
                            'glossary_correct', 'enrich_promote', 'enrich_reject', 'mapping_correct',
                            'song_link_confirm', 'song_link_reject', 'source_mapping_correct',
                            'subtitle_absence_confirm') THEN
        RAISE EXCEPTION 'command_type 무효: %', command_type;
    END IF;

    -- target_key 형태 검증(contracts.enums.validate_target_key와 **의미 동등**).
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
                           'subtitle_absence_confirm') THEN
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

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 뷰분(contract 스키마만, raw 미GRANT)
-- ══════════════════════════════════════════════════════════════════════
-- 쓰기 함수는 시그니처가 그대로라 기존 EXECUTE GRANT가 유지된다(재부여 불요).
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_subtitle_absence_queue TO yris_admin_api;
        GRANT SELECT ON contract.v_subtitle_derive_signal TO yris_admin_api;
    END IF;
END $$;
