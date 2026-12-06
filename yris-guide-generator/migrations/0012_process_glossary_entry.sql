-- 0012 · process 소유 · glossary_entry
-- 표시 고유명사 KO 표기. 소유·상세, 동작 =. v_glossary_queue
-- (contract 스키마 소유는)의 원천 — 8컬럼 계약(정렬 exposure_count DESC).
-- enum류는 TEXT+CHECK + 코드 레이어 검증 병행(공통 타입 규약).

CREATE TABLE IF NOT EXISTS glossary_entry (
    anime_id       BIGINT NOT NULL,            -- yris_core.anime PK 논리 참조(잠정 BIGINT — core 확정 종속)
    entity_id      TEXT NOT NULL,              -- 작품 네임스페이스 포함 slug(extract 민팅 규약 정합)
    surface_en     TEXT NOT NULL,              -- 원 표면 EN(EN-base 추출)
    -- 미확보 시 NULL = 음차 유지 fail-safe(임의 placeholder 금지).
    display_ko     TEXT,
    is_person      BOOLEAN NOT NULL,           -- 인물(3단 매칭)/비인물(용어 계층) 구분
    provenance     TEXT NOT NULL
                   CHECK (provenance IN ('exact-match', 'llm-generated')),  -- llm-generated = 검수 큐 트리거
    match_stage    TEXT NOT NULL
                   CHECK (match_stage IN ('exact-key', 'fuzzy', 'llm-judge', 'transliteration')),
    exposure_count INTEGER NOT NULL DEFAULT 0, -- 노출 빈도(검수 큐 정렬 키 DESC, MON-5)
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),

    -- 엔티티당 단일 엔트리(유일성) — display_ko 단일 확정, gate② 표기 일관성 입력.
    -- lang 축은 KO 단일(display_ko)이라 키에 불요(glossary_correct target = {entity_id, lang=ko}).
    PRIMARY KEY (anime_id, entity_id)
);

-- v_glossary_queue 정렬(노출 빈도순) + 위험 신호(llm-generated) 필터 조회.
CREATE INDEX IF NOT EXISTS glossary_entry_queue
    ON glossary_entry (anime_id, provenance, exposure_count DESC);
