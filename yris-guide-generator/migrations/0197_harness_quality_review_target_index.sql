-- 0197 · harness 소유 · quality_review 판정 대상 색인
--
-- 계약 뷰 `contract.v_review_queue`(0161)는 뷰 행마다 그 판의 최신 판정 1건을
-- `layer = 'view' AND anime_id = … AND target_content_id = …`로 찾는다(원어 판·영어 판 두 번).
-- 지금 색인은 (anime_id, layer, block)뿐이라 한 번 찾을 때마다 그 작품의 view 층 판정을 전부 읽고
-- 거의 다 버린다. 이 색인이 그 탐색을 한 행으로 좁힌다.
--
-- ⚠️ created_at은 넣지 않는다. 판정 적재(upsert)가 충돌 시 created_at을 갱신하므로, 색인에 넣으면
--    재판정이 HOT 갱신을 못 하고 색인 전부를 다시 쓴다. target_content_id에 본문 해시가 들어 있어
--    같은 값의 행은 루브릭 해시 수만큼뿐이고, 최신 1건은 그 몇 행을 정렬해 고른다.
-- ⚠️ CONCURRENTLY를 쓰지 않는다 — 적용 도구(yoyo)가 마이그레이션을 트랜잭션 안에서 돌리고,
--    표가 작아 쓰기 잠금은 순간이다.

CREATE INDEX IF NOT EXISTS quality_review_target
    ON quality_review (anime_id, layer, target_content_id);
