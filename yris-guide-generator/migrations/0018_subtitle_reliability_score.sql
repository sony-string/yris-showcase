-- 0018 · subtitle 소유 · reliability_score
-- score 채점 결과 — 자막∪Fandom union 대비 3축 플래그·confidence·증거 인용·마커.
-- forward_bleed = 게시 검역(차단 신호 — validated 조건 ②), hallucination·coverage_gap = 자문.
-- ⚠️ 인용 검증 실패 = 플래그 유지 + 채점 품질 마커(코드가 해제하지 않음 — fail-safe, 과소검출=누출).

CREATE TABLE IF NOT EXISTS reliability_score (
    anime_id            BIGINT NOT NULL,
    delta_id            TEXT NOT NULL,                   -- 채점 대상 delta 또는 후보 id
    target_kind         TEXT NOT NULL
                        CHECK (target_kind IN ('delta', 'candidate')),
    -- score judge 신뢰도 — v_enrichment_queue.confidence_score NUMERIC(4,3) 정합.
    confidence_score    NUMERIC(4,3) NOT NULL
                        CHECK (confidence_score >= 0 AND confidence_score <= 1),
    forward_bleed       BOOLEAN NOT NULL DEFAULT false,  -- 검역(게시 차단)
    hallucination       BOOLEAN NOT NULL DEFAULT false,  -- 자문
    coverage_gap        BOOLEAN NOT NULL DEFAULT false,  -- 자문(enrich 입력)
    -- forward-bleed 증거 인용(필수): [{future_ordinal, line}]. 원문 아님(줄 번호 앵커).
    evidence            JSONB NOT NULL DEFAULT '[]'::jsonb,
    scoring_quality_marker      BOOLEAN NOT NULL DEFAULT false,  -- 인용 검증 실패(플래그 유지)
    quarantine_evidence_reduced BOOLEAN NOT NULL DEFAULT false,  -- 버퍼 ⓑ 검역 증거 축소
    scoring_incomplete_isolated BOOLEAN NOT NULL DEFAULT false,  -- 채점 미완 격리(fold 제외)
    stop_reason         TEXT
                        CHECK (stop_reason IS NULL OR stop_reason IN
                               ('pass', 'k_reached', 'rejected_unsafe', 'no_progress', 'round0_unsafe')),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),

    PRIMARY KEY (anime_id, delta_id)
);

-- 검역 뷰(forward-bleed 격리 대상)·채점 미완 격리 잔량 조회(MON-4).
CREATE INDEX IF NOT EXISTS reliability_score_quarantine
    ON reliability_score (anime_id, forward_bleed, scoring_incomplete_isolated);
