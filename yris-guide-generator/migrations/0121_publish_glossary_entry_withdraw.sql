-- 0121 · publish 소유 · 글로서리 등재 철회 표시 — 컬럼 3열 + 철회 함수 + `v_glossary` 개정
--
-- 존재 이유: 등재에 역방향이 없다. 어드민이 할 수 있는 것은 표기를 **다른 값으로 고치는 것**뿐이라
-- 「이 표면은 등재하지 말라」를 표현할 수단이 없었다. 오등재가 이름이 아닌 표면에 붙었을 때 —
-- 원작 문서가 이름 없는 인물을 부르는 서술구가 인물 엔티티로 민팅돼 음차가 등재된 실측이 그것이다 —
-- 무엇으로 덮든 그 값이 강제 주입·표기 교체·마스킹 표면으로 계속 들어간다. 고쳐 쓸 표기 자체가
-- 없는 행이라 교정 채널로는 원리적으로 멈출 수 없다.
--
-- 백킹 raw 테이블 `glossary_entry`는 **process 소유**(0012)지만 축을 정한 것이 계약 표면이라 컬럼도
-- 여기서 얹는다(0096·0103 선례 — 행위자·철회 축이 타 슬라이스 소유 열을 가로질렀다).
--
-- ⚠️ **행을 지우지 않는다.** 철회는 삭제가 아니라 표시다. 근거가 둘이다: ⓐ 「누가 언제 왜 물렀나」가
--    남아야 재등재 판단의 감사가 성립한다(0103과 같은 계보). ⓑ 파이프라인의 **완결도 판정이 행 존재를
--    센다** — 지우면 다음 잡이 그 엔티티를 미달로 보고 같은 표기를 다시 산출한다(물린 표기가 매 잡
--    되살아나는 진동).
-- ⚠️ 철회 시각과 철회자는 함께만 의미가 있다 — 등록 철회·수기 사전 철회와 같은 규율(CHECK로 못 박는다).
-- ⚠️ **철회분은 파이프라인 소비에서 빠진다**: localize 강제 주입·gate② 표기 교체·마스킹 표면·자막
--    표면 연결이 전부 이 행을 건너뛰고, 그 표면은 등재가 없는 자리로 돌아가 프로즈 번역의 일반 경로로
--    흐른다. 표시만 하고 소비가 그대로면 물렀다고 믿는 표기가 다음 뷰에 그대로 나온다.
-- ⚠️ **기계 재산출은 철회를 풀지 못한다**: 산출 upsert(`write_glossary_entry`)의 SET 목록에 이 3열이
--    없다. 해제는 사람의 새 판정 하나뿐이다 — 표기 수기 교정(= 재등재)이 스탬프를 지운다.
-- ⚠️ 어드민 읽기 표면(`v_glossary`)은 반대로 **철회분까지 싣는다**(기본 모수 유지 — 화면이 필터한다).
--    무엇을 물렀는지 안 보이면 재등재 판단이 서지 않고, 철회가 애초에 없던 등재와 구분되지 않는다.
-- ⚠️ 0012는 불변 장부라 컬럼·제약은 이 신규 번호의 `ALTER`로 얹는다(README 규약 · 선례 0028·0087·0103).

-- ══════════════════════════════════════════════════════════════════════
-- ① 철회 스탬프 3열(재적용 멱등)
-- ══════════════════════════════════════════════════════════════════════
ALTER TABLE glossary_entry
    ADD COLUMN IF NOT EXISTS withdrawn_at TIMESTAMPTZ;   -- NULL = 등재 유효(소비 대상)

ALTER TABLE glossary_entry
    ADD COLUMN IF NOT EXISTS withdrawn_by TEXT;          -- 철회자(어드민 이름 — 0096 축)

ALTER TABLE glossary_entry
    ADD COLUMN IF NOT EXISTS withdraw_reason TEXT;       -- 자유 서식 사유(소화 불가 — 감사 전용)

