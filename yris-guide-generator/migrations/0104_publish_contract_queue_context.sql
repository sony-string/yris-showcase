-- 0104 · publish 소유(계약 뷰 2종 개정) · 표기 검수의 첫 등장 회차 + 잡 상태의 단계별 단위 수
--
-- 두 개정이 답하는 것은 같은 부류의 공백이다: **화면이 판단에 필요한 수를 계약 표면에서 못 얻는다**.
-- 표기 검수는 「이 표면이 언제부터 나오는가」를 모른 채 KO 표기를 고르고 있고, 잡 상태 화면은 단계가
-- 몇 단위를 돌렸는지 계약에 없는 키를 짐작으로 읽고 있다. 둘 다 백킹에는 이미 답이 있고 표면만 없다.
--
-- 두 뷰 모두 **추가형**이다 — 기존 컬럼의 이름·타입·순서가 그대로라 `CREATE OR REPLACE VIEW`가
-- 적용되고 기존 GRANT가 보존된다. 행 모수(필터·조인 기수)도 불변이다.
-- ⚠️ `contract.v_review_queue`는 이 파일이 건드리지 않는다(0102가 마지막 정본).

-- ══════════════════════════════════════════════════════════════════════
-- contract.v_glossary_queue 개정 — 첫 등장 통산 회차 노출(0023 전문 교체)
-- ══════════════════════════════════════════════════════════════════════
-- 검수자는 지금 표면·빈도만 보고 KO 표기를 고른다. 빈도는 「얼마나 자주 나오나」만 답하고 「언제부터
-- 나오나」는 답하지 않는데, 표기 판단은 그 맥락에 걸린다 — 1화부터 서는 이름과 40화에 처음 뜨는
-- 이름은 같은 빈도라도 검수 우선순위와 참고할 회차가 다르다.
--
-- 산출원: delta 사실의 fold 키가 곧 엔티티 id다(모든 fold 키는 레지스트리 경유 민팅). 그래서 그 키를
-- 담은 delta가 스탬프한 통산 회차의 최솟값이 첫 등장이다. **활성 체인만 본다** — delta는 append-only라
-- 재추출 시 옛 버전이 그대로 남는데, 그 버전이 들고 있던 등장은 활성 포인터가 넘어간 순간 철회된
-- 사실이다. 활성만 세는 것은 노출 빈도(exposure_count)의 산출 모수와도 같은 기준이다.
--
-- ⚠️ NULL을 허용한다. 용어 행(`{작품ID}:term:{정규화 표면}`)은 fold 키 공간에 없고, 표면 등장으로만
--    잡히는 엔트리도 delta 참조가 없다 — 미상은 미상으로 두고 0이나 1로 지어내지 않는다(1로 채우면
--    "1화부터 나온다"는 없는 사실이 화면에 선다).
-- ⚠️ 조회 비용: `delta_fact_fold_key_idx`(0010)가 키 조회를, 나머지는 PK가 받는다 — 신규 인덱스 불요.
-- ⚠️ 뷰는 소유자 권한으로 읽으므로 delta 3표에 admin 계정 GRANT를 새로 주지 않는다(raw 미GRANT 유지).
CREATE OR REPLACE VIEW contract.v_glossary_queue AS
SELECT
    ge.entity_id,
    ge.anime_id,
    ge.surface_en,
    ge.display_ko,
    ge.is_person,
    ge.provenance,
    ge.match_stage,
    ge.exposure_count,
    -- 첫 등장 통산 회차(NULL = delta 참조 없음 — 용어 행·표면 등장 전용 엔트리).
    (SELECT min(dv.episode_ordinal)
       FROM delta_fact df
       JOIN delta_version dv
         ON dv.delta_version_id = df.delta_version_id
       JOIN delta_active_pointer ap
         ON ap.anime_id = dv.anime_id
        AND ap.episode_ordinal = dv.episode_ordinal
        AND ap.block = dv.block
        AND ap.active_version = dv.version      -- 활성 체인만(철회된 옛 버전의 등장 배제)
      WHERE dv.anime_id = ge.anime_id
        AND df.fold_key = ge.entity_id) AS first_appearance_ordinal
FROM glossary_entry ge
WHERE ge.provenance = 'llm-generated'        -- 검수 큐 트리거(exact-match는 자동)
ORDER BY ge.exposure_count DESC;

