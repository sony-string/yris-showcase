package com.yris.admin.dashboard.dto.interdomain.result;

/**
 * 요약 타일 4수치.
 *
 * <p>넷이 한 값으로 다니는 것은 <strong>함께 그려지기 때문</strong>이다. 따로 조회하면 타일끼리 다른 시점을 말할 수 있고, 그 어긋남은 화면에서 «숫자가
 * 잠깐 안 맞는다»로만 보인다.
 *
 * @param animeCount 등록 작품 수 — 철회분을 포함한 전량이다
 * @param runningAnimeCount 잡이 큐에 있거나 도는 중인 작품 수
 * @param failedAnimeCount 최근 실행이 실패로 끝난 작품 수
 * @param pendingReviewViewCount 검수 대기 뷰 수 — 전 페이지 작품 행의 같은 값을 합한 것과 일치한다
 */
public record DashboardSummaryResult(
    long animeCount, long runningAnimeCount, long failedAnimeCount, long pendingReviewViewCount) {}
