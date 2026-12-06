-- 0094 · subtitle 소유 · subtitle_fact 이름 표면 분리 + 예고 구간 플래그
-- 이름 노출 사실의 표면(그 회차에 불린 이름)과 서술(content)을 컬럼으로 가른다. 이름 정책 키와
-- reveal 하향 근거는 이 표면만 소비한다 — 종전엔 서술 문자열이 그대로 정책 키가 되어 어떤 본문
-- 표면과도 매칭되지 않았다(문장형 정책 행). 언어 태그는 표면 스크립트에서 코드가 찍는다.
-- 예고 플래그는 차회 예고 구간 유래 사실을 컷오프 판정에서 다음 화로 취급하기 위한 축이다.
-- enum류는 TEXT + CHECK + 코드 검증 병행(전역 확정).

ALTER TABLE subtitle_fact
    ADD COLUMN IF NOT EXISTS name_surface TEXT NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS name_lang    TEXT NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS is_preview   BOOLEAN NOT NULL DEFAULT false;

DO $$
BEGIN
    -- 언어 태그 어휘(빈 문자열 = 미상 — 표면 스크립트가 어느 계열도 아닌 경우).
    ALTER TABLE subtitle_fact
        ADD CONSTRAINT subtitle_fact_name_lang_ck
        CHECK (name_lang IN ('', 'ko', 'ja', 'en'));
EXCEPTION
    WHEN duplicate_object THEN NULL;
END
$$;

-- 이름 정책·reveal 하향 입력 조회(표면 보유 활성 사실만). 표면 없는 사실은 근거가 아니므로
-- 부분 인덱스로 모수에서 뺀다.
CREATE INDEX IF NOT EXISTS subtitle_fact_name_surface
    ON subtitle_fact (anime_id, episode_ordinal)
    WHERE is_active AND name_surface <> '';
