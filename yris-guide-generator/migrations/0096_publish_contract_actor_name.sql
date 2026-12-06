-- 0096 · publish 소유 · 행위자 = 어드민 이름(TEXT) 전환 — 전 행위자 열 + 전 쓰기 계약 함수 시그니처
--
-- 존재 이유: 행위자를 숫자로 적어 왔는데 그 숫자를 이름으로 풀어 줄 계정 표가 어디에도 없다.
-- 어드민 계정 체계가 서기 전까지 그 값은 아무도 해석할 수 없는 정수이고, 검수 화면은 「누가 이
-- 판정을 내렸나」를 영영 렌더할 수 없다. 실 데이터가 0인 지금이 축을 바꾸는 최저 비용 시점이라
-- **행위자 기록을 어드민 이름 문자열로 전환**한다 — 호출자가 이름을 그대로 넘기고, 표면은 조인
-- 없이 그 값을 싣는다.
--
-- ⚠️ **열 이름도 함께 정정한다**(`actor_id` → `actor_name`). 이름을 담는 열을 `_id`로 계속 부르면
--    그 열을 처음 보는 사람은 숫자 키를 기대하고, 어드민 서버는 해석 조인을 찾아 헤맨다. 값의
--    의미가 바뀌는 전환이라 이름이 따라가는 것이 정합이다(`released_by`·`suppressed_by`류의 `_by`
--    열은 애초에 축 중립이라 이름을 유지한다 — 담기는 값만 이름이 된다).
-- ⚠️ **함수는 `CREATE OR REPLACE`로 못 고친다.** 파라미터 **타입**이 바뀌면 PG는 교체가 아니라
--    오버로드를 만들고, 그 순간 같은 이름의 함수 둘이 서서 호출이 인자 타입으로 갈린다(옛 정의가
--    조용히 살아 있는 상태). 그래서 옛 시그니처를 **명시 DROP** 후 전문을 다시 세우고, DROP이
--    지운 EXECUTE 권한을 새 시그니처로 재부여한다.
-- ⚠️ 기존 값은 문자열 캐스트로 남긴다(`123` → `'123'`). 실 데이터가 없어 실질 무손실이고, 캐스트가
--    아니라 비우는 쪽을 고르면 「행위자를 알 수 없음」이 「행위자가 없었음」과 구분되지 않는다.
--
-- 동명이인·개명은 어드민 계정 체계가 도입될 때 다시 판단할 지점으로 남는다(그때 이 열은 계정
-- 참조로 한 번 더 옮겨 갈 수 있고, 그 이관 비용은 지금 이름을 못 쓰는 비용보다 작다).
--
-- 0016·0022·0044·0047·0067·0079·0087·0089·0092는 불변 장부라 고치지 않고 여기서 타입·이름을 옮긴다.

-- ══════════════════════════════════════════════════════════════════════
-- ① 행위자 열 — 이름 정정(재적용 멱등: 이미 옮긴 열은 건드리지 않는다)
-- ══════════════════════════════════════════════════════════════════════
DO $$
DECLARE
    r RECORD;
BEGIN
    FOR r IN SELECT * FROM (VALUES
        ('review_command',       'actor_id',             'actor_name'),
        ('onboarding_config',    'actor_id',             'actor_name'),
        ('glossary_manual_term', 'actor_id',             'actor_name'),
        ('anime_song',           'actor_id',             'actor_name'),
        ('anime_song',           'description_actor_id', 'description_actor_name')
    ) AS v(tbl, old_col, new_col) LOOP
        IF to_regclass(r.tbl) IS NOT NULL
           AND EXISTS (SELECT 1 FROM information_schema.columns c
                        WHERE c.table_name = r.tbl AND c.column_name = r.old_col)
           AND NOT EXISTS (SELECT 1 FROM information_schema.columns c
                            WHERE c.table_name = r.tbl AND c.column_name = r.new_col) THEN
            EXECUTE format('ALTER TABLE %I RENAME COLUMN %I TO %I', r.tbl, r.old_col, r.new_col);
        END IF;
    END LOOP;
END $$;

-- ══════════════════════════════════════════════════════════════════════
-- ② 행위자 열 — 타입 전환(기존 값 문자열 캐스트)
-- ══════════════════════════════════════════════════════════════════════
-- ⚠️ 뷰가 물고 있는 열은 타입을 못 바꾼다(PG는 뷰 의존 컬럼의 `ALTER TYPE`을 거부한다). 억제 목록
--    뷰가 내린 사람 열을 싣고 있으므로 **먼저 떨어뜨리고 전환 뒤 같은 정의로 다시 세운다**(0079
--    원문 그대로 — 컬럼 구성·술어 불변, 담기는 값만 이름이 된다).
DROP VIEW IF EXISTS contract.v_view_suppression;

-- 이미 TEXT인 열에 다시 걸어도 같은 결과다(재적용 멱등).
DO $$
DECLARE
    r RECORD;
