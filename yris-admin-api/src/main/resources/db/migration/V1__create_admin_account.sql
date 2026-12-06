-- 어드민 로그인 계정 — 이 레포의 첫 마이그레이션이다.
--
-- 만드는 것은 스키마까지이고 계정 행은 넣지 않는다. 해시 생성과 INSERT는 운영자가 레포 밖에서
-- 하며, 그래야 비밀번호 해시가 git 이력에 박히지 않는다.
--
-- 상태 컬럼·deleted_at 을 두지 않는다. 계정 집합이 3개로 고정이고 계정 삭제·비활성화가 요구에
-- 없어, 상태 컬럼을 두면 값이 영원히 하나뿐인 컬럼과 그것을 매번 확인하는 조회 조건만 남는다.
-- 이 표를 참조하는 물리 FK도 없다 — 검수·게시 이력의 행위자는 참조가 아니라 문자열 복사다.
-- 전 테이블에 상태 컬럼을 두는 전역 규약의 예외이며, 그 예외는 이 스토리가 확정했다.
--
-- 인덱스는 PK 하나뿐이다 — 조회가 id 단건 1종이다.

CREATE TABLE admin_account
(
    id            TEXT                     NOT NULL,
    password_hash TEXT                     NOT NULL,
    -- 행을 사람이 직접 INSERT 하므로 기본값은 DB가 지운다. 값은 UTC 절대시각이다.
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    CONSTRAINT pk_admin_account PRIMARY KEY (id),
    -- bcrypt 코스트를 정확히 10으로 고정한다. 서버는 없는 아이디에도 고정된 더미 해시로 검증을
    -- 수행해 응답 시간을 맞추는데, 그 더미가 코스트 10 상수다 — 실계정이 10 미만이면 부재 ID
    -- 쪽이 오히려 느려져 "존재하는 아이디를 시간으로 알아낼 수 있다"가 방향만 뒤집힌 채 남는다.
    -- 정확히 10이면 두 경로의 해시 반복 횟수가 같아진다.
    --
    -- 코스트는 해시 문자열의 리터럴 접두라 정규식으로 그대로 검사된다. 허용 접두 셋은 앱 검증기가
    -- 받아들이는 것과 같고, 뒤 53자는 솔트 22 + 해시 31(전체 60자)이다. 제약은 INSERT·UPDATE
    -- 양쪽에 걸리므로 코스트를 낮추는 UPDATE 도 거부된다.
    --
    -- 아래는 표준 문자열 리터럴이다(standard_conforming_strings = on). E'' 문자열로 바꾸면
    -- `\$` 가 아니라 `\\$` 가 돼야 한다.
    CONSTRAINT ck_admin_account_password_hash_cost10
        CHECK (password_hash ~ '^\$2[aby]\$10\$[./A-Za-z0-9]{53}$')
);

COMMENT ON TABLE admin_account IS '어드민 로그인 계정. 행은 운영자가 레포 밖에서 직접 INSERT 한다';
COMMENT ON COLUMN admin_account.id IS '로그인 ID이자 PK. 검수·게시 계약의 행위자 이름으로 복사돼 사실상 불변 키이므로 사람이 읽을 수 있는 값이어야 한다';
COMMENT ON COLUMN admin_account.password_hash IS 'bcrypt 해시 60자·코스트 10 고정. 평문·가역 암호화를 저장하지 않는다';
COMMENT ON COLUMN admin_account.created_at IS '행 생성 시각 — 계정 자체의 속성이다. 로그인 이력을 남기지 않으므로 last_login_at 류 컬럼을 두지 않는다';
