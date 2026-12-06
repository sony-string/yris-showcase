-- 0145: v_job_status 단계 어휘 개정 — translate 편입(EN-first 노드 분리).
--
-- 존재 이유: 물질화가 원어 확정(materialize)과 번역(translate) 두 노드로 갈렸다 — 번역 뷰의
-- 유일한 입력이 원어 판의 원천 스냅샷이라 노드 경계가 곧 실행 순서 계약이다. 단계 집계 뷰가 새
-- 노드를 모르면 translate의 step 행이 어느 stage에도 집히지 않아 어드민 화면에서 그 단계가
-- 통째로 안 보인다(compact가 정확히 그 상태였다 — 코드 어휘에만 있고 이 뷰에는 없던 단계).
-- compact 노드는 소멸했다(카드 생산이 원어 조립 안 조건부 단계로 복귀 — 생산 주체가 하나가
-- 되면서 언어 경합 근거가 사라짐). 이 뷰의 VALUES에 compact는 원래 없었으므로 제거는 무변경이고
-- translate만 10번째 단계로 선다.
--
-- 정의는 0123 전문 그대로이고 stages VALUES만 다르다. CREATE OR REPLACE는 기존 컬럼의
-- 이름·순서 변경을 거부한다 — 컬럼 목록 불변.

CREATE OR REPLACE VIEW contract.v_job_status AS
WITH stages(node, ord) AS (
    VALUES ('collect', 1), ('mapping_validate', 2), ('subtitle_derive', 3), ('extract', 4),
           ('reconcile', 5), ('score', 6), ('enrich', 7), ('process', 8), ('materialize', 9),
           ('translate', 10)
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
    -- succeeded 잡은 정의상 전 단계 완료다 — 단계 어휘가 늘어난 뒤에도(translate 편입) 새 단계의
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
