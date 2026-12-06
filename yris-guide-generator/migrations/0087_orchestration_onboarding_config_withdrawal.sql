-- 0087 · orchestration 소유 · `onboarding_config` 확장 — 등록 철회 표시
--
-- 존재 이유: 등록에 역방향이 없다. 운영자는 등록을 고쳐 쓸 수는 있어도 물릴 수는 없어서, 잘못
-- 올린 작품·계약이 끊긴 작품을 멈추는 유일한 수단이 설정을 망가뜨려 잡이 거부되게 만드는 것이었다
-- (그 우회는 「결손 설정」과 「의도된 철회」를 구분하지 못한다 — 다음 사람이 결손을 고쳐 주면
-- 철회가 조용히 풀린다).
--
-- ⚠️ **행을 지우지 않는다.** 철회는 삭제가 아니라 표시다: 「누가 언제 왜 물렀나」가 남아야 재등록
--    판단의 감사가 성립하고, 재등록은 등록 함수 재호출 하나로 복원된다(별도 복원 표면 불요).
--    행을 지우면 그 작품의 등록 이력이 통째로 사라지고 재등록이 최초 등록과 구분되지 않는다.
-- ⚠️ 철회 시각과 철회자는 함께만 의미가 있다(둘 중 하나만 있는 행은 감사에서 읽을 수 없다) —
--    억제 장부의 해제 스탬프(0079)와 같은 규율이다.
-- ⚠️ 스테이징 생성물(수집·추출·가공·뷰)은 이 표시가 건드리지 않는다. 철회가 회수하는 것은 게시
--    표면이고, 스테이징은 재등록 시 그대로 재사용된다(완전 퍼지는 별도 명령 설계 대상).

ALTER TABLE onboarding_config
    ADD COLUMN IF NOT EXISTS withdrawn_at TIMESTAMPTZ;   -- NULL = 등록 유효

ALTER TABLE onboarding_config
    ADD COLUMN IF NOT EXISTS withdrawn_by BIGINT;        -- 철회자(감사)

ALTER TABLE onboarding_config
    ADD COLUMN IF NOT EXISTS withdraw_reason TEXT;       -- 자유 서식 사유(소화 불가 — 원문 비저장 준수)

ALTER TABLE onboarding_config
    DROP CONSTRAINT IF EXISTS onboarding_config_withdrawn_ck;
ALTER TABLE onboarding_config
    ADD CONSTRAINT onboarding_config_withdrawn_ck
        CHECK ((withdrawn_at IS NULL) = (withdrawn_by IS NULL));
