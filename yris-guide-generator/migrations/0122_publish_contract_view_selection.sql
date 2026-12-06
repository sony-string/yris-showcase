-- 0122 · publish 소유 · 검수 단계의 판 선택 — 활성 포인터를 검수자가 고른 판으로 옮긴다
--
-- 존재 이유: 재생성이 판을 쌓으면(0109) 검수자 앞에는 같은 뷰의 여러 산출이 놓인다. 그런데 그중
-- 무엇을 승인 대상으로 삼을지 고를 통로가 없었다 — 계약 표면은 전부 활성 판만 내므로(0110) 검수
-- 화면에 뜨는 것은 언제나 마지막에 얹힌 판이고, 어드민이 「직전 판이 더 낫다」고 판단해도 그 판을
-- 검수·승인 대상으로 세울 수단이 0이다. 판 목록 뷰(0110·0120)가 본문까지 내주어 **비교는 되는데
-- 선택이 안 되는** 상태였다.
--
-- ══════════════════════════════════════════════════════════════════════
-- 왜 되돌리기(0110)를 쓰지 않는가
-- ══════════════════════════════════════════════════════════════════════
-- 되돌리기는 「예전에 나가던 게시본으로 급히 복귀」다. 그래서 대상 판을 그 자리에서 `published`로
-- 만들고(재승인 없음), 그 대신 대상이 **게시를 거친 판**으로 좁다(`version_published_at IS NOT NULL`).
-- 검수 선택은 정반대 성격이다: 아직 아무것도 나가지 않은 판들 사이에서 무엇을 검수·승인 대상으로
-- 삼을지 고르는 일이라, 게시 이력이 자격 조건이면 **고를 수 있는 판이 하나도 없다**(재생성 직후의
-- 새 판은 전부 나간 적이 없다). 반대로 되돌리기의 즉시 게시 의미론을 그대로 빌리면 검수 조작 하나가
-- 승인 절차를 건너뛴 게시가 된다.
--
-- 두 연산은 같은 포인터를 움직이지만 자격·상태 의미론·감사 축이 전부 다르다. 한 함수의 갈래로
-- 합치면 호출 하나가 어느 규율을 받는지 파라미터로 갈리고, 그 파라미터를 잘못 준 호출이 곧
-- 승인 우회가 된다 — 갈라 두는 쪽이 안전하다.
--
-- ══════════════════════════════════════════════════════════════════════
-- 상태 의미론 — 이 함수는 게시 상태를 만들지 않는다
-- ══════════════════════════════════════════════════════════════════════
-- 포인터만 옮기고 **어느 판의 상태도 바꾸지 않는다**. 고른 판은 자기가 갖고 있던 검수 상태 그대로
-- 활성이 된다. 그래서 `approved`인 판이 활성인 상태에서 `draft`인 판을 고르면 그 뷰는 자연히
-- 「승인 전」으로 돌아간다 — 승인은 판정한 산출에 붙은 사실이지 뷰에 붙은 사실이 아니기 때문이다.
-- 반대 방향(`draft` 활성에서 `approved` 판 선택)은 그 판이 이미 사람의 승인을 받았다는 뜻이라
-- 승격 큐가 그 판을 다시 집는다. 승인 우회가 아니다: 우회는 「승인받지 않은 산출이 나가는 것」이고
-- 여기서 나가는 것은 승인받은 그 산출 자체다.
--
-- ⚠️ **이미 게시 중인 뷰는 거부한다**(활성 판의 상태가 `published`). 게시 상한(`max_published_boundary`)과
--    승격 큐는 활성 판만 세므로, 게시 중인 판에서 포인터를 떼는 순간 사용자에게 열려 있던 회차가
--    검수 화면의 조작 하나로 닫힌다 — 검수 단계의 비교·선택이 서빙을 건드리면 안 된다. 나가 있는
--    것을 바꾸는 판단은 되돌리기(과거 게시본 복귀)와 내림·재승인 경로가 이미 담당한다.
-- ⚠️ 억제 중인 뷰도 거부한다(0110과 같은 자리). 억제는 「이 뷰는 지금 나가면 안 된다」는 명시
--    판정이고, 그 상태에서 활성 판을 갈아 끼우면 해제 시점에 무엇이 나갈지가 조용히 달라진다.
-- ⚠️ 이미 활성인 판은 거부한다(0089·0110 관례 — 바뀌는 것이 없는 호출은 성공으로 위장하지 않는다).
-- ⚠️ 앞·뒤 어느 방향으로도 옮길 수 있다. 검수 비교가 목적이라 「직전 판으로 돌아갔다가 다시 새 판으로」가
--    정상 사용이다 — 되돌리기와 달리 여기엔 되돌아갈 수 없는 방향이 없다.
--
-- 거부의 축은 **활성 판**이지 대상 판이 아니다. 재생성 직후(활성 = 새 draft, 직전 판 = 게시본)에
-- 직전 판을 고르는 것은 이 통로의 대표 사용례라 막지 않는다 — 그 판은 이미 사람이 승인해 내보낸
-- 산출이고, 선택은 그 상태를 만들지 않고 그대로 두는 것뿐이다. 여기서 새로 나가는 산출은 없다.
-- 반대로 승인된 판을 고르면 승격 큐가 그 판을 집는데, 그것도 우회가 아니다: 나가는 것은 사람이
-- 승인한 바로 그 산출이다. 이 통로가 만들 수 없는 것은 「승인받지 않은 산출의 게시」 하나다.
--
-- ══════════════════════════════════════════════════════════════════════
-- 감사 축 — 별도 장부를 두지 않는다
-- ══════════════════════════════════════════════════════════════════════
-- 되돌리기는 전용 장부(`view_rollback`)를 갖는다. 그 표가 선 시점(0110)에는 뷰에 일어난 일을 판별로
-- 적는 자리가 어디에도 없었기 때문이다. 지금은 있다 — 0111의 전이 이력이 판 번호·행위자·원인·사유를
-- 행마다 나르고 추가 전용이다. 판 선택의 「누가 언제 어느 판을 왜 골랐나」는 그 표에서 완결되므로
-- 장부를 하나 더 두면 같은 사실이 두 자리에 남는다(0109가 판 보관에서 거부한 바로 그 형태다).
--
-- 대신 원인 어휘에 `select`가 는다. 기존 어휘로 덮을 수 없다: `rollback`을 재사용하면 즉시 게시인
-- 사건과 게시를 만들지 않는 사건이 한 코드로 뭉개져, 감사가 「이 판은 나갔던 판인가」를 이력에서
-- 물을 수 없게 된다. `approve`도 아니다 — 선택은 승인이 아니고, 고른 판의 승인 여부는 그 판이
-- 이미 들고 있던 상태다.

