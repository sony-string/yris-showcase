-- 0173 · publish 소유 · 등재 표면(contract.v_glossary)의 첫 등장 회차를 병합 무리 단위로
--
-- 같은 사람이 표기별로 갈린 엔티티는 병합 간선(`entity.merged_into`, 0171)으로 이어지고 행은 지워지지
-- 않는다. 글로서리 행은 이름마다 그 이름을 가진 물리 엔티티에 달려 있는데, 병합 뒤 새로 추출된 사실은
-- 대표 id로 들어오고 옛 사실은 원천 id에 남는다. 종전 산출식(`fold_key = entity_id`)은 자기 키의
-- 사실만 세어, 병합 무리의 행마다 첫 등장이 늦거나 NULL로 보였다(검수 큐 정렬·근거가 어긋난다).
--
-- 무리 = 그 id에서 간선을 따라 올라간 대표 + 대표로 접히는 전원(재귀 — 깊이 16까지, 0171 트리거와 같은
-- 상한). 간선이 없으면 자기 자신 하나다. 뷰는 0168 정의 전문에서 그 조건 하나만 바꾼다(컬럼 이름·
-- 순서·타입 불변). 함수로 빼지 않는다 — 뷰 안의 함수는 뷰 사용자 권한으로 돌아 admin 계정이 raw
-- `entity`를 못 읽는다(뷰 본문의 표 접근은 뷰 소유자 권한이다).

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
    -- 첫 등장 통산 회차 — 엔티티 행은 활성 delta 체인 집계(0104 산출식 — 병합 무리 전원의 키로,
    -- 0173), 그 값이 없는 용어 행은 생산이 실은 회차(0168). NULL = 둘 다 없음.
    COALESCE(
        (SELECT min(dv.episode_ordinal)
           FROM (
                -- 무리 id 집합을 먼저 세우고 fold_key 색인으로 잇는다(IN 조건 안의 재귀는 색인을 못
                -- 타 delta_fact 전량을 행마다 훑는다 — 무리 조인은 색인 조회 몇 번이다).
                WITH RECURSIVE up(id, next_id, depth) AS (
                    SELECT e.entity_id, e.merged_into, 0 FROM entity e WHERE e.entity_id = ge.entity_id
                    UNION ALL
                    SELECT e.entity_id, e.merged_into, up.depth + 1
                      FROM entity e JOIN up ON e.entity_id = up.next_id
                     WHERE up.depth < 16
                ),
                down(id, depth) AS (
                    SELECT id, 0 FROM up WHERE next_id IS NULL
                    UNION ALL
                    SELECT e.entity_id, down.depth + 1
                      FROM entity e JOIN down ON e.merged_into = down.id
                     WHERE down.depth < 16
                )
                SELECT id FROM down
                UNION
                SELECT ge.entity_id
           ) grp(id)
           JOIN delta_fact df
             ON df.fold_key = grp.id
           JOIN delta_version dv
             ON dv.delta_version_id = df.delta_version_id
           JOIN delta_active_pointer ap
             ON ap.anime_id = dv.anime_id
            AND ap.episode_ordinal = dv.episode_ordinal
            AND ap.block = dv.block
            AND ap.active_version = dv.version      -- 활성 체인만(철회된 옛 버전의 등장 배제)
          WHERE dv.anime_id = ge.anime_id),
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
