-- 0129: v_anime_season_axis — 작품의 시즌 구성(어드민 렌더 표면).
--
-- 「이 작품은 몇 시즌까지 있고 각 시즌은 몇 화까지인가」를 어드민이 볼 자리가 없었다. 회차 축
-- 자체는 `episode_axis`에 있지만 계약 표면에 나오는 것은 회차 하나짜리 좌표(`v_anime_meta`)뿐이라,
-- 시즌 구성을 보려면 raw 테이블을 훑어야 했다.
--
-- **모수는 파이프라인이 실제로 처리한 회차**다(`collection_status='success'`). 수집 축에는 발견된
-- 전 시즌이 실려 있어서(원피스 실측 — 22시즌 1173행) 그대로 내면 「요청 구간까지」가 아니라
-- 「위키가 아는 전부」가 나온다. 어드민이 이 표면에서 묻는 것은 지금 이 작품이 어디까지 만들어져
-- 있느냐이므로 처리분으로 좁힌다.
--
-- 시즌 미확정 회차(보간 실패 — `season IS NULL`)도 한 묶음으로 낸다. 빼면 시즌 합이 회차 합과
-- 어긋나는데 그 차이를 볼 자리가 없어진다(조용한 결손 금지).

CREATE OR REPLACE VIEW contract.v_anime_season_axis AS
SELECT
    ea.anime_id,
    ea.season,                                              -- NULL = 시즌 보간 실패분 묶음
    count(*)::int                    AS episode_count,      -- 그 시즌에서 처리된 회차 수
    min(ea.in_season_no)             AS first_in_season_no, -- 시즌 내 번호 구간(미확정이면 NULL)
    max(ea.in_season_no)             AS last_in_season_no,
    min(ea.episode_ordinal)          AS first_ordinal,      -- 통산 회차 구간(파이프라인 축)
    max(ea.episode_ordinal)          AS last_ordinal,
    count(*) FILTER (WHERE ea.classification = 'canon')::int  AS canon_count,
    count(*) FILTER (WHERE ea.classification = 'filler')::int AS filler_count,
    -- 시즌 좌표를 못 얻은 회차 수. 0이 아니면 그 시즌 표기가 통산 구간으로만 성립한다.
    count(*) FILTER (WHERE ea.in_season_no IS NULL)::int      AS season_fallback_count
  FROM episode_axis ea
 WHERE ea.collection_status = 'success'
 GROUP BY ea.anime_id, ea.season;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 계약 스키마만(raw 미부여)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_anime_season_axis TO yris_admin_api;
    END IF;
END $$;
