-- ---------------------------------------------------------------------------
-- 작품 축 정렬 — 전역 data-model.md §2.2 확정 형태로 (FDH-116)
--
-- V3가 세운 season·episode를 전역 🟢 확정 형태로 끌어올린다(ARCH-FDH-7 §4.2 —
-- 정렬 마이그레이션은 serving 슬라이스 몫). V3와 같은 "임시분 · 작품 온보딩
-- 선행 태스크로 이관 대상" 지위다.
--
--   ① 컬럼명 정렬: season.number → season_number · episode.number → episode_number
--   ② 노출 제어: season·episode에 publish_status — 404 판정은 anime·season·episode
--      세 값의 체인 AND다(계층이 비재귀라 상위 closed가 하위 값을 바꾸지 않는다).
--   ③ episode.anime_id 비정규화 — absolute_number(V7) 유일성 스코프가 작품이고
--      서빙 변환이 매 조회에 붙는다(ARCH-FDH-7 §6 LD-5).
--   ④ episode.title_translation_id — 회차 제목 번역 포인터(TMDB 소싱 · nullable).
--      포인터 컬럼 신설이므로 GC 트리거 2개와 감사 뷰 2개를 함께 갱신한다(V1 규약 —
--      TranslationCatalogMetaTest가 기계 대조한다).
-- ---------------------------------------------------------------------------

ALTER TABLE season  RENAME COLUMN number TO season_number;
ALTER TABLE episode RENAME COLUMN number TO episode_number;

COMMENT ON COLUMN season.season_number  IS '시즌 번호 — 시즌이 없는 작품은 1(domain.md §1)';
COMMENT ON COLUMN episode.episode_number IS '시즌 내 회차 번호 — 전역 오디널이 아니다(decisions.md D-35)';

-- ② 노출 제어 계층. 값 도메인은 anime.publish_status와 동일한 소문자 opened|closed.
--    anime과 달리 CHECK를 두는 이유: 쓰기 주체가 어드민 크로스 DB 직접 쓰기라
--    (D-37 3항) 앱 계층 enum 검증이 이 테이블에는 없다 — DB가 유일한 가드다.
ALTER TABLE season
    ADD COLUMN publish_status VARCHAR(16) NOT NULL DEFAULT 'opened'
        CONSTRAINT season_publish_status_check CHECK (publish_status IN ('opened', 'closed'));

ALTER TABLE episode
    ADD COLUMN publish_status VARCHAR(16) NOT NULL DEFAULT 'opened'
        CONSTRAINT episode_publish_status_check CHECK (publish_status IN ('opened', 'closed'));

COMMENT ON COLUMN season.publish_status  IS '어드민 노출 제어 — 게시본 존재(DynamoDB)와 다른 축이다. 실효 노출은 앱이 체인 AND 계산(data-model.md 게시 상태 계층)';
COMMENT ON COLUMN episode.publish_status IS '어드민 노출 제어 — season.publish_status 주석과 동일 규약';

-- ③ anime_id 비정규화 — 기존 행은 season 경유로 backfill 후 NOT NULL 승격.
--    (ARCH §4.2 SQL 정본은 곧바로 NOT NULL ADD였으나 비어 있지 않은 테이블에서
--    실패한다 — backfill 3단으로 같은 결과를 만든다.)
ALTER TABLE episode ADD COLUMN anime_id BIGINT REFERENCES anime (id);

UPDATE episode e
   SET anime_id = s.anime_id
  FROM season s
 WHERE s.id = e.season_id;

ALTER TABLE episode ALTER COLUMN anime_id SET NOT NULL;

COMMENT ON COLUMN episode.anime_id IS '작품 직접 참조(비정규화) — absolute_number 유일성 스코프 + 서빙 변환의 조인 절약(ARCH-FDH-7 §6 LD-5)';

-- ④ 회차 제목 — 번역 포인터(LD-14 · 전역 §2.2). NULL = 소스가 제목을 주지 않은 작품.
ALTER TABLE episode
    ADD COLUMN title_translation_id BIGINT UNIQUE REFERENCES translation (id);

COMMENT ON COLUMN episode.title_translation_id IS '회차 제목 번역 포인터(TMDB 소싱 · nullable) — 응답에는 서버가 lang 컬럼을 해소한 문자열 하나만 나간다(LD-14)';

-- 포인터 신설에 따른 GC 트리거 — V1 reclaim_translation() 재사용, 인자 = 포인터 컬럼명.
CREATE TRIGGER episode_title_translation_gc_delete
    AFTER DELETE ON episode
    FOR EACH ROW EXECUTE FUNCTION reclaim_translation('title_translation_id');

CREATE TRIGGER episode_title_translation_gc_update
    AFTER UPDATE OF title_translation_id ON episode
    FOR EACH ROW EXECUTE FUNCTION reclaim_translation('title_translation_id');

-- 감사 뷰 갱신 — episode 포인터 절 추가(빠뜨리면 고아 오검출·공유 미검출).
CREATE OR REPLACE VIEW translation_orphan AS
SELECT t.id
  FROM translation t
 WHERE NOT EXISTS (SELECT 1 FROM anime a
                    WHERE a.title_translation_id = t.id)
   AND NOT EXISTS (SELECT 1 FROM curation_section s
                    WHERE s.title_translation_id = t.id)
   AND NOT EXISTS (SELECT 1 FROM curation_section s
                    WHERE s.section_subtitle_translation_id = t.id)
   AND NOT EXISTS (SELECT 1 FROM curation_item i
                    WHERE i.recommendation_reason_translation_id = t.id)
   AND NOT EXISTS (SELECT 1 FROM episode e
                    WHERE e.title_translation_id = t.id);

CREATE OR REPLACE VIEW translation_shared AS
SELECT translation_id, count(*) AS reference_count
  FROM (SELECT title_translation_id AS translation_id
          FROM anime
         WHERE title_translation_id IS NOT NULL
        UNION ALL
        SELECT title_translation_id
          FROM curation_section
         WHERE title_translation_id IS NOT NULL
        UNION ALL
        SELECT section_subtitle_translation_id
          FROM curation_section
         WHERE section_subtitle_translation_id IS NOT NULL
        UNION ALL
        SELECT recommendation_reason_translation_id
          FROM curation_item
         WHERE recommendation_reason_translation_id IS NOT NULL
        UNION ALL
        SELECT title_translation_id
          FROM episode
         WHERE title_translation_id IS NOT NULL) pointers
 GROUP BY translation_id
HAVING count(*) > 1;
