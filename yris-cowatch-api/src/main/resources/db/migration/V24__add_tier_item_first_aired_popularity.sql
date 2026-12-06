-- 작품 풀이 약 1,800개로 늘면 미선정 칸을 연대·연도와 인기도로 묶는다(yris-core-web#199).
-- 값은 어드민 API로 채우고, 채우기 전 행은 NULL이다. 어드민 역할의 권한은 V20의 표 단위 GRANT가 새 열까지 덮는다.
ALTER TABLE tier_item
    ADD COLUMN first_aired_year    smallint,  -- 첫 방영 연도
    ADD COLUMN first_aired_quarter smallint   -- 첫 방영 분기
               CONSTRAINT ck_tier_item_first_aired_quarter CHECK (first_aired_quarter BETWEEN 1 AND 4),
    ADD COLUMN popularity          integer    -- 인기도 — 클수록 인기 있는 작품
               CONSTRAINT ck_tier_item_popularity CHECK (popularity >= 0);