-- ══════════════════════════════════════════════════════════════════════
-- contract.v_job_status 개정 — stage_states에 단계별 단위 수(0097 전문 교체)
-- ══════════════════════════════════════════════════════════════════════
-- 지금 stage_states 원소는 {status, isolated_count}뿐이라 "이 단계가 몇 단위를 돌렸고 그중 몇이
-- 성공했나"가 계약에 없다. 격리 건수만으로는 분모가 없어 화면이 진행을 서술할 수 없다 — 격리 3건이
-- 4단위 중 3건인지 400단위 중 3건인지 같은 값으로 보인다.
--
-- 산출 규칙(단위 행 = `unit_key <> '__stage__'`):
--   · unit_count      = 그 단계가 남긴 단위 실행 기록 수
--   · succeeded_count = 그중 status='done'인 수
-- 단계 판정 행(`__stage__`)이 status·isolated_count를 덮어써도 이 둘은 **항상 단위 행에서** 센다 —
-- 판정 행은 단위 축이 아니라 단계 축의 스냅샷이라 단위 수를 들고 있지 않다.
--
-- ⚠️ 러너는 단위 행을 **디스패치 후에** 남긴다(산출물 먼저·기록 나중). 그래서 진행 중 단계의
--    unit_count는 계획 총량이 아니라 그 시점까지 기록된 단위 수이고, 단계가 끝나면 그 단계가 실제로
--    돌린 단위 총수가 된다. 계획 총량을 싣자면 러너가 디스패치 전 pending 행을 미리 써야 하는데,
--    그러면 진행 중 단계가 pending 행 때문에 status='pending'으로 뒤집혀 기존 계약 컬럼의 의미가
--    바뀐다 — 추가형의 경계를 넘으므로 그 길을 택하지 않는다.
-- ⚠️ 컬럼 집합은 불변이다(stage_states는 여전히 JSONB 1열). 늘어난 것은 그 값 안의 키뿐이라 기존
--    소비자의 좌표가 그대로다. 집계 CTE·센티넬 처리는 0097 원문 그대로다.
CREATE OR REPLACE VIEW contract.v_job_status AS
WITH stages(node, ord) AS (
    VALUES ('collect', 1), ('mapping_validate', 2), ('subtitle_derive', 3), ('extract', 4),
           ('reconcile', 5), ('score', 6), ('enrich', 7), ('process', 8), ('materialize', 9)
),
-- 단계별 status·isolated_count·단위 수 집계(InMemoryJobStore.stage_states 로직 동형):
--   __stage__ 판정 행 우선 → 없으면 단위 행 집계(running>failed>완료-판정전=running>pending).
stage_agg AS (
    SELECT
        j.job_id,
        s.node,
        s.ord,
        COALESCE(
            sv.status,
            CASE
                WHEN bool_or(u.status = 'running') THEN 'running'
                WHEN bool_or(u.status = 'failed') THEN 'failed'
                WHEN count(u.job_id) > 0 AND bool_and(u.status = 'done') THEN 'running'
                WHEN count(u.job_id) > 0 THEN 'pending'
                ELSE 'pending'
            END
        ) AS status,
        COALESCE(sv.isolated_count, count(*) FILTER (WHERE u.isolated))::int AS isolated_count,
        count(u.job_id)::int AS unit_count,                                  -- 단위 실행 기록 수
        count(*) FILTER (WHERE u.status = 'done')::int AS succeeded_count    -- 그중 성공분
    FROM pipeline_job j
    CROSS JOIN stages s
    LEFT JOIN pipeline_step_state sv
        ON sv.job_id = j.job_id AND sv.node = s.node AND sv.unit_key = '__stage__'
    LEFT JOIN pipeline_step_state u
        ON u.job_id = j.job_id AND u.node = s.node AND u.unit_key <> '__stage__'
    GROUP BY j.job_id, s.node, s.ord, sv.status, sv.isolated_count
)
SELECT
    pj.job_id,
    pj.anime_id,
    COALESCE(pj.job_type, 'invalid') AS job_type,
    COALESCE(
        (SELECT sa.node FROM stage_agg sa
         WHERE sa.job_id = pj.job_id AND sa.status <> 'done'
         ORDER BY sa.ord LIMIT 1),
        'done'
    ) AS current_stage,
    (SELECT jsonb_object_agg(
                sa.node,
                jsonb_build_object(
                    'status', sa.status,
                    'isolated_count', sa.isolated_count,
                    'unit_count', sa.unit_count,
                    'succeeded_count', sa.succeeded_count))
     FROM stage_agg sa WHERE sa.job_id = pj.job_id) AS stage_states,
    pj.status,
    pj.failure_reason,
    pj.started_at,
    pj.finished_at,
    pj.requested_by                      -- 발주자(NULL = 미지정 발주 — 이관 전 명령줄 실행)
FROM pipeline_job pj;
