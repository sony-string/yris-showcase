-- 0150 · orchestration 소유 · pipeline_step_state (단위 실행 진단 열)
-- RunResult.detail은 노드 15곳이 산출하고 러너가 버려 왔다(포트에 실을 자리 자체가 없었다) —
-- 검역 증거 절단 수·출연 게이트 드롭 수·격리 사유·추출 부재 표시 같은 회차 좌표 단위 진단이
-- 잡 종료와 함께 전량 소실됐다. 단위 행에 JSONB 한 칸을 세워 러너가 완료 기록과 함께 싣는다.
-- 규율: 원문 비저장(좌표·건수·코드만 — 마커와 같은 규율), 스킵 재기록은 기존 값 유지(upsert가
-- 전 열을 덮는 구조라, 산출물 참조만 남기는 경로가 과거 진단을 지우면 안 된다 — 코드가 CASE로
-- 가른다). 계약 뷰 노출은 이 라운드 범위 밖(내부 영속까지 — 어드민 소비 설계가 서면 말미 추가).

ALTER TABLE pipeline_step_state
    ADD COLUMN IF NOT EXISTS detail JSONB NOT NULL DEFAULT '{}';
