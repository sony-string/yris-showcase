-- 0014 · process 소유 · reading_summary
-- 시즌요약 롤링(시즌 유닛)·recap(아크·K화)·블록요약(compaction). 소유·상세,
-- 동작 =. provenance(원본 delta id)로 재추출·재임베딩 후 낡음 감지.
-- enum류는 TEXT+CHECK + 코드 레이어 검증 병행(공통 타입 규약).

CREATE TABLE IF NOT EXISTS reading_summary (
    summary_key       TEXT PRIMARY KEY,        -- content-addressed
    anime_id          BIGINT NOT NULL,         -- yris_core.anime PK 논리 참조(잠정 BIGINT)
    kind              TEXT NOT NULL
                      CHECK (kind IN ('season-summary', 'recap', 'block-summary')),
    unit_id           TEXT NOT NULL,           -- 시즌 id / 아크·K화 창 id / 뷰 키
    boundary_n        INTEGER NOT NULL,        -- reveal=N(이 요약이 ≤N만 반영, 통산화)
    summary_text      TEXT NOT NULL,           -- 게이트 통과 요약(누출 시 폐기 — 이 테이블에 미기록)
    -- provenance(원본 delta id 집합) — 스테일 감지 축(활성 포인터 밖이면 재생성).
    source_delta_ids  TEXT[] NOT NULL DEFAULT '{}',
    version           TEXT NOT NULL,           -- 콘텐츠 해시(물질화 입력 해시 성분 — 재물질화 트리거)
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 종류·유닛·경계별 조회(요약 유닛 최신 판정·블록요약 뷰 참조).
CREATE INDEX IF NOT EXISTS reading_summary_anime_kind
    ON reading_summary (anime_id, kind, boundary_n);
