-- 0159 · publish 소유 · contract.v_review_queue 전문 교체 — 원어 형제 판정·지적 가산
--
-- 사실 충실성 축이 원어 심판 소관이 되면서(번역 중의성 오탐 차단) 지적이 원어 행에만 남는데,
-- 검수는 KO 화면에서 하고 KO 승인이 EN을 동반 승인한다 — 원어 지적을 못 본 채 승인이 성립한다.
-- 번역 행에 원어 형제 활성 판의 판정·정지 사유·지적 3열을 가산한다(원어 행은 NULL, 종전 열 불변).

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
    CASE                                   -- 하네스 뷰층 판정 — 원천은 행 스탬프(조인 아님)
        WHEN mv.harness_stop_reason = '' THEN NULL
        -- 무판정은 판정이 아니다(0143 규율 — 모르는 것을 판정으로 읽지 않는다). 인프라 장애
        -- 구간의 뷰를 fail로 라벨하면 검수자가 품질 불합격으로 오독한다. 사유 열은
        -- judge_unavailable을 그대로 실어 「왜 판정이 없는가」를 말한다.
        WHEN mv.harness_stop_reason = 'judge_unavailable' THEN NULL
        WHEN mv.harness_stop_reason = 'pass' THEN 'pass'
        ELSE 'fail'
    END AS quality_decision,
    NULLIF(mv.harness_stop_reason, '') AS quality_stop_reason,
    -- 지적 목록은 **내용 축**(그 프로즈 해시의 최신 채점)이고 판정·사유는 **판 축**(활성 판의
    -- 스탬프)이다. 판 되돌리기 뒤에는 둘이 다른 채점 세대를 말할 수 있다 — 지적은 참고 축이라
    -- 이 갈림을 허용한다(판정의 정본은 언제나 스탬프).
    qr.findings    AS quality_findings,    -- criterion별 지적(fail의 사유 — 참고 축, 조인 유래)
    hr.reason_code AS harness_reason_code,          -- 하네스 신호 사유(repaired·k_reached…)
    hr.detail      AS harness_reason_detail,        -- 시도 라운드·채택 여부·지적 목록
    fb.reason_code AS forward_bleed_reason_code,    -- 전방 누출 신호 사유
    fb.detail      AS forward_bleed_reason_detail,  -- delta별 (회차·줄 앵커·인용 검증)
    iso.reason_code AS isolation_reason_code,       -- 격리 사유(schema_reject·oversize…)
    iso.detail      AS isolation_reason_detail,
    mv.generated_trace_id,                          -- 이 행을 낸 런의 관측 좌표(NULL = 배선 전 산출)
    length(mv.payload::text)::int AS payload_len,   -- 게시본 본문 길이(문자 수 — 서버 산출)
    mv.version,                                     -- 지금 유효한 판 번호(되돌리기 화면 입구)
    mv.admin_edited,                                -- 이 판이 사람 직접 교정본인가
    -- 누출 근거 번역(자막 원문 비저장 대응): 증거의 (미래 회차, 줄)을 그 줄에서 파생된 저장
    -- 사실로 바꿔 보여준다 — 검수자는 줄 번호가 아니라 「미래의 어떤 사실이 앞질러 실렸나」를
    -- 읽는다. 파생 사실은 저장 가능 분류라 원문 비저장 규율과 무저촉. source는 현재 자막 축뿐
    -- (누출 증거 자체가 미래 자막 대조 산출)이며 위키 유래 근거 축이 생기면 값이 늘어난다.
    fbe.facts      AS forward_bleed_evidence_facts,
    -- 원어(EN) 형제의 판정·지적(번역 행 전용 — 원어 행은 NULL). KO 승인이 EN을 동반 승인하는
    -- 구조에서 KO 화면만 보는 검수자가 원어 전용 지적(사실 충실성 축 — 원어 심판 소관)을 못
    -- 보면, 지적 미확인 승인이 성립한다. 형제 활성 판의 스탬프·지적을 이 행에 함께 싣는다.
    CASE
        WHEN sib.harness_stop_reason IS NULL OR sib.harness_stop_reason = '' THEN NULL
        WHEN sib.harness_stop_reason = 'judge_unavailable' THEN NULL
        WHEN sib.harness_stop_reason = 'pass' THEN 'pass'
        ELSE 'fail'
    END AS source_quality_decision,
    NULLIF(sib.harness_stop_reason, '') AS source_quality_stop_reason,
    sqr.findings AS source_quality_findings

