-- 0123: v_job_status 무판정 스칼라 노출 — 요청·실효 구간 + 발주 시각·트레이스·소스 토글.
--
-- 존재 이유: 어드민 화면의 구간 재료가 계약에 없었다. 잡 테이블은 요청 구간(신규 회차 0 표식
-- 포함)과 실효 구간(잡 종료 시 기록 — 증분 시작점 산출 근거)을 저장하는데 v_job_status가 이를
-- 내보내지 않아, ① 증분 발주 폼의 시작 회차 프리필(실효 최댓값+1) ② 실행 이력의 "요청 대 실제
-- 구간" ③ 작품 개요·대시보드의 요청 구간 합성(min~max) ④ 발주 시각 정렬 ⑤ 트레이스 링크
-- ⑥ 이번 실행의 어댑터 on/off 표시가 전부 화면에서 성립하지 않았다. 실검수 스냅샷 덤프가
-- pipeline_job raw JOIN으로 우회해 채우던 값들이 정확히 이 목록이다 — 이 확장으로 우회가 없어진다.
--
-- 전부 무판정 스칼라다: 판정값(단계 상태·현재 단계)은 종전 정의 그대로이고, 저장된 값을 그대로
-- 노출만 한다. CREATE OR REPLACE는 기존 컬럼의 이름·순서 변경을 거부한다 — 새 컬럼은 끝에만 붙는다.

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
    pj.requested_by,                     -- 발주자(NULL = 미지정 발주 — 이관 전 명령줄 실행)
    pj.cancel_requested_at,              -- 취소 요청 접수 시각(NULL = 요청 없음)
    pj.cancel_requested_by,              -- 취소 요청자(감사 — 어드민 이름)
    -- ── 0123 추가분(끝에만 — CREATE OR REPLACE 컬럼 순서 계약) ──────────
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
