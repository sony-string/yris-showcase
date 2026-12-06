-- 0060 · publish 소유 · contract 스키마 확장 — 자문·의심 읽기 표면 2종
--
-- 백킹 raw 테이블은 타 슬라이스 소유다(0053 `semantic_review`, 0054 `entity_suspicion` =
--) — DDL 비침범, 이 파일은 그 위 **읽기 뷰만** 등재한다(0033·0043·0045 선례).
--
-- ⚠️ **쓰기 명령은 신설하지 않는다**(판단 근거를 남긴다):
--   · 의심 큐 — 정합은 상태 수렴 연산이라 매 실행이 그 작품 의심 집합을 통째로 교체한다(0054 주석).
--     해소는 원인 교정(용어·delta·이름 정책) → 재정합이고, 그 교정 명령은 이미 어휘에 있다. 별도
--     `suspicion_resolve`를 두면 같은 상태를 두 축으로 관리하게 되고, 사람이 닫은 의심이 다음 정합
--     실행에서 되살아나 큐가 거짓말을 한다.
--   · 자문 큐 — semantic은 **비차단 자문**이다(scored T 없음·게시 무영향). 확인/기각
--     명령은 게시 결정을 자문에 연결하는 것이라 계약 ④(하네스·자문의 자동 발행 금지)와 어긋난다.
--
-- 연번: 0053~0054가 이 라운드의 raw DDL이고 계약 표면은 예약 대역 밖이라 0060부터 쓴다(보고 사항).

-- ══════════════════════════════════════════════════════════════════════
-- v_entity_suspicion_queue(소비) — 정합 의심 surface 큐
-- ══════════════════════════════════════════════════════════════════════
-- 컬럼 구성은 **어드민이 무엇을 볼지 판단할 최소 재료**다(스펙 문면 부재 — 근거를 남긴다):
--   subject      = 의심 대상(entity_id 또는 토큰) · reason = 사유 4~6종(가드 종류) ·
--   display_name = subject가 엔티티일 때의 표시명(육안 확인 재료 — 없으면 NULL: 토큰 유래 의심) ·
--   observed_at  = 마지막 정합 실행 시각(회귀 가시화 축 — 언제부터 남아 있는가).
-- 표시명은 **가장 이른 reveal**을 고른다: 같은 엔티티의 다표면 중 어드민이 이미 아는(노출된) 이름을
-- 보여줘야 식별이 되고, 미래 이름을 큐에 실으면 검수 화면이 스포일러 표면이 된다(스포일러 경계는 회차 스탬프 상한 방향).
CREATE OR REPLACE VIEW contract.v_entity_suspicion_queue AS
SELECT
    es.anime_id,
    es.subject,
    es.reason,
    (
        SELECT en.display_name
        FROM entity_name en
        WHERE en.entity_id = es.subject
        ORDER BY en.reveal_episode, en.display_name
        LIMIT 1
    )                                     AS display_name,
    es.observed_at
FROM entity_suspicion es
ORDER BY es.anime_id, es.reason, es.subject;

-- ══════════════════════════════════════════════════════════════════════
-- v_semantic_review_queue(소비) — 의미 누수 자문 신호(비차단)
-- ══════════════════════════════════════════════════════════════════════
-- **의심·실패분만** 싣는다: 자문은 뷰 전수가 아니라 신호 뷰 전수 + clean 표본이고, 통과분
-- 까지 큐에 실으면 검수 화면이 "판정 있음" 목록이 돼 신호가 묻힌다. 실패분(`failed`)을 함께 싣는
-- 이유는 무판정을 통과로 위장하지 않기 위해서다(조용한 성공 금지) — 어드민에게 "못 봤다"가 보여야 한다.
CREATE OR REPLACE VIEW contract.v_semantic_review_queue AS
SELECT
    sr.anime_id,
    sr.boundary_n,
    sr.lang,
    sr.block_type,
    sr.leak_suspected,
    sr.failed,
    sr.note,
    sr.prompt_version,
    sr.created_at
FROM semantic_review sr
WHERE sr.leak_suspected OR sr.failed
ORDER BY sr.anime_id, sr.boundary_n, sr.block_type, sr.lang;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 0023·0033·0043과 같은 규율(contract 스키마만, raw 미GRANT)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_entity_suspicion_queue TO yris_admin_api;
        GRANT SELECT ON contract.v_semantic_review_queue  TO yris_admin_api;
    END IF;
END $$;
