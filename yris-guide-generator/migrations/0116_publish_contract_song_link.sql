-- 0116 · publish 소유 · contract 스키마 — 삽입곡 링크 표면 개명(`v_song_link` 신설,
-- `v_song_link_queue` 제거)
--
-- 백킹 `song_link`(process 0027·0030 소유)은 건드리지 않는다 — 뷰 이름만 옮긴다.
--
-- 존재 이유: 이 표면은 처음부터 **링크 전량 + 그 검증 상태**였다(승인분도 수기분도 사멸분도 실린다).
-- 그런데 이름이 queue라, 소비 화면이 「여기 있는 행 = 처리할 일」로 읽어 정상 링크가 미처리 건수로
-- 집계됐다. 정의는 그대로 두고 이름만 성격에 맞춘다 — 0093·0114·0115와 같은 규율이다.
--
-- ⚠️ **정의는 0033 최종 그대로다**: 컬럼·순서·산출식(`verify_state`)·모수 전부 불변이라, 소비자가
--    보는 값은 이름 말고 아무것도 바뀌지 않는다. 여기서 산출식을 손대면 개명과 의미 변경이 한
--    커밋에 섞여 회귀의 출처를 가릴 수 없게 된다.
-- ⚠️ `verify_state`의 임계값은 뷰가 모른다 — 기한이 이미 행에 있어(`verify_due_at` 영속) 뷰 산출과
--    재검증 대상 선정이 `now >= verify_due_at` 한 식을 구조적으로 공유한다.
-- ⚠️ 판정 모수 = **최소 식별자를 쥔 행만**(`external_id IS NOT NULL`): 식별자 없는 행(수기 대기·
--    사멸·해소 잔여)은 확인할 URL 자체가 없다. 이 술어가 빠지면 정리된 곡일수록 준수 경보가 쌓이는
--    역방향 오보가 된다.
-- ⚠️ `failed` = 기한 내 확인 실패·만료 초과. 죽음(삭제·비공개) 감지는 `status = 'removed'`가 표시한다.

-- ══════════════════════════════════════════════════════════════════════
-- v_song_link(소비) — 곡별 링크 전량 + 검증 상태
-- ══════════════════════════════════════════════════════════════════════
CREATE OR REPLACE VIEW contract.v_song_link AS
SELECT
    sl.link_id,
    sl.anime_id,
    sl.song_key,
    sl.song_title,                                         -- 자체 수집 데이터(검색 응답 사본 아님)
    sl.artist,
    sl.platform,
    sl.url,                                                -- removed 행은 파기로 NULL
    sl.match_score,
    sl.status,
    sl.last_verified_at,
    sl.verify_due_at,
    CASE
        WHEN sl.external_id IS NULL   THEN 'ok'            -- 확인 대상 아님(식별자 없음)
        WHEN sl.verify_failed         THEN 'failed'
        WHEN now() >= sl.verify_due_at THEN 'due'
        ELSE 'ok'
    END                            AS verify_state,
    sl.platform_degraded
FROM song_link sl;

-- ══════════════════════════════════════════════════════════════════════
-- v_song_link_queue 제거 — 같은 행을 두 이름으로 내지 않는다
-- ══════════════════════════════════════════════════════════════════════
-- 호환용 잔존을 두지 않는다(0108 선례). 소비처(계약 스토어 접근자·실검수 스냅샷 덤프)는 이 커밋에서
-- 함께 옮겼다.
-- ⚠️ GRANT 정리 문장을 두지 않는다 — 뷰 객체가 사라지면 그 객체에 딸린 권한도 함께 사라진다.
DROP VIEW IF EXISTS contract.v_song_link_queue;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 0033과 같은 규율(contract 스키마만, raw 미GRANT)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_song_link TO yris_admin_api;
    END IF;
END $$;
