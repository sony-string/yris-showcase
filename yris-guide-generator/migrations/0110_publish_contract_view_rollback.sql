-- 0110 · publish 소유 · 되돌리기 계약 — 판 목록 뷰 · 되돌리기 함수 · 되돌림 장부
--                        + 기존 계약 표면 전량을 활성 판 기준으로 재정합
--
-- 0109가 뷰를 판(버전)의 나열로 바꿨다. 이 파일이 그 위에 어드민 표면을 얹고, **기존 표면이 계속
-- 활성 판만 보게** 만든다. 후자가 이 파일의 절반 이상이고 더 위험한 절반이다: 포인터를 통과하지 않는
-- 표면 하나가 남으면 그 표면은 판 전량을 보게 되고, 승격 큐가 그 자리면 지나간 판이 조용히 다시
-- 게시본이 된다(어드민은 되돌린 줄 아는데 워커 한 바퀴에 옛 판이 올라간다).
--
-- ⚠️ 기존 계약 뷰의 **의미와 컬럼은 불변**이다. 4튜플은 여전히 뷰 하나를 가리키고, 행 하나가 그 뷰의
--    지금 유효한 판이다 — 소비자(어드민 서버·승격 워커)는 판 축을 몰라도 종전 그대로 돈다. 새 열은
--    말미에만 붙는다(`CREATE OR REPLACE VIEW`의 요건이자 소비자 좌표 보존).
--
-- ⚠️ 되돌린 직후 상태는 **즉시 게시**다(재승인 없음). 대신 대상이 좁다: 과거에 게시를 거친 판만
--    되돌릴 수 있다(`version_published_at IS NOT NULL`). 되돌리기는 "예전에 나가던 것으로 돌아간다"는
--    행위라, 한 번도 나간 적 없는 판을 그 통로로 내보내면 승인 절차를 우회하는 게시 경로가 열린다.
--
-- 0016·0023·0079·0080·0088·0096·0100·0102·0105는 불변 장부라 고치지 않고 여기서 전문 교체한다.

-- ══════════════════════════════════════════════════════════════════════
-- ① view_rollback — 되돌림 장부(누가 언제 어느 판으로 왜)
-- ══════════════════════════════════════════════════════════════════════
-- 억제 장부(0079)와 같은 계보다: 게시본을 바꾸는 어드민 판정은 대상 행의 상태만으로는 감사가 되지
-- 않는다(상태는 마지막 결과만 말한다). 되돌리기는 반복될 수 있고 매번 대상 판이 다르므로 **행이
-- 사건**이다 — 열로 두면 두 번째 되돌리기가 첫 번째 기록을 덮는다.
--
-- 명령 장부(`review_command`)에 싣지 않는 이유는 그 표의 행이 「파이프라인이 소화할 일」이기
-- 때문이다. 되돌리기는 이 함수가 그 자리에서 끝내므로 소화할 것이 남지 않는다 — 즉시 집행형 쓰기
-- 계약(메타 교정·수기 사전 등재·작품 철회)이 명령을 남기지 않고 대상 축의 감사 열·장부에 적는 것과
-- 같은 규율이다. 그 대신 판 목록 뷰(③)가 이 장부를 읽어 「이 판이 왜 지금 활성인가」를 낸다.
CREATE TABLE IF NOT EXISTS view_rollback (
    rollback_id    UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    anime_id       BIGINT  NOT NULL,
    boundary_n     INTEGER NOT NULL,
    lang           TEXT    NOT NULL,
    block_type     TEXT    NOT NULL,
    from_version   INTEGER NOT NULL,          -- 되돌리기 직전에 활성이던 판
    to_version     INTEGER NOT NULL,          -- 되돌아간 판(이 순간부터 게시본)
    rolled_back_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    actor_name     TEXT    NOT NULL,          -- 되돌린 사람(어드민 이름)
    reason         TEXT,                      -- 자유 서식 사유(소화 불가 — 원문 비저장 준수)
    -- 빈 이름은 「적었다」와 「안 적었다」를 구분하지 못하게 만든다(0096과 같은 이중 방어).
    CONSTRAINT view_rollback_actor_ck CHECK (btrim(actor_name) <> ''),
    -- 제자리 되돌리기는 사건이 아니다(계약 함수가 이미 거부한다 — 여기선 스키마측 이중 방어).
    CONSTRAINT view_rollback_versions_ck CHECK (from_version <> to_version)
);

-- 판 목록 뷰가 「이 판으로 되돌린 마지막 기록」을 뽑는 접근 경로.
CREATE INDEX IF NOT EXISTS view_rollback_target
    ON view_rollback (anime_id, boundary_n, lang, block_type, to_version, rolled_back_at DESC);

