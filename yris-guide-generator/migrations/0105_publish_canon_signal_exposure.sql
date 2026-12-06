-- 0105 · publish 소유 · 현지화 정본 신호의 계약 노출 — 사유 종류 확장 + 읽기 뷰 2종
--
-- 한국어 정본 규율(표기 치환·문체 검사)은 관측을 내고도 그것을 적을 자리가 없었다. 치환하지 못한
-- 표기도, 정본이 아예 없는 등재도, 존댓말 종결도, 등재끼리의 모순도 산출된 자리에서 사라졌다 —
-- 저장이 없으니 계약 뷰도 없고, 어드민 화면에서는 그 축이 통째로 빈자리였다. 사유 표(0101)에
-- 종류 하나를 더해 관측을 앉히고, 그 위에 읽기 표면을 얹는다.
--
-- ⚠️ **참고(비차단)**: 여기 실리는 값은 게이팅 근거가 아니다. 표기 흔들림도 존댓말 종결도
--    스포일러가 아니라 편집 품질이라, 게시 판정 권위는 gate①·②와 격리 마커에 그대로 있다.
-- ⚠️ **추가형**: 기존 컬럼·행 의미를 바꾸지 않는다. 큐 뷰는 열 말미 추가라 종전 소비자 좌표가
--    불변이고, `CREATE OR REPLACE`가 기존 GRANT를 보존한다.

-- ══════════════════════════════════════════════════════════════════════
-- ① view_review_reason 사유 종류 확장(0101 추가형)
-- ══════════════════════════════════════════════════════════════════════
-- 정본 관측을 별도 표가 아니라 사유 표에 싣는 이유: 격자가 이미 같다(뷰 4튜플)이고, 수명도 같아야
-- 한다 — 재물질화로 표기가 수렴하면 그 관측도 함께 사라져야 화면이 거짓말을 하지 않는다. 사유 표의
-- 교체 규율(뷰 4튜플 단위 전량 교체)이 그 수명을 이미 집행한다.
ALTER TABLE view_review_reason
    DROP CONSTRAINT IF EXISTS view_review_reason_reason_kind_check;
ALTER TABLE view_review_reason
    ADD CONSTRAINT view_review_reason_reason_kind_check
    CHECK (reason_kind IN ('harness', 'forward_bleed', 'isolation', 'canon'));

-- ══════════════════════════════════════════════════════════════════════
-- ② v_canon_review_queue(소비) — 정본 표기·문체 관측(비차단)
-- ══════════════════════════════════════════════════════════════════════
-- 자문 표면(0060 계열)의 관례를 따르되 별도 뷰로 세운다. 기존 두 자문 뷰는 각각 `semantic_review`·
-- `entity_suspicion`을 원천으로 삼아 정본 관측을 실을 행이 없고, 게시 검수 큐는 상태·게이트 축이라
-- 게시를 막는 신호와 막지 않는 관측이 한 행에 뒤섞인다(어드민이 둘을 같은 무게로 읽게 된다).
--
-- 모수는 **관측이 있는 뷰만**이다: 정본대로 나간 뷰까지 실으면 큐가 "번역된 뷰 목록"이 돼 신호가
-- 묻힌다(자문 큐가 통과분을 빼는 것과 같은 규율). 사유 행의 존재 자체가 모수다.
--
-- 컬럼 구성은 어드민이 손댈 곳을 가르는 최소 재료다: `canon_reason_code`가 먼저 볼 축을 가리키고
-- 4축은 관측 전량을 각자 낸다(코드 하나로 접으면 나머지 축이 화면에서 사라진다). `canon_lines`는
-- 기록 시점에 만들어 둔 사람이 읽을 줄이다 — 화면마다 다시 조립하면 문면이 갈린다.
-- `status`를 함께 싣는 이유는 같은 관측이라도 게시된 뷰와 draft 뷰는 급한 정도가 다르기 때문이다.
CREATE OR REPLACE VIEW contract.v_canon_review_queue AS
SELECT
    r.anime_id,
    r.boundary_n,
    r.lang,
    r.block_type,
    mv.status,
    r.reason_code                                        AS canon_reason_code,
    COALESCE(r.detail -> 'misses', '[]'::jsonb)          AS canon_misses,
    COALESCE(r.detail -> 'ambiguous', '[]'::jsonb)       AS canon_ambiguous,
    COALESCE(r.detail -> 'style_endings', '[]'::jsonb)   AS canon_style_endings,
    COALESCE(r.detail -> 'conflicts', '[]'::jsonb)       AS canon_conflicts,
    COALESCE(r.detail -> 'lines', '[]'::jsonb)           AS canon_lines,
    r.updated_at                                         AS observed_at
