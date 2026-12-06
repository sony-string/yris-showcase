-- ---------------------------------------------------------------------------
-- users.kind — 계정 종류 · user_profiles.birth_date NULL 허용 (FDH-339)
--
-- 어드민이 만드는 비회원 봇 계정(시스템 계정)을 회원과 같은 users·user_profiles 행으로 두고
-- 종류 칸으로 가른다(ARCH-FDH-336 §4). 시스템 계정 행은 admin-api 가 크로스 DB 로 직접
-- 쓰고, core-api 는 이 칸을 쓰지 않고 읽기만 한다 — 가입 INSERT 는 DB 기본값 MEMBER 를 받는다.
-- 기존 행은 ADD COLUMN … DEFAULT 로 전부 MEMBER 가 된다.
--
-- **허용값을 DB CHECK 로 막는다.** conventions.md 「DB CHECK 미사용」의 예외다. 이 칸은
-- 어드민이 직접 쓰는 칸이라 core-api 앱 열거형이 쓰기 경로에 없다 — DB 가 유일한 검사다
-- (선례 V6·V25).
--
-- **birth_date 는 NULL 을 허용한다**(ARCH-FDH-336 LD-1). 시스템 계정에는 생년월일이 없다.
-- 회원의 필수 여부는 가입 경로의 앱 검사가 그대로 진다. V2 의 칸 주석은 기존 파일을 고칠 수
-- 없어 아래 COMMENT ON COLUMN 으로 덮는다.
--
-- **끝의 GRANT 는 어드민 서버의 시스템 계정 쓰기 권한이다**(ARCH-FDH-336 §3 인프라 「운영
-- 확인」). 운영 admin_api 역할에 users SELECT·INSERT·UPDATE, user_profiles SELECT·INSERT 만
-- 준다. ALL TABLES·기본 권한은 쓰지 않는다. 두 표 id 가 IDENTITY(V2)라 시퀀스 GRANT 는
-- 없어도 번호를 받는다. 역할이 없는 로컬·테스트에서는 건너뛴다.
--
-- 되돌림 SQL 은 두지 않는다(선례 V24·V25).
-- ---------------------------------------------------------------------------

ALTER TABLE users
    ADD COLUMN kind VARCHAR(20) NOT NULL DEFAULT 'MEMBER',
    ADD CONSTRAINT ck_users_kind CHECK (kind IN ('MEMBER', 'SYSTEM'));

ALTER TABLE user_profiles ALTER COLUMN birth_date DROP NOT NULL;

COMMENT ON COLUMN users.kind IS
    '계정 종류. MEMBER(회원) | SYSTEM(어드민이 만든 시스템 계정, 동의 판정 밖). ARCH-FDH-336 §4';
COMMENT ON COLUMN user_profiles.birth_date IS
    '생년월일(법률). 회원은 가입 경로 앱 검사로 필수, 시스템 계정은 NULL. ARCH-FDH-336 LD-1';

-- 어드민 서버의 시스템 계정 쓰기 권한. 역할이 없는 로컬·테스트에서는 건너뛴다.
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT, INSERT, UPDATE ON users TO admin_api;
        GRANT SELECT, INSERT ON user_profiles TO admin_api;
    ELSE
        RAISE NOTICE 'role admin_api 가 없어 시스템 계정 표 GRANT 를 건너뛴다';
    END IF;
END $$;
