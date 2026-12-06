-- 0033 · publish 소유 · contract 스키마 확장 — 계약 뷰 2종(v_anime_meta·v_song_link_queue)
-- + 쓰기 계약 ④(correct_anime_meta) + review_command 어휘 10종(링크 2종 편입).
--
-- 0023이 등재한 계약 표면(뷰 6종·쓰기 2종+검역 확인)에 publish 계약의 나머지 표면을 얹는다.
-- 백킹 raw 테이블은 **정본 소유가 갈린다** — DDL 비침범, 이 파일은 그 위 뷰·함수만 등재한다:
--   anime_meta·anime_meta_episode = (0026·0029) · song_link = (0027·0030) ·
--   episode_axis = (0003, ④ 회차 실재 검증의 축) · review_command = (0022).
-- 0022·0023은 **불변 장부**라 고치지 않고 여기서 추가형 ALTER·CREATE OR REPLACE로 얹는다(선례 0028).
--
-- ⚠️ 라이브 실행 검증은 전용 DB 적용으로 수행한다(0022·0023 선례 주석의 미검증 단서는 이 파일에
--    해당하지 않는다 — 적용 결과는 커밋 메시지·보고에 남긴다).

-- ══════════════════════════════════════════════════════════════════════
-- review_command 어휘 10종(링크 2종 `song_link_confirm|reject`)
-- ══════════════════════════════════════════════════════════════════════
-- 0022의 인라인 CHECK(PG 자동 명명 `review_command_command_type_check`)를 이름 있는 제약으로 교체한다.
-- contracts.enums.COMMAND_TYPES와 **같은 10종**이어야 한다(코드 레이어 검증 병행 — 공통 규약).
ALTER TABLE review_command
    DROP CONSTRAINT IF EXISTS review_command_command_type_check;
ALTER TABLE review_command
    DROP CONSTRAINT IF EXISTS review_command_command_type_ck;
ALTER TABLE review_command
    ADD CONSTRAINT review_command_command_type_ck CHECK (
        command_type IN (
            'block_regen', 'delta_correct', 'soft_hide', 'retranslate',
            'glossary_correct', 'enrich_promote', 'enrich_reject', 'mapping_correct',
            'song_link_confirm', 'song_link_reject'
        )
    );

-- ══════════════════════════════════════════════════════════════════════
-- v_anime_meta(30 소비 · FR-17 ④)
-- ══════════════════════════════════════════════════════════════════════
-- 행 단위 = **작품 대표 행(episode_ordinal NULL) + 회차 행**. 물리 백킹이 2테이블이라 형태는
-- **작품 축을 회차 행에 조인 + 작품 대표 행 UNION**이다.
--
-- ⚠️ 순수 UNION 금지(0026 노트): 회차 행의 작품 축 컬럼이 전부 NULL이 되면 산출식
--    `title_ko IS NULL`인 `title_ko_missing`이 **전 회차 행에서 참**이 되어 KO 미확보 잔량(MON-5)이
--    회차 수만큼 부푼다. 잔량 집계는 그 위에서 다시 **작품 대표 행 필터**로 좁힌다(중복 계상 방지).
--
-- ⚠️ `title_ko_missing`은 영속 컬럼이 아니라 산출값이다 — 수기 입력 시 자동 해소돼 잔량 오보가 없다.
--    회차 행에도 실릴 수밖에 없는 이유는 컬럼 집합이 행 종류와 무관하게 하나이기 때문이다(계약 고정).
CREATE OR REPLACE VIEW contract.v_anime_meta AS
WITH anime_keys AS (
    -- 대표 행의 모수는 **두 축의 합집합**이다: 회차 행만 있고 작품 축이 아직 없는 작품(수집 순서·
    -- 부분 실패)에서도 대표 행이 나와야 KO 미확보 잔량(대표 행 필터)이 그 작품을 빠뜨리지 않는다.
    SELECT anime_id FROM anime_meta
    UNION
    SELECT anime_id FROM anime_meta_episode
)
SELECT
    k.anime_id,
    am.title_native,
    am.title_romaji,
    am.title_english,
    am.title_ko,
    am.title_ko_provenance,
    (am.title_ko IS NULL)          AS title_ko_missing,   -- 산출식 — NOT NULL 계약 유지
    am.roster_resolution,
    NULL::INTEGER                  AS episode_ordinal,    -- NULL = 작품 대표 행
    NULL::TEXT                     AS episode_title_en,
    NULL::TEXT                     AS episode_title_en_provenance,
    NULL::TEXT                     AS episode_title_ko,
    NULL::TEXT                     AS episode_title_ko_provenance
