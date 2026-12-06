-- 0010_extract_delta — delta 버전 체인·사실·활성 포인터(소유).-1(델타는 추가 전용·과거 불변).
-- append-only: 재추출 = 새 버전 append + 활성 포인터 전환. 과거 버전 내용 불변(wipe-and-rebuild 금지).
-- 과거 행 UPDATE/DELETE는 권한(운영 배포 REVOKE)으로 거부 + 아래 트리거로 스키마 수준 이중 방어.
-- 회차 스탬프·max_episode_touched는 코드 스탬프(LLM 출력 회차 숫자 유입 경로 없음).

CREATE TABLE IF NOT EXISTS delta_version (
    delta_version_id     BIGSERIAL PRIMARY KEY,
    anime_id             BIGINT NOT NULL,
    episode_ordinal      INTEGER NOT NULL,        -- 통산 회차(코드 스탬프)
    block                TEXT NOT NULL,           -- 가이드 10블록 enum
    lane                 TEXT NOT NULL,           -- canon|filler(소속 회차 스탬프 상속)
    filler_arc_id        TEXT,
    version              INTEGER NOT NULL,        -- 체인 내 1-기반 append 번호(불변)
    max_episode_touched  INTEGER NOT NULL,        -- 스포일러 경계(코드 스탬프)
    provenance           TEXT NOT NULL DEFAULT 'extracted',
    reasoning_citations  JSONB NOT NULL DEFAULT '[]',  -- 라인 번호 앵커만(원문 없음)
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (anime_id, episode_ordinal, block, version),
    CONSTRAINT delta_block_ck CHECK (block IN (
        'episode-summary', 'character-graph', 'season-summary', 'clue-board', 'timeline',
        'music-releases', 'world-memo', 'battle-record', 'deduction-board', 'ability-table'
    )),
    CONSTRAINT delta_lane_ck CHECK (lane IN ('canon', 'filler')),
    CONSTRAINT delta_provenance_ck CHECK (provenance IN (
        'extracted', 'enriched-auto', 'enriched-manual', 'corrected'
    )),
    CONSTRAINT delta_max_touched_ck CHECK (max_episode_touched >= episode_ordinal)
);

CREATE INDEX IF NOT EXISTS delta_version_chain_idx
    ON delta_version (anime_id, episode_ordinal, block);

-- delta 사실 — 버전에 속함. fold_key는 레지스트리 경유 민팅(모든 fold 키는 레지스트리 경유). 인용은 라인 번호만(원문 비저장).
CREATE TABLE IF NOT EXISTS delta_fact (
    delta_fact_id     BIGSERIAL PRIMARY KEY,
    delta_version_id  BIGINT NOT NULL REFERENCES delta_version (delta_version_id),
    fold_key          TEXT NOT NULL,             -- 레지스트리 경유(모든 fold 키는 레지스트리 경유) — 무상태 민팅 0
    kind              TEXT NOT NULL,             -- new|strengthen|dissipate(신규/강화/소멸)
    payload           JSONB NOT NULL DEFAULT '{}',  -- 블록 어휘(view 저작 금지 — delta ≠ view)
    citations         JSONB NOT NULL DEFAULT '[]',  -- 라인 번호 앵커만(원문 없음)
    CONSTRAINT delta_fact_kind_ck CHECK (kind IN ('new', 'strengthen', 'dissipate'))
);

CREATE INDEX IF NOT EXISTS delta_fact_version_idx ON delta_fact (delta_version_id);
CREATE INDEX IF NOT EXISTS delta_fact_fold_key_idx ON delta_fact (fold_key);

-- 활성 포인터 — 버전 체인당 정확히 1(1). fold는 활성 버전만 읽는다.
-- 포인터 전환은 append-only 위반이 아니다(불변 = delta_version/delta_fact 내용, 포인터는 별개 테이블).
CREATE TABLE IF NOT EXISTS delta_active_pointer (
    anime_id         BIGINT NOT NULL,
    episode_ordinal  INTEGER NOT NULL,
    block            TEXT NOT NULL,
    active_version   INTEGER NOT NULL,
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (anime_id, episode_ordinal, block)
);

-- append-only 스키마 강제(델타는 추가 전용·과거 불변) — 과거 delta_version/delta_fact 행 UPDATE/DELETE 거부.
CREATE OR REPLACE FUNCTION delta_reject_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'delta는 append-only(P2) — 재추출은 새 버전 append + 활성 포인터 전환이다';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS delta_version_append_only ON delta_version;
CREATE TRIGGER delta_version_append_only
    BEFORE UPDATE OR DELETE ON delta_version
    FOR EACH ROW EXECUTE FUNCTION delta_reject_mutation();

DROP TRIGGER IF EXISTS delta_fact_append_only ON delta_fact;
CREATE TRIGGER delta_fact_append_only
    BEFORE UPDATE OR DELETE ON delta_fact
    FOR EACH ROW EXECUTE FUNCTION delta_reject_mutation();
