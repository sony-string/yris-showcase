-- V33 되돌림 — 손으로 돌린다. Flyway는 이 경로를 읽지 않는다.
--
-- 쓰는 때: 쿠루미 이벤트 댓글 기능 자체를 거둬들일 때.
--   애플리케이션을 이전 버전으로 되돌리는 것만으로는 이 파일이 필요 없다 — 구 코드는 이 표를
--   읽지도 쓰지도 않으므로 표가 남아 있어도 아무 경로도 깨지지 않는다.
--
-- 되돌리지 않는 것
--   ① 댓글·신고 행 — 표째 지우므로 전부 사라진다. 필요하면 먼저 내보내 둔다.
--
-- 다시 앞으로 가려면: schema history의 V33 행을 지운 뒤 V33을 재적용한다(빈 표로 다시 시작한다).

DROP TABLE IF EXISTS event_kurumi_comment_report;
DROP TABLE IF EXISTS event_kurumi_comment;
