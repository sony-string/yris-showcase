-- 0020 · subtitle 소유 · subtitle_mapping_issue
-- 미해소 subs 회차 매핑 항목 — v_mapping_queue 백킹. ②′ 진입 전 무LLM 검증이
-- fail-loud 차단한 (엔트리,파일)→통산화 매핑 불가분(생성 구간 회차 한정 — 버퍼 무차단).
-- ⚠️ 미열거 — subtitle 슬라이스 소유로 추가(구현 재량, 오케스트레이터
--    승인 2026-07-22 · 후속 등재 안건). 뷰 노출 데이터의 생산자가 백킹을 소유한다.
-- 링크·파일명·URL은 메타데이터라 원문 비저장 무저촉("링크만" 허용).

CREATE TABLE IF NOT EXISTS subtitle_mapping_issue (
    anime_id            BIGINT NOT NULL,
    source              TEXT NOT NULL,                   -- 소스 어댑터(현재 'subs')
    entry               TEXT NOT NULL,                   -- 소스 엔트리(시즌 단위 폴더)
    file                TEXT NOT NULL,                   -- 자막 파일명(회차 확정 불가 대상)
    entry_url           TEXT NOT NULL,                   -- 엔트리 링크(메타데이터 — 원문 비저장 무저촉)
    file_url            TEXT NOT NULL,                   -- 파일 다운로드 URL(어드민 육안 확인용)
    parser_candidates   JSONB NOT NULL DEFAULT '[]'::jsonb,  -- 파서 추정 통산화 후보(선택 보조)
    is_resolved         BOOLEAN NOT NULL DEFAULT false,  -- mapping_correct 소화 = provenance=manual 시 true
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),

    PRIMARY KEY (anime_id, source, entry, file)
);

-- v_mapping_queue = 미해소분만 필터(소비).
CREATE INDEX IF NOT EXISTS subtitle_mapping_issue_unresolved
    ON subtitle_mapping_issue (anime_id, is_resolved);
