-- 0100 · publish 소유 · 어드민 읽기 표면 일괄 — 검수 큐 재작성 · 수기 사전 · 활동 기록 · 등록 상태
--
-- 이 파일이 닫는 공백은 하나다: **저장은 돼 있는데 읽을 표면이 없다.** 마스킹 실측·품질 판정·검역
-- 해제자·수기 사전·명령 장부·등록자가 전부 표에는 앉아 있는데 계약 뷰에 실리지 않아, 어드민 화면은
-- 그 값들을 영원히 빈 자리로 그린다. 저장과 노출은 다른 일이고 노출은 계약 표면의 몫이다.
--
-- ⚠️ `CREATE OR REPLACE VIEW`는 기존 컬럼의 이름·타입·순서를 그대로 요구한다 — 개정 뷰는 **끝에만**
--    붙인다(소비자 DTO의 기존 필드는 자리를 지킨다).

-- ══════════════════════════════════════════════════════════════════════
-- ① v_review_queue 재작성 — 마스킹 실측 · 품질 판정 · 검역 감사
-- ══════════════════════════════════════════════════════════════════════
-- 위험 신호 6종은 「봐야 하는가」만 답하고 「무엇을 얼마나」는 답하지 못한다. 마스킹 관측 스탬프
-- 2종(건수·표면 목록)이 과차단을 실측으로 보여 주고, 품질 판정은 하네스가 이미 내린 결론을 검수
-- 화면으로 옮긴다(상태를 강등하지는 않는다 — 참고 축이다).
--
-- 품질 판정의 결합 키는 **프로즈 영향 해시**다(뷰층 하네스 재채점 멱등 키 = `target_content_id` —
-- 0032가 그 대응을 명시한다). 같은 내용에 루브릭이 갱신돼 여러 판정이 서 있으면 **가장 최근 채점**을
-- 싣는다(옛 루브릭 결과가 화면에 남으면 검수자가 이미 무효화된 지적을 본다). 해시가 빈 행은 결합
-- 대상이 아니다 — 빈 문자열끼리 맞물려 무관한 판정이 붙는 것을 막는다.
--
-- 전방 누출 근거는 이 뷰가 아직 싣지 않는다: 판정 근거를 영속하는 열이 스키마에 없다(신호 불리언만
-- 있다). 그 열이 서는 즉시 여기에 한 줄로 합류한다 — 없는 열을 미리 적으면 뷰 자체가 서지 못한다.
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
    qr.findings    AS quality_findings     -- criterion별 지적(fail의 사유 — 참고 축)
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
) qr ON true;

-- ══════════════════════════════════════════════════════════════════════
-- ② v_glossary_manual_term — 비인물 수기 사전 읽기 표면
-- ══════════════════════════════════════════════════════════════════════
-- 등재 계약(⑤)만 있고 읽을 표면이 없어, 어드민은 자기가 무엇을 등재해 뒀는지 화면에서 확인할 수
-- 없었다(교정 = 같은 표면 재등록이라 **현재 표기를 모르면 교정 자체가 성립하지 않는다**).
-- 정규화 키를 함께 싣는다 — 「Red Line」과 「Red-Line」이 같은 행이라는 사실이 화면에서 읽혀야
-- 어드민이 왜 새 행이 안 생겼는지 안다(그 수렴이 이 표의 존재 이유다).
CREATE OR REPLACE VIEW contract.v_glossary_manual_term AS
SELECT
    t.anime_id,
    t.surface_en,      -- 원 표면(등재 시 입력 그대로 — 재등록 인자)
    t.surface_key,     -- 정규화 표면(유일성 축 — 같은 키면 같은 행이다)
    t.display_ko,      -- 등재 KO 표기(사람 권위)
    t.actor_name,      -- 등재·교정자(어드민 이름)
    t.created_at,
    t.updated_at
FROM glossary_manual_term t;

-- ══════════════════════════════════════════════════════════════════════
-- ③ v_admin_activity — 어드민 명령 활동 기록(전 유형 통합)
-- ══════════════════════════════════════════════════════════════════════
-- 명령 장부는 지금까지 **읽을 표면이 없었다**. 적재·취소가 전부 이 표에 남는데 계약 뷰가 없어,
-- 어드민 화면은 자기가 방금 무엇을 적재했는지도 되읽지 못했다(취소하려면 명령 번호를 알아야 하는데
-- 그 번호를 보여 주는 표면이 없다).
--
-- 한 행이 「누가·언제·무엇을·무엇에서 무엇으로·왜」를 완결한다: `prior`가 전 값이고 `correction`이
-- 후 값이며 `instruction`은 재생성형의 수리 지침이다. 소화 여부·취소 여부는 **다른 축**이라 각각
-- 열로 두고, 화면이 한 값으로 읽을 수 있게 산출 상태를 함께 낸다.
--
-- 모수는 **어드민 명령만**이다. 파이프라인 자동 전이(뷰 상태 변화·잡 단계 진행)는 이 표면에 싣지
-- 않는다 — 축이 다르고(대상이 명령이 아니라 뷰·잡이다) 양도 다르다. 그쪽 이력은 별도 표면의 몫이다.
CREATE OR REPLACE VIEW contract.v_admin_activity AS
SELECT
    rc.command_id,
    rc.anime_id,
    rc.command_type,
    rc.target_key,
    rc.correction,                         -- 후 값(기계 소화 페이로드)
    rc.prior,                              -- 전 값(적재 시점 스냅샷 — 감사 전용)
    rc.instruction,                        -- 재생성형 수리 지침(NULL = 미지정)
    rc.reason,                             -- 자유 서식 사유(감사 전용)
    rc.actor_name,                         -- 적재자(어드민 이름)
    rc.created_at,
    rc.fulfilled,
    rc.fulfilled_at,
    rc.canceled_at,
    rc.canceled_by,                        -- 취소자(어드민 이름)
    rc.cancel_reason,
    -- 화면이 갈래를 값 하나로 읽는다. 취소가 먼저다 — 취소분은 소화된 적이 없고(스키마 CHECK가
    -- 그 공존을 막는다) 「취소됨」이 그 행에 대해 말할 전부다.
    CASE
        WHEN rc.canceled_at IS NOT NULL THEN 'canceled'
        WHEN rc.fulfilled THEN 'fulfilled'
        ELSE 'open'
    END AS activity_state
