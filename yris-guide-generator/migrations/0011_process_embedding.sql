-- 0011 · process 소유 · embedding
-- pgvector — delta 청크 + compacted memory(recap), as-of-N 메타(통산화). 소유·상세,
-- 동작 =. enum류는 TEXT+CHECK + 코드 레이어 검증 병행(공통 타입 규약).

CREATE EXTENSION IF NOT EXISTS vector;  -- (PostgreSQL + pgvector, 별도 벡터 DB 없음)

CREATE TABLE IF NOT EXISTS embedding (
    chunk_key            TEXT PRIMARY KEY,       -- content-addressed(멱등 — 이미 있으면 건너뜀)
    anime_id             BIGINT NOT NULL,        -- yris_core.anime PK 논리 참조(잠정 BIGINT)
    source_kind          TEXT NOT NULL
                         CHECK (source_kind IN ('delta', 'compacted-memory')),
    source_id            TEXT NOT NULL,          -- delta_id 또는 recap summary_key
    -- as-of-N 게이트 축(통산화 — 검색 시 max_episode_touched ≤ N 청크만, 코드 스탬프).
    max_episode_touched  INTEGER NOT NULL,
    ordinal              INTEGER NOT NULL DEFAULT 0,  -- 상한 초과 분할 인덱스(0-base)
    chunk_text           TEXT NOT NULL,          -- 살균된 프로즈(원문 자막 비저장 — delta 유래)
    model                TEXT NOT NULL,          -- 임베딩 모델 정체성(잡 설정 주입, 재물질화 해시 성분)
    dimension            INTEGER NOT NULL,       -- 벡터 차원(잡 설정 주입 — gemini-embedding-001=3072)
    -- ⚠️ 차원은 잡 설정 주입값과 일치해야 한다(코드 기본값 금지). 3072은 잠정값.
    embedding            vector(3072),           -- 🔴 실측 확정 시 차원 정합(교차 확인)
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- as-of-N 게이트·커버리지 조회(작품 기준 미래 청크 원천 차단).
CREATE INDEX IF NOT EXISTS embedding_anime_asof
    ON embedding (anime_id, max_episode_touched);

CREATE INDEX IF NOT EXISTS embedding_anime_source
    ON embedding (anime_id, source_id);

-- ⚠️ ANN 인덱스(hnsw/ivfflat) 미생성 — 표준 pgvector 인덱스는 2000차원 상한이라 vector(3072)를
-- 직접 인덱싱 못 한다(교차 확인 flag). 전략(halfvec(3072) 캐스트 인덱스 vs 차원 축소)은 관련도
-- 소비자·운영과 합동 확정 — 판단 지점(보고 사항). 그때까지 결정적 as-of-N + 순차 유사도.