-- ══════════════════════════════════════════════════════════════════════
-- ① 전이 원인 어휘 확장 — `select`
-- ══════════════════════════════════════════════════════════════════════
-- 0111은 불변 장부라 고치지 않고 신규 번호의 제약 교체로 얹는다(0028 선례). 표 자체는 materialize
-- 소유지만 어휘를 늘리는 주체는 그 원인을 만드는 쓰기 계약이다 — 0112가 같은 표의 귀속(행위자·원인)을
-- publish 쪽에서 심은 것과 같은 자리이고, 0119(materialize)가 publish 계약 뷰를 다시 세운 것의 반대
-- 방향이다. 코드 레이어 어휘는 `contracts.enums.VIEW_TRANSITION_CAUSES`가 병행한다.
ALTER TABLE view_status_transition DROP CONSTRAINT IF EXISTS view_status_transition_cause_ck;
ALTER TABLE view_status_transition ADD CONSTRAINT view_status_transition_cause_ck CHECK (cause IN (
    'materialize', 'rematerialize', 'validate', 'succession', 'quarantine_release',
    'approve', 'publish', 'hide', 'demote', 'rollback',
    'select',        -- 검수자가 이 판을 검수·승인 대상으로 골랐다(게시 상태를 만들지 않는다)
    'unattributed'));

-- ══════════════════════════════════════════════════════════════════════
-- ② 포착 트리거 전문 교체 — 상태 델타가 0인 포인터 이동을 둘로 넓힌다
-- ══════════════════════════════════════════════════════════════════════
-- 0111 원문 그대로에 조건 한 곳만 는다. 그 트리거는 상태가 실제로 달라진 전이만 적되 되돌리기 하나를
-- 예외로 두는데, 판 선택은 **어느 행의 상태도 바꾸지 않으므로** 그 예외에 들지 못하면 이력에서 통째로
-- 빠진다(포인터만 움직인 사건이라 표에는 델타가 없다). 예외의 기준은 원래부터 "상태가 바뀌었나"가
-- 아니라 "지금 나가는 것이 이 판으로 바뀌었나"였고, 그 부류가 이제 둘이다.
--
-- 기록을 이 함수에서 직접 INSERT하지 않고 트리거를 계속 쓰는 이유는 0111의 판단 그대로다: 이력을
-- 쓰는 자리가 여럿이 되는 순간 그중 하나가 빠진 사건은 「아무 일도 없었다」와 구분되지 않는다.
CREATE OR REPLACE FUNCTION materialized_view_record_transition() RETURNS trigger AS $$
DECLARE
    declared_actor  TEXT := nullif(btrim(coalesce(current_setting('yris.actor', true), '')), '');
    declared_cause  TEXT := nullif(btrim(coalesce(current_setting('yris.cause', true), '')), '');
    declared_reason TEXT := nullif(coalesce(current_setting('yris.reason', true), ''), '');
    has_prior_version BOOLEAN;
