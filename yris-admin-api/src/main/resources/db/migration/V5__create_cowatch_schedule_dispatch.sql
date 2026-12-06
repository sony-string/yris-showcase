-- ---------------------------------------------------------------------------
-- 편성 실행 차지 행 (편성표 ④ — cowatch-bot#6 · FDH-382)
--
-- 같이보기 편성(yris_cowatch.schedule_slot) 한 칸마다 많아야 한 행이다. 편성 시작 1시간 전에
-- 시계 봇을 띄우는 예약 작업이 감독을 부르기 전에 이 행을 차지한다 — admin-api 태스크가 여럿이어도
-- 한 편성의 봇은 한 번만 만든다.
--
--   * 처음 차지는 INSERT … ON CONFLICT DO NOTHING 이다. 1행을 넣은 태스크만 봇을 만든다.
--   * 다시 시도·되살리기는 attempt 를 조건으로 건 UPDATE 다(… WHERE slot_id = ? AND attempt = ?).
--     1행이 바뀐 태스크만 이어 간다. updated_at 은 그 차지 시각이라, 막 차지한 행(진행 중)을
--     다른 태스크가 가로채지 않게 하는 기준이기도 하다. 편성마다 차지는 5번까지다(앱 상수).
--   * 끝(봇을 지워 계정을 돌려줌)은 finished_at 을 채운다. 행은 지우지 않는다.
--
-- slot_id 는 yris_cowatch.schedule_slot.id, account_uid 는 yris_core.users.uid 논리 참조다 —
-- 다른 DB 의 행이라 물리 FK 를 두지 않는다(D-15 6항). bot_id 는 봇 서버 감독 메모리의 봇 번호다.
-- 시각 칸은 모두 앱의 Clock 값이라 DB DEFAULT 를 두지 않는다.
CREATE TABLE cowatch_schedule_dispatch
(
    slot_id     UUID                     PRIMARY KEY,
    -- 이 편성의 봇. 처음 만들기 전·실패면 NULL, 되살리는 동안은 지울 옛 봇이다(새 봇을 만들면 덮는다).
    bot_id      UUID,
    -- 이 차지가 고른 시스템 계정. 봇 만들기 응답을 잃었을 때 감독 목록에서 그 봇을 되찾는 열쇠다.
    account_uid UUID,
    -- 봇을 만든 감독 부팅의 instanceId. 봇이 목록에서 사라졌을 때 감독이 다시 떴는지(되살림)
    -- 같은 감독에서 누가 지웠는지(손대지 않음) 가른다. 다시 차지하면 비운다.
    instance_id TEXT,
    -- 차지 횟수. 처음 1, 다시 시도·되살리기마다 1씩 는다.
    attempt     INTEGER                  NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT ck_cowatch_schedule_dispatch_attempt CHECK (attempt >= 1)
);

-- 편성 실행은 5초마다 끝나지 않은 차지를 읽는다. 끝난 행은 쌓이기만 하므로 끝나지 않은 행만 담는 부분 색인을 탄다.
CREATE INDEX idx_cowatch_schedule_dispatch_unfinished
    ON cowatch_schedule_dispatch (slot_id)
    WHERE finished_at IS NULL;

COMMENT ON TABLE cowatch_schedule_dispatch IS
    '편성 실행 차지 — 편성마다 많아야 한 행. 조건부 INSERT·UPDATE 로 태스크 하나만 봇을 만든다.';
COMMENT ON COLUMN cowatch_schedule_dispatch.slot_id IS
    'yris_cowatch.schedule_slot.id 논리 참조 — 물리 FK 없음(D-15 6항).';
COMMENT ON COLUMN cowatch_schedule_dispatch.account_uid IS
    'yris_core.users.uid 논리 참조(시스템 계정) — 물리 FK 없음.';
