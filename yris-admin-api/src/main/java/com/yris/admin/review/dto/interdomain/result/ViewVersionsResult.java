package com.yris.admin.review.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 판 이력 — 본문 없이, 최신 판부터.
 *
 * @param items 판 행
 */
public record ViewVersionsResult(List<Item> items) {

  public ViewVersionsResult {
    items = items == null ? List.of() : List.copyOf(items);
  }

  /**
   * 판 한 줄.
   *
   * @param version 판 번호
   * @param active 지금 나가는 판인가
   * @param status 그 판의 상태
   * @param createdAt 적재 시각. 모르면 {@code null}
   * @param versionPublishedAt 게시 마킹 최초 시각. 나간 적 없으면 {@code null}
   * @param adminEdited 사람이 직접 고친 판인가
   */
  public record Item(
      int version,
      boolean active,
      String status,
      Instant createdAt,
      Instant versionPublishedAt,
      boolean adminEdited) {}
}
