-- 0211 · publish 소유 · 공개 회차 교정 계약 — 대상 뷰 계산·계약 함수 3종·계약 뷰
--
-- 어드민 공개 회차 탭이 이름(정책 줄)의 공개 회차를 묶음 단위로 미리 보고·저장하고·자동값으로 되돌린다. 저장은 한
-- 트랜잭션에서 묶음 줄 전부를 잠그고, 열 때 본 값과 비교하고, 바꿀 줄에 새 공개 회차와 근거 `manual`을 쓰고, 줄마다
-- 변경 기록 1행을 쓰고, 그 이름의 다시 만들 뷰 기록을 다시 계산한다. 미리보기는 같은 검사·같은 계산을 쓰지 않고
-- 돌린다(그래서 두 결과가 같다).
--
-- 거절 문구는 머리말로 갈린다(admin-api가 머리말로 HTTP 응답을 고른다):
--   reveal-invalid:       입력 형식·사유·행위자 빈칸·공개 회차 1 미만·같은 줄 두 번·바꿀 줄 없음
--   reveal-not-editable:  바꿀 줄이 잠근 그 묶음 안에 있는데 대상이 아님(가리지 않는 줄·단서·설정 등 레지스트리 키)
--   reveal-conflict:      묶음의 지금 대상 줄 집합(지워짐·다른 묶음으로 옮겨 감·새 줄·대상에서 빠짐)이나 줄 값
--                         (공개 회차·근거)이 열 때 본 것과 다름 — 화면은 수정 칸을 지키고 지금 줄로 다시 맞춘다
--   reveal-not-pinned:    되돌릴 줄의 근거가 `manual`이 아님
--
-- 내부 함수(`name_reveal_plan`·`name_reveal_rows`)는 계약 스키마 밖이고 PUBLIC 실행을 거둔다 — 계약 함수가
-- SECURITY DEFINER로 소유자 권한에서 부른다. 계약 함수 셋은 PUBLIC 실행을 거두고 어드민 계정에만 준다(챗봇 계정은
-- 읽기 전용이다).
--
-- 기록 행 가운데 잡이 「사람 확인 대기」로 붙든 행(대표 판이 사람 수정본 — 0210)은 반영 대기가 아니다: 다시
-- 만들어질 뷰 두 뷰와 이름 줄의 반영 대기 열에서 빠지고, 어드민 계정만 읽는 `contract.v_name_reveal_hold`에
-- 드러난다. 저장은 같은 (뷰, 이름) 행을 업서트하며 붙듦을 푼다(다시 반영 대기).

-- ══════════════════════════════════════════════════════════════════════
-- ① name_reveal_plan — 한 이름의 공개 회차가 before → after로 바뀔 때 다시 만들 뷰 기록의 변화
-- ══════════════════════════════════════════════════════════════════════
-- 가림 상태 masked(r, n) = r IS NULL OR r > n. 후보 = 활성 판 가운데 경계가 [lo, hi]인 뷰 ∪ 그 이름의 기존 기록
-- 행 뷰. lo = before·after·기존 기준값 중 NULL 아닌 최솟값, hi = 같은 값들(NULL은 마지막 경계 + 1)의 최댓값 − 1.
-- 뷰마다 기준값 b = 기존 행이 있으면 그 기준값, 없으면 before. 방향 = masked(after, n)이면 mask, 아니면 unmask:
--   - masked(b, n) ≠ masked(after, n)이면 넣거나 바꾼다(기준값 b·방향·글자 일치). 다만 기존 행이 없는 unmask인데
--     가림 토큰도 없고 가림 기록도 그 이름 표기와 겹치지 않으면 넣지 않는다(풀 것이 없다 — 짧은 이름 대체처럼
--     토큰 없이 가린 뷰는 가림 기록으로 잡힌다).
--   - 기존 행은 지우지 않는다 — 가림 상태가 기준값과 같아졌거나 풀 것이 없어도 글자 일치 거짓으로 남긴다(기준값
--     유지·새 방향·새 기록 시각). 지우는 것은 그 뷰의 지문을 비교한 잡뿐이다: 잡이 행을 읽은 뒤 재저장이 행을 지우면
--     잡이 옛 정책으로 쓴 판을 다시 볼 장치가 사라진다.
-- 글자 일치 — mask: 판 본문에 그 이름 표기가 대소문자 무시로 나온다(라틴 표기는 가림 판정기와 같은 낱말 경계까지).
-- unmask: 판 가림 기록이 그 이름 표기와 겹친다. 이름 표기 집합 = 줄 표면(비면 대표 표면) ∪ 레지스트리 줄이면
-- 철회 안 된 글로서리 한국어 표기.
CREATE OR REPLACE FUNCTION name_reveal_plan(
    p_anime_id BIGINT,
    p_name_key TEXT,
    p_before INTEGER,
    p_after INTEGER
) RETURNS TABLE (
    boundary_n            INTEGER,
    lang                  TEXT,
    block_type            TEXT,
    direction             TEXT,
    baseline_reveal_start INTEGER,
    surface_hit           BOOLEAN,
    view_status           TEXT,
    admin_edited          BOOLEAN
)
LANGUAGE plpgsql
STABLE
SET search_path = public, pg_temp
AS $$
#variable_conflict use_column
DECLARE
    max_b    INTEGER;
    lo       INTEGER;
    hi       INTEGER;
    surfaces TEXT[];
