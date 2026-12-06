package com.yris.core.trending.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 가장 최근 순위 스냅숏 한 벌.
 *
 * @param takenAt 스냅숏 칸 시각 — 스냅숏이 없으면 {@code null}이고 {@code items}는 비어 있다
 */
public record TrendingResult(Instant takenAt, List<Item> items) {

  /**
   * @param trendKind {@code UP|DOWN|SAME|NEW} — 비교 대상이 없거나 이 줄이 7일 채움 줄이면 {@code null}
   * @param trendDelta 오르내린 계단 수 — {@code UP}·{@code DOWN}일 때만 있다
   */
  public record Item(
      int rank,
      long animeId,
      String title,
      String coverUrl,
      String trendKind,
      Integer trendDelta) {}
}
