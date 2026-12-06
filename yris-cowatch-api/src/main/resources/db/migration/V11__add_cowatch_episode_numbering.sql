-- 같이보기 회차 번호(SD-35~SD-38, ARCH-FDH-230 LD-16·LD-17).
-- season_number·episode_number는 어드민이 정한 같이보기 번호다. 조회는 이 두 칸을
-- 그대로 읽는다. TMDB 원래 번호(다시 받기 대조 키), 자동 번호(그룹이 매긴 번호,
-- 그룹이 없으면 TMDB 번호, 되돌리기 값), 번호 출처를 새 칸에 둔다.
-- 직접 추가한 회차는 TMDB 원래 번호·자동 번호가 NULL이다.

-- 1. 칸 추가
-- 고른 TMDB 에피소드 그룹. 없으면 둘 다 NULL이고 함께 채우고 비운다.
ALTER TABLE cowatch_title
    ADD COLUMN tmdb_episode_group_id   VARCHAR(24),
    ADD COLUMN tmdb_episode_group_name TEXT;

ALTER TABLE cowatch_episode
    ADD COLUMN tmdb_season_number  INTEGER,
    ADD COLUMN tmdb_episode_number INTEGER,
    ADD COLUMN auto_season_number  INTEGER,
    ADD COLUMN auto_episode_number INTEGER,
    ADD COLUMN number_source       VARCHAR(16) NOT NULL DEFAULT 'TMDB';

-- 2. 기존 행은 전부 TMDB 회차다(작품과 함께 지운 행 포함). 지금 번호를 TMDB 원래
-- 번호와 자동 번호로 채운다. 번호 출처는 기본값 TMDB다.
UPDATE cowatch_episode
   SET tmdb_season_number  = season_number,
       tmdb_episode_number = episode_number,
       auto_season_number  = season_number,
       auto_episode_number = episode_number;

-- 3. 제약
ALTER TABLE cowatch_title
    ADD CONSTRAINT cowatch_title_episode_group_pair_check
        CHECK ((tmdb_episode_group_id IS NULL) = (tmdb_episode_group_name IS NULL));

-- 회차 출처 두 모양. TMDB 회차는 원래 번호·자동 번호 넷이 다 있다. 직접 추가한
-- 회차는 넷 다 NULL, 번호·러닝타임 출처 MANUAL, TMDB에서 빠짐 아님이다.
-- 러닝타임 출처는 NULL일 수 있는 칸이라 IS NOT DISTINCT FROM으로 비교한다
-- (= 이면 NULL이 CHECK를 통과한다).
ALTER TABLE cowatch_episode
    ADD CONSTRAINT cowatch_episode_number_origin_check CHECK (
        (tmdb_season_number IS NOT NULL AND tmdb_episode_number IS NOT NULL
         AND auto_season_number IS NOT NULL AND auto_episode_number IS NOT NULL)
        OR (tmdb_season_number IS NULL AND tmdb_episode_number IS NULL
            AND auto_season_number IS NULL AND auto_episode_number IS NULL
            AND number_source = 'MANUAL'
            AND runtime_source IS NOT DISTINCT FROM 'MANUAL'
            AND NOT tmdb_missing));

-- 지우지 않은 TMDB 회차끼리 (작품, TMDB 시즌, TMDB 화)는 하나다. 직접 추가한 회차는
-- 원래 번호가 NULL이라 빠진다.
CREATE UNIQUE INDEX cowatch_episode_tmdb_key
    ON cowatch_episode (cowatch_title_id, tmdb_season_number, tmdb_episode_number)
    WHERE deleted_at IS NULL AND tmdb_season_number IS NOT NULL;
