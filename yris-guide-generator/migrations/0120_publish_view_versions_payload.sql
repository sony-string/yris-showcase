-- 판 목록 뷰에 본문 합류 — 되돌리기 판단은 "그 판이 무엇이었나"를 보고 내린다.
--
-- 0110의 v_view_versions는 판의 메타(상태·시각·게시 이력)만 냈다. 어드민 되돌리기 화면이
-- 서면 옛 판의 내용을 비교할 표면이 없어, 판 번호만 보고 되돌리는 맹목 조작이 된다. 본문은
-- materialized_view가 판별로 이미 보관하므로 노출만 더한다(말미 1열 — CREATE OR REPLACE가
-- 기존 컬럼의 이름·타입·순서를 그대로 요구한다). 모수·조인·산출식은 0110 원문 그대로다.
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
    mv.payload                                       -- 판 본문 전문(스포일러-세이프 봉투 — 비교·판단 재료)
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

-- 롤 존재 가드 안에 둔다(다른 부여 전량과 같은 형태). 가드 없이 두면 어드민 롤이 아직 없는
-- 클러스터에서 이 문장이 예외를 내고, 적용기가 파일 순차 실행이라 뒤 연번이 통째로 안 붙는다.
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_view_versions TO yris_admin_api;
    END IF;
END $$;