-- ══════════════════════════════════════════════════════════════════════
-- ② contract.rollback_view — 되돌리기(대상 판 명시 지정)
-- ══════════════════════════════════════════════════════════════════════
-- 거부 갈래를 사유별로 갈라 던진다(0089 관례): 뷰 부재 / 판 부재 / 이미 활성 / 게시 이력 없음.
-- 하나로 뭉치면 어드민은 「번호를 잘못 적었나, 그 판은 나간 적이 없나」를 화면에서 구분할 수 없고,
-- 각 경우에 필요한 다음 행동이 다르다.
--
-- **대상 판을 명시로 받는다**(「직전 판으로」가 아니라). 되돌리기 대상이 자동으로 정해지면 판이 셋
-- 이상 쌓인 뷰에서 어드민이 무엇으로 가는지 모른 채 누르게 되고, 연속 호출이 판 사이를 오간다.
--
-- ⚠️ 되돌린 뒤에도 **새 판은 지우지 않는다**. 되돌리기는 포인터 이동이지 파기가 아니라, 판단이
--    바뀌면 다시 앞으로 갈 수 있어야 한다(그때도 이 함수 하나로 간다).
-- ⚠️ 되돌아간 판의 `published_at`은 건드리지 않는다 — 그 값은 그 판이 처음 나갔던 때이고, 되돌린
--    시각은 장부가 나른다. 두 값을 한 열에 겹쳐 쓰면 「언제부터 나가던 게시본인가」가 사라진다.
-- ⚠️ 계약 관례상 행위자는 필수인데 PG는 기본값 있는 파라미터 뒤에 기본값 없는 파라미터를 두지
--    못한다 → 선례대로 DEFAULT NULL + 본문 비어있음 거부.
-- ⚠️ SECURITY DEFINER: 어드민 서버에는 raw 테이블 권한이 없다(부패 방지 계층).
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
-- ③ contract.v_view_versions — 그 뷰의 판 목록(되돌리기 대상 선택 화면)
-- ══════════════════════════════════════════════════════════════════════
-- 되돌리기가 대상 판을 명시로 받으므로, 그 번호를 고를 표면이 없으면 계약이 성립하지 않는다.
-- 한 행이 판 하나이고 「몇 번째인가·지금 나가는 것인가·무엇에서 나왔나·언제 승인·게시됐나·누가
-- 여기로 되돌렸나」를 완결한다.
--
-- `is_active`는 산출값이다(포인터와의 대조) — 화면이 포인터 표를 따로 읽지 않게. `input_hash`가
-- 판을 가르는 축이라 함께 싣는다: 같은 해시의 판 둘은 「같은 입력에서 다시 만든 것」(재생성 명령)이고
-- 다른 해시는 「입력이 바뀌어 다시 만든 것」이다 — 어드민이 되돌릴 판을 고르는 판단이 여기서 갈린다.
-- `generated_trace_id`는 그 판을 낸 런의 관측 좌표다(어느 실행의 산출인지).
--
-- 되돌림 기록은 **이 판으로 되돌린 마지막 한 건**만 싣는다 — 이 표면의 질문이 「지금 이 판은 왜 여기
-- 있나」라서다. 전체 이력은 장부를 직접 읽는 감사 경로 몫이다(억제 목록 뷰와 같은 규율).
CREATE OR REPLACE VIEW contract.v_view_versions AS
SELECT
    mv.anime_id,
    mv.boundary_n,
    mv.lang,
    mv.block_type,
    mv.version,
    (ap.active_version = mv.version) AS is_active,   -- 지금 나가는 판
    mv.status,
    mv.input_hash,
    mv.generated_trace_id,                           -- 이 판을 낸 런(NULL = 배선 전 산출)
    mv.created_at,                                   -- 적재 시각(NULL = 판 축 이전 산출)
    mv.approved_at,
    mv.published_at,                                 -- 뷰 축 게시 이력(판 사이 승계)
    mv.version_published_at,                         -- 이 판이 나간 시각(NULL = 나간 적 없음 = 되돌리기 대상 아님)
    rb.rolled_back_at,
    rb.actor_name AS rolled_back_by,
    rb.reason     AS rollback_reason
FROM materialized_view mv
JOIN materialized_view_active ap
    ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
   AND ap.lang = mv.lang AND ap.block_type = mv.block_type
LEFT JOIN LATERAL (
    SELECT r.rolled_back_at, r.actor_name, r.reason
      FROM view_rollback r
     WHERE r.anime_id = mv.anime_id AND r.boundary_n = mv.boundary_n
       AND r.lang = mv.lang AND r.block_type = mv.block_type
       AND r.to_version = mv.version
     ORDER BY r.rolled_back_at DESC
     LIMIT 1
) rb ON true;