BEGIN
    IF TG_OP = 'INSERT' THEN
        SELECT EXISTS (
            SELECT 1 FROM materialized_view v
             WHERE v.anime_id = NEW.anime_id AND v.boundary_n = NEW.boundary_n
               AND v.lang = NEW.lang AND v.block_type = NEW.block_type
               AND v.version < NEW.version
        ) INTO has_prior_version;
        INSERT INTO view_status_transition (
            anime_id, boundary_n, lang, block_type, version,
            from_status, to_status, actor, cause, reason)
        VALUES (
            NEW.anime_id, NEW.boundary_n, NEW.lang, NEW.block_type, NEW.version,
            NULL, NEW.status, coalesce(declared_actor, 'pipeline'),
            CASE WHEN has_prior_version THEN 'rematerialize' ELSE 'materialize' END,
            declared_reason);
        RETURN NULL;
    END IF;

    -- 델타 없이도 적는 두 원인 = 포인터를 옮기는 사건. 되돌아간 판은 대개 이미 `published`고,
    -- 검수 선택은 아예 어느 상태도 건드리지 않는다 — 델타만 보면 둘 다 이력에서 사라진다.
    IF NEW.status IS DISTINCT FROM OLD.status OR declared_cause IN ('rollback', 'select') THEN
        INSERT INTO view_status_transition (
            anime_id, boundary_n, lang, block_type, version,
            from_status, to_status, actor, cause, reason)
        VALUES (
            NEW.anime_id, NEW.boundary_n, NEW.lang, NEW.block_type, NEW.version,
            OLD.status, NEW.status, coalesce(declared_actor, 'pipeline'),
            coalesce(declared_cause, 'unattributed'), declared_reason);
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

