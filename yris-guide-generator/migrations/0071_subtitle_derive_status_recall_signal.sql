-- 0071 · subtitle 소유 · subtitle_derive_status — 산출량 판정을 강등에서 참고 신호로 교체
--
-- 존재 이유: 산출량 하한을 절대 개수로 두고 미달을 강등(그 회차 자막 폐기 → 위키-only 전환)으로
-- 처리하던 규율을 걷어낸다. 문제가 셋이었다.
--   · 절대값은 회차 길이를 구분하지 못한다 — 대사 400줄 회차와 40줄짜리 총집편에 같은 잣대가 간다.
--   · 미달 원인 두 가지(모델의 과소추출 / 자막 자체가 짧음)를 결과만으로 가를 수 없는데, 강등은
--     둘 중 어느 쪽이든 **인용 검증을 통과한 사실까지** 폐기했다.
--   · 강등률이 차단 전환 비율에 들어가 모수가 작은 증분 잡에서 한 건이 곧 잡 정지였다(2회차 잡의
--     1건 = 1/2 > 0.3).
-- 대신 자막 분량 대비 상대 비율로 재고, 기준 미만이면 어드민 참고 배지만 남긴다. 그라운딩 사실은
-- 그대로 쓰인다. 이 검증의 주 쓰임은 모델·프롬프트 교체 시의 회귀 탐지이지 회차 품질 판정이 아니다.
--
-- `is_downgraded`·`recall_floor`는 그 규율의 잔재라 제거한다. 재발사(DB 재생성) 전이라 파급 0이다.
-- status의 'downgraded'는 CHECK 어휘에서 뺀다 — 값이 남아 있으면 쓰지 않는 상태가 살아 있는 것처럼
-- 읽히고, 회귀로 다시 쓰여도 제약이 막지 못한다.

ALTER TABLE subtitle_derive_status
    ADD COLUMN IF NOT EXISTS dialogue_line_count INTEGER NOT NULL DEFAULT 0,   -- 비율 분모(대사 줄 수)
    -- 감사 값이라 반올림 없이 계산한 그대로 남겨야 한다. 고정 소수(scale 5)로 두면 1/300 같은 실측
    -- 비율이 0.00333으로 잘려 임계 전후 대조가 어긋나고, 사실 수가 줄 수를 넘는 극단에서는 자릿수
    -- 초과로 쓰기 자체가 실패한다.
    ADD COLUMN IF NOT EXISTS recall_ratio        DOUBLE PRECISION,             -- 사실 수 / 대사 줄 수
    ADD COLUMN IF NOT EXISTS recall_signal_ratio DOUBLE PRECISION,             -- 판정 시 기준(감사)
    ADD COLUMN IF NOT EXISTS recall_signal       BOOLEAN NOT NULL DEFAULT false;

-- 강등 잔재 제거. 남은 행이 있으면 격리(실행 실패 축)로 읽는 것이 사실에 가깝다 — 강등된 회차는
-- 사실이 비활성이라 산출이 없는 상태이고, 재실행 대상이라는 점도 격리와 같다.
UPDATE subtitle_derive_status
   SET status = 'isolated', isolated = true
 WHERE status = 'downgraded';

ALTER TABLE subtitle_derive_status DROP CONSTRAINT IF EXISTS subtitle_derive_status_status_check;
ALTER TABLE subtitle_derive_status
    ADD CONSTRAINT subtitle_derive_status_status_ck
    CHECK (status IN ('ok', 'fallback', 'isolated'));

ALTER TABLE subtitle_derive_status
    DROP COLUMN IF EXISTS is_downgraded,
    DROP COLUMN IF EXISTS recall_floor;

-- 참고 신호 잔량 집계(어드민 표면·모니터링)가 새 조회 축이다.
CREATE INDEX IF NOT EXISTS subtitle_derive_status_signal
    ON subtitle_derive_status (anime_id, recall_signal);
