-- 0112 · publish 소유 · 전이 이력 계약 표면 + 쓰기 계약 2종의 행위자·원인 귀속
--
-- 0111이 전이를 표에 남기게 했다. 이 파일이 그 이력을 **읽을 표면**으로 내고, 어드민 쓰기 계약이
-- 자기 이름과 원인 코드를 심게 만든다. 후자가 없으면 이력은 전부 `pipeline`·`unattributed`가 된다 —
-- 승인·내림·되돌리기가 누구의 판단이었는지 트리거는 알 방법이 없다(표는 행만 본다).
--
-- ⚠️ 0110은 불변 장부라 고치지 않고 여기서 두 함수를 **전문 교체**한다(0080·0096·0110의 관례).
--    본문에서 달라지는 것은 각 함수 앞머리의 귀속 세 줄뿐이고, 가드·원자성·장부 기록은 0110 원문
--    그대로다. 시그니처가 같으므로 기존 GRANT가 유지된다.

-- ══════════════════════════════════════════════════════════════════════
-- ① contract.v_view_transition — 전이 이력 읽기 표면
-- ══════════════════════════════════════════════════════════════════════
-- 어드민 활동 화면은 이 표면과 `v_admin_activity`를 **병합해** 읽는다: 그쪽은 사람이 적재한 명령의
-- 생애(적재·소화·취소)이고 이쪽은 대상 뷰에 실제로 일어난 일이다. 두 축을 한 표면으로 합치지 않는
-- 이유는 모수가 다르기 때문이다 — 0행 전이로 끝난 명령도 명령 장부에는 남고, 명령 없는 자동 전이도
-- 이력에는 남는다. 합치면 그 두 갈래가 한 줄로 뭉개져 「명령은 갔는데 아무 일도 안 일어났다」를
-- 화면에서 말할 수 없게 된다.
--
-- 조인을 두지 않는다. 이력 행은 **그때의 사실**이라 지금의 활성 포인터나 지금의 뷰 상태를 붙이면
-- 과거 행의 의미가 포인터가 움직일 때마다 바뀐다(같은 이력을 어제와 오늘이 다르게 읽는다).
-- 「지금 이 판은 왜 여기 있나」는 판 목록 뷰(0110 `v_view_versions`)의 질문이다.
CREATE OR REPLACE VIEW contract.v_view_transition AS
SELECT
    t.transition_id,      -- 순서 축(한 트랜잭션의 여러 전이는 시각이 같다)
    t.anime_id,
    t.boundary_n,
    t.lang,
    t.block_type,
    t.version,            -- 그 전이가 일어난 판
    t.from_status,        -- NULL = 신설 행(전 상태 없음)
    t.to_status,
    t.actor,              -- 'pipeline' = 파이프라인 자동 전이 · 그 외 = 어드민 이름
    t.cause,              -- 기계 판독 원인 코드(어휘는 0111)
    t.reason,             -- 자유 서식 사유(감사 전용)
    t.occurred_at
FROM view_status_transition t;

