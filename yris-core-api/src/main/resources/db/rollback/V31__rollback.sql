-- V31 되돌림 — 손으로 돌린다. Flyway는 이 경로를 읽지 않는다.
--
-- 쓰는 때: 메인 공지 배너 기능 자체를 거둬들일 때.
--   admin-api 가 이 표들에 쓰므로 admin-api 를 먼저 이 표를 모르는 버전으로 되돌린 뒤 돌린다.
--   core-api 도 먼저 GET /v1/main-banners 가 없는 버전으로 되돌린다 — 표가 사라지면 그 조회가 500 이다.
--
-- 되돌리지 않는 것
--   ① 배너·배치·스위치 값 — 표째 지우므로 사라진다.
--   ② 올린 사진(S3 main-banner/…) — 지우지 않는다(고아 객체를 지우지 않는 기존 방침).
--   ③ admin_api 역할의 권한 — 표와 함께 사라진다. 역할 자체는 그대로 둔다.
--
-- 다시 앞으로 가려면: schema history의 V31 행을 지운 뒤 V31을 재적용한다(시드·권한도 다시 들어간다).

DROP TABLE IF EXISTS main_banner_placement;
DROP TABLE IF EXISTS main_banner_config;
DROP TABLE IF EXISTS main_banner;
