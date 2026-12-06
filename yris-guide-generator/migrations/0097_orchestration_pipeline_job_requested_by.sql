-- 0097 · orchestration 소유(요청자 열) + publish 소유(계약 뷰 노출) · 잡 실행 요청자
--
-- 존재 이유: 어드민 쓰기 계약은 전부 행위자를 남기는데 **잡 실행만 그 열 자체가 없다**. 지금 발주
-- 주체는 명령줄이라 신원 통로가 아예 없고, 그래서 「이 재생성은 누가 돌렸나」는 어디에도 기록되지
-- 않는다 — 운영 책임 추적이 잡 축에서만 끊긴다.
--
-- 값의 원천은 지금 발주 경로(명령줄 인자·환경 변수)이고, 어드민 서버로 이관되면 그 서버가 실제
-- 어드민 이름을 실어 준다. **열과 표면은 지금 세우고 이관은 값의 출처만 바꾼다** — 이관을 기다리면
-- 그때까지의 실행 이력이 통째로 익명으로 남는다.
--
-- ⚠️ NULL을 허용한다. 요청자를 못 받은 실행(옛 행·요청자 미지정 발주)과 「요청자가 없음」을 구분할
--    필요가 없어서가 아니라, 필수로 세우면 이 열이 생기기 전 행이 제약 위반으로 남기 때문이다.
--    발주 경로의 필수 여부는 파라미터 계약이 정한다(파이썬 층 — 빈 문자열은 미지정으로 접는다).
-- ⚠️ 타입은 처음부터 TEXT(어드민 이름)다 — 0096이 전 행위자 축을 이름으로 옮겼으므로 이 열만 숫자로
--    세우면 같은 라운드 안에서 축이 두 벌이 된다.

ALTER TABLE pipeline_job
    ADD COLUMN IF NOT EXISTS requested_by TEXT;   -- 잡 발주자(감사 — NULL = 미지정 발주)

-- 빈 문자열은 「적었다」와 「안 적었다」를 구분하지 못하게 만든다(행위자 열 공통 규율 — 0096).
ALTER TABLE pipeline_job DROP CONSTRAINT IF EXISTS pipeline_job_requested_by_ck;
ALTER TABLE pipeline_job ADD CONSTRAINT pipeline_job_requested_by_ck
    CHECK (requested_by IS NULL OR btrim(requested_by) <> '');

-- ══════════════════════════════════════════════════════════════════════
-- contract.v_job_status 개정 — 요청자 노출(0023 전문 교체)
-- ══════════════════════════════════════════════════════════════════════
-- 저장만 하고 표면에 안 실으면 어드민 화면은 여전히 요청자를 렌더할 수 없다(저장과 노출은 다른
-- 일이다). 컬럼은 **끝에 붙인다** — `CREATE OR REPLACE VIEW`가 기존 컬럼의 이름·타입·순서를 그대로
-- 요구한다. 집계 CTE·센티넬 처리는 0023 원문 그대로다.
CREATE OR REPLACE VIEW contract.v_job_status AS
WITH stages(node, ord) AS (
    VALUES ('collect', 1), ('mapping_validate', 2), ('subtitle_derive', 3), ('extract', 4),
           ('reconcile', 5), ('score', 6), ('enrich', 7), ('process', 8), ('materialize', 9)
),
-- 단계별 status·isolated_count 집계(InMemoryJobStore.stage_states 로직 동형):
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
        COALESCE(sv.isolated_count, count(*) FILTER (WHERE u.isolated))::int AS isolated_count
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
                jsonb_build_object('status', sa.status, 'isolated_count', sa.isolated_count))
     FROM stage_agg sa WHERE sa.job_id = pj.job_id) AS stage_states,
    pj.status,
    pj.failure_reason,
    pj.started_at,
    pj.finished_at,
    pj.requested_by                      -- 발주자(NULL = 미지정 발주 — 이관 전 명령줄 실행)
FROM pipeline_job pj;
