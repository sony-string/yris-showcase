-- ---------------------------------------------------------------------------
-- 시즌 공개 축 제거 (FDH-185 · SPEC-FDH-146-season-axis-cleanup §5.1)
--
-- 실효 노출을 anime ∧ episode 두 값으로 줄인다. 시즌 단위로 여닫을 수요가 확인되지
-- 않아 축 자체를 없애는 쪽을 택했고(SD-6), 대신할 조작 수단을 새로 두지 않는다.
--
-- V6 가 건 season_publish_status_check 는 이 컬럼에 딸린 제약이라 DROP COLUMN 이
-- 함께 지운다 — 별도 DROP CONSTRAINT 를 두지 않는다.
--
-- season 테이블 자체와 season_number·uk_season_anime_number·episode.season_id FK 는
-- 그대로 산다. 시즌 번호는 노출 축이 아니라 (작품, 시즌, 회차) 튜플의 좌표다.
-- episode.publish_status 와 그 CHECK 도 이 마이그레이션이 건드리지 않는다.
--
-- 되돌리는 마이그레이션을 두지 않는다 — 되돌림 경로는 fix-forward 다.
-- 닫혀 있던 시즌 행이 있어도 그 값을 회차 축으로 승계하지 않는다(백필 없음).
-- ---------------------------------------------------------------------------

ALTER TABLE season DROP COLUMN publish_status;

-- 남는 회차 축 주석이 사라진 컬럼을 가리키지 않게 규약을 그 자리에 다시 적는다.
COMMENT ON COLUMN episode.publish_status IS
  '어드민 노출 제어 — 게시본 존재(DynamoDB)와 다른 축이다. 실효 노출은 앱이 anime ∧ episode 로 계산(data-model.md 게시 상태 계층)';
