-- V30 되돌림 — 손으로 돌린다. Flyway는 이 경로를 읽지 않는다.
--
-- 쓰는 때: sitemap 수정일 기능 자체를 거둬들일 때.
--   admin-api 가 이 표에 쓰므로 admin-api 를 먼저 이 표를 모르는 버전으로 되돌린 뒤 돌린다.
--   core-api 는 옛 버전으로 되돌려도 표가 남아 있어 깨지지 않는다 — 구 코드는 이 표를 모른다.
--
-- 되돌리지 않는 것
--   ① 게시 시각 — 표째 지우므로 사라진다. 다시 앞으로 가면 다음 게시부터 다시 쌓이고, 그 전까지 수정일은 내용 기준일이다.
--   ② admin_api 역할의 SELECT·INSERT·UPDATE 권한 — 표와 함께 사라진다. 역할 자체는 그대로 둔다.
--
-- 다시 앞으로 가려면: schema history의 V30 행을 지운 뒤 V30을 재적용한다(권한도 다시 준다).

DROP TABLE IF EXISTS guide_publication;
