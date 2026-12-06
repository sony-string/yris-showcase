-- 회원가입 Slack 알림 스위치 — 서비스 전체 한 행(SPEC-FDH-300 §5).
-- 어드민이 이 행을 바꾸고, 발송 스레드가 마지막으로 읽은 지 1분이 지나면 다시 읽는다. 처음엔 꺼 둔다.
CREATE TABLE signup_slack_notify_config (
    id      smallint PRIMARY KEY CHECK (id = 1),
    enabled boolean  NOT NULL
);

INSERT INTO signup_slack_notify_config (id, enabled) VALUES (1, false);
