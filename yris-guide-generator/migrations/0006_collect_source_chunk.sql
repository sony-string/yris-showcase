-- 0006 · collect 소유 · source_chunk
-- 살균된 줄거리 청크(줄번호 앵커). **원문 비저장**(자막·산문 원문 미포함, ⓐ).
-- **비버전 최신본**(spec 택일 — append-only는 delta에만). 원본 리비전 변경 회차만 덮어쓰기 +
-- 재추출 표시, 무변경은 멱등 스킵(content-addressed by (anime_id, episode_ordinal, source_revision) — 멱등·내용 주소 식별자).

CREATE TABLE IF NOT EXISTS source_chunk (
    anime_id            BIGINT NOT NULL,
    episode_ordinal     INTEGER NOT NULL,
    source_revision     TEXT NOT NULL,                   -- 원본 리비전(변경 감지 — 멱등 키의 축)
    sanitized_text      TEXT NOT NULL,                   -- 살균 산출(원문 아님 — 미래 참조 문장 드롭됨)
    anchors             JSONB NOT NULL DEFAULT '[]'::jsonb,   -- 생존 문장 줄번호 앵커(인용 근거)
    dropped_markers     JSONB NOT NULL DEFAULT '[]'::jsonb,   -- 드롭 사유 마커(조용한 드롭 금지)
    provenance_source   TEXT NOT NULL DEFAULT 'fandom',
    needs_reextract     BOOLEAN NOT NULL DEFAULT false,  -- 리비전 변경 덮어쓰기 → 하류 재추출 대상 표시

    -- 비버전 최신본 — (anime_id, episode_ordinal)당 1행(리비전은 컬럼, 버전 체인 아님).
    PRIMARY KEY (anime_id, episode_ordinal)
);

-- 재추출 대상 조회(리비전 변경 회차).
CREATE INDEX IF NOT EXISTS source_chunk_reextract
    ON source_chunk (anime_id, needs_reextract)
    WHERE needs_reextract = true;
