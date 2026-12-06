-- 0005 · collect 소유 · wiki_profile
-- plot 헤딩 프로파일 — 사람 검수분 병합 보호 플래그(재학습은 명시 옵션 뒤에서만).
-- 재수집이 사람 검수 프로파일을 파괴할 수 없다(병합 전용).

CREATE TABLE IF NOT EXISTS wiki_profile (
    anime_id            BIGINT PRIMARY KEY,
    plot_headings       JSONB NOT NULL DEFAULT '[]'::jsonb,  -- 학습된 plot 섹션 헤딩(순서 안정)
    human_reviewed      BOOLEAN NOT NULL DEFAULT false,      -- 사람 검수 보호 플래그(병합 전용 진입 조건)
    updated_at          TIMESTAMPTZ
);
