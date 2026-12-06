-- 0208 · process 소유 · 이름 노출 정책의 묶음 키·줄 역할 열
--
-- ① name_exposure_policy.group_key — 같은 인물의 여러 줄(레지스트리 이름·로스터 표시명·별칭·철자 변형)을
--    한 묶음으로 잇는 키. 레지스트리 줄은 병합 대표 id, 로스터 표시명 줄은 이어진 레지스트리 엔티티의 대표 id,
--    별칭 줄은 같은 로스터 엔트리 표시명 줄의 키, 그 밖은 자기 이름 키다. 어드민 공개 회차 탭이 이 키로 줄을
--    묶어 함께 보이고 함께 잠근다.
-- ② name_exposure_policy.name_role — 줄 역할(`registry`·`roster`·`alias`·`subtitle`·`manual`). 출처 열은
--    별칭 줄을 가르지 못한다(별칭 줄의 출처는 자막 근거 유무에 따라 `roster`·`subtitle`로 갈린다) — 수정 칸
--    이름표의 재료를 따로 둔다.
--
-- 둘 다 NULL 허용이고 백필하지 않는다 — 비어 있는 동안은 이름 키·출처로 읽고, 배포 뒤 작품별 첫 잡이 채운다.
-- 두 값은 정책 변경 판정·입력 지문 밖이라 채워지는 것만으로 뷰를 다시 만들지 않는다.

ALTER TABLE name_exposure_policy
    ADD COLUMN IF NOT EXISTS group_key TEXT,
    ADD COLUMN IF NOT EXISTS name_role TEXT;

DO $$ BEGIN
    ALTER TABLE name_exposure_policy ADD CONSTRAINT name_exposure_policy_name_role_ck CHECK (
        name_role IS NULL OR name_role IN ('registry', 'roster', 'alias', 'subtitle', 'manual')
    );
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

-- 묶음을 읽는 조건은 전부 「묶음 키가 비면 이름 키」라 그 식으로 색인을 둔다(옛 줄도 한 줄 한 묶음으로 찾힌다).
CREATE INDEX IF NOT EXISTS name_exposure_policy_group_idx
    ON name_exposure_policy (anime_id, (COALESCE(group_key, name_key)));
