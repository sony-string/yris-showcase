-- 0028 · process 소유 · name_exposure_policy.surfaces (0013 확장)
-- 다표면 목록 컬럼 — 그 이름의 KO 표시명·로마자 병기 **전부**를 영속한다.
-- 마스킹(가리기)·완결도 비교·뷰 입력 해시가 **같은 영속 성분**을 참조해야 표면 간 판정이 어긋나지
-- 않으므로 파생 계산이 아니라 컬럼 영속이다(파생 재계산 불일치 0).
-- 기존 0013은 불변 장부라 수정하지 않고 추가형 ALTER로 얹는다.
--
-- 기존 단일 `surface`는 대표 표면(진단·정렬 + 위험 신호 스탬프 `signal_name_auto`)으로 남는다.
-- 누출 검사·마스킹·입력 해시는 이미 **다표면 전량**을 본다(`NamePolicyRow.all_surfaces` —
-- gates/name_exposure·materialize/gates·materialize/node 입력 해시 성분). 아래 CHECK가 대표 표면이
-- `surfaces`의 원소임을 강제해 두 컬럼이 갈라지는 것을 막는다.
--
-- ⚠️ PG 어댑터(Phase B)는 원시 `NamePolicyRow.surfaces`가 아니라 **`all_surfaces`를 바인딩**해야
--    한다 — 원시 필드는 "비면 (surface,)로 취급"이 기본값이라 ``인 행이 그대로 들어오면 NOT NULL·
--    CHECK로 죽는다(방향은 fail-loud라 안전하나, 그 요건이 코드 계약에만 있고 여기 없으면 놓친다).

ALTER TABLE name_exposure_policy
    ADD COLUMN IF NOT EXISTS surfaces TEXT[] NOT NULL DEFAULT '{}';

-- 기존 행 백필: 단일 표면이 그 이름의 유일한 표면이었다. 빈 배열로 남기면 가릴 대상이 0개가 돼
-- fail-open이다(마스킹 축 무력화).
UPDATE name_exposure_policy
   SET surfaces = ARRAY[surface]
 WHERE cardinality(surfaces) = 0;

-- 백필 후 기본값 제거 — 표면 목록을 대지 않은 INSERT는 조용히 빈 정책이 되는 대신 실패한다(조용한 성공 금지).
ALTER TABLE name_exposure_policy
    ALTER COLUMN surfaces DROP DEFAULT;

-- fail-closed: 표면이 빈 정책 행은 아무것도 가리지 않는다 — 등재 자체를 거부한다.
-- 단일 `surface`가 목록 안에 있어야 프로즈 누출 검사와 마스킹이 같은 성분을 본다.
ALTER TABLE name_exposure_policy
    DROP CONSTRAINT IF EXISTS name_exposure_policy_surfaces_ck;
ALTER TABLE name_exposure_policy
    ADD CONSTRAINT name_exposure_policy_surfaces_ck CHECK (
        cardinality(surfaces) >= 1 AND surface = ANY (surfaces)
    );
