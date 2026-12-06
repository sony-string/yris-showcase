-- ---------------------------------------------------------------------------
-- season.display_start_number — 시즌 첫 회차를 사용자에게 몇 화로 적을지 (FDH-371)
--
-- 표시 번호 = episode.episode_number - 1 + season.display_start_number. 공식 번호가 0화부터인
-- 시즌(무직전생 2기)을 0으로 둔다. 식별 축 — 주소·진행도의 (시즌, 시즌 안 번호)와 통산 번호 —
-- 은 그대로이고, 이 값은 표기에만 쓴다(ARCH-FDH-371 §1 · D-1).
--
-- 기본값 1이라 기존 행과 메타 게시가 새로 넣는 시즌 행은 지금 표기와 같다.
--
-- **0~9999 를 DB CHECK 로 막는다.** 상한은 표시 번호 식의 정수 넘침을 막는다(이어 세는 시즌도 넉넉하다). conventions.md 「DB CHECK 미사용」의 예외다. 어드민이 서빙
-- DB 에 직접 쓰는 칸이라 core-api 앱 검사가 쓰기 경로에 없다(선례 V29).
--
-- **끝의 GRANT 는 어드민 서버의 시작 번호 저장 권한이다** — 이 칸 UPDATE 만 준다. 역할이 없는
-- 로컬·테스트에서는 건너뛴다(선례 V31).
--
-- 칸을 더하기만 하므로 이전 버전 core-api 와 같이 돌아도 깨지지 않는다.
--
-- 되돌림 SQL: db/rollback/V36__rollback.sql
-- ---------------------------------------------------------------------------

ALTER TABLE season
    ADD COLUMN display_start_number INTEGER NOT NULL DEFAULT 1,
    ADD CONSTRAINT ck_season_display_start_number CHECK (display_start_number BETWEEN 0 AND 9999);

COMMENT ON COLUMN season.display_start_number IS
    '시즌 첫 회차의 표시 번호(0~9999). 표시 번호 = episode_number - 1 + 이 값. ARCH-FDH-371 §4';

DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT UPDATE (display_start_number) ON season TO admin_api;
    ELSE
        RAISE NOTICE 'role admin_api 가 없어 시즌 시작 번호 GRANT 를 건너뛴다';
    END IF;
END $$;