ALTER TABLE glossary_entry
    DROP CONSTRAINT IF EXISTS glossary_entry_withdrawn_ck;
ALTER TABLE glossary_entry
    ADD CONSTRAINT glossary_entry_withdrawn_ck
        CHECK ((withdrawn_at IS NULL) = (withdrawn_by IS NULL));

-- ══════════════════════════════════════════════════════════════════════
-- ② contract.withdraw_glossary_entry — 등재의 역방향
-- ══════════════════════════════════════════════════════════════════════
-- 대상 지목은 **entity_id**다(수기 사전이 원 표면을 쓰는 것과 갈린다): 이 표의 유일성 축이
-- `(anime_id, entity_id)`이고, 어드민 화면(`v_glossary`)이 읽는 행 키가 그 값이다. 표면으로 지목하면
-- 같은 표면을 가진 엔티티 행과 용어 행이 한 번에 걸려 지목하지 않은 등재까지 물린다.
--
-- ⚠️ **미등재 대상의 철회는 명시 거부**다. 없는 등재를 물렀다고 성공을 돌려주면 어드민은 오타로 친
--    키에 대해서도 「철회했다」는 응답을 받는다(위장 성공 금지 — 0088·0089·0103 동형).
-- ⚠️ **재철회는 최초 스탬프를 유지**하고 성공을 돌려준다(멱등). 반환은 「호출이 무언가를 바꿨는가」가
--    아니라 「이 등재가 철회 상태인가」다 — 두 번째 호출을 실패로 돌리면 정합 재수행이 오류가 되고,
--    스탬프를 덮으면 「누가 언제 처음 물렀나」라는 감사의 값이 사라진다.
-- ⚠️ 계약 관례상 행위자는 필수인데 PG는 기본값 있는 파라미터 뒤에 기본값 없는 파라미터를 두지 못한다
--    → 선례대로 DEFAULT NULL + 본문 NOT NULL 강제(0045·0088·0103).
-- ⚠️ SECURITY DEFINER: 어드민 서버에는 raw `glossary_entry` 권한이 없다(부패 방지 계층).
CREATE OR REPLACE FUNCTION contract.withdraw_glossary_entry(
    anime_id BIGINT,
    entity_id TEXT,
    actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts     TIMESTAMPTZ := now();
    already_at TIMESTAMPTZ;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(철회자 감사)';
    END IF;
    IF entity_id IS NULL OR btrim(entity_id) = '' THEN
        RAISE EXCEPTION '철회 대상 키가 비었다(계약 검증)';
    END IF;

    SELECT ge.withdrawn_at INTO already_at
      FROM glossary_entry ge
     WHERE ge.anime_id = withdraw_glossary_entry.anime_id
       AND ge.entity_id = btrim(withdraw_glossary_entry.entity_id)
       FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION '등재되지 않은 대상은 철회할 수 없다: anime_id=%, entity_id=%',
            withdraw_glossary_entry.anime_id, entity_id;
    END IF;

    IF already_at IS NOT NULL THEN
        RETURN true;  -- 이미 철회 상태 — 최초 스탬프 유지(멱등).
    END IF;

    UPDATE glossary_entry ge
       SET withdrawn_at    = now_ts,
           withdrawn_by    = btrim(withdraw_glossary_entry.actor_name),
           withdraw_reason = withdraw_glossary_entry.reason,
           -- 등재 내용이 바뀐 시각이다 — 갱신하지 않으면 재물질화 판별·검수 정렬이 철회를 모른다.
           updated_at      = now_ts
     WHERE ge.anime_id = withdraw_glossary_entry.anime_id
       AND ge.entity_id = btrim(withdraw_glossary_entry.entity_id);
    RETURN true;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- ③ contract.v_glossary 개정 — 철회 상태 노출(추가형)
-- ══════════════════════════════════════════════════════════════════════
-- 0114 정의를 **전문 교체**한다(`CREATE OR REPLACE VIEW` — 어드민 GRANT 보존). 기존 컬럼은 이름·타입·
-- 순서 그대로 두고 **끝에만** 붙인다(소비자 DTO 보존 규율 — 0100 서두). 산출식·정렬·모수는 한 줄도
-- 다르지 않다.
--
-- 철회분을 모수에서 빼지 않는다: 뺐다면 어드민 화면에서 그 행이 통째로 사라져 「무엇을 물렀는지」를
-- 볼 자리가 없고, 재등재(= 표기 교정) 대상으로 고를 수조차 없다 — 0114가 검수 대상만 싣는 표면을
-- 걷어낸 것과 같은 판단이다. 갈래는 술어가 아니라 산출 열이 답한다.
--
-- `needs_review`는 철회를 보지 않는다: 그 열의 뜻은 「사람이 볼 표기인가」이고 철회 행의 표기는 이미
-- 사람이 봤다 — 다만 화면이 철회분을 처리 대기로 세지 않도록 갈래 열을 함께 낸다.
CREATE OR REPLACE VIEW contract.v_glossary AS
SELECT
    ge.entity_id,
    ge.anime_id,
    ge.surface_en,
    ge.display_ko,
    ge.is_person,
    ge.provenance,
    ge.match_stage,
    ge.exposure_count,
    -- 첫 등장 통산 회차(0104 산출식 그대로 — NULL = delta 참조 없음).
    (SELECT min(dv.episode_ordinal)
       FROM delta_fact df
       JOIN delta_version dv
         ON dv.delta_version_id = df.delta_version_id
       JOIN delta_active_pointer ap
         ON ap.anime_id = dv.anime_id
        AND ap.episode_ordinal = dv.episode_ordinal
        AND ap.block = dv.block
        AND ap.active_version = dv.version      -- 활성 체인만(철회된 옛 버전의 등장 배제)
      WHERE dv.anime_id = ge.anime_id
        AND df.fold_key = ge.entity_id) AS first_appearance_ordinal,
    cc.converged AS canon_conflict,   -- 등재가 품은 비정본 표기의 수렴본(NULL = 모순 없음)
    -- 검수 필요 표시 — 종전 큐의 술어를 열로 옮긴 값이다. 자동 산출 표기는 사람이 확인해야 하고,
    -- 모순이 관측된 행은 유래 불문 사람이 봐야 한다(사람이 등재한 정본도 파생 등재가 품은 비정본
    -- 표기를 만든다). 이 열이 거짓인 행은 보여 줄 사실이지 처리할 일이 아니다.
    (ge.provenance = 'llm-generated' OR cc.converged IS NOT NULL) AS needs_review,
    (ge.withdrawn_at IS NOT NULL) AS is_withdrawn,  -- 산출값 — 교정이 스탬프를 지우면 자동 해소
    ge.withdrawn_at,
    ge.withdrawn_by,    -- 철회자(어드민 이름)
    ge.withdraw_reason
FROM glossary_entry ge
LEFT JOIN LATERAL (
    SELECT c ->> 'converged' AS converged
    FROM view_review_reason r
    CROSS JOIN LATERAL jsonb_array_elements(COALESCE(r.detail -> 'conflicts', '[]'::jsonb)) AS c
    WHERE r.anime_id = ge.anime_id
      AND r.reason_kind = 'canon'
      AND ge.display_ko IS NOT NULL
      AND c ->> 'canon' = ge.display_ko
    LIMIT 1                          -- 뷰마다 같은 값이 반복 기록된다(한 건이 전부를 말한다)
) cc ON true
ORDER BY ge.exposure_count DESC;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(계약 스키마만, raw 테이블 미부여)
-- ══════════════════════════════════════════════════════════════════════
-- 읽기 뷰는 이름이 그대로라 기존 GRANT가 유지된다(재부여 불요 — 전문 교체가 객체를 갈아치우지 않는다).
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION
            contract.withdraw_glossary_entry(BIGINT, TEXT, TEXT, TEXT) TO yris_admin_api;
    END IF;
END $$;
