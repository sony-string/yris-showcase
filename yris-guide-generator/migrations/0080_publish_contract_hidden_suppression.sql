-- 0080 · publish 소유 · contract.promote_views 개정(내림 → 억제 장부 기록) + v_promotion_queue 개정
--
-- 존재 이유 둘. 내림의 영속 주체가 게시 계층으로 옮겨졌으므로(0079),
--  ① **내림 전이가 장부를 남겨야** 한다. 어드민은 이 어댑터를 거치지 않고 계약 함수를 직접 부르므로
--     장부 기록을 파이썬 쪽에만 두면 어드민의 내림이 장부 없이 지나간다 — 전이와 기록이 같은 문장
--     안에 있어야 그 경로가 생기지 않는다.
--  ② **승격 큐가 억제 중인 뷰를 내주면 안 된다**. 큐는 승격 워커의 아웃박스라, 여기서 걸러야
--     재물질화·재승인이 몇 번 돌아 뷰가 다시 approved가 되어도 게시본이 도로 올라가지 않는다.
--     승계 자동 승인도 같은 큐로 나오므로 이 한 지점이 두 경로를 함께 막는다.
--
-- 상태 머신의 **어휘**는 그대로다(가드 정본 = contracts/state_machine.py). 전이 조건은 두 곳이 바뀐다:
-- 내림의 허용 이전 상태가 재생성 경로 전체(draft·validated·approved)로 넓어지고 — 0064가 draft 다리를
-- 뚫은 것과 같은 논리다. 「게시본이 실재하는 뷰만 내린다」는 판정을 주는 값은 상태 이름이 아니라
-- `published_at`이고, 재생성된 게시본은 그 세 칸을 걸어 올라가는 동안에도 계속 서빙된다 — 게시 마킹은
-- 억제 중이면 거부된다(큐가 이미 거르지만 어드민은 이 함수를 직접 부른다).
--
-- 0023·0064는 불변 장부라 그 파일들을 고치지 않고 여기서 함수 전문·뷰 정의를 교체한다.

-- ══════════════════════════════════════════════════════════════════════
-- v_promotion_queue 개정 — 억제 중인 뷰 배제
-- ══════════════════════════════════════════════════════════════════════
-- 컬럼 구성은 0023 그대로다(소비자 DTO 불변 — CREATE OR REPLACE의 요건이기도 하다). 술어만
-- 하나 는다: 활성 억제(`released_at IS NULL`)가 있는 4튜플은 승격 대상이 아니다.
CREATE OR REPLACE VIEW contract.v_promotion_queue AS
SELECT
    mv.anime_id,
    mv.boundary_n,
    mv.lang,
    mv.block_type,
    mv.payload,                              -- 무변환 복사 대상(승격 시점 필터링 없음)
    mv.input_hash,
    mv.approved_at,
    mv.is_succession
FROM materialized_view mv
WHERE mv.status = 'approved'
  AND mv.isolation_marker IS NULL            -- 격리 마커 배제(400KB·물질화 실패·검역 — 이유 불문)
  AND mv.approved_at IS NOT NULL
  AND NOT EXISTS (                           -- 억제 중인 뷰는 재게시 차단(해제는 어드민 명시 명령만)
      SELECT 1 FROM view_suppression vs
       WHERE vs.anime_id = mv.anime_id
         AND vs.boundary_n = mv.boundary_n
         AND vs.lang = mv.lang
         AND vs.block_type = mv.block_type
         AND vs.released_at IS NULL
  );

-- ══════════════════════════════════════════════════════════════════════
-- 쓰기 계약 ① 재정의 — 내림 전이가 억제 장부를 남긴다
-- ══════════════════════════════════════════════════════════════════════
-- 0064 정의를 같은 시그니처로 교체한다(CREATE OR REPLACE — GRANT 유지). 바뀌는 것은
-- `hidden` 분기가 전이 결과를 장부에 적는다는 것뿐이고, 다른 분기와 모든 가드는 원문 그대로다.
-- 이미 억제 중인 뷰를 다시 내리면 장부는 그대로 둔다(최초 스탬프 보존 — 재호출이 「누가 언제
-- 처음 내렸나」를 덮어쓰면 감사가 마지막 호출만 남는다).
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
            SELECT u.anime_id, u.boundary_n, u.lang, u.block_type, now_ts, actor_id, reason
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

-- 함수 전문 교체라 GRANT는 유지된다(REPLACE는 소유자·권한을 보존). 계정 부재 환경에서도 멱등하게
-- 두려고 원본과 같은 조건부 GRANT를 재실행한다.
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION contract.promote_views(JSONB, TEXT, BIGINT, TEXT) TO yris_admin_api;
    END IF;
END $$;
