-- ---------------------------------------------------------------------------
-- 닉네임 AI 판정의 Langfuse 기록 ID — 탈퇴 회원의 기록을 Langfuse 에서 지우기 위한 장부
--
-- 한 행 = 회원 저장에서 AI 판정을 실제로 부른 한 번(통과·차단·판정 불가 모두)의 기록 ID.
--   - core-api: 판정 직후, Langfuse 로 보내기 전에 짧은 별도 트랜잭션으로 넣는다. 못 넣어도
--     기록은 보내고 WARN 을 남긴다. Langfuse 기록이 꺼져 있거나 계정 없는 호출(로컬 시험
--     주소)이면 넣지 않는다.
--   - core-api 삭제 잡(매일 05:00 KST): 탈퇴 회원(users.deleted_at IS NOT NULL)의 행을
--     created_at, trace_id 순으로 50개씩 골라 Langfuse 에 지움을 요청하고, 성공한 묶음의
--     행만 지운다(SD-20).
--
-- trace_id   : Langfuse(OTLP) 트레이스 ID — 16바이트 무작위의 소문자 16진 32자리.
-- user_id    : 판정한 회원(users.id). 탈퇴는 soft delete 라 행이 남아 있어야 잡이 고른다 —
--   그래서 연쇄 삭제를 걸지 않는다.
-- created_at : 판정 시각 — core-api 가 서비스 시계 값을 실어 넣는다. DEFAULT now() 는 레포 공통 규약
--   (created_at 은 NOT NULL DEFAULT now(), TimestampCatalogMetaTest)을 맞춘 것이다.
--
-- 권한: admin-api 는 이 표를 쓰지 않는다(GRANT 없음).
--
-- 되돌림 SQL: db/rollback/V28__rollback.sql
-- ---------------------------------------------------------------------------

CREATE TABLE nickname_ai_trace
(
    trace_id   CHAR(32)                 NOT NULL PRIMARY KEY,
    user_id    BIGINT                   NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    CONSTRAINT fk_nickname_ai_trace_user
        FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT ck_nickname_ai_trace_id
        CHECK (trace_id ~ '^[0-9a-f]{32}$')
);

-- 삭제 잡이 탈퇴 회원과 잇는다.
CREATE INDEX ix_nickname_ai_trace_user_id
    ON nickname_ai_trace (user_id);

COMMENT ON TABLE nickname_ai_trace IS '닉네임 AI 판정의 Langfuse 기록 ID — 탈퇴 회원의 기록 삭제용 장부';
COMMENT ON COLUMN nickname_ai_trace.trace_id IS 'Langfuse 트레이스 ID — 소문자 16진 32자리';
COMMENT ON COLUMN nickname_ai_trace.created_at IS '판정 시각';