-- ══════════════════════════════════════════════════════════════════════
-- ② contract.promote_views 전문 교체 — 판정자·원인 귀속
-- ══════════════════════════════════════════════════════════════════════
-- 0110 정의 그대로에 앞머리 귀속만 는다. 원인은 `target_status`에서 갈라진다 — 같은 함수의 다섯
-- 갈래가 각각 다른 사건이고, 특히 `validated`는 파이프라인의 clean 전이와 착지 상태가 같아서
-- (`draft → validated`) 원인을 적지 않으면 사람이 검역을 푼 사실이 자동 전이와 뭉개진다.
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
    -- 전이 이력(0111)이 읽는 귀속. 트랜잭션 스코프라 다음 호출로 새지 않는다.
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
        -- 전체 원자 + 실제 전이 수 재검("요청 뷰 수 ≠ RETURNING 행 수 → 전량 롤백").
        -- eligible pre-count만으로는 부족 — 중복 4튜플(전이 1행 < 요청 N)·pre-count↔UPDATE 사이
        -- 경합(READ COMMITTED — 재물질화 강등/검역 스탬프 커밋)이 부분 승인을 커밋시킨다. 서브트랜잭션
        -- 안에서 UPDATE 후 실제 전이 수를 requested와 재비교, 불일치 = RAISE → 서브트랜잭션 롤백 →
        -- 빈 배열(전량 실패). 중복 4튜플도 여기서 거부(전이 1행 ≠ 요청 2 → 불일치).
        -- 이력 행도 그 서브트랜잭션에 들어 함께 사라진다 — 롤백된 승인은 일어나지 않은 일이다.
        BEGIN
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
        RETURNING mv.anime_id, mv.boundary_n, mv.lang, mv.block_type;

    ELSIF target_status IN ('published', 'hidden', 'draft') THEN
        -- 전이와 장부 기록이 한 문장이다 — 데이터 변경 CTE는 참조 여부와 무관하게 정확히 한 번
        -- 실행되므로, 전이한 행만이 장부에 오르고 전이가 롤백되면 기록도 함께 사라진다.
        RETURN QUERY
        WITH upd AS (
            UPDATE materialized_view mv
            SET status = target_status,
                published_at = CASE WHEN target_status = 'published' THEN now_ts ELSE mv.published_at END,
                -- 판 축 게시 스탬프 — 승계되지 않는 값이라 되돌리기 자격이 여기 선다.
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

-- ══════════════════════════════════════════════════════════════════════
-- ③ contract.rollback_view 전문 교체 — 되돌린 사람·원인 귀속
-- ══════════════════════════════════════════════════════════════════════
-- 0110 정의 그대로에 앞머리 귀속만 는다. 되돌리기는 이력에서 특별한 자리다: 되돌아간 판은 대개 이미
-- `published`라 상태 델타가 0인데, 지금 나가는 것이 그 판으로 바뀐 사건은 실재한다. 0111의 포착
-- 트리거가 그 한 경우만 델타 없이도 적는데, 그 판단의 근거가 여기서 심는 원인 코드다.
CREATE OR REPLACE FUNCTION contract.rollback_view(
    view_key JSONB,
    target_version INT,
    actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts       TIMESTAMPTZ := now();
    key_anime    BIGINT;
    key_boundary INTEGER;
    key_lang     TEXT;
    key_block    TEXT;
    current_ver  INTEGER;
    published_at_stamp TIMESTAMPTZ;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(되돌린 사람 감사)';
    END IF;
    IF NOT (view_key ? 'anime_id' AND view_key ? 'boundary_n'
            AND view_key ? 'lang' AND view_key ? 'block_type') THEN
        RAISE EXCEPTION 'rollback_view view_key 4튜플 필수'
                        '(anime_id,boundary_n,lang,block_type): %', view_key;
    END IF;
    IF (view_key->>'lang') NOT IN ('en', 'ko') THEN
        RAISE EXCEPTION 'rollback_view view_key.lang enum 위반: %', view_key->>'lang';
    END IF;
    -- 어휘 밖 블록을 조회로 흘리면 오타 하나가 「그런 뷰가 없다」로 돌아온다 — 되돌리기가 안 먹은
    -- 이유를 어드민이 알 수 없는 형태다(0079 해제 함수와 같은 규칙).
    IF (view_key->>'block_type') NOT IN (
        'episode-summary', 'character-graph', 'season-summary', 'clue-board', 'timeline',
        'music-releases', 'world-memo', 'battle-record', 'deduction-board', 'ability-table') THEN
        RAISE EXCEPTION 'rollback_view view_key.block_type enum 위반: %', view_key->>'block_type';
    END IF;
    IF target_version IS NULL OR target_version < 1 THEN
        RAISE EXCEPTION 'rollback_view 대상 판 번호는 1 이상의 정수다: %', target_version;
    END IF;

    key_anime    := (view_key->>'anime_id')::bigint;
    key_boundary := (view_key->>'boundary_n')::int;
    key_lang     := view_key->>'lang';
    key_block    := view_key->>'block_type';

    -- 포인터를 먼저 잠근다 — 조회와 이동 사이에 재물질화가 새 판을 얹으면 되돌리기가 그 판을
    -- 「직전 활성」으로 기록하고 지나간다(장부가 실제로 무엇을 물렸는지 못 말하게 된다).
    SELECT ap.active_version INTO current_ver
      FROM materialized_view_active ap
     WHERE ap.anime_id = key_anime AND ap.boundary_n = key_boundary
       AND ap.lang = key_lang AND ap.block_type = key_block
       FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION '되돌릴 뷰가 없다(산출된 적 없는 뷰): %', view_key;
    END IF;
    IF current_ver = target_version THEN
        RAISE EXCEPTION '이미 활성인 판으로는 되돌릴 수 없다(판 % — 바뀌는 것이 없다)', target_version;
    END IF;

    -- 억제 중인 뷰는 되돌릴 수 없다. 되돌리기는 그 즉시 게시 마킹이라, 억제 중에 통과시키면 장부는
    -- 「내려짐」인데 행은 published가 된다(내림 마킹이 억제 대조를 받는 것과 같은 자리). 다시 올릴
    -- 판단은 억제 해제라는 명시 명령이 이미 담당한다 — 그 판단을 되돌리기가 우회하면 안 된다.
    IF EXISTS (SELECT 1 FROM view_suppression vs
                WHERE vs.anime_id = key_anime AND vs.boundary_n = key_boundary
                  AND vs.lang = key_lang AND vs.block_type = key_block
                  AND vs.released_at IS NULL) THEN
        RAISE EXCEPTION '억제 중인 뷰는 되돌릴 수 없다(먼저 억제를 해제한다): %', view_key;
    END IF;

    SELECT mv.version_published_at INTO published_at_stamp
      FROM materialized_view mv
     WHERE mv.anime_id = key_anime AND mv.boundary_n = key_boundary
       AND mv.lang = key_lang AND mv.block_type = key_block
       AND mv.version = target_version
       FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION '그런 판이 없다: % 판 %', view_key, target_version;
    END IF;
    IF published_at_stamp IS NULL THEN
        RAISE EXCEPTION '게시를 거친 적 없는 판으로는 되돌릴 수 없다(판 % — 되돌리기는 그 즉시 '
                        '게시본이 되므로 승인 절차를 우회하게 된다)', target_version;
    END IF;

    -- 전이 이력(0111)이 읽는 귀속. 아래 UPDATE가 상태를 바꾸지 않아도(이미 published인 판) 이
    -- 원인 코드가 있으면 포착 트리거가 사건으로 적는다.
    PERFORM set_config('yris.actor', btrim(rollback_view.actor_name), true);
    PERFORM set_config('yris.cause', 'rollback', true);
    PERFORM set_config('yris.reason', coalesce(rollback_view.reason, ''), true);

    -- 되돌아간 판이 그 자리에서 게시본이 된다(재승인 없음 — 이미 사람이 승인해 내보냈던 판이다).
    UPDATE materialized_view mv
       SET status = 'published'
     WHERE mv.anime_id = key_anime AND mv.boundary_n = key_boundary
       AND mv.lang = key_lang AND mv.block_type = key_block
       AND mv.version = target_version;

    UPDATE materialized_view_active ap
       SET active_version = target_version, updated_at = now_ts
     WHERE ap.anime_id = key_anime AND ap.boundary_n = key_boundary
       AND ap.lang = key_lang AND ap.block_type = key_block;

    INSERT INTO view_rollback (
        anime_id, boundary_n, lang, block_type,
        from_version, to_version, rolled_back_at, actor_name, reason)
    VALUES (key_anime, key_boundary, key_lang, key_block,
            current_ver, target_version, now_ts,
            btrim(rollback_view.actor_name), rollback_view.reason);
    RETURN true;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(계약 스키마만, raw 미부여)
-- ══════════════════════════════════════════════════════════════════════
-- 전문 교체된 함수는 이름·시그니처가 그대로라 기존 부여가 유지된다(재부여 불요).
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_view_transition TO yris_admin_api;
    END IF;
END $$;
