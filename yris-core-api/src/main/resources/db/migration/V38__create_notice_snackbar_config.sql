-- ---------------------------------------------------------------------------
-- notice_snackbar_config — 설문 공지 스낵바 (core-web #237)
--
-- 서비스 전체 한 행(id = 1). 사용자 웹·같이보기 확장 화면 아래에 띄우는 공지 한 줄과 이동 주소, 켜기/끄기 스위치.
--   - 문구는 한국어 한 칸만 둔다 — 영어 화면도 같은 문구를 보인다.
--   - 모두(비회원 포함)에게 보인다. 표시 기간은 없고 스위치로만 켜고 끈다.
--   - 켜짐이고 문구·주소가 둘 다 비어 있지 않을 때만 보인다(core-api 가 조회 때 판정).
--   - content_updated_at: 문구나 주소가 실제로 바뀐 저장에서만 now(). 켜기/끄기는 바꾸지 않는다.
--     사용자가 닫으면 화면은 (id, content_updated_at) 을 기억해, 문구나 주소가 바뀔 때까지 다시 띄우지 않는다.
--   - updated_at: 모든 저장에서 now().
--   - 문구 200자 · 주소 2048자는 서버 안전 상한이다(화면 글자 수 제한은 없다).
--   - 첫 배포는 꺼짐 · 빈 문구 · 빈 주소 — 아래 시드가 넣는다. 기존 기능에는 영향이 없다.
--
-- 쓰는 쪽은 admin-api(GET·PUT /v1/notice-snackbar, PUT /v1/notice-snackbar/enabled),
-- 읽는 쪽은 core-api(GET /v1/notice-snackbar).
--
-- 권한: admin-api(역할 admin_api)가 읽고 고친다(행 추가·삭제는 없다). 역할이 없는 로컬·테스트 DB 에서는 건너뛴다.
--
-- 되돌림 SQL: db/rollback/V38__rollback.sql
-- ---------------------------------------------------------------------------

CREATE TABLE notice_snackbar_config
(
    id                 SMALLINT PRIMARY KEY,
    enabled            BOOLEAN                  NOT NULL DEFAULT FALSE,
    message            TEXT                     NOT NULL DEFAULT '',
    url                TEXT                     NOT NULL DEFAULT '',
    content_updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    updated_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    CONSTRAINT ck_notice_snackbar_config_single CHECK (id = 1),
    CONSTRAINT ck_notice_snackbar_config_message_len CHECK (char_length(message) <= 200),
    CONSTRAINT ck_notice_snackbar_config_url_len CHECK (char_length(url) <= 2048)
);

COMMENT ON TABLE notice_snackbar_config IS '설문 공지 스낵바 — 서비스 전체 한 행(문구·이동 주소·스위치)';
COMMENT ON COLUMN notice_snackbar_config.enabled IS '켜면 문구·주소가 둘 다 있을 때 사용자 웹·같이보기 확장에 보인다';
COMMENT ON COLUMN notice_snackbar_config.message IS '공지 문구(한국어 한 칸, 200자 이하)';
COMMENT ON COLUMN notice_snackbar_config.url IS '「참여하기」 이동 주소(http·https 절대 주소, 2048자 이하)';
COMMENT ON COLUMN notice_snackbar_config.content_updated_at IS '문구나 주소가 실제로 바뀐 시각 — 켜기/끄기는 안 바꾼다. 화면 닫힘 기억 키';

INSERT INTO notice_snackbar_config (id) VALUES (1);

-- 어드민 서버의 읽기·고치기 권한. 역할이 없는 로컬·테스트에서는 건너뛴다.
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT, UPDATE ON notice_snackbar_config TO admin_api;
    ELSE
        RAISE NOTICE 'role admin_api 가 없어 공지 스낵바 표 GRANT 를 건너뛴다';
    END IF;
END $$;
