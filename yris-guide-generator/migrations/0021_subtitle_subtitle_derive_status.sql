-- 0021 · subtitle 소유 · subtitle_derive_status
-- 회차별 derive 결과 = 관측 상태 마커 ①(조용한 성공 0). ②′ 종료 조건·강등률 모수의 원천.
-- 무자막 폴백·하한 미달 강등·전체 실패 격리를 마커로 남긴다. subtitle_fact(개별 사실)와 다른 grain.
-- ⚠️ 미열거 — subtitle 슬라이스 소유로 추가(구현 재량, 오케스트레이터
--    승인 2026-07-22 · 후속 등재 안건). subtitle_fact와 함께 derive 산출의 상태 축.

CREATE TABLE IF NOT EXISTS subtitle_derive_status (
    anime_id              BIGINT NOT NULL,
    episode_ordinal       INTEGER NOT NULL,                -- 통산화 코드 스탬프(회차 좌표는 코드 스탬프)
    status                TEXT NOT NULL
                          CHECK (status IN ('ok', 'fallback', 'downgraded', 'isolated')),
    fact_count            INTEGER NOT NULL DEFAULT 0,
    recall_floor          INTEGER NOT NULL,                -- 판정 시 하한(감사 — 값은 config 주입)
    track                 TEXT
                          CHECK (track IS NULL OR track IN ('sdh', 'cc', 'plain')),
    retry_count           INTEGER NOT NULL DEFAULT 0,
    is_fallback           BOOLEAN NOT NULL DEFAULT false,  -- 무자막 Fandom-only 폴백
    is_downgraded         BOOLEAN NOT NULL DEFAULT false,  -- 하한 미달 K회 후 강등
    isolated              BOOLEAN NOT NULL DEFAULT false,  -- 전체 실패 격리
    is_buffer             BOOLEAN NOT NULL DEFAULT false,  -- 버퍼 회차(종료·강등률 모수 제외)
    sentinel_names_masked BOOLEAN NOT NULL DEFAULT false,  -- 폴백 시 이름 보수적 sentinel(전 회차 마스킹)
    marker                TEXT NOT NULL DEFAULT '',        -- 마커 사유(마스킹 진단 — 원문 금지)
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT now(),

    PRIMARY KEY (anime_id, episode_ordinal)
);

-- 강등률 모수·미완 잔량 집계(MON-4 — 버퍼 제외는 조회측).
CREATE INDEX IF NOT EXISTS subtitle_derive_status_by_anime
    ON subtitle_derive_status (anime_id, status);
