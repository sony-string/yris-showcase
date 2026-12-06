package com.yris.admin.cowatch.dto.api.external.response;

import java.util.List;

/**
 * 쿠팡플레이 미리보기 {@code {titles[], emptyEpisodeCount}}(cowatch-extension#66, TVING {@link
 * TvingPreviewResponse}와 같은 꼴).
 *
 * @param emptyEpisodeCount 미리보기 전, 쿠팡플레이 링크 행이 없고 TMDB에서 빠지지 않은 회차 수
 */
public record CoupangPlayPreviewResponse(List<Title> titles, int emptyEpisodeCount) {

  /**
   * @param startCowatchEpisodeId 실제로 쓴 시작 회차 — 시작 자리가 끝을 넘으면 null
   * @param pairs 이번에 새로 끼울 짝, 통산 순
   */
  public record Title(
      String coupangPlayTitleId,
      String title,
      boolean titleMismatch,
      Long startCowatchEpisodeId,
      List<Pair> pairs,
      int leftoverCount,
      int inUseSkipped) {}

  public record Pair(long cowatchEpisodeId, String videoId) {}
}
