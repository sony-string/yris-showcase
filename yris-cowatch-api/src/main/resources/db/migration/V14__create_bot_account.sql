-- 봇 계정 — 같이보기 Slack 알림에서 그 계정이 한 일을 뺀다(SPEC-FDH-300 §5). 같이보기 시계 봇(FDH-307)이 쓰는 회원 계정이다.
-- 어드민이 봇 추가·실행 때 적고, 발송 스레드가 알림마다 읽는다. 지우지 않는다 — 봇 계정은 운영진 전용 계정이다.
-- user_id는 core가 발급한 계정 UID의 논리 참조다(외래키 없음 — cowatch에는 사용자 테이블이 없다).
CREATE TABLE bot_account (
    user_id uuid PRIMARY KEY
);

-- 어드민 읽기·쓰기 권한. 역할이 없는 로컬·테스트에서는 건너뛴다(V3과 같은 방식).
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT, INSERT ON bot_account TO admin_api;
    ELSE
        RAISE NOTICE 'role admin_api 가 없어 봇 계정 표 GRANT 를 건너뛴다';
    END IF;
END $$;
