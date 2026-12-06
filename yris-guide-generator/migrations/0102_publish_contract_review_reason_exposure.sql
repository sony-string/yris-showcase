-- 검수 큐에 신호 사유 노출 — 신호(불리언)는 「봐야 하는가」만 답하고, 사유 표(0101
-- view_review_reason)는 「왜」를 답한다. 사유가 계약 표면에 실리지 않으면 어드민은 draft가
-- 왜 막혔는지 화면에서 볼 수 없다(저장은 있는데 도달 경로가 없는 공백 — 마스킹 스탬프와
-- 같은 부류라 같은 방식으로 닫는다). 사유 표의 PK가 (뷰 4튜플, reason_kind)라 유형별
-- LEFT JOIN은 행을 늘리지 않는다. 열은 말미 추가라 기존 소비자 좌표는 불변이고,
-- CREATE OR REPLACE가 기존 GRANT를 보존한다.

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
    iso.detail      AS isolation_reason_detail
FROM materialized_view mv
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
LEFT JOIN view_review_reason fb
    ON fb.anime_id = mv.anime_id AND fb.boundary_n = mv.boundary_n
   AND fb.lang = mv.lang AND fb.block_type = mv.block_type
   AND fb.reason_kind = 'forward_bleed'
LEFT JOIN view_review_reason iso
    ON iso.anime_id = mv.anime_id AND iso.boundary_n = mv.boundary_n
   AND iso.lang = mv.lang AND iso.block_type = mv.block_type
   AND iso.reason_kind = 'isolation';
