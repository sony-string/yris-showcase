-- 0124: v_glossary 이전 표기 이력 노출 — superseded_display_ko.
--
-- 존재 이유: 표기 교정이 소화되면 옛 표기가 glossary_entry.superseded_display_ko(0034)에 쌓이는데
-- 뷰가 이를 내보내지 않아, 검수 화면의 표기 행 편집기가 "이전 표기 N건" 이력을 보여 줄 재료가
-- 없었다(실검수 스냅샷에서 이 필드가 비어 목업이 빈 배열을 지어 넣었다). 교정 이력은 "이 표기가
-- 왜 지금 이 값인가"를 되짚는 검수 재료라 감사 축과 같은 결이다. 무판정 스칼라 노출 — 판정
-- 산출식(첫 등장·모순·검수 필요)은 종전 정의 그대로이고, 새 컬럼은 끝에만 붙는다.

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
    ge.withdraw_reason,
    -- ── 0124 추가분(끝에만 — CREATE OR REPLACE 컬럼 순서 계약) ──────────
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
