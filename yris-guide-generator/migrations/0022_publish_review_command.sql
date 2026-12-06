-- 0022 · publish 소유 · review_command
-- 어드민 판정 명령 원본 테이블. **쓰기 계약 ②(enqueue_review_command)가 유일 생산 경로**라 이
-- 슬라이스가 정본 마이그레이션을 등재한다(오케스트레이터 확정 — 아키텍처는 구현 재량. 오케스트레이션은
-- 소화 상태 읽기·마킹만: unfulfilled_commands·mark_command_fulfilled).
-- enum류는 TEXT+CHECK + 코드 레이어 검증 병행(contracts.enums — 공통 타입 규약).
--
-- ⚠️ 이 세션엔 로컬 PG가 없어 이 DDL은 라이브 실행으로 검증되지 않았다(store_pg.py 선례 동형 —
--    보고 사항). 결정적 검증 기판은 InMemoryContractStore이며, 적합성은 `-m pg`(DSN 주입 시).

CREATE TABLE IF NOT EXISTS review_command (
    command_id      UUID PRIMARY KEY,
    anime_id        BIGINT NOT NULL,                 -- 대상 작품(target_key에서 해소)
    command_type    TEXT NOT NULL
                    CHECK (command_type IN (
                        'block_regen', 'delta_correct', 'soft_hide', 'retranslate',
                        'glossary_correct', 'enrich_promote', 'enrich_reject', 'mapping_correct'
                    )),                              -- enum 8종(문면 그대로)
    target_key      JSONB NOT NULL,                  -- command_type별 형태(계약 고정 — 호출)
    correction      JSONB,                           -- 값 교정 페이로드(기계 소화용). NULL 허용
    reason          TEXT,                            -- 자유 서식 사유(소화 불가 — 원문 비저장 마스킹 준수)
    actor_id        BIGINT NOT NULL,                 -- 판정자(감사)
    fulfilled       BOOLEAN NOT NULL DEFAULT false,  -- 소화 상태(파이프라인이 후속 잡에서 마킹)
    created_at      TIMESTAMPTZ NOT NULL,
    fulfilled_at    TIMESTAMPTZ
);

-- 미소화 명령 조회(unfulfilled_commands — scope 미지정=작품 미소화 전부, 케이스 20).
CREATE INDEX IF NOT EXISTS review_command_unfulfilled
    ON review_command (anime_id, fulfilled)
    WHERE fulfilled = false;

-- mapping_correct 선행 소화(잡 유형 불문 ②′ 진입 전 — 예외·케이스 21) 유형별 조회.
CREATE INDEX IF NOT EXISTS review_command_type
    ON review_command (anime_id, command_type, fulfilled);
