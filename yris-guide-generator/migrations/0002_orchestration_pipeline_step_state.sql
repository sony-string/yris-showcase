-- 0002 · orchestration 소유 · pipeline_step_state
-- 노드×단위 실행 상태 + (stage 행이면) 종료 조건 판정값·격리율. 재개의 권위(멱등·내용 주소 식별자).
-- `v_job_status.stage_states`({stage:{status, isolated_count}})를 이 테이블에서 집계 산출
-- 가능해야 한다 — 생산측 의무. 뷰 SQL 자체는(contract) 소유.

CREATE TABLE IF NOT EXISTS pipeline_step_state (
    job_id          UUID NOT NULL REFERENCES pipeline_job (job_id),
    anime_id        BIGINT NOT NULL,                     -- 작품 기준 재개 조회 비정규화
    node            TEXT NOT NULL,                       -- DAG 노드 id(= stage_states 키)
    -- content-addressed 단위 키(node:kind:...). 단계 판정 행은 예약 키 '__stage__'.
    unit_key        TEXT NOT NULL,
    status          TEXT NOT NULL
                    CHECK (status IN ('pending', 'running', 'done', 'failed')),
    output_hash     TEXT,                                -- 단위 산출물 content-addressed 식별
    isolated        BOOLEAN NOT NULL DEFAULT false,      -- 이 단위가 격리됨(격리-진행형)
    verdict         JSONB,                               -- stage 행: 성격·판정값·격리율 스냅샷
    isolated_count  INTEGER NOT NULL DEFAULT 0,          -- stage 행: 격리 건수(stage_states)
    updated_at      TIMESTAMPTZ NOT NULL,                -- heartbeat 겸용(생존성)

    PRIMARY KEY (job_id, node, unit_key)
);

-- 2단 검증 ①(작품 기준 최신 완료 단위 조회 — 과거 잡 행 포함).
CREATE INDEX IF NOT EXISTS pipeline_step_state_resume
    ON pipeline_step_state (anime_id, node, unit_key, status);

-- stale 기준시각 = max(마지막 step 갱신, started_at) 계산·잡별 집계.
CREATE INDEX IF NOT EXISTS pipeline_step_state_job_updated
    ON pipeline_step_state (job_id, updated_at DESC);
