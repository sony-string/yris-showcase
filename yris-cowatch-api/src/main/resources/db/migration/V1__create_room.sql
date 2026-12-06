-- 같이보기 방과 참여 기록. 열린 방의 현재값 정본은 Redis이고, 이 두 테이블은 방이 있는지·끝났는지의 정본이자
-- Redis에서 빠진 방을 되살리는 원천이다. 방 행은 지우지 않는다.

CREATE TABLE room (
    id                       BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- 대외 방 ID(UUID v7). API는 하이픈을 뺀 16진 앞에 r_를 붙여 쓴다.
    room_uid                 UUID         NOT NULL,
    title                    VARCHAR(50)  NOT NULL,
    visibility               VARCHAR(16)  NOT NULL,
    -- 같이보기 작품·회차 논리 참조(동기화 도메인 소유). 이은 우리 작품 ID는 두지 않는다.
    cowatch_title_id         BIGINT       NOT NULL,
    start_cowatch_episode_id BIGINT       NOT NULL,
    end_cowatch_episode_id   BIGINT       NOT NULL,
    join_code_hash           VARCHAR(100),
    created_by               UUID         NOT NULL,
    -- 현재 방장·방장 버전. 방장 교체는 Redis보다 먼저 이 값을 고친다.
    host_uid                 UUID         NOT NULL,
    host_version             BIGINT       NOT NULL,
    status                   VARCHAR(16)  NOT NULL,
    end_reason               VARCHAR(32),
    created_at               TIMESTAMPTZ  NOT NULL,
    ended_at                 TIMESTAMPTZ,
    updated_at               TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uk_room_room_uid UNIQUE (room_uid),
    CONSTRAINT ck_room_ended CHECK (
        (status = 'ENDED' AND ended_at IS NOT NULL AND end_reason IS NOT NULL)
        OR (status <> 'ENDED' AND ended_at IS NULL AND end_reason IS NULL)),
    CONSTRAINT ck_room_join_code CHECK (
        (visibility = 'PRIVATE' AND join_code_hash IS NOT NULL)
        OR (visibility <> 'PRIVATE' AND join_code_hash IS NULL))
);

CREATE INDEX idx_room_live ON room (id) WHERE status = 'LIVE';
CREATE INDEX idx_room_created_by ON room (created_by, created_at DESC);

-- 방·사용자당 한 행. 참여 기록이자 강퇴 기록이다. 사용자 UUID는 탈퇴 뒤에도 남아 익명 기록이 된다.
CREATE TABLE room_participation (
    id        BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    room_id   BIGINT      NOT NULL,
    user_uid  UUID        NOT NULL,
    -- 첫 입장. 생성자는 생성 시각.
    joined_at TIMESTAMPTZ NOT NULL,
    kicked_at TIMESTAMPTZ,
    kicked_by UUID,
    CONSTRAINT fk_room_participation_room FOREIGN KEY (room_id) REFERENCES room (id) ON DELETE RESTRICT,
    CONSTRAINT uk_room_participation UNIQUE (room_id, user_uid),
    CONSTRAINT ck_room_participation_kick CHECK ((kicked_at IS NULL) = (kicked_by IS NULL))
);

CREATE INDEX idx_room_participation_user ON room_participation (user_uid, joined_at DESC);
