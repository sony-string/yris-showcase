-- 봇이 연 방(ARCH-FDH-336 §4, SD-16). 방을 만든 계정이 시스템 계정이면 참이다.
-- 방장 위임으로 바뀌지 않는다. 기존 행과 이 칸을 모르는 코드가 넣는 행은 거짓이다.
-- admin_api는 room 표 권한이 없고 이 칸도 주지 않는다.
ALTER TABLE room
    ADD COLUMN created_by_system BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON COLUMN room.created_by_system IS
    '봇이 연 방. 만든 계정이 시스템 계정이면 true, 방장 위임 뒤에도 그대로. ARCH-FDH-336 §4';

-- Slack 봇 명단(V14)을 지운다. 판정은 AT 종류 클레임과 위 칸으로 바뀌었다(SD-16).
DROP TABLE bot_account;
