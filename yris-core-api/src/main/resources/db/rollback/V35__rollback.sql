-- V35 되돌림 — 손으로 돌린다. Flyway는 이 경로를 읽지 않는다.
--
-- 쓰는 때: 이벤트 목록(/event) 기능 자체를 거둬들일 때.
--   admin-api 가 이 표에 쓰므로 admin-api 를 먼저 이 표를 모르는 버전으로 되돌린 뒤 돌린다.
--   core-api 도 먼저 GET /v1/event-list 가 없는 버전으로 되돌린다 — 표가 사라지면 그 조회가 500 이다.
--
-- 되돌리지 않는 것
--   ① 목록·순서·NEW 값 — 표째 지우므로 사라진다. 배너(main_banner)는 그대로다.
--   ② admin_api 역할의 권한 — 표와 함께 사라진다. 역할 자체는 그대로 둔다.
--
-- 다시 앞으로 가려면: schema history의 V35 행을 지운 뒤 V35를 재적용한다(권한도 다시 들어간다).

DROP TABLE IF EXISTS event_list_item;