BEGIN
    FOR r IN SELECT * FROM (VALUES
        ('review_command',       'actor_name'),
        ('review_command',       'canceled_by'),
        ('materialized_view',    'released_by'),
        ('materialized_view',    'quarantine_confirmed_by'),
        ('view_suppression',     'suppressed_by'),
        ('view_suppression',     'released_by'),
        ('onboarding_config',    'actor_name'),
        ('onboarding_config',    'withdrawn_by'),
        ('glossary_manual_term', 'actor_name'),
        ('anime_song',           'actor_name'),
        ('anime_song',           'description_actor_name')
    ) AS v(tbl, col) LOOP
        IF to_regclass(r.tbl) IS NOT NULL
           AND EXISTS (SELECT 1 FROM information_schema.columns c
                        WHERE c.table_name = r.tbl AND c.column_name = r.col
                          AND c.data_type <> 'text') THEN
            EXECUTE format('ALTER TABLE %I ALTER COLUMN %I TYPE TEXT USING %I::text',
                           r.tbl, r.col, r.col);
        END IF;
    END LOOP;
END $$;

-- 빈 이름은 「행위자를 적었다」와 「안 적었다」를 구분하지 못하게 만든다 — 계약 함수가 거르는
-- 규칙의 스키마측 이중 방어(레포의 코드·CHECK 병행 규약).
ALTER TABLE review_command DROP CONSTRAINT IF EXISTS review_command_actor_name_ck;
ALTER TABLE review_command ADD CONSTRAINT review_command_actor_name_ck
    CHECK (btrim(actor_name) <> '');
ALTER TABLE review_command DROP CONSTRAINT IF EXISTS review_command_canceled_by_ck;
ALTER TABLE review_command ADD CONSTRAINT review_command_canceled_by_ck
    CHECK (canceled_by IS NULL OR btrim(canceled_by) <> '');

-- 억제 목록 뷰 복원 — 0079 정의 그대로다(해제분은 싣지 않는다: 「지금 내려져 있는 것」의 목록이지
-- 내림 이력표가 아니다). GRANT는 DROP이 지웠으므로 아래 ⑤에서 다시 세운다.
CREATE OR REPLACE VIEW contract.v_view_suppression AS
SELECT
    vs.anime_id,
    vs.boundary_n,
    vs.lang,
    vs.block_type,
    vs.suppressed_at,
    vs.suppressed_by,
    vs.suppress_reason
FROM view_suppression vs
WHERE vs.released_at IS NULL;

-- ══════════════════════════════════════════════════════════════════════
-- ③ 옛 시그니처 DROP — 오버로드 공존 차단
-- ══════════════════════════════════════════════════════════════════════
DROP FUNCTION IF EXISTS contract.promote_views(JSONB, TEXT, BIGINT, TEXT);
DROP FUNCTION IF EXISTS contract.enqueue_review_command(TEXT, JSONB, JSONB, TEXT, BIGINT);
DROP FUNCTION IF EXISTS contract.confirm_quarantine_hold(JSONB, BIGINT);
DROP FUNCTION IF EXISTS contract.correct_anime_meta(BIGINT, TEXT, TEXT, INTEGER, BIGINT);
DROP FUNCTION IF EXISTS contract.register_manual_term(BIGINT, TEXT, TEXT, BIGINT);
DROP FUNCTION IF EXISTS contract.register_song(BIGINT, TEXT, TEXT, TEXT, TEXT, BIGINT);
DROP FUNCTION IF EXISTS contract.register_onboarding_config(
    BIGINT, TEXT, TEXT[], JSONB, BIGINT, JSONB, TEXT, BIGINT);
DROP FUNCTION IF EXISTS contract.withdraw_onboarding_config(BIGINT, TEXT, BIGINT);
DROP FUNCTION IF EXISTS contract.release_suppression(JSONB, BIGINT, TEXT);
DROP FUNCTION IF EXISTS contract.cancel_review_command(UUID, TEXT, BIGINT);
DROP FUNCTION IF EXISTS contract.describe_song(BIGINT, TEXT, TEXT, TEXT, BIGINT);

-- ══════════════════════════════════════════════════════════════════════
-- ④ 쓰기 계약 전문 재정의 — 행위자 인자만 이름 문자열로 바뀐다
-- ══════════════════════════════════════════════════════════════════════
-- 아래 11개 함수의 본문은 직전 정본(0080·0081·0023·0033·0045·0082·0088·0079·0089·0092)과 **행위자
-- 축 말고는 한 줄도 다르지 않다**. 검증 문면만 「비었는가」로 넓힌다 — 이름 축에서는 NULL과 공백이
-- 같은 결손이고, 공백 이름이 통과하면 감사 열이 있는데 읽을 수 없는 행이 생긴다.

