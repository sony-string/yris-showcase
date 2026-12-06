-- 0103 · publish 소유 · 수기 사전 철회 표시 — 컬럼 3열 + 철회 함수 + 등재 함수 교체 + 뷰 개정
--
-- 존재 이유: 등재에 역방향이 없다. 어드민은 등재 표기를 고쳐 쓸 수는 있어도 **물릴 수는 없어서**,
-- 잘못 올린 표기를 멈추는 유일한 수단이 그 표면을 다른 값으로 덮는 것이었다 — 그 우회는 「이 표면은
-- 사전이 다루지 않는다」를 표현하지 못한다(무엇으로 덮든 그 값이 최우선 채널로 파이프라인에 들어간다).
-- 오등재 하나가 그 작품의 그 용어를 영영 사람 권위로 고정하는 형태다.
--
-- 백킹 raw 테이블 `glossary_manual_term`은 **process 소유**(0044)지만 축을 정한 것이 계약 표면이라
-- 컬럼도 여기서 얹는다(0096 선례 — 행위자 축 전환이 타 슬라이스 소유 열을 가로질렀다).
--
-- ⚠️ **행을 지우지 않는다.** 철회는 삭제가 아니라 표시다: 「누가 언제 왜 물렀나」가 남아야 재등재
--    판단의 감사가 성립하고, 재등재는 등재 함수 재호출 하나로 복원된다(별도 해제 표면 불요 — 등록
--    철회 0087·0088과 같은 계보). 행을 지우면 그 표면의 등재 이력이 통째로 사라지고 재등재가 최초
--    등재와 구분되지 않는다.
-- ⚠️ 철회 시각과 철회자는 함께만 의미가 있다(둘 중 하나만 있는 행은 감사에서 읽을 수 없다) —
--    등록 철회 스탬프·억제 장부 해제 스탬프와 같은 규율이다.
-- ⚠️ 철회분은 **파이프라인 소비에서 빠진다**(맵 조회가 `withdrawn_at IS NULL`로 좁힌다). 표시만 하고
--    소비가 그대로면 철회는 화면에만 존재하는 라벨이고, 물렀다고 믿는 표기가 다음 잡에서 그대로 나온다.
--    어드민 읽기 표면은 반대로 **철회분까지 싣는다** — 무엇을 물렀는지 안 보이면 재등재 판단이 선다.
-- ⚠️ 0044는 불변 장부라 컬럼·제약은 이 신규 번호의 `ALTER`로 얹는다(README 규약 · 선례 0028·0087).

-- ══════════════════════════════════════════════════════════════════════
-- ① 철회 스탬프 3열(재적용 멱등)
-- ══════════════════════════════════════════════════════════════════════
ALTER TABLE glossary_manual_term
    ADD COLUMN IF NOT EXISTS withdrawn_at TIMESTAMPTZ;   -- NULL = 등재 유효

ALTER TABLE glossary_manual_term
    ADD COLUMN IF NOT EXISTS withdrawn_by TEXT;          -- 철회자(어드민 이름 — 0096 축)

ALTER TABLE glossary_manual_term
    ADD COLUMN IF NOT EXISTS withdraw_reason TEXT;       -- 자유 서식 사유(소화 불가 — 감사 전용)

ALTER TABLE glossary_manual_term
    DROP CONSTRAINT IF EXISTS glossary_manual_term_withdrawn_ck;
ALTER TABLE glossary_manual_term
    ADD CONSTRAINT glossary_manual_term_withdrawn_ck
        CHECK ((withdrawn_at IS NULL) = (withdrawn_by IS NULL));

