-- 0135: 「사람이 직접 고친 판」 표시를 어드민 읽기 표면에 낸다.
--
-- 0134가 `materialized_view.admin_edited`를 세웠지만 계약 뷰가 그 열을 싣지 않아, 어드민은 그 값을
-- 읽을 길이 없었다 — 열을 만든 목적 자체가 「지금 보는 문장이 파이프라인 산출인가 사람이 고쳐 넣은
-- 값인가」에 답하는 것인데 답이 화면에 닿지 않는 상태였다.
--
-- 두 표면에 모두 낸다. 질문이 서로 다르기 때문이다:
--   · 판 목록(v_view_versions) — 「이 뷰가 지나온 판들 중 어느 것이 사람 수정본인가」. 되돌리기
--     대상을 고르는 화면이라 교정 전/후를 여기서 갈라 볼 수 있어야 한다.
--   · 검수 큐(v_review_queue) — 「지금 나가는 이 판이 사람 수정본인가」. 검수자가 읽는 문장이
--     산출인지 누가 고친 값인지 모르면, 심판 신호가 깨끗한 이유가 「산출이 좋아서」인지 「사람이
--     덮어서」인지도 갈리지 않는다.
--
-- 열은 **끝에 붙인다**: CREATE OR REPLACE VIEW는 앞 컬럼의 순서·이름을 바꿀 수 없고 추가만 허용한다
-- (0120이 payload를 끝에 붙인 것과 같은 형태). 읽는 쪽이 이름으로 접근하므로 자리는 문제가 아니다.

CREATE OR REPLACE VIEW contract.v_view_versions AS
SELECT
    mv.anime_id,
    mv.boundary_n,
    mv.lang,
    mv.block_type,
    mv.version,
    (ap.active_version = mv.version) AS is_active,   -- 지금 나가는 판
    mv.status,
    mv.input_hash,
    mv.generated_trace_id,                           -- 이 판을 낸 런(NULL = 배선 전 산출)
    mv.created_at,                                   -- 적재 시각(NULL = 판 축 이전 산출)
    mv.approved_at,
    mv.published_at,                                 -- 뷰 축 게시 이력(판 사이 승계)
    mv.version_published_at,                         -- 이 판이 나간 시각(NULL = 나간 적 없음 = 되돌리기 대상 아님)
    rb.rolled_back_at,
    rb.actor_name AS rolled_back_by,
    rb.reason     AS rollback_reason,
    mv.payload,                                      -- 판 본문 전문(스포일러-세이프 봉투 — 비교·판단 재료)
    mv.admin_edited                                  -- 이 판이 사람 직접 교정본인가(거짓 = 파이프라인 산출)
FROM materialized_view mv
JOIN materialized_view_active ap
    ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
   AND ap.lang = mv.lang AND ap.block_type = mv.block_type
LEFT JOIN LATERAL (
    SELECT r.rolled_back_at, r.actor_name, r.reason
      FROM view_rollback r
     WHERE r.anime_id = mv.anime_id AND r.boundary_n = mv.boundary_n
       AND r.lang = mv.lang AND r.block_type = mv.block_type
       AND r.to_version = mv.version
     ORDER BY r.rolled_back_at DESC
     LIMIT 1
) rb ON true;

-- 검수 큐는 활성 판 한 행이라 열 하나만 덧붙인다(0119 정의의 끝에 추가).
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
    mv.version,                                     -- 지금 유효한 판 번호(되돌리기 화면 입구)
    mv.admin_edited                                 -- 이 판이 사람 직접 교정본인가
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

-- 롤 존재 가드 안에 둔다(다른 부여 전량과 같은 형태). 가드 없이 두면 어드민 롤이 아직 없는
-- 클러스터에서 이 문장이 예외를 내고, 적용기가 파일 순차 실행이라 뒤 연번이 통째로 안 붙는다.
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_view_versions TO yris_admin_api;
        GRANT SELECT ON contract.v_review_queue TO yris_admin_api;
    END IF;
END $$;