FROM review_command rc;

-- ══════════════════════════════════════════════════════════════════════
-- ④ v_onboarding_registration — 작품 등록 상태·등록자·철회 스탬프
-- ══════════════════════════════════════════════════════════════════════
-- 등록 계약(③)과 철회 계약은 행위자를 남기는데 그 값을 읽을 표면이 없었다. 게다가 등록 =
-- **전체 덮어쓰기 재등록**이라, 현재 설정을 못 읽으면 어드민 폼은 무엇을 프리필해야 할지 모른 채
-- 「이번에 안 넘긴 항목이 유지인가 초기화인가」를 매번 사람의 기억에 맡기게 된다.
CREATE OR REPLACE VIEW contract.v_onboarding_registration AS
SELECT
    oc.anime_id,
    oc.wiki_entrypoint,
    oc.block_selection,
    oc.source_toggles,
    oc.anilist_media_ids,
    oc.tmdb_series_id,
    oc.music_source,
    oc.actor_name,                          -- 이 설정을 마지막으로 쓴 사람(등록·재등록자)
    oc.updated_at,
    (oc.withdrawn_at IS NOT NULL) AS is_withdrawn,   -- 산출값 — 재등록이 스탬프를 지우면 자동 해소
    oc.withdrawn_at,
    oc.withdrawn_by,                        -- 철회자(어드민 이름)
    oc.withdraw_reason
FROM onboarding_config oc;

-- ══════════════════════════════════════════════════════════════════════
-- ⑤ v_song_review_queue 재작성 — 곡 등재자·해설 교정자 노출(0092 전문 교체)
-- ══════════════════════════════════════════════════════════════════════
-- 곡 자산은 등재자를, 해설은 그 해설을 쓴 사람을 각각 남긴다(두 축이 다르다 — 0092). 둘 다 표에만
-- 있고 뷰에 없어 검수 화면은 「이 곡은 누가 넣었나」를 물을 수 없었다. 컬럼은 끝에 붙인다.
CREATE OR REPLACE VIEW contract.v_song_review_queue AS
SELECT
    s.anime_id,
    s.title,
    s.kind,
    s.artist,
    s.start_ordinal,                       -- 첫 등장 통산(= 06 delta 회차 좌표)
    s.end_ordinal,                         -- 마지막 등장(NULL = 개방 범위·방영 중)
    s.episode_range,                       -- 원 표기 — 파싱 결과와의 대조 축
    s.provenance,                          -- collected|manual(수기 우선 병합의 축)
    NULL::TEXT AS issue,                   -- 자산 행 = 미해석 사유 없음
    s.description,                         -- 사람이 채운 곡 해설(원문 1본)
    s.description_lang,                    -- 그 원문의 입력 언어('' = 설명 없음)
    s.description_updated_at,              -- 설명 갱신 시각(카탈로그 감사 축과 별개)
    s.actor_name,                          -- 수기 등재·교정자(수집분은 NULL)
    s.description_actor_name               -- 해설을 쓴 사람(카탈로그 축과 별개)
FROM anime_song s
UNION ALL
SELECT
    i.anime_id,
    i.title,
    i.kind,                                -- 소스 원 표기(어휘 밖일 수 있다)
    i.artist,
    NULL::INTEGER AS start_ordinal,        -- 좌표 없음 — 이 줄이 자산이 되지 못한 이유가 그것이다
    NULL::INTEGER AS end_ordinal,
    i.episode_range,
    'collected'::TEXT AS provenance,
    i.reason AS issue,
    ''::TEXT AS description,               -- 붙일 곡 행이 없다(설명은 자산 행의 값이다)
    ''::TEXT AS description_lang,
    NULL::TIMESTAMPTZ AS description_updated_at,
    NULL::TEXT AS actor_name,              -- 자산이 아니라 미해석 줄이다(등재자가 없다)
    NULL::TEXT AS description_actor_name
FROM anime_song_issue i;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 뷰(계약 스키마만, raw 테이블 미부여)
-- ══════════════════════════════════════════════════════════════════════
-- 전문 교체된 뷰의 GRANT는 REPLACE가 보존한다(신규 3종만 부여).
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_glossary_manual_term TO yris_admin_api;
        GRANT SELECT ON contract.v_admin_activity TO yris_admin_api;
        GRANT SELECT ON contract.v_onboarding_registration TO yris_admin_api;
    END IF;
END $$;
