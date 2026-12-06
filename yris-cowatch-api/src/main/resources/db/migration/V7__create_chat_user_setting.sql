-- 채팅 사용자 설정 — 계정마다 최대 한 행(SPEC-FDH-240-cleanbot-api §5.2 · ARCH-FDH-240 §4).
-- 행은 사용자가 처음 클린봇 설정을 바꿀 때 생긴다. 행이 없으면 클린봇 켜짐이다.
-- user_id는 core가 발급한 계정 UID의 논리 참조다(외래키 없음 — cowatch에는 사용자 테이블이 없다).
-- V1·V2는 방 담당, V3은 작품 조회(FDH-264), V4는 도배 방지(FDH-238), V5는 신고(FDH-239), V6은 차단(FDH-243) 자리다.
CREATE TABLE chat_user_setting (
    user_id          uuid        PRIMARY KEY,
    cleanbot_enabled boolean     NOT NULL,
    updated_at       timestamptz NOT NULL
);
