-- ---------------------------------------------------------------------------
-- translation.jp_text 컬럼 추가 — 일본어 번역 컬럼 신설
--
-- D-43(다국어 데이터 컨벤션)이 예정해 둔 "새 지원 언어 = ALTER TABLE 1회" 경로를
-- 그대로 따른다. **이번 반영은 DB 컬럼 준비까지만이다** — `?lang=` API 파라미터·
-- 표시 언어 노출(D-26 "1차 지원 언어 = en+ko")은 이 마이그레이션의 범위 밖이고,
-- 서빙 계약은 이 컬럼 신설만으로 확장되지 않는다.
--
-- ko_text·en_text와 같은 규약을 그대로 상속한다: NULL 허용(언어별 순차 저작을
-- 열어 두는 ko-first 흐름과 동일한 이유) + not-blank CHECK(공백만 든 값이
-- "저작됨"과 "미저작" 사이 제3 상태를 만드는 것을 막는다 — V1 translation
-- 테이블 주석과 같은 함정).
-- ---------------------------------------------------------------------------

ALTER TABLE translation
    ADD COLUMN jp_text TEXT;

ALTER TABLE translation
    ADD CONSTRAINT translation_jp_text_not_blank
        CHECK (jp_text IS NULL OR jp_text ~ '[^[:space:]]');

COMMENT ON COLUMN translation.jp_text IS
    '일본어 번역 값. ko_text·en_text와 같은 not-blank 규약. 현재는 DB 컬럼만 존재하고 서빙 언어로는 노출되지 않는다(D-26 범위 밖).';