-- ══════════════════════════════════════════════════════════════════════
-- ② contract.withdraw_manual_term — 등재의 역방향
-- ══════════════════════════════════════════════════════════════════════
-- 대상 지목은 **원 표면**이다(등재와 같은 인자 — 어드민이 화면에서 읽는 값이 그것이고, 정규화 키를
-- 손으로 옮겨 적게 만들 이유가 없다). 함수가 그 표면을 유일성 축으로 접어 행을 찾는다.
--
-- ⚠️ 정규화 규칙을 여기서 다시 적는다 — 생성 열(0044)의 표현식은 SQL에서 호출할 수 없기 때문이다.
--    **문자류는 0044 정본과 한 글자도 다르지 않아야 한다**: 갈리는 순간 어드민이 등재한 표면을 철회가
--    찾지 못하고, 함수는 「그런 등재가 없다」고 답한다(등재는 멀쩡히 서 있는데). 정합은 DDL 텍스트
--    대조 테스트와 `-m pg` 왕복이 함께 고정한다.
-- ⚠️ **미등재 표면의 철회는 명시 거부**다. 없는 등재를 물렀다고 성공을 돌려주면 어드민은 오타로 친
--    표면에 대해서도 「철회했다」는 응답을 받는다(위장 성공 금지 — 계약 표면 공통 규율 · 0088·0089 동형).
-- ⚠️ **재철회는 최초 스탬프를 유지**하고 성공을 돌려준다(멱등). 이 함수의 반환은 「호출이 무언가를
--    바꿨는가」가 아니라 「이 등재가 철회 상태인가」다 — 두 번째 호출을 실패로 돌리면 재시도가 오류가
--    되고, 스탬프를 덮으면 「누가 언제 처음 물렀나」라는 감사의 값이 사라진다.
-- ⚠️ 계약 관례상 행위자는 필수인데 PG는 기본값 있는 파라미터 뒤에 기본값 없는 파라미터를 두지 못한다
--    → 선례대로 DEFAULT NULL + 본문 NOT NULL 강제(0045·0088).
-- ⚠️ SECURITY DEFINER: 어드민 서버에는 raw `glossary_manual_term` 권한이 없다(부패 방지 계층).
CREATE OR REPLACE FUNCTION contract.withdraw_manual_term(
    anime_id BIGINT,
    surface_en TEXT,
    actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts     TIMESTAMPTZ := now();
    target_key TEXT;
    already_at TIMESTAMPTZ;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(철회자 감사)';
    END IF;
    IF surface_en IS NULL OR btrim(surface_en) = '' THEN
        RAISE EXCEPTION '철회 표면이 비었다(계약 ⑤ 검증)';
    END IF;

    -- 0044 생성 열과 같은 문자류(공백·가운뎃점·하이픈·어깨점·마침표 제거 + 소문자).
    target_key := lower(regexp_replace(surface_en, '[[:space:]·・''’.-]', '', 'g'));
    IF target_key = '' THEN
        -- 정규화 결과가 빈 표면(구두점·분리자뿐)은 어떤 등재와도 대조되지 않는다.
        RAISE EXCEPTION '철회 표면이 정규화 후 비었다: %', surface_en;
    END IF;

    SELECT t.withdrawn_at INTO already_at
      FROM glossary_manual_term t
     WHERE t.anime_id = withdraw_manual_term.anime_id
       AND t.surface_key = target_key
       FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION '등재되지 않은 표면은 철회할 수 없다: anime_id=%, surface_en=%',
            withdraw_manual_term.anime_id, surface_en;
    END IF;

    IF already_at IS NOT NULL THEN
        RETURN true;  -- 이미 철회 상태 — 최초 스탬프 유지(멱등).
    END IF;

    UPDATE glossary_manual_term t
       SET withdrawn_at    = now_ts,
           withdrawn_by    = btrim(withdraw_manual_term.actor_name),
           withdraw_reason = withdraw_manual_term.reason,
           -- 사전 내용이 바뀐 시각이다 — 갱신하지 않으면 어드민 목록의 정렬·최신성이 철회를 모른다.
           updated_at      = now_ts
     WHERE t.anime_id = withdraw_manual_term.anime_id
       AND t.surface_key = target_key;
    RETURN true;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- ③ contract.register_manual_term 전문 교체 — 재등재가 철회를 푼다
-- ══════════════════════════════════════════════════════════════════════
-- 0096 정의를 **같은 시그니처로 교체**한다(CREATE OR REPLACE — GRANT 유지). 바뀌는 것은 upsert의
-- UPDATE 분기에 철회 스탬프 초기화가 합류한 것뿐이고, 검증 규칙은 한 줄도 다르지 않다.
--
-- 별도 「철회 해제」 표면을 두지 않는 이유는 재등재가 이미 그 행위이기 때문이다: 등재 = 재등재
-- (표기 덮어쓰기)라 물렀던 표면을 다시 쓰기로 하는 동작은 등재 함수 재호출 하나로 완결된다. 해제
-- 표면을 따로 두면 「해제만 하고 표기는 옛것 그대로」인 상태가 생기는데, 그 상태가 옳은지는 아무도
-- 판정하지 않는다(철회의 이유가 그 표기 자체일 수 있다 — 등록 철회 해제와 같은 판단이다).
CREATE OR REPLACE FUNCTION contract.register_manual_term(
    anime_id BIGINT,
    surface_en TEXT,
    display_ko TEXT,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts TIMESTAMPTZ := now();
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(등재자 감사)';
    END IF;
    IF surface_en IS NULL OR btrim(surface_en) = '' THEN
        RAISE EXCEPTION '등재 표면이 비었다(계약 ⑤ 검증)';
    END IF;
    IF display_ko IS NULL OR btrim(display_ko) = '' THEN
        RAISE EXCEPTION '등재 표기가 비었다(계약 ⑤ 검증): surface_en=%', surface_en;
    END IF;

    INSERT INTO glossary_manual_term (anime_id, surface_en, display_ko, actor_name,
                                      created_at, updated_at)
    VALUES (register_manual_term.anime_id, btrim(surface_en), btrim(display_ko),
            btrim(register_manual_term.actor_name), now_ts, now_ts)
    ON CONFLICT ON CONSTRAINT glossary_manual_term_pkey DO UPDATE
        SET surface_en = EXCLUDED.surface_en,   -- 원 표면도 최신 입력으로(정규화 키는 불변 — 생성 열)
            display_ko = EXCLUDED.display_ko,   -- 교정 = 재등록(사람 권위 최신값)
            actor_name = EXCLUDED.actor_name,
            -- 재등재가 곧 철회 해제다(별도 복원 표면 없음). 스탬프를 지우는 것은 이력 소실이
            -- 아니다 — 등재는 현재 상태를 적는 자리고, 물렀다 다시 올린 사실은 감사 채널이 나른다.
            withdrawn_at    = NULL,
            withdrawn_by    = NULL,
            withdraw_reason = NULL,
            updated_at = now_ts;
    RETURN true;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- ④ v_glossary_manual_term 개정 — 철회 상태 노출(추가형)
-- ══════════════════════════════════════════════════════════════════════
-- 기존 컬럼은 이름·타입·순서 그대로 두고 **끝에만** 붙인다(`CREATE OR REPLACE VIEW`의 요건이자
-- 소비자 DTO 보존 규율 — 0100 서두).
--
-- 철회분을 뷰에서 빼지 않는다: 어드민이 「무엇을 물렀는지」를 못 보면 같은 표면을 다시 등재해야 할지
-- 판단할 근거가 없고(재등재가 곧 해제라 그 판단이 이 화면의 목적이다), 철회 자체가 사라진 등재와
-- 구분되지 않는다. 산출 불리언을 함께 내는 것은 화면이 스탬프 3열을 조합해 상태를 재판정하지 않게
-- 하기 위해서다 — 재등재가 스탬프를 지우면 이 값이 자동으로 해소된다(등록 상태 뷰와 같은 식).
CREATE OR REPLACE VIEW contract.v_glossary_manual_term AS
SELECT
    t.anime_id,
    t.surface_en,      -- 원 표면(등재 시 입력 그대로 — 재등록 인자)
    t.surface_key,     -- 정규화 표면(유일성 축 — 같은 키면 같은 행이다)
    t.display_ko,      -- 등재 KO 표기(사람 권위)
    t.actor_name,      -- 등재·교정자(어드민 이름)
    t.created_at,
    t.updated_at,
    (t.withdrawn_at IS NOT NULL) AS is_withdrawn,   -- 산출값 — 재등재가 스탬프를 지우면 자동 해소
    t.withdrawn_at,
    t.withdrawn_by,    -- 철회자(어드민 이름)
    t.withdraw_reason
FROM glossary_manual_term t;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(계약 스키마만, raw 테이블 미부여)
-- ══════════════════════════════════════════════════════════════════════
-- 등재 함수·읽기 뷰는 이름·시그니처가 그대로라 기존 GRANT가 유지된다(재부여 불요).
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION
            contract.withdraw_manual_term(BIGINT, TEXT, TEXT, TEXT) TO yris_admin_api;
    END IF;
END $$;
