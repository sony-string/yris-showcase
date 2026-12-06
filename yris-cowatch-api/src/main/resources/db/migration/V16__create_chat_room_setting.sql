-- 채팅 방 설정 — 방마다 최대 한 행(SPEC-FDH-237-join-api §5 · ARCH-FDH-237 LD-19).
-- 행은 방장이 처음 바꿀 때 생긴다. 행이 없으면 입장 알림 켬이다.
-- room_id는 방 ID(r_…)의 논리 참조다(외래키 없음 — chat_user_setting과 같게).
CREATE TABLE chat_room_setting (
    room_id             varchar     PRIMARY KEY,
    join_notice_enabled boolean     NOT NULL,
    updated_at          timestamptz NOT NULL
);
