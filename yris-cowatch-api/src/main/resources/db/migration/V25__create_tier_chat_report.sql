-- 티어표 채팅 신고. 채팅은 저장하지 않으므로(Redis에 24시간만 둔다) 신고된 메시지의 원문·보낸 사람을 이 행에 복사한다.
-- 신고자·보낸 사람은 'member:{uuid}' 또는 'visitor:{uuid}'. 같은 신고자가 같은 메시지를 두 번 신고하지 못한다.
CREATE TABLE tier_chat_report (
    id           bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    board_id     bigint       NOT NULL REFERENCES tier_board (id) ON DELETE CASCADE,
    message_id   uuid         NOT NULL,
    author_key   varchar(50)  NOT NULL,
    author_name  text,
    body         text         NOT NULL,
    sent_at      timestamptz  NOT NULL,
    reporter_key varchar(50)  NOT NULL,
    reason       varchar(20)  NOT NULL
                 CHECK (reason IN ('ABUSE', 'SPOILER', 'ADVERTISING', 'FLOOD', 'OTHER')),
    reason_text  varchar(200),
    status       varchar(10)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'RESOLVED')),
    resolution   varchar(20)  CHECK (resolution IN ('DISMISSED', 'CONFIRMED')),
    created_at   timestamptz  NOT NULL DEFAULT now(),
    resolved_at  timestamptz,
    CONSTRAINT uq_tier_chat_report UNIQUE (message_id, reporter_key)
);
CREATE INDEX ix_tier_chat_report_status ON tier_chat_report (status, message_id);

-- 어드민 읽기·처리 권한. 역할이 없는 로컬·테스트에서는 건너뛴다(V20과 같은 방식).
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT, UPDATE ON tier_chat_report TO admin_api;
    ELSE
        RAISE NOTICE 'role admin_api 가 없어 tier_chat_report GRANT 를 건너뛴다';
    END IF;
END $$;
