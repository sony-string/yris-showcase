-- 0163 · publish(contract) 소유 · 수동 재확인 기록 표면 신설 — record_song_link_verification
-- (FDH-141 장부 SD-10 확정 2026-09-01. 백킹 raw song_link는 process 소유 0027·0030 —
--  확인자 열 1개는 이 계약이 축을 정하므로 여기서 얹는다, 0096·0121 선례.)
--
-- 존재 이유: 재검증은 약관 준수 의무인데(FDH-9 장부 SD-6 — YouTube 30일 주기 재검증 또는 삭제)
-- 자동 재검증 잡이 유보돼 당분간 사람이 운영으로 지킨다(FDH-149 장부 SD-5 — 기한 자체는 면제되지
-- 않는다). 기한 준수를 확인하는 유일한 창구(v_song_link)에 확인 **결과를 기록할 표면이 없어**
-- 표시만 있고 이행 수단이 없던 자리다.
--
-- **즉시 쓰기(명령 큐 아님)**: 재확인은 파이프라인이 소화할 파급이 없다 — 재물질화 대상이 아니고
-- (링크 URL 불변) 기한 산술만 바뀐다(ARCH-FDH-141 §6 LD-6).
--
-- **재설정 일수는 호출자가 넘기고 계약은 약관 상한만 CHECK한다**: 플랫폼별 임계(youtube 21일 ·
-- spotify 30일)의 정본은 잡 설정(TOML)이고 「임계를 아는 주체는 재검증·수집 코드 한 곳」이 0030의
-- 명시 규율이다. 계약에 임계 값을 내장하면 소유가 두 곳이 된다. 상한 30일(SD-6 약관)만은 값이
-- 아니라 **규정**이라 계약이 진다 — 설정이 어긋나도 여기서 멈춘다.

-- ── 확인자 열 ───────────────────────────────────────────────────
-- 계약 관례상 행위자는 필수인데 song_link에는 받을 열이 없었다 — 저장 없는 필수 인자는 장식이고,
-- 약관 준수의 증적은 「언제」만이 아니라 「누가」다. NULL = 파이프라인 자동 확인(기존 경로는 이
-- 열을 모른 채 계속 쓴다), 값 = 사람의 수동 확인.
ALTER TABLE song_link
    ADD COLUMN IF NOT EXISTS last_verified_by TEXT;

-- ⚠️ 계약 관례상 actor는 필수인데 PG는 default 파라미터 뒤 non-default를 금지한다 →
--    actor_name DEFAULT NULL + 본문 NOT NULL 강제(선례 = 0050 register_song).
-- ⚠️ SECURITY DEFINER: admin-api는 raw song_link GRANT가 없다(anti-corruption layer).
CREATE OR REPLACE FUNCTION contract.record_song_link_verification(
    link_id UUID,
    verify_days INTEGER,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts  TIMESTAMPTZ := now();
    touched INTEGER;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION 'actor_name은 필수다(확인자 감사)';
    END IF;
    IF verify_days IS NULL OR verify_days < 1 OR verify_days > 30 THEN
        RAISE EXCEPTION '재검증 기한 일수는 1~30이다(SD-6 약관 상한 30일): %', verify_days;
    END IF;
    -- 상태를 가리지 않는다 — 보유 중인 행이면 재확인은 유효하다(약관은 보유 데이터 전체에 걸린다).
    -- verify_failed 마커는 「기한 내 확인 실패·만료 초과」 신호라 사람이 확인을 마친 순간 해소된다
    -- (죽음 감지는 status='removed' 몫 — 0030의 축 분리 그대로).
    UPDATE song_link
       SET last_verified_at = now_ts,
           verify_due_at    = now_ts + make_interval(days => verify_days),
           verify_failed    = false,
           last_verified_by = btrim(record_song_link_verification.actor_name)
     WHERE song_link.link_id = record_song_link_verification.link_id;
    GET DIAGNOSTICS touched = ROW_COUNT;
    IF touched = 0 THEN
        RAISE EXCEPTION '그 링크가 없다: %', link_id;
    END IF;
    RETURN true;
END;
$$;

-- GRANT — 신규 표면분(0050과 같은 규율: contract 스키마만, raw 미GRANT)
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION
            contract.record_song_link_verification(UUID, INTEGER, TEXT) TO yris_admin_api;
    END IF;
END $$;
