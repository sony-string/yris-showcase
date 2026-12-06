-- 0157 · publish 소유 · contract.promote_views 전문 교체 — 검역 해제의 delta 축 동반 해제
--
-- 전방 누출 검역 신호는 delta에서 나오는데 해제는 뷰 단위였다 — 실측(주술회전 1~3화):
-- 의심 delta 2건이 8뷰에 신호를 세워 같은 판정을 여섯 번 반복해야 했다. 이 교체는
-- 'validated'(검역 해제) 갈래에 동반 해제를 넣는다 — 요청 뷰 사유의 delta와 겹치는
-- 다른 draft 활성 판도 같은 가드로 함께 해제한다(순수 SQL — 파이프라인 무기동 전파).
-- 호출 계약(시그니처·반환 형상·다른 갈래)은 0156 그대로다.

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
    blocked_labels TEXT;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(판정자 감사)';
    END IF;
    PERFORM set_config('yris.actor', btrim(actor_name), true);
    PERFORM set_config('yris.cause', CASE target_status
        WHEN 'approved'  THEN 'approve'
        WHEN 'validated' THEN 'quarantine_release'
        WHEN 'published' THEN 'publish'
        WHEN 'hidden'    THEN 'hide'
        WHEN 'draft'     THEN 'demote'
        ELSE 'unattributed' END, true);
    PERFORM set_config('yris.reason', coalesce(reason, ''), true);
    IF target_status = 'approved' THEN
        -- 동반 선잠금 — 요청된 번역 키의 원어 형제 활성 판 행과 활성 포인터 행을 먼저 잠근다
        -- (rollback_view의 포인터 선잠금과 같은 규율). 이것이 없으면 형제가 이미 승인 계열이라
        -- 동반 UPDATE가 0행인 경로(가장 흔한 정상 경로)에서 형제 행에 아무 잠금도 걸리지 않아,
        -- 아래 동반 가드 SELECT와 커밋 사이에 형제 강등·재물질화 포인터 전진이 끼어들면
        -- 「KO approved · EN 미승인」이 그대로 커밋된다(가드가 닫겠다는 바로 그 상태). 행 잠금이
        -- 강등 UPDATE를, 포인터 잠금이 새 판 INSERT 트리거의 포인터 전진을 커밋까지 막는다.
        -- 잠금 순서는 항상 EN → KO다(이 갈래 안에서 결정적) — 다른 갈래의 단일 UPDATE와 교차하는
        -- 역순 잠금은 이론상 데드락이 가능하나 PG가 감지·중단하고 어드민 재시도로 풀린다.
        PERFORM 1
          FROM (SELECT DISTINCT r.anime_id AS a, r.boundary_n AS n, r.block_type AS b
                  FROM jsonb_to_recordset(view_keys)
                       AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
                 WHERE r.lang <> 'en') ko
          JOIN materialized_view_active sap
            ON sap.anime_id = ko.a AND sap.boundary_n = ko.n
           AND sap.lang = 'en' AND sap.block_type = ko.b
          JOIN materialized_view sib
            ON sib.anime_id = sap.anime_id AND sib.boundary_n = sap.boundary_n
           AND sib.lang = sap.lang AND sib.block_type = sap.block_type
           AND sib.version = sap.active_version
           FOR UPDATE OF sib, sap;
        -- 전체 원자 + 실제 전이 수 재검("요청 뷰 수 ≠ RETURNING 행 수 → 전량 롤백").
        -- eligible pre-count만으로는 부족 — 중복 4튜플(전이 1행 < 요청 N)·pre-count↔UPDATE 사이
        -- 경합(READ COMMITTED — 재물질화 강등/검역 스탬프 커밋)이 부분 승인을 커밋시킨다. 서브트랜잭션
        -- 안에서 UPDATE 후 실제 전이 수를 requested와 재비교, 불일치 = RAISE → 서브트랜잭션 롤백 →
        -- 빈 배열(전량 실패). 중복 4튜플도 여기서 거부(전이 1행 ≠ 요청 2 → 불일치).
        -- 이력 행도 그 서브트랜잭션에 들어 함께 사라진다 — 롤백된 승인은 일어나지 않은 일이다.
        BEGIN
            -- 동반 전이(규칙 ①·②) — 요청된 번역 키의 원어 형제 중 요청에 직접 없고 전이 가능한
            -- (validated·무검역·활성 판) 행을 함께 승인한다. 이력은 0111 트리거가 같은 귀속으로
            -- 적는다. 이미 승인·게시된 형제는 여기 매칭되지 않는다(no-op).
            UPDATE materialized_view mv
            SET status = 'approved', approved_at = now_ts
            FROM (SELECT DISTINCT r.anime_id AS a, r.boundary_n AS n, r.block_type AS b
                    FROM jsonb_to_recordset(view_keys)
                         AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
                   WHERE r.lang <> 'en') ko,
                 materialized_view_active ap
            WHERE mv.anime_id = ko.a AND mv.boundary_n = ko.n
              AND mv.lang = 'en' AND mv.block_type = ko.b
              AND ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
              AND ap.lang = mv.lang AND ap.block_type = mv.block_type
              AND ap.active_version = mv.version
              AND mv.status = 'validated' AND NOT mv.signal_forward_bleed
              AND NOT EXISTS (
                  SELECT 1 FROM jsonb_to_recordset(view_keys)
                       AS q(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
                   WHERE q.anime_id = ko.a AND q.boundary_n = ko.n
                     AND q.lang = 'en' AND q.block_type = ko.b);
            -- 본 전이(전체 원자 + 실제 전이 수 재검 — 0112 그대로).
            WITH upd AS (
                UPDATE materialized_view mv
                SET status = 'approved', approved_at = now_ts
                FROM jsonb_to_recordset(view_keys)
                     AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT),
                     materialized_view_active ap
                WHERE mv.anime_id = r.anime_id AND mv.boundary_n = r.boundary_n
                  AND mv.lang = r.lang AND mv.block_type = r.block_type
                  AND ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
                  AND ap.lang = mv.lang AND ap.block_type = mv.block_type
                  AND ap.active_version = mv.version
                  AND mv.status = 'validated' AND NOT mv.signal_forward_bleed
                RETURNING mv.anime_id, mv.boundary_n, mv.lang, mv.block_type
            )
            SELECT count(*), jsonb_agg(to_jsonb(upd)) INTO transitioned_n, transitioned_keys FROM upd;
            IF transitioned_n <> requested THEN
                RAISE EXCEPTION 'batch_atomic_mismatch' USING ERRCODE = 'P0001';
            END IF;
        EXCEPTION WHEN SQLSTATE 'P0001' THEN
            transitioned_keys := NULL;  -- 서브트랜잭션이 UPDATE(동반 전이 포함) 롤백 → 빈 배열.
        END;
        IF transitioned_keys IS NOT NULL THEN
            -- 동반 가드(규칙 ③·④) — 요청된 번역 키마다 원어 형제가 이제 승인 계열이어야 한다.
            -- 핸들러 블록 **밖**이라 이 RAISE는 삼켜지지 않고 그대로 전파되며, 함수 실패가 문장
            -- 트랜잭션을 통째로 물려 동반 전이·본 전이가 전부 롤백된다(원자성 불일치로 이미 빈
            -- 배열이 된 호출은 가드를 건너뛴다 — 전량 실패에 사유를 겹쳐 낼 필요가 없다).
            SELECT string_agg(format('%s:%s:%s', r.anime_id, r.boundary_n, r.block_type), ', ')
              INTO blocked_labels
              FROM jsonb_to_recordset(view_keys)
                   AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
             WHERE r.lang <> 'en'
               AND NOT EXISTS (
                   SELECT 1 FROM materialized_view sib, materialized_view_active sap
                    WHERE sib.anime_id = r.anime_id AND sib.boundary_n = r.boundary_n
                      AND sib.lang = 'en' AND sib.block_type = r.block_type
                      AND sap.anime_id = sib.anime_id AND sap.boundary_n = sib.boundary_n
                      AND sap.lang = sib.lang AND sap.block_type = sib.block_type
                      AND sap.active_version = sib.version
                      AND sib.status IN ('approved', 'published'));
            IF blocked_labels IS NOT NULL THEN
                RAISE EXCEPTION '동반 승인 불가 — 원어(EN) 형제 뷰가 승인 가능 상태가 아니다: %',
                    blocked_labels;
            END IF;
            RETURN QUERY
            SELECT (e->>'anime_id')::bigint, (e->>'boundary_n')::int, e->>'lang', e->>'block_type'
            FROM jsonb_array_elements(transitioned_keys) e;
        END IF;
        RETURN;

    ELSIF target_status = 'validated' THEN     -- 검역 해제(게이트 통과 재확인 + 해제자 기록).
        -- 동반 해제: 검역의 원인은 뷰가 아니라 delta다 — 같은 delta 하나가 그 delta를 실은
        -- 모든 경계×언어 뷰에 신호를 세우므로(실측: delta 1건 → 6뷰), 사람 판정도 delta 축으로
        -- 1회면 끝나야 한다. 요청 뷰를 해제할 때 그 뷰 사유의 delta 집합과 겹치는 사유를 가진
        -- 다른 draft 활성 판 뷰도 같은 가드(draft·신호·게이트 통과)로 함께 해제한다.
        -- 순수 SQL이라 파이프라인 무기동으로 즉시 전파된다. 반환은 요청 키만(0156 계약 동일)이고
        -- 동반분 이력은 전이 트리거(0111)가 같은 귀속으로 남긴다.
        RETURN QUERY
        WITH req AS (
            UPDATE materialized_view mv
            SET status = 'validated', signal_forward_bleed = false,
                released_by = btrim(actor_name), released_at = now_ts
            FROM jsonb_to_recordset(view_keys)
                 AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT),
                 materialized_view_active ap
            WHERE mv.anime_id = r.anime_id AND mv.boundary_n = r.boundary_n
              AND mv.lang = r.lang AND mv.block_type = r.block_type
              AND ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
              AND ap.lang = mv.lang AND ap.block_type = mv.block_type
              AND ap.active_version = mv.version
              AND mv.status = 'draft'
              AND mv.signal_forward_bleed AND mv.gate1_passed AND mv.gate2_passed
            RETURNING mv.anime_id, mv.boundary_n, mv.lang, mv.block_type, mv.version
        ), req_deltas AS (
            SELECT DISTINCT rq.anime_id, d ->> 'delta_id' AS delta_id
              FROM req rq
              JOIN view_review_reason rr
                ON rr.anime_id = rq.anime_id AND rr.boundary_n = rq.boundary_n
               AND rr.lang = rq.lang AND rr.block_type = rq.block_type
               AND rr.view_version = rq.version
               AND rr.reason_kind = 'forward_bleed',
              LATERAL jsonb_array_elements(COALESCE(rr.detail -> 'deltas', '[]'::jsonb)) d
             WHERE d ->> 'delta_id' IS NOT NULL
        ), companion AS (
            UPDATE materialized_view mv
            SET status = 'validated', signal_forward_bleed = false,
                released_by = btrim(actor_name), released_at = now_ts
            FROM materialized_view_active ap, view_review_reason rr
            WHERE ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
              AND ap.lang = mv.lang AND ap.block_type = mv.block_type
              AND ap.active_version = mv.version
              AND mv.status = 'draft'
              AND mv.signal_forward_bleed AND mv.gate1_passed AND mv.gate2_passed
              AND rr.anime_id = mv.anime_id AND rr.boundary_n = mv.boundary_n
              AND rr.lang = mv.lang AND rr.block_type = mv.block_type
              AND rr.view_version = mv.version
              AND rr.reason_kind = 'forward_bleed'
              AND NOT EXISTS (
                  SELECT 1 FROM req rq
                   WHERE rq.anime_id = mv.anime_id AND rq.boundary_n = mv.boundary_n
                     AND rq.lang = mv.lang AND rq.block_type = mv.block_type)
              AND EXISTS (
                  SELECT 1
                    FROM jsonb_array_elements(COALESCE(rr.detail -> 'deltas', '[]'::jsonb)) d2
                    JOIN req_deltas rd
                      ON rd.delta_id = d2 ->> 'delta_id' AND rd.anime_id = mv.anime_id)
            RETURNING 1
        )
        SELECT rq.anime_id, rq.boundary_n, rq.lang, rq.block_type FROM req rq;

    ELSIF target_status IN ('published', 'hidden', 'draft') THEN
        -- 전이와 장부 기록이 한 문장이다 — 데이터 변경 CTE는 참조 여부와 무관하게 정확히 한 번
        -- 실행되므로, 전이한 행만이 장부에 오르고 전이가 롤백되면 기록도 함께 사라진다.
        RETURN QUERY
        WITH upd AS (
            UPDATE materialized_view mv
            SET status = target_status,
                published_at = CASE WHEN target_status = 'published' THEN now_ts ELSE mv.published_at END,
                version_published_at = CASE
                    WHEN target_status = 'published' THEN COALESCE(mv.version_published_at, now_ts)
                    ELSE mv.version_published_at END
            FROM jsonb_to_recordset(view_keys)
                 AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT),
                 materialized_view_active ap
            WHERE mv.anime_id = r.anime_id AND mv.boundary_n = r.boundary_n
              AND mv.lang = r.lang AND mv.block_type = r.block_type
              AND ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
              AND ap.lang = mv.lang AND ap.block_type = mv.block_type
              AND ap.active_version = mv.version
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
            SELECT u.anime_id, u.boundary_n, u.lang, u.block_type, now_ts, btrim(actor_name), reason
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
