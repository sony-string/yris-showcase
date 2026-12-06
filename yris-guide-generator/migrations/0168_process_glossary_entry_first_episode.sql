-- 0168 · process 소유 · glossary_entry.first_episode + 등재 표면(contract.v_glossary) 첫 등장 보강
--
-- 용어 행(스윕·주제어 승격 — `{작품}:term:{표면}`)은 fold 키를 갖지 않아 등재 표면의 첫 등장 회차
-- 산출식(활성 delta 체인의 fold_key = entity_id 집계)이 항상 NULL이었다(실측: 진격의 거인 용어
-- 40행 전부). 스윕은 원문이 그 표면을 부른 회차 집합을 빈도 필터에 쓰고 버렸는데, 그 최솟값이 곧
-- 용어의 등장 회차다. 이 열은 그 값을 행에 싣는다(생산 시점의 결정적 산출 — LLM 무관).
--
-- 소비처는 둘이다. ① 이름 노출 정책이 로스터 행(ko.wikipedia 인물 목록 — 회차 정보가 없는 목록)의
-- 노출 근거로 읽는다: 같은 EN 표면의 용어가 그 회차에 이미 원문에 나왔으면 그 이름은 그때 공개된
-- 것이다(「갑주의 거인」↔「Armored Titan」이 근거를 못 찾아 전 회차 마스킹으로 남던 자리).
-- ② 등재 표면의 first_appearance_ordinal — 종전 산출식(엔티티 행)이 NULL일 때만 이 열로 보충한다
-- (엔티티 행은 종전 값 그대로 — 두 축이 다투지 않는다).
--
-- 기존 행은 NULL이다(backfill 없음): 다음 잡의 글로서리 재산출이 채운다(값은 그 실행의 스윕 산출).
-- 엔티티 행·수기 사전 행은 NULL로 남는다(용어 행 전용 축).
ALTER TABLE glossary_entry
    ADD COLUMN IF NOT EXISTS first_episode INTEGER;

-- 등재 표면 — 0124 정의 전문에 COALESCE 한 줄만 더한다(컬럼 이름·순서·타입 불변 — CREATE OR REPLACE
-- 계약). 뒤에 오는 정의는 이 산출식을 그대로 이어야 한다.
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
    -- 첫 등장 통산 회차 — 엔티티 행은 활성 delta 체인 집계(0104 산출식), 그 값이 없는 용어 행은
    -- 생산이 실은 회차(0168). NULL = 둘 다 없음(delta 참조 없음 + 회차 미확보).
    COALESCE(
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
            AND df.fold_key = ge.entity_id),
        ge.first_episode
    ) AS first_appearance_ordinal,
    cc.converged AS canon_conflict,   -- 등재가 품은 비정본 표기의 수렴본(NULL = 모순 없음)
    (ge.provenance = 'llm-generated' OR cc.converged IS NOT NULL) AS needs_review,
    (ge.withdrawn_at IS NOT NULL) AS is_withdrawn,  -- 산출값 — 교정이 스탬프를 지우면 자동 해소
    ge.withdrawn_at,
    ge.withdrawn_by,    -- 철회자(어드민 이름)
    ge.withdraw_reason,
    ge.superseded_display_ko            -- 교정으로 밀려난 옛 표기 목록(0034 — 현 표기 비포함 CHECK)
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
