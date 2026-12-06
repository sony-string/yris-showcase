-- 방장 위임 기록. 유예가 끝나 방장이 넘어간 때마다 방·방장 버전당 한 행이고, 같은 버전이 다시 와도 첫 행이 남는다.
-- 대체 초기화가 예시 방 행을 지우고 다시 넣을 때 막히지 않도록 방 행과 함께 지워진다. 방 단위로만 읽어 사용자 열 색인은 없다.
CREATE TABLE room_host_handover (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    room_id           BIGINT      NOT NULL,
    previous_host_uid UUID        NOT NULL,
    new_host_uid      UUID        NOT NULL,
    host_version      BIGINT      NOT NULL,
    reason            VARCHAR(32) NOT NULL,
    handed_over_at    TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_room_host_handover UNIQUE (room_id, host_version),
    CONSTRAINT fk_room_host_handover_room FOREIGN KEY (room_id) REFERENCES room (id) ON DELETE CASCADE
);
