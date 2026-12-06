-- 0119 · materialize 소유 · view_review_reason(0101)에 판 축 + 검수 표면의 사유 신선도 술어
--
-- 실측 결함: 재생성으로 3판이 활성인데 검수 큐의 격리 사유 칸에 2판 시절 `schema_reject`가 그대로
-- 떠 있었다. 지금 나가는 산출에는 없는 결손을 화면이 계속 지목하는 상태다 — 검수자는 그 뷰를
-- 몇 번을 다시 봐도 사유에 해당하는 것을 찾지 못한다.
--
-- 왜 생기는가: 사유 행의 키가 뷰 4튜플(+종류)뿐이라 **판을 모른다**. 사유 적재는 물질화가 뷰 행을
-- 쓴 직후 그 뷰의 사유 전량을 교체하는 형태인데, 새 판을 쓰고 사유 적재까지 가지 못한 경로(적재
-- 중단·사유 슬롯 미주입 조립)가 하나라도 있으면 옛 판의 사유가 그대로 남는다. 그리고 남은 순간
-- 그것을 걸러낼 축이 어디에도 없다 — 표면이 4튜플로만 조인하므로 낡았다는 사실 자체가 데이터에
-- 없다.
--
-- 그래서 사유 행에 **그 사유가 설명하는 판**을 적는다(0109가 뷰 행에 세운 판 축과 같은 값). 노출은
-- 그 값이 활성 판과 같을 때만이다. 적재가 빠진 판은 사유 칸이 NULL로 뜨고, 그것이 사실이다 —
-- 「이 판에 대해 기록된 사유가 없다」. 낡은 사유를 그 판의 설명으로 내주는 쪽이 거짓이다.
--
-- 왜 판별 사유를 쌓지 않는가(행이 판마다 누적되지 않는다): 사유의 수명은 여전히 뷰 행 하나다.
-- 적재 계약(4튜플 단위 전량 교체)을 그대로 두고 판 번호만 얹는다 — 판별 이력이 필요한 자리는
-- 판 목록 뷰이고, 사유 표는 「지금 이 판이 왜 검수 대상인가」를 답하는 자리다.
--
-- ⚠️ 비차단은 그대로다: 이 열도 게이팅 근거가 아니다. 게시 판정 권위는 gate①·②와 격리 마커에 있다.

-- ══════════════════════════════════════════════════════════════════════
-- ① view_review_reason.view_version — 이 사유가 설명하는 판
-- ══════════════════════════════════════════════════════════════════════
-- NULL 허용이다. 이 열이 생기기 전에 쓰인 행은 **어느 판의 사유인지 모른다** — 모르는 것을 지어내
-- 채우면(예: 지금 활성 판으로 일괄 백필) 이 마이그레이션이 고치려던 바로 그 거짓말을 데이터에
-- 박제한다. 귀속 불명은 노출되지 않고, 다음 물질화가 그 뷰의 사유를 판 번호와 함께 다시 적는다.
ALTER TABLE view_review_reason ADD COLUMN IF NOT EXISTS view_version INTEGER;

ALTER TABLE view_review_reason DROP CONSTRAINT IF EXISTS view_review_reason_version_ck;
ALTER TABLE view_review_reason
    ADD CONSTRAINT view_review_reason_version_ck
    CHECK (view_version IS NULL OR view_version >= 1);

-- 백필 — **판이 하나뿐인 뷰만**. 그 뷰의 사유는 그 판의 사유일 수밖에 없다(다른 판이 없다).
-- 판이 여럿인 뷰는 어느 판에서 적힌 사유인지 알 방법이 없으므로 NULL로 남긴다. 실측 결함이 난
-- 자리가 정확히 이쪽이라, 여기서 최신 판을 찍으면 낡은 사유가 새 판의 사유로 승격된다.
UPDATE view_review_reason r
   SET view_version = v.only_version
  FROM (
      SELECT anime_id, boundary_n, lang, block_type,
             min(version) AS only_version, count(*) AS versions
        FROM materialized_view
       GROUP BY anime_id, boundary_n, lang, block_type
  ) v
 WHERE r.view_version IS NULL
   AND v.versions = 1
   AND v.anime_id = r.anime_id AND v.boundary_n = r.boundary_n
   AND v.lang = r.lang AND v.block_type = r.block_type;