-- ══════════════════════════════════════════════════════════════════════
-- ④ contract.v_review_queue 전문 교체 — 활성 판 술어 + 말미 3열
-- ══════════════════════════════════════════════════════════════════════
-- 0102 정의를 컬럼 순서 그대로 옮기고 두 가지를 더한다.
--   · 포인터 조인 — 이 뷰의 행 하나가 계속 「그 뷰의 지금 유효한 판」이다. 없으면 판이 쌓인 뷰가
--     검수 큐에 판 수만큼 뜨고, 검수자는 같은 뷰를 여러 번 보게 된다.
--   · 말미 3열 — `generated_trace_id`(그 산출의 런 좌표. 백킹은 0039가 이미 세웠고 물질화 쓰기가
--     런 채널에서 찍는다), `payload_len`(게시본 본문 길이 — 서버 산출), `version`(활성 판 번호 —
--     되돌리기 화면으로 넘어가는 입구).
--
-- `payload_len`은 저장 열이 아니라 조회 시 산출이다: 길이는 payload에서 항상 다시 나오는 값이라
-- 열로 두면 payload와 갈릴 수 있는 두 번째 사실이 된다. 값은 직렬화 텍스트의 **문자 수**다(바이트가
-- 아니라 — 한국어 본문의 분량 감각이 화면의 용도다. 400KB 격리 판정은 여전히 바이트 축이고 그쪽은
-- 격리 마커가 답한다).
CREATE OR REPLACE VIEW contract.v_review_queue AS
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
    qr.decision    AS quality_decision,    -- 하네스 뷰층 판정(pass|fail, NULL = 미채점)
    qr.stop_reason AS quality_stop_reason,
    qr.findings    AS quality_findings,    -- criterion별 지적(fail의 사유 — 참고 축)
    hr.reason_code AS harness_reason_code,          -- 하네스 신호 사유(repaired·k_reached…)
    hr.detail      AS harness_reason_detail,        -- 시도 라운드·채택 여부·지적 목록
    fb.reason_code AS forward_bleed_reason_code,    -- 전방 누출 신호 사유
    fb.detail      AS forward_bleed_reason_detail,  -- delta별 (회차·줄 앵커·인용 검증)
    iso.reason_code AS isolation_reason_code,       -- 격리 사유(schema_reject·oversize…)
    iso.detail      AS isolation_reason_detail,
    mv.generated_trace_id,                          -- 이 행을 낸 런의 관측 좌표(NULL = 배선 전 산출)
    length(mv.payload::text)::int AS payload_len,   -- 게시본 본문 길이(문자 수 — 서버 산출)
    mv.version                                      -- 지금 유효한 판 번호(되돌리기 화면 입구)
FROM materialized_view mv
JOIN materialized_view_active ap
    ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
   AND ap.lang = mv.lang AND ap.block_type = mv.block_type
   AND ap.active_version = mv.version                  -- 활성 판만(지나간 판은 검수 대상이 아니다)
LEFT JOIN LATERAL (
    SELECT q.decision, q.stop_reason, q.findings
      FROM quality_review q
     WHERE q.layer = 'view'
       AND q.anime_id = mv.anime_id
       AND mv.prose_input_hash <> ''
       AND q.target_content_id = mv.prose_input_hash
     ORDER BY q.created_at DESC
     LIMIT 1
) qr ON true
LEFT JOIN view_review_reason hr
    ON hr.anime_id = mv.anime_id AND hr.boundary_n = mv.boundary_n
   AND hr.lang = mv.lang AND hr.block_type = mv.block_type
   AND hr.reason_kind = 'harness'
LEFT JOIN view_review_reason fb
    ON fb.anime_id = mv.anime_id AND fb.boundary_n = mv.boundary_n
   AND fb.lang = mv.lang AND fb.block_type = mv.block_type
   AND fb.reason_kind = 'forward_bleed'
LEFT JOIN view_review_reason iso
    ON iso.anime_id = mv.anime_id AND iso.boundary_n = mv.boundary_n
   AND iso.lang = mv.lang AND iso.block_type = mv.block_type
   AND iso.reason_kind = 'isolation';

-- ══════════════════════════════════════════════════════════════════════
-- ⑤ contract.v_promotion_queue 전문 교체 — 활성 판만 승격 대상
-- ══════════════════════════════════════════════════════════════════════
-- 0088 정의에 포인터 술어 한 줄이 는다. 여기가 이 파일에서 가장 위험한 자리다: 이 술어가 빠지면
-- 되돌리기로 물린 판이 여전히 `approved`·`published`인 채 큐에 남아, 승격 워커 한 바퀴가 그 판을
-- 게시본으로 다시 올린다(어드민의 되돌리기가 다음 잡까지만 유효한 형태).
-- 컬럼 구성은 0023·0080·0088 그대로다(소비자 DTO 불변).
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
JOIN materialized_view_active ap
    ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
   AND ap.lang = mv.lang AND ap.block_type = mv.block_type
   AND ap.active_version = mv.version        -- 활성 판만(지나간 판의 승인 상태는 승격 근거가 아니다)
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
  )
  AND NOT EXISTS (                           -- 철회된 작품은 뷰 상태와 무관하게 승격 대상이 아니다
      SELECT 1 FROM onboarding_config oc
       WHERE oc.anime_id = mv.anime_id
         AND oc.withdrawn_at IS NOT NULL
  );

