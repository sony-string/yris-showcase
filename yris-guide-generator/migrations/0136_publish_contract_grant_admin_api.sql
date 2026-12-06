-- 0136: contract 계약 표면의 GRANT 대상을 어드민의 실제 DB 계정 `admin_api`로 맞춘다.
--
-- 0023 이래 계약 표면 GRANT는 전부 관례명 `yris_admin_api`를 대상으로 썼고(그 시점엔 계정명이
-- 인프라 미확정이었다 — 0023 주석 "계정명은 인프라 확정"), 인프라가 실제로 만드는 계정은
-- `admin_api`다(`yris-infra` 부트스트랩 절차의 계정 3벌 — core_api · admin_api · guide_gen).
-- 2026-08-14 어드민 크로스 DB 규범이 이 이름을 `admin_api`로 확정했다
-- (`yris-docs/context/backend/cross-database.md` §2 — 어드민 DB 계정 하나가 3개 논리 DB 권한).
--
-- **이 어긋남은 소리를 내지 않는다.** GRANT가 role 존재 조건부(`IF EXISTS ... pg_roles`)라,
-- 이름이 다르면 예외 없이 블록을 통째로 건너뛴다. 어드민은 DB 접속도 되고 다른 논리 DB 조회도
-- 되는데 `contract` 스키마만 안 보이고, 그 사실은 첫 계약 조회의 권한 오류로만 드러난다.
--
-- 기존 파일을 고치지 않는 이유: `migrations/README.md` 규약 — 이미 적용된 마이그레이션은
-- 불변 장부이고 변경은 신규 연번으로 얹는다(선례 0064·0076).
--
-- 개별 객체를 나열하지 않고 스키마 단위로 준다. `contract` 스키마에는 계약 뷰와 계약 함수만
-- 있고 raw 테이블은 전부 public 스키마에 있으므로, ALL TABLES/ALL FUNCTIONS가 곧 계약 표면이다
-- (raw 테이블 미GRANT라는 0023의 원칙은 그대로 유지된다).
--
-- ALTER DEFAULT PRIVILEGES를 함께 건다: 이후 연번이 새 계약 뷰·함수를 추가할 때 그 파일들이
-- 관례명(`yris_admin_api`)에만 GRANT하더라도 `admin_api`가 자동으로 같은 권한을 받는다.
-- (관례명 자체의 정정은 이 파일이 아니라 각 슬라이스가 새 표면을 낼 때 따른다 — 정본은 위 §2.)

DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT USAGE ON SCHEMA contract TO admin_api;
        GRANT SELECT ON ALL TABLES IN SCHEMA contract TO admin_api;      -- 계약 뷰(raw 미GRANT)
        GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA contract TO admin_api;  -- SECURITY DEFINER 쓰기 계약

        ALTER DEFAULT PRIVILEGES IN SCHEMA contract GRANT SELECT ON TABLES TO admin_api;
        ALTER DEFAULT PRIVILEGES IN SCHEMA contract GRANT EXECUTE ON FUNCTIONS TO admin_api;
    ELSE
        -- 조건부를 유지하는 이유는 계정 없는 로컬에서도 적재가 끝까지 도는 것이다. 다만 스킵을
        -- 조용히 두지 않는다 — 운영에서 이 줄이 뜨면 계정이 아직 없거나 이름이 또 어긋난 것이다.
        RAISE NOTICE '0136: role admin_api 가 없어 contract GRANT 를 건너뛴다 — 어드민은 계약 표면을 읽지 못한다';
    END IF;
END $$;
