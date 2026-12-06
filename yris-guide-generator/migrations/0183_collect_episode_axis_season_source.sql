-- 0183 — `episode_axis` 확장(0003): 시즌 라벨의 출처. 소유: (collect).
--
-- Fandom이 회차마다 시즌을 싣지 않는 위키가 있다(괴수 8호·원펀맨·나 혼자만 레벨업). 그런 작품은 축의
-- 시즌·시즌내 번호가 전부 비어 자막 파일명의 시즌 로컬 번호를 통산으로 옮길 수 없었다. 이제 수집이
-- 등록된 AniList 시즌별 회차 수로 시즌을 채운다 — 조건을 전부 지날 때만이고, 어긋나면 수집을 멈춘다.
--
-- 축 권위(통산 번호·회차 집합)는 그대로 Fandom이고 바뀌는 것은 시즌 라벨뿐이다. 다만 그 라벨이 어디서
-- 왔는지 남지 않으면, 경계가 틀렸을 때 위키가 틀린 건지 AniList 회차 수가 틀린 건지 가를 수 없다.
--
--   'fandom'  = 위키 pageprops 시즌(인접 보간 포함)
--   'anilist' = 등록 AniList 시즌별 회차 수로 채움
--   NULL      = 시즌 미확정(위키에도 없고 채움 조건도 못 지남)
--
-- 기존 행은 전부 위키 유래다(채움 규칙이 이 마이그레이션과 함께 생긴다) — 시즌이 있는 행만 'fandom'으로
-- 한 번 채운다. 시즌·출처 짝 제약은 두지 않는다: 이 열을 모르는 이전 이미지가 배포 전환 중에 축을 쓰면
-- 출처 없는 시즌 행이 생기는데, 그걸 거부하면 그 잡이 깨진다(다음 수집이 다시 채운다).

ALTER TABLE episode_axis
    ADD COLUMN IF NOT EXISTS season_source TEXT;

ALTER TABLE episode_axis
    DROP CONSTRAINT IF EXISTS episode_axis_season_source_check;
ALTER TABLE episode_axis
    ADD CONSTRAINT episode_axis_season_source_check
    CHECK (season_source IS NULL OR season_source IN ('fandom', 'anilist'));

UPDATE episode_axis
   SET season_source = 'fandom'
 WHERE season IS NOT NULL
   AND season_source IS NULL;
