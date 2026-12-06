-- V36 되돌림 — 손으로 돌린다. Flyway는 이 경로를 읽지 않는다.
--
-- 쓰는 때: 시즌 표시 번호 기능 자체를 거둬들일 때.
--   core-api 와 admin-api 를 먼저 이 칸을 모르는 버전으로 되돌린 뒤 돌린다 — 칸이 사라지면 지금 버전은
--   회차 목록·어드민 시즌 조회·메타 게시가 500 이다. 애플리케이션만 되돌릴 때는 이 파일이 필요 없다.
--
-- 되돌리지 않는 것
--   ① 어드민이 저장한 시작 번호 — 칸째 지우므로 사라진다. 모든 시즌이 1부터 세는 표기로 돌아간다.
--
-- 다시 앞으로 가려면: schema history의 V36 행을 지운 뒤 V36을 재적용한다(모든 시즌이 1로 다시 시작한다).

ALTER TABLE season
    DROP CONSTRAINT IF EXISTS ck_season_display_start_number,
    DROP COLUMN IF EXISTS display_start_number;
