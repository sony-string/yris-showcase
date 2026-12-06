-- 0186 · subtitle 소유 · subtitle_derive_status — 모델 사실 수·탈락 수·탈락 사유
--
-- 존재 이유: 파생 기록에는 적재한 사실 수만 남고, 모델이 낸 사실이 몇 건이었고 몇 건이 왜 떨어졌는지가
-- 없었다. 인용 검증이 모델 사실을 전량 떨어뜨리던 동안(인용 문장이 한국어 번역이라 일본어 줄과 대조 불가 —
-- 실측 8콜 315/315) 그 상태가 「산출량 부족」 참고 신호로만 보였다: 모델이 덜 뽑은 것과 검증이 다 버린 것이
-- 기록에서 갈리지 않았다.
--
-- 값은 정상 파생(status = 'ok')에서만 찬다. 폴백·격리 행과 이 마이그레이션 이전 행은 NULL이다 — 0으로 채우면
-- 「모델이 0건을 냈다」와 「잰 적이 없다」가 같아진다.
--   · model_fact_count   = 채택된 모델 응답의 사실 배열 길이(형식이 깨져 못 읽은 사실 포함)
--   · dropped_fact_count = 그중 적재 전에 떨어진 수(형식 깨짐 + 인용 검증 탈락)
--   · drop_reasons       = 사유별 건수 {사유: 건수}. 사유 어휘는 코드 enum(FactDropReason)이 정본이다.
-- 세 열은 함께 차거나 함께 비어야 한다(잰 값과 안 잰 값이 섞인 행 거부 — NULL 비교는 CHECK를 통과시키므로
-- IS NOT NULL을 명시한다). 원문 비저장 무저촉: 건수와 사유 이름뿐이다. 코드가 이 열에 쓰므로 코드 배포보다 먼저
-- 적용한다.

ALTER TABLE subtitle_derive_status
    ADD COLUMN IF NOT EXISTS model_fact_count   INTEGER,
    ADD COLUMN IF NOT EXISTS dropped_fact_count INTEGER,
    ADD COLUMN IF NOT EXISTS drop_reasons       JSONB;

DO $$
BEGIN
    ALTER TABLE subtitle_derive_status
        ADD CONSTRAINT subtitle_derive_status_drop_counts_ck
        CHECK (
            (model_fact_count IS NULL AND dropped_fact_count IS NULL AND drop_reasons IS NULL)
            OR (
                model_fact_count IS NOT NULL AND dropped_fact_count IS NOT NULL AND drop_reasons IS NOT NULL
                AND model_fact_count >= 0 AND dropped_fact_count BETWEEN 0 AND model_fact_count
            )
        );
EXCEPTION
    WHEN duplicate_object THEN NULL;
END
$$;