-- ══════════════════════════════════════════════════════════════════════
-- ③ contract.select_view_version — 검수 대상 판 선택(포인터 이동만)
-- ══════════════════════════════════════════════════════════════════════
-- 거부 갈래를 사유별로 갈라 던진다(0089·0110 관례). 갈래마다 어드민이 할 다음 행동이 다르다:
-- 번호를 고쳐 다시 부를 일(판 부재·이미 활성)과, 이 통로가 아예 아닌 일(게시 중·억제 중)이 섞이면
-- 화면은 「안 됐다」만 말하게 된다.
--
-- 검사 순서는 뷰 단위 자격(뷰 부재 → 이미 활성 → 억제 중 → 게시 중)이 먼저고 대상 판 자격(판 부재)이
-- 뒤다. 게시 중인 뷰에서는 어느 판을 적었든 이 통로를 쓸 수 없으므로, 번호부터 따지면 어드민이
-- 번호를 고쳐 가며 같은 벽에 반복해 부딪친다.
--
-- ⚠️ 계약 관례상 행위자는 필수인데 PG는 기본값 있는 파라미터 뒤에 기본값 없는 파라미터를 두지
--    못한다 → 선례대로 DEFAULT NULL + 본문 비어있음 거부.
-- ⚠️ SECURITY DEFINER: 어드민 서버에는 raw 테이블 권한이 없다(부패 방지 계층).
CREATE OR REPLACE FUNCTION contract.select_view_version(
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
    now_ts         TIMESTAMPTZ := now();
    key_anime      BIGINT;
    key_boundary   INTEGER;
    key_lang       TEXT;
    key_block      TEXT;
    current_ver    INTEGER;
    current_status TEXT;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(판을 고른 사람 감사)';
    END IF;
    IF NOT (view_key ? 'anime_id' AND view_key ? 'boundary_n'
            AND view_key ? 'lang' AND view_key ? 'block_type') THEN
        RAISE EXCEPTION 'select_view_version view_key 4튜플 필수'
                        '(anime_id,boundary_n,lang,block_type): %', view_key;
    END IF;
    IF (view_key->>'lang') NOT IN ('en', 'ko') THEN
        RAISE EXCEPTION 'select_view_version view_key.lang enum 위반: %', view_key->>'lang';
    END IF;
    -- 어휘 밖 블록을 조회로 흘리면 오타 하나가 「그런 뷰가 없다」로 돌아온다 — 선택이 안 먹은 이유를
    -- 어드민이 알 수 없는 형태다(0079 해제 함수·0110 되돌리기와 같은 규칙).
    IF (view_key->>'block_type') NOT IN (
        'episode-summary', 'character-graph', 'season-summary', 'clue-board', 'timeline',
        'music-releases', 'world-memo', 'battle-record', 'deduction-board', 'ability-table') THEN
        RAISE EXCEPTION 'select_view_version view_key.block_type enum 위반: %',
                        view_key->>'block_type';
    END IF;
    IF target_version IS NULL OR target_version < 1 THEN
        RAISE EXCEPTION 'select_view_version 대상 판 번호는 1 이상의 정수다: %', target_version;
    END IF;

    key_anime    := (view_key->>'anime_id')::bigint;
    key_boundary := (view_key->>'boundary_n')::int;
    key_lang     := view_key->>'lang';
    key_block    := view_key->>'block_type';

    -- 포인터를 먼저 잠근다 — 조회와 이동 사이에 재물질화가 새 판을 얹으면 어드민이 화면에서 본 것과
    -- 다른 상태 위에서 선택이 집행된다(0110과 같은 자리).
    SELECT ap.active_version INTO current_ver
      FROM materialized_view_active ap
     WHERE ap.anime_id = key_anime AND ap.boundary_n = key_boundary
       AND ap.lang = key_lang AND ap.block_type = key_block
       FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION '판을 고를 뷰가 없다(산출된 적 없는 뷰): %', view_key;
    END IF;
    IF current_ver = target_version THEN
        RAISE EXCEPTION '이미 활성인 판은 고를 수 없다(판 % — 바뀌는 것이 없다)', target_version;
    END IF;

    -- 억제 중인 뷰는 활성 판을 갈아 끼우지 않는다. 억제는 「지금 나가면 안 된다」는 명시 판정이고,
    -- 그 아래에서 포인터를 옮기면 해제 시점에 무엇이 나갈지가 어드민 모르게 달라진다.
    IF EXISTS (SELECT 1 FROM view_suppression vs
                WHERE vs.anime_id = key_anime AND vs.boundary_n = key_boundary
                  AND vs.lang = key_lang AND vs.block_type = key_block
                  AND vs.released_at IS NULL) THEN
        RAISE EXCEPTION '억제 중인 뷰는 판을 고를 수 없다(먼저 억제를 해제한다): %', view_key;
    END IF;

    SELECT mv.status INTO current_status
      FROM materialized_view mv
     WHERE mv.anime_id = key_anime AND mv.boundary_n = key_boundary
       AND mv.lang = key_lang AND mv.block_type = key_block
       AND mv.version = current_ver
       FOR UPDATE;
    -- 게시 중인 뷰에서 포인터를 떼면 게시 상한과 승격 큐가 그 자리에서 따라 내려간다 — 사용자에게
    -- 열려 있던 회차가 검수 화면의 비교 조작 하나로 닫힌다. 나가 있는 것을 바꾸는 판단은 되돌리기와
    -- 내림·재승인 경로 몫이고, 이 통로는 아직 나가지 않은 판들 사이의 선택이다.
    IF current_status = 'published' THEN
        RAISE EXCEPTION '게시 중인 뷰는 판을 고를 수 없다(판 %이 나가는 중 — 되돌리기·내림 경로로 '
                        '간다): %', current_ver, view_key;
    END IF;

    PERFORM 1
      FROM materialized_view mv
     WHERE mv.anime_id = key_anime AND mv.boundary_n = key_boundary
       AND mv.lang = key_lang AND mv.block_type = key_block
       AND mv.version = target_version
       FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION '그런 판이 없다: % 판 %', view_key, target_version;
    END IF;

    -- 전이 이력(0111)이 읽는 귀속. 트랜잭션 스코프라 다음 호출로 새지 않는다(0112 관례).
    PERFORM set_config('yris.actor', btrim(select_view_version.actor_name), true);
    PERFORM set_config('yris.cause', 'select', true);
    PERFORM set_config('yris.reason', coalesce(select_view_version.reason, ''), true);

    -- 상태를 그대로 다시 쓰는 접촉 갱신이다. 고른 판의 검수 상태는 **바뀌지 않는 것이 계약**이고,
    -- 이 문장이 있는 이유는 포착 트리거가 행 단위로만 돌기 때문이다 — 포인터 표에는 트리거가 없어
    -- 이 UPDATE가 없으면 선택이 이력에서 통째로 사라진다(위 ②의 원인 코드가 델타 0을 사건으로 만든다).
    UPDATE materialized_view mv
       SET status = mv.status
     WHERE mv.anime_id = key_anime AND mv.boundary_n = key_boundary
       AND mv.lang = key_lang AND mv.block_type = key_block
       AND mv.version = target_version;

    UPDATE materialized_view_active ap
       SET active_version = target_version, updated_at = now_ts
     WHERE ap.anime_id = key_anime AND ap.boundary_n = key_boundary
       AND ap.lang = key_lang AND ap.block_type = key_block;
    RETURN true;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(계약 스키마만, raw 미부여)
-- ══════════════════════════════════════════════════════════════════════
-- 판 목록 뷰(0110·0120)는 이미 부여돼 있다 — 선택 화면의 모수가 그 표면이다.
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION
            contract.select_view_version(JSONB, INT, TEXT, TEXT) TO yris_admin_api;
    END IF;
END $$;
