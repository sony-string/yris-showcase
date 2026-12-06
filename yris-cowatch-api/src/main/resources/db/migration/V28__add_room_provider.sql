-- 방·편성의 OTT(SPEC-FDH-409-cowatch-api §3.2, ARCH-FDH-409 §4, LD-3, SD-1).
-- 기존 행과 이 칸을 모르는 코드가 넣는 행은 NETFLIX다. 만든 뒤 바꾸지 않는다.
-- schedule_slot 넣기는 표 단위 GRANT(V21)가 덮는다.
-- schedule_slot 고치기 권한(V21 열 단위)에는 넣지 않는다. room은 admin_api 권한이 없다(V15).
ALTER TABLE room
    ADD COLUMN provider VARCHAR(16) NOT NULL DEFAULT 'NETFLIX',
    ADD CONSTRAINT ck_room_provider CHECK (provider IN ('NETFLIX', 'TVING'));
ALTER TABLE schedule_slot
    ADD COLUMN provider VARCHAR(16) NOT NULL DEFAULT 'NETFLIX',
    ADD CONSTRAINT ck_schedule_slot_provider CHECK (provider IN ('NETFLIX', 'TVING'));
