-- 0143 · materialize 소유 · materialized_view 하네스 정지 사유 스탬프(0016 추가형)
--
-- 존재 이유: 하네스 재채점은 프로즈 영향 해시가 같으면 직전 판의 신호를 승계한다(데이터-only
-- 재물질화가 상위 티어를 다시 부르지 않게 — 0061과 같은 축). 그런데 행에는 그 직전 판정이
-- **어떤 정지에서 왔는지**가 없어, 무판정(judge_unavailable — 심판이 뷰를 보지 못한 인프라
-- 장애)까지 실제 판정과 똑같이 물려졌다. 실측(25화 온보딩): 채점 모델 쿼터 사고 구간의 무판정
-- 380건이 남긴 신호가 이튿날 성공 잡 산출 147장에 판정 기록 0건인 채 전량 물려졌고, 활성 뷰
-- 500장의 하네스 신호 71% 중 대부분이 그 잔재였다(심판이 정상 작동한 구간의 실제 신호율은 6%).
--
-- 그래서 스탬프를 행에 남긴다. 승계 자격은 실제 판정 3종(pass·k_reached·no_progress)뿐이고,
-- 무판정·빈 값은 재채점으로 돌린다(모르는 것을 판정으로 읽지 않는다 — prefix_pass1_digest와
-- 같은 규율). 승계된 판도 물려받은 사유를 다시 찍어 사슬 너머에서 출처가 남는다.
--
-- 기존 행 역채움: 판정 기록(quality_review, layer='view')의 최신 정지 사유를
-- target_content_id(= 뷰 4튜플 키 + '#' + 프로즈 영향 해시 — store_bridge.view_content_id)로
-- 조인해 채운다 — 승계 멱등 키가 그 해시라, 새 코드가 물려받았을 값과 같다. 판정 기록이 없는
-- 행은 빈 값으로 남아 다음 재물질화에서 한 번 재채점된다(전량 재채점 아님 — 사고 잔재·
-- 미판정분만 비용을 낸다).

ALTER TABLE materialized_view
    ADD COLUMN IF NOT EXISTS harness_stop_reason TEXT NOT NULL DEFAULT '';

-- 뷰층 어휘 + 빈 값(판정 없음). 안전 2종은 뷰층 발급 불가라 여기 설 수 없다(0141과 같은 이중 방어).
ALTER TABLE materialized_view DROP CONSTRAINT IF EXISTS materialized_view_harness_stop_reason_check;
ALTER TABLE materialized_view
    ADD CONSTRAINT materialized_view_harness_stop_reason_check CHECK (
        harness_stop_reason IN ('', 'pass', 'k_reached', 'no_progress', 'judge_unavailable')
    );

UPDATE materialized_view mv
   SET harness_stop_reason = qr.stop_reason
  FROM (
      SELECT DISTINCT ON (target_content_id) target_content_id, stop_reason
        FROM quality_review
       WHERE layer = 'view'
       ORDER BY target_content_id, created_at DESC
  ) qr
 WHERE qr.target_content_id
       = mv.anime_id || ':' || mv.boundary_n || ':' || mv.lang || ':' || mv.block_type
         || '#' || mv.prose_input_hash
   AND mv.prose_input_hash <> '';

COMMENT ON COLUMN materialized_view.harness_stop_reason IS
    '이 판의 하네스 스탬프를 낸 정지 사유 — 실제 판정 3종만 재물질화 승계 자격(빈 값 = 판정 없음)';
