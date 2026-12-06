-- 0015 · process 소유 · reading_summary_isolation
-- 요약/recap 폐기(누출→원문 폴백) 격리 기록(상태 마커 영속). 폐기 요약은 reading_summary에
-- write되지 않으므로(원문 폴백) 격리율 집계(전환 임계)·요약 완결 판정이 이 표를 참조한다 —
-- 실행부(격리)와 판정부(verdict.isolated_count)의 일치 담보. enum류는 TEXT+CHECK + 코드 검증 병행.

CREATE TABLE IF NOT EXISTS reading_summary_isolation (
    anime_id       BIGINT NOT NULL,           -- yris_core.anime PK 논리 참조(잠정 BIGINT)
    kind           TEXT NOT NULL
                   CHECK (kind IN ('season-summary', 'recap', 'block-summary')),
    unit_id        TEXT NOT NULL,             -- 시즌 id / 아크·K화 창 id / 뷰 키
    boundary_n     INTEGER NOT NULL,          -- 폐기된 요약의 경계 회차(통산화)
    leaked_names   TEXT[] NOT NULL DEFAULT '{}',  -- 누출 이름(진단 — 원문 마스킹 무관, 표시 표면만)
    recorded_at    TIMESTAMPTZ NOT NULL DEFAULT now(),

    -- (anime,kind,unit,boundary) 유일. 요약 서브스테이지가 매 실행 작품 격리 집합을 권위적으로 교체
    -- (사라진 경계의 스테일 격리 제거 — verdict 격리율 정합).
    PRIMARY KEY (anime_id, kind, unit_id, boundary_n)
);

-- 격리율 집계·완결 판정 조회.
CREATE INDEX IF NOT EXISTS reading_summary_isolation_anime
    ON reading_summary_isolation (anime_id);