FROM anime_keys k
LEFT JOIN anime_meta am ON am.anime_id = k.anime_id
UNION ALL
SELECT
    e.anime_id,                                            -- 회차 행의 작품 키는 회차 축에서(NOT NULL)
    am.title_native,
    am.title_romaji,
    am.title_english,
    am.title_ko,
    am.title_ko_provenance,
    (am.title_ko IS NULL)          AS title_ko_missing,   -- 작품 축 미수집(LEFT JOIN NULL)도 미확보 참
    am.roster_resolution,
    e.episode_ordinal,
    e.episode_title_en,
    e.episode_title_en_provenance,
    e.episode_title_ko,
    e.episode_title_ko_provenance
FROM anime_meta_episode e
LEFT JOIN anime_meta am ON am.anime_id = e.anime_id;      -- 조인(작품 축을 회차 행에 채움)

-- ══════════════════════════════════════════════════════════════════════
-- v_song_link_queue(소비 · FR-19)
-- ══════════════════════════════════════════════════════════════════════
-- `verify_state`는 산출값이다. 임계값(플랫폼별 재검증 주기)은 **뷰가 모른다** — 기한이 이미 행에
-- 있으므로(`verify_due_at` 영속) 뷰 산출과 재검증 대상 선정이 `now >= verify_due_at` 한 식을
-- 구조적으로 공유한다.
--
-- ⚠️ **판정 모수 = 최소 식별자를 쥔 행만**(`external_id IS NOT NULL` — 0030 due 인덱스 술어와 같은
--    식): 식별자 없는 행(수기 대기·사멸·수기 대기 해소 잔여)은 확인할 URL 자체가 없다. 이 술어가
--    빠지면 정리된 곡일수록 준수 경보(`failed`)가 쌓이는 역방향 오보가 된다.
-- ⚠️ `failed` = **기한 내 확인 실패·만료 초과**. 죽음(삭제·비공개) 감지는 이 값이 아니라
--    `status = 'removed'`가 표시한다 — 같은 뷰 안의 의미 중복 제거.
CREATE OR REPLACE VIEW contract.v_song_link_queue AS
SELECT
    sl.link_id,
    sl.anime_id,
    sl.song_key,
    sl.song_title,                                         -- 자체 수집 데이터(검색 응답 사본 아님)
    sl.artist,
    sl.platform,
    sl.url,                                                -- removed 행은 파기로 NULL
    sl.match_score,
    sl.status,
    sl.last_verified_at,
    sl.verify_due_at,
    CASE
        WHEN sl.external_id IS NULL   THEN 'ok'            -- 확인 대상 아님(식별자 없음)
        WHEN sl.verify_failed         THEN 'failed'
        WHEN now() >= sl.verify_due_at THEN 'due'
        ELSE 'ok'
    END                            AS verify_state,
    sl.platform_degraded
FROM song_link sl;

