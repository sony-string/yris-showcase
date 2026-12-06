-- V28 되돌림 — 손으로 돌린다. Flyway는 이 경로를 읽지 않는다.
--
-- 쓰는 때: 닉네임 AI 판정의 Langfuse 기록 삭제 장부 자체를 거둬들일 때.
--   애플리케이션만 이전 버전으로 되돌리면 표는 남아도 아무 경로도 깨지지 않는다 — 구 코드는 이 표를 모른다.
--
-- 되돌리지 않는 것
--   ① 기록 ID 장부 — 표째 지우므로 사라진다. 아직 지우지 못한 탈퇴 회원의 Langfuse 기록은 이 ID 없이는
--      잡이 찾지 못한다. 되돌리기 전에 탈퇴 회원 행이 남아 있지 않은지 확인한다
--      (SELECT count(*) FROM nickname_ai_trace t JOIN users u ON u.id = t.user_id WHERE u.deleted_at IS NOT NULL).
--
-- 다시 앞으로 가려면: schema history의 V28 행을 지운 뒤 V28을 재적용한다.

DROP TABLE IF EXISTS nickname_ai_trace;
