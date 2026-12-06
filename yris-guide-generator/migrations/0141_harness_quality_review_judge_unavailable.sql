-- 0141: 판정 기록에 **심판 무판정**을 별도 정지 사유로 세운다 — 인프라 장애가 내용 판정으로
-- 위장되던 자리를 닫는다.
--
-- 하네스 심판은 재호출 상한까지 호출·파싱이 전부 실패하면 무판정으로 접힌다. 무판정은 통과가 아니라
-- 불합격이지만(fail-open 금지), 그때 지적 목록은 비어 있다 — 심판이 산출을 보지 못했으니 지적할
-- 것도 없다. 그런데 종전 수리 루프는 그 빈 지적을 평범한 불합격으로 읽고, 다음 라운드에서 또 빈
-- 지적을 받아 「지적 집합이 줄지 않았다」로 `no_progress`에 정지했다.
--
-- 그래서 기록에는 **모델이 죽어서 판정을 못 냈다**가 아니라 **내용이 나아지지 않았다**가 남았다.
-- 실측: 채점 티어 모델이 429로 막힌 런에서 delta 판정 8건이 전부 no_progress·findings=[]·
-- confidence=0.000으로 쌓였다. 같은 코드로 돈 직전 런들에서는 confidence가 0.8~0.9였고, 판정
-- 740행 중 confidence=0인 행은 한 건도 없었다 — 즉 0.000이 무판정의 지문인데, 그 사실을 읽으려면
-- 코드를 알아야 했다. 운영에서 서버 로그를 붙들고 볼 수 없는 사람에게는 원인이 안 보인다.
--
-- 값을 새로 세우는 쪽을 골랐다. 사유 문구(stop_detail)에만 적으면 사람이 읽을 수는 있어도 질의가
-- 안 된다 — 「인프라 장애로 검수 대기 중인 건이 몇 건인가」는 경보를 걸 축이라 열 값이어야 한다.
--
-- 두 층 모두 발급한다. 안전 2종과 달리 무판정은 층을 가리지 않는다 — 심판이 죽으면 delta층도 뷰층도
-- 같은 상태가 된다(뷰층 CHECK도 함께 넓힌다).

ALTER TABLE quality_review DROP CONSTRAINT IF EXISTS quality_review_stop_reason_check;
ALTER TABLE quality_review
    ADD CONSTRAINT quality_review_stop_reason_check CHECK (stop_reason IN (
        'pass', 'k_reached', 'rejected_unsafe', 'no_progress', 'round0_unsafe', 'judge_unavailable'
    ));

ALTER TABLE quality_review DROP CONSTRAINT IF EXISTS quality_review_view_no_safety;
ALTER TABLE quality_review
    ADD CONSTRAINT quality_review_view_no_safety CHECK (
        layer <> 'view' OR stop_reason IN ('pass', 'k_reached', 'no_progress', 'judge_unavailable')
    );

COMMENT ON COLUMN quality_review.stop_reason IS
    '정지 사유 — 내용 판정 4종(pass·k_reached·no_progress·안전 2종) + judge_unavailable(심판 무판정)';
