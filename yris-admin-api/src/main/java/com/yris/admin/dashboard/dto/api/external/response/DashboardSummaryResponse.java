package com.yris.admin.dashboard.dto.api.external.response;

/**
 * 요약 타일 응답.
 *
 * <p>네 값이 한 응답으로 나가는 것은 계약이 정한 형태다 — 화면이 넷을 함께 그리므로, 타일별로 조회를 나누면 서로 다른 시점을 말하게 된다.
 *
 * @param animeCount 등록 작품 수(철회 포함)
 * @param runningAnimeCount 잡이 대기·실행 중인 작품 수
 * @param failedAnimeCount 최근 실행이 실패로 끝난 작품 수
 * @param pendingReviewViewCount 검수 대기 뷰 수
 */
public record DashboardSummaryResponse(
    long animeCount, long runningAnimeCount, long failedAnimeCount, long pendingReviewViewCount) {}
