-- 0127: v_anime_job_progress 권한 부여 — 0125 신설분 누락 보강.
--
-- 0125가 뷰를 세우면서 EXECUTE·SELECT 부여를 빠뜨렸다. 계약 스키마의 일괄 부여(0023)는
-- 그 시점에 있던 객체에만 걸리고 이후 신설분에 소급되지 않으며, 이 레포에는 기본 권한
-- (ALTER DEFAULT PRIVILEGES) 설정도 없다. 그래서 이 뷰만 어드민 롤에서 권한 오류가 난다 —
-- 결정적 테스트는 롤 없이 도는 자리라 전량 초록인 채 실 배포에서만 화면이 빈다.
--
-- 전문 교체가 아니라 부여만 더한다(뷰 정의는 0125 그대로 유효).

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 계약 스키마만(raw 미부여)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_anime_job_progress TO yris_admin_api;
    END IF;
END $$;
