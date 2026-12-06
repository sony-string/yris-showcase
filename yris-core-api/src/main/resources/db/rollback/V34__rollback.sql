-- V34 되돌림 — 손으로 돌린다. Flyway는 이 경로를 읽지 않는다.
--
-- 쓰는 때: 댓글의 게임 결과 기능 자체를 거둬들일 때.
--   core-api 를 먼저 이 칸을 모르는 버전으로 되돌린 뒤 돌린다 — 칸이 사라지면 지금 버전은 댓글 목록·쓰기가
--   500 이다. 애플리케이션만 되돌릴 때는 이 파일이 필요 없다(이전 버전은 이 칸을 읽지도 쓰지도 않는다).
--
-- 되돌리지 않는 것
--   ① 댓글에 남은 게임 결과 — 칸째 지우므로 사라진다. 댓글 본문은 남는다.
--
-- 다시 앞으로 가려면: schema history의 V34 행을 지운 뒤 V34를 재적용한다(모든 댓글이 결과 없이 다시 시작한다).

ALTER TABLE event_kurumi_comment
    DROP CONSTRAINT IF EXISTS ck_event_kurumi_comment_result_game,
    DROP CONSTRAINT IF EXISTS ck_event_kurumi_comment_result,
    DROP COLUMN IF EXISTS result_code,
    DROP COLUMN IF EXISTS result_game;
