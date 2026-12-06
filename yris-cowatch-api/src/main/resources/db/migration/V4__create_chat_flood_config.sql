-- 채팅 도배 판정 설정 — 서비스 전체 한 행(SPEC-FDH-238-flood-api §3.3).
-- 운영자는 이 행을 직접 UPDATE하고, 설정 갱신 스케줄러가 1분 안에 Redis 설정 키로 복사한다.
-- V1·V2는 방 담당(create_room·create_room_host_handover), V3은 작품 조회(FDH-264 create_cowatch_catalog) 자리다.
CREATE TABLE chat_flood_config (
    id        smallint PRIMARY KEY CHECK (id = 1),
    window_ms integer  NOT NULL CHECK (window_ms BETWEEN 1000 AND 60000),
    max_count integer  NOT NULL CHECK (max_count BETWEEN 1 AND 100)
);

INSERT INTO chat_flood_config (id, window_ms, max_count) VALUES (1, 0, 0); -- [비공개] 운영 값은 공개 저장소에서 제외