-- ══════════════════════════════════════════════════════════════════════
-- ⑥ contract.v_canon_review_queue 전문 교체 — 활성 판 조인
-- ══════════════════════════════════════════════════════════════════════
-- 0105 정의 그대로에 포인터 술어만 는다. 이 뷰는 사유 표에서 출발해 뷰 행을 상태 때문에 조인하는데,
-- 그 조인이 4튜플뿐이면 판이 쌓인 뷰마다 관측 한 건이 판 수만큼 복제된다(같은 관측이 여러 줄).
CREATE OR REPLACE VIEW contract.v_canon_review_queue AS
SELECT
    r.anime_id,
    r.boundary_n,
    r.lang,
    r.block_type,
    mv.status,
    r.reason_code                                        AS canon_reason_code,
    COALESCE(r.detail -> 'misses', '[]'::jsonb)          AS canon_misses,
    COALESCE(r.detail -> 'ambiguous', '[]'::jsonb)       AS canon_ambiguous,
    COALESCE(r.detail -> 'style_endings', '[]'::jsonb)   AS canon_style_endings,
    COALESCE(r.detail -> 'conflicts', '[]'::jsonb)       AS canon_conflicts,
    COALESCE(r.detail -> 'lines', '[]'::jsonb)           AS canon_lines,
    r.updated_at                                         AS observed_at
FROM view_review_reason r
JOIN materialized_view mv
    ON mv.anime_id = r.anime_id AND mv.boundary_n = r.boundary_n
   AND mv.lang = r.lang AND mv.block_type = r.block_type
JOIN materialized_view_active ap
    ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
   AND ap.lang = mv.lang AND ap.block_type = mv.block_type
   AND ap.active_version = mv.version
WHERE r.reason_kind = 'canon'
ORDER BY r.anime_id, r.boundary_n, r.block_type, r.lang;

-- ══════════════════════════════════════════════════════════════════════
-- ⑦ contract.promote_views 전문 교체 — 활성 판만 전이 + 판 축 게시 스탬프
-- ══════════════════════════════════════════════════════════════════════
-- 0096 정의를 같은 시그니처로 교체한다(CREATE OR REPLACE — GRANT 유지). 본문은 두 곳만 다르다:
--   · 세 분기 전부 포인터를 조인해 **활성 판만** 잡는다. 없으면 승인·게시·내림이 지나간 판에도
--     걸려, 되돌리기가 물린 판이 다시 승격 자격을 얻는다.
--   · 게시 마킹이 판 축 스탬프(`version_published_at`)를 함께 찍는다 — 되돌리기 자격의 판정값이다.
--     이미 찍힌 판은 최초 스탬프를 유지한다(재게시가 「언제 처음 나갔나」를 덮지 않는다 — 억제 장부의
--     재억제 규칙과 같은 축).
-- 나머지(전체 원자 재검·검역 해제 가드·억제 대조·내림의 장부 기록)는 0096 원문 그대로다.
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
-- ⑧ contract.confirm_quarantine_hold 전문 교체 — 활성 판만 확인 대상
-- ══════════════════════════════════════════════════════════════════════
-- 0096 정의에 포인터 술어만 는다. 확인 스탬프가 지나간 판에 붙으면 검역 정탐 라벨이 지금 검수 중인
-- 판이 아니라 물려 둔 판에 쌓인다(수확 채널이 조용히 어긋난다).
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
         AS r(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT),
         materialized_view_active ap
    WHERE mv.anime_id = r.anime_id AND mv.boundary_n = r.boundary_n
      AND mv.lang = r.lang AND mv.block_type = r.block_type
      AND ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
      AND ap.lang = mv.lang AND ap.block_type = mv.block_type
      AND ap.active_version = mv.version
      AND mv.signal_forward_bleed                -- 검역 뷰만(대상 아님 = 0행 거부)
    RETURNING mv.anime_id, mv.boundary_n, mv.lang, mv.block_type;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(계약 스키마만, raw 미부여)
-- ══════════════════════════════════════════════════════════════════════
-- 전문 교체된 함수·뷰는 이름·시그니처가 그대로라 기존 부여가 유지된다(재부여 불요).
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_view_versions TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.rollback_view(JSONB, INT, TEXT, TEXT) TO yris_admin_api;
    END IF;
END $$;
