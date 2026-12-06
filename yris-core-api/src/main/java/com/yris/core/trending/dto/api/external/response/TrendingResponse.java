package com.yris.core.trending.dto.api.external.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

/**
 * 지금 많이 보는 가이드. 스냅숏이 없으면 {@code takenAt}이 {@code null}이고 {@code items}가 비어 있다.
 *
 * <p>회원 번호·방문자 번호·조회 수를 싣지 않는다(NFR-6).
 */
public record TrendingResponse(Instant takenAt, List<Item> items) {

  /**
   * @param trend 비교 대상이 없거나 7일 채움 줄이면 {@code null}
   */
  public record Item(int rank, long animeId, String title, String coverUrl, Trend trend) {}

  /**
   * @param kind {@code UP|DOWN|SAME|NEW}
   * @param delta {@code UP}·{@code DOWN}일 때만 싣는다
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Trend(String kind, Integer delta) {}
}
