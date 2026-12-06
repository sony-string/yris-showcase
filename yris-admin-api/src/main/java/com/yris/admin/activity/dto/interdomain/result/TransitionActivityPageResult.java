package com.yris.admin.activity.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 상태 전이 한 페이지 — 뷰 컬럼 12종 그대로에 요약(작품 전체 건수) 하나.
 *
 * @param items 이 페이지의 행 — 전이 번호 내림차순
 * @param totalCount 필터 결과 건수
 * @param summary 작품 전체 기준 건수(필터 무관)
 */
public record TransitionActivityPageResult(
    List<Row> items, int page, int size, long totalCount, Summary summary) {

  public TransitionActivityPageResult {
    items = items == null ? List.of() : List.copyOf(items);
  }

  /** 전이 한 줄 — 서버가 더하는 것은 없다. {@code fromStatus}는 그 판의 첫 전이면 {@code null}이다. */
  public record Row(
      long transitionId,
      long animeId,
      int boundaryN,
      String lang,
      String blockType,
      int version,
      String fromStatus,
      String toStatus,
      String actor,
      String cause,
      String reason,
      Instant occurredAt) {}

  public record Summary(long totalCount) {}
}
