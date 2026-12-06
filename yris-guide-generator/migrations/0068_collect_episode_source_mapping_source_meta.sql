-- 0068 · collect 소유 · `episode_source_mapping` 확장 — 미해소 행의 소스측 육안 확인 재료.
--
-- 매핑 실패분은 회차 축에 결합되지 않으므로 그 소스 항목의 제목·방영일이 **어디에도 남지 않았다**.
-- 그 결과 교정 큐의 행은 내부 식별 코드(`s2e13` 같은 소스측 키)와 실패 사유만 들고 있고, 어드민은
-- 「이 항목이 대체 무슨 회차인가」를 확인하려면 소스 사이트를 따로 열어야 했다 — 확정 UX가 성립하지
-- 않는다. 큐에 띄우려면 실패 시점에 그 세 값을 함께 영속하는 것이 선행이다.
--
-- ⚠️ 해소된 행에서는 이 값들이 **정본이 아니다**. 회차 제목의 정본은 작품 메타 테이블이고 여기 값은
--    실패 당시 소스가 보여 준 것의 스냅샷이다(교정으로 해소되면 큐에서 빠지므로 소비되지 않는다).
--    이 컬럼을 회차 제목 렌더에 쓰면 수기 교정이 게시에 도달하지 못한다.
-- ⚠️ 방영일은 TEXT다 — 소스가 주는 문자열을 그대로 싣는다. DATE로 캐스트하면 소스가 빈 문자열·
--    부분 날짜(연도만)를 주는 항목에서 적재가 통째로 죽고, 그 회차는 큐에도 못 오른다. 실패분을
--    보여 주는 것이 목적인 컬럼이 형식 때문에 실패분을 삼키면 안 된다.

ALTER TABLE episode_source_mapping
    ADD COLUMN IF NOT EXISTS source_title_en TEXT;   -- 소스측 원어 제목(NULL = 소스가 주지 않음)

ALTER TABLE episode_source_mapping
    ADD COLUMN IF NOT EXISTS source_title_ko TEXT;   -- 소스측 한국어 제목(NULL = 미확보)

ALTER TABLE episode_source_mapping
    ADD COLUMN IF NOT EXISTS source_air_date TEXT;   -- 소스측 방영일 표기 그대로(NULL = 소스가 주지 않음)
