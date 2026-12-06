-- 0019 · subtitle 소유 · enrichment_candidate
-- enrich 보강 후보 — inert 적재 → 수용 조건 5종 판정 → 상태 전이(F5).
-- 5종 판정 컬럼은 v_enrichment_queue 정합(미통과분만 사람 큐 노출·비차단).
-- ⚠️ 직접 delta 삽입 금지 — auto_promoted/manual_promoted 전이 시에만 delta append(델타는 추가 전용·과거 불변).

CREATE TABLE IF NOT EXISTS enrichment_candidate (
    candidate_id        UUID PRIMARY KEY,
    anime_id            BIGINT NOT NULL,
    episode_ordinal     INTEGER NOT NULL,                -- 출처 회차(v_enrichment_queue.episode_n)
    block_type          TEXT NOT NULL
                        CHECK (block_type IN ('episode-summary','character-graph','season-summary',
                               'clue-board','timeline','music-releases','world-memo','battle-record',
                               'deduction-board','ability-table')),  -- 블록 enum 10종
    delta_payload       JSONB NOT NULL,                  -- 보강 후보 delta 구조(inert)
    state               TEXT NOT NULL
                        CHECK (state IN ('inert','rejected','auto_promoted','pending_human',
                               'manual_promoted')),      -- F5 상태 전이
    line_anchors        INTEGER[] NOT NULL DEFAULT '{}', -- 라인 인용 앵커(원문 비저장 무저촉)
    confidence_score    NUMERIC(4,3)
                        CHECK (confidence_score IS NULL OR
                               (confidence_score >= 0 AND confidence_score <= 1)),
    -- 수용 조건 5종 판정(v_enrichment_queue 컬럼 정합).
    condition_line_cite        BOOLEAN NOT NULL DEFAULT false,  -- ① 라인 인용 검증(결정적)
    condition_confidence       BOOLEAN NOT NULL DEFAULT false,  -- ② 신뢰도 ≥ T
    condition_no_forward_bleed BOOLEAN NOT NULL DEFAULT false,  -- ③ forward-bleed 무플래그
    condition_harness          BOOLEAN NOT NULL DEFAULT false,  -- ④ 하네스 delta층 통과
    condition_no_new_entity    BOOLEAN NOT NULL DEFAULT false,  -- ⑤ 신규 엔티티 없음
    harness_stop_reason TEXT
                        CHECK (harness_stop_reason IS NULL OR harness_stop_reason IN
                               ('pass','k_reached','rejected_unsafe','no_progress','round0_unsafe')),
    harness_findings    JSONB NOT NULL DEFAULT '[]'::jsonb,
    reject_reason       TEXT NOT NULL DEFAULT '',         -- 자동 반려/사람 기각 사유(마스킹 진단)
    promoted_delta_id   TEXT,                              -- promote 시 append된 delta id
    t_snapshot          NUMERIC(4,3),                      -- 판정 시 T(pipeline_job 스냅샷 유래 감사)
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 사람 큐(미통과·비차단) 조회 = v_enrichment_queue 백킹.
CREATE INDEX IF NOT EXISTS enrichment_candidate_queue
    ON enrichment_candidate (anime_id, state);
