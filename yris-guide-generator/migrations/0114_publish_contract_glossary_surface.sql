-- 0114 · publish 소유 · contract 스키마 — 등재 표면을 전체 매핑 테이블로(`v_glossary` 신설,
-- `v_glossary_queue` 제거)
--
-- 존재 이유: 어드민의 「용어·표기」 화면이 답해야 하는 질문은 「이 작품의 KO 표기가 다 맞나」인데,
-- 종전 표면은 **검수 트리거가 걸린 행만** 실었다(자동 산출분 + 모순 관측분). 그래서 로스터로 확정된
-- 인물(루피·조로처럼 정확 대조로 붙은 표기)은 화면에 아예 나오지 않았고, 어드민은 「등재가 없는
-- 것」과 「등재가 있고 검수가 필요 없는 것」을 구분할 수 없었다 — 표기 교정을 하려면 먼저 현재 표기를
-- 봐야 하는데, 검수 대상이 아닌 행은 볼 자리가 없어 교정 대상으로 고를 수조차 없었다.
--
-- ⚠️ **이름에 queue를 쓰지 않는다.** 이 표면은 처리 대기 목록이 아니라 **등재 전체**다 — 검수가
--    필요 없는 행이 다수인 것이 정상이다. queue로 부르면 소비자가 "여기 있는 행 = 처리할 일"로 읽어
--    정상 등재가 미처리 건수로 집계된다(자막 매핑 통합 표면 0093과 같은 판단).
-- ⚠️ **모수는 `glossary_entry` 전 행**이다: 인물·비인물, 정확 대조·수기 등재·자동 산출 전부. 유래로
--    거르지 않는다 — 유래는 「검수가 필요한가」의 재료지 「등재인가」의 판별이 아니다.
-- ⚠️ **검수 대상 여부는 술어가 아니라 열(`needs_review`)로 낸다.** 종전 큐의 모수가 그 열의 참
--    갈래로 그대로 흡수되므로 화면은 필터 하나로 같은 목록을 얻는다(계약 뷰를 둘로 두지 않는 이유 =
--    같은 사실을 두 표면이 내면 「미처리 건수」가 표면마다 갈린다 — 0108 선례).
-- ⚠️ 그 열의 참 갈래는 **종전 큐의 술어 전량**이다(자동 산출분 + 모순 관측분). 모순 관측 행을 빼면
--    사람이 등재한 표기가 다른 정본과 어긋난 채로 화면에서 사라진다(0105가 그 행을 큐에 넣은 이유다).
-- ⚠️ 나머지 열은 0105 최종 정의를 **산출식 그대로** 승계한다(첫 등장 통산·등재 모순 수렴본 포함).
--    정렬도 그대로다 — 노출 빈도순이 곧 교정 우선순위다.

-- ══════════════════════════════════════════════════════════════════════
-- v_glossary(소비) — 작품의 KO 표기 등재 전체 + 검수 필요 표시
-- ══════════════════════════════════════════════════════════════════════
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
    (ge.provenance = 'llm-generated' OR cc.converged IS NOT NULL) AS needs_review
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
-- v_glossary_queue 제거 — 모수가 위 표면의 `needs_review` 갈래로 흡수됐다
-- ══════════════════════════════════════════════════════════════════════
-- 호환용 잔존을 두지 않는다: 두 표면이 같은 행을 내면 소비 화면이 어느 쪽을 보느냐로 갈리고,
-- 소비처(계약 스토어 접근자·실검수 스냅샷 덤프)는 이 커밋에서 함께 옮겼다(0108 선례).
-- ⚠️ 백킹 `glossary_entry`(0012, process 소유)는 건드리지 않는다 — 지우는 것은 뷰 하나뿐이다.
-- ⚠️ GRANT 정리 문장을 두지 않는다: 뷰 객체가 사라지면 그 객체에 딸린 권한도 함께 사라진다.
DROP VIEW IF EXISTS contract.v_glossary_queue;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 0023·0105와 같은 규율(contract 스키마만, raw 미GRANT)
-- ══════════════════════════════════════════════════════════════════════
-- 0023의 부여는 그 시점 객체 전량 대상이라 신규 뷰에는 걸리지 않는다(개별 부여가 필요하다).
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_glossary TO yris_admin_api;
    END IF;
END $$;
