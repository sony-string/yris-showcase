-- 정기 갱신 켜짐(SD-40). 어드민 정기 갱신 화면의 대상이다. 어드민 안에서만 쓰고
-- 조회에는 담지 않는다. 기존 행과 칸을 모르는 옛 어드민이 넣는 행은 거짓이다.
-- 열 권한은 V3의 표 단위 GRANT가 덮는다.
ALTER TABLE cowatch_title
    ADD COLUMN auto_refresh BOOLEAN NOT NULL DEFAULT FALSE;
