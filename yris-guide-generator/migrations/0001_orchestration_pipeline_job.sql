-- 0001 · orchestration 소유 · pipeline_job
-- 잡 라이프사이클 행. 상태 전이 정본, 컬럼 상세 = 이 슬라이스 재량(주석).
-- enum류는 TEXT+CHECK + 코드 레이어 검증 병행(공통 타입 규약).

CREATE TABLE IF NOT EXISTS pipeline_job (
    job_id              UUID PRIMARY KEY,
    anime_id            BIGINT NOT NULL,                 -- yris_core.anime PK 논리 참조(4항)
    -- NULL 허용: job_type 누락/무효 + 유효 anime_id 제출의 failed 행 기록용(케이스 18 —
    -- "job_type 누락(유효 anime_id) = failed 행"). NULL은 검증 실패로 종단된 잡에서만 나타나며
    -- 실행 진입 잡은 항상 유효값이다. ⚠️ v_job_status.job_type(NOT NULL)은 이 degenerate
    -- 행을 COALESCE/필터로 처리해야 한다(크로스 슬라이스 조율 — 보고 사항).
    job_type            TEXT
                        CHECK (job_type IS NULL OR job_type IN ('onboarding', 'incremental')),
    status              TEXT NOT NULL
                        CHECK (status IN ('queued', 'running', 'succeeded', 'failed', 'canceled')),

    -- 요청 구간(파라미터). is_empty = 신규 회차 0(명령 소화 전용) 표식.
    requested_start     INTEGER,
    requested_end       INTEGER,
    requested_is_empty  BOOLEAN NOT NULL DEFAULT false,

    -- 실효 구간(잡 종료 시 기록 — 증분 시작점 산출 근거). NULL = 미종료.
    effective_start     INTEGER,
    effective_end       INTEGER,
    effective_is_empty  BOOLEAN,

    source_toggles      JSONB NOT NULL DEFAULT '{}'::jsonb,  -- 어댑터 on/off
    command_scope       UUID[],                              -- 증분: 소화 대상 review_command id

    trace_id            TEXT,                                -- run-level trace_id(job_id 유래·결정적)
    config_snapshot     JSONB,                               -- 모델 배정·임계·T 스냅샷(코드 기본값 금지 감사)
    failure_reason      TEXT,                                -- 실패/거부 사유(원문 마스킹)

    created_at          TIMESTAMPTZ NOT NULL,
    updated_at          TIMESTAMPTZ NOT NULL,
    started_at          TIMESTAMPTZ,
    finished_at         TIMESTAMPTZ
);

-- 불변식 3: 작품당 running 잡 ≤ 1 (부분 유니크 인덱스).
-- 동시 제출 레이스를 이 제약이 결정한다(stale 치유+전환 단일 트랜잭션의 backstop).
CREATE UNIQUE INDEX IF NOT EXISTS pipeline_job_one_running
    ON pipeline_job (anime_id)
    WHERE status = 'running';

-- 증분 시작점 산출(succeeded 실효 구간)·작품 이력 조회.
CREATE INDEX IF NOT EXISTS pipeline_job_anime_status
    ON pipeline_job (anime_id, status);
