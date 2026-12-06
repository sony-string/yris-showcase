-- V32 되돌림 — 손으로 돌린다. Flyway는 이 경로를 읽지 않는다.
--
-- 쓰는 때: 지금 많이 보는 가이드·좋아요 기능 자체를 거둬들일 때.
--   core-api 를 먼저 이 표들을 모르는 버전으로 되돌린 뒤 돌린다 — 표가 사라지면 가이드 조회 집계는 경고만 남기지만
--   GET /v1/anime/trending 과 좋아요 API 가 500 이다.
--
-- 되돌리지 않는 것
--   ① 조회 집계·순위·좋아요 값 — 표째 지우므로 사라진다.
--
-- 다시 앞으로 가려면: schema history의 V32 행을 지운 뒤 V32를 재적용한다.

DROP TABLE IF EXISTS anime_like_daily_snapshot;
DROP TABLE IF EXISTS anime_like;
DROP TABLE IF EXISTS trending_snapshot;
DROP TABLE IF EXISTS guide_view_tally;
