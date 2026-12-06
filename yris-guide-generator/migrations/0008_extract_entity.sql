-- 0008_extract_entity — entity 테이블(소유).-5.
-- 작품 네임스페이스 포함 id(1) · 기원 레인 · 격리 ID · 정합 병합 링크.
-- enum류(kind·origin_lane)는 TEXT + CHECK + 코드 레이어 검증 병행(migrations/README 규약).

CREATE TABLE IF NOT EXISTS entity (
    entity_id             TEXT PRIMARY KEY,          -- {anime_id}:{kind}:{slug} 또는 :iso:{hash}
    anime_id              BIGINT NOT NULL,           -- 어드민 발급 anime PK 논리 참조(4, 사본 아님)
    kind                  TEXT NOT NULL,             -- character|ability|battle|clue|setting
    origin_lane           TEXT NOT NULL,             -- canon|filler(첫 등장 회차 스탬프 파생)
    origin_filler_arc_id  TEXT,                      -- 필러 기원 구간 id(NULL = 캐논 기원)
    isolated              BOOLEAN NOT NULL DEFAULT FALSE,  -- 격리 ID 여부(정합 병합 후보)
    merged_into           TEXT REFERENCES entity (entity_id),  -- 정합 병합 대상(NULL = 활성)
    CONSTRAINT entity_kind_ck
        CHECK (kind IN ('character', 'ability', 'battle', 'clue', 'setting')),
    CONSTRAINT entity_origin_lane_ck
        CHECK (origin_lane IN ('canon', 'filler')),
    -- 작품 네임스페이스 불변식(5) — entity_id의 첫 세그먼트가 anime_id.
    CONSTRAINT entity_namespace_ck
        CHECK (split_part(entity_id, ':', 1) = anime_id::text)
);

CREATE INDEX IF NOT EXISTS entity_anime_idx ON entity (anime_id);
CREATE INDEX IF NOT EXISTS entity_anime_kind_idx ON entity (anime_id, kind);
