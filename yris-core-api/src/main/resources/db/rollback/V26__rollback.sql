-- V26 되돌림 — 손으로 돌린다. Flyway는 이 경로를 읽지 않는다.
--
-- 쓰는 때: 닉네임 변경 제한 기능 자체를 거둬들일 때.
--   애플리케이션을 이전 버전으로 되돌리는 것만으로는 이 파일이 필요 없다 — 구 코드는 두 칸을
--   매핑하지 않고, 가입 INSERT 는 DEFAULT 0 이 채우므로 칸이 남아 있어도 아무 경로도 깨지지 않는다.
--
-- 되돌리지 않는 것
--   ① 변경 횟수·시각 — 칸째 지우므로 사라진다. 다시 앞으로 가면 모든 사용자가 0 / NULL 에서 시작한다.
--
-- 다시 앞으로 가려면: schema history의 V26 행을 지운 뒤 V26을 재적용한다.

ALTER TABLE user_profiles
    DROP CONSTRAINT IF EXISTS ck_user_profile_nickname_change,
    DROP COLUMN IF EXISTS nickname_changed_at,
    DROP COLUMN IF EXISTS nickname_change_count;
