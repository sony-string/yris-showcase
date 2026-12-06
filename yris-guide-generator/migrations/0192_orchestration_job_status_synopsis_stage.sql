-- 0192: v_job_status 단계 어휘 개정 — subtitle_synopsis 편입(자막 원천 회차의 줄거리 단계).
--
-- 존재 이유: 자막 사용 작품의 자막 원천 회차는 추출 입력을 자막 줄거리 노드가 만든다. 노드는 매핑 검증 뒤·
-- 추출 앞에 서고, 단계 집계 뷰가 새 노드를 모르면 그 노드의 step 행이 어느 stage에도 집히지 않아 어드민
-- 화면에서 그 단계가 통째로 안 보인다(0145가 translate에서 막은 것과 같은 자리). 자막 원천 회차가 없는 작품도
-- 단계 판정 행(단위 0)이 남으므로 이 단계는 모든 잡에 「done」으로 보인다.
--
-- 순번은 DAG 위상 순서(`orchestration.dag.stage_sequence()`)와 같다 — subtitle_derive 다음 4번에 서고 뒤
-- 단계가 하나씩 밀린다. current_stage는 순번이 가장 낮은 미완 단계이므로 순번이 위상 순서와 갈리면 진행 중
-- 단계를 잘못 가리킨다.
--
-- 정의는 0145 전문 그대로이고 stages VALUES와 주석 한 줄만 다르다. CREATE OR REPLACE는 기존 컬럼의
-- 이름·순서 변경을 거부한다 — 컬럼 목록 불변.

CREATE OR REPLACE VIEW contract.v_job_status AS
WITH stages(node, ord) AS (
    VALUES ('collect', 1), ('mapping_validate', 2), ('subtitle_derive', 3), ('subtitle_synopsis', 4),
           ('extract', 5), ('reconcile', 6), ('score', 7), ('enrich', 8), ('process', 9),
           ('materialize', 10), ('translate', 11)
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
    -- succeeded 잡은 정의상 전 단계 완료다 — 단계 어휘가 늘어난 뒤에도(translate·subtitle_synopsis 편입) 새 단계의
    -- step 행이 없는 과거 succeeded 잡이 'translate 진행 중'으로 오독되지 않게 여기서 닫는다.
    CASE WHEN pj.status = 'succeeded' THEN 'done' ELSE COALESCE(
        (SELECT sa.node FROM stage_agg sa
         WHERE sa.job_id = pj.job_id AND sa.status <> 'done'
         ORDER BY sa.ord LIMIT 1),
        'done'
    ) END AS current_stage,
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
    pj.requested_by,                     -- 발주자(NULL = 미지정 발주 — 이관 전 명령줄 실행)
    pj.cancel_requested_at,              -- 취소 요청 접수 시각(NULL = 요청 없음)
    pj.cancel_requested_by,              -- 취소 요청자(감사 — 어드민 이름)
    pj.requested_start,                  -- 요청 구간(발주 파라미터). NULL = 자동 산출 발주
    pj.requested_end,
    pj.requested_is_empty,               -- 신규 회차 0(명령 소화 전용 잡) — NULL 구간과 다른 의미
    pj.effective_start,                  -- 실효 구간(잡 종료 시 기록). NULL = 미종료
    pj.effective_end,
    pj.effective_is_empty,               -- 실효도 공집합(증분 시작점 산출 모수에서 제외)
    pj.source_toggles,                   -- 이번 실행의 어댑터 on/off(발주 시점 스냅샷)
    pj.trace_id,                         -- run-level 트레이스(관측 링크)
    pj.created_at AS queued_at           -- 발주(수립) 시각 — 실행 이력 정렬 축
FROM pipeline_job pj;
