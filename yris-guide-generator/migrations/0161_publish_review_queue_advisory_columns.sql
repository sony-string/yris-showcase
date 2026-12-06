-- 0161 · publish 소유 · contract.v_review_queue 전문 교체 — 환각 자문 열 가산
--
-- 환각 판정은 채점 행 → 뷰 사유(advisory_score)까지 왔지만 계약 표면에 조인이 없어 어드민 도달
-- 경로가 0이었다(0149가 「큐 노출 컬럼은 화면이 필요로 할 때 말미 추가」로 보류한 자리). 인용
-- 관문(플래그는 delta 본문 실재 인용이 있어야 선다)과 검산 인용 영속(0160)으로 이 신호가 검수할
-- 수 있는 것이 된 지금이 그 말미다. 전문 교체는 열을 **끝에만** 가산할 수 있어 두 열이 목록
-- 끝에 붙는다(종전 열 불변). 별도 자문 큐(canon 선례) 대신 검수 작업대 가산을 택한 근거: 환각은
-- 표기 관측이 아니라 전방 누출과 같은 내용 의심 축이라 같은 행에서 함께 보는 것이 검수 동선이고,
-- 차단과의 혼재 우려는 「짝 신호 열 없음 + 비차단 주석」으로 가른다.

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
    sqr.findings AS source_quality_findings,
    -- 환각 자문(비차단) — 사유 열 관례 그대로 {kind}_reason_code/detail 한 쌍. 짝이 되는
    -- signal_* 불리언은 **의도적으로 없다**(자문은 게시를 막지 않는다 — 차단 신호와 같은 무게로
    -- 읽지 말라는 뜻을 열 의미로 새긴다). detail의 deltas[].claims = 심판이 무근거라 지목해 코드
    -- 검산을 통과한 delta 발췌(파생문 — 자막 원문 비저장 무저촉, 0160 영속분).
    adv.reason_code AS advisory_score_reason_code,
    adv.detail      AS advisory_score_reason_detail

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
               'content', sf.content,
               -- 심판이 무근거라 지목한 delta 발췌(가산 감사 — 구 행은 빈 문자열). 좌표·사실
               -- 문면만으로는 「delta의 어느 서술이 걸렸는가」를 검수자가 볼 수 없었다.
               'delta_claim', COALESCE(ev.delta_claim, ''))) AS facts
      FROM view_review_reason rr
      CROSS JOIN LATERAL jsonb_array_elements(COALESCE(rr.detail -> 'deltas', '[]'::jsonb)) d
      CROSS JOIN LATERAL (SELECT (e ->> 'future_ordinal')::int AS future_ordinal,
                                 (e ->> 'line')::int AS line,
                                 (e ->> 'delta_claim') AS delta_claim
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
   AND iso.view_version = mv.version
LEFT JOIN view_review_reason adv
    ON adv.anime_id = mv.anime_id AND adv.boundary_n = mv.boundary_n
   AND adv.lang = mv.lang AND adv.block_type = mv.block_type
   AND adv.reason_kind = 'advisory_score'
   AND adv.view_version = mv.version;


-- 롤 존재 가드 안에 둔다(다른 부여 전량과 같은 형태).
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_review_queue TO yris_admin_api;
    END IF;
END $$;
