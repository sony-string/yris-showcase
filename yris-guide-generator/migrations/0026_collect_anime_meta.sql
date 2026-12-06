-- 0026 · collect 소유 · anime_meta
-- 작품·회차 메타 — 작품 타이틀 3종(AniList native/romaji/english) + KO(TMDB) ·
-- 회차명(en/ko) 영속 정본 · ko.wikipedia 로스터 진입점 해소 기록 · 교정 마커.
-- provenance는 `collected|manual` 2종이고 **수기(manual) 값은 재수집이 덮지 않는다**(
-- upsert가 provenance 축으로 보호. 회차명 en 교정분도 동일).
-- enum류는 TEXT+CHECK + 코드 레이어 검증 병행(공통 타입 규약).
--
-- ⚠️ KO 미확보 마커는 **영속 컬럼이 아니다** — 계약 표면 산출값 `title_ko IS NULL`이다
--    (`v_anime_meta.title_ko_missing`). 수기 입력 시 자동 해소돼 잔량 오보가
--    없다. 컬럼으로 영속하면 교정 후 마커가 남아 잔량을 부풀린다.
--
-- ⚠️ 물리 분해: 작품 축(1행/작품 — ARCH ERD `onboarding_config ||--o| anime_meta`)과 회차 축
--    (1행/회차)을 두 테이블로 나눈다(테이블 스키마 상세 = 구현 재량). 계약 뷰
--    `v_anime_meta`는 **작품 축을 회차 행에 조인한 것 + 작품 대표 행(episode_ordinal null)의 UNION**
--    이다 — 순수 UNION으로 짜면 회차 행의 작품 축 컬럼이 전부 NULL이 되어 `title_ko_missing`
--    (산출식 `title_ko IS NULL`, NOT NULL 계약)이 전 회차 행에서 참이 되고 MON-5 KO 미확보 잔량이
--    회차 수만큼 부풀어 오른다.
--
-- ⚠️ 회차명은 `asset_episode_title`(0007)과 물리적으로 겹친다. **정본은 이 테이블**이고(
--    — "회차 제목 기구현 영속의 정본 위치도 이 테이블로 확정") 0007 쪽은 수집 단계 잔존물이다.
--    **이중 쓰기 금지** — 0007엔 수기 우선 축(`collected|manual`)이 없어 양쪽에 쓰면 계약 ④ 수기
--    교정이 이 테이블에만 반영돼 조용한 드리프트가 쌓인다. 0007 회차 제목 폐기는
--    `[미정 — 소비처 전환과 함께 확정, migrations/README.md]`.
--
-- ⚠️ `roster_resolution`의 **쓰기 주체는 process**다 — DDL 소유(이 슬라이스)와 분리되는
--    크로스 슬라이스 쓰기 접점.

-- 작품 축 — 타이틀 3종+KO·로스터 해소 기록·교정 마커.
CREATE TABLE IF NOT EXISTS anime_meta (
    anime_id            BIGINT PRIMARY KEY,          -- yris_core.anime PK 논리 참조(4항, 잠정 BIGINT)
    title_native        TEXT,                        -- AniList title.native(일어 원제 — 진입점 후보 제외)
    title_romaji        TEXT,                        -- AniList title.romaji(진입점 후보 2순위)
    title_english       TEXT,                        -- AniList title.english(진입점 후보 3순위)
    title_ko            TEXT,                        -- TMDB ko-KR 작품명(NULL = 미확보, 진입점 후보 1순위)
    title_ko_provenance TEXT
                        CHECK (title_ko_provenance IN ('collected', 'manual')),
    -- 로스터 진입점 해소 기록(어느 후보(KO/romaji/english)로 어느 문서명이 해소됐나 — 진단·재현용).
    roster_resolution   JSONB,

    -- 교정 마커: 쓰기 = 쓰기 계약 ④(즉시 UPDATE 시 기록) · 감지 = 증분 잡 ·
    -- **소화 완료 시 process가 NULL로 클리어**(영구 재감지 방지). 작품 축의 교정 대상은 title_ko뿐이다
    -- (계약 ④ field enum 중 작품 축 값 — 나머지 둘은 회차 축).
    correction_field    TEXT CHECK (correction_field IN ('title_ko')),
    correction_state    TEXT CHECK (correction_state IN ('pending')),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),

    -- 마커 두 컬럼은 함께 존재하거나 함께 비어 있다(클리어 = 둘 다 NULL).
    CONSTRAINT anime_meta_correction_marker_ck CHECK (
        (correction_field IS NULL) = (correction_state IS NULL)
    ),
    -- provenance 없는 값 = 재수집 upsert가 수기 여부를 판별할 수 없어 보호가 뚫린다.
    CONSTRAINT anime_meta_title_ko_provenance_ck CHECK (
        (title_ko IS NULL) = (title_ko_provenance IS NULL)
    )
);

-- 교정 마커 감지(증분 잡 — 미소화 마커 보유 작품 산출).
CREATE INDEX IF NOT EXISTS anime_meta_correction_pending
    ON anime_meta (anime_id)
    WHERE correction_state IS NOT NULL;

-- 회차 축 — 회차명 en/ko(양 축 각각 provenance 보유)·교정 마커.
-- 회차 식별은 `episode_axis`와 같은 논리 참조(anime_id + 통산 회차, 코드 스탬프).
CREATE TABLE IF NOT EXISTS anime_meta_episode (
    anime_id                    BIGINT NOT NULL,
    episode_ordinal             INTEGER NOT NULL,
    episode_title_en            TEXT,
    episode_title_en_provenance TEXT
                                CHECK (episode_title_en_provenance IN ('collected', 'manual')),
    episode_title_ko            TEXT,                -- NULL = KO 회차명 미확보(수기 입력 대상)
    episode_title_ko_provenance TEXT
                                CHECK (episode_title_ko_provenance IN ('collected', 'manual')),

    correction_field            TEXT
                                CHECK (correction_field IN ('episode_title_en', 'episode_title_ko')),
    correction_state            TEXT CHECK (correction_state IN ('pending')),
    updated_at                  TIMESTAMPTZ NOT NULL DEFAULT now(),

    PRIMARY KEY (anime_id, episode_ordinal),

    CONSTRAINT anime_meta_episode_correction_marker_ck CHECK (
        (correction_field IS NULL) = (correction_state IS NULL)
    ),
    CONSTRAINT anime_meta_episode_title_en_provenance_ck CHECK (
        (episode_title_en IS NULL) = (episode_title_en_provenance IS NULL)
    ),
    CONSTRAINT anime_meta_episode_title_ko_provenance_ck CHECK (
        (episode_title_ko IS NULL) = (episode_title_ko_provenance IS NULL)
    )
);

-- 교정 마커 감지(증분 잡 — 회차 축 미소화 마커).
CREATE INDEX IF NOT EXISTS anime_meta_episode_correction_pending
    ON anime_meta_episode (anime_id, episode_ordinal)
    WHERE correction_state IS NOT NULL;