BEGIN
    SELECT max(a.boundary_n) INTO max_b
      FROM materialized_view_active a
     WHERE a.anime_id = p_anime_id;
    IF max_b IS NULL THEN
        RETURN;  -- 활성 판이 없다 — 다시 만들 뷰가 없다
    END IF;

    SELECT min(v), max(COALESCE(v, max_b + 1)) - 1 INTO lo, hi
      FROM (
          SELECT p_before AS v
          UNION ALL SELECT p_after
          UNION ALL SELECT r.baseline_reveal_start
                      FROM name_reveal_rebuild_pending r
                     WHERE r.anime_id = p_anime_id AND r.name_key = p_name_key
      ) vals;

    SELECT COALESCE(array_agg(DISTINCT m.s), '{}') INTO surfaces
      FROM (
          SELECT unnest(CASE WHEN cardinality(p.surfaces) > 0 THEN p.surfaces ELSE ARRAY[p.surface] END) AS s
            FROM name_exposure_policy p
           WHERE p.anime_id = p_anime_id AND p.name_key = p_name_key
          UNION
          SELECT g.display_ko
            FROM name_exposure_policy p
            JOIN glossary_entry g ON g.anime_id = p.anime_id AND g.entity_id = p.name_key
           WHERE p.anime_id = p_anime_id AND p.name_key = p_name_key AND p.source = 'registry'
             AND g.display_ko IS NOT NULL AND g.withdrawn_at IS NULL
      ) m
     WHERE m.s IS NOT NULL AND btrim(m.s) <> '';

    RETURN QUERY
    WITH existing AS (
        SELECT r.boundary_n, r.lang, r.block_type, r.baseline_reveal_start
          FROM name_reveal_rebuild_pending r
         WHERE r.anime_id = p_anime_id AND r.name_key = p_name_key
    ),
    candidate AS (
        SELECT a.boundary_n, a.lang, a.block_type
          FROM materialized_view_active a
         WHERE a.anime_id = p_anime_id AND lo IS NOT NULL AND a.boundary_n BETWEEN lo AND hi
        UNION
        SELECT e.boundary_n, e.lang, e.block_type FROM existing e
    ),
    judged AS (
        SELECT c.boundary_n, c.lang, c.block_type,
               e.boundary_n IS NOT NULL AS had_row,
               CASE WHEN e.boundary_n IS NOT NULL THEN e.baseline_reveal_start ELSE p_before END AS b,
               mv.status, mv.admin_edited, mv.mask_token_count, mv.masked_surfaces, mv.payload
          FROM candidate c
          JOIN materialized_view_active a
            ON a.anime_id = p_anime_id
           AND a.boundary_n = c.boundary_n AND a.lang = c.lang AND a.block_type = c.block_type
          JOIN materialized_view mv
            ON mv.anime_id = a.anime_id AND mv.boundary_n = a.boundary_n
           AND mv.lang = a.lang AND mv.block_type = a.block_type AND mv.version = a.active_version
          LEFT JOIN existing e
            ON e.boundary_n = c.boundary_n AND e.lang = c.lang AND e.block_type = c.block_type
    ),
    directed AS (
        SELECT j.*,
               (j.b IS NULL OR j.b > j.boundary_n) AS masked_before,
               (p_after IS NULL OR p_after > j.boundary_n) AS masked_after
          FROM judged j
    ),
    decided AS (
        SELECT d.*,
               CASE WHEN d.masked_after THEN 'mask' ELSE 'unmask' END AS dir,
               d.masked_surfaces && surfaces AS record_overlap
          FROM directed d
    )
    SELECT x.boundary_n, x.lang, x.block_type, x.dir, x.b,
           CASE
               WHEN x.masked_before = x.masked_after THEN false
               WHEN x.dir = 'unmask' THEN x.record_overlap
               ELSE EXISTS (
                   SELECT 1
                     FROM unnest(surfaces) AS s
                    WHERE x.payload::text ILIKE
                              '%' || replace(replace(replace(s, '\', '\\'), '%', '\%'), '_', '\_') || '%'
                      AND (s !~ '[A-Za-z]'
                           OR x.payload::text ~*
                              ('(?<![A-Za-z])' || regexp_replace(s, '([.^$*+?()\[\]{}|\\-])', '\\\1', 'g')
                               || '(?![A-Za-z])'))
               )
           END,
           x.status, x.admin_edited
      FROM decided x
     WHERE x.had_row
        OR (x.masked_before <> x.masked_after
            AND NOT (x.dir = 'unmask' AND x.mask_token_count = 0 AND NOT x.record_overlap));
END;
$$;

REVOKE EXECUTE ON FUNCTION name_reveal_plan(BIGINT, TEXT, INTEGER, INTEGER) FROM PUBLIC;

-- ══════════════════════════════════════════════════════════════════════
-- ② name_reveal_rows — 계약 함수 셋의 공통 검사(형식 → 잠금 → 수정 가능 → 줄 집합·열 때 본 값)
-- ══════════════════════════════════════════════════════════════════════
-- `p_mode` = 'change'(미리보기·저장 — `reveal_start` 키가 있는 원소가 바꿀 줄, 값 null = 끝까지 가림) |
-- 'revert'(자동값 되돌리기 — `"revert": true`인 원소가 대상). 대상 술어 = 가리는 줄이고, 레지스트리 줄이면 키
-- 둘째 마디가 인물·능력·전투. 묶음 = COALESCE(group_key, name_key) — 묶음 키가 채워지기 전 옛 줄은 한 줄 한 묶음.
-- 반환 = 요청 원소마다 (이름 키, 바꿀 줄인가, 새 공개 회차, 지금 공개 회차·근거, 묶음 키). 임시 표를 쓰지 않는다 —
-- 미리보기는 읽기 전용 트랜잭션에서도 불린다.
CREATE OR REPLACE FUNCTION name_reveal_rows(
    p_anime_id BIGINT,
    p_group_key TEXT,
    p_rows JSONB,
    p_mode TEXT,
    p_lock BOOLEAN
) RETURNS TABLE (
    name_key      TEXT,
    selected      BOOLEAN,
    new_reveal    INTEGER,
    cur_reveal    INTEGER,
    cur_basis     TEXT,
    row_group_key TEXT
)
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $$
#variable_conflict use_column
DECLARE
    elem      JSONB;
    value     JSONB;
    keys      TEXT[] := '{}';
    picks     BOOLEAN[] := '{}';
    news      INTEGER[] := '{}';
    seen_r    INTEGER[] := '{}';
    seen_b    TEXT[] := '{}';
    requested TEXT[];
    current   TEXT[];
    bad       TEXT;
BEGIN
    IF p_group_key IS NULL OR btrim(p_group_key) = '' THEN
        RAISE EXCEPTION 'reveal-invalid: 묶음 키가 비었다';
    END IF;
    IF p_rows IS NULL OR jsonb_typeof(p_rows) <> 'array' OR jsonb_array_length(p_rows) = 0 THEN
        RAISE EXCEPTION 'reveal-invalid: rows는 비지 않은 배열이어야 한다';
    END IF;

    FOR elem IN SELECT e FROM jsonb_array_elements(p_rows) AS e LOOP
        IF jsonb_typeof(elem) <> 'object' OR jsonb_typeof(elem -> 'name_key') IS DISTINCT FROM 'string'
           OR btrim(elem ->> 'name_key') = '' THEN
            RAISE EXCEPTION 'reveal-invalid: 원소마다 name_key가 있어야 한다';
        END IF;
        IF jsonb_typeof(elem -> 'seen') IS DISTINCT FROM 'object'
           OR NOT (elem -> 'seen' ? 'reveal_start') OR NOT (elem -> 'seen' ? 'basis')
           OR jsonb_typeof(elem -> 'seen' -> 'reveal_start') NOT IN ('null', 'number')
           OR jsonb_typeof(elem -> 'seen' -> 'basis') NOT IN ('null', 'string')
           OR (jsonb_typeof(elem -> 'seen' -> 'reveal_start') = 'number'
               AND ((elem -> 'seen' ->> 'reveal_start')::numeric
                        NOT BETWEEN 1 AND 2147483647
                    OR (elem -> 'seen' ->> 'reveal_start')::numeric
                        <> trunc((elem -> 'seen' ->> 'reveal_start')::numeric))) THEN
            RAISE EXCEPTION 'reveal-invalid: 원소마다 seen(reveal_start·basis)이 있어야 한다: %', elem ->> 'name_key';
        END IF;
        IF (elem ->> 'name_key') = ANY (keys) THEN
            RAISE EXCEPTION 'reveal-invalid: 같은 줄이 두 번 왔다: %', elem ->> 'name_key';
        END IF;
        value := NULL;
        IF p_mode = 'change' AND elem ? 'reveal_start' THEN
            value := elem -> 'reveal_start';
            IF jsonb_typeof(value) = 'number' THEN
                IF (value::text)::numeric <> trunc((value::text)::numeric)
                   OR (value::text)::numeric NOT BETWEEN 1 AND 2147483647 THEN
                    RAISE EXCEPTION 'reveal-invalid: 공개 회차는 1 이상 정수여야 한다: %', elem ->> 'name_key';
                END IF;
            ELSIF jsonb_typeof(value) <> 'null' THEN
                RAISE EXCEPTION 'reveal-invalid: 공개 회차 형식이 어긋난다: %', elem ->> 'name_key';
            END IF;
        END IF;
        keys := keys || (elem ->> 'name_key');
        picks := picks || CASE p_mode
            WHEN 'change' THEN elem ? 'reveal_start'
            ELSE CASE WHEN jsonb_typeof(elem -> 'revert') = 'boolean' THEN (elem ->> 'revert')::boolean
                      ELSE false END
        END;
        news := news || CASE WHEN jsonb_typeof(value) = 'number' THEN ((value::text)::numeric)::integer END;
        seen_r := seen_r || CASE WHEN jsonb_typeof(elem -> 'seen' -> 'reveal_start') = 'number'
                                 THEN ((elem -> 'seen' ->> 'reveal_start')::numeric)::integer END;
        seen_b := seen_b || (elem -> 'seen' ->> 'basis');
    END LOOP;

    IF NOT (true = ANY (picks)) THEN
        RAISE EXCEPTION 'reveal-invalid: 바꿀 줄이 하나도 없다';
    END IF;

    -- 이름 키 정렬은 바이트 순이다 — DB 기본 정렬 규칙과 무관하게 잠금·결과 순서가 같다.
    IF p_lock THEN
        PERFORM 1
           FROM name_exposure_policy p
          WHERE p.anime_id = p_anime_id AND COALESCE(p.group_key, p.name_key) = p_group_key
          ORDER BY p.name_key COLLATE "C"
            FOR UPDATE;
    END IF;

    -- 바꿀 줄이 그 묶음 안에 있는데 대상이 아니면 고칠 수 없는 이름이다. 지워졌거나 다른 묶음으로 옮겨 간 줄은
    -- 경합이라 아래 줄 집합 비교가 충돌로 거른다.
    SELECT q.k INTO bad
      FROM unnest(keys, picks) AS q(k, pick)
      JOIN name_exposure_policy p ON p.anime_id = p_anime_id AND p.name_key = q.k
     WHERE q.pick
       AND COALESCE(p.group_key, p.name_key) = p_group_key
       AND NOT (p.masks_surfaces AND (p.source <> 'registry'
                OR split_part(p.name_key, ':', 2) IN ('character', 'ability', 'battle')))
     ORDER BY q.k COLLATE "C"
     LIMIT 1;
    IF bad IS NOT NULL THEN
        RAISE EXCEPTION 'reveal-not-editable: 고칠 수 없는 이름이다: %', bad;
    END IF;

    -- 묶음의 지금 대상 줄 집합과 열 때 본 집합·값이 같아야 한다.
    SELECT COALESCE(array_agg(k ORDER BY k COLLATE "C"), '{}') INTO requested FROM unnest(keys) AS k;
    SELECT COALESCE(array_agg(p.name_key ORDER BY p.name_key COLLATE "C"), '{}') INTO current
      FROM name_exposure_policy p
     WHERE p.anime_id = p_anime_id AND COALESCE(p.group_key, p.name_key) = p_group_key
       AND p.masks_surfaces
       AND (p.source <> 'registry' OR split_part(p.name_key, ':', 2) IN ('character', 'ability', 'battle'));
    IF requested <> current THEN
        RAISE EXCEPTION 'reveal-conflict: 묶음의 줄이 바뀌었다';
    END IF;
    SELECT q.k INTO bad
      FROM unnest(keys, seen_r, seen_b) AS q(k, sr, sb)
      JOIN name_exposure_policy p ON p.anime_id = p_anime_id AND p.name_key = q.k
     WHERE p.reveal_start IS DISTINCT FROM q.sr OR p.reveal_basis IS DISTINCT FROM q.sb
     ORDER BY q.k COLLATE "C"
     LIMIT 1;
    IF bad IS NOT NULL THEN
        RAISE EXCEPTION 'reveal-conflict: 열 때 본 값과 지금 값이 다르다: %', bad;
    END IF;

    IF p_mode = 'revert' THEN
        SELECT q.k INTO bad
          FROM unnest(keys, picks) AS q(k, pick)
          JOIN name_exposure_policy p ON p.anime_id = p_anime_id AND p.name_key = q.k
         WHERE q.pick AND p.reveal_basis IS DISTINCT FROM 'manual'
         ORDER BY q.k COLLATE "C"
         LIMIT 1;
        IF bad IS NOT NULL THEN
            RAISE EXCEPTION 'reveal-not-pinned: 사람이 고정한 줄이 아니다: %', bad;
        END IF;
    END IF;

    RETURN QUERY
    SELECT q.k, q.pick, q.nv, p.reveal_start, p.reveal_basis, COALESCE(p.group_key, p.name_key)
      FROM unnest(keys, picks, news) AS q(k, pick, nv)
      JOIN name_exposure_policy p ON p.anime_id = p_anime_id AND p.name_key = q.k
     ORDER BY q.k COLLATE "C";
END;
$$;

REVOKE EXECUTE ON FUNCTION name_reveal_rows(BIGINT, TEXT, JSONB, TEXT, BOOLEAN) FROM PUBLIC;

-- ══════════════════════════════════════════════════════════════════════
-- ③ 결과 모양 — 줄별 방향·구간, 글자 일치 뷰
-- ══════════════════════════════════════════════════════════════════════
-- 방향은 원래 값끼리 비교한다(NULL = 끝까지 가림 = 무한대) — 마지막 경계보다 큰 값(방영 중 작품의 NULL → 15)도
-- 늦춤·앞당김이 뒤집히지 않는다. 구간은 before → after 사이 가림 상태가 바뀌는 경계다: 두 값을 마지막 경계 + 1로
-- 자른 뒤(NULL도 그 값) 그 사이이고, 자른 두 값이 같거나 값이 바뀌지 않았으면 null.
CREATE OR REPLACE FUNCTION name_reveal_row_result(
    p_anime_id BIGINT, p_name_key TEXT, p_before INTEGER, p_after INTEGER
) RETURNS JSONB
LANGUAGE plpgsql
STABLE
SET search_path = public, pg_temp
AS $$
DECLARE
    max_b INTEGER;
    b_val INTEGER;
    a_val INTEGER;
BEGIN
    IF p_before IS NOT DISTINCT FROM p_after THEN
        RETURN jsonb_build_object('name_key', p_name_key, 'before', p_before, 'after', p_after,
                                  'direction', 'none', 'range_from', NULL, 'range_to', NULL);
    END IF;
    SELECT COALESCE(max(a.boundary_n), 0) INTO max_b
      FROM materialized_view_active a WHERE a.anime_id = p_anime_id;
    b_val := LEAST(COALESCE(p_before, max_b + 1), max_b + 1);
    a_val := LEAST(COALESCE(p_after, max_b + 1), max_b + 1);
    RETURN jsonb_build_object(
        'name_key', p_name_key, 'before', p_before, 'after', p_after,
        'direction', CASE
            WHEN p_after IS NULL THEN 'mask'
            WHEN p_before IS NULL THEN 'unmask'
            WHEN p_after > p_before THEN 'mask'
            ELSE 'unmask'
        END,
        'range_from', CASE WHEN a_val <> b_val THEN least(b_val, a_val) END,
        'range_to', CASE WHEN a_val <> b_val THEN greatest(b_val, a_val) - 1 END
    );
END;
$$;

REVOKE EXECUTE ON FUNCTION name_reveal_row_result(BIGINT, TEXT, INTEGER, INTEGER) FROM PUBLIC;

-- 글자 일치 뷰 — 계산 결과(`name_reveal_plan` 행의 JSON 배열) 가운데 일치 행만, 뷰마다 한 번(한 이름이라도 mask면
-- mask), 경계·언어·블록 순.
CREATE OR REPLACE FUNCTION name_reveal_views(p_planned JSONB) RETURNS JSONB
LANGUAGE sql
IMMUTABLE
AS $$
    SELECT COALESCE(jsonb_agg(jsonb_build_object(
               'boundary_n', v.boundary_n, 'lang', v.lang, 'block_type', v.block_type,
               'view_status', v.view_status, 'admin_edited', v.admin_edited, 'direction', v.direction)
             ORDER BY v.boundary_n, v.lang, v.block_type), '[]'::jsonb)
      FROM (
          SELECT p.boundary_n, p.lang, p.block_type,
                 bool_or(p.admin_edited) AS admin_edited,
                 min(p.view_status) AS view_status,
                 CASE WHEN bool_or(p.direction = 'mask') THEN 'mask' ELSE 'unmask' END AS direction
            FROM jsonb_to_recordset(COALESCE(p_planned, '[]'::jsonb)) AS p(
                     boundary_n INTEGER, lang TEXT, block_type TEXT, direction TEXT,
                     surface_hit BOOLEAN, view_status TEXT, admin_edited BOOLEAN)
           WHERE p.surface_hit
           GROUP BY p.boundary_n, p.lang, p.block_type
      ) v;
$$;

REVOKE EXECUTE ON FUNCTION name_reveal_views(JSONB) FROM PUBLIC;

-- ══════════════════════════════════════════════════════════════════════
-- ④ contract.preview_name_reveal — 아무것도 쓰지 않는다(저장과 같은 검사·같은 대상 뷰 계산)
-- ══════════════════════════════════════════════════════════════════════
CREATE OR REPLACE FUNCTION contract.preview_name_reveal(
    anime_id BIGINT,
    group_key TEXT,
    rows JSONB
) RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    result_rows JSONB := '[]';
    planned     JSONB := '[]';
    r           RECORD;
BEGIN
    FOR r IN
        SELECT x.name_key, x.new_reveal, x.cur_reveal
          FROM name_reveal_rows(preview_name_reveal.anime_id, preview_name_reveal.group_key,
                                preview_name_reveal.rows, 'change', false) AS x
         WHERE x.selected
    LOOP
        result_rows := result_rows || jsonb_build_array(name_reveal_row_result(
            preview_name_reveal.anime_id, r.name_key, r.cur_reveal, r.new_reveal));
        planned := planned || COALESCE((
            SELECT jsonb_agg(to_jsonb(pl))
              FROM name_reveal_plan(preview_name_reveal.anime_id, r.name_key, r.cur_reveal, r.new_reveal) AS pl
        ), '[]'::jsonb);
    END LOOP;
    RETURN jsonb_build_object('rows', result_rows, 'views', name_reveal_views(planned), 'change_ids', '[]'::jsonb);
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- ⑤ contract.save_name_reveal — 잠금 → 비교 → 정책 줄·변경 기록·다시 만들 뷰 기록
-- ══════════════════════════════════════════════════════════════════════
-- ⚠️ 행위자·사유는 선례대로 DEFAULT NULL + 본문 필수 검사(PG는 기본값 있는 파라미터 뒤에 기본값 없는 파라미터를
--    두지 못한다 — 0121). 값이 같아도 저장하면 고정(근거 manual)이 서고 변경 기록 1행이 남는다.
CREATE OR REPLACE FUNCTION contract.save_name_reveal(
    anime_id BIGINT,
    group_key TEXT,
    rows JSONB,
    actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    result_rows JSONB := '[]';
    planned     JSONB := '[]';
    step        JSONB;
    change_ids  JSONB := '[]';
    r           RECORD;
    new_change  BIGINT;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION 'reveal-invalid: 행위자 이름은 필수다';
    END IF;
    IF reason IS NULL OR btrim(reason) = '' THEN
        RAISE EXCEPTION 'reveal-invalid: 사유는 필수다';
    END IF;

    FOR r IN
        SELECT x.name_key, x.new_reveal, x.cur_reveal, x.cur_basis, x.row_group_key
          FROM name_reveal_rows(save_name_reveal.anime_id, save_name_reveal.group_key,
                                save_name_reveal.rows, 'change', true) AS x
         WHERE x.selected
    LOOP
        UPDATE name_exposure_policy p
           SET reveal_start = r.new_reveal,
               reveal_basis = 'manual',
               updated_at   = now()
         WHERE p.anime_id = save_name_reveal.anime_id AND p.name_key = r.name_key;

        INSERT INTO name_reveal_change (
            anime_id, name_key, group_key, change_kind, before_reveal_start, after_reveal_start,
            before_basis, after_basis, actor_name, reason
        ) VALUES (
            save_name_reveal.anime_id, r.name_key, r.row_group_key, 'save', r.cur_reveal, r.new_reveal,
            r.cur_basis, 'manual', btrim(save_name_reveal.actor_name), save_name_reveal.reason
        ) RETURNING name_reveal_change.change_id INTO new_change;
        change_ids := change_ids || to_jsonb(new_change);
        result_rows := result_rows || jsonb_build_array(name_reveal_row_result(
            save_name_reveal.anime_id, r.name_key, r.cur_reveal, r.new_reveal));

        -- 미리보기와 같은 계산 — 결과 뷰 목록에 담고, 그 계산대로 기록을 바꾼다.
        step := COALESCE((
            SELECT jsonb_agg(to_jsonb(pl))
              FROM name_reveal_plan(save_name_reveal.anime_id, r.name_key, r.cur_reveal, r.new_reveal) AS pl
        ), '[]'::jsonb);
        planned := planned || step;

        INSERT INTO name_reveal_rebuild_pending AS q (
            anime_id, boundary_n, lang, block_type, name_key, direction, baseline_reveal_start,
            surface_hit, change_id, recorded_at
        )
        SELECT save_name_reveal.anime_id, s.boundary_n, s.lang, s.block_type, r.name_key, s.direction,
               s.baseline_reveal_start, s.surface_hit, new_change, now()
          FROM jsonb_to_recordset(step) AS s(
                   boundary_n INTEGER, lang TEXT, block_type TEXT, direction TEXT,
                   baseline_reveal_start INTEGER, surface_hit BOOLEAN)
        ON CONFLICT ON CONSTRAINT name_reveal_rebuild_pending_pkey DO UPDATE SET
            direction             = EXCLUDED.direction,
            baseline_reveal_start = EXCLUDED.baseline_reveal_start,
            surface_hit           = EXCLUDED.surface_hit,
            change_id             = EXCLUDED.change_id,
            recorded_at           = EXCLUDED.recorded_at,
            -- 새 저장은 사람 확인 대기로 붙든 행을 다시 반영 대기로 돌린다.
            held_version          = NULL,
            held_at               = NULL;
    END LOOP;

    RETURN jsonb_build_object('rows', result_rows, 'views', name_reveal_views(planned), 'change_ids', change_ids);
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- ⑥ contract.revert_name_reveal — 고른 줄의 근거만 비운다(값 유지·다시 만들 뷰 기록 불변)
-- ══════════════════════════════════════════════════════════════════════
-- 기록표를 건드리지 않는 이유: 다음 잡이 자동값으로 값을 바꾸면 지금의 정책 변경 경로가 뷰를 다시 만들고, 안
-- 바꾸면 남은 행이 소비된다.
CREATE OR REPLACE FUNCTION contract.revert_name_reveal(
    anime_id BIGINT,
    group_key TEXT,
    rows JSONB,
    actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    result_rows JSONB := '[]';
    change_ids  JSONB := '[]';
    r           RECORD;
    new_change  BIGINT;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION 'reveal-invalid: 행위자 이름은 필수다';
    END IF;
    IF reason IS NULL OR btrim(reason) = '' THEN
        RAISE EXCEPTION 'reveal-invalid: 사유는 필수다';
    END IF;

    FOR r IN
        SELECT x.name_key, x.cur_reveal, x.cur_basis, x.row_group_key
          FROM name_reveal_rows(revert_name_reveal.anime_id, revert_name_reveal.group_key,
                                revert_name_reveal.rows, 'revert', true) AS x
         WHERE x.selected
    LOOP
        UPDATE name_exposure_policy p
           SET reveal_basis = NULL,
               updated_at   = now()
         WHERE p.anime_id = revert_name_reveal.anime_id AND p.name_key = r.name_key;

        INSERT INTO name_reveal_change (
            anime_id, name_key, group_key, change_kind, before_reveal_start, after_reveal_start,
            before_basis, after_basis, actor_name, reason
        ) VALUES (
            revert_name_reveal.anime_id, r.name_key, r.row_group_key, 'revert', r.cur_reveal, r.cur_reveal,
            r.cur_basis, NULL, btrim(revert_name_reveal.actor_name), revert_name_reveal.reason
        ) RETURNING name_reveal_change.change_id INTO new_change;
        change_ids := change_ids || to_jsonb(new_change);
        result_rows := result_rows || jsonb_build_array(name_reveal_row_result(
            revert_name_reveal.anime_id, r.name_key, r.cur_reveal, r.cur_reveal));
    END LOOP;

    RETURN jsonb_build_object('rows', result_rows, 'views', '[]'::jsonb, 'change_ids', change_ids);
END;
$$;

-- 계약 함수 셋 — PUBLIC 실행을 거두고 어드민 계정에만 준다(`admin_api`는 0136 기본 권한으로 받는다).
REVOKE EXECUTE ON FUNCTION contract.preview_name_reveal(BIGINT, TEXT, JSONB) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION contract.save_name_reveal(BIGINT, TEXT, JSONB, TEXT, TEXT) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION contract.revert_name_reveal(BIGINT, TEXT, JSONB, TEXT, TEXT) FROM PUBLIC;

DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION contract.preview_name_reveal(BIGINT, TEXT, JSONB) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION contract.save_name_reveal(BIGINT, TEXT, JSONB, TEXT, TEXT) TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION contract.revert_name_reveal(BIGINT, TEXT, JSONB, TEXT, TEXT) TO yris_admin_api;
    END IF;
END $$;

-- ══════════════════════════════════════════════════════════════════════
-- ⑦ contract.v_name_reveal — 공개 회차 탭의 이름 줄(대상 정책 줄 1행)
-- ══════════════════════════════════════════════════════════════════════
-- 대상 = 가리는 줄이고, 레지스트리 줄이면 키 둘째 마디가 인물·능력·전투(계약 함수의 대상 술어와 같다). 묶음 단위
-- 모으기·정렬·쪽 나누기·검색은 어드민이 한다 — 이 뷰는 정렬 재료(가린 곳 수·첫 등장·공개 회차)와 묶음 키를 싣는다.
--   kind                    레지스트리 줄은 키 둘째 마디(character → person), 그 밖 출처는 person
--   name_role               비면 출처 값(묶음 키·역할이 채워지기 전 옛 줄)
--   surfaces                비면 {surface}
--   display_ko              레지스트리 줄의 철회 안 된 글로서리 한국어 표기, 그 밖은 NULL(표기 집합·가린 곳 수도
--                           철회 안 된 표기만 쓴다 — 대상 뷰 계산과 같다)
--   last_human_*            그 줄의 마지막 저장·되돌리기 기록
--   recheck*                그 줄의 가장 최근 기록이 고정 풀림이면 참·늘어난 표기·풀린 고정 값(그 뒤 사람 기록이
--                           있으면 거짓·빈 값)
--   first_appearance_ordinal 묶음 키가 레지스트리 엔티티면 등재 표면(contract.v_glossary)과 같은 병합 무리 산식,
--                           아니면 NULL
--   masked_count            (활성 판 × 줄 표기) 쌍의 수 — 가림 토큰이 있는 판의 가림 기록에 그 표기가 있으면 1. 두
--                           언어를 다 센다. 토큰 있는 판만 가림 기록을 펼쳐 (작품, 표기)별로 세고 줄 표기와 잇는다
--                           — 작품 조건이 그 집계까지 내려간다
--   group_masked_count      묶음 안 서로 다른 (활성 판, 표기) 쌍의 수 — 묶음 모든 줄에 같은 값. 로스터 표시명 줄과
--                           레지스트리 줄이 같은 표기(글로서리 한국어 표기)를 나눠 가지면 줄별 수의 합은 한 판 한
--                           표기를 두 번 센다 — 목록·정렬은 이 열을 쓴다
--   mask_pending            그 이름의 반영 대기 기록 행이 하나라도 있음(「반영 대기」 — 사람 확인 대기로 붙든 행은 빼고)
CREATE OR REPLACE VIEW contract.v_name_reveal
WITH (security_invoker = false) AS
SELECT
    p.anime_id,
    p.name_key,
    COALESCE(p.group_key, p.name_key) AS group_key,
    CASE
        WHEN p.source = 'registry' AND split_part(p.name_key, ':', 2) IN ('ability', 'battle')
            THEN split_part(p.name_key, ':', 2)
        ELSE 'person'
    END AS kind,
    p.source,
    COALESCE(p.name_role, p.source) AS name_role,
    p.surface,
    CASE WHEN cardinality(p.surfaces) > 0 THEN p.surfaces ELSE ARRAY[p.surface] END AS surfaces,
    g.display_ko,
    p.reveal_start,
    p.reveal_basis,
    COALESCE(p.reveal_basis = 'manual', false) AS pinned,
    hu.actor_name AS last_human_actor,
    hu.created_at AS last_human_at,
    COALESCE(lc.change_kind = 'pin_released', false) AS recheck,
    CASE WHEN lc.change_kind = 'pin_released' THEN lc.added_surfaces ELSE '{}'::text[] END AS recheck_surfaces,
    CASE WHEN lc.change_kind = 'pin_released' THEN lc.before_reveal_start END AS recheck_released_reveal_start,
    CASE
        WHEN EXISTS (SELECT 1 FROM entity e WHERE e.entity_id = COALESCE(p.group_key, p.name_key)) THEN
            COALESCE(
                (SELECT min(dv.episode_ordinal)
                   FROM (
                        WITH RECURSIVE up(id, next_id, depth) AS (
                            SELECT e.entity_id, e.merged_into, 0
                              FROM entity e WHERE e.entity_id = COALESCE(p.group_key, p.name_key)
                            UNION ALL
                            SELECT e.entity_id, e.merged_into, up.depth + 1
                              FROM entity e JOIN up ON e.entity_id = up.next_id
                             WHERE up.depth < 16
                        ),
                        down(id, depth) AS (
                            SELECT id, 0 FROM up WHERE next_id IS NULL
                            UNION ALL
                            SELECT e.entity_id, down.depth + 1
                              FROM entity e JOIN down ON e.merged_into = down.id
                             WHERE down.depth < 16
                        )
                        SELECT id FROM down
                        UNION
                        SELECT COALESCE(p.group_key, p.name_key)
                   ) grp(id)
                   JOIN delta_fact df ON df.fold_key = grp.id
                   JOIN delta_version dv ON dv.delta_version_id = df.delta_version_id
                   JOIN delta_active_pointer ap
                     ON ap.anime_id = dv.anime_id AND ap.episode_ordinal = dv.episode_ordinal
                    AND ap.block = dv.block AND ap.active_version = dv.version
                  WHERE dv.anime_id = p.anime_id),
                (SELECT ge.first_episode FROM glossary_entry ge
                  WHERE ge.anime_id = p.anime_id AND ge.entity_id = COALESCE(p.group_key, p.name_key))
            )
    END AS first_appearance_ordinal,
    COALESCE(mc.masked_count, 0) AS masked_count,
    COALESCE(gmc.group_masked_count, 0) AS group_masked_count,
    EXISTS (
        SELECT 1 FROM name_reveal_rebuild_pending r
         WHERE r.anime_id = p.anime_id AND r.name_key = p.name_key AND r.held_version IS NULL
    ) AS mask_pending
FROM name_exposure_policy p
LEFT JOIN glossary_entry g
  ON p.source = 'registry' AND g.anime_id = p.anime_id AND g.entity_id = p.name_key AND g.withdrawn_at IS NULL
LEFT JOIN LATERAL (
    SELECT c.actor_name, c.created_at
      FROM name_reveal_change c
     WHERE c.anime_id = p.anime_id AND c.name_key = p.name_key AND c.change_kind IN ('save', 'revert')
     ORDER BY c.change_id DESC
     LIMIT 1
) hu ON true
LEFT JOIN LATERAL (
    SELECT c.change_kind, c.added_surfaces, c.before_reveal_start
      FROM name_reveal_change c
     WHERE c.anime_id = p.anime_id AND c.name_key = p.name_key
     ORDER BY c.change_id DESC
     LIMIT 1
) lc ON true
LEFT JOIN (
    SELECT rs.anime_id, rs.name_key, sum(ms.views)::int AS masked_count
      FROM (
          SELECT q.anime_id, q.name_key,
                 unnest(CASE WHEN cardinality(q.surfaces) > 0 THEN q.surfaces ELSE ARRAY[q.surface] END) AS s
            FROM name_exposure_policy q
          UNION
          SELECT q.anime_id, q.name_key, ge.display_ko
            FROM name_exposure_policy q
            JOIN glossary_entry ge ON ge.anime_id = q.anime_id AND ge.entity_id = q.name_key
           WHERE q.source = 'registry' AND ge.display_ko IS NOT NULL AND ge.withdrawn_at IS NULL
      ) rs
      JOIN (
          SELECT mv.anime_id, x.s, count(*) AS views
            FROM materialized_view_active a
            JOIN materialized_view mv
              ON mv.anime_id = a.anime_id AND mv.boundary_n = a.boundary_n
             AND mv.lang = a.lang AND mv.block_type = a.block_type AND mv.version = a.active_version
           CROSS JOIN LATERAL unnest(mv.masked_surfaces) AS x(s)
           WHERE mv.mask_token_count > 0
           GROUP BY mv.anime_id, x.s
      ) ms ON ms.anime_id = rs.anime_id AND ms.s = rs.s
     GROUP BY rs.anime_id, rs.name_key
) mc ON mc.anime_id = p.anime_id AND mc.name_key = p.name_key
LEFT JOIN (
    SELECT gs.anime_id, gs.group_key, sum(ms.views)::int AS group_masked_count
      FROM (
          SELECT DISTINCT rs.anime_id, rs.group_key, rs.s
            FROM (
                SELECT q.anime_id, COALESCE(q.group_key, q.name_key) AS group_key,
                       unnest(CASE WHEN cardinality(q.surfaces) > 0 THEN q.surfaces ELSE ARRAY[q.surface] END)
                           AS s
                  FROM name_exposure_policy q
                 WHERE q.masks_surfaces
                   AND (q.source <> 'registry'
                        OR split_part(q.name_key, ':', 2) IN ('character', 'ability', 'battle'))
                UNION ALL
                SELECT q.anime_id, COALESCE(q.group_key, q.name_key), ge.display_ko
                  FROM name_exposure_policy q
                  JOIN glossary_entry ge ON ge.anime_id = q.anime_id AND ge.entity_id = q.name_key
                 WHERE q.source = 'registry' AND q.masks_surfaces
                   AND split_part(q.name_key, ':', 2) IN ('character', 'ability', 'battle')
                   AND ge.display_ko IS NOT NULL AND ge.withdrawn_at IS NULL
            ) rs
      ) gs
      JOIN (
          SELECT mv.anime_id, x.s, count(*) AS views
            FROM materialized_view_active a
            JOIN materialized_view mv
              ON mv.anime_id = a.anime_id AND mv.boundary_n = a.boundary_n
             AND mv.lang = a.lang AND mv.block_type = a.block_type AND mv.version = a.active_version
           CROSS JOIN LATERAL unnest(mv.masked_surfaces) AS x(s)
           WHERE mv.mask_token_count > 0
           GROUP BY mv.anime_id, x.s
      ) ms ON ms.anime_id = gs.anime_id AND ms.s = gs.s
     GROUP BY gs.anime_id, gs.group_key
) gmc ON gmc.anime_id = p.anime_id AND gmc.group_key = COALESCE(p.group_key, p.name_key)
WHERE p.masks_surfaces
  AND (p.source <> 'registry' OR split_part(p.name_key, ':', 2) IN ('character', 'ability', 'battle'));

COMMENT ON VIEW contract.v_name_reveal IS
    '어드민 공개 회차 탭 — 대상 이름 줄 1행(묶음 키·줄 역할·공개 회차·고정·마지막 사람 기록·재확인·첫 등장·가린 곳 수)';

-- ══════════════════════════════════════════════════════════════════════
-- ⑧ contract.v_name_reveal_change — 공개 회차 변경 기록 1행
-- ══════════════════════════════════════════════════════════════════════
-- 정책 줄이 지워져도 기록은 남는다 — 그때 대표 표면은 NULL이고, 종류는 키 모양(레지스트리 키 둘째 마디)으로 가른다.
CREATE OR REPLACE VIEW contract.v_name_reveal_change
WITH (security_invoker = false) AS
SELECT
    c.change_id,
    c.anime_id,
    c.name_key,
    c.group_key,
    CASE
        WHEN (p.source = 'registry' OR p.source IS NULL)
             AND split_part(c.name_key, ':', 2) IN ('ability', 'battle')
            THEN split_part(c.name_key, ':', 2)
        ELSE 'person'
    END AS kind,
    p.surface,
    c.change_kind,
    c.before_reveal_start,
    c.after_reveal_start,
    c.before_basis,
    c.after_basis,
    c.added_surfaces,
    c.actor_name,
    c.reason,
    c.job_id,
    c.created_at
FROM name_reveal_change c
LEFT JOIN name_exposure_policy p ON p.anime_id = c.anime_id AND p.name_key = c.name_key;

COMMENT ON VIEW contract.v_name_reveal_change IS
    '어드민 공개 회차 변경 기록 1행 — 저장·자동값 되돌리기·고정 풀림(지운 줄의 기록도 남는다)';

-- ══════════════════════════════════════════════════════════════════════
-- ⑨ contract.v_view_rebuild_pending — 0203 열 그대로 + 끝에 origin(fact·reveal·both)
-- ══════════════════════════════════════════════════════════════════════
-- 사실 교정 기록 ∪ 공개 회차 기록의 글자 일치 반영 대기 행(붙든 행 제외)을 뷰 1행으로 합친다(시각은 이른 쪽).
-- 합치기는 기록 행을 이어 붙인 뒤 뷰 키로 묶는다 — 작품 조건이 묶음 키라 두 원천 표의 색인까지 내려간다. 기록 뷰가 축 정리로 사라졌으면
-- 상태·사람 수정이 NULL이다(다음 잡의 후보 구성이 그 행을 지운다).
CREATE OR REPLACE VIEW contract.v_view_rebuild_pending
WITH (security_invoker = false) AS
SELECT
    k.anime_id,
    k.boundary_n,
    k.lang,
    k.block_type,
    k.recorded_at,
    mv.status AS view_status,
    mv.admin_edited,
    k.origin
FROM (
    SELECT u.anime_id, u.boundary_n, u.lang, u.block_type,
           min(u.recorded_at) AS recorded_at,
           CASE
               WHEN bool_or(u.is_fact) AND bool_or(NOT u.is_fact) THEN 'both'
               WHEN bool_or(u.is_fact) THEN 'fact'
               ELSE 'reveal'
           END AS origin
      FROM (
          SELECT rp.anime_id, rp.boundary_n, rp.lang, rp.block_type, rp.recorded_at, true AS is_fact
            FROM view_rebuild_pending rp
          UNION ALL
          SELECT r.anime_id, r.boundary_n, r.lang, r.block_type, r.recorded_at, false
            FROM name_reveal_rebuild_pending r
           WHERE r.surface_hit AND r.held_version IS NULL
      ) u
     GROUP BY u.anime_id, u.boundary_n, u.lang, u.block_type
) k
LEFT JOIN materialized_view_active ap
  ON ap.anime_id = k.anime_id AND ap.boundary_n = k.boundary_n
 AND ap.lang = k.lang AND ap.block_type = k.block_type
LEFT JOIN materialized_view mv
  ON mv.anime_id = k.anime_id AND mv.boundary_n = k.boundary_n
 AND mv.lang = k.lang AND mv.block_type = k.block_type
 AND mv.version = ap.active_version;

COMMENT ON VIEW contract.v_view_rebuild_pending IS
    '다음 증분 잡에서 다시 만들어질 뷰(뷰 1행) — 사실 교정·공개 회차 기록 합치기, 이른 기록 시각·지금 상태·사람 수정 여부·원천';

-- ══════════════════════════════════════════════════════════════════════
-- ⑩ contract.v_review_queue — 0203 정의 전문, 말미 두 열의 원천만 두 기록으로(열 이름·순서·타입 불변)
-- ══════════════════════════════════════════════════════════════════════
-- 다음 v_review_queue 재정의는 이 두 열까지 다시 적는다.
CREATE OR REPLACE VIEW contract.v_review_queue
WITH (security_invoker = false) AS
SELECT
    mv.anime_id,
    mv.boundary_n,
    mv.lang,
    mv.block_type,
    mv.status,
    mv.signal_forward_bleed,
    mv.signal_harness,
    mv.signal_enriched_auto,
    mv.signal_name_auto,
    mv.signal_masking_fallback,
    mv.signal_isolation,
    mv.payload AS payload_preview,         -- 스포일러-세이프 미리보기(진단 필드 부재)
    mv.mask_token_count,                   -- 게시본에 남은 마스킹 토큰 수(과차단 실측)
    mv.masked_surfaces,                    -- 그 마스킹을 일으킨 표면 목록(gate①·② 합집합)
    mv.released_by,                        -- 검역 해제자(사람-필수 해제 감사 — 어드민 이름)
    mv.released_at,
    mv.quarantine_confirmed_by,            -- 검역 유지 확인자(정탐 라벨 수확 채널)
    mv.quarantine_confirmed_at,
    CASE                                   -- 하네스 뷰층 판정 — 원천은 행 스탬프(조인 아님)
        WHEN mv.harness_stop_reason = '' THEN NULL
        -- 무판정은 판정이 아니다(0143 규율 — 모르는 것을 판정으로 읽지 않는다). 인프라 장애
        -- 구간의 뷰를 fail로 라벨하면 검수자가 품질 불합격으로 오독한다. 사유 열은
        -- judge_unavailable을 그대로 실어 「왜 판정이 없는가」를 말한다.
        WHEN mv.harness_stop_reason = 'judge_unavailable' THEN NULL
        WHEN mv.harness_stop_reason = 'pass' THEN 'pass'
        ELSE 'fail'
    END AS quality_decision,
    NULLIF(mv.harness_stop_reason, '') AS quality_stop_reason,
    -- 지적 목록은 **내용 축**(그 프로즈 해시의 최신 채점)이고 판정·사유는 **판 축**(활성 판의
    -- 스탬프)이다. 판 되돌리기 뒤에는 둘이 다른 채점 세대를 말할 수 있다 — 지적은 참고 축이라
    -- 이 갈림을 허용한다(판정의 정본은 언제나 스탬프).
    qr.findings    AS quality_findings,    -- criterion별 지적(fail의 사유 — 참고 축, 조인 유래)
    hr.reason_code AS harness_reason_code,          -- 하네스 신호 사유(repaired·k_reached…)
    hr.detail      AS harness_reason_detail,        -- 시도 라운드·채택 여부·지적 목록
    fb.reason_code AS forward_bleed_reason_code,    -- 전방 누출 신호 사유
    fb.detail      AS forward_bleed_reason_detail,  -- delta별 (회차·줄 앵커·인용 검증)
    iso.reason_code AS isolation_reason_code,       -- 격리 사유(schema_reject·oversize…)
    iso.detail      AS isolation_reason_detail,
    mv.generated_trace_id,                          -- 이 행을 낸 런의 관측 좌표(NULL = 배선 전 산출)
    length(mv.payload::text)::int AS payload_len,   -- 게시본 본문 길이(문자 수 — 서버 산출)
    mv.version,                                     -- 지금 유효한 판 번호(되돌리기 화면 입구)
    mv.admin_edited,                                -- 이 판이 사람 직접 교정본인가
    -- 누출 근거 번역(자막 원문 비저장 대응): 증거의 (미래 회차, 줄)을 그 줄에서 파생된 저장
    -- 사실로 바꿔 보여준다 — 검수자는 줄 번호가 아니라 「미래의 어떤 사실이 앞질러 실렸나」를
    -- 읽는다. 파생 사실은 저장 가능 분류라 원문 비저장 규율과 무저촉. source는 현재 자막 축뿐
    -- (누출 증거 자체가 미래 자막 대조 산출)이며 위키 유래 근거 축이 생기면 값이 늘어난다.
    fbe.facts      AS forward_bleed_evidence_facts,
    -- 원어(EN) 형제의 판정·지적(번역 행 전용 — 원어 행은 NULL). KO 승인이 EN을 동반 승인하는
    -- 구조에서 KO 화면만 보는 검수자가 원어 전용 지적(사실 충실성 축 — 원어 심판 소관)을 못
    -- 보면, 지적 미확인 승인이 성립한다. 형제 활성 판의 스탬프·지적을 이 행에 함께 싣는다.
    CASE
        WHEN sib.harness_stop_reason IS NULL OR sib.harness_stop_reason = '' THEN NULL
        WHEN sib.harness_stop_reason = 'judge_unavailable' THEN NULL
        WHEN sib.harness_stop_reason = 'pass' THEN 'pass'
        ELSE 'fail'
    END AS source_quality_decision,
    NULLIF(sib.harness_stop_reason, '') AS source_quality_stop_reason,
    sqr.findings AS source_quality_findings,
    -- 환각 자문(비차단) — 사유 열 관례 그대로 {kind}_reason_code/detail 한 쌍. 짝이 되는
    -- signal_* 불리언은 **의도적으로 없다**(자문은 게시를 막지 않는다 — 차단 신호와 같은 무게로
    -- 읽지 말라는 뜻을 열 의미로 새긴다). detail의 deltas[].claims = 심판이 무근거라 지목해 코드
    -- 검산을 통과한 delta 발췌(파생문 — 자막 원문 비저장 무저촉, 0160 영속분).
    adv.reason_code AS advisory_score_reason_code,
    adv.detail      AS advisory_score_reason_detail,
    -- 다음 증분 잡에서 다시 만들어질 뷰 — 사실 교정 기록(0200) ∪ 공개 회차 기록의 글자 일치 반영 대기 행(0210 —
    -- 붙든 행 제외). 둘 다 없으면 거짓이다. 시각은 두 기록 중 이른 쪽.
    (rp.anime_id IS NOT NULL OR nr.recorded_at IS NOT NULL) AS rebuild_pending,
    LEAST(rp.recorded_at, nr.recorded_at) AS rebuild_pending_at

FROM materialized_view mv
JOIN materialized_view_active ap
    ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
   AND ap.lang = mv.lang AND ap.block_type = mv.block_type
   AND ap.active_version = mv.version                  -- 활성 판만(지나간 판은 검수 대상이 아니다)
LEFT JOIN LATERAL (
    SELECT jsonb_agg(DISTINCT jsonb_build_object(
               'future_ordinal', sf.episode_ordinal,
               'line', ev.line,
               'source', 'subtitle',
               'fact_type', sf.fact_type,
               'content', sf.content,
               -- 심판이 무근거라 지목한 delta 발췌(가산 감사 — 구 행은 빈 문자열). 좌표·사실
               -- 문면만으로는 「delta의 어느 서술이 걸렸는가」를 검수자가 볼 수 없었다.
               'delta_claim', COALESCE(ev.delta_claim, ''))) AS facts
      FROM view_review_reason rr
      CROSS JOIN LATERAL jsonb_array_elements(COALESCE(rr.detail -> 'deltas', '[]'::jsonb)) d
      CROSS JOIN LATERAL (SELECT (e ->> 'future_ordinal')::int AS future_ordinal,
                                 (e ->> 'line')::int AS line,
                                 (e ->> 'delta_claim') AS delta_claim
                            FROM jsonb_array_elements(COALESCE(d -> 'evidence', '[]'::jsonb)) e) ev
      JOIN subtitle_fact sf
        ON sf.anime_id = rr.anime_id AND sf.episode_ordinal = ev.future_ordinal
       AND sf.is_active AND ev.line = ANY (sf.line_anchors)
     WHERE rr.anime_id = mv.anime_id AND rr.boundary_n = mv.boundary_n
       AND rr.lang = mv.lang AND rr.block_type = mv.block_type
       AND rr.view_version = mv.version AND rr.reason_kind = 'forward_bleed'
) fbe ON TRUE
LEFT JOIN materialized_view sib
    ON mv.lang <> 'en'
   AND sib.anime_id = mv.anime_id AND sib.boundary_n = mv.boundary_n
   AND sib.lang = 'en' AND sib.block_type = mv.block_type
   AND sib.version = (SELECT sap.active_version FROM materialized_view_active sap
                       WHERE sap.anime_id = mv.anime_id AND sap.boundary_n = mv.boundary_n
                         AND sap.lang = 'en' AND sap.block_type = mv.block_type)
LEFT JOIN LATERAL (
    SELECT q.findings
      FROM quality_review q
     WHERE q.layer = 'view'
       AND sib.anime_id IS NOT NULL
       AND q.anime_id = sib.anime_id
       AND sib.prose_input_hash <> ''
       AND q.target_content_id = sib.anime_id || ':' || sib.boundary_n || ':' || sib.lang
                                 || ':' || sib.block_type || '#' || sib.prose_input_hash
     ORDER BY q.created_at DESC
     LIMIT 1
) sqr ON true
LEFT JOIN LATERAL (
    SELECT q.findings
      FROM quality_review q
     WHERE q.layer = 'view'
       AND q.anime_id = mv.anime_id
       AND mv.prose_input_hash <> ''
       -- 결합 키 = 기록 측 `harness.quality_review.view_content_id`와 같은 조립(정본은 그 함수).
       AND q.target_content_id = mv.anime_id || ':' || mv.boundary_n || ':' || mv.lang
                                 || ':' || mv.block_type || '#' || mv.prose_input_hash
     ORDER BY q.created_at DESC
     LIMIT 1
) qr ON true
LEFT JOIN view_review_reason hr
    ON hr.anime_id = mv.anime_id AND hr.boundary_n = mv.boundary_n
   AND hr.lang = mv.lang AND hr.block_type = mv.block_type
   AND hr.reason_kind = 'harness'
   AND hr.view_version = mv.version    -- 지금 나가는 판의 사유만(옛 판 사유는 이 칸을 채우지 않는다)
LEFT JOIN view_review_reason fb
    ON fb.anime_id = mv.anime_id AND fb.boundary_n = mv.boundary_n
   AND fb.lang = mv.lang AND fb.block_type = mv.block_type
   AND fb.reason_kind = 'forward_bleed'
   AND fb.view_version = mv.version
LEFT JOIN view_review_reason iso
    ON iso.anime_id = mv.anime_id AND iso.boundary_n = mv.boundary_n
   AND iso.lang = mv.lang AND iso.block_type = mv.block_type
   AND iso.reason_kind = 'isolation'
   AND iso.view_version = mv.version
LEFT JOIN view_review_reason adv
    ON adv.anime_id = mv.anime_id AND adv.boundary_n = mv.boundary_n
   AND adv.lang = mv.lang AND adv.block_type = mv.block_type
   AND adv.reason_kind = 'advisory_score'
   AND adv.view_version = mv.version
LEFT JOIN view_rebuild_pending rp
    ON rp.anime_id = mv.anime_id AND rp.boundary_n = mv.boundary_n
   AND rp.lang = mv.lang AND rp.block_type = mv.block_type
-- 공개 회차 기록은 행마다 키 색인으로 찾는다 — 두 기록의 합집합을 먼저 만들면 작품 조건이 내려가지 않는다.
LEFT JOIN LATERAL (
    SELECT min(r.recorded_at) AS recorded_at
      FROM name_reveal_rebuild_pending r
     WHERE r.anime_id = mv.anime_id AND r.boundary_n = mv.boundary_n
       AND r.lang = mv.lang AND r.block_type = mv.block_type AND r.surface_hit
       AND r.held_version IS NULL
) nr ON true;

-- ══════════════════════════════════════════════════════════════════════
-- ⑪ contract.v_name_reveal_hold — 사람 확인 대기로 붙든 기록(뷰 × 붙든 대표 판 1행)
-- ══════════════════════════════════════════════════════════════════════
-- 대표 판이 사람 수정본이라 잡이 새 판을 이력에만 쌓은 뷰다 — 대표 판은 공개 회차를 바꾸기 전 이름을 그대로
-- 보인다. 지금 대표 판 번호와 사람 수정본 여부를 함께 싣는다: 붙든 판이 더 이상 대표가 아니면(어드민의 재교정·판
-- 선택) 소비자가 대조로 거른다 — 낡은 행은 다음 잡의 계획이 지운다.
CREATE OR REPLACE VIEW contract.v_name_reveal_hold
WITH (security_invoker = false) AS
SELECT
    h.anime_id,
    h.boundary_n,
    h.lang,
    h.block_type,
    h.held_version,
    ap.active_version,
    COALESCE(mv.admin_edited, false) AS admin_edited,
    h.name_keys,
    h.change_ids,
    h.held_at
FROM (
    SELECT r.anime_id, r.boundary_n, r.lang, r.block_type, r.held_version,
           array_agg(r.name_key ORDER BY r.name_key COLLATE "C") AS name_keys,
           array_agg(r.change_id ORDER BY r.name_key COLLATE "C") AS change_ids,
           max(r.held_at) AS held_at
      FROM name_reveal_rebuild_pending r
     WHERE r.held_version IS NOT NULL
     GROUP BY r.anime_id, r.boundary_n, r.lang, r.block_type, r.held_version
) h
LEFT JOIN materialized_view_active ap
  ON ap.anime_id = h.anime_id AND ap.boundary_n = h.boundary_n
 AND ap.lang = h.lang AND ap.block_type = h.block_type
LEFT JOIN materialized_view mv
  ON mv.anime_id = h.anime_id AND mv.boundary_n = h.boundary_n
 AND mv.lang = h.lang AND mv.block_type = h.block_type
 AND mv.version = ap.active_version;

COMMENT ON VIEW contract.v_name_reveal_hold IS
    '공개 회차 기록 중 사람 확인 대기로 붙든 뷰(뷰·붙든 대표 판 1행) — 이름 키·변경 번호·지금 대표 판 번호·사람 수정본 여부(붙든 판 = 지금 대표 판일 때만 유효)';

-- 새 이름 줄·변경 기록·붙듦 뷰는 어드민 계정에만 준다(챗봇 계정 제외). 고쳐 쓴 두 뷰는 0203 부여를 다시 낸다.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT ON contract.v_name_reveal TO admin_api;
        GRANT SELECT ON contract.v_name_reveal_change TO admin_api;
        GRANT SELECT ON contract.v_name_reveal_hold TO admin_api;
        GRANT SELECT ON contract.v_view_rebuild_pending TO admin_api;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_name_reveal TO yris_admin_api;
        GRANT SELECT ON contract.v_name_reveal_change TO yris_admin_api;
        GRANT SELECT ON contract.v_name_reveal_hold TO yris_admin_api;
        GRANT SELECT ON contract.v_view_rebuild_pending TO yris_admin_api;
        GRANT SELECT ON contract.v_review_queue TO yris_admin_api;
    END IF;
END $$;
