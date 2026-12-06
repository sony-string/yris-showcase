-- ---------------------------------------------------------------------------
-- 닉네임 변경 12시간 제한의 상태 칸
--
-- nickname_change_count : 닉네임이 실제로 바뀐 저장 횟수. 같은 닉네임 재저장,
--   성별·국가만 바꾼 저장, 판정에 걸린 시도는 세지 않는다. 어드민 변경도
--   세지 않는다 — 어드민 서버는 이 칸을 매핑하지 않고 닉네임·코드·updated_at
--   만 UPDATE 한다.
-- nickname_changed_at   : 마지막으로 닉네임이 바뀐 시각(초 단위로 내림). 한
--   번도 바꾸지 않았으면 NULL 이다.
--
-- 제한은 「변경 전 횟수 ≥ 2 이고 지금 < 마지막 변경 + 12시간」이면 거절이다.
-- 서버가 발급한 이름에서 처음 바꾸는 변경은 제한을 남기지 않는다.
--
-- 기존 행은 0 / NULL 로 시작한다 — 기존 사용자의 다음 변경은 발급 이름에서
-- 처음 바꾸는 변경과 같게 센다(그대로 둔다).
--
-- 롤링 배포 겹침 창에 옛 태스크가 가입 INSERT 를 해도 DEFAULT 0 이 채우고,
-- 옛 태스크의 닉네임 변경은 이 칸을 올리지 않는다. 겹침 창 동안의 변경이
-- 세지지 않는 것만 남는다.
--
-- CHECK 는 「횟수가 0 이면 시각이 없고, 0 이 아니면 시각이 있다」를 지킨다.
-- 횟수만 있고 시각이 없으면 제한 판정이 기준 시각을 잃어 조용히 통과한다.
--
-- 되돌림 SQL: db/rollback/V26__rollback.sql
-- ---------------------------------------------------------------------------

ALTER TABLE user_profiles
    ADD COLUMN nickname_change_count INTEGER                  NOT NULL DEFAULT 0,
    ADD COLUMN nickname_changed_at   TIMESTAMP WITH TIME ZONE,
    ADD CONSTRAINT ck_user_profile_nickname_change
        CHECK (nickname_change_count >= 0
            AND (nickname_change_count = 0) = (nickname_changed_at IS NULL));

COMMENT ON COLUMN user_profiles.nickname_change_count IS '닉네임이 실제로 바뀐 저장 횟수 — 어드민 변경은 세지 않는다';
COMMENT ON COLUMN user_profiles.nickname_changed_at IS '마지막 닉네임 변경 시각(초 단위) — 12시간 변경 제한의 기준';
