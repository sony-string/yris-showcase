-- 0089 · publish 소유 · `review_command` 확장(취소 축) + `contract.cancel_review_command`
--
-- 존재 이유: 적재된 명령을 회수할 수단이 0이다. 명령 표에는 소화 여부 축뿐이라, 잘못 적재한
-- 교정(오값·오대상)을 다음 잡이 소화하기 전에 물릴 방법이 없다 — 잘못된 교정은 소화되는 순간
-- 생성물에 반영되므로, 사전 회수가 사후 역교정보다 싸고 안전하다.
--
-- ⚠️ **물리 삭제가 아니다.** 취소도 판정이라 누가 언제 왜 물렸는지가 남아야 한다(반려·내림·해제가
--    전부 기록으로 남는 것과 같은 규율). 행을 지우면 「그 명령이 있었다」는 사실째 사라져, 소화
--    이력만 보는 감사에서는 오적재 자체가 없던 일이 된다.
-- ⚠️ **취소는 미소화 명령 한정**이다. 이미 소화된 명령의 회수는 취소가 아니라 역방향 명령(교정
--    재적재)의 몫이고, 두 의미를 한 표면에 섞으면 취소가 롤백으로 오독된다 — 소화분에 취소 표시가
--    붙으면 「반영된 것이 되돌려졌다」로 읽히지만 실제로 되돌아간 것은 아무것도 없다.
-- ⚠️ 소화 마킹과의 경쟁(잡이 명령을 읽은 뒤 취소가 끼는 창)은 어느 쪽이든 **명시 판정**이다: 취소가
--    늦으면 이 함수가 거부하고, 마킹이 늦으면 마킹이 0행으로 떨어진다(아래 CHECK가 그 규칙을
--    스키마에서도 닫는다 — 우회 경로가 소화·취소를 동시에 붙이지 못한다).
--
-- 0022는 불변 장부라 고치지 않고 추가형 컬럼·제약으로 얹는다(재적용 멱등 — 0028·0067 선례).

ALTER TABLE review_command
    ADD COLUMN IF NOT EXISTS canceled_at TIMESTAMPTZ;   -- NULL = 취소되지 않음

ALTER TABLE review_command
    ADD COLUMN IF NOT EXISTS canceled_by BIGINT;        -- 취소자(감사)

ALTER TABLE review_command
    ADD COLUMN IF NOT EXISTS cancel_reason TEXT;        -- 자유 서식 사유(소화 불가 — 원문 비저장 준수)

-- 취소 시각과 취소자는 함께만 의미가 있다(둘 중 하나만 있는 행은 감사에서 읽을 수 없다).
ALTER TABLE review_command
    DROP CONSTRAINT IF EXISTS review_command_canceled_ck;
ALTER TABLE review_command
    ADD CONSTRAINT review_command_canceled_ck
        CHECK ((canceled_at IS NULL) = (canceled_by IS NULL));

-- 소화와 취소는 한 행에 함께 설 수 없다 — 계약 함수·소화 마킹이 각각 조건부로 집행하는 규칙의
-- 스키마측 이중 방어(코드 레이어 검증 병행 규약).
ALTER TABLE review_command
    DROP CONSTRAINT IF EXISTS review_command_cancel_unfulfilled_ck;
ALTER TABLE review_command
    ADD CONSTRAINT review_command_cancel_unfulfilled_ck
        CHECK (canceled_at IS NULL OR NOT fulfilled);

-- 미소화 조회의 접근 경로. 0022의 부분 인덱스는 취소 축을 모르므로 술어가 갈린다 — 조회가 실제로
-- 쓰는 술어(`미소화 AND 미취소`)와 같은 식으로 새 인덱스를 세운다.
CREATE INDEX IF NOT EXISTS review_command_open
    ON review_command (anime_id)
    WHERE fulfilled = false AND canceled_at IS NULL;

-- ══════════════════════════════════════════════════════════════════════
-- contract.cancel_review_command — 적재 취소(미소화 한정·원자)
-- ══════════════════════════════════════════════════════════════════════
-- 거부 갈래를 사유별로 갈라 던진다: 대상 부재 / 이미 소화됨. 하나로 뭉치면 운영자는 「명령 번호를
-- 잘못 적었나, 늦었나」를 화면에서 구분할 수 없고, 늦은 경우에 필요한 다음 행동(역방향 명령 적재)이
-- 안내되지 않는다.
-- 재취소는 최초 스탬프를 유지하고 성공을 돌려준다(멱등 — 반환의 의미가 「이 명령은 취소 상태다」다).
-- ⚠️ 계약 관례상 actor_id는 필수인데 PG는 기본값 있는 파라미터 뒤에 기본값 없는 파라미터를 두지
--    못한다 → 선례대로 DEFAULT NULL + 본문 NOT NULL 강제.
-- ⚠️ SECURITY DEFINER: admin-api는 raw `review_command` GRANT가 없다(부패 방지 계층).
CREATE OR REPLACE FUNCTION contract.cancel_review_command(
    command_id UUID,
    reason TEXT DEFAULT NULL,
    actor_id BIGINT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts        TIMESTAMPTZ := now();
    is_fulfilled  BOOLEAN;
    already_at    TIMESTAMPTZ;
BEGIN
    IF actor_id IS NULL THEN
        RAISE EXCEPTION 'actor_id는 필수다(취소자 감사)';
    END IF;

    -- 행 잠금 뒤 판정한다 — 조회와 갱신 사이에 소화가 끼면 취소가 소화분에 붙는다.
    SELECT rc.fulfilled, rc.canceled_at INTO is_fulfilled, already_at
      FROM review_command rc
     WHERE rc.command_id = cancel_review_command.command_id
       FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION '취소 대상 명령이 없다: %', cancel_review_command.command_id;
    END IF;
    IF is_fulfilled THEN
        RAISE EXCEPTION '이미 소화된 명령은 취소 대상이 아니다(회수는 역방향 명령 적재로 한다): %',
            cancel_review_command.command_id;
    END IF;
    IF already_at IS NOT NULL THEN
        RETURN true;  -- 이미 취소 상태 — 최초 스탬프 유지(멱등).
    END IF;

    UPDATE review_command rc
       SET canceled_at   = now_ts,
           canceled_by   = cancel_review_command.actor_id,
           cancel_reason = cancel_review_command.reason
     WHERE rc.command_id = cancel_review_command.command_id
       AND NOT rc.fulfilled
       AND rc.canceled_at IS NULL;
    RETURN true;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(계약 스키마만, raw 미부여)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION
            contract.cancel_review_command(UUID, TEXT, BIGINT) TO yris_admin_api;
    END IF;
END $$;
