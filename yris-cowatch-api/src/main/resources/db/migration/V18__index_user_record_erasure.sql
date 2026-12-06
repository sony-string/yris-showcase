-- 비회원 정리가 번호로 찾는 칸의 색인 — 정리 작업이 비회원 번호 묶음으로 이 칸들을 찾는다. 기록이 쌓여도 표를 처음부터 훑지 않게 한다.
-- 이미 색인이 있는 칸(room_participation.user_uid · chat_report.reporter_user_id · user_block의 차단한 사람 · chat_user_setting의 사용자)은 두지 않는다.
-- 방장·강퇴한 사람·위임 기록의 칸은 정리가 찾지 않는다 — 비회원은 방장이 되지도, 내보내지도 못한다. 위임 기록은 방 단위로만 읽는다(V2).
CREATE INDEX ix_chat_report_reported ON chat_report (reported_user_id);
CREATE INDEX ix_user_block_blocked ON user_block (blocked_user_id);

-- 비회원을 차단한 방 — 회원의 차단 목록이 비회원을 그 방에서 보이던 이름(방마다 다른 비회원 이름)으로 풀게 한다. 방 ID(r_…)의 논리 참조다(외래키 없음).
-- 대상이 그 방의 비회원이고 차단한 회원과 둘 다 그 방 참여자일 때만 채운다. 회원을 차단하면 비워 둔다.
ALTER TABLE user_block ADD COLUMN room_id varchar(34);