-- ══════════════════════════════════════════════════════════════════════
-- 쓰기 계약 ④ 메타 수기 교정(케이스 28·29)
-- ══════════════════════════════════════════════════════════════════════
-- **즉시 UPDATE**(잡 불요 — 검수 리드타임) + provenance='manual' + 교정 마커(대상 필드·마지막 교정
-- 시각 — 0029). 파급(로스터 재유도·재물질화 해당분)은 다음 증분 잡이 마커를 감지해 수행하고,
-- 소화 완료 시 **조건부 클리어**(compare-and-clear)한다 — 이 함수는 저장·마킹까지다.
--
-- ⚠️ 시그니처의 actor_id는 default 없음이나 PG는 default 파라미터 뒤 non-default를 금지한다 →
--    이름·타입·순서 보존을 위해 actor_id DEFAULT NULL + 본문 NOT NULL 강제(선례 = 0023 계약 ②).
-- ⚠️ SECURITY DEFINER: admin-api는 raw anime_meta GRANT가 없다(anti-corruption layer).
CREATE OR REPLACE FUNCTION contract.correct_anime_meta(
    anime_id BIGINT,
    field TEXT,
    value TEXT,
    episode_ordinal INTEGER DEFAULT NULL,
    actor_id BIGINT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts TIMESTAMPTZ := now();
BEGIN
    IF actor_id IS NULL THEN
        RAISE EXCEPTION 'actor_id는 필수다(§3 — 판정자 감사)';
    END IF;
    IF value IS NULL OR btrim(value) = '' THEN
        RAISE EXCEPTION '교정 값이 비었다(계약 ④ 검증): field=%', field;
    END IF;
    IF field NOT IN ('title_ko', 'episode_title_ko', 'episode_title_en') THEN
        RAISE EXCEPTION 'field enum 위반: %', field;
    END IF;

    IF field = 'title_ko' THEN
        -- 작품 축 — 행이 없으면 만든다(수집 전 수기 입력도 계약 ④의 정상 경로다: KO 미확보 잔량의
        -- 해소 채널이라 수집 완료를 기다리게 하면 표면이 무용해진다).
        INSERT INTO anime_meta (anime_id, title_ko, title_ko_provenance,
                                correction_field, corrected_at, updated_at)
        VALUES (correct_anime_meta.anime_id, value, 'manual', 'title_ko', now_ts, now_ts)
        -- 충돌 대상은 **제약 이름**으로 지목한다: 컬럼 목록 형태(`ON CONFLICT (anime_id)`)는 같은
        -- 이름의 함수 파라미터와 모호해져 실행 시 거부된다(라이브 적용 실측). 파라미터 이름은
        -- 계약이라 바꿀 수 없고, `#variable_conflict`는 함수 전체 해소를 흔든다.
        ON CONFLICT ON CONSTRAINT anime_meta_pkey DO UPDATE
            SET title_ko = EXCLUDED.title_ko,
                title_ko_provenance = 'manual',            -- 재수집 비덮어쓰기 보호 축
                correction_field = 'title_ko',
                corrected_at = now_ts,                     -- 마지막 교정 시각(compare-and-clear 판별값)
                updated_at = now_ts;
        RETURN true;
    END IF;

    -- 회차 축 — ordinal 필수 + **축 내 실재**(검증. 축 밖 회차 교정은 조용히 새 행을 만들지 않는다).
    IF episode_ordinal IS NULL THEN
        RAISE EXCEPTION '% 교정은 episode_ordinal 필수(계약 ④ 검증)', field;
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM episode_axis ea
        WHERE ea.anime_id = correct_anime_meta.anime_id
          AND ea.episode_ordinal = correct_anime_meta.episode_ordinal
    ) THEN
        RAISE EXCEPTION '축에 없는 회차 교정 요청: %', episode_ordinal;
    END IF;

    IF field = 'episode_title_ko' THEN
        INSERT INTO anime_meta_episode (anime_id, episode_ordinal,
                                        episode_title_ko, episode_title_ko_provenance,
                                        correction_field, corrected_at, updated_at)
        VALUES (correct_anime_meta.anime_id, correct_anime_meta.episode_ordinal,
                value, 'manual', 'episode_title_ko', now_ts, now_ts)
        ON CONFLICT ON CONSTRAINT anime_meta_episode_pkey DO UPDATE
            SET episode_title_ko = EXCLUDED.episode_title_ko,
                episode_title_ko_provenance = 'manual',
                correction_field = 'episode_title_ko',
                corrected_at = now_ts,
                updated_at = now_ts;
    ELSE
        INSERT INTO anime_meta_episode (anime_id, episode_ordinal,
                                        episode_title_en, episode_title_en_provenance,
                                        correction_field, corrected_at, updated_at)
        VALUES (correct_anime_meta.anime_id, correct_anime_meta.episode_ordinal,
                value, 'manual', 'episode_title_en', now_ts, now_ts)
        ON CONFLICT ON CONSTRAINT anime_meta_episode_pkey DO UPDATE
            SET episode_title_en = EXCLUDED.episode_title_en,
                episode_title_en_provenance = 'manual',    -- en 교정분도 재수집 비덮어쓰기
                correction_field = 'episode_title_en',
                corrected_at = now_ts,
                updated_at = now_ts;
    END IF;
    RETURN true;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- 쓰기 계약 ② 재정의 — 링크 2종 편입(target_key/correction 형태 계약)
-- ══════════════════════════════════════════════════════════════════════
-- 0023 정의를 **같은 시그니처로 교체**한다(CREATE OR REPLACE — GRANT 유지). 바뀌는 것은 본문의
-- 어휘·형태 검증뿐이다. contracts.enums.validate_target_key/validate_correction과 **의미 동등**.
--
-- ⚠️ `song_link_confirm`은 **target_key 형태가 correction 규칙을 가른다**: 후보 승인(`{link_id}`)은
--    correction 없음, 수기 신규(`{anime_id, song_key, platform}`)는 `{url}` 필수. 유형 단독 규칙으로
--    두면 url 없는 수기 신규가 통과해 소화 시점에 실패 마커로만 드러난다(적재 시점 거부가 계약이다).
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
                            'song_link_confirm', 'song_link_reject') THEN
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
    ELSIF command_type = 'mapping_correct' THEN
        IF correction IS NULL OR NOT (correction ? 'ordinal') THEN
            RAISE EXCEPTION 'mapping_correct correction {ordinal} 필수: %', correction;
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
-- GRANT — 신규 표면분(0023과 같은 규율: contract 스키마만, raw 미GRANT)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_anime_meta TO yris_admin_api;
        GRANT SELECT ON contract.v_song_link_queue TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.correct_anime_meta(BIGINT, TEXT, TEXT, INTEGER, BIGINT) TO yris_admin_api;
    END IF;
END $$;
