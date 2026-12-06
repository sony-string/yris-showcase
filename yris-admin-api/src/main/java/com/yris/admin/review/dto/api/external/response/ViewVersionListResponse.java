package com.yris.admin.review.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 판 이력 — <strong>본문 없이</strong> 판 행만, 최신 판부터.
 *
 * <p>본문 상한이 판당 400KB라 판이 쌓인 뷰에서 목록에 실으면 수 MB가 되고, 뷰를 옮길 때마다 그 무게가 다시 오간다. 고른 판만 단건으로 읽는다.
 *
 * @param items 판 행 — {@code version} 내림차순
 */
public record ViewVersionListResponse(List<Item> items) {

  /**
   * 판 한 줄.
   *
   * @param version 판 번호
   * @param isActive 지금 나가는 판인가
   * @param status 그 판의 상태
   * @param createdAt 적재 시각. 판 축이 서기 전 산출은 {@code null}
   * @param versionPublishedAt 이 판이 게시로 마킹된 최초 시각. 나간 적 없으면 {@code null}
   * @param adminEdited 사람이 직접 고친 판인가
   */
  public record Item(
      int version,
      boolean isActive,
      String status,
      Instant createdAt,
      Instant versionPublishedAt,
      boolean adminEdited) {}
}
