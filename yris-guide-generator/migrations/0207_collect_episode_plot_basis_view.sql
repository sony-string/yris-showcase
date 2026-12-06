-- 0207: contract.v_episode_plot_basis — 회차마다 줄거리 원천 판정을 회차 축과 함께 읽는 계약 표면.
--
-- 어드민의 회차 목록(정해진 회차는 잠그고, 아직 수집하지 않은 회차만 자막 지정을 받는다)과 개요·잡 실행
-- 화면이 이 뷰 하나를 읽는다. 판정의 정본은 판정 장부(0189)이고 어드민은 그 규칙을 다시 계산하지 않는다.
--
-- 회차 축(episode_axis) 전량에 판정을 LEFT JOIN한다 — 판정이 없는 회차는 원천 열이 NULL이다. 그 회차가 위키
-- 원천인지(수집이 끝났다) 아직 정해지지 않았는지(수집 전)는 collection_status로 가른다.
--
-- ⚠️ 집계·LATERAL·DISTINCT ON을 넣지 않는다. 단순 조인이어야 `anime_id` 조건이 두 테이블의 키 색인으로
--    각각 내려간다(운영 덤프에 작품 10만 × 24화를 더해 실측 — 한 작품 조회 0.15ms).

CREATE OR REPLACE VIEW contract.v_episode_plot_basis AS
SELECT
    ea.anime_id,
    ea.episode_ordinal,                     -- 통산 회차(잡 실행의 회차 범위와 같은 축)
    ea.season,
    ea.in_season_no,
    ea.collection_status,                   -- pending|collecting|success|failed|empty_plot
    pb.basis,                               -- wiki|subtitle(NULL = 판정 없음)
    pb.reason,                              -- 판정 사유(NULL = 판정 없음)
    pb.wiki_english_chars                   -- 판정 당시 위키 줄거리 영어 글자 수(NULL = 판정 없음)
FROM episode_axis ea
LEFT JOIN episode_plot_basis pb
    ON pb.anime_id = ea.anime_id AND pb.episode_ordinal = ea.episode_ordinal;

DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_episode_plot_basis TO yris_admin_api;
    END IF;
END $$;
