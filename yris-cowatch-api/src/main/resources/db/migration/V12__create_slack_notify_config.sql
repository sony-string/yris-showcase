-- 같이보기 Slack 알림 스위치 — 서비스 전체 한 행(SPEC-FDH-300 §5). 알림마다 칸이 하나다(채팅·방 생성·종료·방 참여).
-- 어드민이 이 행을 바꾸고, 발송 스레드가 마지막으로 읽은 지 1분이 지나면 다시 읽는다. 처음엔 모두 꺼 둔다.
CREATE TABLE slack_notify_config (
    id           smallint PRIMARY KEY CHECK (id = 1),
    chat_enabled boolean  NOT NULL,
    room_enabled boolean  NOT NULL,
    join_enabled boolean  NOT NULL
);

INSERT INTO slack_notify_config (id, chat_enabled, room_enabled, join_enabled)
VALUES (1, false, false, false);

-- 어드민 읽기·쓰기 권한. 역할이 없는 로컬·테스트에서는 건너뛴다(V3과 같은 방식).
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT, UPDATE ON slack_notify_config TO admin_api;
    ELSE
        RAISE NOTICE 'role admin_api 가 없어 Slack 알림 스위치 표 GRANT 를 건너뛴다';
    END IF;
END $$;
