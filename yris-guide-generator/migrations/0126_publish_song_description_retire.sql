-- 0126: 곡 해설 축 폐기 — describe_song 함수·검수 뷰 해설 열·저장 열을 걷는다.
--
-- 존재 이유: 곡 해설은 가이드 뷰 노출을 위해 선 축인데, 삽입곡 뷰 계약에서 해설 필드가 폐지되고
-- 자동 번역 레인도 함께 내려가면서 소비처가 사라졌다. 검수 표면 전용 메모로 남길지 물었으나
-- 완전 폐기로 확정 — 쓰는 함수·보여 주는 열·담는 열이 전부 잔해가 되므로 한 번에 걷는다.
-- 이후 곡 해설이 다시 필요해지면 새 계약으로 세운다(이 장부의 0092·0107이 그 설계 기록이다).

-- ══════════════════════════════════════════════════════════════════════
-- ① 쓰기 계약 폐기 — contract.describe_song (쓰기 함수 16종 → 15종)
-- ══════════════════════════════════════════════════════════════════════
-- ⚠️ GRANT 정리 문장을 두지 않는다 — 함수 객체가 사라지면 딸린 권한도 함께 사라진다(0116 규율).
DROP FUNCTION IF EXISTS contract.describe_song(BIGINT, TEXT, TEXT, TEXT, TEXT);

-- ══════════════════════════════════════════════════════════════════════
-- ② contract.v_song_review_queue — 해설 열 제거 전문 재창조
-- ══════════════════════════════════════════════════════════════════════
-- 열 제거는 CREATE OR REPLACE로 안 된다(기존 컬럼 보존 요구) — DROP 후 재창조·GRANT 재부여.
DROP VIEW IF EXISTS contract.v_song_review_queue;

-- 곡 목록(재등재 호출 인자 전부) + 카탈로그 미해석 줄 — 해설 열 없이 카탈로그 축만 남는다.
CREATE VIEW contract.v_song_review_queue AS
SELECT
    s.anime_id,
    s.title,
    s.kind,
    s.artist,
    s.start_ordinal,                       -- 첫 등장 통산(= 06 delta 회차 좌표)
    s.end_ordinal,                         -- 마지막 등장(NULL = 개방 범위·방영 중)
    s.episode_range,                       -- 원 표기 — 파싱 결과와의 대조 축
    s.provenance,                          -- collected|manual(수기 우선 병합의 축)
    NULL::TEXT AS issue,                   -- 자산 행 = 미해석 사유 없음
    s.actor_name                           -- 수기 등재·교정자(수집분은 NULL)
FROM anime_song s
UNION ALL
SELECT
    i.anime_id,
    i.title,
    i.kind,                                -- 소스 원 표기(어휘 밖일 수 있다)
    i.artist,
    NULL::INTEGER AS start_ordinal,        -- 좌표 없음 — 이 줄이 자산이 되지 못한 이유가 그것이다
    NULL::INTEGER AS end_ordinal,
    i.episode_range,
    'collected'::TEXT AS provenance,
    i.reason AS issue,
    NULL::TEXT AS actor_name               -- 자산이 아니라 미해석 줄이다(등재자가 없다)
FROM anime_song_issue i;

-- GRANT — 0033과 같은 규율(contract 스키마만, raw 미GRANT). 재창조 객체라 재부여가 필요하다.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_song_review_queue TO yris_admin_api;
    END IF;
END $$;

-- ══════════════════════════════════════════════════════════════════════
-- ③ anime_song — 해설 저장 열 8종 폐기(열이 지워지면 딸린 CHECK도 함께 사라진다)
-- ══════════════════════════════════════════════════════════════════════
ALTER TABLE anime_song DROP COLUMN IF EXISTS description;
ALTER TABLE anime_song DROP COLUMN IF EXISTS description_lang;
ALTER TABLE anime_song DROP COLUMN IF EXISTS description_actor_id;
ALTER TABLE anime_song DROP COLUMN IF EXISTS description_actor_name;
ALTER TABLE anime_song DROP COLUMN IF EXISTS description_updated_at;
ALTER TABLE anime_song DROP COLUMN IF EXISTS description_translated;
ALTER TABLE anime_song DROP COLUMN IF EXISTS description_translated_at;
ALTER TABLE anime_song DROP COLUMN IF EXISTS description_translated_model;