FROM materialized_view mv
JOIN materialized_view_active ap
    ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
   AND ap.lang = mv.lang AND ap.block_type = mv.block_type
   AND ap.active_version = mv.version                  -- 활성 판만(지나간 판은 검수 대상이 아니다)
LEFT JOIN LATERAL (
    SELECT jsonb_agg(DISTINCT jsonb_build_object(
               'future_ordinal', sf.episode_ordinal,
               'line', ev.line,
               'source', 'subtitle',
               'fact_type', sf.fact_type,
               'content', sf.content)) AS facts
      FROM view_review_reason rr
      CROSS JOIN LATERAL jsonb_array_elements(COALESCE(rr.detail -> 'deltas', '[]'::jsonb)) d
      CROSS JOIN LATERAL (SELECT (e ->> 'future_ordinal')::int AS future_ordinal,
                                 (e ->> 'line')::int AS line
                            FROM jsonb_array_elements(COALESCE(d -> 'evidence', '[]'::jsonb)) e) ev
      JOIN subtitle_fact sf
        ON sf.anime_id = rr.anime_id AND sf.episode_ordinal = ev.future_ordinal
       AND sf.is_active AND ev.line = ANY (sf.line_anchors)
     WHERE rr.anime_id = mv.anime_id AND rr.boundary_n = mv.boundary_n
       AND rr.lang = mv.lang AND rr.block_type = mv.block_type
       AND rr.view_version = mv.version AND rr.reason_kind = 'forward_bleed'
) fbe ON TRUE
LEFT JOIN materialized_view sib
    ON mv.lang <> 'en'
   AND sib.anime_id = mv.anime_id AND sib.boundary_n = mv.boundary_n
   AND sib.lang = 'en' AND sib.block_type = mv.block_type
   AND sib.version = (SELECT sap.active_version FROM materialized_view_active sap
                       WHERE sap.anime_id = mv.anime_id AND sap.boundary_n = mv.boundary_n
                         AND sap.lang = 'en' AND sap.block_type = mv.block_type)
LEFT JOIN LATERAL (
    SELECT q.findings
      FROM quality_review q
     WHERE q.layer = 'view'
       AND sib.anime_id IS NOT NULL
       AND q.anime_id = sib.anime_id
       AND sib.prose_input_hash <> ''
       AND q.target_content_id = sib.anime_id || ':' || sib.boundary_n || ':' || sib.lang
                                 || ':' || sib.block_type || '#' || sib.prose_input_hash
     ORDER BY q.created_at DESC
     LIMIT 1
) sqr ON true
LEFT JOIN LATERAL (
    SELECT q.findings
      FROM quality_review q
     WHERE q.layer = 'view'
       AND q.anime_id = mv.anime_id
       AND mv.prose_input_hash <> ''
       -- 결합 키 = 기록 측 `harness.quality_review.view_content_id`와 같은 조립(정본은 그 함수).
       AND q.target_content_id = mv.anime_id || ':' || mv.boundary_n || ':' || mv.lang
                                 || ':' || mv.block_type || '#' || mv.prose_input_hash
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

-- 롤 존재 가드 안에 둔다(다른 부여 전량과 같은 형태). 가드 없이 두면 어드민 롤이 아직 없는
-- 클러스터에서 이 문장이 예외를 내고, 적용기가 파일 순차 실행이라 뒤 연번이 통째로 안 붙는다.
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_review_queue TO yris_admin_api;
    END IF;
END $$;