-- ══════════════════════════════════════════════════════════════════════
-- ② contract.v_review_queue 전문 교체 — 사유 3종 조인에 판 술어
-- ══════════════════════════════════════════════════════════════════════
-- 0110 정의 그대로에 조인 조건 한 줄씩만 는다(컬럼 구성·순서 불변 — 소비자 DTO 무영향).
-- LEFT JOIN이라 판이 어긋난 사유는 행을 지우지 않고 그 칸만 NULL이 된다.
CREATE OR REPLACE VIEW contract.v_review_queue AS
SELECT
    mv.anime_id,
    mv.boundary_n,
    mv.lang,
    mv.block_type,
    mv.status,
    mv.signal_forward_bleed,
    mv.signal_harness,
    mv.signal_enriched_auto,
    mv.signal_name_auto,
    mv.signal_masking_fallback,
    mv.signal_isolation,
    mv.payload AS payload_preview,         -- 스포일러-세이프 미리보기(진단 필드 부재)
    mv.mask_token_count,                   -- 게시본에 남은 마스킹 토큰 수(과차단 실측)
    mv.masked_surfaces,                    -- 그 마스킹을 일으킨 표면 목록(gate①·② 합집합)
    mv.released_by,                        -- 검역 해제자(사람-필수 해제 감사 — 어드민 이름)
    mv.released_at,
    mv.quarantine_confirmed_by,            -- 검역 유지 확인자(정탐 라벨 수확 채널)
    mv.quarantine_confirmed_at,
    qr.decision    AS quality_decision,    -- 하네스 뷰층 판정(pass|fail, NULL = 미채점)
    qr.stop_reason AS quality_stop_reason,
    qr.findings    AS quality_findings,    -- criterion별 지적(fail의 사유 — 참고 축)
    hr.reason_code AS harness_reason_code,          -- 하네스 신호 사유(repaired·k_reached…)
    hr.detail      AS harness_reason_detail,        -- 시도 라운드·채택 여부·지적 목록
    fb.reason_code AS forward_bleed_reason_code,    -- 전방 누출 신호 사유
    fb.detail      AS forward_bleed_reason_detail,  -- delta별 (회차·줄 앵커·인용 검증)
    iso.reason_code AS isolation_reason_code,       -- 격리 사유(schema_reject·oversize…)
    iso.detail      AS isolation_reason_detail,
    mv.generated_trace_id,                          -- 이 행을 낸 런의 관측 좌표(NULL = 배선 전 산출)
    length(mv.payload::text)::int AS payload_len,   -- 게시본 본문 길이(문자 수 — 서버 산출)
    mv.version                                      -- 지금 유효한 판 번호(되돌리기 화면 입구)
FROM materialized_view mv
JOIN materialized_view_active ap
    ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
   AND ap.lang = mv.lang AND ap.block_type = mv.block_type
   AND ap.active_version = mv.version                  -- 활성 판만(지나간 판은 검수 대상이 아니다)
LEFT JOIN LATERAL (
    SELECT q.decision, q.stop_reason, q.findings
      FROM quality_review q
     WHERE q.layer = 'view'
       AND q.anime_id = mv.anime_id
       AND mv.prose_input_hash <> ''
       AND q.target_content_id = mv.prose_input_hash
     ORDER BY q.created_at DESC
     LIMIT 1
) qr ON true
LEFT JOIN view_review_reason hr
    ON hr.anime_id = mv.anime_id AND hr.boundary_n = mv.boundary_n
   AND hr.lang = mv.lang AND hr.block_type = mv.block_type
   AND hr.reason_kind = 'harness'
   AND hr.view_version = mv.version    -- 지금 나가는 판의 사유만(옛 판 사유는 이 칸을 채우지 않는다)
LEFT JOIN view_review_reason fb
    ON fb.anime_id = mv.anime_id AND fb.boundary_n = mv.boundary_n
   AND fb.lang = mv.lang AND fb.block_type = mv.block_type
   AND fb.reason_kind = 'forward_bleed'
   AND fb.view_version = mv.version
LEFT JOIN view_review_reason iso
    ON iso.anime_id = mv.anime_id AND iso.boundary_n = mv.boundary_n
   AND iso.lang = mv.lang AND iso.block_type = mv.block_type
   AND iso.reason_kind = 'isolation'
   AND iso.view_version = mv.version;

-- ══════════════════════════════════════════════════════════════════════
-- ③ contract.v_canon_review_queue 전문 교체 — 같은 술어
-- ══════════════════════════════════════════════════════════════════════
-- 0110 정의 그대로에 판 술어 한 줄. 이쪽은 사유 표에서 출발하는 INNER JOIN이라 판이 어긋난 관측은
-- 칸이 아니라 **행**이 빠진다 — 지나간 판의 표기 관측이 지금 뷰의 관측인 것처럼 큐에 서지 않는다.
--
-- 등재 표면(v_glossary)의 표기 모순 칸은 여기 따라오지 않는다: 그 값이 말하는 것은 **등재끼리의**
-- 모순(정본 ↔ 파생 등재)이라 어느 판에서 관측됐는지와 무관하게 참이다. 판 술어를 걸면 그 모순이
-- 판 하나의 사건인 것처럼 좁아진다.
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
   AND r.view_version = mv.version    -- 그 판의 관측만(귀속 불명 사유는 큐에 서지 않는다)
JOIN materialized_view_active ap
    ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
   AND ap.lang = mv.lang AND ap.block_type = mv.block_type
   AND ap.active_version = mv.version
WHERE r.reason_kind = 'canon'
ORDER BY r.anime_id, r.boundary_n, r.block_type, r.lang;