-- ── 계약 ① 상태 전이(내림 = 억제 장부 기록. 0080 전문) ────────────────
CREATE OR REPLACE FUNCTION contract.promote_views(
    view_keys JSONB,
    target_status TEXT,
    actor_name TEXT,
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
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(판정자 감사)';
    END IF;
    IF target_status = 'approved' THEN
        -- 전체 원자 + 실제 전이 수 재검("요청 뷰 수 ≠ RETURNING 행 수 → 전량 롤백").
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
            released_by = actor_name, released_at = now_ts
        FROM jsonb_to_recordset(view_keys)
             AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
        WHERE mv.anime_id = r.anime_id AND mv.boundary_n = r.boundary_n
          AND mv.lang = r.lang AND mv.block_type = r.block_type
          AND mv.status = 'draft'
          AND mv.signal_forward_bleed AND mv.gate1_passed AND mv.gate2_passed
        RETURNING mv.anime_id, mv.boundary_n, mv.lang, mv.block_type;

    ELSIF target_status IN ('published', 'hidden', 'draft') THEN
        -- 전이와 장부 기록이 한 문장이다 — 데이터 변경 CTE는 참조 여부와 무관하게 정확히 한 번
        -- 실행되므로, 전이한 행만이 장부에 오르고 전이가 롤백되면 기록도 함께 사라진다.
        RETURN QUERY
        WITH upd AS (
            UPDATE materialized_view mv
            SET status = target_status,
                published_at = CASE WHEN target_status = 'published' THEN now_ts ELSE mv.published_at END
            FROM jsonb_to_recordset(view_keys)
                 AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
            WHERE mv.anime_id = r.anime_id AND mv.boundary_n = r.boundary_n
              AND mv.lang = r.lang AND mv.block_type = r.block_type
              AND ((target_status = 'published' AND mv.status = 'approved'
                    -- 억제 중인 뷰는 게시 마킹도 받지 않는다. 큐가 이미 거르지만 어드민은 이 함수를
                    -- 직접 부르므로, 큐를 읽은 뒤 내림이 끼어든 창에서 마킹만 통과하면 장부는
                    -- 「내려짐」인데 행은 published가 되고 게시 상한이 그 회차를 다시 가리킨다.
                    AND NOT EXISTS (SELECT 1 FROM view_suppression vs
                                     WHERE vs.anime_id = mv.anime_id AND vs.boundary_n = mv.boundary_n
                                       AND vs.lang = mv.lang AND vs.block_type = mv.block_type
                                       AND vs.released_at IS NULL))
                -- 게시본이 실재하는 뷰만 내린다. 판정을 주는 값은 상태 이름이 아니라 **게시 시각**이다:
                -- 재생성된 게시본은 draft → validated → approved를 걸어 올라가는 동안에도 계속
                -- 서빙되므로, 그 세 칸 전부가 내림 대상이다. 게시 이력 없는 행은 제외(내릴 게시본이 없다).
                OR (target_status = 'hidden'    AND (mv.status = 'published'
                                                 OR (mv.status IN ('draft', 'validated', 'approved')
                                                     AND mv.published_at IS NOT NULL)))
                OR (target_status = 'draft'     AND mv.status IN ('validated', 'approved')))
            RETURNING mv.anime_id, mv.boundary_n, mv.lang, mv.block_type
        ), ledger AS (
            INSERT INTO view_suppression (
                anime_id, boundary_n, lang, block_type, suppressed_at, suppressed_by, suppress_reason)
            SELECT u.anime_id, u.boundary_n, u.lang, u.block_type, now_ts, actor_name, reason
            FROM upd u
            WHERE target_status = 'hidden'
            -- 충돌 대상을 적지 않는다: 이 함수의 반환 컬럼이 4튜플과 같은 이름이라 대상 목록의
            -- 컬럼명이 plpgsql 변수와 모호해진다(적으면 실행 시 거부). 대상 없는 DO NOTHING은 이
            -- 표의 유니크 색인 두 개(무작위 UUID 기본키 · 활성 억제 부분 유니크) 중 실제로 부딪칠
            -- 수 있는 하나 — 「이미 억제 중」 — 를 정확히 가리킨다.
            ON CONFLICT DO NOTHING
            RETURNING 1
        )
        SELECT u.anime_id, u.boundary_n, u.lang, u.block_type FROM upd u;

    ELSE
        RAISE EXCEPTION 'unknown target_status: %', target_status;
    END IF;
END;
$$;

-- ── 계약 ② 명령 적재(어휘 13종. 0081 전문) ────────────────────────────
CREATE OR REPLACE FUNCTION contract.enqueue_review_command(
    command_type TEXT,
    target_key JSONB,
    correction JSONB DEFAULT NULL,
    reason TEXT DEFAULT NULL,
    actor_name TEXT DEFAULT NULL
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
        command_id, anime_id, command_type, target_key, correction, reason, actor_name,
        fulfilled, created_at)
    VALUES (new_id, resolved_anime, command_type, target_key, correction, reason, btrim(actor_name),
            false, now());
    RETURN new_id;
END;
$$;

-- ── 계약 ①-부속 검역 유지 확인(0023 전문) ─────────────────────────────
CREATE OR REPLACE FUNCTION contract.confirm_quarantine_hold(
    view_keys JSONB,
    actor_name TEXT
) RETURNS TABLE(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts TIMESTAMPTZ := now();
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(확인자 감사)';
    END IF;
    RETURN QUERY
    UPDATE materialized_view mv
    SET quarantine_confirmed_by = btrim(actor_name),
        quarantine_confirmed_at = now_ts             -- 상태 전이 없음(격리 유지)
    FROM jsonb_to_recordset(view_keys)
         AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
    WHERE mv.anime_id = r.anime_id AND mv.boundary_n = r.boundary_n
      AND mv.lang = r.lang AND mv.block_type = r.block_type
      AND mv.signal_forward_bleed                -- 검역 뷰만(대상 아님 = 0행 거부)
    RETURNING mv.anime_id, mv.boundary_n, mv.lang, mv.block_type;
END;
$$;

-- ── 계약 ③ 적재 취소(0089 전문) ──────────────────────────────────────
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
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(취소자 감사)';
    END IF;

    -- 행 잠금 뒤 판정한다 — 조회와 갱신 사이에 소화가 끼면 취소가 소화분에 붙는다.
    SELECT rc.fulfilled, rc.canceled_at INTO is_fulfilled, already_at
      FROM review_command rc
     WHERE rc.command_id = cancel_review_command.command_id
       FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION '취소 대상 명령이 없다: %', cancel_review_command.command_id;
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

-- ── 계약 ④ 메타 수기 교정(0033 전문) ─────────────────────────────────
CREATE OR REPLACE FUNCTION contract.correct_anime_meta(
    anime_id BIGINT,
    field TEXT,
    value TEXT,
    episode_ordinal INTEGER DEFAULT NULL,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts TIMESTAMPTZ := now();
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(판정자 감사)';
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
        -- 이름의 함수 파라미터와 모호해져 실행 시 거부된다(라이브 적용 실측).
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

-- ── 계약 ⑤ 비인물 수기 사전 등재·교정(0045 전문) ──────────────────────
CREATE OR REPLACE FUNCTION contract.register_manual_term(
    anime_id BIGINT,
    surface_en TEXT,
    display_ko TEXT,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts TIMESTAMPTZ := now();
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(등재자 감사)';
    END IF;
    IF surface_en IS NULL OR btrim(surface_en) = '' THEN
        RAISE EXCEPTION '등재 표면이 비었다(계약 ⑤ 검증)';
    END IF;
    IF display_ko IS NULL OR btrim(display_ko) = '' THEN
        RAISE EXCEPTION '등재 표기가 비었다(계약 ⑤ 검증): surface_en=%', surface_en;
    END IF;

    INSERT INTO glossary_manual_term (anime_id, surface_en, display_ko, actor_name,
                                      created_at, updated_at)
    VALUES (register_manual_term.anime_id, btrim(surface_en), btrim(display_ko),
            btrim(register_manual_term.actor_name), now_ts, now_ts)
    ON CONFLICT ON CONSTRAINT glossary_manual_term_pkey DO UPDATE
        SET surface_en = EXCLUDED.surface_en,   -- 원 표면도 최신 입력으로(정규화 키는 불변 — 생성 열)
            display_ko = EXCLUDED.display_ko,   -- 교정 = 재등록(사람 권위 최신값)
            actor_name = EXCLUDED.actor_name,
            updated_at = now_ts;
    RETURN true;
END;
$$;

-- ── 계약 ⑥ 곡 수기 등재·교정 + 원천 자동 승격(0082 전문) ──────────────
CREATE OR REPLACE FUNCTION contract.register_song(
    anime_id BIGINT,
    title TEXT,
    artist TEXT,
    kind TEXT,
    episode_range TEXT,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    -- 파이썬 `str.strip`과 같은 절단 집합(스페이스·탭·개행·NBSP·전각공백).
    ws         TEXT := E' \t\n\r\f\v\u00A0\u3000';
    max_ord    INTEGER := 2147483647;    -- INTEGER 상한(`anime_song` 컬럼 타입) — 캐스트 전 가드
    now_ts     TIMESTAMPTZ := now();
    clean_title TEXT;
    clean_range TEXT;
    segments   TEXT[];
    segment    TEXT;
    parts      TEXT[];
    seg_start  INTEGER;
    seg_end    INTEGER;
    min_start  INTEGER := NULL;
    max_end    INTEGER := NULL;
    open_ended BOOLEAN := false;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(등재자 감사)';
    END IF;
    clean_title := btrim(COALESCE(title, ''), ws);
    IF clean_title = '' THEN
        RAISE EXCEPTION '곡명이 비었다(계약 ⑥ 검증)';
    END IF;
    IF kind IS NULL OR kind NOT IN ('OP', 'ED', 'insert') THEN
        RAISE EXCEPTION '곡 종류 어휘 밖: %(OP|ED|insert)', kind;
    END IF;
    clean_range := btrim(COALESCE(episode_range, ''), ws);
    IF clean_range = '' THEN
        RAISE EXCEPTION '회차 범위가 비었다(계약 ⑥ 검증): title=%', clean_title;
    END IF;

    segments := regexp_split_to_array(clean_range, ',');
    FOREACH segment IN ARRAY segments LOOP
        -- 구간 안 공백을 먼저 턴다(정규식 통과 후 캐스트에서 터지는 경로 차단).
        segment := regexp_replace(segment, '[[:space:]]', '', 'g');
        IF segment !~ '^\d{1,10}(-\d{0,10})?$' THEN
            RAISE EXCEPTION '회차 범위 해석 불가: %(형태 = N · N-M · N- · 쉼표 다구간)', clean_range;
        END IF;
        parts := regexp_split_to_array(segment, '-');
        IF length(parts[1]) > 10 OR parts[1]::NUMERIC > max_ord THEN
            RAISE EXCEPTION '통산 회차 상한 초과: %', clean_range;
        END IF;
        seg_start := parts[1]::INTEGER;
        IF array_length(parts, 1) = 1 THEN
            seg_end := seg_start;                       -- 단일 회차
        ELSIF parts[2] = '' THEN
            seg_end := NULL; open_ended := true;        -- `N-` 개방 범위(방영 중)
        ELSE
            IF parts[2]::NUMERIC > max_ord THEN
                RAISE EXCEPTION '통산 회차 상한 초과: %', clean_range;
            END IF;
            seg_end := parts[2]::INTEGER;
        END IF;
        IF seg_start < 1 THEN
            RAISE EXCEPTION '통산 회차는 1-기반이다: %', clean_range;
        END IF;
        IF seg_end IS NOT NULL AND seg_end < seg_start THEN
            RAISE EXCEPTION '구간의 끝이 시작보다 앞선다: %', clean_range;
        END IF;
        min_start := LEAST(COALESCE(min_start, seg_start), seg_start);
        IF seg_end IS NOT NULL THEN
            max_end := GREATEST(COALESCE(max_end, seg_end), seg_end);
        END IF;
    END LOOP;
    IF min_start IS NULL THEN
        RAISE EXCEPTION '회차 범위 해석 불가: %', clean_range;
    END IF;
    IF open_ended THEN
        max_end := NULL;                                -- 미상을 숫자로 채우지 않는다
    END IF;

    INSERT INTO anime_song (anime_id, title, kind, artist, start_ordinal, end_ordinal,
                            episode_range, provenance, actor_name, created_at, updated_at)
    VALUES (register_song.anime_id, clean_title, kind, btrim(COALESCE(artist, ''), ws),
            min_start, max_end, clean_range, 'manual',
            btrim(register_song.actor_name), now_ts, now_ts)
    ON CONFLICT ON CONSTRAINT anime_song_pkey DO UPDATE
        SET kind = EXCLUDED.kind,
            artist = EXCLUDED.artist,
            start_ordinal = EXCLUDED.start_ordinal,
            end_ordinal = EXCLUDED.end_ordinal,
            episode_range = EXCLUDED.episode_range,
            provenance = 'manual',              -- 재등록도 사람 권위(재수집이 덮지 않는 표지 유지)
            actor_name = EXCLUDED.actor_name,
            updated_at = now_ts;

    -- 곡 목록 원천 자동 승격 — 선언이 없던 작품에만. 블록 합류는 중복을 만들지 않는다(등록 함수가
    -- 선택 집합의 중복을 거부하므로 여기서 두 번 넣으면 다음 재등록이 그 행을 못 고친다).
    -- 감사 스탬프는 등록 설정의 기존 축을 쓴다: `actor_name`은 「이 설정을 마지막으로 쓴 사람」이고
    -- (재등록도 같은 의미로 덮는다) `updated_at`은 그 시각이다.
    UPDATE onboarding_config oc
       SET music_source = 'manual',
           block_selection = CASE
               WHEN 'music-releases' = ANY(oc.block_selection) THEN oc.block_selection
               -- 캐스트를 붙여야 문자열 하나를 원소로 붙인다(없으면 배열 리터럴로 읽어 거부된다).
               ELSE oc.block_selection || 'music-releases'::TEXT
           END,
           actor_name = btrim(register_song.actor_name),
           updated_at = now_ts
     WHERE oc.anime_id = register_song.anime_id
       AND oc.music_source = 'none';

    RETURN true;
END;
$$;

-- ── 곡 해설 갱신(0092 전문) ──────────────────────────────────────────
CREATE OR REPLACE FUNCTION contract.describe_song(
    anime_id BIGINT,
    title TEXT,
    description TEXT,
    description_lang TEXT,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    -- 파이썬 `str.strip`과 같은 절단 집합(스페이스·탭·개행·NBSP·전각공백).
    ws          TEXT := E' \t\n\r\f\v\u00A0\u3000';
    now_ts      TIMESTAMPTZ := now();
    clean_title TEXT;
    clean_desc  TEXT;
    clean_lang  TEXT;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(해설 교정자 감사)';
    END IF;
    clean_title := btrim(COALESCE(title, ''), ws);
    IF clean_title = '' THEN
        RAISE EXCEPTION '곡명이 비었다(계약 ⑥ 검증)';
    END IF;
    clean_desc := btrim(COALESCE(description, ''), ws);
    clean_lang := btrim(COALESCE(describe_song.description_lang, ''), ws);
    IF clean_desc = '' THEN
        clean_lang := '';                     -- 삭제 = 설명·태그를 함께 비운다
    ELSIF clean_lang NOT IN ('ko', 'en') THEN
        RAISE EXCEPTION '설명 입력 언어 어휘 밖: %(ko|en)', clean_lang;
    END IF;

    UPDATE anime_song s
       SET description             = clean_desc,
           description_lang        = clean_lang,
           description_actor_name  = btrim(describe_song.actor_name),
           description_updated_at  = now_ts
     WHERE s.anime_id = describe_song.anime_id
       AND s.title = clean_title;
    IF NOT FOUND THEN
        -- 곡 정체는 카탈로그 축이다 — 설명만으로 행을 만들면 수집이 모르는 곡이 뷰에 실린다.
        RAISE EXCEPTION '설명을 달 곡이 없다(먼저 등재): anime=%, title=%',
            describe_song.anime_id, clean_title;
    END IF;
    RETURN true;
END;
$$;

-- ── 작품 등록·재등록(0088 전문) ──────────────────────────────────────
CREATE OR REPLACE FUNCTION contract.register_onboarding_config(
    anime_id BIGINT,
    wiki_entrypoint TEXT,
    block_selection TEXT[],
    anilist_media_ids JSONB,
    tmdb_series_id BIGINT DEFAULT NULL,
    source_toggles JSONB DEFAULT NULL,
    music_source TEXT DEFAULT 'none',
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    -- 파이썬 `str.strip`과 같은 절단 집합(스페이스·탭·개행·비분할 공백·전각 공백).
    ws          TEXT := E' \t\n\r\f\v\u00A0\u3000';
    now_ts      TIMESTAMPTZ := now();
    clean_host  TEXT;
    clean_ids   JSONB;
    clean_tog   JSONB := COALESCE(register_onboarding_config.source_toggles, '{}'::jsonb);
    clean_music TEXT := COALESCE(NULLIF(btrim(register_onboarding_config.music_source), ''), 'none');
    n_total     INT;
    n_seasons   INT;
    n_valid     INT;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(등록자 감사)';
    END IF;

    -- ── 위키 진입점 ──────────────────────────────────────────────
    clean_host := btrim(COALESCE(register_onboarding_config.wiki_entrypoint, ''), ws);
    IF clean_host = '' THEN
        RAISE EXCEPTION '위키 진입점이 비었다(필수 재료 — 결손 설정으로는 블록을 하나도 만들지 못한다)';
    END IF;
    IF clean_host ~ '[/[:space:]]' THEN
        RAISE EXCEPTION '위키 진입점은 호스트 단독이다(스킴·경로 금지): %', clean_host;
    END IF;

    -- ── 블록 선택 집합(생성 모수) ────────────────────────────────
    IF register_onboarding_config.block_selection IS NULL
       OR cardinality(register_onboarding_config.block_selection) = 0 THEN
        RAISE EXCEPTION '블록 선택 집합이 비었다(필수 재료 — 생성 모수가 공집합이면 잡은 뷰 0행으로 성공한다)';
    END IF;
    IF EXISTS (
        SELECT 1 FROM unnest(register_onboarding_config.block_selection) AS b(value)
        WHERE b.value NOT IN (
            'episode-summary', 'character-graph', 'season-summary', 'clue-board', 'timeline',
            'music-releases', 'world-memo', 'battle-record', 'deduction-board', 'ability-table')
    ) THEN
        RAISE EXCEPTION '블록 어휘 밖 값: %', register_onboarding_config.block_selection;
    END IF;
    IF cardinality(register_onboarding_config.block_selection)
       <> (SELECT count(DISTINCT b.value) FROM unnest(register_onboarding_config.block_selection) AS b(value))
    THEN
        RAISE EXCEPTION '블록 선택 집합에 중복이 있다: %', register_onboarding_config.block_selection;
    END IF;

    -- ── AniList 시즌별 id 목록 ───────────────────────────────────
    IF register_onboarding_config.anilist_media_ids IS NULL
       OR jsonb_typeof(register_onboarding_config.anilist_media_ids) <> 'array'
       OR jsonb_array_length(register_onboarding_config.anilist_media_ids) = 0 THEN
        RAISE EXCEPTION 'AniList 미디어 id 목록이 비었다(형태 = [{"season": n, "media_id": n}, ...] — '
                        '자막·캐릭터 이미지 축이 이 값 없이는 서지 않는다)';
    END IF;
    -- 양성 판정 개수 대조 — 「위반 원소 없음」으로 쓰면 키가 통째로 빠진 원소를 통과시킨다.
    n_total := jsonb_array_length(register_onboarding_config.anilist_media_ids);
    n_valid := jsonb_array_length(jsonb_path_query_array(
        register_onboarding_config.anilist_media_ids,
        '$[*] ? (@.type() == "object"
                 && @.season.type() == "number" && @.season >= 1 && @.season.floor() == @.season
                 && @.media_id.type() == "number" && @.media_id >= 1
                 && @.media_id.floor() == @.media_id)'));
    IF n_valid <> n_total THEN
        RAISE EXCEPTION 'AniList 목록 원소 형태 위반(각 원소 = {"season": 양의 정수, "media_id": 양의 정수}): %',
            register_onboarding_config.anilist_media_ids;
    END IF;
    SELECT count(*), count(DISTINCT (e->>'season')::int)
      INTO n_total, n_seasons
      FROM jsonb_array_elements(register_onboarding_config.anilist_media_ids) e;
    IF n_total <> n_seasons THEN
        -- 한 시즌에 두 id면 어느 쪽으로 자막을 뒤질지가 호출 순서로 갈린다(조용한 비결정).
        RAISE EXCEPTION 'AniList 목록에 시즌 중복이 있다: %',
            register_onboarding_config.anilist_media_ids;
    END IF;
    -- 정규형으로 접어 저장한다 — 여분 키를 그대로 두면 읽는 쪽이 계약 밖 필드에 의존하게 된다.
    SELECT jsonb_agg(jsonb_build_object('season', (e->>'season')::int,
                                        'media_id', (e->>'media_id')::int)
                     ORDER BY (e->>'season')::int)
      INTO clean_ids
      FROM jsonb_array_elements(register_onboarding_config.anilist_media_ids) e;

    -- ── TMDB 시리즈 id(선택 — 없으면 한국어 회차 제목을 수집하지 않는다) ──
    IF register_onboarding_config.tmdb_series_id IS NOT NULL
       AND register_onboarding_config.tmdb_series_id < 1 THEN
        RAISE EXCEPTION 'TMDB 시리즈 id는 양의 정수다: %', register_onboarding_config.tmdb_series_id;
    END IF;

    -- ── 소스 토글(어휘 2종 · boolean 값) ─────────────────────────
    IF jsonb_typeof(clean_tog) <> 'object' THEN
        RAISE EXCEPTION '소스 토글은 객체다: %', clean_tog;
    END IF;
    IF jsonb_array_length(jsonb_path_query_array(
            clean_tog,
            '$.keyvalue() ? ((@.key == "subs" || @.key == "anilist_image")
                             && @.value.type() == "boolean")'))
       <> jsonb_array_length(jsonb_path_query_array(clean_tog, '$.keyvalue()')) THEN
        RAISE EXCEPTION '소스 토글 어휘·값 위반(어휘 = subs·anilist_image, 값 = boolean): %', clean_tog;
    END IF;

    -- 삽입곡 원천 선언(소스 토글과 다른 축) — 어휘 밖 값은 거부한다. `none`으로 조용히 접으면
    -- 오타 하나가 그 작품의 삽입곡 블록을 영영 못 고르게 만들고 아무도 이유를 모른다.
    IF clean_music NOT IN ('none', 'wiki_catalog', 'manual') THEN
        RAISE EXCEPTION '삽입곡 원천 어휘 밖 값(none|wiki_catalog|manual): %', clean_music;
    END IF;
    IF clean_music = 'none'
       AND 'music-releases' = ANY(register_onboarding_config.block_selection) THEN
        -- 원천 없는 작품이 이 블록을 고르면 잡은 완주하면서 그 블록만 빈 채로 남는다(조용한 0).
        RAISE EXCEPTION '삽입곡 블록을 골랐으나 곡 목록 원천 선언이 없다(music_source = none)';
    END IF;

    INSERT INTO onboarding_config (
        anime_id, wiki_entrypoint, block_selection, source_toggles,
        anilist_media_ids, tmdb_series_id, music_source, actor_name, updated_at)
    VALUES (
        register_onboarding_config.anime_id, clean_host,
        register_onboarding_config.block_selection, clean_tog,
        clean_ids, register_onboarding_config.tmdb_series_id,
        clean_music, btrim(register_onboarding_config.actor_name), now_ts)
    ON CONFLICT ON CONSTRAINT onboarding_config_pkey DO UPDATE
        SET wiki_entrypoint    = EXCLUDED.wiki_entrypoint,
            block_selection    = EXCLUDED.block_selection,
            source_toggles     = EXCLUDED.source_toggles,
            anilist_media_ids  = EXCLUDED.anilist_media_ids,
            tmdb_series_id     = EXCLUDED.tmdb_series_id,
            music_source       = EXCLUDED.music_source,
            actor_name         = EXCLUDED.actor_name,
            -- 재등록이 곧 철회 해제다(별도 복원 표면 없음). 스탬프를 지우는 것은 이력 소실이
            -- 아니다 — 등록은 현재 상태를 적는 자리고, 물렀다 다시 올린 사실은 명령·감사 채널이
            -- 나른다.
            withdrawn_at       = NULL,
            withdrawn_by       = NULL,
            withdraw_reason    = NULL,
            -- 기본값은 INSERT에만 걸린다 — 명시하지 않으면 재등록 시각이 첫 등록에 머문다.
            updated_at         = now_ts;
    RETURN true;
END;
$$;

-- ── 작품 등록 철회(0088 전문) ────────────────────────────────────────
CREATE OR REPLACE FUNCTION contract.withdraw_onboarding_config(
    anime_id BIGINT,
    reason TEXT DEFAULT NULL,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts       TIMESTAMPTZ := now();
    already_at   TIMESTAMPTZ;
    running_job  UUID;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(철회자 감사)';
    END IF;

    SELECT oc.withdrawn_at INTO already_at
      FROM onboarding_config oc
     WHERE oc.anime_id = withdraw_onboarding_config.anime_id
       FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION '등록되지 않은 작품은 철회할 수 없다: %',
            withdraw_onboarding_config.anime_id;
    END IF;

    -- 잡은 시작 시점 설정을 굳혀 들고 돌기 때문에, 철회 표시만으로는 실행 중 잡이 멈추지 않는다.
    SELECT pj.job_id INTO running_job
      FROM pipeline_job pj
     WHERE pj.anime_id = withdraw_onboarding_config.anime_id
       AND pj.status = 'running'
     LIMIT 1;
    IF running_job IS NOT NULL THEN
        RAISE EXCEPTION '실행 중인 잡이 있다 — 잡 취소 후 철회한다(job_id=%)', running_job;
    END IF;

    IF already_at IS NOT NULL THEN
        RETURN true;  -- 이미 철회 상태 — 최초 스탬프 유지(멱등).
    END IF;

    UPDATE onboarding_config oc
       SET withdrawn_at    = now_ts,
           withdrawn_by    = btrim(withdraw_onboarding_config.actor_name),
           withdraw_reason = withdraw_onboarding_config.reason
     WHERE oc.anime_id = withdraw_onboarding_config.anime_id;
    RETURN true;
END;
$$;

-- ── 억제 해제(0079 전문) ─────────────────────────────────────────────
CREATE OR REPLACE FUNCTION contract.release_suppression(
    view_key JSONB,
    actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts TIMESTAMPTZ := now();
    released BOOLEAN := false;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(해제자 감사)';
    END IF;
    IF NOT (view_key ? 'anime_id' AND view_key ? 'boundary_n'
            AND view_key ? 'lang' AND view_key ? 'block_type') THEN
        RAISE EXCEPTION 'release_suppression view_key 4튜플 필수'
                        '(anime_id,boundary_n,lang,block_type): %', view_key;
    END IF;
    IF (view_key->>'lang') NOT IN ('en', 'ko') THEN
        RAISE EXCEPTION 'release_suppression view_key.lang enum 위반: %', view_key->>'lang';
    END IF;
    -- 어휘 밖 블록을 그냥 조회로 흘리면 오타 하나가 「억제 중이 아니다」(false)로 돌아온다 —
    -- 해제가 안 먹은 이유를 어드민이 알 수 없는 형태다. 명령 적재와 같은 규칙으로 거른다.
    IF (view_key->>'block_type') NOT IN (
        'episode-summary', 'character-graph', 'season-summary', 'clue-board', 'timeline',
        'music-releases', 'world-memo', 'battle-record', 'deduction-board', 'ability-table') THEN
        RAISE EXCEPTION 'release_suppression view_key.block_type enum 위반: %',
            view_key->>'block_type';
    END IF;

    UPDATE view_suppression vs
       SET released_at = now_ts,
           released_by = btrim(release_suppression.actor_name),
           release_reason = release_suppression.reason
     WHERE vs.anime_id = (view_key->>'anime_id')::bigint
       AND vs.boundary_n = (view_key->>'boundary_n')::int
       AND vs.lang = view_key->>'lang'
       AND vs.block_type = view_key->>'block_type'
       AND vs.released_at IS NULL;
    released := FOUND;
    RETURN released;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- ⑤ GRANT 재부여 — DROP이 지운 EXECUTE를 새 시그니처로 다시 세운다
-- ══════════════════════════════════════════════════════════════════════
-- 전문 교체(REPLACE)는 권한을 보존하지만 DROP은 지운다. 여기서 다시 부여하지 않으면 어드민 서버는
-- 전 쓰기 계약을 잃는다(부패 방지 계층이 통째로 닫힌 상태).
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_view_suppression TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION contract.promote_views(JSONB, TEXT, TEXT, TEXT) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.enqueue_review_command(TEXT, JSONB, JSONB, TEXT, TEXT) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.confirm_quarantine_hold(JSONB, TEXT) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.cancel_review_command(UUID, TEXT, TEXT) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.correct_anime_meta(BIGINT, TEXT, TEXT, INTEGER, TEXT) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.register_manual_term(BIGINT, TEXT, TEXT, TEXT) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.register_song(BIGINT, TEXT, TEXT, TEXT, TEXT, TEXT) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.describe_song(BIGINT, TEXT, TEXT, TEXT, TEXT) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION contract.register_onboarding_config(
            BIGINT, TEXT, TEXT[], JSONB, BIGINT, JSONB, TEXT, TEXT) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.withdraw_onboarding_config(BIGINT, TEXT, TEXT) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.release_suppression(JSONB, TEXT, TEXT) TO yris_admin_api;
    END IF;
END $$;
