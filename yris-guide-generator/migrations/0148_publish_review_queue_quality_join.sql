-- 0148 · publish 소유 · contract.v_review_queue (하네스 판정 결합 수선 — 컬럼 형상 불변)
--
-- 존재 이유 둘. 첫째, 품질 판정 조인이 기록 형태와 갈려 있었다: 기록 측은
-- `harness.quality_review.view_content_id` = "{anime}:{n}:{lang}:{block}#{프로즈 해시}"인데
-- (0143:14가 이미 정본으로 지목·역채움도 그 형태로 조인) 이 뷰의 술어는 맨 프로즈 해시라
-- `quality_decision`·`quality_stop_reason`·`quality_findings` 3열이 프로덕션에서 상시 NULL이었다
-- (0100→0102→0110→0119→0135로 복사돼 온 결함 — 기록→조회 관통 테스트가 없어 반년간 초록).
-- 둘째, 그 사고의 재발 구조를 끊는다: 판정·정지 사유의 원천을 조인이 아니라 **행 스탬프**
-- (`mv.harness_stop_reason` — 0143이 세운 컬럼, 승계 판정과 같은 원천)로 승격한다. 조인이 나르는
-- 값은 지적 목록(findings)뿐이 된다 — 형태가 다시 갈려도 판정 유무는 살고, 「판정은 있는데 지적은
-- 없는」 행은 정상 상태다(옛 세대 해시·기록부 지연). 인메모리 계약 스토어의 결합도 같은 라운드에
-- 같은 형태로 교정됐다(`contracts/store_memory.py` — 조립 함수를 기록 측과 공유).
--
-- 데이터 역채움은 없다: 맨 해시 형태로 기록된 운영 행이 없고(기록 형태는 첫 배선 직후 교정됨),
-- 프로즈 해시 세대 승급(epoch 3)으로 옛 판정 행은 키 형태와 무관하게 도달 불가다.
-- 컬럼의 이름·순서·타입은 0135와 동일하다 — CREATE OR REPLACE 합법(어드민 소비 무영향).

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
    mv.admin_edited                                 -- 이 판이 사람 직접 교정본인가
FROM materialized_view mv
JOIN materialized_view_active ap
    ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
   AND ap.lang = mv.lang AND ap.block_type = mv.block_type
   AND ap.active_version = mv.version                  -- 활성 판만(지나간 판은 검수 대상이 아니다)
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
