-- 비회원 — 비회원 토큰으로 방에 들어오거나 실시간 연결한 사람. 회원·시스템 계정은 이 표에 들어오지 않는다.
-- 비회원 정리 작업은 이 표에 있는 번호만 지운다. 마지막 이용부터 90일이 지나면 이 번호의 같이보기 기록과 함께 행을 지운다.
CREATE TABLE guest (
    guest_uid     uuid        PRIMARY KEY,
    first_seen_at timestamptz NOT NULL,
    last_seen_at  timestamptz NOT NULL
);

CREATE INDEX idx_guest_last_seen ON guest (last_seen_at);

-- 비회원 접속 기록 — 입장(REST)·실시간 연결마다 한 행. 90일이 지나면 정리 작업이 지운다.
-- 비회원은 계정이 없어 문제가 된 비회원을 거슬러 찾을 원천이 이 기록뿐이다. 운영 로그는 보관 기간이 더 짧아 여기에 따로 둔다.
-- room_id는 입장일 때만 채운다 — 방 ID(r_…)의 논리 참조다(외래키 없음 — chat_report와 같게).
CREATE TABLE guest_access (
    id          bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    guest_uid   uuid         NOT NULL,
    kind        varchar(16)  NOT NULL,
    room_id     varchar(34),
    client_ip   varchar(64),
    user_agent  varchar(256),
    accessed_at timestamptz  NOT NULL,
    CONSTRAINT fk_guest_access_guest FOREIGN KEY (guest_uid) REFERENCES guest (guest_uid) ON DELETE CASCADE,
    CONSTRAINT ck_guest_access_kind CHECK (kind IN ('JOIN', 'CONNECT'))
);

CREATE INDEX idx_guest_access_guest ON guest_access (guest_uid, accessed_at);
CREATE INDEX idx_guest_access_ip ON guest_access (client_ip, accessed_at);
CREATE INDEX idx_guest_access_at ON guest_access (accessed_at);
