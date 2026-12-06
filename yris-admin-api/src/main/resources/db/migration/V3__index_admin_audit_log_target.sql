-- ---------------------------------------------------------------------------
-- 감사 로그 대상별 조회 인덱스 (FDH-230 — 같이보기 변경 이력)
--
-- 같이보기 이력 화면이 target_type = 'cowatch_title'인 줄만, 작품(target_id)으로 거르고
-- 기록 시각 내림차순으로 읽는다(SPEC-FDH-230-api §6.4). 거르기 두 칸과 정렬 칸을 한 인덱스에 둔다.
CREATE INDEX admin_audit_log_target_idx
    ON admin_audit_log (target_type, target_id, created_at DESC);
