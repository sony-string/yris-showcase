-- 0153: 판정 기록에 **수리 불가 종결**(unrepairable)을 정지 사유 값으로 세운다 — 뷰층 전용.
--
-- 뷰층 수리 도구는 지적을 라우팅한다(재번역·결정적 제거·압축 복원). 도구가 원리적으로 못 받는
-- 지적(원어 레인의 번역 축·마스킹 유래·소스 소유 편집 축)은 종전에 루프 안에 남아 no_progress로
-- 접혔고, 그 정지가 성공한 다른 수리의 채택까지 막았다 — 「고칠 수 없는 지적 하나가 게시본을
-- 되레 나쁘게 만든다」(scoring_bridge의 언어 위생 유보 문면이 가리키던 경로).
--
-- 이제 루프는 라우팅 불가 지적을 진행 판정 모수에서 빼고, 잔여가 그것뿐이면 unrepairable로
-- 종결한다(수리본 채택 허용 + needs-human). 값으로 세우는 이유는 0141과 같다 — 사유 문구에만
-- 적으면 「사람이 봐야 하는 수리 불가 건이 몇 건인가」에 질의·경보가 안 걸린다.
--
-- delta층은 발급하지 않는다(라우팅 축 자체가 뷰층 도구의 것 — delta 수리는 범용 재생성이라
-- 도구 없음 개념이 없다).

ALTER TABLE quality_review DROP CONSTRAINT IF EXISTS quality_review_stop_reason_check;
ALTER TABLE quality_review
    ADD CONSTRAINT quality_review_stop_reason_check CHECK (stop_reason IN (
        'pass', 'k_reached', 'rejected_unsafe', 'no_progress', 'round0_unsafe',
        'judge_unavailable', 'unrepairable'
    ));

ALTER TABLE quality_review DROP CONSTRAINT IF EXISTS quality_review_view_no_safety;
ALTER TABLE quality_review
    ADD CONSTRAINT quality_review_view_no_safety CHECK (
        layer <> 'view'
        OR stop_reason IN ('pass', 'k_reached', 'no_progress', 'judge_unavailable', 'unrepairable')
    );

-- 안전 2종은 여전히 delta 전용이고, unrepairable은 뷰 전용이다 — delta층 발급을 CHECK로 막는다.
ALTER TABLE quality_review DROP CONSTRAINT IF EXISTS quality_review_delta_no_unrepairable;
ALTER TABLE quality_review
    ADD CONSTRAINT quality_review_delta_no_unrepairable CHECK (
        layer <> 'delta' OR stop_reason <> 'unrepairable'
    );

COMMENT ON COLUMN quality_review.stop_reason IS
    '정지 사유 — 내용 판정(pass·k_reached·no_progress·안전 2종) + judge_unavailable(심판 무판정) '
    '+ unrepairable(뷰층 전용 — 잔여 지적 전부가 수리 도구 밖)';
