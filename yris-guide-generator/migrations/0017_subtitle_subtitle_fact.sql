-- 0017 · subtitle 소유 · subtitle_fact
-- derive 파생 회차 사실(원문 비저장, 파생분만). (회차×트랙) content-addressed,
-- 재파생 = 새 버전 append + 활성 포인터(델타는 추가 전용·과거 불변). 회차·max_episode_touched = 코드 스탬프만(회차 좌표는 코드 스탬프).
-- 컬럼 상세 = 이 슬라이스 재량. enum류 TEXT+CHECK + 코드 검증 병행(전역 확정).

CREATE TABLE IF NOT EXISTS subtitle_fact (
    fact_id             UUID PRIMARY KEY,
    anime_id            BIGINT NOT NULL,                 -- yris_core.anime 논리 참조(4항)
    episode_ordinal     INTEGER NOT NULL,                -- 통산화 코드 스탬프(LLM 숫자 미사용)
    track               TEXT NOT NULL
                        CHECK (track IN ('sdh', 'cc', 'plain')),   -- 사용 트랙 provenance
    fact_type           TEXT NOT NULL
                        CHECK (fact_type IN ('event', 'name_reveal', 'death')),
    content             TEXT NOT NULL,                   -- 파생 사실(원문 아님 — 저장 가능)
    max_episode_touched INTEGER NOT NULL,                -- 코드 스탬프(회차 좌표는 코드 스탬프)
    version_hash        TEXT NOT NULL,                   -- content-addressed(회차×트랙×내용 — 멱등)
    -- 줄 번호 앵커(영속 앵커 — 원문 없이도 "몇 번 라인 근거" 감사 가능).
    line_anchors        INTEGER[] NOT NULL DEFAULT '{}',
    grounded            BOOLEAN NOT NULL DEFAULT true,   -- 라인 인용 실재(부재/불일치 = 격리)
    is_active           BOOLEAN NOT NULL DEFAULT true,   -- 활성 포인터(재파생 시 구버전 false)
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 활성 버전 사실 조회(정합 reveal 교정·이름 정책 입력) + forward-bleed 미래 증거 조회.
CREATE INDEX IF NOT EXISTS subtitle_fact_active
    ON subtitle_fact (anime_id, episode_ordinal, is_active);

-- 멱등 스킵(content-addressed 버전 존재 검사).
CREATE INDEX IF NOT EXISTS subtitle_fact_version
    ON subtitle_fact (anime_id, episode_ordinal, track, version_hash);
