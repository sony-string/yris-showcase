-- 0125: v_anime_job_progress — 작품 단위 실행 진행 요약(어드민 렌더 표면).
--
-- 존재 이유: 어드민 화면이 작품 축으로 그리는 값들이 전부 잡 목록의 클라이언트 집계였다 —
-- 작품 카드·대시보드의 「요청 회차 범위」(잡 요청 구간 min~max 합성), 상세 히어로의 「진행 회차
-- 총합」(성공 잡 실효 끝 최댓값), 증분 발주 폼의 시작 회차 프리필(그 최댓값+1), 잡 모니터의
-- 최신 잡 상태·이력 건수. 화면마다 같은 산식을 중복 구현하면 산식이 갈리는 순간 화면끼리 다른
-- 숫자를 말한다. 이 뷰가 그 집계를 한 곳에 담는다(응답 DTO 성격 — 행 = 작품).
--
-- 증분 프리필 의미론은 파이프라인 산출(orchestration.increment.compute_increment_start)과
-- **동형**이다: 성공 잡의 비공집합 실효 끝 최댓값 + 1, 성공 이력이 없으면 NULL(온보딩 미완 —
-- 파이프라인은 이 상태의 증분 자동 발주를 거부하므로, 1 같은 값을 지어내면 화면이 거짓 프리필을
-- 만든다). 잡 행이 하나도 없는 작품은 이 뷰에 행이 없다(등록만 된 작품 — 표시할 실행 이력이 없음).

CREATE OR REPLACE VIEW contract.v_anime_job_progress AS
SELECT
    pj.anime_id,
    count(*)::int AS job_count,                                       -- 실행 이력 건수
    count(*) FILTER (WHERE pj.status IN ('queued', 'running'))::int
        AS active_job_count,                                          -- 도는 중(발주 화면 경고 재료)
    -- 요청 구간 합성(min~max) — 「등록 범위」가 아니라 요청 이력의 합성이다(회차 구간은 등록
    -- 설정이 아니라 잡 파라미터). 신규 회차 0 잡(명령 소화 전용)은 구간을 말하지 않으므로 제외.
    min(pj.requested_start) FILTER (WHERE NOT pj.requested_is_empty) AS requested_start_min,
    max(pj.requested_end)   FILTER (WHERE NOT pj.requested_is_empty) AS requested_end_max,
    -- 진행 회차 총합 — 성공 잡의 비공집합 실효 끝 최댓값. NULL = 성공 실효 이력 없음.
    max(pj.effective_end) FILTER (
        WHERE pj.status = 'succeeded' AND NOT COALESCE(pj.effective_is_empty, false)
    ) AS progressed_through,
    -- 증분 시작 프리필 = 진행 총합 + 1(compute_increment_start 동형). NULL = 온보딩 미완
    -- (파이프라인이 증분 자동 발주를 거부하는 상태 — 화면은 프리필 없이 온보딩을 안내한다).
    max(pj.effective_end) FILTER (
        WHERE pj.status = 'succeeded' AND NOT COALESCE(pj.effective_is_empty, false)
    ) + 1 AS next_incremental_start,
    l.job_id     AS latest_job_id,                                    -- 최신 잡(발주 시각 최신)
    l.job_type   AS latest_job_type,
    l.status     AS latest_status,
    l.queued_at  AS latest_queued_at
FROM pipeline_job pj
JOIN LATERAL (
    SELECT j2.job_id,
           COALESCE(j2.job_type, 'invalid') AS job_type,              -- degenerate 행 센티넬(0106 동형)
           j2.status,
           j2.created_at AS queued_at
      FROM pipeline_job j2
     WHERE j2.anime_id = pj.anime_id
     ORDER BY j2.created_at DESC, j2.job_id DESC                      -- 동시각 동률도 결정적
     LIMIT 1
) l ON true
GROUP BY pj.anime_id, l.job_id, l.job_type, l.status, l.queued_at;
