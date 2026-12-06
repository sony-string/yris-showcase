-- 0149 · materialize 소유 · view_review_reason (0105 CHECK 교체 — 채점 자문 사유 편입)
-- 환각 판정(채점 심판의 「union 무근거」 자문)이 `reliability_score.hallucination`에 쌓이기만
-- 하고 읽는 곳이 0이었다 — 뷰↔delta 대응이 DB에 영속되지 않아 순수 SQL로는 어떤 표면에도 붙일
-- 수 없다. fold 시점에 뷰 단위로 접어 사유 행(kind=advisory_score, code=hallucination,
-- detail={hallucination_delta_ids, hallucination_count})으로 남긴다(코드 정본 =
-- `pipeline.materialize.review_reason.advisory_reason`). 비차단 — 검역과 달리 게시를 막지
-- 않고, 사유 표의 교체 규율(뷰 4튜플 단위 전량 교체)이 수명을 집행한다.
-- 큐 노출 컬럼은 세우지 않는다(계약 표면 변경 최소화 — 화면이 필요로 할 때 말미 추가).
-- TEXT+CHECK 병행 규약대로 어휘를 CHECK에도 반영한다(코드만 늘리면 운영 insert가 죽는다).

ALTER TABLE view_review_reason
    DROP CONSTRAINT IF EXISTS view_review_reason_reason_kind_check;
ALTER TABLE view_review_reason
    ADD CONSTRAINT view_review_reason_reason_kind_check
    CHECK (reason_kind IN ('harness', 'forward_bleed', 'isolation', 'canon', 'advisory_score'));