FROM view_review_reason r
JOIN materialized_view mv
    ON mv.anime_id = r.anime_id AND mv.boundary_n = r.boundary_n
   AND mv.lang = r.lang AND mv.block_type = r.block_type
WHERE r.reason_kind = 'canon'
ORDER BY r.anime_id, r.boundary_n, r.block_type, r.lang;

-- ══════════════════════════════════════════════════════════════════════
-- ③ v_glossary_queue 확장(0023 추가형) — 등재끼리의 모순을 등재 검수 큐에 싣는다
-- ══════════════════════════════════════════════════════════════════════
-- 파생 등재(전투명·사건명)는 생성 시점에 구성 요소의 정본을 참조하지 않아 자기 안에 비정본 표기를
-- 품는다(정본 '쉘즈 타운'인데 등재는 '셸즈 타운 해군 기지에서의 충돌'). 프로즈에 실린 그 문자열은
-- 치환 패스가 수렴시키지만 **글로서리 행 자체는 그대로 남는다** — 고칠 주체가 등재(process)라
-- 물질화 층이 손대지 않기 때문이다. 그래서 고치는 대신 어긋난 쌍을 관측으로 남기고, 그것을 읽을
-- 자리를 여기 둔다: 표기 교정 큐가 이미 그 행을 고치는 화면이다.
--
-- 새 뷰를 세우지 않는다 — 격자가 같고(글로서리 행) 할 일도 같다(등재 표기 교정). 별도 큐를 두면
-- 같은 행이 두 화면에 뜨고 어느 쪽에서 고쳐야 하는지가 갈린다.
--
-- 행 모수가 늘어난다: 종전 모수(llm-generated)에 **모순이 관측된 행**이 합류한다. 사람이 등재한
-- 정본도 파생 등재가 품은 비정본 표기를 만들 수 있고, 그 행은 검수 트리거가 없어 큐에 뜨지 않았다.
-- 기존 행의 의미는 불변이고 새 열은 말미 추가다.
--
-- 원천이 사유 표인 이유: 이 관측은 그 작품의 등재 집합만 보고 나오는 값이라 뷰마다 같고, 정본
-- 규율이 그것을 내는 유일한 자리가 물질화의 번역 경로다. 별도 저장 축을 신설하면 같은 관측이 두
-- 곳에서 갱신되고 둘이 갈리는 순간 어느 쪽이 사실인지 알 수 없다.
CREATE OR REPLACE VIEW contract.v_glossary_queue AS
SELECT
    ge.entity_id,
    ge.anime_id,
    ge.surface_en,
    ge.display_ko,
    ge.is_person,
    ge.provenance,
    ge.match_stage,
    ge.exposure_count,
    -- 첫 등장 통산 회차(0104 정의 그대로 — 이 뷰를 0104도 전문 교체했으므로, 여기서 빠뜨리면
    -- 나중 적용인 이 파일이 그 열을 지운다. NULL = delta 참조 없음).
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
    cc.converged AS canon_conflict   -- 등재가 품은 비정본 표기의 수렴본(NULL = 모순 없음)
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
WHERE ge.provenance = 'llm-generated'     -- 검수 큐 트리거(exact-match는 자동)
   OR cc.converged IS NOT NULL            -- 모순이 관측된 행은 유래 불문 사람이 봐야 한다
ORDER BY ge.exposure_count DESC;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 0023·0060과 같은 규율(contract 스키마만, raw 미GRANT)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_canon_review_queue TO yris_admin_api;
    END IF;
END $$;
