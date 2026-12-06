-- ---------------------------------------------------------------------------
-- episode.absolute_number — 작품 통산 경계 N (FDH-116 · ARCH-FDH-7 §4.2 신규분)
--
-- DynamoDB 게시본 키의 축이 통산화 N이다(ARCH-FDH-9 §4.4 Approved). URL·진행도의
-- (시즌, 시즌 내 회차) 튜플과의 변환은 EpisodeAxisResolver 한 클래스에만 존재한다
-- (decisions.md D-35 — 변환 단일 격리).
--
-- 저장 컬럼인 이유: 컬럼이 없으면 변환이 매 조회 누적합 집계가 되고, 시즌 화수가
-- 바뀌면 같은 튜플의 통산값이 조용히 달라진다 — DynamoDB에는 옛 N으로 뷰가 박혀
-- 있어 사용자가 다른 회차 가이드를 보게 된다(constraints.md C-1 사고 계열).
--
-- DEFERRABLE인 이유: 중간 회차 삽입 시 이후 absolute_number가 전부 +1 밀려 순차
-- UPDATE가 유일 제약에 걸린다. decisions.md D-71이 curation_published.display_order
-- 에서 같은 재정렬 문제를 이미 이 방식으로 풀었다 — 기존 선례 적용이다.
-- ---------------------------------------------------------------------------

ALTER TABLE episode ADD COLUMN absolute_number INTEGER;

-- backfill: 작품 내 (시즌 번호, 시즌 내 회차) 오름차순의 연속 통산 번호.
UPDATE episode e
   SET absolute_number = numbered.rn
  FROM (SELECT e2.id,
               ROW_NUMBER() OVER (PARTITION BY s.anime_id
                                      ORDER BY s.season_number, e2.episode_number) AS rn
          FROM episode e2
          JOIN season s ON s.id = e2.season_id) numbered
 WHERE numbered.id = e.id;

ALTER TABLE episode ALTER COLUMN absolute_number SET NOT NULL;

ALTER TABLE episode
    ADD CONSTRAINT uk_episode_anime_absolute
        UNIQUE (anime_id, absolute_number) DEFERRABLE INITIALLY IMMEDIATE;

COMMENT ON COLUMN episode.absolute_number IS '작품 통산 경계 N — DynamoDB 게시본 키 축(ARCH-FDH-9 §4.4). 재정렬은 SET CONSTRAINTS ... DEFERRED 트랜잭션으로(D-71 선례)';
