-- 0174 · process 소유 · 이름 노출 정책의 가림 여부·근거 열
--
-- ① name_exposure_policy.masks_surfaces — 인물 종류로 민팅됐지만 사람 이름이 아닌 지칭(집단·서술 —
--    「Scout Regiment」·「the King」, `entity.name_class` 0171)은 가림 대상이 아니다. 행은 그대로 두고
--    (공개 회차는 하네스 안전 검사가 읽는다) 표면 가림만 끈다. 기본 true(fail-safe — 옛 행은 종전대로).
-- ② name_exposure_policy.reveal_basis — 공개 회차의 근거. 저장분과 합칠 때 자막 근거(LLM 산출이라
--    실행마다 흔들린다)만 단조(더 이른 쪽 유지)로 다루고, 결정적 근거(레지스트리 이름 행·연결)는 매
--    실행 다시 계산한 값이 권위다 — 옛 규칙이 이르게 잡은 회차(짧은 이름 행이 준 「리바이 아커만」 4화)가
--    영구히 굳지 않게. NULL = 근거 없음·옛 행(출처 열로 판정한다).

ALTER TABLE name_exposure_policy
    ADD COLUMN IF NOT EXISTS masks_surfaces BOOLEAN NOT NULL DEFAULT true,
    ADD COLUMN IF NOT EXISTS reveal_basis TEXT;

DO $$ BEGIN
    ALTER TABLE name_exposure_policy ADD CONSTRAINT name_exposure_policy_reveal_basis_ck CHECK (
        reveal_basis IS NULL OR reveal_basis IN ('registry', 'link', 'subtitle', 'manual')
    );
EXCEPTION WHEN duplicate_object THEN NULL; END $$;
