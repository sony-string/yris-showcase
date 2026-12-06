-- ---------------------------------------------------------------------------
-- main_banner · main_banner_placement · main_banner_config — 메인 공지 배너 (FDH-391)
--
-- main_banner: 배너 한 행.
--   - kind 'COWATCH_TOP' = 같이보기 1위 방. 내용은 웹이 같이보기 로비에서 채우고, 운영자는 칸에 넣고 빼기만 한다.
--     한 행만 있다(부분 유일 인덱스) — 아래 시드가 넣는다.
--   - kind 'IMAGE' = 사진 배너. PC 사진(5:2)·모바일 사진(4:3)·링크는 필수, 제목·설명·CTA 문구는 언어마다 선택.
--   - 한 배너가 한국어·영어 문구를 함께 갖는다(_ko·_en 열). 어느 쪽을 보일지는 core-api가 요청의 언어권으로 고른다.
--     문구 열이 언어 둘로 고정이라 번역 표를 두지 않는다.
--   - 게시 기간: starts_at(즉시 시작이면 저장 시각) ~ ends_at(NULL = 종료 없음). 상태는 저장하지 않고 조회 때 계산한다.
-- main_banner_placement: 칸(언어권 × 기기)마다 배너 순서. 같은 배너가 여러 칸에 들 수 있다.
--   순서 저장은 칸을 통째로 지우고 다시 넣는다(admin-api) — position 유일 제약은 즉시 검사로 충분하다.
--   배너를 지우면 배치도 함께 지운다(ON DELETE CASCADE).
-- main_banner_config: 서비스 전체 한 행. spotlight_on 이 켜져 있으면 메인 맨 위가 배너 대신 기존
--   「지금 가장 많이 보는 방」 섹션이다. 첫 배포는 켬 — 운영자가 배너를 채운 뒤 끈다.
--
-- 쓰는 쪽은 admin-api, 읽는 쪽은 core-api(GET /v1/main-banners).
--
-- 권한: admin-api(역할 admin_api)가 세 표를 읽고 쓴다. 역할이 없는 로컬·테스트 DB 에서는 건너뛴다.
--
-- 되돌림 SQL: db/rollback/V31__rollback.sql
-- ---------------------------------------------------------------------------

CREATE TABLE main_banner
(
    id              BIGSERIAL PRIMARY KEY,
    kind            VARCHAR(16)              NOT NULL,
    image_pc_asset_key     TEXT,
    image_mobile_asset_key TEXT,
    link_url        TEXT,
    title_ko        TEXT,
    description_ko  TEXT,
    cta_label_ko    TEXT,
    title_en        TEXT,
    description_en  TEXT,
    cta_label_en    TEXT,
    starts_at       TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    ends_at         TIMESTAMP WITH TIME ZONE,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    CONSTRAINT ck_main_banner_kind CHECK (kind IN ('COWATCH_TOP', 'IMAGE')),
    CONSTRAINT ck_main_banner_image_required
        CHECK (kind = 'COWATCH_TOP'
            OR (image_pc_asset_key IS NOT NULL AND image_mobile_asset_key IS NOT NULL AND link_url IS NOT NULL)),
    CONSTRAINT ck_main_banner_period CHECK (ends_at IS NULL OR ends_at > starts_at)
);

CREATE UNIQUE INDEX ux_main_banner_cowatch_top ON main_banner (kind) WHERE kind = 'COWATCH_TOP';

COMMENT ON TABLE main_banner IS '메인 공지 배너 — 같이보기 1위 방(한 행) · 사진 배너';
COMMENT ON COLUMN main_banner.image_pc_asset_key IS 'PC 사진(5:2) — PC 기기에 보인다';
COMMENT ON COLUMN main_banner.image_mobile_asset_key IS '모바일 사진(4:3) — 모바일·태블릿 기기에 보인다';
COMMENT ON COLUMN main_banner.starts_at IS '게시 시작 — 즉시 시작이면 저장 시각';
COMMENT ON COLUMN main_banner.ends_at IS '게시 종료 — NULL 이면 운영자가 내릴 때까지';

CREATE TABLE main_banner_placement
(
    lang      VARCHAR(2) NOT NULL,
    device    VARCHAR(6) NOT NULL,
    banner_id BIGINT     NOT NULL REFERENCES main_banner (id) ON DELETE CASCADE,
    position  INTEGER    NOT NULL,
    PRIMARY KEY (lang, device, banner_id),
    CONSTRAINT uq_main_banner_placement_position UNIQUE (lang, device, position),
    CONSTRAINT ck_main_banner_placement_lang CHECK (lang IN ('ko', 'en')),
    CONSTRAINT ck_main_banner_placement_device CHECK (device IN ('pc', 'mobile')),
    CONSTRAINT ck_main_banner_placement_position CHECK (position >= 1)
);

COMMENT ON TABLE main_banner_placement IS '칸(언어 × 기기)마다 배너 순서';

CREATE TABLE main_banner_config
(
    id           SMALLINT PRIMARY KEY,
    spotlight_on BOOLEAN                  NOT NULL,
    updated_at   TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    CONSTRAINT ck_main_banner_config_single CHECK (id = 1)
);

COMMENT ON COLUMN main_banner_config.spotlight_on IS '켜면 메인 맨 위가 배너 대신 「지금 가장 많이 보는 방」 섹션';

INSERT INTO main_banner (kind, starts_at) VALUES ('COWATCH_TOP', TIMESTAMP WITH TIME ZONE '2000-01-01 00:00:00+00');
INSERT INTO main_banner_config (id, spotlight_on) VALUES (1, TRUE);

-- 어드민 서버의 배너·배치·스위치 쓰기 권한. 역할이 없는 로컬·테스트에서는 건너뛴다.
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON main_banner, main_banner_placement, main_banner_config TO admin_api;
        GRANT USAGE, SELECT ON SEQUENCE main_banner_id_seq TO admin_api;
    ELSE
        RAISE NOTICE 'role admin_api 가 없어 메인 배너 표 GRANT 를 건너뛴다';
    END IF;
END $$;
