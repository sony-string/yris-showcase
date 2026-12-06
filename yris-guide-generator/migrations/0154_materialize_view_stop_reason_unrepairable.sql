-- 0154 · materialize 소유 · materialized_view 하네스 정지 사유 스탬프에 unrepairable 가산(0143 확장)
--
-- 0153이 판정 기록(quality_review)에 세운 수리 불가 종결이 뷰 행 스탬프에도 설 수 있어야 한다 —
-- 스탬프는 재물질화 승계 자격의 축이고, unrepairable은 심판이 실제로 뷰를 보고 내린 판정이라
-- 승계 자격이 있다(프로즈가 같으면 같은 지적이 같은 이유로 수리 불가 — 재채점은 같은 결론에
-- 비용만 낸다). CHECK를 안 넓히면 그 정지의 스탬프 쓰기가 제약 위반으로 죽는다.

ALTER TABLE materialized_view DROP CONSTRAINT IF EXISTS materialized_view_harness_stop_reason_check;
ALTER TABLE materialized_view
    ADD CONSTRAINT materialized_view_harness_stop_reason_check CHECK (
        harness_stop_reason IN ('', 'pass', 'k_reached', 'no_progress', 'judge_unavailable', 'unrepairable')
    );

COMMENT ON COLUMN materialized_view.harness_stop_reason IS
    '이 판의 하네스 스탬프를 낸 정지 사유 — 실제 판정 4종(pass·k_reached·no_progress·unrepairable)만 '
    '재물질화 승계 자격(빈 값 = 판정 없음)';
