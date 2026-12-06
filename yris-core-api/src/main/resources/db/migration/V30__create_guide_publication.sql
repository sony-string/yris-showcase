-- ---------------------------------------------------------------------------
-- guide_publication — 가이드 게시 시각 (sitemap 수정일)
--
-- 한 행 = (작품, 통산 회차 N, 언어)의 가이드가 마지막으로 게시된 시각. 이력이 아니다.
--   - admin-api: 블록 게시에 성공한 (작품, N, 언어)마다 published_at 을 그 시각으로 덮어쓴다
--     (없으면 넣는다). 사용자에게 나가는 가이드 게시본은 admin-api 게시만 쓰므로 이 경로
--     하나로 빠짐없이 남는다.
--   - core-api: sitemap 의 가이드 주소 수정일(lastmod)로 읽기만 한다. 행이 없는 회차는 설정의
--     내용 기준일(yris.seo.content-epoch)을 쓴다 — 이 표가 생기기 전 게시분을 채워 넣지 않는다.
--
-- boundary_n 은 게시본 저장소의 경계 키와 같은 통산 회차 번호다(시즌을 이어 센 번호).
-- lang 은 API 경계 표기(ko·en)를 그대로 쓴다 — 게시본 저장소의 언어 키와 같다.
--
-- 허용 언어를 DB CHECK 로 막는다. 이 표를 쓰는 쪽이 admin-api 하나라 core-api 앱 열거형이
-- 쓰기 경로에 없다 — DB 가 유일한 검사다.
--
-- 작품을 지우면 게시 시각도 함께 지운다(ON DELETE CASCADE). 작품 없이는 쓸 데가 없는 부가
-- 기록이라 작품 삭제를 막을 까닭이 없다 — 가이드 요청·블록 노출 구성과 같다.
--
-- 권한: admin-api(역할 admin_api)가 SELECT·INSERT·UPDATE 한다. 역할이 없는 로컬·테스트
--   DB 에서는 건너뛴다.
--
-- 되돌림 SQL: db/rollback/V30__rollback.sql
-- ---------------------------------------------------------------------------

CREATE TABLE guide_publication
(
    anime_id     BIGINT                   NOT NULL REFERENCES anime (id) ON DELETE CASCADE,
    boundary_n   INTEGER                  NOT NULL,
    lang         VARCHAR(2)               NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (anime_id, boundary_n, lang),
    CONSTRAINT ck_guide_publication_boundary CHECK (boundary_n > 0),
    CONSTRAINT ck_guide_publication_lang CHECK (lang IN ('ko', 'en'))
);

COMMENT ON TABLE guide_publication IS '가이드 게시 시각 — (작품, 통산 회차, 언어) 한 행, 마지막 게시만 남는다';
COMMENT ON COLUMN guide_publication.boundary_n IS '통산 회차 번호 — 게시본 저장소의 경계 키와 같다';
COMMENT ON COLUMN guide_publication.published_at IS '그 회차·언어 가이드의 블록을 마지막으로 게시한 시각';

-- 어드민 서버의 게시 시각 쓰기 권한. 역할이 없는 로컬·테스트에서는 건너뛴다.
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT, INSERT, UPDATE ON guide_publication TO admin_api;
    ELSE
        RAISE NOTICE 'role admin_api 가 없어 가이드 게시 시각 표 GRANT 를 건너뛴다';
    END IF;
END $$;
