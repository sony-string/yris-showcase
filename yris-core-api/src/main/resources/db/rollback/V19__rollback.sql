-- V19 되돌림 — 손으로 돌린다. Flyway는 이 경로를 읽지 않는다.
--
-- 쓰는 때: V19가 적용된 뒤 애플리케이션을 이전 버전으로 되돌릴 때.
--   배포 롤백은 코드만 되돌리고 스키마는 그대로 두므로, 구 코드가 닉네임 없는 프로필을 만드는 순간
--   NOT NULL 위반으로 가입이 전부 500이 된다. 그 경로를 여는 것이 이 파일의 유일한 목적이다.
--
-- 되돌리지 않는 것
--   ① 컬럼 폭(VARCHAR(8)) — 8자 값이 이미 들어 있으면 축소가 실패하고, 넓은 컬럼은 구 코드와 호환된다.
--   ② V19가 채운 이름·코드·성별·국가 — 지우면 표시할 이름이 없는 계정이 되살아난다.
--
-- 다시 앞으로 가려면: 이 파일로 제약만 풀었으므로 V19를 재적용할 필요가 없다.
--   schema history의 V19 행은 그대로 두고, 제약만 손으로 다시 건다(아래 두 문장의 SET NOT NULL 판).

ALTER TABLE user_profiles ALTER COLUMN nickname DROP NOT NULL;
ALTER TABLE user_profiles ALTER COLUMN nickname_code DROP NOT NULL;
