-- 0196: v_anime_season_axis — 자막 원천으로 처리된 회차를 모수에 넣는다(0129 전문 교체).
--
-- 0129는 「파이프라인이 실제로 처리한 회차」를 `collection_status='success'`로 읽었다. 자막 사용 작품
-- (0187)이 생긴 뒤로는 그 등식이 깨진다: 위키 줄거리가 완전히 빈 회차는 수집이 `empty_plot`으로
-- 기록하지만, 줄거리 원천 판정(0189)이 'subtitle'이면 자막으로 끝까지 처리된다. 그런 회차가 이
-- 표면에서 빠지면 시즌 합이 처리 회차와 어긋난다 — 운영에서 괴수 8호 2기(13~23화) 11화가 빠져
-- 어드민 메타 게시의 시즌 정합 검사(구간 합집합 ≠ 적재 회차)에 걸렸다.
--
-- 모수 = 수집 성공 ∪ (빈 줄거리 ∧ 자막 원천 판정). 자막을 쓰지 않는 작품의 빈 줄거리 회차는 판정 행이
-- 없으므로(0189 — 행이 없으면 위키 원천) 지금처럼 빠진다. 컬럼·순서는 0129와 같다(CREATE OR
-- REPLACE VIEW 제약).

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
    OR (ea.collection_status = 'empty_plot'
        AND EXISTS (SELECT 1
                      FROM episode_plot_basis pb
                     WHERE pb.anime_id = ea.anime_id
                       AND pb.episode_ordinal = ea.episode_ordinal
                       AND pb.basis = 'subtitle'))
 GROUP BY ea.anime_id, ea.season;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 계약 스키마만(raw 미부여). 전문 교체는 기존 부여를 유지하지만 0129와 같은 블록을 둔다.
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_anime_season_axis TO yris_admin_api;
    END IF;
END $$;
