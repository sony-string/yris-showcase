-- 0004 · collect 소유 · filler_list
-- 작품별 필러 목록 정본 — 2채널 신호·provenance(auto/manual)·어드민 큐 신호 3종.
-- 파이프라인은 이 확정 목록만 읽어 episode_axis에 canon|filler·filler_arc_id를 스탬프(delta 상속).
-- 캐논성 판정에 LLM·season 이상값 미사용(season 이상값 ≠ 필러 탐지기 — Ep780 season=18 정상).

CREATE TABLE IF NOT EXISTS filler_list (
    anime_id            BIGINT NOT NULL,
    episode_ordinal     INTEGER NOT NULL,
    classification      TEXT NOT NULL DEFAULT 'canon'
                        CHECK (classification IN ('canon', 'filler')),
    filler_arc_id       TEXT,                            -- 연속 필러 회차 묶음(canon이면 NULL)
    provenance          TEXT NOT NULL DEFAULT 'auto'
                        CHECK (provenance IN ('auto', 'manual')),  -- auto = 두 채널 일치 자동 확정

    -- 2채널 신호(대조 근거 — 어느 채널이 지목했는지).
    signal_category     BOOLEAN NOT NULL DEFAULT false,  -- 위키 필러類 카테고리(재귀 순회)
    signal_infobox      BOOLEAN NOT NULL DEFAULT false,  -- 회차 인포박스 원작-대응 파라미터 공백

    -- 어드민 큐(비차단) 신호 — NULL = 큐 아님(clean). 값 = 큐 사유.
    queue_signal        TEXT
                        CHECK (queue_signal IS NULL OR queue_signal IN ('channel_disagreement', 'airing_delay')),

    PRIMARY KEY (anime_id, episode_ordinal)
);

-- 어드민 큐 조회(비차단 — 사람이 MAL/AFL 대조 판정 대상).
CREATE INDEX IF NOT EXISTS filler_list_queue
    ON filler_list (anime_id, queue_signal)
    WHERE queue_signal IS NOT NULL;

-- 작품 필러 요약 마커 — 양 채널 무신호 시 '필러 없음' 자동 확정(조용한 무판정 금지).
CREATE TABLE IF NOT EXISTS filler_summary (
    anime_id            BIGINT PRIMARY KEY,
    no_filler           BOOLEAN NOT NULL DEFAULT false,  -- 양 채널 무신호 → '필러 없음' 자동 확정
    marker              TEXT                             -- 'no_filler_confirmed' 등(무판정 금지 마커)
);
