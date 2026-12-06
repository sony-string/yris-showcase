-- 0160 · subtitle 소유 · reliability_score (환각 판정의 무근거 지목 인용 영속)
-- 환각 인용 관문(코드)이 검산한 인용이 그대로 버려져, 자문 사유에는 delta 식별자만 남고 「어느
-- 문장이 무근거라는 것인지」는 어디에도 없었다. 인용은 delta 파생문의 발췌라 자막 원문 비저장
-- 규율과 무관하다(전방 누출 delta_claim과 같은 논거). 기본 '[]' — 구 행·비플래그 행은 빈 배열이
-- 정상이고, 값은 새로 채점되는 행에만 실린다(같은 DB 재채점 없음 — 증거 상한 축 그대로).

ALTER TABLE reliability_score
    ADD COLUMN IF NOT EXISTS hallucination_claims JSONB NOT NULL DEFAULT '[]'::jsonb;
