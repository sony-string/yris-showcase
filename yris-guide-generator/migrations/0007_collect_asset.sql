-- 0007 · collect 소유 · asset
-- 게이팅 자산 — 회차 제목(전 회차 노출) + 캐릭터 이미지(S3 키 + reveal + provenance).
-- 이미지 바이트는 DB 비저장(S3 콘텐츠 이미지 버킷). 정체 노출형 의심 신호.

-- 회차 제목 자산 — 진행도 무관 전 회차 노출(명시적 예외, — 게이팅 예외라 reveal 없음).
-- 한글 제목은 글로서리 경로로 흡수(이 슬라이스는 흡수 지점까지).
CREATE TABLE IF NOT EXISTS asset_episode_title (
    anime_id            BIGINT NOT NULL,
    episode_ordinal     INTEGER NOT NULL,
    title_en            TEXT,
    title_ko            TEXT,
    provenance_source   TEXT NOT NULL,                   -- 'tmdb' | 'fandom'
    provenance_revision TEXT NOT NULL,
    exposure            TEXT NOT NULL DEFAULT 'all'
                        CHECK (exposure IN ('all')),     -- 전 회차 노출(게이팅 예외)

    PRIMARY KEY (anime_id, episode_ordinal)
);

-- 캐릭터 이미지 자산 — S3 키 + reveal 스탬프 + provenance만(바이트 DB 비저장).
CREATE TABLE IF NOT EXISTS asset_character_image (
    anime_id            BIGINT NOT NULL,
    entity_ref          TEXT NOT NULL,                   -- 캐릭터 엔티티 참조(작품 네임스페이스 slug 힌트)
    s3_key              TEXT,                            -- S3 키(미노출·토글 off·미적재면 NULL)
    reveal              TEXT NOT NULL
                        CHECK (reveal IN ('first_seen', 'inherit_realname')),  -- 기본 first_seen
    first_seen_ordinal  INTEGER,
    provenance_source   TEXT NOT NULL DEFAULT 'anilist',
    provenance_revision TEXT NOT NULL,
    identity_suspect    BOOLEAN NOT NULL DEFAULT false,  -- 정체 노출형 의심(alt_spoiler ∨ 가면↔본명 링크)
    state               TEXT NOT NULL
                        CHECK (state IN ('collected', 'suspected_identity', 'withheld', 'skipped')),

    PRIMARY KEY (anime_id, entity_ref)
);

-- 정체 노출형 의심 큐레이션 큐 조회(수동 큐레이션 — 가면 이미지 업로드/미노출 유지).
CREATE INDEX IF NOT EXISTS asset_character_image_suspect
    ON asset_character_image (anime_id, identity_suspect)
    WHERE identity_suspect = true;
