-- 0003 · collect 소유 · episode_axis
-- 파이프라인 가공 축(회차 목록 정본은 yris_core.episode, 여기는 사본 아님).
-- 회차축 3튜플 정규화(회차 좌표는 코드 스탬프) · canon|filler+filler_arc_id 스탬프 · 축 제외 목록 · 타 소스 매핑 ·
-- 회차별 수집 상태. 회차 식별은 yris_core.episode 논리 참조(anime_id + episode_ordinal).
-- enum류는 TEXT+CHECK + 코드 레이어 검증 병행(공통 타입 규약).
--
-- ⚠️ 3튜플 중 yris_core.episode 속성 vs 파이프라인 가공의 정확한 필드 분담은
--    [미정 — data-model.md 합동 확정, 이연]. 현행 spec대로 파이프라인 축에 3튜플 전부 보유.
-- ⚠️ season/in_season_no NULL 허용: 인접 단조성 보간 불가 → 온보딩 설정 폴백 큐 회차(ordinal은 확정).

CREATE TABLE IF NOT EXISTS episode_axis (
    anime_id            BIGINT NOT NULL,                 -- yris_core.anime PK 논리 참조(4항, 잠정 BIGINT)
    episode_ordinal     INTEGER NOT NULL,                -- 통산(방영 번호 = 우리 회차번호) · 멱등 키 축
    season              INTEGER,                         -- 렌더된 pageprops season(NULL = 폴백 큐)
    in_season_no        INTEGER,                         -- 시즌 내 오름차순 순위(NULL = 시즌 미확정)
    title               TEXT,
    air_date            DATE,                            -- 인포박스 방영일(TMDB 매핑 키 — 제목/방영일 매칭 ⓔ)

    classification      TEXT NOT NULL DEFAULT 'canon'
                        CHECK (classification IN ('canon', 'filler')),  -- 필러 스탬프(delta 상속)
    filler_arc_id       TEXT,                            -- 필러 구간 id(연속 필러 회차 묶음)

    source_id           TEXT NOT NULL DEFAULT 'fandom',  -- 축 권위 소스(계약 ⓔ — Fandom 단일)
    source_revision     TEXT NOT NULL,                   -- 페이지 리비전(멱등 키의 축)

    -- 회차별 수집 상태(재수집 워크리스트가 결정적으로 산출).
    collection_status   TEXT NOT NULL DEFAULT 'pending'
                        CHECK (collection_status IN ('pending', 'collecting', 'success', 'failed', 'empty_plot')),

    season_fallback     BOOLEAN NOT NULL DEFAULT false,  -- 시즌 보간 불가 → 온보딩 설정 폴백 큐

    PRIMARY KEY (anime_id, episode_ordinal)
);

-- 시즌·통산 조회(살균 3튜플 환산·게이팅).
CREATE INDEX IF NOT EXISTS episode_axis_season
    ON episode_axis (anime_id, season, in_season_no);

-- 재수집 워크리스트(failed·empty_plot 회차).
CREATE INDEX IF NOT EXISTS episode_axis_collection_status
    ON episode_axis (anime_id, collection_status);

-- 축 제외 목록(정수 방영 번호 부재 — 무번호 총집편·OVA·소수 번호).
-- 축 오염 차단 + 진단(왜 제외됐는지). episode_ordinal 없음(축 밖).
CREATE TABLE IF NOT EXISTS episode_axis_exclusion (
    anime_id            BIGINT NOT NULL,
    title               TEXT NOT NULL,
    raw_number          TEXT,                            -- 파싱한 방영 번호 문자열(소수 '13.5' 등)
    reason              TEXT NOT NULL
                        CHECK (reason IN ('no_number', 'decimal')),

    PRIMARY KEY (anime_id, title)
);

-- 타 소스 회차 매핑 테이블(TMDB 등 → Fandom 통산화 결합 — 계약 ⓔ, 매핑 불가는 수동 교정 큐).
CREATE TABLE IF NOT EXISTS episode_source_mapping (
    anime_id            BIGINT NOT NULL,
    source_id           TEXT NOT NULL,                   -- 'tmdb' 등(Fandom 아님 — 매핑 경유)
    episode_ordinal     INTEGER,                         -- 결합된 Fandom 통산(NULL = 매핑 불가·교정 큐)
    source_key          TEXT NOT NULL,                   -- 소스측 식별(제목/시즌·번호 매칭 키)
    provenance          TEXT NOT NULL DEFAULT 'auto'
                        CHECK (provenance IN ('auto', 'manual')),  -- manual = 수동 교정 반영

    PRIMARY KEY (anime_id, source_id, source_key)
);
