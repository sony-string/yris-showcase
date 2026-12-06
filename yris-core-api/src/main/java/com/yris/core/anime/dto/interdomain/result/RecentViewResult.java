package com.yris.core.anime.dto.interdomain.result;

/**
 * 카드에 동봉되는 최근 조회 회차(SPEC-FDH-27-entry §2). 축 값은 {@code progress} 도메인의 interdomain 결과에서 왔고, 표기
 * ({@code seasonNumber}·{@code episodeNumber})는 가이드 API 와이어와 정합한다.
 */
public record RecentViewResult(int seasonNumber, int episodeNumber) {}
