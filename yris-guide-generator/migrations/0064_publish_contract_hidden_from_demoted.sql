-- 0064 · publish 소유 · contract.promote_views 개정 — 재물질화로 강등된 게시본의 soft-hide
--
-- 존재 이유: soft-hide의 전이 가드가 `status = 'published'`만 허용했는데, 재물질화는 뷰 상태를
-- draft로 내리면서 게시 시각·승인 이력은 보존한다(감사 기록이라 물질화가 지우지 않는다). 두 규칙이
-- 만나면 다음이 성립한다:
--
--   게시된 뷰가 재생성됨 → 행은 draft, 게시본(DynamoDB)은 그대로 서빙 → 스포일러 반려 도착 →
--   soft-hide UPDATE가 published 행을 못 찾아 **0행** → 내릴 수단 자체가 없다.
--
-- 그래서 soft-hide from-status에 「게시 시각이 남은 draft」를 더한다. 한 번도 게시된 적 없는 draft는
-- 여전히 대상이 아니다 — 내릴 게시본이 없는데 내림 표시만 붙으면 그 뷰가 재검수 흐름에서 사라진다.
--
-- 0023은 불변 장부라 그 파일을 고치지 않고 여기서 함수 전문을 교체한다(다른 분기는 원문 그대로).
-- 가드 로직의 단일 정본은 contracts/state_machine.py이며 이 DDL이 같은 조건을 SQL로 구현한다.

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
            -- 게시본이 실재하는 뷰만 내린다: published 행 + 재물질화로 내려앉았지만 게시 시각이
            -- 남은 draft 행. 게시 이력 없는 draft는 제외(내릴 게시본이 없다).
            OR (target_status = 'hidden'    AND (mv.status = 'published'
                                             OR (mv.status = 'draft' AND mv.published_at IS NOT NULL)))
            OR (target_status = 'draft'     AND mv.status IN ('validated', 'approved')))
        RETURNING mv.anime_id, mv.boundary_n, mv.lang, mv.block_type;

    ELSE
        RAISE EXCEPTION 'unknown target_status: %', target_status;
    END IF;
END;
$$;

-- 함수 전문 교체라 GRANT는 유지된다(REPLACE는 소유자·권한을 보존). 계정 부재 환경에서도 멱등하게
-- 두려고 원본과 같은 조건부 GRANT를 재실행한다.
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION contract.promote_views(JSONB, TEXT, BIGINT, TEXT) TO yris_admin_api;
    END IF;
END $$;
